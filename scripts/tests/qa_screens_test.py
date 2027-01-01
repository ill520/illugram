# SPDX-License-Identifier: GPL-2.0-or-later
"""轻量检查。python3 -B -m unittest discover -s scripts/tests -p qa_screens_test.py"""
from pathlib import Path
import tempfile
import unittest

import qa_screens as qa


class ScreensTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.output = Path(folder.name)
        self.frames = self.output / "frames"
        self.frames.mkdir()
        # 只测索引的完整性与重复检测。实际图像解码、尺寸和空图检查由 Java 执行。
        for lang in ("zh", "en"):
            for mode in ("light", "dark", "360", "large"):
                for page in range(17):
                    name = f"{lang}-{mode}-{page:02d}.png"
                    (self.frames / name).write_bytes(name.encode())

    def test_matrix(self):
        self.assertEqual(136, qa.write_index(self.output))
        lines = (self.output / "matrix.tsv").read_text(encoding="utf-8").splitlines()
        self.assertEqual(137, len(lines))
        self.assertIn("00\t设置首页\t中文 · 浅色 411dp\t411\t1\tzh-light-00.png", lines[1])
        self.assertIn("16\t未静音\t英文 · 大字 1.45×\t411\t2\ten-large-16.png", lines[-1])
        self.assertEqual(34, sum("\t360\t" in row for row in lines))

    def test_missing(self):
        (self.frames / "en-dark-08.png").unlink()
        with self.assertRaisesRegex(ValueError, "en-dark-08"):
            qa.write_index(self.output)

    def test_extra(self):
        (self.frames / "old.png").touch()
        with self.assertRaisesRegex(ValueError, "old.png"):
            qa.write_index(self.output)

    def test_duplicate(self):
        (self.frames / "zh-360-10.png").write_bytes(b"zh-light-10.png")
        with self.assertRaisesRegex(ValueError, "截图重复"):
            qa.write_index(self.output)

    def test_render_source(self):
        source = (qa.HERE / "SettingsRender.java.txt").read_text(encoding="utf-8")
        generated = qa.settings_source(source)
        self.assertIn(qa.JAVA_MODES, generated)
        self.assertIn('zh ? "防撤回" : "recall"', generated)
        self.assertIn("RuntimeEnvironment.setQualifiers", generated)
        for line in source.splitlines():
            if "Assert." in line:
                self.assertIn(line, generated)

    def test_template_drift_fails(self):
        with self.assertRaisesRegex(ValueError, "渲染模板已变化"):
            qa.settings_source("missing")
        with self.assertRaisesRegex(ValueError, "渲染模板已变化"):
            qa.substitute("marker marker", "marker", "replacement")


if __name__ == "__main__":
    unittest.main()
