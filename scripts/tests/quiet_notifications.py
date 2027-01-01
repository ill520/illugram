# SPDX-License-Identifier: GPL-2.0-or-later
"""验证已读排队时到达的新消息。参数为已完整叠加补丁的宿主目录。"""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from mercury_sources import jdk_bin


def section(source, start, end="\n    }"):
    i = source.index(start)
    j = source.index(end, i)
    return source[i:j + len(end)] if end == "\n    }" else source[i:j]


def program(root):
    folder = root / "TMessagesProj/src/main/java/org/telegram/messenger"
    mc = (folder / "MessagesController.java").read_text(encoding="utf-8")
    nc = (folder / "NotificationsController.java").read_text(encoding="utf-8")
    template = Path(__file__).with_name("quiet") / "NotificationRace.java.txt"
    code = template.read_text(encoding="utf-8")
    # 原始宿主只有一个入口。复现基线时保持它的实际行为，不给旧代码伪造开关。
    current = "public void markDialogAsReadAuto(" in mc
    methods = [section(mc, "private static class ReadTask")]
    if current:
        methods.append(section(mc, "public long readGeneration("))
        policy = (folder / "QuietRead.java").read_text(encoding="utf-8")
        code += "\n" + policy[policy.index("public final class QuietRead"):].replace(
            "public final class QuietRead", "final class QuietRead", 1)
    first = "public void sendReadNow(" if current else "private void completeReadTask("
    methods.append(section(mc, first, "public void markMentionsAsRead("))
    methods.append(section(mc, "public void markDialogAsRead(", "public void fetchCommunityPendingJoinRequests("))
    notifications = [section(nc, "public void processReadMessages("),
                     section(nc, "public void processDialogsUpdateRead(")]
    return (code.replace("@CONTROLLER@", "\n".join(methods))
            .replace("@NOTIFICATIONS@", "\n".join(notifications))
            .replace("@ENTRY@", "markDialogAsReadAuto" if current else "markDialogAsRead")
            .replace("@SETUP@", "setMode(enabled);" if current else "")
            .replace("@POLICY@", ("QuietRead.setEnabled(0, enabled, ok -> { assert ok; });"
                                  "assert QuietRead.blocked(0) == enabled;") if current else "")
            .replace("@EXPECT@", "enabled ? 0 : 1" if current else "1"))


class NotificationRace(unittest.TestCase):
    def test_pending_read(self):
        jdk = jdk_bin()
        with tempfile.TemporaryDirectory() as tmp:
            probe = Path(tmp) / "NotificationRace.java"
            probe.write_text(program(self.host), encoding="utf-8")
            subprocess.run([jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                            "-cp", tmp, "-d", tmp, probe], check=True, timeout=30)
            for enabled in ("false", "true"):
                for scenario, count in (("control", "0"), ("new", "0"), ("new", "1"),
                                        ("synced", "1"), ("owner", "0")):
                    with self.subTest(enabled=enabled, scenario=scenario, count=count):
                        result = subprocess.run([jdk / "java", "-ea", "-cp", tmp, "MessagesController",
                                                 enabled, scenario, count], cwd=tmp,
                                                capture_output=True, text=True, timeout=10)
                        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == "__main__":
    NotificationRace.host = Path(sys.argv.pop(1)).resolve()
    unittest.main()
