# SPDX-License-Identifier: GPL-2.0-or-later
"""正式签名只准换签名文件，测试标记或测试证书残留一律拒绝。"""
from pathlib import Path
import runpy
import tempfile
import unittest
import zipfile

TOOL = runpy.run_path(str(Path(__file__).parents[1] / "release-sign.py"))


class ReleaseSignTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.source, self.target = Path(folder.name, "a.apk"), Path(folder.name, "b.apk")

    def write(self, files):
        with zipfile.ZipFile(self.source, "w") as apk:
            for name, data in files.items():
                apk.writestr(name, data)

    def test_keeps_files_and_drops_old_signature(self):
        self.write({"AndroidManifest.xml": b"plain", "resources.arsc": b"x" * 99, "META-INF/services/a": b"keep",
                    "META-INF/MANIFEST.MF": b"old", "META-INF/ANDROIDD.SF": b"old", "META-INF/ANDROIDD.RSA": b"old"})
        TOOL["rewrite"](self.source, self.target)
        self.assertEqual(TOOL["contents"](self.source), TOOL["contents"](self.target))
        with zipfile.ZipFile(self.target) as apk:
            self.assertCountEqual(apk.namelist(), ["AndroidManifest.xml", "resources.arsc", "META-INF/services/a"])

    def test_rejects_test_marker_in_either_encoding(self):
        for code in ("utf-8", "utf-16-le"):
            self.write({"AndroidManifest.xml": b"a" + "org.fluxgram.client.ISOLATED_TEST".encode(code)})
            with self.subTest(code), self.assertRaisesRegex(ValueError, "测试标记"):
                TOOL["rewrite"](self.source, self.target)
            self.target.unlink(missing_ok=True)

    def test_rejects_test_certificate(self):
        self.write({TOOL["TEST_ASSET"]: b"der"})
        with self.assertRaisesRegex(ValueError, "测试证书"):
            TOOL["rewrite"](self.source, self.target)


if __name__ == "__main__":
    unittest.main()
