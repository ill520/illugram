# SPDX-License-Identifier: GPL-2.0-or-later
"""编译登录弹窗实际的时长分支，格式化替身直接返回传入的单位和数值。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


class LoginHoursTest(unittest.TestCase):
    def test_email_reset_wait(self):
        login, = patched_sources("TMessagesProj/src/main/java/org/telegram/ui/LoginActivity.java")
        self.assertRegex(login, r"R\.string\.LoginEmailResetMessage\)\),\s*email,\s*"
                                r"getTimePattern\(resetAvailablePeriod\)")
        start = login.index("private String getTimePattern(int timeRemaining)")
        method = login[start:login.index("private void updateResetPendingDate()", start)]
        cases = {
            0: "Minutes=1", 59: "Minutes=1", 60: "Minutes=1", 3599: "Minutes=59",
            3600: "Hours=1", 3659: "Hours=1", 3660: "Hours=1 Minutes=1",
            7200: "Hours=2", 7260: "Hours=2 Minutes=1",
            82800: "Hours=23", 86399: "Hours=23 Minutes=59",
            86400: "Days=1", 90000: "Days=1 Hours=1", 172800: "Days=2",
        }
        with tempfile.TemporaryDirectory() as tmp:
            java = Path(tmp) / "Probe.java"
            java.write_text(PROBE.replace("@METHOD@", method), encoding="utf-8")
            subprocess.run([jdk_bin() / "javac", "-proc:none", "-encoding", "UTF-8", java],
                           check=True, timeout=25)
            values = subprocess.check_output(
                [jdk_bin() / "java", "-ea", "-cp", tmp, "Probe", *map(str, cases)],
                text=True, timeout=15).splitlines()
        self.assertEqual(len(values), len(cases))
        for (seconds, expected), actual in zip(cases.items(), values):
            with self.subTest(seconds=seconds):
                self.assertEqual(expected, actual)


PROBE = """
class Probe {
    static class R {
        static class string {
            static int LoginEmailResetInSinglePattern = 1, LoginEmailResetInDoublePattern = 2;
        }
    }
    static class LocaleController {
        static String formatPluralString(String unit, int count) {
            return unit + "=" + count;
        }
        static String formatString(int id, String... parts) {
            assert id == parts.length;
            return String.join(" ", parts);
        }
    }
    @METHOD@
    public static void main(String[] args) {
        Probe probe = new Probe();
        for (String seconds : args) System.out.println(probe.getTimePattern(Integer.parseInt(seconds)));
    }
}
"""
