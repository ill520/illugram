#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""CycloneDX 1.5 for the reviewed TDLib source snapshot. Optional APK and native verification."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import runpy
import sys
import xml.etree.ElementTree as ET

TD = "022d60202e446ad1287b9fb68e687c8a0760788b"
SSL = "3dc4b63808921e914a3fb1fa61869abc3938781b"
FIAT = "6ccc6638716d4632304baf1adbb5c47c3a12ea6f"
# Pins cover the two particular source archives and their .commit files, including
# sqlite/sqlite/sqlite3.c, example/java/td_jni.cpp and third_party/fiat.
UPSTREAM = "70e692d7a3f6c1e420f5ca5f5dd9fb397daf38773189a75280923d2249a0c361"
NOTICES = "0a1b5d85fe650dc48030948e77a7eeb5a6eebe354bd6ab1171bf8caa6227c5d4"
WRAPPER = "e92666f288e599d1c55bf5d24774f5e3e890b0999b0629931a7cf627a4323510"


def require(ok, why):
    if not ok:
        raise ValueError(why)


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def index(path, expected, files):
    require(sha(path) == expected, "Unexpected index " + path.name)
    pins = dict(line.split("  ")[::-1] for line in path.read_text().splitlines())
    require(set(pins) == set(files), "Unexpected files in " + path.name)
    for key, item in files.items():
        require(not item.is_symlink() and sha(item) == pins[key], "Mismatch in " + key)
    return pins


def prop(key, value):
    return {"name": "fluxgram:" + key, "value": str(value)}


def component(ref, name, version, description, license_id=None, digest=None, kind="library"):
    obj = {"type": kind, "bom-ref": ref, "name": name, "version": version,
           "description": description, "properties": []}
    if digest:
        obj["hashes"] = [{"alg": "SHA-256", "content": digest}]
    if license_id:
        obj["licenses"] = [{"license": {"id": license_id}}]
    return obj


