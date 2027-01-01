#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Check a local ARM64 candidate before a physical install. Never contacts the phone."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import xml.etree.ElementTree as ET
import zipfile

# 正式包去掉 .beta 后缀和隔离测试标记，其余要求与真机测试包相同。
RELEASE = os.environ.get("ILLUGRAM_RELEASE") == "1"
PACKAGE = "org.illugram.client" + ("" if RELEASE else ".beta")
MAIN = "lib/arm64-v8a/libtmessages.49.so"
REQUIRED = {"org.telegram.ui." + name for name in (
    "LaunchActivity", "LoginActivity", "DialogsActivity", "ChatActivity",
    "SettingsActivity", "GroupCreateActivity", "ChannelCreateActivity",
    "ContactsActivity", "MainTabsActivity", "IllgramMenuActivity", "FluxgramActivity",
    "IllgramCommandActivity", "CommandDestinations", "BackgroundStatus",
)} | {"org.fluxgram.ui.command." + name for name in (
    "CommandPanel", "CommandTransport", "CommandRoute", "CommandInput", "CommandProtocol",
    "IsolatedEndpoint",
)} | {"org.fluxgram.ui.NativeMenu", "org.fluxgram.ui.ApprovalStorage",
      "org.fluxgram.ui.DraftFiles", "org.fluxgram.core.DraftBook",
      "org.telegram.messenger.NativeLoader"}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def check_report(info, digest):
    require(info.get("package") == PACKAGE and info.get("profile") == "client", "不是独立测试客户端。")
    require(info.get("sha256") == digest, "安装包与审查记录不一致。")
    require(info.get("errors") == [] and info.get("zipalign") is True, "安装包审查或对齐检查失败。")
    sigs = info.get("certificate_sha256")
    require(isinstance(sigs, list) and len(sigs) == 1 and re.fullmatch(r"[a-fA-F0-9]{64}", sigs[0]),
            "需要唯一的测试签名。")
    require(not info.get("manifest_push_markers") and not info.get("embedded_archives"), "请核对嵌入组件。")
    libraries = info["native_libraries"]
    require(MAIN in libraries and all(n.startswith("lib/arm64-v8a/") for n in libraries),
            "缺少 Telegram 主库或含额外架构。")
    require(info.get("elf_16k_checked") == len(libraries), "原生库对齐没有全部核对。")


def check_classes(classes):
    require(REQUIRED <= classes, "缺少原生界面或接入层 " + str(sorted(REQUIRED - classes)))


def parse_tree(tree, *, policy=False):
    """Keep aapt attributes bound to their own element, including nested metadata."""
    root = ET.Element("document")
    stack = [(-1, root)]
    prefix = "A: " if policy else "A: android:"
    for line in tree.splitlines():
        item = line.lstrip()
        if not item.startswith(("E: ", prefix)):
            require(not policy or not item, "隐私资源含未知内容。")
            continue
        depth = len(line) - len(item)
        while stack[-1][0] >= depth:
            stack.pop()
        parent = stack[-1][1]
        if item.startswith("E: "):
            tag = item.split()
            require(len(tag) > 1, "无法识别清单节点。")
            require(not policy or tag[1] != "domain-config", "禁止为单独域名设置明文 HTTP 例外。")
            stack.append((depth, ET.SubElement(parent, tag[1])))
            continue
        attr = re.fullmatch(r'(\w+)(?:\(0x[\da-f]+\))?=(.+?)(?: \(Raw: ".*"\))?', item[len(prefix):])
        require(attr and attr[1] not in parent.attrib, "无法识别清单属性或属性重复。")
        parent.set(attr[1], attr[2])
    require(len(root) == 1 and not root.attrib, "无法确定唯一的 XML 根节点。")
    return root[0]


def manifest_application(tree):
    root = parse_tree(tree)
    apps = root.findall("application") if root.tag == "manifest" else []
    require(len(apps) == 1, "无法确定唯一的应用清单。")
    for entry in root:
        if entry.tag == "permission" or entry.tag.startswith("uses-permission"):
            require(not entry.get("name", "").strip('"').endswith(".permission.MAPS_RECEIVE"),
                    "清单中仍有旧地图权限声明或请求。")
    return apps[0]


