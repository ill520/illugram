#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Verify the compiled resources actually looked up by the native login page."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import runpy
import struct
import subprocess
import xml.etree.ElementTree as ET
from zipfile import BadZipFile, ZipFile


def require(condition, message):
    if not condition:
        raise ValueError(message)


def localized(blob):
    """Decode the host's length-prefixed, four-byte padded strings."""
    offset = 4
    result = {}
    for _ in range(struct.unpack_from("<I", blob)[0]):
        key, size = struct.unpack_from("<IB", blob, offset)
        offset += 5
        require(size != 255, "语言包长度标志无效")
        if size == 254:
            require(offset + 3 <= len(blob), "语言包长度截断")
            size = int.from_bytes(blob[offset:offset + 3], "little")
            offset += 3
            require(size >= 254, "语言包条目长度编码异常")
        require(key not in result and offset + size <= len(blob), "语言包条目损坏")
        result[key] = blob[offset:offset + size].decode("utf-8")
        end = offset + size
        offset = (end + 3) & ~3
        require(not any(blob[end:offset]), "语言包条目填充异常")
    require(offset == len(blob), "语言包长度异常")
    return result


def fingerprint(apk):
    with apk.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def verify(apk, host):
    digest = fingerprint(apk)
    counts = check_resources(apk, host)
    require(digest == fingerprint(apk), "核验期间安装包发生变化")
    return dict(sha256=digest, **counts)


def check_sign_in_words(words):
    names = ("Waiting Stop Offline AppId Restricted Signup Update Restart Permission Changed Failed "
             "Unsupported Network Proxy Connecting StopTitle StopMessage Continue Cancel Rate Ok").split()
    require(all("IllgramSignIn" + name in words for name in names), "登录提示缺少必要条目")
    for name, text in words.items():
        require(text and re.search(r"[\u4e00-\u9fff]", text), "登录提示缺少中文 " + name)
        local = text.replace("Telegram", "").replace("illugram", "").replace("illgram", "")
        require(not re.search(r"[A-Za-z]|[網絡點開後暫時經請輸驗證碼響應連線號確權標識續錯誤過還會]", local),
                "登录提示混有其他语言或繁体字 " + name)


def expected_words(host):
    relative = "TMessagesProj/src/main/res/values/mg_strings.xml"
    try:
        if host is not None:
            elements = ET.parse(host / relative.replace("values/", "values-zh/")).findall("string")
        else:
            # The local install archive has the reviewed patch, not a user-configured host tree.
            folder = Path(__file__).resolve().parents[1] / "hosts/mercurygram"
            marker = "+++ b/" + relative + "\n"
            elements = []
            for name in ("login-feedback.patch", "login-followup.patch"):
                patch = folder / name
                require(patch.is_file() and not patch.is_symlink(), "缺少本批登录文案补丁。")
                source = patch.read_text(encoding="utf-8")
                require(source.count(marker) == 1, "无法确定登录文案的来源。")
                section = source.split(marker, 1)[1].split("\ndiff --git ", 1)[0]
                elements.extend(ET.fromstring(line[1:]) for line in section.splitlines()
                                if line.startswith("+") and line[1:].lstrip().startswith('<string name="IllgramSignIn'))
    except ET.ParseError:
        raise ValueError("登录文案 XML 无法解析，请核对本批源码。") from None
    pairs = [(item.get("name"), item.text) for item in elements if item.get("name", "").startswith("IllgramSignIn")]
    words = dict(pairs)
    require(len(words) == len(pairs), "登录文案出现重复条目。")
    check_sign_in_words(words)
    return words


def check_resources(apk, host):
    tool = runpy.run_path(str(Path(__file__).with_name("android_tools.py")))["select_tools"]() / "aapt"
    def dump(*args):
        # aapt can print modified UTF-8 for unrelated emoji. Only parse ASCII identifiers here.
        return subprocess.check_output([tool, "dump", *args]).decode("utf-8", "surrogateescape")

    with ZipFile(apk) as archive:
        words = localized(archive.read("assets/localization_en.bin"))
        chinese = localized(archive.read("assets/localization_zh.bin"))
        ids = archive.read("assets/string_resource_ids.bin")
        binding = dict(struct.iter_unpack("<II", ids[4:]))
        require(len(binding) == struct.unpack_from("<I", ids)[0] == (len(ids)-4)//8, "语言映射条数异常")
    resources = dump("--values", "resources", apk)
    labels = {name: int(index, 16) for index, name in re.findall(
        r"spec resource (0x\w+) org\.illugram\.client(?:\.beta)?:(string/\w+|mipmap/ic_launcher):", resources)}
    expected = expected_words(host)
    for name, text in dict(expected, AppName="illugram", AppNameBeta="illugram").items():
        mapped = binding.get(labels.get("string/" + name))
        if name in expected:
            require(text and chinese.get(mapped) == text, "实际中文语言包未匹配 " + name)
            english = words.get(mapped, "")
            require(re.search("[A-Za-z]", english) and not re.search("[一-鿿]", english),
                    "英文登录文案缺失或混有中文 " + name)
        else:
            require(text and words.get(mapped) == text, "实际语言包未匹配 " + name)

    welcome = [f"Page{i}{suffix}" for i in range(2, 7) for suffix in ("Title", "Message")]
    welcome.extend(("StartMessaging", "AccDescrSwitchToDayTheme", "AccDescrSwitchToNightTheme"))
    for name in welcome:
        key = binding.get(labels.get("string/" + name))
        english = words.get(key, "")
        translated = chinese.get(key, "")
        require(re.search("[A-Za-z]", english) and not re.search("[一-鿿]", english),
                "英文欢迎页条目缺失或混有中文 " + name)
        require(re.search("[一-鿿]", translated) and not re.search("[A-Za-z]", translated.replace("Telegram", "")),
                "简中欢迎页条目缺失或混有英文 " + name)
    icon = labels["mipmap/ic_launcher"]
    for name, count in (("auth", 2), ("contacts", 3)):
        paths = re.findall(r":xml/" + name + r": t=[^\n]*\n\s+\(string\d+\) \"(res/[^\" ]+\.xml)\"", resources)
        require(len(paths) == 1, "无法确认系统资源 " + name)
        attrs = dump("xmltree", apk, paths[0])
        icons = re.findall(r"android:(?:icon|smallIcon)\(0x\w+\)=@(0x\w+)", attrs)
        require([int(i, 16) for i in icons] == [icon] * count, "系统图标不一致 " + name)
    return dict(labels=len(expected), identity_strings=2, account_and_contact_icons=5)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("apk", type=Path)
    cli.add_argument("host", type=Path)
    args = cli.parse_args()
    try:
        print(json.dumps(verify(args.apk, args.host), ensure_ascii=False))
    except (ValueError, KeyError, struct.error, OSError, BadZipFile, ET.ParseError, subprocess.CalledProcessError) as error:
        raise SystemExit("登录资源未通过检查，请核对同一版本的 APK 与源码。" + str(error)) from None
