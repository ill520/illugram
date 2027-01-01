# SPDX-License-Identifier: GPL-3.0-or-later
"""Exercise only checkout() with synthetic inputs. No Git, SDK or build commands."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(os.getenv("ILLGRAM_SOURCE_ROOT") or Path(__file__).resolve().parents[2])
STUBS = r"""
set -euo pipefail
git() {
  if [[ "$1" == init ]]; then
    mkdir -p "$3/.git"
    return
  fi
  [[ "$1" == -C ]] || return 91
  case "$3" in
    remote) [[ "$6" == fixture ]] ;;
    fetch)
      printf 'attempt\n' >> "$root/attempts"
      [[ "$fault" != interrupt ]] ;;
    checkout) printf '%s\n' "$5" > "$2/.git/HEAD" ;;
    ls-files)
      if [[ "$fault" == untracked ]]; then echo 'fresh.cpp'; fi
      [[ "$fault" != unavailable ]] ;;
    rev-parse)
      [[ -f "$2/.git/HEAD" ]] || return 92
      if [[ "$fault" == wrong ]]; then echo other; else echo "$(<"$2/.git/HEAD")"; fi ;;
    diff)
      if [[ "$fault" == concurrent ]]; then
        mkdir "$root/$name"
        printf original > "$root/$name/marker"
      fi
      [[ "$fault" != dirty ]] ;;
    *) return 93 ;;
  esac
}
cmp() { [[ "$fault" != mismatch ]]; }
"""


class TdCheckoutRecoveryTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(prefix="td recovery ")
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        # Do not expose any other executables to the extracted function.
        self.tools = self.root / "tools"
        self.tools.mkdir()
        for command in ("mkdir", "mktemp", "mv", "rmdir"):
            (self.tools / command).symlink_to(shutil.which(command))
        script = (ROOT / "scripts/td-native.sh").read_text(encoding="utf-8")
        start = script.index("checkout() {")
        end = script.index("\n}", start) + 2
        self.body = STUBS + script[start:end] + '\ncheckout fixture pinned "$root/$name"\n'

    def checkout(self, fault="", name="src"):
        return subprocess.run(
            [shutil.which("bash"), "-c", self.body], cwd=self.root,
            env=dict(PATH=str(self.tools), root=str(self.root), fault=fault, name=name),
            text=True, capture_output=True, timeout=10)

    def test_interrupted_then_retry_and_reuse(self):
        for name in ("src", "boringssl"):
            target = self.root / name
            self.assertNotEqual(self.checkout("interrupt", name).returncode, 0)
            absent = not target.exists()
            retry = self.checkout(name=name)
            self.assertEqual(retry.returncode, 0, retry.stderr)
            self.assertTrue(absent, "interrupted fetch published a partial directory")
            self.assertEqual((target / ".git/HEAD").read_text(), "pinned\n")
            self.assertEqual(self.checkout("interrupt", name).returncode, 0)
        self.assertEqual((self.root / "attempts").read_text().splitlines(), ["attempt"] * 4)

    def test_existing_partial_tree_is_preserved(self):
        target = self.root / "src"
        (target / ".git").mkdir(parents=True)
        (target / "marker").write_text("original")
        result = self.checkout()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("TD_BUILD_DIR", result.stderr)
        self.assertEqual((target / "marker").read_text(), "original")
        self.assertFalse((self.root / "attempts").exists())

    def test_reject_before_publication(self):
        for fault in ("wrong", "dirty", "mismatch", "untracked", "unavailable"):
            with self.subTest(fault=fault):
                self.assertNotEqual(self.checkout(fault).returncode, 0)
                self.assertFalse((self.root / "src").exists())

    def test_concurrent_destination_is_not_replaced(self):
        result = self.checkout("concurrent")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("TD_BUILD_DIR", result.stderr)
        target = self.root / "src"
        self.assertEqual(list(target.iterdir()), [target / "marker"])
        self.assertEqual((target / "marker").read_text(), "original")


if __name__ == "__main__":
    unittest.main()
