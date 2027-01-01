#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Generate or check the source-only archive consumed by the Android build. No JARs or classes."""
from pathlib import Path
from hashlib import sha256
import sys
import zipfile

BASE = Path(__file__).resolve().parents[2] / "third_party/isoparser"
NOTICES = ("LICENSE", "NOTICE", "LICENSE-h264-MIT")
ORIGINAL = "1274b55a0f5fecef78a2ea99f67c9241f6fe7658fa9dfa814f626c361d2fbce8"
FLAG = b"// Modified by Fluxgram on 2026-12-26. Lazy parsing uses explicit AbstractBox calls.\n"
CALL = b"\n        if (!this.isParsed()) this.parseDetails();"
PROPS = "b0b05f8807819edb065a449d40d38fd3e41042eb3ea92416daca9cd9014b6b11"


def check(path, raw=None):
    changed = guards = total = 0
    others = {"licenses/" + n: (BASE / n).read_bytes() for n in NOTICES}
    others["resources/version.txt"] = b"isoparser-1.0.6"
    upstream = {}
    if raw:
        if sha256(raw.read_bytes()).hexdigest() != ORIGINAL:
            raise ValueError("Unexpected sources.jar")
        with zipfile.ZipFile(raw) as original:
            upstream = {n: original.read(n) for n in original.namelist() if n.endswith(".java")
                        and not n.endswith(("/RequiresParseDetailAspect.java", "/OneJpegPerIframe.java"))}
    with zipfile.ZipFile(path) as z:
        names = set(z.namelist())
        if len(names) != 344 or len(z.namelist()) != len(names):
            raise ValueError("Expected 344 distinct entries")
        for name in names:
            data = z.read(name)
            if name.startswith("java/com/") and name.endswith(".java"):
                if any(v in name for v in ("..", "\\", "RequiresParseDetailAspect", "OneJpegPerIframe")):
                    raise ValueError(name)
                if b"org.aspectj" in data or b"org/aspectj/" in data:
                    raise ValueError(name)
                total += 1
                changed += int(data.startswith(FLAG))
                guards += data.count(CALL)
                body = data.removeprefix(FLAG).replace(CALL, b"")
                if raw and upstream.pop(name[5:]) != body:
                    raise ValueError("Additional edits in " + name)
            elif name == "resources/isoparser-default.properties":
                if sha256(data).hexdigest() != PROPS:
                    raise ValueError(name)
            elif name not in others or others.pop(name) != data:
                raise ValueError(name)
    if (total, changed, guards) != (339, 115, 820) or others or upstream:
        raise ValueError("Source membership mismatch")
    return sha256(path.read_bytes()).hexdigest()


def create(source, original, output):
    data = {f.relative_to(source).as_posix(): f.read_bytes()
            for f in source.rglob("*") if f.is_file()}
    data.update({"licenses/" + n: (BASE / n).read_bytes() for n in NOTICES})
    with zipfile.ZipFile(output, "w") as z:
        for name, content in sorted(data.items()):
            info = zipfile.ZipInfo(name, (2026, 12, 26, 0, 0, 0))
            info.external_attr = 0o100644 << 16
            info.create_system = 3
            z.writestr(info, content, compress_type=zipfile.ZIP_STORED)
    return check(output, original)


if __name__ == "__main__":
    if len(sys.argv) == 4:
        result = create(*map(Path, sys.argv[1:]))
    else:
        result = check(*map(Path, sys.argv[1:]))
    print("PASS 339 Java sources, 115 modified, 820 lazy-read guards, 2 resources and 3 notices")
    print("source archive SHA-256", result)
