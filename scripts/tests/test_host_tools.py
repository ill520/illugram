# SPDX-License-Identifier: GPL-2.0-or-later
"""Synthetic NDK layout and local subprocess tests. No SDK or device needed."""
import importlib.util
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile


SCRIPTS = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("verify_abi", SCRIPTS / "verify_abi.py")
abi = importlib.util.module_from_spec(spec)
spec.loader.exec_module(abi)


class AbiHostTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.ndk = Path(tmp.name)
        self.properties = self.ndk / "source.properties"
        self.properties.write_text(f"Pkg.Revision = {abi.REV}\n")
        self.archive = self.ndk / "synthetic.zip"
        with zipfile.ZipFile(self.archive, "w") as archive:
            archive.writestr(f"lib/{abi.ABI}/libapp.so", b"synthetic")

    def layout(self, tag):
        host = self.ndk / "toolchains/llvm/prebuilt" / tag
        tool = host / "bin/llvm-readelf"
        tool.parent.mkdir(parents=True)
        tool.touch(mode=0o700)
        stub = host / "sysroot/usr/lib/aarch64-linux-android/24/libc.so"
        stub.parent.mkdir(parents=True)
        stub.write_bytes(b"\x7fELF")
        return tool, stub

    def test_platform_selects_both_tool_and_stubs(self):
        for system, tag in (("Linux", "linux-x86_64"), ("Darwin", "darwin-x86_64")):
            with self.subTest(system=system), patch("platform.system", return_value=system):
                tool, stub = self.layout(tag)
                inputs = [abi.Dso(["libc.so"], [], {}), abi.Dso([], [], {})]
                with patch.object(abi, "read_dso", side_effect=inputs) as read:
                    report = abi.verify(self.archive, self.ndk)
                self.assertTrue(report["static_imports_ok"])
                self.assertEqual(read.call_args_list[0].args[0], tool)
                self.assertEqual(read.call_args_list[1].args, (tool, stub))

    def test_unknown_platform_never_falls_back_to_linux(self):
        self.layout("linux-x86_64")
        with patch("platform.system", return_value="Unknown"), patch.object(abi, "read_dso") as read:
            with self.assertRaisesRegex(ValueError, "Linux.*macOS"):
                abi.verify(self.archive, self.ndk)
            read.assert_not_called()

    def test_revision_must_match_before_inspection(self):
        self.layout("linux-x86_64")
        valid = f"Pkg.Revision = {abi.REV}\n"
        for contents in (None, "Pkg.Desc = NDK", "Pkg.Revision = 23.2.8568313", valid * 2):
            with self.subTest(contents=contents), patch("platform.system", return_value="Linux"), \
                    patch.object(abi, "read_dso", side_effect=AssertionError("unexpected tool")):
                if contents is None:
                    self.properties.unlink()
                else:
                    self.properties.write_text(contents)
                with self.assertRaisesRegex(ValueError, "source.properties.*27[.]2[.]12479018"):
                    abi.verify(self.archive, self.ndk)


class DiagnosticTimeoutTest(unittest.TestCase):
    def run_local(self, code):
        return subprocess.run([sys.executable, "-B", SCRIPTS / "run-limited.py", "1",
                               sys.executable, "-B", "-c", code],
                              capture_output=True, text=True, timeout=8)

    def test_timeout_stops_the_child_of_the_diagnostic(self):
        # A surviving child keeps stdout open. It exits by itself even against the old runner.
        child = "import time; print('ready', flush=True); time.sleep(1.5); print('continued')"
        result = self.run_local("import subprocess, sys; "
                                f"subprocess.run([sys.executable, '-B', '-c', {child!r}])")
        self.assertEqual(result.returncode, 124, result.stderr)
        self.assertEqual(result.stdout.splitlines(), ["ready"])

    def test_normal_exit_status_is_preserved(self):
        self.assertEqual(self.run_local("raise SystemExit(17)").returncode, 17)


if __name__ == "__main__":
    unittest.main()
