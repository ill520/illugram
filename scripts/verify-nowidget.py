#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Audit a signed standalone Fluxgram client, optionally checking its patched host tree."""
import argparse
import gzip
import hashlib
import io
import json
from pathlib import Path
import re
import runpy
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile
import zlib

AUDIT = runpy.run_path(str(Path(__file__).with_name("audit-apk.py")))
# Measured on de8f1c5249ce884b834ccd611c411c0e8afc3dbf, independent of --source.
BUNDLES = {
    "renderer-bundle.js": "4aabfd55e7b90bf7cbaa674ef09213a4ec374de83940487658053fda4c4e7d3c",
    "sandbox-bundle.js": "7bd958ecde00e29c42d4628c233a639cac606fcd583b43a79fdd092920c27971",
    "validator-bundle.js": "4353298568de0dc879144e6400ce36f6dc0df1364a791eda18ef9ed8c9e4ae85",
}
ANDROID = "{http://schemas.android.com/apk/res/android}"
LAUNCH = "org.telegram.ui.LaunchActivity"
DESKTOP = {
    ("receiver", f"org.telegram.messenger.{group}WidgetProvider")
    for group in ("Chats", "Contacts")
} | {
    ("service", f"org.telegram.messenger.{group}WidgetService")
    for group in ("Chats", "Contacts")
} | {
    ("activity", f"org.telegram.ui.{group}WidgetConfigActivity")
    for group in ("Chats", "Contacts")
}
REQUIRED = {LAUNCH, "org.telegram.ui.FluxgramActivity", "org.telegram.ui.ChatActivity"}
REQUIRED.update(name for _, name in DESKTOP)
BLOCKED = re.compile(r"(?:^|\.)(?:WidgetEngineService|WidgetEnginePreload|WidgetConformanceActivity)(?:\$.*)?$")
ADAPTER = re.compile(
    r"(?:^|\.)twidget\.|(?:^|\.)(?:WidgetSandbox\w*|WidgetClientNative|WidgetEngine\w*|"
    r"WidgetConformanceActivity|WidgetInlinePreview|BotProfileWidget\w*|RichWidgetBlock)(?:\$.*)?$"
)
ARCHIVE = (".zip", ".apk", ".apks", ".aab", ".aar", ".jar", ".dex", ".odex", ".vdex",
           ".rar", ".7z", ".tar", ".tgz", ".tar.gz", ".tar.xz", ".tar.bz2")


def aapt_manifest(apk):
    sdk = runpy.run_path(str(Path(__file__).with_name("android_tools.py")))["select_tools"]()
    text = subprocess.check_output([str(sdk / "aapt"), "dump", "xmltree", str(apk),
                                    "AndroidManifest.xml"], text=True)
    stack = []
    for line in text.splitlines():
        element = re.match(r"^(\s*)E: ([^\s(]+)", line)
        if element:
            depth = len(element[1])
            while stack and depth <= stack[-1][0]:
                stack.pop()
            node = ET.Element(element[2])
            if stack:
                stack[-1][1].append(node)
            stack.append((depth, node))
            continue
        attr = re.match(r"^\s*A: (?:[^:= ]+:)?([\w.-]+)(?:\(0x[0-9a-fA-F]+\))?=(.*)", line)
        if attr and stack:
            value = attr[2].split(' (Raw: ', 1)[0].strip('"')
            stack[-1][1].set(ANDROID + attr[1], value)
    if not stack or stack[0][1].tag != "manifest":
        raise ValueError("unrecognized aapt XML tree")
    return stack[0][1]


