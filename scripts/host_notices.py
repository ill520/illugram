#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Copy the reviewed third-party notices to a host checkout and compare the APK to them."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import zipfile


def verified_notices():
    root = Path(__file__).resolve().parents[1] / "third_party/host-notices"
    notices = {}
    for line in (root / "upstream.sha256").read_text().splitlines():
        digest, name = line.split("  ")
        if (not re.fullmatch(r"\./[A-Za-z0-9._/-]+\.(md|txt)", name)
                or ".." in name or "//" in name):
            raise ValueError("Bad notice path")
        source = root / name
        if root not in source.resolve().parents or source.is_symlink():
            raise ValueError("Notice source outside its directory")
        buf = source.read_bytes()
        if hashlib.sha256(buf).hexdigest() != digest:
            raise ValueError("Unexpected notice SHA-256 for " + name)
        # Keep unmodified upstream text in the source. Strip line-end whitespace in Git patches.
        text = b"\n".join(row.rstrip(b" \t") for row in buf.splitlines()).rstrip(b"\n") + b"\n"
        target = "assets/fluxgram/notices/" + name[2:]
        if target in notices:
            raise ValueError("Duplicate notice " + name)
        notices[target] = text
    ndk = (root.parents[1] / "mobile/third_party/android-ndk/NOTICE").read_bytes()
    if hashlib.sha256(ndk).hexdigest() != "6a38d2410f570e8e014d73a7f4f52454b9985225a95cfbb07457aec461a3eab2":
        raise ValueError("Unexpected NDK r27c notice")
    notices["assets/fluxgram/notices/NDK.txt"] = b"\n".join(
        row.expandtabs(8).rstrip(b" \t") for row in ndk.splitlines()).rstrip(b"\n") + b"\n"
    if len(notices) != 24:
        raise ValueError("Incomplete set of host notices")
    return notices


def verify(repo, apk=None):
    notices = verified_notices()
    if repo:
        for name, buf in notices.items():
            if (repo / "TMessagesProj/src/main" / name).read_bytes() != buf:
                raise ValueError("Different source notice " + name)
    report = {"checked_checkout": bool(repo), "checked_apk": bool(apk),
              "notice_count": len(notices),
              "sha256": {k: hashlib.sha256(v).hexdigest() for k, v in notices.items()}}
    if apk:
        # Inspect and hash the same open file, even if the build path is replaced.
        with Path(apk).open("rb") as stream, zipfile.ZipFile(stream) as z:
            before = os.fstat(stream.fileno())
            members = [m for m in z.namelist() if m.startswith("assets/fluxgram/notices/") and not m.endswith("/")]
            if sorted(members) != sorted(notices):
                raise ValueError("Unexpected or missing APK notices")
            for name, buf in notices.items():
                if z.read(name) != buf:
                    raise ValueError("Different APK notice " + name)
            stream.seek(0)
            digest = hashlib.sha256()
            for block in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(block)
            after = os.fstat(stream.fileno())
            if (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                raise ValueError("APK changed during notice verification")
            report["apk_sha256"] = digest.hexdigest()
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", type=Path)
    parser.add_argument("--apk", type=Path)
    opt = parser.parse_args()
    print(json.dumps(verify(opt.repo, opt.apk), indent=2, sort_keys=True))