def check_storage_transport(tree):
    """Check compiled manifest declarations separately from referenced XML contents."""
    app = manifest_application(tree)
    for name in ("allowBackup", "restoreAnyVersion", "usesCleartextTraffic", "fullBackupContent"):
        require(app.get(name) == "(type 0x12)0x0", f"应用清单必须显式关闭 android:{name}。")
    require("backupAgent" not in app.attrib, "应用不应注册备份代理。")
    for name in ("networkSecurityConfig", "dataExtractionRules"):
        ref = re.fullmatch(r"@0x([0-9a-fA-F]{1,8})", app.get(name, ""))
        require(ref and int(ref[1], 16) != 0, f"android:{name} 必须引用非零资源。")
    for entry in app.iter("meta-data"):
        require(entry.get("name") not in ('"com.google.android.maps.v2.API_KEY"',
                                          '"com.google.android.geo.API_KEY"'),
                "清单中仍含旧地图密钥配置。")
    for entry in app.iter("uses-library"):
        require(entry.get("name") != '"com.google.android.maps"', "清单中仍声明旧地图库。")
    return app


def check_policy_resources(app, package, table, xmltree):
    """Bind both manifest IDs to their sole default resource, even if paths were shortened."""
    expected = {"networkSecurityConfig": "illgram_network_security",
                "dataExtractionRules": "illgram_data_extraction"}
    targets = {app.get(attr)[1:].lower(): package + ":xml/" + name for attr, name in expected.items()}
    require(len(targets) == 2, "两项隐私规则不能共用同一资源。")
    paths = {}
    default = False
    rows = iter(table.splitlines())
    for line in rows:
        line = line.strip()
        if line.startswith("config "):
            default = line == "config (default):"
        if not line.startswith("resource "):
            continue
        fields = line.split(maxsplit=3)
        if len(fields) < 3:
            continue
        ref, name = fields[1].lower(), fields[2].rstrip(":")
        if ref not in targets and name not in targets.values():
            continue
        require(default and ref not in paths and targets.get(ref) == name,
                "隐私资源与清单不匹配或含额外配置。")
        path = re.fullmatch(r'\(string(?:8|16)\) "(res/(?:[a-zA-Z0-9_-]+/)*[a-zA-Z0-9_-]+\.xml)"',
                            next(rows, "").strip())
        require(path, "无法定位隐私资源文件。")
        paths[ref] = path[1]
    require(paths.keys() == targets.keys(), "安装包缺少隐私规则。")

    def rule(attr):
        return parse_tree(xmltree(paths[app.get(attr)[1:].lower()]), policy=True)

    network = rule("networkSecurityConfig")
    require(network.tag == "network-security-config" and not network.attrib and len(network) == 1
            and network[0].tag == "base-config" and not len(network[0])
            and network[0].attrib == {"cleartextTrafficPermitted": "(type 0x12)0x0"},
            "明文 HTTP 必须全部关闭，不能为单独地址放行。")
    data = rule("dataExtractionRules")
    require(data.tag == "data-extraction-rules" and not data.attrib
            and sorted(group.tag for group in data) == ["cloud-backup", "device-transfer"],
            "必须同时关闭云备份与设备迁移。")
    domains = "root file database sharedpref external device_root device_file device_database device_sharedpref".split()
    for group in data:
        require(not group.attrib and len(group) == len(domains)
                and all(e.tag == "exclude" and not len(e) for e in group)
                and all(any(e.attrib == {"domain": f'"{domain}"', "path": '"."'} for e in group)
                        for domain in domains), "备份或迁移规则未排除全部数据。")