def manifest_checks(root, package, errors, origin):
    app = root.find("application")
    if app is None:
        raise ValueError(origin + " missing application")
    disabled = {"false", "(type 0x12)0x0"}

    def name(node, key="name"):
        value = node.get(ANDROID + key, "")
        return package + value if value.startswith(".") else value

    def has(node, path, expected):
        return any(name(item) == expected for item in node.findall(path))

    # aapt_manifest normalizes unqualified fields such as "split" to ANDROID.
    # Optional split metadata and splitTypes alone do not imply a dependency.
    enabled = {"true", "1", "(type 0x12)0xffffffff", "(type 0x12)0x1"}
    if (root.get("split") or root.get(ANDROID + "split")
            or root.get(ANDROID + "isSplitRequired") in enabled
            or root.get(ANDROID + "requiredSplitTypes", "").strip()
            or any(name(item) for item in root.findall("uses-split"))
            or any(name(item) == "com.android.vending.splits.required"
                   and item.get(ANDROID + "value") in enabled for item in app.findall("meta-data"))):
        errors.append(origin + " is a split APK or requires additional splits")

    forbidden = sorted({v for item in app.iter() for v in item.attrib.values() if BLOCKED.search(v)})
    components = {}
    launchers = []
    for item in app:
        if item.get(ANDROID + "enabled") in disabled:
            continue
        value = name(item)
        components[item.tag, value] = item
        target = name(item, "targetActivity") if item.tag == "activity-alias" else value
        if (item.tag in {"activity", "activity-alias"} and target == LAUNCH
                and item.get(ANDROID + "exported") not in disabled):
            for intent in item.findall("intent-filter"):
                if (has(intent, "action", "android.intent.action.MAIN")
                        and has(intent, "category", "android.intent.category.LAUNCHER")):
                    launchers.append(value)
    missing = []
    for kind, value in sorted(DESKTOP):
        item = components.get((kind, value))
        if item is None:
            missing.append(value)
        elif kind == "receiver" and not (
                any(name(meta) == "android.appwidget.provider" and meta.get(ANDROID + "resource")
                    for meta in item.findall("meta-data")) and
                has(item, "intent-filter/action", "android.appwidget.action.APPWIDGET_UPDATE")):
            missing.append(value + " provider metadata/update action")
        elif kind == "activity" and not has(
                item, "intent-filter/action", "android.appwidget.action.APPWIDGET_CONFIGURE"):
            missing.append(value + " configure action")
    if forbidden:
        errors.append(origin + " still declares " + ", ".join(forbidden))
    if missing:
        errors.append(origin + " missing desktop widgets: " + ", ".join(missing))
    if not launchers or ("activity", LAUNCH) not in components or app.get(ANDROID + "enabled") in disabled:
        errors.append(origin + " missing enabled launcher for " + LAUNCH)
    return dict(forbidden=forbidden, launchers=launchers, missing_desktop_components=missing)


def inspect_methods(data, class_index):
    """Yield (method index, access flags) from both encoded_method lists for one class_def."""
    methods, method_table, _, class_table = struct.unpack_from("<4I", data, 88)
    base = class_table + class_index * 32
    owner, = struct.unpack_from("<I", data, base)
    pos, = struct.unpack_from("<I", data, base + 24)
    if not pos:
        return

    def uleb():
        nonlocal pos
        value = 0
        for shift in range(0, 35, 7):
            b = data[pos]
            pos += 1
            if shift == 28 and b > 15:
                raise ValueError("invalid DEX ULEB128")
            value |= (b & 127) << shift
            if b < 128:
                return value

    static, instance, direct, virtual = uleb(), uleb(), uleb(), uleb()
    if static + instance > (len(data) - pos) // 2 or direct + virtual > methods:
        raise ValueError("invalid DEX class_data size")
    for _ in range(static + instance):
        uleb()  # field_idx_diff
        uleb()  # access_flags
    for count in (direct, virtual):
        idx = 0
        for _ in range(count):
            idx += uleb()
            flags = uleb()
            uleb()  # code_off
            if idx >= methods or struct.unpack_from("<H", data, method_table + idx * 8)[0] != owner:
                raise ValueError("invalid DEX method owner")
            yield idx, flags


def dex_checks(archive, names, errors):
    seen, adapters, natives = set(), [], []
    inspected = 0
    for dex in names:
        data = archive.read(dex)
        for index, name in enumerate(AUDIT["dex_classes"](data)):
            if name in seen:
                errors.append("duplicate DEX class: " + name)
            seen.add(name)
            if not ADAPTER.search(name):
                continue
            adapters.append(name)
            for method, flags in inspect_methods(data, index):
                inspected += 1
                if flags & 0x100:  # ACC_NATIVE
                    natives.append({"dex": dex, "class": name, "method_idx": method})
    missing = sorted(REQUIRED - seen)
    if missing:
        errors.append("missing required DEX classes: " + ", ".join(missing))
    if natives:
        errors.append("widget adapters still define ACC_NATIVE methods")
    return dict(required=sorted(REQUIRED), missing=missing, adapter_count=len(adapters),
                adapters=sorted(adapters), checked_methods=inspected, native_methods=natives)


def fingerprint(stream, limit=None):
    digest = hashlib.sha256()
    head = tail = b""
    size = 0
    for chunk in iter(lambda: stream.read(1 << 20), b""):
        if not head:
            head = chunk[:512]
        tail = (tail + chunk[-65557:])[-65557:]
        size += len(chunk)
        if limit and size > limit:
            raise ValueError("oversize nested gzip stream")
        digest.update(chunk)
    return head, tail, digest.hexdigest(), size


