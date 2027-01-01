#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""检查已叠加的宿主资源、生成的二进制语言包及安装包。"""
import argparse
from collections import Counter
from pathlib import Path
import re
import runpy
import struct
import subprocess
import xml.etree.ElementTree as ET
import zipfile

HERE = Path(__file__).resolve().parent
decode = runpy.run_path(str(HERE / "verify-login.py"))["localized"]
HAN = re.compile(r"[\u3400-\u9fff]")
UNCHANGED = {"illugram", "illgram", "Tor", "UnifiedPush", "Snowflake", "DuckDuckGo", "Yandex",
             "OpenStreetMap", "https://your-mozhi-instance.example"}
TERMS = set("""AI Base Base64url Bergamot Desktop DuckDuckGo F-Droid FCM GetBridgesBot GitHub
Google HTTP HTTPS ID IP JSON MIT MTProto Mac Mercurygram MiB Mozhi Offline OpenStreetMap Play
Qwen3-0.6B Roboto Small Snowflake Telegram Tiny Tor Translator UnifiedPush VAPID WebPush WebTunnel
Whisper Yandex bridges.torproject.org dev.davidv.translator emoji.pack fbclid gclid https igsh
illgram illugram ntfy ntfy.sh obfs4 t.me tg utm v1 webtunnel your-mozhi-instance.example zip yyyy M d""".split())
FORMAT = re.compile(r"%(?:(\d+)\$)?([-#+ 0,(<]*\d*(?:\.\d+)?)([tT][a-zA-Z]|[bBhHsScCdoxXeEfgGaA%n])")


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def arguments(key, text):
    """保留参数序号、类型、次数和字面百分号。允许显式编号换序。"""
    result = Counter()
    cursor = implicit = previous = 0
    while (start := text.find("%", cursor)) != -1:
        match = FORMAT.match(text, start)
        require(match, "无效占位符 " + key)
        number, flags, kind = match.groups()
        cursor = match.end()
        if kind in ("%", "n"):
            require(not number and not flags, "无效转义 " + key)
            result[0, kind] += 1
            continue
        if "<" in flags:
            require(previous and not number, "无效参数引用 " + key)
        elif number:
            previous = int(number)
            require(previous > 0, "无效参数序号 " + key)
        else:
            implicit += 1
            previous = implicit
        result[previous, kind] += 1
    return result


def pair(key, english, chinese):
    require(english.strip() and chinese.strip(), "空文案 " + key)
    require(not HAN.search(english), "英文混入中文 " + key)
    require(HAN.search(chinese) or chinese == english in UNCHANGED or
            (key == "IllgramUiformatDateAtTime" and chinese == "%1$s %2$s"), "缺少中文 " + key)
    require(arguments(key, english) == arguments(key, chinese), "占位符不一致 " + key)
    terms = re.findall(r"[A-Za-z][A-Za-z0-9.-]*", FORMAT.sub("", chinese))
    require(all(term.rstrip(".") in TERMS for term in terms), "中文混入英文或未登记的专名 " + key)
    for token in ("\n", "**"):
        require(english.count(token) == chinese.count(token), "换行或强调标记不一致 " + key)


def read_xml(file):
    result = {}
    for node in ET.parse(file).getroot():
        key = node.get("name", "")
        require(node.tag == "string" and key.isidentifier() and not len(node),
                "宿主只打包纯文本 string，复数请用 _one 和 _other 等后缀 " + key)
        require(key not in result, "重复条目 " + key)
        raw = node.text or ""
        require(not re.search(r"""\\[^n"'\\]|\\$""", raw), "无效转义 " + key)
        # 和 TelegramStringsTask.normalizeXmlString 一致。
        result[key] = raw.replace("\\n", "\n").replace("\\", "").replace("&lt;", "<")
    return result


