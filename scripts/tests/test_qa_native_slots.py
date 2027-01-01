# SPDX-License-Identifier: GPL-2.0-or-later
"""从已套层的可信宿主中只提取原生 getInstance 及其槽位模板，用无网络替身检查。

python3 scripts/tests/test_qa_native_slots.py --host ../../qa24/host --expect-legacy
python3 scripts/tests/test_qa_native_slots.py --host <扩容后的宿主目录>

普通 unittest discover 只校验探针。这里不加载客户端、JNI 库或账号配置，
不验证打包、实际连接、并发初始化和升级后的数据迁移。
"""
import argparse
from pathlib import Path
import re
import subprocess
import tempfile
import unittest


def read_host(host):
    project = host / "TMessagesProj"
    tgnet = project / "jni/tgnet"
    java = project / "src/main/java/org/telegram/messenger/UserConfig.java"
    limits = []
    dynamic = "public static volatile int MAX_ACCOUNT_COUNT = 1;" in java.read_text()
    for path, pattern in (
        (java, r"\bint\s+MAX_ACCOUNT_COUNT\s*=\s*(\d+)\s*;"),
        (tgnet / "Defines.h", r"^\s*#define\s+MAX_ACCOUNT_COUNT\s+(\d+)\b"),
    ):
        matches = re.findall(pattern, path.read_text(encoding="utf-8"), re.M)
        if dynamic and ((path == java and matches == ["1"] and "return Integer.MAX_VALUE;" in java.read_text())
                        or (path != java and not matches)):
            # 动态边界取自编号类型，构造 200 个实例做独立性验收。
            limits.append(2147483647)
            continue
        if len(matches) != 1:
            raise ValueError(f"{path.name} 中无法唯一确定账号上限，请核对源码版本")
        limits.append(int(matches[0]))
    source = (tgnet / "ConnectionsManager.cpp").read_text(encoding="utf-8")
    methods = re.findall(
        r"^ConnectionsManager\s*&\s*ConnectionsManager::getInstance\s*"
        r"\(\s*int32_t\s+\w+\s*\)\s*\{.*?^\}", source, re.M | re.S)
    if len(methods) != 1:
        raise ValueError("未能唯一提取 getInstance，请核对函数签名及顶格结束括号")
    method = methods[0]
    if re.search(r"\baccountManagerAt\s*\(", method):
        # 扩容实现用两个文件级模板分派。直接编译宿主原文，缺少任一模板就报错。
        helpers = []
        for name in ("accountManager", "accountManagerAt"):
            definitions = re.findall(
                rf"^template\s*<[^{{}};\n]+>\s*static\s+ConnectionsManager\s*&\s*{name}"
                r"\s*\([^{};]*\)\s*\{.*?^\}", source, re.M | re.S)
            if len(definitions) != 1:
                raise ValueError(f"无法唯一提取槽位模板 {name}，请核对扩容补丁")
            helpers.append(definitions[0])
        method = "\n".join([*helpers, method])
    if dynamic and "std::map<int32_t, ConnectionsManager *>" not in method:
        raise ValueError("未找到按需创建的原生账号表")
    return limits[0], limits[1], method


PROBE = r"""
#include <array>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <mutex>
#include <map>
#include <utility>
#define MAX_ACCOUNT_COUNT @COUNT@
class ConnectionsManager {
public:
    const int32_t slot;
    explicit ConnectionsManager(int32_t n) : slot(n) {}
    static ConnectionsManager &getInstance(int32_t);
};
@METHOD@
int main() {
    constexpr int count = @TEST_COUNT@;
    std::array<ConnectionsManager*, count> seen{};
    for (int i = 0; i < count; ++i) {
        auto *p = &ConnectionsManager::getInstance(i);
        for (int j = 0; j < i; ++j) {
            if (seen[j] == p) { std::printf("alias %d %d\n", j, i); return 1; }
        }
        if (p->slot != i) { std::printf("constructor %d %d\n", i, p->slot); return 1; }
        seen[i] = p;
    }
    for (int i = count - 1; i >= 0; --i) {
        if (&ConnectionsManager::getInstance(i) != seen[i]) {
            std::printf("unstable %d\n", i); return 1;
        }
    }
    if (count == 8) {
        for (int i : {8, 9, 49}) {
            if (&ConnectionsManager::getInstance(i) != seen[7]) return 2;
        }
        std::puts("legacy alias 7 8 9 49");
    } else {
        std::printf("independent 0..%d\n", count - 1);
    }
}
"""


