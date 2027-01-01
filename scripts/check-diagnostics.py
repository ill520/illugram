#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Check the signed network diagnostic APK without installing or running it."""
from pathlib import Path
import hashlib
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile
import zlib

HOME = Path(__file__).resolve().parents[1]
PACKAGE = "org.fluxgram.diagnostics"
CONFIG = "res/xml/network_security_config.xml"
LICENSE = "assets/licenses/GPL-2.txt"
FALSE = "(type 0x12)0x0"
TRUE = "(type 0x12)0xffffffff"


def require(ok, message):
    if not ok:
        raise SystemExit("FAIL " + message)


def run(tool, *args):
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    require(sdk, "set ANDROID_HOME to the Android SDK directory")
    binary = Path(sdk) / "build-tools" / os.environ.get("BUILD_TOOLS", "35.0.0") / tool
    try:
        return subprocess.run([binary, *args], capture_output=True, text=True,
                              encoding="utf-8", check=True, timeout=30).stdout
    except (OSError, subprocess.SubprocessError, UnicodeError):
        # SDK errors may include local paths, signer identities or APK content.
        raise SystemExit("FAIL " + tool + " verification failed, check SDK, JDK and APK") from None


def xmltree(apk, name):
    """Keep attributes scoped to their own element in aapt's compiled XML dump."""
    root = ET.Element("document")
    stack = [(-1, root)]
    for line in run("aapt", "dump", "xmltree", apk, name).splitlines():
        item = line.lstrip()
        if item == "N: android=http://schemas.android.com/apk/res/android":
            continue
        depth = len(line) - len(item)
        while stack[-1][0] >= depth:
            stack.pop()
        parent = stack[-1][1]
        element = re.fullmatch(r"E: ([\w-]+) \(line=\d+\)", item)
        if element:
            stack.append((depth, ET.SubElement(parent, element[1])))
            continue
        attr = re.fullmatch(r'A: ([\w:]+)(?:\(0x[\da-f]+\))?=(.+?)(?: \(Raw: ".*"\))?', item)
        require(attr and attr[1] not in parent.attrib, "unrecognized or duplicate XML attribute")
        parent.set(attr[1], attr[2])
    require(len(root) == 1 and not root.attrib, "invalid XML root")
    return root[0]


def children(node, *tags):
    require(sorted(n.tag for n in node) == sorted(tags), "unexpected compiled XML structure")
    return [node.find(tag) for tag in tags]


def check_manifest(apk):
    perms = run("aapt", "dump", "permissions", apk).strip().splitlines()
    require(perms == ["package: " + PACKAGE, "uses-permission: name='android.permission.INTERNET'"],
            "expected diagnostic package with INTERNET only")
    manifest = xmltree(apk, "AndroidManifest.xml")
    require(manifest.tag == "manifest" and manifest.get("package") == f'"{PACKAGE}"',
            "wrong package")
    sdk, permission, app = children(manifest, "uses-sdk", "uses-permission", "application")
    minimum = re.fullmatch(r"\(type 0x10\)(0x[\da-f]+)", sdk.get("android:minSdkVersion", ""))
    require(not len(sdk) and minimum and int(minimum[1], 16) >= 24,
            "network security config requires API 24 or higher")
    require(not len(permission) and
            permission.attrib == {"android:name": '"android.permission.INTERNET"'},
            "unexpected permission declaration")
    require(app.get("android:allowBackup") == app.get("android:usesCleartextTraffic") == FALSE,
            "backup and cleartext must be disabled")
    activity, = children(app, "activity")
    require(activity.get("android:name") in ('".CheckActivity"', f'"{PACKAGE}.CheckActivity"')
            and activity.get("android:exported") == TRUE, "expected exported CheckActivity")
    launcher, = children(activity, "intent-filter")
    action, category = children(launcher, "action", "category")
    require(not len(action) and not len(category)
            and action.get("android:name") == '"android.intent.action.MAIN"'
            and category.get("android:name") == '"android.intent.category.LAUNCHER"',
            "unexpected launcher filter")
    return app.get("android:networkSecurityConfig", "")


