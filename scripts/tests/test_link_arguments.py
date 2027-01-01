# SPDX-License-Identifier: GPL-2.0-or-later
"""Check final link arguments as text only, without invoking a toolchain."""
import importlib.util
from pathlib import Path
import shlex
import unittest


root = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("verify_native", root / "scripts/verify-native.py")
native = importlib.util.module_from_spec(spec)
spec.loader.exec_module(native)

OPTIONS = ("-I", "-L", "-D", "-isystem", "-MF", "-include", "-Xlinker", "-Xclang")
TARGET = "output directory/libtmessages.49.so"
ARCHIVE = "archive directory/libtgrust_core.a"


class LinkArguments(unittest.TestCase):
    def test_option_value_is_not_an_archive_input(self):
        for flag in OPTIONS:
            with self.subTest(flag=flag), self.assertRaisesRegex(SystemExit, "link"):
                native.check_link_command(shlex.join(
                    ["clang++", flag, ARCHIVE, "plain.o", "-o", TARGET]))

    def test_option_value_does_not_hide_real_input(self):
        for flag in OPTIONS:
            with self.subTest(flag=flag):
                command = shlex.join(["clang++", flag, "other value", ARCHIVE, "-o", TARGET])
                self.assertEqual(native.check_link_command(command), 1)

    def test_forwarded_argument_is_not_a_driver_option(self):
        for args in (["-Xclang", "-l:libtgrust_core.a", "-o", TARGET],
                     ["-Xclang", "-o" + TARGET, ARCHIVE]):
            with self.subTest(args=args), self.assertRaisesRegex(SystemExit, "link"):
                native.check_link_command(shlex.join(["clang++", "plain.o", *args]))

    def test_non_output_options_preserve_explicit_output(self):
        for flag in ("-ObjC", "-fopenmp"):
            for args in ([flag, "-o", TARGET], ["-o", TARGET, flag]):
                with self.subTest(args=args):
                    command = shlex.join(["clang++", ARCHIVE, *args])
                    self.assertEqual(native.check_link_command(command), 1)

    def test_multiple_and_indirect_outputs_are_ambiguous(self):
        # Clang -### for the pinned NDK shows -openmp selects an output named penmp.
        for flags in (["-openmp"], ["-Xlinker", "-o", "-Xlinker", "other.so"],
                      ["-Wl,-o,other.so"], ["-Wl,--output=other.so"], ["-Wl,@inputs.rsp"]):
            with self.subTest(flags=flags), self.assertRaisesRegex(SystemExit, "link"):
                native.check_link_command(shlex.join(["clang++", ARCHIVE, "-o", TARGET, *flags]))
        with self.assertRaisesRegex(SystemExit, "link"):
            native.check_link_command(shlex.join(["clang++", "-openmp", "-o", TARGET, ARCHIVE]))

    def test_attached_output_and_exact_archive_spellings(self):
        for output in ("-o" + TARGET, "--output=" + TARGET):
            for archive in (ARCHIVE, "-l:libtgrust_core.a"):
                with self.subTest(output=output, archive=archive):
                    command = shlex.join(["ld.lld", output, "object file.o", archive])
                    self.assertEqual(native.check_link_command(command), 1)

    def test_close_archive_names_are_not_exact_inputs(self):
        for archive in (ARCHIVE + ".old", "-l:libtgrust_core.a.tmp"):
            with self.subTest(archive=archive), self.assertRaisesRegex(SystemExit, "link"):
                native.check_link_command(shlex.join(["ld.lld", "-o", TARGET, archive]))

    def test_quotes_redirects_and_option_terminator(self):
        target = f"clang++ -o {native.MAIN}"
        for command in (f'2>err LC_ALL=C {target} -l :{native.RUST}',
                        f'{target} -I 2>err "include dir" -- "a#b/{native.RUST}"',
                        f'{target} "a && b/{native.RUST}" 2>&1 && :'):
            with self.subTest(command=command):
                self.assertEqual(native.check_link_command(command), 1)
        for command in (f'{target} -I 2>err {native.RUST}', f'{target} plain.o # {native.RUST}',
                        f'echo "&&" {target} {native.RUST}', f'clang++ -- -o {native.MAIN} {native.RUST}',
                        f'{target} {native.RUST} -MF', f'{target} {native.RUST} > && :'):
            with self.subTest(command=command), self.assertRaisesRegex(SystemExit, "link"):
                native.check_link_command(command)


if __name__ == "__main__":
    unittest.main()
