#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Create a deterministic CycloneDX 1.5 inventory for a verified offline APK."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import runpy
import sys
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PORTS = (("netgram", "Guard"), ("tg-digest", "Inbox"), ("tg-digest", "InboxReview"))


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def hashes(digest):
    return [{"alg": "SHA-256", "content": digest}]


def prop(name, value):
    return {"name": "fluxgram:" + name, "value": str(value)}


def port_component(lib, java, archive, classes):
    notice = ROOT / "third_party" / lib
    source = (notice / "SOURCE.md").read_bytes()
    license_bytes = (notice / "LICENSE").read_bytes()
    text = license_bytes.decode("utf-8")
    require(text.startswith("MIT License") and
            archive.read("assets/licenses/" + lib + ".txt") == license_bytes,
            "Mismatch in " + lib + " license")
    match = re.search(r"https://github\.com/([\w.-]+/[\w.-]+)/tree/([0-9a-f]{40})\)",
                      source.decode("utf-8"))
    require(match and match[1].endswith("/" + lib), "Missing upstream revision for " + lib)
    name = "org.fluxgram.core." + java
    require(name in classes, "Missing port in APK: " + name)
    java_path = "core/src/" + name.replace(".", "/") + ".java"
    return {
        "type": "file", "bom-ref": "port-" + lib + "-" + java,
        "name": java_path, "version": match[2],
        "description": "Java 移植文件。版本标记对应 " + match[1] + " 中所选 MIT 片段的提交。",
        "hashes": hashes(sha((ROOT / java_path).read_bytes())),
        "licenses": [{"license": {"id": "MIT"}}],
        "copyright": next(line for line in text.splitlines() if line.startswith("Copyright")),
        "externalReferences": [{"type": "vcs", "url": match[0][:-1]}],
        "properties": [
            prop("class", name),
            prop("source-binding", "local-source-unverified"),
            prop("excerpt-record", "third_party/" + lib + "/SOURCE.md"),
            prop("excerpt-record-sha256", sha(source)),
            prop("license-sha256", sha(license_bytes)),
        ],
    }


def inventory(apk, report):
    raw = apk.read_bytes()
    digest = sha(raw)
    require(report["sha256"] == digest, "APK changed. Regenerate the audit report first.")
    require(report["profile"] == "offline" and report["package"] == "org.fluxgram.preview"
            and report["errors"] == [] and not report["permissions"] and report["zipalign"]
            and not report["native_libraries"] and not report["embedded_archives"]
            and report["certificate_sha256"], "Expected a passing offline audit")
    # Use the audited bytes even if a concurrent build replaces the APK on disk.
    from io import BytesIO
    with zipfile.ZipFile(BytesIO(raw)) as archive:
        dex = archive.read("classes.dex")
        classes = set(runpy.run_path(str(ROOT / "scripts/audit-apk.py"))["dex_classes"](dex))
        require(report["dex"] == ["classes.dex"] and report["class_count"] == len(classes)
                and all(c.startswith("org.fluxgram.") for c in classes)
                and "org.fluxgram.preview.MainActivity" in classes, "Unexpected DEX contents")
        license_bytes = (ROOT / "LICENSE").read_bytes()
        require(archive.read("assets/licenses/GPL-2.txt") == license_bytes, "GPL notice differs")
        components = [port_component(lib, java, archive, classes) for lib, java in PORTS]
    manifest = ET.parse(ROOT / "preview/AndroidManifest.xml").getroot()
    require(manifest.attrib["package"] == report["package"], "Manifest package differs")
    android = "{http://schemas.android.com/apk/res/android}"
    versioned = "version_name" in report or "version_code" in report
    if versioned:
        require(report.get("version_name") == manifest.attrib[android + "versionName"] and
                report.get("version_code") == manifest.attrib[android + "versionCode"],
                "Offline APK version differs from preview/AndroidManifest.xml. Check the selected source.")
    app = {
        "type": "application", "bom-ref": "fluxgram-offline", "name": "illugram Offline",
        "hashes": hashes(digest),
        "description": "离线 Android APK。三个 Java 文件的摘要来自当前源码，仅核对类名和许可，未证明该 APK 由这些文件构建。范围不含客户端宿主、构建工具和测试依赖。",
        "licenses": [{"expression": "GPL-2.0-or-later AND MIT"}],
        "properties": [
            prop("android-package", report["package"]), prop("dex-sha256", sha(dex)),
            prop("class-count", len(classes)), prop("gpl-notice-sha256", sha(license_bytes)),
            *[prop("signer-certificate-sha256", v) for v in sorted(report["certificate_sha256"])],
        ],
    }
    if versioned:
        app["version"] = report["version_name"]
        app["properties"].append(prop("android-version-code", report["version_code"]))
    else:
        # Older audit records did not inspect APK versions.
        app["properties"].append(prop("apk-version-evidence", "unknown-legacy-report"))
    refs = [c["bom-ref"] for c in components]
    return {
        "bomFormat": "CycloneDX", "specVersion": "1.5", "version": 1,
        "metadata": {"component": app}, "components": components,
        "dependencies": [{"ref": app["bom-ref"], "dependsOn": refs}]
                        + [{"ref": ref, "dependsOn": []} for ref in refs],
    }


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("apk", nargs="?", type=Path, default=ROOT / "build/Fluxgram-offline.apk")
    cli.add_argument("--audit", type=Path, default=ROOT / "docs/validation/modules/offline-audit.json")
    args = cli.parse_args()
    try:
        bom = inventory(args.apk, json.loads(args.audit.read_text(encoding="utf-8")))
    except (KeyError, TypeError, ValueError, OSError, zipfile.BadZipFile, ET.ParseError,
            StopIteration) as exc:
        print("SBOM generation failed:", exc, file=sys.stderr)
        return 1
    print(json.dumps(bom, indent=2, ensure_ascii=False, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
