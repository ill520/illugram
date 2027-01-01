# SPDX-License-Identifier: GPL-2.0-or-later
"""单独验证宿主入口的失败传播。实际界面和宿主用例另跑。"""
import contextlib
import io
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch


ENTRY = Path(__file__).resolve().parent / "modules_host/run.py"


class HostEntryTest(unittest.TestCase):
    def failure(self, stage, error, code, label):
        with tempfile.TemporaryDirectory() as tmp:
            cp = Path(tmp) / "cp"
            cp.write_text("fixture", encoding="utf-8")
            args = [str(ENTRY), "--host-classpath", str(cp), "--host-classes", tmp,
                    "--review-root", tmp, "--android-jar", tmp]
            modules = {"qa_screens": Mock(runtime=Mock(return_value=(tmp, "fixture"))),
                       "mercury_sources": Mock(jdk_bin=Mock(return_value=Path(tmp)))}
            err = io.StringIO()
            with patch.dict(sys.modules, modules), patch.object(sys, "path", sys.path[:]), \
                    patch.object(sys, "argv", args), contextlib.redirect_stderr(err), \
                    patch.object(subprocess, "run", side_effect=[None] * stage + [error]) as run, \
                    self.assertRaises(SystemExit) as stopped:
                runpy.run_path(str(ENTRY), run_name="__main__")
            self.assertEqual(code, stopped.exception.code)
            self.assertEqual(stage + 1, run.call_count)
            self.assertIn(label, err.getvalue())
            self.assertNotIn("fixture-private", err.getvalue())

    def test_stops_at_failed_step_and_preserves_status(self):
        for i, label in enumerate(("登录", "编译", "宿主用例", "账号", "机场", "聊天选项", "媒体选项")):
            with self.subTest(step=label):
                self.failure(i, subprocess.CalledProcessError(7, ["fixture-private"]), 7, label)

    def test_timeout_signal_and_missing_program(self):
        self.failure(0, subprocess.TimeoutExpired(["fixture-private"], 30), 124, "超时")
        self.failure(1, subprocess.CalledProcessError(-9, ["fixture-private"]), 137, "编译")
        self.failure(2, FileNotFoundError("fixture-private"), 127, "无法启动")
