#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Package only reviewed source roots. No signing key, local configuration or SDK cache."""
from pathlib import Path
from hashlib import sha256
import argparse
import re
import zipfile

ROOT = Path(__file__).resolve().parents[1]
COMMON = ("LICENSE .gitignore android core preview third_party/tg-digest third_party/netgram examples tools "
          "scripts/test-core.sh scripts/test-upgrade.sh scripts/build-preview.sh scripts/check-offline.py scripts/audit-apk.py "
          "scripts/android_tools.py "
          "scripts/sbom.py scripts/offline-review.py scripts/source-zip.py docs/offline-guide.md docs/validation/core-tests.txt "
          "docs/validation/android-tests.txt docs/validation/Fluxgram-offline.cdx.json "
          "docs/validation/upgrade.txt docs/validation/system-picker.txt docs/validation/upgrade-041.txt "
          "docs/validation/offline-audit.json docs/validation/offline.txt").split()
OFFLINE_DOCS = ("archive-repeats reply-templates inbox-review batch-marks archive-search "
                "day-brief digest-guard drafts apk-audit sbom").split()
TD = ("mobile scripts/td-sbom.py docs/validation/Fluxgram-td-inputs.cdx.json scripts/td-sources.py scripts/td-native.sh scripts/td-cross.sh scripts/td-pch.cmake "
      "scripts/verify-td.py scripts/build-td.sh scripts/check-td-jni.sh scripts/jni scripts/td-device scripts/arm-journey docs/td-guide.md "
      "docs/td-auth.md docs/td-content.md docs/td-licensing.md docs/td-protocol.md docs/conversation.md "
      "docs/validation/td-source-check.txt docs/validation/mobile-tests.txt "
      "docs/validation/td-verify.json docs/validation/td-audit.json docs/validation/td-jni.txt "
      "docs/validation/Fluxgram-td.cdx.json").split()
ALL = ("LICENSE .gitignore README.md NOTICE.md CHANGELOG.md "
       "android core preview mobile examples hosts diagnostics labs/routing "
       "integration scripts third_party tools docs").split()
BINARY = "third_party/isoparser/isoparser-1.0.6.src.zip"
ALLOWED = {".md", ".txt", ".java", ".gradle", ".py", ".sh", ".patch", ".xml", ".json",
           ".cmake", ".png", ".sha256", ".c", ".kt", ".tsv", ".inc"}
EXCLUDED = {"__pycache__", ".gradle", "build", ".idea", ".git"}


def add_file(z, name, buf, execute=False):
    # Normalise timestamps and permissions, preserving the executable bit for build scripts.
    info = zipfile.ZipInfo("Fluxgram/" + name, (2026, 12, 26, 0, 0, 0))
    info.create_system = 3
    info.external_attr = (0o100755 if execute else 0o100644) << 16
    method = zipfile.ZIP_STORED if name.endswith((".tar.gz", ".zip", ".png")) else zipfile.ZIP_DEFLATED
    z.writestr(info, buf, compress_type=method, compresslevel=7 if method == zipfile.ZIP_DEFLATED else None)


def sources(flavor):
    roots = COMMON + ["docs/" + base + ".md" for base in OFFLINE_DOCS]
    roots += ["docs/control-guide.md"] + [
        f"docs/validation/control/{file}" for file in
        ("offline.txt", "offline-audit.json", "Fluxgram-offline.cdx.json", "upgrade.txt", "tests.txt", "core.txt")]
    roots += ["docs/validation/modules/" + file for file in
              ("offline.txt","offline-audit.json","Fluxgram-offline.cdx.json","upgrade.txt",
               "tests.txt","core.txt","isolated.txt")]
    roots += ["docs/images/" + file + ".png" for file in
              ("provider-success", "plugin-review-dark", "proxy-guidance", "agent-handoff")]
    roots += ["docs/" + area + "-research.md" for area in ("agent","plugin","proxy","provider")]
    roots += [p.relative_to(ROOT).as_posix() for p in sorted((ROOT / "docs/images").glob("console-*.png"))]
    if flavor == "tdlib":
        roots += TD
    if flavor == "project":
        roots = ALL
    found = {}
    for rel in roots:
        path = ROOT / rel
        if not path.exists():
            raise SystemExit("Missing source " + rel)
        for item in path.rglob("*") if path.is_dir() else [path]:
            key = item.relative_to(ROOT).as_posix()
            if EXCLUDED.intersection(item.relative_to(ROOT).parts):
                continue
            if item.is_symlink() or ROOT not in item.resolve().parents:
                raise SystemExit("Unexpected symlink " + key)
            if not item.is_file():
                continue
            if (item.suffix not in ALLOWED and key != BINARY
                    and item.name not in {"LICENSE", "LICENSE-h264-MIT", "NOTICE", ".gitignore"}):
                raise SystemExit("Unexpected source file " + key)
            if key in found:
                raise SystemExit("Duplicate input " + key)
            found[key] = item
    return found


def upstream_files(folder):
    # The exact Git trees, including public upstream test fixtures, are checked on restore.
    index = folder / "SHA256SUMS"
    files = {"upstream/SHA256SUMS": index}
    for line in index.read_text().splitlines():
        digest, name = line.split("  ")
        if not re.fullmatch(r"(boringssl|tdlib)-[a-f0-9]{40}\.(commit|tar\.gz)", name):
            raise SystemExit("Unexpected archived dependency " + name)
        file = folder / name
        if file.is_symlink() or sha256(file.read_bytes()).hexdigest() != digest:
            raise SystemExit("Bad archive hash " + name)
        files["upstream/" + name] = file
    if len(files) != 5:
        raise SystemExit("Expected two upstream archives with Git commit metadata")
    return files


def write(flavor, output, upstream):
    tree = sources(flavor)
    if flavor == "tdlib":
        tree.update(upstream_files(upstream))
    version = re.search(r'android:versionName="([0-9.]+)-',
                        (ROOT / ('mobile' if flavor == 'tdlib' else 'preview') / 'AndroidManifest.xml').read_text()).group(1)
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, "x") as out:
        for name, item in sorted(tree.items()):
            add_file(out, name, item.read_bytes(), bool(item.stat().st_mode & 0o111))
        if flavor != "project":
            readme = "# illugram Android " + version + "\n\n"
            if flavor == "tdlib":
                readme += "[TDLib 验证版的操作、许可和构建说明](docs/td-guide.md)\n\n"
            readme += "[离线版的操作和构建说明](docs/offline-guide.md)\n"
            add_file(out, "README.md", readme.encode())
    with zipfile.ZipFile(output) as z:
        if z.testzip() or len(z.namelist()) != len(set(z.namelist())):
            raise SystemExit("Container check failed")
        print(flavor, version, len(z.namelist()), "files")
    print(sha256(output.read_bytes()).hexdigest(), output.name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("flavor", choices=["project", "offline", "tdlib"])
    parser.add_argument("output", type=Path, help="new ZIP path outside the source roots")
    parser.add_argument("--upstream", type=Path, default=ROOT / "upstream")
    opts = parser.parse_args()
    write(opts.flavor, opts.output, opts.upstream)
