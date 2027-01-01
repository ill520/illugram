# SPDX-License-Identifier: GPL-2.0-or-later
"""核对设置登记、实际消费开关的宿主代码和离线用例。加 --run-tests 执行登记的 Python 用例。"""
import argparse
import ast
from collections import defaultdict
import csv
from pathlib import Path
import re
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
REGISTRY = Path("android/src/org/fluxgram/ui/SettingsRegistry.java")
HUB = REGISTRY.with_name("SettingsHub.java")
OLD_TEST = Path("android/test/org/fluxgram/ui/SettingsRegistryTest.java")
PATCHES = Path("hosts/mercurygram")
TESTS = Path("scripts/tests")
BRANDS = {"TOR_SETTINGS": "Tor", "VERSION": "illugram"}
JAVA = re.compile(r'"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|//[^\n]*|/\*.*?\*/', re.S)


def code(text, mask_strings=False):
    """注释、日志和说明字符串不算开关调用。只保留形如 "menu" 的字符串参数。"""
    def clean(match):
        token = match[0]
        if token.startswith("/") or (mask_strings and not re.fullmatch(r'"[\w.-]+"', token)):
            return " "
        return token
    return JAVA.sub(clean, text)


def require(ok, message):
    if not ok:
        raise ValueError(message)


def catalog(source):
    java = code(source)
    head = re.search(r"enum\s+SettingsRegistry\s*\{(.*?)\)\s*;", java, re.S)
    require(head, "找不到 SettingsRegistry 登记项")
    groups = re.findall(r'(\w+)\("([^"]*)",\s*"([^"]*)"\)', java[head.end():])
    valid_groups = {name for name, zh, en in groups if re.search(r"[一-鿿]", zh) and en.strip()}
    entries, seen = {}, {}
    for line in (head[1] + ")").splitlines():
        if not line.strip():
            continue
        match = re.fullmatch(r"\s*([A-Z][A-Z_0-9]*)\((.*)\),?\s*", line)
        require(match, "登记格式错误，每项应独占一行：" + line[:60])
        name, data = match.groups()
        fields = next(csv.reader([data], skipinitialspace=True, escapechar="\\", strict=True))
        require(fields[0] in valid_groups, name + " 分组无效或缺中文")
        key = None
        if name.startswith("B8_"):
            require(len(fields) == 8, name + " 缺少开关、来源或测试")
            _, key, zh, en, summary, english, filename, layer = fields
            require(key and key == name[3:].lower(), name + " 开关键与编号不符")
            require(re.fullmatch(r"[A-Za-z]\w*\.java", filename), name + " 缺少负责文件")
            require(re.fullmatch(r"[a-z][a-z0-9_]*", layer), name + " 缺少测试或补丁名")
            entries[key] = (layer, filename)
            key = "on." + key
        else:
            require(len(fields) in (6, 8, 9) and fields[1] in ("ACCOUNT", "DEVICE", "TOOL", "MODULE"),
                    name + " 原设置字段不完整")
            if len(fields) > 6:
                key = fields[2]
                require(key and fields[3] in ("true", "false"), name + " 缺开关或默认值")
            if len(fields) == 9:
                require(fields.pop().endswith(".java"), name + " 缺少负责文件")
            zh, en, summary, english = fields[-4:]
        require((re.search(r"[一-鿿]", zh) or BRANDS.get(name) == zh) and re.search(r"[一-鿿]", summary),
                name + " 缺中文名称或说明")
        require(re.search("[a-zA-Z]", en) and re.search("[a-zA-Z]", english), name + " 缺英文名称或说明")
        for field, value in (("编号", name), ("中文名称", zh), ("英文名称", en), ("开关", key)):
            if value is None:
                continue
            marker = (field, " ".join(value.casefold().split()))
            require(marker not in seen, f"{name} 与 {seen.get(marker)} 的{field}重复")
            seen[marker] = name
    require(entries, "缺少 B8 功能登记")
    compact = re.sub(r"\s+", "", java)
    require('this(group,DEVICE,"on."+feature,featureDefault(feature),' in compact
            and "this.featureKey=featureKey;" in compact
            and ('publicstaticbooleanfeatureDefault(Stringfeature){return"recipient".equals(feature)'
                 '||"servicetime".equals(feature)||"recent".equals(feature)'
                 '||"keepphotos".equals(feature)||"keepburned".equals(feature)'
                 '||"screenshots".equals(feature)||"resend".equals(feature);}') in compact,
            "除收件人提示、群通知时间、两行最近贴纸、四项受限内容开关以外，其余增强项必须默认关闭")
    require('"scripts/tests/test_b8_"+testModule+".py"' in compact and
            'this.test="SettingsRegistryTest";' in compact and
            'this.behaviorTest=behaviorTest==null?"SettingsRegistryTest":behaviorTest;' in compact, "登记表缺少测试路径")
    return entries, sum(k[0] == "编号" for k in seen)


