# SPDX-License-Identifier: GPL-2.0-or-later
"""从固定宿主重放当前补丁清单，分别运行持续连接和账号行状态回归。"""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from mercury_sources import patched_sources


PROBE = Path(__file__).resolve().parent / "airport_host/live_route.py"
PACKAGE = "TMessagesProj/src/main/java/org/telegram/"
FILES = tuple(PACKAGE + name + ".java" for name in (
    "tgnet/ConnectionsManager", "tgnet/AirportRoutes", "ui/AccountProxyActivity", "ui/AirportPoolActivity"))


class LiveRouteTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        folder = tempfile.TemporaryDirectory(prefix="live-route-host-")
        cls.addClassCleanup(folder.cleanup)
        cls.host = Path(folder.name)
        sources = patched_sources(FILES[0], created=FILES[1:])
        for name, source in zip(FILES, sources):
            target = cls.host / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(source, encoding="utf-8")

    def probe(self, *args):
        result = subprocess.run([sys.executable, "-IB", PROBE, "--host", self.host, *args],
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                text=True, encoding="utf-8", timeout=60)
        self.assertEqual(result.returncode, 0, result.stdout)
        return result.stdout

    def test_recheck_after_single_callback(self):
        self.assertIn("退避、去重、停止条件、晚到回调和休眠恢复检查通过", self.probe())

    def test_account_row_follows_state(self):
        self.assertIn("可见行 750 毫秒复查、状态和名称刷新、无变化去重、暂停、恢复和销毁通过",
                      self.probe("--status-ui-host", self.host))