def check(java, native, method):
    legacy = java == native == 8 and re.search(
        r"case\s+7:\s*default:\s*static ConnectionsManager instance7\(7\);"
        r"\s*return instance7;", method)
    # 只有明确识别的旧 switch 才能在上限为 8 时传入超过范围的下标。
    if not legacy and (java != native or native < 50):
        raise ValueError(f"Java 上限 {java}，原生上限 {native}，两者须一致且至少为 50")
    code = (PROBE.replace("@COUNT@", str(native)).replace("@TEST_COUNT@", "8" if legacy else ("200" if native == 2147483647 else "50"))
            .replace("@METHOD@", method))
    with tempfile.TemporaryDirectory(prefix="qa-slots-") as tmp:
        compiler = subprocess.run(
            ["c++", "-std=c++17", "-x", "c++", "-", "-o", "probe"],
            cwd=tmp, input=code, text=True, capture_output=True, timeout=30)
        if compiler.returncode:
            raise ValueError("替身编译失败，请核对宿主依赖及 C++17 编译器\n" + compiler.stderr[:500])
        result = subprocess.run(["./probe"], cwd=tmp, text=True, capture_output=True, timeout=5)
        if result.returncode:
            raise RuntimeError(f"原生槽位检查失败，退出码 {result.returncode} {result.stdout.strip()}")
        return result.stdout.strip()


class SlotProbeTest(unittest.TestCase):
    def test_synthetic_slots(self):
        method = """ConnectionsManager& ConnectionsManager::getInstance(int32_t i) {
            static std::unique_ptr<ConnectionsManager> slots[MAX_ACCOUNT_COUNT];
            if (!slots[i]) slots[i] = std::make_unique<ConnectionsManager>(i);
            return *slots[i];
        }"""
        self.assertEqual(check(50, 50, method), "independent 0..49")
        with self.assertRaisesRegex(RuntimeError, "alias 7 8"):
            check(50, 50, method.replace("return *slots[i]", "return *slots[i == 8 ? 7 : i]"))
        with self.assertRaisesRegex(RuntimeError, "constructor 9 10"):
            check(50, 50, method.replace("Manager>(i)", "Manager>(i == 9 ? 10 : i)"))
        with self.assertRaisesRegex(RuntimeError, "unstable 49"):
            check(50, 50, method.replace("if (!slots[i])", "if (i == 49 || !slots[i])"))

    def test_mismatched_limits(self):
        with self.assertRaisesRegex(ValueError, "上限 8"):
            check(50, 8, "")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--host", type=Path, default=Path(__file__).resolve().parents[4] / "qa24/host")
    parser.add_argument("--expect-legacy", action="store_true", help="仅接受已知旧版的 7 号复用负例")
    args = parser.parse_args()
    try:
        java, native, method = read_host(args.host)
        outcome = check(java, native, method)
    except RuntimeError as error:
        parser.exit(1, f"{error}\n")
    except (OSError, ValueError, subprocess.TimeoutExpired) as error:
        parser.exit(2, f"无法完成检查，请确认宿主路径和本机编译器。{error}\n")
    expected = "legacy alias 7 8 9 49" if args.expect_legacy else ("independent 0..199" if native == 2147483647 else "independent 0..49")
    print(f"Java={java} native={native} {outcome}")
    if outcome != expected:
        parser.exit(1, f"未满足预期 {expected}\n")
