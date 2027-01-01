# SPDX-License-Identifier: GPL-2.0-or-later
"""在空仓库验证忽略规则，只传入虚构文件名。"""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class LocalIgnoreTests(unittest.TestCase):
    def test_local_files_and_empty_template(self):
        private = {".env", ".env.local", "app/.env.test", "API_KEYS", "host/API_KEYS",
                   "keys/client.pem", "test.p12", "debug.jks", "debug.keystore"}
        public = {".env.example", "nested/.env.example", "example.java"}
        with tempfile.TemporaryDirectory() as temp:
            subprocess.run(["git", "init", "-q"], cwd=temp, check=True)
            shutil.copyfile(Path(__file__).resolve().parents[2] / ".gitignore",
                            Path(temp) / ".gitignore")
            ignored = subprocess.check_output(
                ["git", "-c", "core.excludesFile=/dev/null", "check-ignore", "--stdin"],
                cwd=temp, input="\n".join(sorted(private | public)) + "\n", text=True)
        self.assertEqual(private, set(ignored.splitlines()))