def check_network(apk, reference):
    # Resolve the actual manifest reference. Reject alternate resource configurations.
    require(re.fullmatch(r"@0x[\da-f]{8}", reference), "missing network security reference")
    resources = run("aapt", "dump", "--values", "resources", apk)
    entry = r"^ +resource " + reference[1:] + " "
    name = re.escape(PACKAGE + ":xml/network_security_config")
    path = re.escape(CONFIG)
    require(len(re.findall(entry, resources, re.M)) == 1 and re.search(
        r"^ +config \(default\):\n" + entry + name + r': .*\n +\(string(?:8|16)\) "' + path + r'"$',
        resources, re.M),
            "network security resource mismatch")
    config = xmltree(apk, CONFIG)
    require(config.tag == "network-security-config" and not config.attrib, "network security root")
    base, = children(config, "base-config")
    anchors, = children(base, "trust-anchors")
    certs, = children(anchors, "certificates")
    require(base.attrib == {"cleartextTrafficPermitted": FALSE} and not anchors.attrib
            and not len(certs) and certs.attrib == {"src": '"system"'},
            "expected cleartext disabled and system trust anchors only")


def check_payload(apk):
    expected = {"AndroidManifest.xml", "resources.arsc", "res/drawable/diagnostic.xml",
                CONFIG, LICENSE, "classes.dex"}
    with zipfile.ZipFile(apk) as package:
        names = package.namelist()
        require(len(names) == len(set(names)), "duplicate ZIP members")
        require(expected <= set(names) and all(
            re.fullmatch(r"META-INF/(?:MANIFEST\.MF|[A-Z0-9_-]{1,8}\.(?:SF|RSA|DSA|EC))", name)
            for name in set(names) - expected), "unexpected APK contents or missing required files")
        require(package.testzip() is None, "ZIP checksum")
        require(package.read(LICENSE) == (HOME / "LICENSE").read_bytes(), "GPL-2 license mismatch")
    classes = re.findall(r"Class descriptor\s*:\s*'([^']+)'", run("dexdump", "-f", apk))
    required = {"Lorg/fluxgram/diagnostics/" + name for name in ("CheckActivity", "Probe", "Catalog")}
    require(all(name + ";" in classes for name in required) and
            all(cls[:-1].split("$", 1)[0] in required for cls in classes),
            "missing or unexpected diagnostic DEX definitions")
    return len(classes)


def main():
    require(len(sys.argv) <= 2, "usage: python3 scripts/check-diagnostics.py [APK]")
    if len(sys.argv) == 2:
        apk = Path(sys.argv[1]).resolve()
    elif "FLUXGRAM_DIAGNOSTICS_APK" in os.environ:
        apk = Path(os.environ["FLUXGRAM_DIAGNOSTICS_APK"])
        require(apk.is_absolute() and apk.suffix == ".apk", "use the absolute path of the diagnostic APK")
    else:
        apk = HOME / "diagnostics/build/Fluxgram-network.apk"
    require(apk.is_file(), "diagnostic APK not found")
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    run("apksigner", "verify", apk)
    run("zipalign", "-c", "4", apk)
    check_network(apk, check_manifest(apk))
    count = check_payload(apk)
    require(digest == hashlib.sha256(apk.read_bytes()).hexdigest(), "APK changed during verification")
    print("PASS signed and aligned, INTERNET only, sole exported CheckActivity, backup disabled")
    print("PASS no cleartext, system trust anchors only, one DEX,", count, "diagnostic classes, GPL-2")
    print("SHA256", digest)


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, zipfile.BadZipFile, ValueError, EOFError, zlib.error):
        raise SystemExit("FAIL cannot read APK or project license") from None