def check_manifest(tree, badging, release=RELEASE):
    package = "org.illugram.client" + ("" if release else ".beta")
    require(re.search("^package: name='" + re.escape(package) + "' ", badging, re.M), "包名不符。")
    require(re.search(r"^application-label:'illugram'$", badging, re.M), "安装名称不符。")
    require("org.telegram.messenger.DefaultIcon" in tree and "org.telegram.ui.LaunchActivity" in tree,
            "缺少原生启动入口。")
    app = check_storage_transport(tree)
    disabled = "(type 0x12)0x0"
    markers = [entry for entry in app.findall("meta-data")
               if entry.get("name") == '"org.fluxgram.client.ISOLATED_TEST"']
    if release:
        require("ISOLATED_TEST" not in tree, "正式包不得带隔离测试标记。")
    else:
        require(len(markers) == 1 and markers[0].get("value") == "(type 0x12)0xffffffff"
                and "resource" not in markers[0].attrib, "缺少唯一有效的隔离测试标记。")
    require(app.get("debuggable", disabled) == disabled and "application-debuggable" not in badging,
            "安装包不应开放调试权限。")


def fingerprint(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def test_certificate(apk, selected):
    leaf = "illgram-test-public.der"
    expected = "assets/" + leaf
    names = [name for name in apk.namelist() if Path(name).name == leaf]
    require(not any(Path(name).name in {"test-public.pem", "illgram-test-private.key"}
                    for name in apk.namelist()), "不应打包本机测试目录。")
    if not selected:
        require(not names, "未选择测试接口，安装包却含测试证书。")
        return None
    require(not RELEASE, "正式包不得加入测试证书。")
    directory = Path(selected)
    file = directory / leaf
    require(not directory.is_symlink(), "测试证书目录不能是符号链接。")
    require(names == [expected] and not file.is_symlink() and file.is_file()
            and list(directory.iterdir()) == [file] and 0 < file.stat().st_size <= 4096,
            "需要唯一的测试公开证书。")
    data = file.read_bytes()
    require(data.startswith(b"\x30\x82") and apk.read(expected) == data, "测试证书与构建输入不一致。")
    try:
        result = subprocess.run(["openssl", "x509", "-inform", "DER", "-noout", "-checkend", "0"],
                                input=data, capture_output=True, timeout=8)
    except (OSError, subprocess.TimeoutExpired) as unavailable:
        raise ValueError("请用本机 OpenSSL 核验隔离证书的有效期。") from unavailable
    require(result.returncode == 0, "隔离证书已过期或无法识别，请重新生成测试包。")
    return hashlib.sha256(data).hexdigest()


def verify(path, report, tools):
    digest = fingerprint(path)
    check_report(report, digest)
    signing = subprocess.check_output([tools / "apksigner", "verify", "--print-certs", path], text=True)
    require(re.findall(r"certificate SHA-256 digest: (\w+)", signing) == report["certificate_sha256"],
            "签名与审查记录不符。")
    def aapt(*args):
        return subprocess.check_output([tools / "aapt", "dump", *args], text=True)
    check_manifest(aapt("xmltree", path, "AndroidManifest.xml"), aapt("badging", path))
    spec = importlib.util.spec_from_file_location("audit", Path(__file__).with_name("audit-apk.py"))
    audit = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(audit)
    with zipfile.ZipFile(path) as apk:
        require(apk.testzip() is None, "安装包有损坏的条目。")
        require(not any(Path(n).name in {".env", "API_KEYS", "local.properties"} for n in apk.namelist()),
                "安装包内有本地配置文件。")
        leaf = test_certificate(apk, os.environ.get("ILLGRAM_TEST_ASSETS"))
        classes = {c for n in report["dex"] for c in audit.dex_classes(apk.read(n))}
        check_classes(classes)
    require(digest == fingerprint(path), "核验中安装包发生变化。")
    return dict(package=PACKAGE, sha256=digest, signed=True, debugging=False, backup=False,
                native_routes=sorted(REQUIRED), abi="arm64-v8a", isolated_certificate_sha256=leaf)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("apk", type=Path)
    cli.add_argument("audit", type=Path)
    args = cli.parse_args()
    tools = runpy.run_path(str(Path(__file__).with_name("android_tools.py")))["select_tools"]()
    try:
        print(json.dumps(verify(args.apk, json.loads(args.audit.read_text()), tools), indent=2))
    except (ValueError, OSError, KeyError, TypeError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        raise SystemExit(f"未通过装机前检查，请检查构建和审查记录。{error}") from None
