#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Read-only Mercurygram source and packaging inventory. Does not determine licensing rights."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import xml.etree.ElementTree as ET
from zipfile import ZipFile

PIN = "de8f1c5249ce884b834ccd611c411c0e8afc3dbf"
JNI = "TMessagesProj/jni/"
ASSETS = "TMessagesProj/src/main/assets/"
WIDGET = JNI + "twidget/widget-sandbox/"
LIKELY_BINARY = re.compile(
    r"\.(?:a|so|lib|dll|o|dylib|exe|jar|aar|class|bin|dat|pb|onnx|tflite|gguf|wasm|qbc|"
    r"tzf\.gz|onnx\.gz|bin\.gz|tpar\.gz)$", re.I)
NOTICE = re.compile(r"(^|/)(?:licen[cs]e|copying|notice|third_party_notices)(?:[._-]|$)", re.I)
ARTIFACTS = (
    "org.maplibre.gl:android-sdk:13.8.0", "org.unifiedpush.android:connector:3.3.6",
    "com.stripe:stripe-android:2.0.2", "com.googlecode.mp4parser:isoparser:1.0.6",
    "com.google.zxing:core:3.5.4", "com.google.zxing:zxing-parent:3.5.4",
    "com.neovisionaries:nv-websocket-client:2.14", "org.nanohttpd:nanohttpd:2.3.1")


def git(repo, *args):
    return subprocess.check_output(
        ["git", "--no-optional-locks", "-C", str(repo), *args], text=True).strip()


def sha(stream):
    h = hashlib.sha256()
    for chunk in iter(lambda: stream.read(1 << 18), b""):
        h.update(chunk)
    return h.hexdigest()


def digest(path):
    with path.open("rb") as f:
        return sha(f)


def submodules(repo, reduced=False):
    report = {}
    for line in git(repo, "ls-tree", "-r", "HEAD").splitlines():
        meta, path = line.split("\t", 1)
        if not meta.startswith("160000 ") or not path.startswith((JNI, "TMessagesProj_Modules/")):
            continue
        sub = repo / path
        if reduced and path.startswith(JNI + "twidget/"):
            if sub.is_symlink() or (sub.exists() and any(sub.iterdir())):
                raise SystemExit("Excluded submodule is populated: " + path)
            continue
        if not (sub / ".git").exists():
            raise SystemExit("Missing submodule: " + path)
        pin = meta.split()[2]
        upstream_pin = pin
        if reduced and path == JNI + "tinylid":
            pin = "64739ceb84a49d2b57bf2b017ac5a70cb6659a4f"
        if git(sub, "rev-parse", "HEAD") != pin:
            raise SystemExit("Submodule commit mismatch: " + path)
        rows = {}
        for item in git(sub, "ls-tree", "-rl", "HEAD").splitlines():
            header, name = item.split("\t", 1)
            _, kind, oid, size = header.split()
            if kind == "blob":
                rows[name] = {"git_blob": oid, "bytes": int(size)}
        report[path] = {
            "commit": pin, "upstream_gitlink": upstream_pin, "tracked_blobs": len(rows),
            "root_notice_names": [n for n in rows if "/" not in n and NOTICE.search(n)],
            "selected_binary_filenames": {n: row for n, row in rows.items() if LIKELY_BINARY.search(n)}}
    return report


