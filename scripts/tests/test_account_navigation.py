# SPDX-License-Identifier: GPL-2.0-or-later
"""用合成宿主验证工作台聊天跳转。覆盖正常、点击失效行和切号过程中失效。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin

ROOT = Path(__file__).resolve().parents[2]


class AccountNavigation(unittest.TestCase):
    def test_switch_checks_before_and_after(self):
        src = (ROOT / "integration/src/org/telegram/ui/FluxgramActivity.java").read_text(encoding="utf-8")
        current = src[src.index("  public boolean currentAccount("):src.index("  @Override\n  public boolean acceptsDraft(")]
        start = src.index("\n  }", src.index("  public boolean openOriginal(")) + len("\n  }")
        end = "if (draft == null) return true;"
        # 直接编译普通跳转路径。未触及的输入框分支不应执行。
        navigation = src[start:src.index(end, start) + len(end)] + "\n    throw new AssertionError();\n  }"
        template = Path(__file__).with_name("NavigationProbe.java.txt").read_text(encoding="utf-8")
        jdk = jdk_bin()
        with tempfile.TemporaryDirectory(prefix="account-nav-") as temp:
            probe = Path(temp) / "NavigationProbe.java"
            probe.write_text(template.replace("// PRODUCTION", current + navigation), encoding="utf-8")
            subprocess.run([jdk / "javac", "-J-XX:TieredStopAtLevel=1", "--release", "17", "-proc:none",
                            "-encoding", "UTF-8", "-d", ".", probe], cwd=temp, check=True, timeout=40)
            for case in ("normal", "group", "missing", "clearing", "protected", "noPeer", "hidden", "during",
                         "locked", "waiting", "stale", "denied", "deniedDuring", "lockDuring"):
                with self.subTest(case=case):
                    subprocess.run([jdk / "java", "-ea", "-cp", ".", "NavigationProbe", case],
                                   cwd=temp, check=True, timeout=15)
