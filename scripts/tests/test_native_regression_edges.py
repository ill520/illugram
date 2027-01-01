# SPDX-License-Identifier: GPL-2.0-or-later
"""Synthetic graph selection and late read failures. No SDK or child processes."""
import errno
import hashlib
import importlib.util
import io
import os
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch
import zipfile


root = Path(os.getenv("ILLGRAM_SOURCE_ROOT") or Path(__file__).resolve().parents[2])
spec = importlib.util.spec_from_file_location("verify_native", root / "scripts/verify-native.py")
native = importlib.util.module_from_spec(spec)
spec.loader.exec_module(native)


class NativeRegressionEdges(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="private-native ")
        self.addCleanup(temp.cleanup)
        repo = Path(temp.name).resolve()
        module = repo / "TMessagesProj"
        jni = module / "jni"
        self.stage = jni / "prebuild/build/rust-bundle-src"
        self.args = SimpleNamespace(repo=repo, inputs_only=False, static_only=False,
                                    ninja=None, unstripped=repo / "private-elf", apk=repo / "private-apk")
        lock = b"[[package]]\n" * 237
        record = f"{native.ABI} rustc=1.99.1 tinylid={native.LID[:12]}\n"
        inputs = {
            jni / "rust-bundle/Cargo.lock": lock,
            jni / "CMakeLists.txt": b"",
            self.stage / "Cargo.lock": lock,
            self.stage / "Cargo.toml": b"",
            self.stage / "rust-bundle/Cargo.toml": b"",
            jni / "prebuild/include/RUST_BUNDLE_COMMITS": record.encode(),
            jni / "prebuild/lib" / native.ABI / native.RUST: b"archive",
            self.args.unstripped: b"elf",
        }
        graph = f"build {native.MAIN}: link {native.RUST}\n  LINK_LIBRARIES = {native.RUST}\n"
        debug = module / ".cxx/Debug"
        self.selected = debug / "selected build" / native.ABI / "build.ninja"
        inputs[debug / "other" / native.ABI / "build.ninja"] = graph.encode()
        inputs[self.selected] = ("# selected\n" + graph).encode()
        for path, data in inputs.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
        with zipfile.ZipFile(self.args.apk, "w") as apk:
            apk.writestr(f"lib/{native.ABI}/{native.MAIN}", b"elf")

        self.graph_calls = []
        digest = native.digest
        pin = "89b6e1ba35ba78df3e574265318844061bc8c412fb45b1a58fbfdb917e810582"
        self.enterContext(patch.multiple(
            native, tool_output=self.tool_output, sdk_tool=lambda _: "tool", ndk_nm=lambda: "nm",
            section_hashes=lambda data: {"synthetic": data},
            digest=lambda data: pin if data == lock else digest(data)))
        self.enterContext(patch.object(native.subprocess, "Popen", side_effect=AssertionError("unexpected tool")))

    def tool_output(self, name, command, hint):
        if name == "git":
            return io.StringIO(native.LID if command[2].name == "tinylid" else native.PIN)
        if name == "ninja":
            self.graph_calls.append([str(arg) for arg in command[1:]])
            return io.StringIO(f"clang++ -o {native.MAIN} {native.RUST}\n")
        self.assertEqual(name, "llvm-nm")
        return io.StringIO(("tlottie_\ntinyasr_\ntinylid_\nmt_\nuniffi_\nJNI_OnLoad\n"
                            "Java_org_telegram_messenger_\nJava_org_telegram_SQLite_\n") * 130)

    def test_multiple_graphs_require_explicit_choice(self):
        with self.assertRaisesRegex(SystemExit, r"^FAIL expected one Ninja graph .*--ninja.*got 2$"):
            native.check(self.args)
        self.assertEqual(self.graph_calls, [])
        for selected in (self.selected, self.selected.with_name("explicit graph.ninja")):
            with self.subTest(graph=selected.name):
                if selected != self.selected:
                    selected.write_bytes(b"# explicit\n" + self.selected.read_bytes())
                self.args.ninja = selected
                self.graph_calls.clear()
                result = native.check(self.args)
                self.assertEqual(result["scope"], "apk")
                self.assertEqual(result["ninja"]["sha256"], hashlib.sha256(selected.read_bytes()).hexdigest())
                self.assertEqual(self.graph_calls, [["-C", str(selected.parent), "-f", selected.name,
                                                     "-t", "commands", native.MAIN]])

    def make_library(self, folder):
        target = (self.args.repo / "TMessagesProj/build/intermediates/cxx/Debug" / folder /
                  "obj" / native.ABI / native.MAIN)
        target.parent.mkdir(parents=True)
        target.write_bytes(b"elf")
        self.args.unstripped = None
        return target

    def test_two_graphs_one_completed_library_uses_matching_id(self):
        self.make_library("selected build")
        result = native.check(self.args)
        self.assertEqual(result["ninja"]["sha256"], hashlib.sha256(self.selected.read_bytes()).hexdigest())
        self.assertEqual(self.graph_calls[0][1], str(self.selected.parent))

    def test_missing_match_cannot_use_old_graph(self):
        self.make_library("without graph")
        with self.assertRaisesRegex(SystemExit, "missing Ninja graph"):
            native.check(self.args)
        self.assertEqual(self.graph_calls, [])

    def test_ambiguous_or_mixed_builds_are_rejected(self):
        first = self.make_library("other")
        self.make_library("selected build")
        with self.assertRaisesRegex(SystemExit, "unstripped main library"):
            native.check(self.args)
        self.args.ninja, self.args.unstripped = self.selected, first
        with self.assertRaisesRegex(SystemExit, "build IDs differ"):
            native.check(self.args)
        self.assertEqual(len(self.graph_calls), 1)

    def assert_denied(self, path, attempt, label, hint):
        self.args.ninja = self.selected
        original = io.open
        count = 0

        def restricted(file, *args, **kwargs):
            nonlocal count
            if Path(file) == path:
                count += 1
                if count == attempt:
                    raise PermissionError(errno.EACCES, "private-error", str(file))
            return original(file, *args, **kwargs)

        with patch.object(io, "open", restricted), self.assertRaises(SystemExit) as caught:
            native.check(self.args)
        self.assertEqual(count, attempt)
        message = str(caught.exception)
        self.assertTrue(message.startswith("FAIL " + label + " ("))
        self.assertIn("cannot read file", message)
        self.assertIn(hint, message)
        self.assertNotIn("private-", message)
        self.assertNotIn(str(self.args.repo), message)

    def test_apk_hash_read_denied_after_zip_read(self):
        self.assert_denied(self.args.apk, 2, "APK", "--apk")

    def test_elf_section_read_denied_after_hash_read(self):
        self.assert_denied(self.args.unstripped, 2, native.MAIN, "--unstripped")

    def test_staged_inputs_denied(self):
        for filename in ("Cargo.lock", "Cargo.toml", "rust-bundle/Cargo.toml"):
            with self.subTest(filename=filename):
                self.assert_denied(self.stage / filename, 1, "staged " + filename, "regenerate")

    def test_staged_directory_lookup_failure_is_not_absence(self):
        original = Path.stat
        for error in (errno.EACCES, errno.EIO, errno.ENOTDIR):
            def restricted(path, *args, **kwargs):
                if path == self.stage:
                    raise OSError(error, "private-error", str(path))
                return original(path, *args, **kwargs)

            with self.subTest(error=error), patch.object(Path, "stat", restricted):
                with self.assertRaisesRegex(SystemExit, r"^FAIL staged .*regenerate") as caught:
                    native.preflight(self.args.repo)
                self.assertNotIn("private-", str(caught.exception))
                self.assertNotIn(str(self.args.repo), str(caught.exception))

    def test_staged_directory_optional_when_really_absent(self):
        self.stage.rename(self.stage.with_name("unused"))
        self.assertIs(native.preflight(self.args.repo)["staged"], False)

    def test_stage_must_be_a_real_directory_when_present(self):
        original = self.stage.with_name("original")
        self.stage.rename(original)
        for target in (original, self.stage.with_name("absent")):
            self.stage.symlink_to(target)
            with self.subTest(target=target.name), self.assertRaisesRegex(SystemExit, "staged directory"):
                native.preflight(self.args.repo)
            self.stage.unlink()

    def test_link_evidence_must_have_one_explicit_target(self):
        for command in (f"echo -o {native.MAIN} {native.RUST}",
                        f"clang++ -o {native.MAIN} {native.RUST} && clang++ -o a.so -o b.so plain.o",
                        f"clang++ -o {native.MAIN} {native.RUST} -oother.so",
                        f"clang++ -o {native.MAIN} {native.RUST} @inputs.rsp"):
            with self.subTest(command=command), self.assertRaisesRegex(SystemExit, "link"):
                native.check_link_command(command)

    def test_link_spellings_and_redirects(self):
        for command in (f'clang++ -o"build space/{native.MAIN}" {native.RUST}',
                        f'ld.lld -o {native.MAIN} -l:{native.RUST}',
                        f'aarch64-linux-android24-clang++ 2>&1 -o {native.MAIN} {native.RUST}',
                        f'clang++ -o {native.MAIN} 2>&1 {native.RUST}'):
            with self.subTest(command=command):
                self.assertEqual(native.check_link_command(command), 1)

    def test_stage_report_matches_only_inspected_snapshot(self):
        original = Path.stat
        lookups = []

        def inspected(path, *args, **kwargs):
            if path == self.stage:
                lookups.append(True)
                if len(lookups) > 1:
                    raise FileNotFoundError
            return original(path, *args, **kwargs)

        with patch.object(Path, "stat", inspected):
            self.assertIs(native.preflight(self.args.repo)["staged"], True)
        self.assertEqual(len(lookups), 1)


if __name__ == "__main__":
    unittest.main()
