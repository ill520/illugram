# SPDX-License-Identifier: GPL-2.0-or-later
"""在合成账号和模拟回包下运行最终二维码生成逻辑。断言只输出场景名。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def part(code, start, end):
    i = code.index(start)
    return code[i:code.index(end, i)]


class QrShareTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        work = tempfile.TemporaryDirectory()
        cls.addClassCleanup(work.cleanup)
        cls.root = Path(work.name)
        cls.jdk = jdk_bin()
        path = "TMessagesProj/src/main/java/org/telegram/ui/QrShare/"
        server, = patched_sources(path + "QrShareServer.java")
        code = (part(server, "static final class Link", "private final int account;")
                + part(server, "static Link resolveLink", "QrShareServer(int account")
                + part(server, "/* Ticks:", "/* Fee */")
                + part(server, "private String getFreeLink(", "/* Theme */"))
        fixture = Path(__file__).with_name("QrShareProbe.java").read_text()
        java = cls.root / "QrShareProbe.java"
        java.write_text(fixture.replace("// SERVER", code))
        subprocess.run([cls.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", ".", java.name], cwd=cls.root, check=True, timeout=30)

    def check(self, case):
        subprocess.run([self.jdk / "java", "-ea", "-cp", ".", "QrShareProbe", case],
                       cwd=self.root, check=True, timeout=10)

    def test_contact_path(self):
        self.check("path")

    def test_phone_and_extra_parameters(self):
        self.check("privacy")

    def test_free_code(self):
        self.check("free")

    def test_username_and_cache(self):
        self.check("cache")

    def test_offline_and_retry(self):
        self.check("offline")

    def test_busy_rejected_request_and_manual_retry(self):
        self.check("busy")

    def test_error_expiration_and_late_reply(self):
        self.check("late")

    def test_account_switch_and_release(self):
        self.check("owner")
