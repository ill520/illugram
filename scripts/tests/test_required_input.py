# SPDX-License-Identifier: GPL-2.0-or-later
"""Offline regression for verify-native's required input diagnostics."""
import errno
import importlib.util
import io
from pathlib import Path
import re
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch
import zipfile


spec = importlib.util.spec_from_file_location(
    "verify_native", Path(__file__).resolve().parents[1] / "verify-native.py")
native = importlib.util.module_from_spec(spec)
spec.loader.exec_module(native)


class RequiredInputTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="private-input ")
        self.addCleanup(temp.cleanup)
        self.repo = Path(temp.name).resolve()

    def check_message(self, message, label, reason):
        self.assertRegex(message, rf"^FAIL {re.escape(label)} \([^)]+\): {reason}, "
                                  r"(restore|regenerate|check|rebuild) .+\Z")
        self.assertNotIn(str(self.repo), message)
        self.assertNotIn("private-", message)

    def test_missing_lock_cli(self):
        # Reproduce the original failure with only the two Git revisions stubbed.
        git = self.repo / "git"
        git.write_text('#!/bin/sh\ncase "$2" in\n'
                       f'*/tinylid) echo {native.LID} ;;\n*) echo {native.PIN} ;;\nesac\n')
        git.chmod(0o700)
        result = subprocess.run([sys.executable, "-IB", native.__file__, self.repo, "--inputs-only"],
                                env={"PATH": str(self.repo)}, capture_output=True, text=True)
        self.assertEqual(result.returncode, 1)
        self.assertEqual(result.stdout, "")
        self.check_message(result.stderr.rstrip(), "Cargo.lock", "missing file")

    def test_missing_binary_when_nm_exits_nonzero(self):
        # A real nm typically exits before producing any symbols for a missing input.
        nm = self.repo / "llvm-nm"
        nm.write_text('#!/bin/sh\necho "private-error $3" >&2\nexit 1\n')
        nm.chmod(0o700)
        for label, name in ((native.RUST, native.RUST), (native.MAIN, "private-elf")):
            with self.subTest(label=label):
                with self.assertRaises(SystemExit) as caught:
                    native.symbols(nm, self.repo / name, ("tlottie_",))
                self.check_message(str(caught.exception), label, "missing file")

    def prepare_inputs(self):
        jni = self.repo / "TMessagesProj/jni"
        stage = jni / "prebuild/build/rust-bundle-src"
        lock = b"[[package]]\n" * 237
        record = f"{native.ABI} rustc=1.99.1 tinylid={native.LID[:12]}\n"
        graph = f"build {native.MAIN} {native.RUST}\n LINK_LIBRARIES = {native.RUST}\n"
        self.args = SimpleNamespace(repo=self.repo, inputs_only=False, static_only=False,
                                    ninja=self.repo / "private-graph", unstripped=self.repo / "private-elf",
                                    apk=self.repo / "private-apk")
        self.text_inputs = {
            "Cargo.lock": (jni / "rust-bundle/Cargo.lock", lock),
            "CMakeLists.txt": (jni / "CMakeLists.txt", b"# private-content\n"),
            "staged Cargo.lock": (stage / "Cargo.lock", lock),
            "staged Cargo.toml": (stage / "Cargo.toml", b""),
            "staged rust-bundle/Cargo.toml": (stage / "rust-bundle/Cargo.toml", b""),
            "RUST_BUNDLE_COMMITS": (jni / "prebuild/include/RUST_BUNDLE_COMMITS", record.encode()),
            "Ninja graph": (self.args.ninja, graph.encode()),
        }
        self.inputs = {label: path for label, (path, _) in self.text_inputs.items()}
        self.inputs[native.RUST] = jni / "prebuild/lib" / native.ABI / native.RUST
        self.inputs[native.MAIN] = self.args.unstripped
        self.inputs["APK"] = self.args.apk
        for label, path in self.inputs.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(self.text_inputs[label][1] if label in self.text_inputs else b"binary")
        with zipfile.ZipFile(self.args.apk, "w") as apk:
            apk.writestr(f"lib/{native.ABI}/{native.MAIN}", b"binary")

        # Exercise actual file reads, replacing only external tools, the lock pin and ELF parser.
        def tool_output(name, command, hint):
            if name == "git":
                return io.StringIO(native.LID if command[2].name == "tinylid" else native.PIN)
            if name == "ninja":
                return io.StringIO(f"clang++ -o {native.MAIN} {native.RUST}\n")
            self.assertEqual(name, "llvm-nm")
            return io.StringIO(("tlottie_\ntinyasr_\ntinylid_\nmt_\nuniffi_\nJNI_OnLoad\n"
                                "Java_org_telegram_messenger_\nJava_org_telegram_SQLite_\n") * 130)

        digest = native.digest
        pin = "89b6e1ba35ba78df3e574265318844061bc8c412fb45b1a58fbfdb917e810582"
        mocks = patch.multiple(native, tool_output=tool_output, sdk_tool=lambda _: "tool",
                               section_hashes=lambda _: {}, digest=lambda data: pin if data == lock else digest(data))
        mocks.start()
        self.addCleanup(mocks.stop)

    def test_valid_inputs(self):
        self.prepare_inputs()
        result = native.check(self.args)
        self.assertEqual(result["scope"], "apk")
        self.assertEqual(result["inputs"]["locked_packages"], 237)
        self.assertEqual(result["apk"]["sha256"], native.digest(self.args.apk.read_bytes()))

    def test_missing_by_stage(self):
        self.prepare_inputs()
        for label, path in self.inputs.items():
            with self.subTest(label=label):
                data = path.read_bytes()
                path.unlink()
                try:
                    with self.assertRaises(SystemExit) as caught:
                        native.check(self.args)
                    self.check_message(str(caught.exception), label, "missing file")
                finally:
                    path.write_bytes(data)

    def test_unreadable_by_stage(self):
        self.prepare_inputs()
        original = io.open

        # chmod(000) does not reliably deny reads in a privileged build environment.
        def restricted(file, *args, **kwargs):
            if Path(file) == path:
                raise PermissionError(errno.EACCES, "private-error", str(file))
            return original(file, *args, **kwargs)

        for label, path in self.inputs.items():
            with self.subTest(label=label), patch.object(io, "open", restricted):
                with self.assertRaises(SystemExit) as caught:
                    native.check(self.args)
                self.check_message(str(caught.exception), label, "cannot read file, check permissions and file type")

    def test_bad_encoding_by_stage(self):
        self.prepare_inputs()
        for label, (path, data) in self.text_inputs.items():
            with self.subTest(label=label):
                path.write_bytes(b"private-content\xff")
                try:
                    with self.assertRaises(SystemExit) as caught:
                        native.check(self.args)
                    self.check_message(str(caught.exception), label, "invalid UTF-8 encoding")
                finally:
                    path.write_bytes(data)


if __name__ == "__main__":
    unittest.main()