def compare(en, zh):
    require(en and en.keys() == zh.keys(), "双语键不一致 " + ", ".join(sorted(en.keys() ^ zh.keys())[:6]))
    for key in en:
        pair(key, en[key], zh[key])
        plural = re.fullmatch(r"(.+)_(zero|one|two|few|many|other)", key)
        if plural:
            require(plural[1] + "_other" in en, "缺少复数回退 " + key)


def key_hash(name):
    value = 0
    for char in name:
        value = (31 * value + ord(char)) & 0xffffffff
    return value


LITERAL = r'"((?:[^"\\\n]|\\.)*)"'
JAVA_TOKEN = re.compile(LITERAL + r"""|'(?:[^'\\\n]|\\.)*'|(?P<comment>//[^\n]*|/\*[\s\S]*?\*/)""")
PICK = re.compile(r'UiText\.pick\(\s*' + LITERAL + r',\s*' + LITERAL + r'\)')
SUFFIX = re.compile(r'UiText\.suffix\([^,\n]+,\s*' + LITERAL + r',\s*' + LITERAL + r',\s*' + LITERAL + r'\)')
MENU = re.compile(r'\b[A-Z_]+\(' + LITERAL + r',\s*' + LITERAL + r'\)')

# 分类页的卡片标题，所属分类后面紧跟一对中英文。
CARD = re.compile(r'\b[A-Z_]+\((?:Section\.)?[A-Z]+,\s*' + LITERAL + r',\s*' + LITERAL + r'(?=,)')


def strip_comment(match):
    """保留字符串、字符常量及原行号，注释按空白处理。"""
    if match.group("comment") is None:
        return match.group()
    return " " + "\n" * match.group().count("\n")


def join_pick(match):
    """只合并已配成对的两个字符串，把换行留在调用末尾以保留后续诊断行号。"""
    call = match.group()
    if "\n" not in call:
        return call
    zh, en = match.groups()
    return f'UiText.pick("{zh}", "{en}")' + "\n" * call.count("\n")


def java_words(name, text):
    """只查显示端。路由协议、隔离测试用的原始指令不属于界面翻译。"""
    checked = 0
    text = PICK.sub(join_pick, JAVA_TOKEN.sub(strip_comment, text))
    # 原生设置的枚举行是两个中英对，组名及按语言选择的行是一对。
    if name == "HomeFilterTabs.java":
        rows = re.findall(r'String\[\] (?:ZH|EN) = \{([^}]+)\}', text)
        require(len(rows) == 2, "缺少首页筛选的双语数组")
        zh, en = (re.findall(LITERAL, values) for values in rows)
        require(len(zh) == len(en) == 6, "首页筛选中英文数量不一致")
        for cn, english in zip(zh, en):
            pair(name, english, cn)
        checked += len(zh)
        text = re.sub(r'String\[\] (?:ZH|EN) = \{[^}]+\}', '', text)
    for number, line in enumerate(text.splitlines(), 1):
        if name == "IsolatedEndpoint.java" and "prompts.put(" in line:
            continue
        location = f"{name} 第 {number} 行"
        patterns = [PICK, SUFFIX]
        if name in ("NativeMenu.java", "SettingsRegistry.java"):
            patterns.append(MENU)
        if name == "SettingsHub.java":
            patterns.append(CARD)
        if name in ("SettingsRegistry.java", "HomeFilterTabs.java", "DialogsActivity.java", "SettingsActivity.java") and HAN.search(line):
            patterns.append(re.compile(r'\?\s*' + LITERAL + r'\s*:\s*' + LITERAL))
        if name == "SettingsRegistry.java" and re.match(r'^\s*[A-Z_0-9]+\([A-Z_]+,', line):
            values = re.findall(LITERAL, line)
            if line.lstrip().startswith("B8_"):
                # 开关键、两对中英文、负责文件和测试模块。缺字段时不能按旧格式回退。
                require(len(values) == 7 and re.fullmatch(r"[a-z][a-z0-9_]*", values[0])
                        and re.fullmatch(r"[A-Za-z]\w*\.java", values[-2])
                        and re.fullmatch(r"[a-z][a-z0-9_]*", values[-1]), "设置登记字段不完整 " + location)
                values = values[1:5]
            elif values and values[-1].endswith(".java"):
                values.pop()
            require(len(values) in (4, 5), "设置缺少一组中英文 " + location)
            for cn, en in zip(values[-4::2], values[-3::2]):
                pair(location, en, cn)
                checked += 1
            continue
        for pattern in patterns:
            for match in pattern.finditer(line):
                zh, *translations = match.groups()
                if zh == "AI" and translations == ["AI"]:
                    continue
                for en in translations:
                    if (zh, en) == ("）", ")"):
                        continue
                    pair(location, en.replace("\\n", "\n"), zh.replace("\\n", "\n"))
                checked += 1
            line = pattern.sub("localized", line)
        for value in re.findall(LITERAL, line):
            require(not HAN.search(value), "未配英文 " + location)
        require(not re.search(r'\b(?:setText|setTitle|setMessage|setContentDescription|setHint|toast|warn|hint)'
                              r'\(\s*"(?!(?:illugram|illgram|AI)")(?=[a-zA-Z])', line), "未配中文 " + location)
    return checked


