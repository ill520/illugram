# SPDX-License-Identifier: GPL-2.0-or-later
"""Exercise the isolated privacy CLI with synthetic files and no host checkout."""
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest


# Keep argument parsing, file handling and both sibling checks real. Stub only
# the Git calls and the Java policy checks on the synthetic text.
DRIVER = """
import runpy, sys
from unittest.mock import Mock, patch
sys.argv.pop(0)
main = runpy.run_path(sys.argv[0])["main"]
negative = {"history locked", "protected screens", "embedded FCM absent",
            "sponsored messages", "package", "updater disabled"}
def git(cmd):
    if cmd[3:] == ["rev-parse", "HEAD"]:
        return main.__globals__["PIN"].encode("utf-8")
    assert cmd[3] == "show"
    return "合成".encode("utf-8")
main.__globals__["rules"] = Mock(side_effect=[(negative, 6), (set(), 6), (set(), 6)])
with patch("subprocess.check_output", git), patch("subprocess.run"):
    main()
"""


class PrivacyEntryTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="privacy cli ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.script = self.root / "scripts/verify-privacy.py"
        self.script.parent.mkdir()
        shutil.copyfile(Path(__file__).resolve().parents[1] / self.script.name, self.script)
        self.repo = self.root / "repo"
        self.repo.mkdir()
        target = self.root / "hosts/mercurygram/privacy.patch"
        target.parent.mkdir(parents=True)
        target.write_text("".join(f"diff --git a/{i} b/{i}\n" for i in range(17)), encoding="utf-8")
        for i in range(17):
            (self.repo / str(i)).write_text("合成", encoding="utf-8")
        for name, func in (("mg_layers", "verify_core"), ("prompt_overlay", "verify")):
            (self.repo / (name + ".py")).write_text("raise AssertionError('cwd')", encoding="utf-8")
            self.script.with_name(name + ".py").write_text(
                f"def {func}(repo):\n    print('{func}', repo.name)\n", encoding="utf-8")

    def invoke(self, *flags):
        return subprocess.run([sys.executable, "-IB", "-c", DRIVER, self.script, ".", *flags],
                              cwd=self.repo, capture_output=True, encoding="utf-8", timeout=10)

    def test_isolated_reduced_overlay(self):
        result = self.invoke("--installed", "--without-widgets")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("verify_core repo\nverify repo\nPASS", result.stdout)

    def test_failed_overlay_stops_verification(self):
        self.script.with_name("prompt_overlay.py").write_text(
            "def verify(repo): raise SystemExit('overlay mismatch')", encoding="utf-8")
        result = self.invoke("--installed", "--without-widgets")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("overlay mismatch", result.stderr)
        self.assertNotIn("PASS", result.stdout)

    def test_plain_install_needs_no_reduced_modules(self):
        self.script.with_name("mg_layers.py").unlink()
        result = self.invoke("--installed")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("installed files checked", result.stdout)

    def test_missing_or_linked_verifier_fails_closed(self):
        module = self.script.with_name("mg_layers.py")
        module.unlink()
        for linked in (False, True):
            with self.subTest(linked=linked):
                if linked:
                    module.symlink_to(self.repo / module.name)
                result = self.invoke("--installed", "--without-widgets")
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("missing or linked verifier mg_layers.py", result.stderr)
                self.assertNotIn("PASS", result.stdout)


if __name__ == "__main__":
    unittest.main()