def replay_file(lines, start, stop, layer, before):
    """只回放补丁展示的行。每行保留原文和最初新增它的补丁行号。"""
    after, removed = {}, []
    old = new = 1
    while start < stop:
        header = re.fullmatch(r"@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@.*", lines[start])
        require(header, "缺少补丁块头")
        a, size, b, count = map(int, header.groups("1"))
        a += size == 0
        b += count == 0
        require(a >= old and a - old == b - new, "补丁块行号不连续")
        # 块之间的行原样平移，不能把同一文件另一处相同调用当作删掉的那一处。
        after.update((i + new - old, row) for i, row in before.items() if old <= i < a)
        old, new = a, b
        start += 1
        while start < stop and not lines[start].startswith("@@"):
            line = lines[start] or " "
            sign, text = line[0], line[1:]
            if sign == "+":
                after[new] = (text, (layer, start))
                new += 1
            else:
                require(sign in " -", "补丁行标记无效")
                original, origin = before.get(old, (text, None))
                require(original == text, "补丁原文或上下文不符")
                if sign == " ":
                    after[new] = (text, origin)
                    new += 1
                elif origin is not None:
                    removed.append(origin)
                old += 1
            start += 1
        require(old == a + size and new == b + count, "补丁块行数不符")
    after.update((i + new - old, row) for i, row in before.items() if i >= old)
    return after, removed


def layer_order(root):
    """只解析正式层使用的元组、引用和拼接，不执行待检脚本。"""
    values = {}

    def names(node):
        if isinstance(node, ast.Name) and node.id in values:
            return values[node.id]
        if isinstance(node, ast.BinOp) and isinstance(node.op, ast.Add):
            return names(node.left) + names(node.right)
        items = ast.literal_eval(node)
        require(isinstance(items, tuple) and all(isinstance(i, str) for i in items), "补丁清单格式错误")
        return items

    tree = ast.parse((root / "scripts/mg_layers.py").read_text(encoding="utf-8"))
    for node in tree.body:
        if isinstance(node, ast.Assign) and isinstance(node.targets[0], ast.Name):
            key = node.targets[0].id
            if key in ("BASE", "FIRST_CORE", "CORE"):
                values[key] = names(node.value)
    require("BASE" in values and "CORE" in values, "缺少正式补丁清单")
    return values["BASE"] + values["CORE"]


def removed_additions(root, patches):
    sources, removed = {}, defaultdict(set)
    for layer in layer_order(root):
        lines = patches.get(layer, [])
        sections = [i for i, line in enumerate(lines) if line.startswith("diff --git ")]
        for first, stop in zip(sections, sections[1:] + [len(lines)]):
            match = re.fullmatch(r"diff --git a/(TMessagesProj/src/main/java/\S+\.java) b/\1", lines[first])
            if not match:
                continue
            path = match[1]
            before = sources.pop(path, {})
            try:
                header = lines.index("+++ b/" + path, first, stop)
                require(lines[header - 1] in ("--- a/" + path, "--- /dev/null"), "补丁路径不符")
                if lines[header - 1] == "--- /dev/null":
                    before = {}
                sources[path], deleted = replay_file(lines, header + 1, stop, layer, before)
            except ValueError:
                # 无法确认行的来源时保留全部新增检查，后续层也不能借此抵消。
                continue
            for owner, index in deleted:
                removed[owner].add(index)
    return removed


