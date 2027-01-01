# SPDX-License-Identifier: GPL-2.0-or-later
"""Exercise the diagnostic build entry point with local, non-installable fixtures."""
from hashlib import sha256
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


TOOL = r"""#!/bin/sh
set -eu
case "$(basename "$0")" in
  javac|jar|d8|zip|aapt2|keytool|aapt) exit 0 ;;
  zipalign)
    if [ "$1" = -f ]; then printf aligned > "$4"; fi ;;
  apksigner)
    if [ "$1" = sign ]; then
      while [ "$1" != --out ]; do shift; done
      printf 'fixture-only' > "$2"
    else
      case "$FAULT" in
        verify) exit 2 ;;
        race) printf 'other build' > "$FLUXGRAM_DIAGNOSTICS_APK" ;;
      esac
    fi ;;
esac
"""


class DiagnosticOutputTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="diagnostic output ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.diag = self.root / "diagnostics"
        for folder in ("build", "src", "res"):
            (self.diag / folder).mkdir(parents=True)
        self.script = self.diag / "build.sh"
        shutil.copyfile(Path(__file__).resolve().parents[2] / "diagnostics/build.sh", self.script)
        (self.root / "LICENSE").write_text("fixture")
        self.old = self.diag / "build/Fluxgram-network.apk"
        self.old.write_text("previous")
        self.new = self.root / "new candidate.apk"
        sdk = self.root / "local SDK"
        jar = sdk / "platforms/android-35/android.jar"
        jar.parent.mkdir(parents=True)
        jar.touch()
        tools = sdk / "build-tools/35.0.0"
        tools.mkdir(parents=True)
        for exe in "javac jar keytool zip d8 aapt2 aapt zipalign apksigner".split():
            (tools / exe).write_text(TOOL)
            (tools / exe).chmod(0o700)
        self.env = dict(PATH=str(tools) + os.pathsep + os.environ["PATH"], HOME=str(self.root),
                        ANDROID_HOME=str(sdk), TMPDIR=str(self.root), PYTHONDONTWRITEBYTECODE="1")

    def build(self, output=None, fault=""):
        env = dict(self.env, FAULT=fault)
        if output is not None:
            env["FLUXGRAM_DIAGNOSTICS_APK"] = str(output)
        return subprocess.run(["bash", self.script], cwd=self.root, env=env, timeout=25,
                              text=True, capture_output=True)

    def test_isolated_output_and_digest(self):
        p = self.build(self.new)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertEqual(self.old.read_text(), "previous")
        self.assertEqual(self.new.read_text(), "fixture-only")
        self.assertIn(sha256(self.new.read_bytes()).hexdigest(), p.stdout)
        self.assertIn(str(self.new), p.stdout)

    def test_refuse_existing_file_and_dangling_link(self):
        self.new.write_text("previous selection")
        link = self.root / "broken.apk"
        link.symlink_to(self.root / "absent")
        for path in (self.new, link):
            with self.subTest(path=path.name):
                p = self.build(path)
                self.assertNotEqual(p.returncode, 0)
                self.assertIn("已存在", p.stderr)
        self.assertTrue(link.is_symlink())
        self.assertFalse(link.exists())
        self.assertEqual(self.new.read_text(), "previous selection")
        self.assertEqual(self.old.read_text(), "previous")

    def test_invalid_explicit_paths_do_not_fall_back_to_old_apk(self):
        for path in ("", "relative.apk", self.root / "no-parent/target.apk", self.root / "output.txt"):
            with self.subTest(path=str(path)):
                p = self.build(path)
                self.assertNotEqual(p.returncode, 0)
                self.assertIn("APK", p.stderr)
                self.assertNotIn(str(self.root), p.stderr)
                self.assertEqual(self.old.read_text(), "previous")

    def test_failed_verification_does_not_publish(self):
        self.assertNotEqual(self.build(self.new, "verify").returncode, 0)
        self.assertFalse(self.new.exists())
        self.assertEqual(self.old.read_text(), "previous")

    def test_invalid_basename_and_linked_parent_are_refused(self):
        parent = self.root / "redirect"
        parent.symlink_to(self.diag)
        for path in (self.root / ".apk", self.root / " .apk", parent / "build/test.apk"):
            with self.subTest(path=str(path)):
                result = self.build(path)
                self.assertNotEqual(result.returncode, 0)
                self.assertFalse(path.exists())

    def test_publication_link_is_local_to_destination(self):
        # 仅模拟跨分区的链接语义，保留真实的目录与原子落盘操作。
        import sys
        from unittest.mock import patch
        snippets = self.script.read_text(encoding="utf-8").split("<<'PY'\n")
        code = snippets[-1].split("\nPY\n")[0]
        source = self.diag / "build/from-stage.apk"
        source.write_bytes(b"fixture")
        link = os.link

        def same_dir(src, dst, **kwargs):
            self.assertEqual(Path(src).parent, Path(dst).parent)
            self.assertEqual(kwargs["src_dir_fd"], kwargs["dst_dir_fd"])
            self.assertTrue(os.path.samestat(os.fstat(kwargs["src_dir_fd"]), self.new.parent.stat()))
            return link(src, dst, **kwargs)

        with patch.object(os, "link", same_dir), patch.object(sys, "argv", [
                "-", str(source), str(self.new), sha256(source.read_bytes()).hexdigest()]):
            exec(compile(code, "<publication>", "exec"), {})
        self.assertEqual(self.new.read_bytes(), source.read_bytes())
        self.assertEqual(list(self.new.parent.glob(".diagnostic-*")), [])

    def test_digest_mismatch_during_copy_leaves_no_output(self):
        digest = self.root / "local SDK/build-tools/35.0.0/sha256sum"
        digest.write_text("#!/bin/sh\necho " + "0" * 64 + "\n")
        digest.chmod(0o700)
        result = self.build(self.new)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("SHA-256", result.stderr)
        self.assertFalse(self.new.exists())
        self.assertEqual(list(self.new.parent.glob(".diagnostic-*")), [])

    def test_failed_or_incomplete_digest_never_publishes(self):
        digest = self.root / "local SDK/build-tools/35.0.0/sha256sum"
        for command in ("exit 1", "echo incomplete"):
            with self.subTest(command=command):
                digest.write_text("#!/bin/sh\n" + command + "\n")
                digest.chmod(0o700)
                p = self.build(self.new)
                self.assertNotEqual(p.returncode, 0)
                self.assertFalse(self.new.exists())
                self.assertEqual(self.old.read_text(), "previous")
                self.assertIn("SHA-256", p.stderr)

    def test_later_writer_keeps_its_file(self):
        p = self.build(self.new, "race")
        self.assertNotEqual(p.returncode, 0)
        self.assertEqual(self.new.read_text(), "other build")
        self.assertEqual(self.old.read_text(), "previous")
        self.assertNotIn(str(self.root), p.stderr)

    def test_unset_retains_default_command(self):
        self.old.unlink()
        p = self.build()
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertEqual(self.old.read_text(), "fixture-only")
        self.assertFalse(self.new.exists())


if __name__ == "__main__":
    unittest.main()
