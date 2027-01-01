# SPDX-License-Identifier: GPL-2.0-or-later
"""Exercise the installer on synthetic local checkouts only."""
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


class OverlayPaths(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = root = Path(tmp.name).resolve()
        self.repo = repo = root / "repo"
        self.env = dict(PATH=os.defpath, HOME=str(root), TMPDIR=str(root),
                        GIT_CONFIG_NOSYSTEM="1", GIT_ALLOW_PROTOCOL="", GIT_NO_LAZY_FETCH="1")
        self.main = main = repo / "TMessagesProj/src/main"
        ui = main / "java/org/telegram/ui"
        ui.mkdir(parents=True)
        self.settings = ui / "SettingsActivity.java"
        self.settings.write_text("        items.add(SettingCell.Factory.of(1, IconBackgroundColors.BLUE.top,\n"
                                 "        switch (item.id) {\n            case 1:\n")
        self.dialogs = ui / "DialogsActivity.java"
        self.original = ("private void showItemOptions() {\n"
                         "        io.add(isCurrentThemeDark ? R.drawable.menu_day_mode_24 : R.drawable.menu_night_mode_24,\n")
        self.dialogs.write_text(self.original)
        self.board = main / "java/org/fluxgram/Board.java"
        self.license = main / "assets/fluxgram/tg-digest/LICENSE"
        self.brand = repo / "icons/brand.txt"
        self.brand.parent.mkdir()
        self.policy = repo / "policy.txt"
        for path in (self.brand, self.policy):
            path.write_text("base\n")
        for key in ("third_party/netgram/LICENSE", "third_party/tg-digest/LICENSE",
                    "android/src/org/fluxgram/Board.java"):
            (root / key).parent.mkdir(parents=True)
            (root / key).write_text("release\n")
        def git(*args):
            return subprocess.check_output(["git", *args], cwd=repo, env=self.env)
        git("init", "-q")
        git("add", ".")
        git("-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "-qm", "fixture")
        self.pin = git("rev-parse", "HEAD").decode().strip()
        self.script = root / "scripts/apply.py"
        self.script.parent.mkdir()
        self.installer = (Path(__file__).resolve().parents[1] / "apply.py").read_text()
        self.script.write_text(self.installer.replace("4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7", self.pin))

    def use_mercurygram(self):
        self.script.write_text(self.installer.replace("de8f1c5249ce884b834ccd611c411c0e8afc3dbf", self.pin))
        layers = self.root / "hosts/mercurygram"
        layers.mkdir(parents=True)
        for name, path in (("privacy", self.policy), ("branding", self.brand)):
            key = path.relative_to(self.repo).as_posix()
            (layers / (name + ".patch")).write_text(
                f"diff --git a/{key} b/{key}\n--- a/{key}\n+++ b/{key}\n@@ -1 +1 @@\n-base\n+installed\n")
        # No production verifier or upstream sources are involved in these fixtures.
        (self.script.parent / "verify-privacy.py").write_text("# synthetic host only\n")

    def install(self, *args, error=None):
        result = subprocess.run([sys.executable, "-IB", self.script, self.repo, *args],
                                env=self.env, cwd=self.root, capture_output=True, text=True)
        if error is None:
            self.assertEqual(result.returncode, 0, result.stderr)
        else:
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(error, result.stderr)
            self.assertNotIn("Traceback", result.stderr)

    def test_late_dangling_file_rejected_before_host_or_overlay_changes(self):
        self.use_mercurygram()
        self.license.parent.mkdir(parents=True)
        self.license.symlink_to("missing")
        self.install("--update-overlay", error="symlink")
        self.assertFalse(self.license.exists())
        self.assertFalse(self.board.exists())
        self.assertEqual(self.dialogs.read_text(), self.original)
        self.assertEqual(self.policy.read_text(), "base\n")
        self.assertEqual(self.brand.read_text(), "base\n")

    def test_equal_content_link_also_rejected_on_reinstall(self):
        self.install()
        self.board.rename(self.board.with_suffix(".saved"))
        self.board.symlink_to("Board.saved")
        self.install(error="symlink")
        self.install("--update-overlay", error="symlink")

    def test_parent_link_with_missing_leaf_rejected(self):
        (self.main / "other").mkdir()
        (self.main / "assets").symlink_to("other", target_is_directory=True)
        self.install(error="symlink")
        self.assertFalse(any((self.main / "other").iterdir()))
        self.assertEqual(self.dialogs.read_text(), self.original)

    def test_host_page_parent_checked_before_read(self):
        ui = self.dialogs.parent
        ui.rename(ui.with_name("pages"))
        ui.symlink_to("pages", target_is_directory=True)
        self.install("--update-overlay", error="symlink")
        self.assertFalse(self.board.exists())

    def test_patch_parent_checked_before_install(self):
        self.use_mercurygram()
        self.brand.parent.rename(self.repo / "resources")
        self.brand.parent.symlink_to("resources", target_is_directory=True)
        self.install(error="symlink")
        self.assertEqual(self.policy.read_text(), "base\n")
        self.assertEqual(self.dialogs.read_text(), self.original)

    def test_reduced_last_layer_checked_before_install_core(self):
        self.use_mercurygram()
        scripts = self.script.parent
        (scripts / "prompt_overlay.py").write_text(
            "def prepare(repo, menu, *, update):\n"
            "    assert update is False\n"
            "    return {repo / 'TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java': menu}\n")
        (scripts / "host_notices.py").write_text("def verified_notices(): return {}\n")
        (scripts / "mg_layers.py").write_text(
            "from pathlib import Path\n"
            "LAYERS = Path(__file__).parents[1] / 'hosts/mercurygram'\n"
            "BASE = ('privacy',)\nCORE = ('branding',)\n"
            "def install_core(repo): raise AssertionError('unexpected install')\n")
        for name in ("isoparser/LICENSE", "isoparser/NOTICE", "isoparser/LICENSE-h264-MIT",
                     "isoparser/isoparser-1.0.6.src.zip", "maplibre/LICENSE.md"):
            file = self.root / "third_party" / name
            file.parent.mkdir(exist_ok=True)
            file.write_bytes(b"fixture")
        self.script.write_text(self.script.read_text().replace(
            "ea8acc906cc5db7442faee7a2013ade3c928bfd8b4d8bf6b05ec1a9f51152f40", hashlib.sha256(b"fixture").hexdigest()))
        self.brand.rename(self.brand.with_suffix(".saved"))
        self.brand.symlink_to("brand.saved")
        self.install("--without-widgets", error="symlink")
        self.assertFalse(self.board.exists())
        self.assertEqual(self.dialogs.read_text(), self.original)

    def test_preserves_repeat_install_and_local_conflict_rules(self):
        self.use_mercurygram()
        self.install()
        self.install()
        self.assertEqual(self.brand.read_text(), "installed\n")
        self.assertEqual(self.policy.read_text(), "installed\n")
        self.assertEqual(self.dialogs.read_text().count("IllgramMenuActivity.prepend"), 1)
        self.board.write_text("local\n")
        self.install(error="Existing file conflicts")
        self.assertEqual(self.board.read_text(), "local\n")
        self.install("--update-overlay")
        self.assertEqual(self.board.read_text(), "release\n")
        self.dialogs.write_text("local\n")
        self.install("--update-overlay", error="Local edits")
        self.assertEqual(self.dialogs.read_text(), "local\n")


if __name__ == "__main__":
    unittest.main()