def additions(lines, removed):
    files = defaultdict(list)
    current = None
    for index, line in enumerate(lines):
        if line.startswith("+++ "):
            current = None
            if line.startswith("+++ b/TMessagesProj/src/main/java/") and line.endswith(".java"):
                current = Path(line).name
        elif current and line.startswith("+") and index not in removed:
            files[current].append(line[1:])
    return {name: code("\n".join(lines), True) for name, lines in files.items()}


def production_sources(root):
    # 非 B8 补丁与直接编入的 Java 也必须登记，不能只看文件名前缀。
    patches = {p.stem: p.read_text(encoding="utf-8").splitlines()
               for p in sorted((root / PATCHES).glob("*.patch"))}
    removed = removed_additions(root, patches)
    for layer, lines in patches.items():
        if layer.startswith("b8-") or any("IllgramFeatures" in line for line in lines):
            yield layer, additions(lines, removed[layer])
    for folder in ("integration/src", "android/src"):
        for path in sorted((root / folder).rglob("*.java")):
            text = path.read_text(encoding="utf-8")
            if "IllgramFeatures" in text:
                yield str(path.relative_to(root)), {path.name: code(text, True)}


def switches(filename, java):
    receiver = r"\bIllgramFeatures\s*\.\s*"
    if re.search(r"import\s+static\s+[\w.]+\.IllgramFeatures\.(?:on|\*)\s*;", java):
        receiver = r"(?:" + receiver + r"|(?<![.\w]))"
    for call in re.finditer(receiver + r"on\s*\(\s*([^)]*)\)", java):
        argument = call[1].strip()
        if (filename, argument) in (("MercurygramSettingsActivity.java", "entry.featureKey"),
                                    ("IllgramFeatureSettings.java", "key")):
            continue
        key = re.fullmatch(r'"([\w.-]+)"', argument)
        require(key, f"{filename} 生产代码必须使用已登记的开关键字面量")
        yield key[1]


def has_test(path, layer):
    if not path.is_file():
        return False
    try:
        tree = ast.parse(path.read_text(encoding="utf-8"))
    except SyntaxError:
        return False
    # 空壳、仅有常量断言、把别的用例改名复制过来，均不能充当此层测试。
    literals = {n.value for n in ast.walk(tree) if isinstance(n, ast.Constant) and isinstance(n.value, str)}
    if not literals.intersection({layer, "b8-" + layer, "b8-" + layer + ".patch"}):
        return False
    for cls in tree.body:
        if not isinstance(cls, ast.ClassDef) or not any(ast.unparse(b).endswith("TestCase") for b in cls.bases):
            continue
        if any("skip" in ast.unparse(d) for d in cls.decorator_list):
            continue
        for method in cls.body:
            if not isinstance(method, ast.FunctionDef) or not method.name.startswith("test"):
                continue
            if method.decorator_list or len(method.args.args) != 1:
                continue
            for node in ast.walk(method):
                if isinstance(node, ast.Assert) and not isinstance(node.test, ast.Constant):
                    return True
                if isinstance(node, ast.Call):
                    name = ast.unparse(node.func)
                    if name.startswith("self.assert") and any(not isinstance(a, ast.Constant) for a in node.args):
                        return True
                    if re.fullmatch(r"compile_run|run|self\.run_\w+", name):
                        return True
    return False