def inventory(root, upstream, apk=None, native=None):
    archives = {f"{name}-{pin}.{ext}": upstream / f"{name}-{pin}.{ext}"
                for name, pin in [("tdlib", TD), ("boringssl", SSL)] for ext in ("tar.gz", "commit")}
    sums = index(upstream / "SHA256SUMS", UPSTREAM, archives)
    materials = root / "mobile/third_party"
    files = {item.relative_to(materials).as_posix(): item
             for item in materials.rglob("*") if item.is_file()}
    files["GPL-3.txt"] = root / "mobile/LICENSE"
    for lib in ("netgram", "tg-digest"):
        files[lib + "/LICENSE"] = root / "third_party" / lib / "LICENSE"
    notices = index(root / "mobile/notices.sha256", NOTICES, files)
    manifest = ET.parse(root / "mobile/AndroidManifest.xml").getroot()
    require(manifest.attrib["package"] == "org.fluxgram.mobile", "Unexpected package")
    version = manifest.attrib["{http://schemas.android.com/apk/res/android}versionName"]
    version_code = manifest.attrib["{http://schemas.android.com/apk/res/android}versionCode"]
    wrapper = "mobile/vendor/org/drinkless/tdlib/JsonClient.java"
    require(sha(root / wrapper) == WRAPPER, "TDLib wrapper changed")
    script = (root / "scripts/td-native.sh").read_text()
    require("tdpin=" + TD in script and "sslpin=" + SSL in script, "Native pins changed")

    paths = ["mobile/AndroidManifest.xml", "scripts/build-td.sh", "scripts/td-native.sh",
             "scripts/td-cross.sh", "scripts/td-pch.cmake"]
    for folder in ("core/src", "android/src", "preview/src", "mobile/src", "mobile/vendor", "preview/res"):
        group = [f.relative_to(root).as_posix() for f in (root / folder).rglob("*")
                 if f.is_file() and (folder == "preview/res" or f.suffix == ".java")]
        require(group, "Empty input " + folder)
        paths.extend(group)
    manifest_bytes = "".join(sha(root / path) + "  " + path + "\n" for path in sorted(paths)).encode()
    proof = None
    if apk or native:
        require(apk and native, "Provide both --apk and --native")
        proof = runpy.run_path(str(root / "scripts/verify-td.py"))["verify"](apk, native)
        require(proof.get("version_code") == version_code and proof.get("version_name") == version,
                "APK versionCode or versionName differs from mobile/AndroidManifest.xml")
        require(proof["sha256"] == sha(apk) and proof["native_sha256"] == sha(native),
                "Artifacts changed during verification")
    app = component("app", "illugram TDLib", version,
                    ("已核验 APK 及其内嵌原生库。依赖条目按源码输入列出，未证明编译等价性。" if proof else
                     "固定源码输入清单。未检查 APK 或 ELF。") +
                    "不包含开发机工具、设备系统库或全部测试依赖。原文件保留各自许可。",
                    "GPL-3.0-or-later", proof and proof["sha256"], "application")
    app["properties"] = [
        prop("scope", "source-inputs+verified-apk" if proof else "source-inputs"),
        prop("android-package", manifest.attrib["package"]), prop("abi", "arm64-v8a"),
        prop("android-version-code", version_code),
        prop("input-count", len(paths)), prop("input-index-sha256", hashlib.sha256(manifest_bytes).hexdigest()),
        prop("upstream-index-sha256", UPSTREAM), prop("notices-index-sha256", NOTICES),
        *[prop("notice-sha256:" + name, value) for name, value in sorted(notices.items())]]
    nodes = []
    deps = {"app": ["wrapper", "native" if proof else "tdlib", "guard", "inbox", "inboxreview"],
            "tdlib": ["sqlite", "boringssl", "ndk"], "boringssl": ["fiat"], "wrapper": ["tdlib"]}
    if proof:
        binary = component("native", "lib/arm64-v8a/libtdjsonjava.so", version, "APK 内已核对的 JNI 库。",
                           digest=proof["native_sha256"], kind="file")
        binary["properties"] = [prop("system-library", name) for name in proof["needed"]]
        nodes.append(binary)
        deps["native"] = ["tdlib"]
    for ref, name, pin, release, repo, license_id in (
            ("tdlib", "TDLib", TD, "1.8.66", "tdlib/td", "BSL-1.0"),
            ("boringssl", "BoringSSL", SSL, SSL, "google/boringssl", "Apache-2.0")):
        prefix = ref + "-" + pin
        node = component(ref, name, release, "摘要对应上游源码归档。内含组件另列。", license_id,
                         sums[prefix + ".tar.gz"])
        node["properties"] = [prop("source-archive", "upstream/" + prefix + ".tar.gz"),
                              prop("commit", pin), prop("commit-file-sha256", sums[prefix + ".commit"])]
        node["externalReferences"] = [{"type": "vcs", "url": f"https://github.com/{repo}/tree/{pin}"}]
        nodes.append(node)
    nodes.extend([
        component("wrapper", wrapper, "1.8.66", "TDLib Java JSON 接口。", "BSL-1.0", WRAPPER, "file"),
        component("sqlite", "SQLite + SQLCipher community", "3.31.0 + 4.4.0",
                  "TDLib 的 sqlite/sqlite/sqlite3.c。SQLite 原始代码附权利放弃声明。BSD 三条款适用于 SQLCipher 部分。",
                  "BSD-3-Clause", "5a7920630b14e0ac98738124e973b1ee44fda6a5f8e220e155f9c642cff8c225", "file"),
        component("fiat", "Fiat-Crypto", FIAT, "BoringSSL 的 third_party/fiat，版本据 README.chromium。",
                  "Apache-2.0"),
        component("ndk", "Android NDK runtime inputs", "27.2.12479018",
                  "预期采用静态 C++ 运行库。随附 NDK 声明合集，未对所有工具和对象统一指定许可。")])
    for lib, java in (("netgram", "Guard"), ("tg-digest", "Inbox"), ("tg-digest", "InboxReview")):
        record = root / "third_party" / lib / "SOURCE.md"
        match = re.search(r"https://github\.com/[\w.-]+/" + lib + r"/tree/([0-9a-f]{40})\)", record.read_text())
        require(match, "Missing port record")
        path = "core/src/org/fluxgram/core/" + java + ".java"
        port = component(java.lower(), path, match[1], "来自 " + lib + " 的 MIT 片段移植，摘要对应本地文件。",
                         "MIT", sha(root / path), "file")
        port["externalReferences"] = [{"type": "vcs", "url": match[0][:-1]}]
        port["properties"] = [prop("excerpt-record-sha256", sha(record))]
        nodes.append(port)
    for node in nodes:
        if not node["properties"]:
            del node["properties"]
    return {"bomFormat": "CycloneDX", "specVersion": "1.5", "version": 1,
            "metadata": {"component": app}, "components": nodes,
            "dependencies": [{"ref": name, "dependsOn": deps.get(name, [])}
                             for name in ["app"] + [n["bom-ref"] for n in nodes]]}


if __name__ == "__main__":
    sys.dont_write_bytecode = True
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--upstream", type=Path, help="Source tarballs and .commit files")
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--native", type=Path, help="libtdjsonjava.so for verify-td.py")
    args = parser.parse_args()
    folder = args.upstream or args.root / "upstream"
    try:
        result = inventory(args.root.resolve(), folder, args.apk, args.native)
    except ValueError as error:
        parser.exit(1, f"{error}. Check the selected source snapshot and artifacts.\n")
    print(json.dumps(result, sort_keys=True, ensure_ascii=False, indent=2))