def inspect_cache(cache, reduced=False):
    result = {}
    elf = runpy.run_path(str(Path(__file__).with_name("audit-apk.py")))["elf_loads"]
    for coordinate in ARTIFACTS:
        if reduced:
            if coordinate.startswith("com.googlecode.mp4parser:"):
                continue  # Replaced by the separate, locally compiled fluxmp4 project.
            coordinate = coordinate.replace(":android-sdk:", ":android-sdk-opengl:")
        folder = cache.joinpath(*coordinate.split(":"))
        entries = []
        result[coordinate] = entries
        for file in sorted(folder.glob("*/*")):
            if file.suffix not in (".aar", ".jar", ".pom"):
                continue
            row = {"file": file.name, "sha256": digest(file)}
            entries.append(row)
            if file.suffix == ".pom":
                root = ET.parse(file)
                row["pom_licenses"] = [
                    {"name": lic.findtext("{*}name"), "url": lic.findtext("{*}url")}
                    for lic in root.findall("{*}licenses/{*}license")]
                continue
            with ZipFile(file) as archive:
                row["notice_names"] = [n for n in archive.namelist() if NOTICE.search(n)]
                row["libraries"] = {}
                for name in archive.namelist():
                    if not name.startswith("jni/") or not name.endswith(".so"):
                        continue
                    abi = name.split("/")[1]
                    data = archive.read(name)
                    record = {"sha256": hashlib.sha256(data).hexdigest()}
                    if abi in {"arm64-v8a", "x86_64"}:
                        record["load_segments"] = elf(data, abi)
                    row["libraries"][name] = record
    return result


def inspect_apk(file, source_assets):
    with ZipFile(file) as archive:
        details = {}
        for info in archive.infolist():
            name = info.filename
            if info.is_dir() or not (name.startswith(("assets/", "lib/")) or NOTICE.search(name)):
                continue
            if name in details:
                raise SystemExit("Duplicate APK entry: " + name)
            with archive.open(info) as member:
                details[name] = sha(member)
        return {
            "sha256": digest(file), "assets_native_notices": details,
            "main_assets_not_found": sorted(set(source_assets) - details.keys()),
            "main_assets_differ": sorted(n for n in source_assets if n in details
                                         and source_assets[n] != details[n])}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=Path)
    parser.add_argument("--gradle-home", type=Path,
                        default=Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")))
    parser.add_argument("--apk", type=Path, help="Optional signed standalone client APK")
    parser.add_argument("--without-widgets", action="store_true", help="Inspect the reduced checkout")
    args = parser.parse_args()
    repo = args.checkout.resolve()
    if git(repo, "rev-parse", "HEAD") != PIN:
        raise SystemExit("Unsupported checkout. Expected " + PIN)
    modules = submodules(repo, args.without_widgets)
    tracked = git(repo, "ls-tree", "-r", "--name-only", "HEAD", "--", ASSETS).splitlines()
    assets = {"assets/" + p[len(ASSETS):]: digest(repo / p) for p in tracked}
    asset_names = {
        "assets/grammars.dat": JNI + "third_party/libprisma/libprisma/grammars.dat"}
    for name in ("renderer", "sandbox", "validator"):
        js = "WidgetJS/" + name + "-bundle.js"
        asset_names["assets/WidgetSandbox/" + js] = (
            WIDGET + "packages/android/widget-sandbox/src/main/assets/" + js)
    checks = {}
    for asset, source in asset_names.items():
        if args.without_widgets and source.startswith(WIDGET):
            checks[asset] = {"source": source, "included_checkout": False,
                             "expected_in_apk": False, "host_sha256": assets[asset]}
            continue
        h = digest(repo / source)
        checks[asset] = {"source": source, "source_sha256": h, "matches_asset": assets[asset] == h}
    evidence = ["build.gradle", "TMessagesProj/build.gradle", "TMessagesProj_App/build.gradle",
                JNI + "CMakeLists.txt", JNI + "rust-bundle/Cargo.toml", JNI + "rust-bundle/Cargo.lock",
                JNI + "twidget/rust/Cargo.toml", JNI + "twidget/rust/Cargo.lock",
                JNI + "tinyasr/models/tinylid.bin.gz", JNI + "tinylid/tinylid.bin.gz"]
    report = {
        "scope": "Pinned Git trees, selected working files and cached Maven artifacts. Not clearance.",
        "host": PIN, "reduced": args.without_widgets,
        "working_file_sha256": {p: digest(repo / p) for p in evidence},
        "pinned_submodules": modules, "main_assets_sha256": assets, "cross_checks": checks,
        "selected_cache_only": inspect_cache(args.gradle_home / "caches/modules-2/files-2.1", args.without_widgets),
        "apk_comparison": inspect_apk(args.apk, assets) if args.apk else None}
    print(json.dumps(report, ensure_ascii=False, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