def check(root=ROOT):
    entries, count = catalog((root / REGISTRY).read_text(encoding="utf-8"))
    tests = set()
    listing = re.sub(r"\s+", "", code((root / HUB).read_text(encoding="utf-8"), True))
    require(all(step in listing for step in ("SettingsRegistry.values()", "item.matches(query)", "host.read(item)")),
            "设置列表和搜索必须共用登记表")
    old = code((root / OLD_TEST).read_text(encoding="utf-8"), True)
    require(re.search(r"@Test\s+public\s+void\s+\w+\(\)", old) and
            re.search(r"for\s*\(SettingsRegistry \w+\s*:\s*(?:SettingsRegistry\.)?values\(\)\)", old)
            and re.search(r"\bassert\w+\(", old), "旧设置缺少 SettingsRegistryTest 逐项测试")

    layers = dict(production_sources(root))
    base = re.sub(r"\s+", "", layers.get("b8-base", {}).get("IllgramFeatures.java", ""))
    require('getBoolean("on."+key,SettingsRegistry.featureDefault(key))' in base
            and 'putBoolean("on."+key,enabled)' in base,
            "宿主存储键或默认值与登记表不符")
    used = defaultdict(set)
    for layer, files in layers.items():
        for filename, java in files.items():
            for key in switches(filename, java):
                require(key in entries, f"开关 {key} 未登记（{filename}）")
                if layer not in ("b8-settings", "b8-base") and filename not in (
                        "MercurygramSettingsActivity.java", "SettingsActivity.java", "IllgramFeatureSettings.java"):
                    used[layer, key].add(filename)
    for key, (layer, filename) in entries.items():
        patch = {"chat_modules": "chat-modules", "media": "media-modules"}.get(layer, "b8-" + layer)
        require(filename in layers.get(patch, {}), f"{key} 找不到负责文件 {filename} 或补丁 {patch}")
        require(filename in used[patch, key], f"{key} 未在 {patch} 的生产代码 {filename} 中接线")
        test = TESTS / f"test_b8_{layer}.py"
        if test not in tests:
            require(has_test(root / test, layer), f"{key} 缺少可运行测试 {test}")
            tests.add(test)

    settings = layers.get("b8-settings", {})
    hub = re.sub(r"\s+", "", settings.get("MercurygramSettingsActivity.java", ""))
    actions = re.sub(r"\s+", "", settings.get("IllgramFeatureSettings.java", ""))
    require("IllgramFeatures.on(entry.featureKey)" in hub and "IllgramFeatureSettings.open(this,entry," in hub
            and "IllgramFeatures.enable(key,!enabled)" in actions, "设置列表缺少开关读取或点击接线")
    for name in re.findall(r"\bcase\s+B8_(\w+)\s*:", "\n".join(settings.values())):
        require(name.lower() in entries, f"设置项 B8_{name} 未登记")
    # 这几项须有编辑器或操作窗口。其他布尔项（含新增 G 系列）沿用默认分支。
    for key in ("menu", "double", "size", "density", "radius", "backup"):
        require("caseB8_" + key.upper() + ":" in actions, f"B8_{key.upper()} 缺少设置操作")
    return count, len(entries), sorted(tests)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-tests", action="store_true", help="同时运行登记用例、设置接线与开关组合冒烟")
    args = parser.parse_args()
    try:
        count, features, tests = check()
        if args.run_tests:
            subprocess.run([sys.executable, "-B", "-m", "unittest", "test_b8_base", "test_b8_settings",
                            "test_b9_registry", "test_b9_smoke", "test_save_safe", *(p.stem for p in tests)],
                           cwd=ROOT / TESTS, check=True, timeout=240)
    except (ValueError, OSError, csv.Error, subprocess.SubprocessError) as exc:
        print(f"登记检查失败，{exc}", file=sys.stderr)
        return 1
    print(f"登记检查通过，共 {count} 项，{features} 个新开关，{len(tests)} 份新测试")
    return 0


if __name__ == "__main__":
    sys.exit(main())
