# SPDX-License-Identifier: GPL-2.0-or-later
"""仅用合成 ELF 头和 ZIP 条目，不构建或执行任何原生文件。"""
from pathlib import Path
import hashlib
import json
import runpy
import struct
import tempfile
import unittest
import warnings
import zipfile

ROOT = Path(__file__).resolve().parents[2]
BUILD = runpy.run_path(str(ROOT / "tools/airport-engine/build.py"))
LIB = "lib/arm64-v8a/libillairport.so"


class AirportPackageTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)
        self.archive = self.folder / "sample.zip"
        self.items = {}
        header = struct.pack("<16sHHIQQQIHHHHHH", b"\x7fELF\x02\x01\x01", 3, 183, 1,
                             120, 64, 0, 0, 64, 56, 1, 0, 0, 0)
        self.items[LIB] = header + struct.pack("<IIQQQQQQ", 1, 5, 0, 0, 0, 128, 128, 16384) + bytes(8)
        for name in ("licenses.txt", "build.py.txt", "README.md.txt", "modules.tsv.txt"):
            self.items["assets/ill-airport/" + name] = ("synthetic " + name).encode()
        for item, content in self.items.items():
            path = self.folder / item.replace("lib/", "jniLibs/", 1)
            path.parent.mkdir(exist_ok=True, parents=True)
            path.write_bytes(content)
        (self.folder / "sha256").write_text(hashlib.sha256(self.items[LIB]).hexdigest())
        (self.folder / "packages.txt").write_text("synthetic package")
        (self.folder / "sources").mkdir()
        (self.folder / "sources/module.go").write_text("synthetic")
        (self.folder / "toolchain.json").write_text(json.dumps({"go": BUILD["GO"], "ndk": BUILD["NDK"]}))
        self.assertIn("seal", BUILD.keys(), "缺少本次源码与包内容摘要")
        BUILD["seal"](self.folder)

    def verify(self, rows):
        with warnings.catch_warnings(), zipfile.ZipFile(self.archive, "w") as archive:
            warnings.simplefilter("ignore", UserWarning)
            for path, value in rows:
                archive.writestr(path, value)
        return BUILD["verify_apk"](self.folder, self.archive)

    def test_exact_arm64_payload_and_all_notices(self):
        proof = self.verify(self.items.items())
        self.assertIs(proof["checked_apk"], True)
        self.assertEqual(proof["apk_sha256"], hashlib.sha256(self.archive.read_bytes()).hexdigest())
        self.assertEqual(set(proof["contents"]), set(self.items))
        for name in self.items:
            others = [(k, v) for k, v in self.items.items() if k != name]
            for tail in ([], [(name, self.items[name][:-1] + b"!")], [(name, self.items[name])] * 2):
                with self.subTest(name=name, count=len(tail)), self.assertRaises(ValueError):
                    self.verify(others + tail)

    def test_forged_digest_or_non_executable_elf_rejected(self):
        binary = self.folder / LIB.replace("lib/", "jniLibs/", 1)
        for offset in (0, 18, 24, 68, 96):
            bad = bytearray(self.items[LIB])
            bad[offset] = 0
            binary.write_bytes(bad)
            (self.folder / "sha256").write_text(hashlib.sha256(bad).hexdigest())
            with self.subTest(offset=offset), self.assertRaises(ValueError):
                BUILD["seal"](self.folder)

    def test_archive_evidence_cannot_drift(self):
        for name in ("sha256", "packages.txt", "toolchain.json", "sources/module.go",
                     "assets/ill-airport/licenses.txt", "jniLibs/arm64-v8a/libillairport.so"):
            path = self.folder / name
            original = path.read_bytes()
            path.write_bytes(b"changed")
            with self.subTest(name=name), self.assertRaises(ValueError):
                self.verify(self.items.items())
            path.write_bytes(original)

    def test_pipeline_checks_before_finalization(self):
        run = (ROOT / "scripts/build-candidate.sh").read_text()
        self.assertLess(run.index("--verify-apk"), run.index("finalize-candidate.py"))
        self.assertIn("airport-proof.json", run)
