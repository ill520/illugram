#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Checks the Android JSON Java proof. Run alongside audit-apk.py --profile client."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("audit", ROOT / "scripts/audit-apk.py")
audit = importlib.util.module_from_spec(spec)
spec.loader.exec_module(audit)


def verify(apk, native):
    sdk = Path(os.environ["ANDROID_HOME"])
    ndk = sdk / "ndk/27.2.12479018/toolchains/llvm/prebuilt/linux-x86_64/bin"
    bt = sdk / "build-tools" / os.getenv("BUILD_TOOLS", "35.0.0")
    checks = {}

    def require(key, condition):
        checks[key] = bool(condition)
        if not condition:
            raise ValueError("TD proof failed " + key)

    args = argparse.Namespace(apk=apk, profile="client", source=[])
    info = audit.inspect(args)
    require("signed_aligned_client", not info["errors"])
    require("package", info["package"] == "org.fluxgram.mobile")
    badging = subprocess.check_output([bt / "aapt", "dump", "badging", apk], text=True, encoding="utf-8")
    packages = [line.strip() for line in badging.splitlines() if line.lstrip().startswith("package:")]
    require("single_package", len(packages) == 1)
    fields = {}
    for token in shlex.split(packages[0].removeprefix("package:")):
        key, _, value = token.partition("=")
        if key in ("name", "versionCode", "versionName"):
            require("version_fields", key not in fields and value)
            fields[key] = value
    require("version_fields", fields.get("name") == "org.fluxgram.mobile"
            and re.fullmatch(r"[0-9]+", fields.get("versionCode", "")) and fields.get("versionName"))
    version_code, version_name = fields["versionCode"], fields["versionName"]
    manifest = ET.parse(ROOT / "mobile/AndroidManifest.xml").getroot()
    android = "{http://schemas.android.com/apk/res/android}"
    require("versionCode", version_code == manifest.get(android + "versionCode"))
    require("versionName", version_name == manifest.get(android + "versionName"))
    require("permissions", info["permissions"] == ["android.permission.INTERNET"])
    require("no_nested_archives", not info["embedded_archives"])
    name = "lib/arm64-v8a/libtdjsonjava.so"
    require("single_abi", list(info["native_libraries"]) == [name] and info["elf_16k_checked"] == 1)
    tree = subprocess.check_output([bt / "aapt", "dump", "xmltree", apk, "AndroidManifest.xml"],
                                   text=True, encoding="utf-8")
    for attr in ("allowBackup", "usesCleartextTraffic", "extractNativeLibs"):
        require(attr + "_disabled", re.search(r"android:" + attr + r"\(.*?\)=\(type 0x12\)0x0\b", tree))
    with zipfile.ZipFile(apk) as z:
        require("native_uncompressed", z.getinfo(name).compress_type == zipfile.ZIP_STORED)
        so = native.read_bytes()
        require("native_byte_match", z.read(name) == so)
        require("jni_class_path", b"org/drinkless/tdlib/JsonClient\x00" in so)
        require("jni_registration_literals", all(s + b"\x00" in so for s in
                (b"createClientId", b"send", b"receive", b"execute", b"setLogMessageHandler")))
        sources = ROOT / "mobile/third_party"
        notices = {p.relative_to(sources).as_posix(): p for p in sources.rglob("*") if p.is_file()}
        notices["GPL-3.txt"] = ROOT / "mobile/LICENSE"
        for component in ("netgram", "tg-digest"):
            notices[component + "/LICENSE"] = ROOT / "third_party" / component / "LICENSE"
        pins = dict(line.split("  ")[::-1] for line in
                    (ROOT / "mobile/notices.sha256").read_text(encoding="utf-8").splitlines())
        require("complete_notices_set", len(pins) == 10 and set(notices) == set(pins))
        require("assets_notices_set", sorted(n.removeprefix("assets/fluxgram/") for n in z.namelist()
                                             if n.startswith("assets/fluxgram/") and not n.endswith("/"))
                == sorted(pins))
        for dest, path in sorted(notices.items()):
            require("source/" + dest, hashlib.sha256(path.read_bytes()).hexdigest() == pins[dest])
            require("notice/" + dest, z.read("assets/fluxgram/" + dest) == path.read_bytes())
        dex = [z.read(n) for n in info["dex"]]
        classes = {c for d in dex for c in audit.dex_classes(d)}
        required = {"org.drinkless.tdlib.JsonClient", "org.fluxgram.mobile.ClientActivity",
                    "org.fluxgram.ui.Board", "org.fluxgram.mobile.TdBus",
                    "org.fluxgram.mobile.TdAuth", "org.fluxgram.mobile.Reader",
                    "org.fluxgram.mobile.Conversation", "org.fluxgram.preview.MainActivity"}
        require("expected_classes", required <= classes)
        require("class_origins", all(c.startswith(("org.fluxgram.", "org.drinkless.tdlib.JsonClient"))
                                     for c in classes))
        # Literal checks are regression signals, not a runtime sandbox.
        require("no_outbound_message_literals", all(
            marker + b"\x00" not in d for d in dex for marker in
            (b"sendMessage", b"sendMessageAlbum", b"forwardMessages", b"sendBotStartMessage")))
        require("read_markers", all(any(marker + b"\x00" in d for d in dex)
                                    for marker in (b"viewMessages", b"getChats", b"getChatHistory")))
    readelf = subprocess.check_output([ndk / "llvm-readelf", "-d", "--dyn-syms", "-W", native],
                                      text=True, encoding="utf-8")
    require("jni_entry", re.search(r"\bGLOBAL\s+DEFAULT\s+\d+\s+JNI_OnLoad\b", readelf))
    needed = sorted(set(re.findall(r"Shared library: \[([^\]]+)\]", readelf)))
    require("platform_libraries", bool(needed) and set(needed) <= {
        "libc.so", "libm.so", "liblog.so", "libandroid.so", "libdl.so", "libz.so"})
    return dict(apk=apk.name, sha256=info["sha256"], native_sha256=hashlib.sha256(so).hexdigest(),
                version_code=version_code, version_name=version_name,
                needed=needed, classes=len(classes), checks=checks)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("native", type=Path)
    args = parser.parse_args()
    try:
        print(json.dumps(verify(args.apk, args.native), indent=2))
    except ValueError as error:
        parser.exit(1, f"{error}. Check that the APK and sources are from the same build.\n")
