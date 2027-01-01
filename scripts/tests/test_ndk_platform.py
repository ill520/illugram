# SPDX-License-Identifier: GPL-2.0-or-later
"""Offline tests for verify-native's host tools. No SDK or native build needed."""
import errno
import importlib.util
from pathlib import Path
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch


spec = importlib.util.spec_from_file_location(
    "verify_native", Path(__file__).resolve().parents[1] / "verify-native.py")
native = importlib.util.module_from_spec(spec)
spec.loader.exec_module(native)


class NdkPlatformTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.sdk = Path(temporary.name)
        self.prebuilt = self.sdk / "ndk/27.2.12479018/toolchains/llvm/prebuilt"
        home = patch.object(native.os, "getenv", return_value=str(self.sdk))
        self.home = home.start()
        self.addCleanup(home.stop)

    def test_pinned_host_tools(self):
        for system, tag in (("Linux", "linux-x86_64"), ("Darwin", "darwin-x86_64")):
            with self.subTest(system=system), patch.object(native.platform, "system", return_value=system):
                nm = self.prebuilt / tag / "bin/llvm-nm"
                nm.parent.mkdir(parents=True)
                nm.touch(mode=0o700)
                self.assertEqual(native.ndk_nm(), nm)

    def test_unsupported_host(self):
        with patch.object(native.platform, "system", return_value="Unknown"):
            with self.assertRaisesRegex(SystemExit, "unsupported NDK host.*Unknown"):
                native.ndk_nm()

    def test_missing_sdk(self):
        self.home.return_value = None
        with self.assertRaisesRegex(SystemExit, "set ANDROID_HOME"):
            native.sdk_tool("cmake/3.22.1/bin/ninja")

    def test_missing_or_non_executable_tool(self):
        with patch.object(native.platform, "system", return_value="Darwin"):
            nm = self.prebuilt / "darwin-x86_64/bin/llvm-nm"
            with self.assertRaisesRegex(SystemExit, "darwin-x86_64/bin/llvm-nm"):
                native.ndk_nm()
            nm.parent.mkdir(parents=True)
            nm.touch(mode=0o600)
            with self.assertRaisesRegex(SystemExit, "non-executable.*llvm-nm"):
                native.ndk_nm()
        with self.assertRaisesRegex(SystemExit, "cmake/3.22.1/bin/ninja"):
            native.sdk_tool("cmake/3.22.1/bin/ninja")

    def test_inputs_only_runs_preflight_without_sdk(self):
        args = SimpleNamespace(repo=self.sdk, inputs_only=True)
        with patch.object(native, "preflight", return_value={}) as preflight:
            self.assertEqual(native.check(args), {"scope": "inputs", "inputs": {}})
            preflight.assert_called_once_with(self.sdk.resolve())
        self.home.assert_not_called()

    def test_launch_errors_after_sdk_check(self):
        for system, code, expected in (("Linux", errno.ENOENT, "missing tool"),
                                       ("Linux", errno.EACCES, "not executable"),
                                       ("Linux", errno.ENOEXEC, "host architecture"),
                                       ("Darwin", 86, "host architecture")):
            error = OSError(code, "private-error", str(self.sdk))
            with self.subTest(system=system, code=code), patch.object(native.platform, "system", return_value=system), \
                    patch.object(native.subprocess, "Popen", side_effect=error), \
                    self.assertRaisesRegex(SystemExit, f"FAIL llvm-nm: .*{expected}.*NDK") as caught:
                native.symbols(self.sdk / "llvm-nm", self.sdk / "input", ("foo",))
            self.assertNotIn(str(self.sdk), str(caught.exception))
            self.assertNotIn("private-error", str(caught.exception))

    def fake_tool(self, name, body):
        tool = self.sdk / name
        tool.parent.mkdir(parents=True, exist_ok=True)
        tool.write_text("#!/bin/sh\necho private-stderr >&2\n" + body + "\n")
        tool.chmod(0o700)
        return tool

    def test_cli_git_failure_does_not_echo_tool_output(self):
        self.fake_tool("git", "echo private-stdout\nexit 23")
        result = subprocess.run([sys.executable, "-IB", native.__file__, self.sdk, "--inputs-only"],
                                env={"PATH": str(self.sdk)}, capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(result.stdout, "")
        self.assertRegex(result.stderr, "^FAIL git exited with status 23, .*checkout\\n$")
        self.assertNotIn("private-", result.stderr)
        self.assertNotIn(str(self.sdk), result.stderr)

    def test_nm_checks_status_and_symbols(self):
        archive = self.sdk / "archive"
        archive.touch()
        good = "i=0\nwhile [ $i -lt 1001 ]; do echo foo; i=$((i+1)); done\n"
        nm = self.fake_tool("llvm-nm", good + "exit 12")
        with self.assertRaisesRegex(SystemExit, "FAIL llvm-nm exited with status 12"):
            native.symbols(nm, archive, ("foo",))
        self.fake_tool("llvm-nm", good + "echo twidget_private")
        with self.assertRaisesRegex(SystemExit, "^FAIL excluded symbols in native input$"):
            native.symbols(nm, archive, ("foo",))
        self.fake_tool("llvm-nm", good)
        result = native.symbols(nm, archive, ("foo",))
        self.assertEqual(result["controls"], {"foo": 1001})
        self.assertEqual(result["excluded"], [])

    def test_ninja_failure_rejects_apparently_valid_graph(self):
        graph = self.sdk / "build.ninja"
        graph.write_text(f"build {native.MAIN} {native.RUST}\n LINK_LIBRARIES = {native.RUST}\n")
        record = self.sdk / "TMessagesProj/jni/prebuild/include/RUST_BUNDLE_COMMITS"
        record.parent.mkdir(parents=True)
        record.write_text(f"{native.ABI} rustc=1.99.1 tinylid={native.LID[:12]}\n")
        self.fake_tool("cmake/3.22.1/bin/ninja", f"echo {native.RUST} {native.MAIN}\nexit 9")
        args = SimpleNamespace(repo=self.sdk, inputs_only=False, static_only=False, ninja=graph)
        with patch.object(native, "preflight", return_value={}), patch.object(native, "ndk_nm"), \
                patch.object(native, "symbols", return_value={}) as symbols, \
                self.assertRaisesRegex(SystemExit, "FAIL ninja exited with status 9, .*CMake"):
            native.check(args)
        symbols.assert_called_once()


if __name__ == "__main__":
    unittest.main()