def zip_checks(archive, dex, errors):
    matches, bad_paths, embedded = [], [], []
    total = 0
    for info in archive.infolist():
        name = info.filename
        path = name.replace("\\", "/").casefold()
        parts = path.rstrip("/").split("/")
        leaf = parts[-1]
        if ("widgetsandbox" in parts or "widgetjs" in parts or "widget-sandbox" in parts
                or leaf.startswith("libtwidget") or any(leaf.startswith(n) for n in BUNDLES)
                or ".." in parts or path.startswith("/") or info.orig_filename != name):
            bad_paths.append(name)
        with archive.open(info) as stream:
            head, tail, digest, size = fingerprint(stream)
            total += size
        fingerprints = [(head, tail, digest)]
        # OkHttp and Android assets can use gzip for single data files.
        if head.startswith(b"\x1f\x8b\x08"):
            with archive.open(info) as stream, gzip.GzipFile(fileobj=stream) as gz:
                fingerprints.append(fingerprint(gz, 128 << 20)[:3])
        for depth, (head, tail, digest) in enumerate(fingerprints):
            # A ZIP central directory may follow a non-ZIP prefix. Check the EOCD as well as magic.
            if ((name not in dex and (leaf.endswith(ARCHIVE) or head.startswith((b"dex\n", b"cdex"))))
                    or head.startswith((b"PK\x03\x04", b"PK\x05\x06", b"PK\x07\x08", b"7z\xbc\xaf\x27\x1c",
                                        b"Rar!\x1a\x07", b"!<arch>\n", b"\xfd7zXZ\x00", b"BZh",
                                        b"\x28\xb5\x2f\xfd"))
                    or (depth and head.startswith(b"\x1f\x8b\x08"))
                    or head[257:262] == b"ustar" or zipfile.is_zipfile(io.BytesIO(tail))):
                embedded.append(name)
            for bundle, known in BUNDLES.items():
                if known == digest:
                    matches.append(dict(path=name, original=bundle, sha256=digest, gzip=bool(depth)))
    embedded = sorted(set(embedded))
    if bad_paths:
        errors.append("widget assets, libraries or unsafe ZIP paths present")
    if matches:
        errors.append("historical widget bundle bytes present")
    if embedded:
        errors.append("embedded archive or extra DEX present")
    return dict(entries=len(archive.infolist()), uncompressed_bytes=total,
                blocked_paths=bad_paths, known_hashes=BUNDLES, hash_matches=matches,
                embedded_archives=embedded)


def source_checks(repo, errors):
    main = repo / "TMessagesProj/src/main"
    tree = ET.parse(main / "AndroidManifest.xml").getroot()
    manifest = manifest_checks(tree, "org.telegram.messenger", errors, "source manifest")
    java = main / "java/org/telegram"
    adapters = java / "utils/twidget"
    bad = []
    for file in sorted(adapters.rglob("*")):
        if not file.is_file() or file.suffix not in {".java", ".kt"}:
            continue
        code = re.sub(r"/\*.*?\*/|//[^\n]*", "", file.read_text(encoding="utf-8"), flags=re.S)
        if re.search(r'\b(?:native\s+[\w.\[\]]+|external\s+fun)\s+\w+\s*\(|loadLibrary\s*\(\s*"twidget"', code):
            bad.append(file.name)
    session = (adapters / "WidgetSandboxSession.java").read_text(encoding="utf-8")
    disabled = bool(re.search(r"boolean disabledByConfig\(\)\s*\{\s*return true;\s*\}", session))
    filters = {}
    for name in ("build.gradle", "TMessagesProj/build.gradle"):
        rules = (repo / name).read_text(encoding="utf-8")
        filters[name] = any(all("!" + part in line for part in ("WidgetSandbox", "WidgetJS", *BUNDLES))
                            for line in rules.splitlines() if "ignoreAssetsPattern" in line)
    scripts = {}
    for name in BUNDLES:
        source = main / "assets/WidgetSandbox/WidgetJS" / name
        scripts[name] = hashlib.sha256(source.read_bytes()).hexdigest() if source.is_file() else None
    if bad or not disabled or not all(filters.values()):
        errors.append("source has active widget bindings, session gate or asset filter mismatch")
    return dict(path=str(repo), manifest=manifest, potential_active_bindings=bad,
                session_disabled=disabled, asset_filters=filters, source_bundle_hashes=scripts)


def verify(apk, repo):
    base = argparse.Namespace(apk=apk, profile="client", source=[repo] if repo else [])
    report = AUDIT["inspect"](base)
    errors = report["errors"]
    manifest = manifest_checks(aapt_manifest(apk), report["package"], errors, "APK manifest")
    with zipfile.ZipFile(apk) as archive:
        members = zip_checks(archive, set(report["dex"]), errors)
        classes = dex_checks(archive, report["dex"], errors)
    report["nowidget"] = dict(manifest=manifest, zip=members, dex=classes)
    if repo:
        report["nowidget"]["source"] = source_checks(repo, errors)
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--source", type=Path, help="optional patched MercurygramCore checkout")
    args = parser.parse_args()
    try:
        report = verify(args.apk.resolve(), args.source.resolve() if args.source else None)
    except (OSError, ValueError, IndexError, KeyError, RuntimeError, ET.ParseError, EOFError,
            struct.error, subprocess.CalledProcessError, zipfile.BadZipFile, zlib.error) as exc:
        print("Audit incomplete:", exc, file=sys.stderr)
        return 2
    print(json.dumps(report, indent=2, ensure_ascii=False))
    return int(bool(report["errors"]))


if __name__ == "__main__":
    sys.exit(main())
