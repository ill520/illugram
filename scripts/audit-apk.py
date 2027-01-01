#!/usr/bin/env python3
"""Inspect a signed, standalone Fluxgram APK and optional local Gradle sources."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import runpy
import struct
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
ARCHES = {"arm64-v8a": 183, "x86_64": 62}
PAGE = 16384
# Prefixes are indicators. Class counts do not establish licensing or runtime use.
PREFIXES = (
    "com.google.android.gms", "com.google.firebase", "com.google.mlkit",
    "com.android.billingclient", "com.google.android.play", "com.google.android.recaptcha",
    "com.huawei.hms", "com.stripe", "org.maplibre", "org.unifiedpush.android",
    "org.unifiedpush.android.embedded_fcm_distributor", "org.telegram", "org.fluxgram",
)


def elf_loads(data, abi):
    """Require little-endian ELF64 and audit every PT_LOAD, including non-executable ones."""
    if data[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", data, 18)[0] != ARCHES[abi]:
        raise ValueError("incorrect ELF type or machine for " + abi)
    start, = struct.unpack_from("<Q", data, 32)
    stride, count = struct.unpack_from("<HH", data, 54)
    if stride < 56 or start + stride * count > len(data):
        raise ValueError("invalid ELF program headers")
    loads = []
    for i in range(count):
        kind, _, offset, vaddr, _, size, mem, align = struct.unpack_from(
            "<II6Q", data, start + stride * i)
        if kind == 1:
            if offset + size > len(data) or size > mem:
                raise ValueError("invalid PT_LOAD size")
            ok = align >= PAGE and align & (align - 1) == 0 and (vaddr - offset) % align == 0
            loads.append(dict(index=i, offset=offset, vaddr=vaddr, align=align, ok=ok))
    if not loads:
        raise ValueError("no PT_LOAD")
    return loads


def dex_classes(data):
    """Read class_defs directly. A string reference to an SDK is not a bundled class."""
    if not re.fullmatch(rb"dex\n0(?:3[5-9]|40)\x00", data[:8]):
        raise ValueError("unsupported DEX format")
    strings, string_pos, types, type_pos = struct.unpack_from("<4I", data, 56)
    count, class_pos = struct.unpack_from("<II", data, 96)
    for i in range(count):
        tid, = struct.unpack_from("<I", data, class_pos + 32 * i)
        if tid >= types:
            raise ValueError("invalid DEX type index")
        sid, = struct.unpack_from("<I", data, type_pos + 4 * tid)
        if sid >= strings:
            raise ValueError("invalid DEX string index")
        pos, = struct.unpack_from("<I", data, string_pos + 4 * sid)
        for _ in range(5):  # Skip the ULEB128 length of string_data_item.
            pos += 1
            if data[pos - 1] < 128:
                break
        desc = data[pos:data.index(b"\x00", pos)]
        if not (desc.startswith(b"L") and desc.endswith(b";")):
            raise ValueError("invalid DEX class descriptor")
        yield desc[1:-1].decode("utf-8", "replace").replace("/", ".")


def gradle_deps(repo):
    """Inspect only direct literal coordinates in the two main modules. Never execute Gradle."""
    rows = []
    for module in ("TMessagesProj", "TMessagesProj_App"):
        file = repo / module / "build.gradle"
        code = re.sub(r"/\*.*?\*/", lambda m: "\n" * m[0].count("\n"),
                      file.read_text(encoding="utf-8"), flags=re.S)
        for line, text in enumerate(code.splitlines(), 1):
            match = re.match(r"""\s*(api|implementation|runtimeOnly)\b\s*\(?\s*(?:platform\s*\(\s*)?["']([^"']+:[^"']+)["']""", text)
            if match:
                rows.append(dict(module=module, line=line, scope=match[1], coordinate=match[2]))
    return rows


def check_client_policy(package, tree, apk, sdk):
    if package in {"org.illugram.client", "org.illugram.client.web", "org.illugram.client.beta"}:
        checker = runpy.run_path(str(Path(__file__).with_name("verify-device-client.py")))
        app = checker["check_storage_transport"](tree)

        def dump(*args):
            return subprocess.check_output([sdk / "aapt", "dump", *args]).decode("utf-8", "surrogateescape")

        checker["check_policy_resources"](app, package, dump("--values", "resources", apk),
                                         lambda name: dump("xmltree", apk, name))


def inspect(args):
    select = runpy.run_path(str(Path(__file__).with_name("android_tools.py")))["select_tools"]
    sdk = select(offline=args.profile == "offline")
    apk = args.apk.resolve()
    errors = []

    def tool(name, *options):
        return subprocess.check_output([str(sdk / name), *options, str(apk)], text=True)

    def digest():
        h = hashlib.sha256()
        with apk.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                h.update(chunk)
        return h.hexdigest()

    expected = digest()
    cert = tool("apksigner", "verify", "--print-certs")
    manifest = tool("aapt", "dump", "permissions")
    package = re.search(r"^package:\s*(\S+)", manifest, re.M)
    if not package:
        raise ValueError("missing package")
    permissions = sorted(set(re.findall(r"^uses-permission[^:\n]*:\s+name='([^']+)'", manifest, re.M)))
    tree = subprocess.check_output([str(sdk / "aapt"), "dump", "xmltree", str(apk),
                                    "AndroidManifest.xml"], text=True)
    push_markers = ("com.google.android.gms", "com.google.android.c2dm", "com.google.firebase",
                    "org.unifiedpush.android.embedded_fcm_distributor")
    report = dict(apk=apk.name, sha256=expected, profile=args.profile,
                  certificate_sha256=re.findall(r"certificate SHA-256 digest: (\w+)", cert),
                  package=package[1], permissions=permissions,
                  manifest_push_markers=[m for m in push_markers if m in tree], errors=errors)
    report["zipalign"] = subprocess.run(
        [str(sdk / "zipalign"), "-c", "-P", "16", "4", str(apk)],
        stdout=subprocess.DEVNULL).returncode == 0
    if not report["zipalign"]:
        errors.append("ZIP alignment check failed")
    offline = args.profile == "offline"
    if not offline:
        try:
            check_client_policy(package[1], tree, apk, sdk)
        except ValueError as error:
            errors.append(str(error))
        except subprocess.CalledProcessError:
            errors.append("无法读取安装包的隐私规则，请核对构建工具与资源文件。")
    if offline:
        packages = [s for s in tool("aapt", "dump", "badging").splitlines() if s.startswith("package:")]
        version = re.match(r"package:\s+name='([^']+)'\s+versionCode='([0-9]+)'\s+"
                           r"versionName='([^']+)'(?:\s|$)", packages[0]) if len(packages) == 1 else None
        if not version or version[1] != report["package"]:
            raise ValueError("Cannot verify the offline package version")
        report.update(version_code=version[2], version_name=version[3])
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            errors.append("duplicate ZIP entries")
        dex = sorted(n for n in names if re.fullmatch(r"classes(?:[2-9]|[1-9]\d+)?\.dex", n))
        classes = {name for n in dex for name in dex_classes(archive.read(n))}
        if not classes:
            errors.append("no DEX class definitions")
        report.update(dex=dex, class_count=len(classes), class_prefix_counts={
            p: sum(name.startswith(p + ".") for name in classes) for p in PREFIXES})
        report["fluxgram_activity"] = "org.telegram.ui.FluxgramActivity" in classes
        report["embedded_archives"] = [n for n in names if n.lower().endswith(
            (".jar", ".aar", ".dex", ".apk")) and n not in dex]
        if any(n.lower().endswith((".jks", ".keystore", ".p12", ".pfx")) for n in names):
            errors.append("potential embedded keystore")
        libs = report["native_libraries"] = {}
        for name in sorted(n for n in names if n.endswith(".so")):
            abi = name.split("/")[-2] if "/" in name else ""
            libs[name] = None
            if abi in ARCHES:
                try:
                    loads = libs[name] = elf_loads(archive.read(name), abi)
                    if not all(load["ok"] for load in loads):
                        errors.append("PT_LOAD alignment failed for " + name)
                except (ValueError, struct.error) as exc:
                    errors.append(f"{name}: {exc}")
        report["elf_16k_checked"] = sum(v is not None for v in libs.values())
        notices = {lib: ROOT / "third_party" / lib / "LICENSE" for lib in ("netgram", "tg-digest")}
        if offline:
            notices["GPL-2"] = ROOT / "LICENSE"
            if (package[1] != "org.fluxgram.preview" or permissions or libs or
                    report["embedded_archives"] or report["manifest_push_markers"]):
                errors.append("offline package boundary failed")
            if any(not name.startswith("org.fluxgram.") for name in classes):
                errors.append("unexpected external class definition")
        else:
            if package[1] == "org.fluxgram.preview" or "android.permission.INTERNET" not in permissions:
                errors.append("expected a network-enabled client APK")
            if not any(n.startswith("lib/") for n in libs):
                errors.append("missing client native libraries, check standalone APK")
        report["notices"] = {}
        for lib, source in notices.items():
            path = f"assets/licenses/{lib}.txt" if offline else f"assets/fluxgram/{lib}/LICENSE"
            report["notices"][path] = path in names and archive.read(path) == source.read_bytes()
            if not report["notices"][path]:
                errors.append("missing or modified notice " + path)
    declarations = report["direct_declarations"] = {}
    for index, repo in enumerate(args.source, 1):
        # Retain historical project aliases, never arbitrary checkout paths or folder names.
        alias = repo.name if repo.name in {"Telegram", "Mercurygram", "MercurygramCore"} else None
        label = alias if alias and alias not in declarations else f"source-{index}"
        declarations[label] = gradle_deps(repo)
    if digest() != expected:
        raise ValueError("APK changed during the audit")
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, nargs="?", default=ROOT / "build/Fluxgram-offline.apk")
    parser.add_argument("--profile", choices=("offline", "client"), default="offline")
    parser.add_argument("--source", type=Path, action="append", default=[], help="local checkout, repeatable")
    args = parser.parse_args()
    try:
        report = inspect(args)
    except (OSError, ValueError, KeyError, IndexError, struct.error, subprocess.CalledProcessError,
            zipfile.BadZipFile) as exc:
        print("Audit incomplete. Check the APK, SDK tools and source inputs.",
              type(exc).__name__, file=sys.stderr)
        return 2
    print(json.dumps(report, indent=2, ensure_ascii=False))
    return int(bool(report["errors"]))


if __name__ == "__main__":
    sys.exit(main())
