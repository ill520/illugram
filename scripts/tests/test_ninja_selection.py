# SPDX-License-Identifier: GPL-2.0-or-later
"""Use SDK Ninja to list synthetic commands only. No checkout or native build."""
import hashlib
import importlib.util
import os
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch


spec = importlib.util.spec_from_file_location(
    "verify_native", Path(__file__).resolve().parents[1] / "verify-native.py")
native = importlib.util.module_from_spec(spec)
spec.loader.exec_module(native)


@unittest.skipUnless(os.getenv("ANDROID_HOME"), "set ANDROID_HOME for SDK Ninja")
class NinjaSelectionTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory(prefix="ninja selection ")
        self.addCleanup(temporary.cleanup)
        self.repo = Path(temporary.name).resolve()
        module = self.repo / "TMessagesProj"
        record = module / "jni/prebuild/include/RUST_BUNDLE_COMMITS"
        record.parent.mkdir(parents=True)
        record.write_text(f"{native.ABI} rustc=1.99.1 tinylid={native.LID[:12]}\n")
        directory = module / ".cxx/Debug/test graph" / native.ABI
        directory.mkdir(parents=True)
        self.default = directory / "build.ninja"
        self.alternate = directory / "alternate graph.ninja"
        # Both graphs pass the static link checks. Only the alternate has two commands.
        rule = "rule link\n  command = clang++ -o $out $in\n"
        target = f"build {native.MAIN}: link {native.RUST}"
        libraries = f"\n  LINK_LIBRARIES = {native.RUST}\n"
        self.default.write_text(rule + target + libraries)
        alternate = rule + "build extra: link\n" + target + " extra" + libraries
        self.alternate.write_bytes(alternate.replace("\n", "\r\n").encode())

    def check_graph(self, selected=None):
        args = SimpleNamespace(repo=self.repo, inputs_only=False, static_only=False,
                               ninja=selected, unstripped=self.repo / native.MAIN, apk=None)
        tool_output = native.tool_output

        def list_only(name, command, hint):
            self.assertEqual(name, "ninja")
            self.assertEqual(command[-3:], ["-t", "commands", native.MAIN])
            return tool_output(name, command, hint)

        with patch.object(native, "preflight", return_value={}), patch.object(native, "ndk_nm"), \
                patch.object(native, "symbols", return_value={}), patch.object(native, "tool_output", list_only):
            return native.check(args)["ninja"]

    def test_default_discovery(self):
        result = self.check_graph()
        self.assertEqual(result["commands"], 1)
        self.assertEqual(result["sha256"], hashlib.sha256(self.default.read_bytes()).hexdigest())

    def test_selected_graph_with_spaces_and_crlf(self):
        result = self.check_graph(self.alternate)
        self.assertEqual(result["commands"], 2)
        self.assertEqual(result["sha256"], hashlib.sha256(self.alternate.read_bytes()).hexdigest())

    def test_selected_graph_error_does_not_fall_back_to_default(self):
        with self.alternate.open("ab") as graph:
            graph.write(b"include missing.ninja\r\n")
        with self.assertRaisesRegex(SystemExit, "FAIL ninja exited with status [1-9][0-9]*, .*CMake"):
            self.check_graph(self.alternate)

    def write_commands(self, link):
        self.alternate.write_text(
            f"rule prepare\n  command = echo preparing {native.RUST}\n"
            f"build prep: prepare\nrule link\n  command = {link}\n"
            f"build {native.MAIN}: link prep {native.RUST}\n  LINK_LIBRARIES = {native.RUST}\n")

    def test_archive_only_in_prerequisite_cannot_prove_link(self):
        self.write_commands("echo -o $out plain.o")
        with self.assertRaisesRegex(SystemExit, r"^FAIL .*link.*"):
            self.check_graph(self.alternate)

    def test_archive_in_different_shell_step_cannot_prove_link(self):
        for prefix in (f"echo {native.RUST}", f"echo $out {native.RUST}"):
            with self.subTest(prefix=prefix):
                self.write_commands(f"{prefix} && clang++ -o $out plain.o && :")
                with self.assertRaisesRegex(SystemExit, r"^FAIL .*link.*"):
                    self.check_graph(self.alternate)

    def test_similar_filenames_are_not_link_inputs(self):
        for command in (f"echo -o $out {native.RUST}.old", f"echo -o $out.backup {native.RUST}"):
            with self.subTest(command=command):
                self.write_commands(command)
                with self.assertRaisesRegex(SystemExit, r"^FAIL .*link.*"):
                    self.check_graph(self.alternate)

    def test_cmake_chain_with_quoted_names(self):
        self.write_commands(f""": && clang++ -o "build space/$out" 'Rust & more/{native.RUST}' && :""")
        self.assertEqual(self.check_graph(self.alternate)["commands"], 2)

    def test_link_with_environment_or_standard_redirection(self):
        link = f"clang++ -o $out {native.RUST}"
        for command in (f"LC_ALL=C {link}", f": && {link} > 'build log' 2>&1 && :"):
            with self.subTest(command=command):
                self.write_commands(command)
                self.assertEqual(self.check_graph(self.alternate)["commands"], 2)

    def test_redirection_or_skipped_command_cannot_prove_link(self):
        link = f"clang++ -o $out {native.RUST}"
        for command in (f"clang++ -o $out plain.o > {native.RUST}",
                        f"clang++ -o $out plain.o 2>> {native.RUST}",
                        f"true || {link}", f"false && {link}", f"{link} >&"):
            with self.subTest(command=command):
                self.write_commands(command)
                with self.assertRaisesRegex(SystemExit, r"^FAIL .*link.*"):
                    self.check_graph(self.alternate)

    def test_ambiguous_outputs_do_not_identify_one_link(self):
        for command in (f"clang++ -o $out {native.RUST} && clang++ -o $out plain.o",
                        f"clang++ -o $out {native.RUST} -o different.so"):
            with self.subTest(command=command):
                self.write_commands(command)
                with self.assertRaisesRegex(SystemExit, r"^FAIL .*link.*"):
                    self.check_graph(self.alternate)

    def test_unreadable_command_has_fixed_diagnostic(self):
        self.write_commands(f'echo -o $out "private-path/{native.RUST}')
        with self.assertRaisesRegex(SystemExit, r"^FAIL .*link.*") as caught:
            self.check_graph(self.alternate)
        self.assertNotIn("private-path", str(caught.exception))

    def test_unexpanded_response_file_is_explained(self):
        self.write_commands("clang++ -o $out @private-inputs.rsp")
        with self.assertRaisesRegex(SystemExit, r"^FAIL .*response file") as caught:
            self.check_graph(self.alternate)
        self.assertNotIn("private-inputs", str(caught.exception))


if __name__ == "__main__":
    unittest.main()
