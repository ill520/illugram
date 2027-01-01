# SPDX-License-Identifier: GPL-2.0-or-later
"""合成附件在临时目录执行正式导出逻辑，模拟媒体库和底层写入故障。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]
HOST = ROOT / "hosts/mercurygram/src/org/telegram/ui"


class RecallExportTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory(prefix="recall-export-")
        cls.addClassCleanup(temp.cleanup)
        cls.folder = Path(temp.name).resolve()
        cls.jdk = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))["jdk_bin"]()
        source = (HOST / "RecallExport.java").read_text(encoding="utf-8")
        production = "static " + source[source.index("final class RecallExport"):]
        attachment = (ROOT / "android/src/org/fluxgram/ui/RecallAttachment.java").read_text(encoding="utf-8")
        limit = attachment.split("MAX_BYTES =", 1)[1].split(";", 1)[0]
        template = Path(__file__).with_name("RecallExportProbe.java").read_text(encoding="utf-8")
        probe = cls.folder / "RecallExportProbe.java"
        probe.write_text(template.replace("// 正式代码", production).replace("@LIMIT@", limit), encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", cls.folder, probe], cwd=cls.folder, check=True, timeout=30)

    def run_case(self, case, sdks=(28, 29)):
        for sdk in sdks:
            with self.subTest(case=case, sdk=sdk), tempfile.TemporaryDirectory(dir=self.folder) as work:
                subprocess.run([self.jdk / "java", "-ea", "-Xmx128m", "-cp", self.folder,
                                "RecallExportProbe", str(sdk), case], cwd=work, check=True, timeout=20)

    def test_photo_to_gallery(self):
        self.run_case("photo")

    def test_original_name_and_exact_maximum_size(self):
        self.run_case("file")

    def test_same_name_preserves_existing_files(self):
        self.run_case("collision")

    def test_unnamed_old_records(self):
        self.run_case("old")

    def test_unsafe_and_long_names(self):
        self.run_case("names")

    def test_invalid_size_before_storage(self):
        self.run_case("limits")

    def test_no_space_during_write(self):
        self.run_case("full")

    def test_interrupted_during_write(self):
        self.run_case("interrupt")

    def test_account_changed_before_or_during_save(self):
        for case in ("denied", "switched", "revoked"):
            self.run_case(case)

    def test_readback_detects_damage_truncation_and_extra_bytes(self):
        for case in ("corrupt", "short", "extra"):
            self.run_case(case)

    def test_provider_publication_failure(self):
        self.run_case("publish", (29,))

    def test_provider_metadata_failure_after_publication(self):
        self.run_case("metadata", (29,))

    def test_legacy_scanner_failure(self):
        self.run_case("scan", (28,))

    def test_legacy_gallery_scan_failure(self):
        for case in ("photoScanThrow", "photoScanNull", "photoScanTimeout", "photoScanInterrupt"):
            self.run_case(case, (28,))

    def test_legacy_symlink_directory(self):
        self.run_case("link", (28,))