def java_sources(project):
    count = 0
    for module in ("android", "integration", "hosts/mercurygram"):
        folder = project / module / "src"
        require(folder.is_dir(), "缺少 Java 扩展目录 " + module)
        for path in folder.rglob("*.java"):
            if path.name not in ("UiText.java", "CommandRoute.java"):
                count += java_words(path.name, path.read_text())
    require(count, "没有发现双语 Java 文案")
    return count


def installed_java(host, project):
    java = host / "TMessagesProj/src/main/java"
    for module in ("android", "integration", "hosts/mercurygram"):
        base = project / module / "src"
        for path in base.rglob("*.java"):
            target = java / path.relative_to(base)
            require(target.is_file() and target.read_bytes() == path.read_bytes(),
                    "安装的 Java 与扩展源码不一致 " + path.name)
    files = list((java / "it/belloworld/mercurygram").rglob("*.java"))
    require(files, "没有找到宿主扩展源码")
    for name in ("ContactsActivity", "DialogsActivity", "SessionsActivity", "PrivacySettingsActivity",
                 "Cells/ChatMessageCell"):
        files.append(java / "org/telegram/ui" / (name + ".java"))
    count = 0
    for path in files:
        text = path.read_text()
        count += java_words(path.name, text)
        if path.name in ("MercurygramSettingsActivity.java", "MgUnifiedPushSettingsActivity.java"):
            require("R.string.IllgramUi" in text, "通用按钮未接入双语 " + path.name)
    return count


def sources(host):
    main = host / "TMessagesProj/src/main"
    languages = {}
    for tag, directory in (("en", "values"), ("zh", "values-zh")):
        root = main / "res" / directory
        words = read_xml(root / "mg_strings.xml")
        for path in (root / "strings.xml", host / "TMessagesProj_App/src/main/res" / directory / "strings.xml",
                     host / "TMessagesProj_App/src/main/res" / directory / "mg_strings.xml"):
            if path.is_file():
                conflicts = words.keys() & {e.get("name") for e in ET.parse(path).findall("string")}
                require(not conflicts, "语言包合并时重复 " + ", ".join(sorted(conflicts)[:3]))
        languages[tag] = words
    compare(**languages)
    en = languages["en"]
    require(len(en) >= 326 and sum(k.startswith("IllgramSignIn") for k in en) >= 21, "基线扩展文案缺失")
    require(len({key_hash(k) for k in en}) == len(en), "资源名称哈希冲突")
    java = main / "java/org/telegram/messenger"
    index = (java / "IllgramStrings.java").read_text()
    entries = re.findall(r'^\s*add\(R\.string\.(\w+), "(\w+)"\);', index, re.M)
    require(Counter(entries) == Counter((k, k) for k in en), "扩展名称和资源 ID 索引不一致")
    code = (java / "LocaleController.java").read_text()
    require("extensionString(key, stringRes)" in code and "extensionString(key, 0)" in code,
            "语言解析没有接入扩展词条")
    return languages


