# SPDX-License-Identifier: GPL-3.0-or-later
"""Synthetic manifest, aapt and verification results. No APK or SDK needed."""
import importlib.util
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


ROOT = Path(os.environ.get("ILLGRAM_SOURCE_ROOT", Path(__file__).resolve().parents[2]))


def load(name):
    spec = importlib.util.spec_from_file_location(name, ROOT / "scripts" / (name + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


verify = load("verify-td")
sbom = load("td-sbom")


class ReachedArchive(Exception):
    """Stop before opening an APK, after version and manifest checks."""


class TdVersionMatchTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        (self.root / "mobile").mkdir()
        (self.root / "mobile/AndroidManifest.xml").write_text(
            '<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
            'package="org.fluxgram.mobile" android:versionName="example-2" android:versionCode="12"/>')

    def check_package(self, fields):
        info = dict(errors=[], package="org.fluxgram.mobile", permissions=["android.permission.INTERNET"],
                    embedded_archives=[], native_libraries=["lib/arm64-v8a/libtdjsonjava.so"], elf_16k_checked=1)

        def tool(command, text, encoding=None):
            self.assertEqual(encoding, "utf-8")
            if command[1:3] == ["dump", "badging"]:
                return "package: name='org.fluxgram.mobile' " + fields + " platformBuildVersionCode='35'\n"
            self.assertEqual(command[1:3], ["dump", "xmltree"])
            return "\n".join(f"android:{key}(0x1)=(type 0x12)0x0"
                             for key in ("allowBackup", "usesCleartextTraffic", "extractNativeLibs"))

        with patch.object(verify, "ROOT", self.root), patch.dict(os.environ, ANDROID_HOME=str(self.root)), \
                patch.object(verify.audit, "inspect", return_value=info), \
                patch.object(verify.subprocess, "check_output", side_effect=tool), \
                patch.object(verify.zipfile, "ZipFile", side_effect=ReachedArchive):
            verify.verify(self.root / "sample.apk", self.root / "sample.so")

    def test_version_gate(self):
        with self.assertRaises(ReachedArchive):
            self.check_package("versionCode='12' versionName='example-2'")
        for fields, error in (("versionCode='11' versionName='example-2'", "versionCode"),
                              ("versionCode='12' versionName='example-1'", "versionName"),
                              ("versionCode='12'", "version_fields")):
            with self.subTest(fields=fields), self.assertRaisesRegex(ValueError, error):
                self.check_package(fields)

    def test_reordered_fields_and_duplicate_version(self):
        with self.assertRaises(ReachedArchive):
            self.check_package("versionName='example-2'  extra='样本' versionCode='12'")
        with self.assertRaisesRegex(ValueError, "version_fields"):
            self.check_package("versionCode='12' versionName='example-2' versionCode='13'")

    def test_inventory_rejects_a_different_verified_version(self):
        for folder in ("core/src", "android/src", "preview/src", "mobile/src", "mobile/vendor", "preview/res"):
            path = self.root / folder
            path.mkdir(parents=True)
            (path / "Sample.java").touch()
        scripts = self.root / "scripts"
        scripts.mkdir()
        (scripts / "td-native.sh").write_text(f"tdpin={sbom.TD}\nsslpin={sbom.SSL}\n")
        for lib in ("netgram", "tg-digest"):
            folder = self.root / "third_party" / lib
            folder.mkdir(parents=True)
            (folder / "SOURCE.md").write_text(f"[sample](https://github.com/example/{lib}/tree/{'a' * 40})")

        def index(path, expected, files):
            return {name: "b" * 64 for name in files}

        proof = dict(version_name="example-2", version_code="12", sha256=sbom.WRAPPER,
                     native_sha256=sbom.WRAPPER, needed=[])
        args = (self.root, self.root / "upstream", self.root / "sample.apk", self.root / "sample.so")
        with patch.object(sbom, "index", index), patch.object(sbom, "sha", return_value=sbom.WRAPPER), \
                patch.object(sbom.runpy, "run_path", return_value={"verify": lambda *args: proof}):
            app = sbom.inventory(*args)["metadata"]["component"]
            self.assertEqual(app["version"], "example-2")
            for field, old in (("version_code", "11"), ("version_name", "example-1")):
                with self.subTest(field=field), patch.dict(proof, {field: old}), \
                        self.assertRaisesRegex(ValueError, "version"):
                    sbom.inventory(*args)


if __name__ == "__main__":
    unittest.main()
