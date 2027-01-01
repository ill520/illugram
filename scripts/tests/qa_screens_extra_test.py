# SPDX-License-Identifier: GPL-2.0-or-later
"""旧工作台索引检查；不启动 Robolectric。"""
from pathlib import Path
import tempfile
import unittest

import qa_screens_extra as extra


class ExtraTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.output = Path(folder.name)
        self.frames = self.output / "frames"
        self.frames.mkdir()
        for lang in ("zh", "en"):
            for variant in ("light", "dark", "360", "large"):
                for page in range(8):
                    name = f"{lang}-{variant}-{page:02d}.png"
                    (self.frames / name).write_bytes(name.encode())

    def test_index(self):
        self.assertEqual(64, extra.index(self.output))
        data = (self.output / "matrix.tsv").read_text(encoding="utf-8")
        self.assertEqual(32, data.count("合成数据与真实工作台"))
        self.assertEqual(32, data.count("合成数据与真实弹窗居中叠加"))
        self.assertIn("05\t审核回复\t英文 · 浅色 360dp\t360\t1\ten-360-05.png", data)
        self.assertIn("07\t快速回复模板\t中文 · 大字 1.45×", data)

    def test_missing(self):
        (self.frames / "en-360-05.png").unlink()
        with self.assertRaisesRegex(ValueError, "en-360-05"):
            extra.index(self.output)

    def test_duplicate(self):
        (self.frames / "zh-light-04.png").write_bytes(b"zh-light-03.png")
        with self.assertRaisesRegex(ValueError, "截图重复"):
            extra.index(self.output)

    def test_stale(self):
        (self.frames / "zh-light-16.png").touch()
        with self.assertRaisesRegex(ValueError, "额外截图"):
            extra.index(self.output)

    def test_templates(self):
        test, grid = extra.templates(self.output)
        self.assertIn(extra.JAVA_MODES, test.read_text(encoding="utf-8"))
        info = grid.read_text(encoding="utf-8")
        self.assertIn("实际弹窗居中合成", info)
        self.assertNotIn("真实筛选逻辑", info)


if __name__ == "__main__":
    unittest.main()