def check_pack(blob, expected, tag):
    actual = decode(blob)
    require(list(actual) == sorted(actual), "二进制语言包顺序错误 " + tag)
    for name, value in expected.items():
        require(actual.get(key_hash(name)) == value, "二进制语言包缺失或内容不符 " + tag + "/" + name)


def check_bindings(blob, labels, names):
    ids = dict(struct.iter_unpack("<II", blob[4:]))
    require(len(ids) == struct.unpack_from("<I", blob)[0] == (len(blob) - 4) // 8, "资源 ID 表损坏")
    for key in names:
        require(ids.get(labels.get(key)) == key_hash(key), "安装包资源 ID 不匹配 " + key)


def binaries(languages, generated, apk):
    if generated:
        for tag, expected in languages.items():
            check_pack((generated / f"localization_{tag}.bin").read_bytes(), expected, tag)
    if not apk:
        return
    with zipfile.ZipFile(apk) as archive:
        counts = Counter(archive.namelist())
        for tag, expected in languages.items():
            path = f"assets/localization_{tag}.bin"
            require(counts[path] == 1, "安装包语言包缺失或重复 " + tag)
            check_pack(archive.read(path), expected, tag)
        if generated:
            for file in generated.glob("localization_*.bin"):
                path = "assets/" + file.name
                require(counts[path] == 1 and archive.read(path) == file.read_bytes(),
                        "生成文件与安装包不一致 " + file.name)
        path = "assets/string_resource_ids.bin"
        require(counts[path] == 1, "安装包资源 ID 表缺失或重复")
        bindings = archive.read(path)
    tool = runpy.run_path(str(HERE / "android_tools.py"))["select_tools"]() / "aapt"
    output = subprocess.check_output([tool, "dump", "resources", apk], stderr=subprocess.PIPE)
    labels = {name: int(rid, 16) for rid, name in re.findall(
        r"spec resource (0x\w+) [\w.]+:string/(\w+):", output.decode("utf-8", "replace"))}
    check_bindings(bindings, labels, languages["en"])


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("host", type=Path, help="已应用双语补丁的宿主")
    cli.add_argument("--generated", type=Path, help="对应变体的 telegramStrings 生成目录下的 assets")
    cli.add_argument("--apk", type=Path, help="同一次构建的 APK")
    cli.add_argument("--java-root", type=Path, help="合入 Java 调用点后的 Fluxgram 目录")
    cli.add_argument("--installed-java", action="store_true", help="同时核对宿主中的 Java 调用点和实际安装副本")
    args = cli.parse_args()
    if args.installed_java and not args.java_root:
        cli.error("检查宿主调用点还需指定 --java-root")
    languages = sources(args.host)
    if args.java_root:
        print(f"已检查 {java_sources(args.java_root)} 处 Java 双语文案")
        if args.installed_java:
            print(f"已检查 {installed_java(args.host, args.java_root)} 处宿主双语文案及安装副本")
    binaries(languages, args.generated, args.apk)
    print(f"通过 {len(languages['en'])} 对扩展文案，源码及索引"
          + ("、生成语言包" if args.generated else "") + ("、APK 语言包及 ID 映射" if args.apk else ""))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, ET.ParseError, struct.error, zipfile.BadZipFile,
            subprocess.CalledProcessError) as error:
        detail = str(error) if isinstance(error, (ValueError, ET.ParseError)) else "请检查输入文件和 Android 构建工具"
        raise SystemExit("双语检查失败，" + detail) from None
