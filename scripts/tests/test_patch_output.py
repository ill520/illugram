# SPDX-License-Identifier: GPL-2.0-or-later
"""Exercise the real patch script and Git in a temporary, unborn repository."""
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


# Only the upstream revision and empty base are synthetic. Keep all diff, add,
# ignore handling and apply checks real. Faults run after the actual Git checks.
GIT = r"""#!/bin/sh
set -eu
if [ "$1" = -C ] && [ "$3" = rev-parse ]; then
    echo 4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7
    exit
fi
if [ "$1" = read-tree ]; then
    exec "$REAL_GIT" read-tree --empty
fi
"$REAL_GIT" "$@"
if [ "$1 $2" = 'apply --check' ] && [ "$FAULT" = reverse ]; then exit 71; fi
if [ "$1 $2 $3" = 'apply --cached --check' ]; then
    case "$FAULT" in
        forward) exit 72 ;;
        link) ln -s "$HOME/missing" "$OUT" ;;
        late) printf original > "$OUT" ;;
        race)
            touch "$HOME/ready-$WRITER"
            for i in $(seq 1 200); do
                if [ -f "$HOME/ready-1" ] && [ -f "$HOME/ready-2" ]; then exit 0; fi
                sleep 0.02
            done
            exit 73 ;;
    esac
fi
"""


class PatchOutputTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="patch tests ")
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name).resolve()
        self.root = self.home / "script root"
        self.script = self.root / "scripts/patch.sh"
        self.script.parent.mkdir(parents=True)
        shutil.copyfile(Path(__file__).resolve().parents[1] / "patch.sh", self.script)
        shutil.copyfile(Path(__file__).resolve().parents[1] / "verify-patch.py",
                        self.script.with_name("verify-patch.py"))
        self.repo = self.home / "host tree"
        self.repo.mkdir()
        self.out = self.root / "out space/new file.patch"
        self.out.parent.mkdir()
        wrapper = self.home / "git"
        wrapper.write_text(GIT)
        wrapper.chmod(0o700)
        self.env = dict(PATH=str(self.home) + os.pathsep + os.environ["PATH"],
                        HOME=str(self.home), TMPDIR=str(self.home), GIT_CONFIG_NOSYSTEM="1",
                        REAL_GIT=shutil.which("git"), OUT=str(self.out))
        (self.repo / "unrelated").write_text("developer staged work\n")
        for args in (["init", "-q"], ["add", "--", "unrelated"]):
            subprocess.run([self.env["REAL_GIT"], *args], cwd=self.repo, env=self.env, check=True)
        self.index = self.repo / ".git/index"
        self.original = self.index.read_bytes()
        main = self.repo / "TMessagesProj/src/main"
        for name in ("DialogsActivity", "IllgramMenuActivity", "FluxgramActivity", "FluxHost", "FluxPolicy",
                     "FluxUpdates", "ArchiveImport"):
            file = main / f"java/org/telegram/ui/{name}.java"
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text(name + "\n")
            if name != "DialogsActivity":
                module = "hosts/official" if name == "FluxHost" else "integration"
                overlay = self.root / module / f"src/org/telegram/ui/{name}.java"
                overlay.parent.mkdir(parents=True, exist_ok=True)
                overlay.write_bytes(file.read_bytes())
        for name in ("java/org/fluxgram/Test.java", "java/org/fluxgram/Other.java",
                     "assets/fluxgram/netgram/LICENSE", "assets/fluxgram/tg-digest/LICENSE",
                     "assets/fluxgram/omit.tmp"):
            file = main / name
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text("fixture\n")
        self.extra = main / "assets/fluxgram/notes.txt"
        for name in ("core/src/org/fluxgram/Test.java", "android/src/org/fluxgram/Other.java"):
            src = self.root / name
            src.parent.mkdir(parents=True, exist_ok=True)
            src.write_text("fixture\n")
        (self.repo / ".gitignore").write_text("*.tmp\n")

    def tearDown(self):
        self.assertEqual(self.index.read_bytes(), self.original)
        self.assertFalse(list(self.root.rglob("staging.*")))
        self.assertFalse(list(self.root.rglob(".patch-*")))

    def run_patch(self, fault="", writer=0, target=None):
        return subprocess.run(["/bin/bash", self.script, self.repo, target or self.out],
                              cwd=self.home, env=dict(self.env, FAULT=fault, WRITER=str(writer)),
                              text=True, capture_output=True, timeout=15)

    def test_relative_name_with_spaces_and_ignored_child(self):
        result = self.run_patch(target="new folder/sub dir/result file.patch")
        self.assertEqual(result.returncode, 0, result.stderr)
        data = (self.root / "new folder/sub dir/result file.patch").read_text()
        self.assertIn("FluxUpdates.java", data)
        self.assertIn("ArchiveImport.java", data)
        self.assertIn("IllgramMenuActivity.java", data)
        self.assertIn("DialogsActivity.java", data)
        self.assertNotIn("SettingsActivity.java", data)
        self.assertNotIn("omit.tmp", data)
        self.assertNotIn("unrelated", data)
        self.assertEqual(data.count("diff --git "), 11)

    def test_next_integration_class_included_from_sources(self):
        name = "org/telegram/ui/AdditionalControl.java"
        (self.root / "integration/src" / name).write_text("additional\n")
        (self.repo / "TMessagesProj/src/main/java" / name).write_text("additional\n")
        result = self.run_patch()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(name, self.out.read_text())

    def test_archive_helper_drift_rejected(self):
        (self.repo / "TMessagesProj/src/main/java/org/telegram/ui/ArchiveImport.java").write_text("stale\n")
        self.assertNotEqual(self.run_patch().returncode, 0)
        self.assertFalse(self.out.exists())

    def test_explicitly_ignored_required_path_rejected(self):
        (self.repo / ".gitignore").write_text("FluxHost.java\n")
        self.assertNotEqual(self.run_patch().returncode, 0)
        self.assertFalse(self.out.exists())

    def test_nested_required_source_ignored(self):
        (self.repo / ".gitignore").write_text("*.tmp\nTest.java\n")
        self.assertNotEqual(self.run_patch().returncode, 0)
        self.assertFalse(self.out.exists())

    def test_unexpected_file_not_published(self):
        self.extra.write_text("local notes\n")
        self.assertNotEqual(self.run_patch().returncode, 0)
        self.assertFalse(self.out.exists())

    def test_prior_file_refused_before_generation(self):
        self.out.write_bytes(b"original")
        self.assertEqual(self.run_patch().returncode, 2)
        self.assertEqual(self.out.read_bytes(), b"original")

    def test_existing_and_dangling_symlinks_refused(self):
        referent = self.home / "original"
        self.out.symlink_to(referent)
        self.assertEqual(self.run_patch().returncode, 2)
        self.assertFalse(referent.exists())
        referent.write_bytes(b"original")
        self.assertEqual(self.run_patch().returncode, 2)
        self.assertTrue(self.out.is_symlink())
        self.assertEqual(referent.read_bytes(), b"original")

    def test_parent_link_refused(self):
        (self.root / "link").symlink_to(self.out.parent)
        result = self.run_patch(target="link/child/patch")
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse((self.out.parent / "child").exists())

    def test_directory_suffix_cannot_become_a_file(self):
        for suffix in ("/", "/.", "/.."):
            with self.subTest(suffix=suffix):
                self.assertEqual(self.run_patch(target=str(self.out) + suffix).returncode, 2)
                self.assertFalse(self.out.exists())

    def test_linked_staging_root_refused(self):
        (self.root / "build").symlink_to(self.out.parent)
        self.assertEqual(self.run_patch().returncode, 2)
        self.assertEqual(list(self.out.parent.iterdir()), [])

    def test_staging_failure_stops_before_index_use(self):
        mktemp = self.home / "mktemp"
        mktemp.write_text("#!/bin/sh\nexit 74\n")
        mktemp.chmod(0o700)
        self.assertEqual(self.run_patch().returncode, 74)
        self.assertFalse(self.out.exists())

    def test_failed_reverse_and_forward_checks(self):
        for fault, status in (("reverse", 71), ("forward", 72)):
            with self.subTest(fault=fault):
                result = self.run_patch(fault)
                self.assertEqual(result.returncode, status, result.stderr)
                self.assertFalse(self.out.exists())

    def test_concurrent_file_or_link_unchanged(self):
        self.assertNotEqual(self.run_patch("late").returncode, 0)
        self.assertEqual(self.out.read_bytes(), b"original")
        self.out.unlink()
        self.assertNotEqual(self.run_patch("link").returncode, 0)
        self.assertTrue(self.out.is_symlink())
        self.assertFalse((self.home / "missing").exists())

    def test_two_publishers_reach_final_check_before_one_wins(self):
        with ThreadPoolExecutor(2) as pool:
            results = list(pool.map(lambda n: self.run_patch("race", n), [1, 2]))
        self.assertEqual(sorted(r.returncode for r in results), [0, 1], results)
        self.assertEqual(self.out.read_text().count("diff --git "), 11)
        self.assertIn("ArchiveImport.java", self.out.read_text())


if __name__ == "__main__":
    unittest.main()
