# SPDX-License-Identifier: GPL-2.0-or-later
"""Exercise overlapping layers against local synthetic commits only."""
import importlib.util
from hashlib import sha256
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from types import SimpleNamespace
from unittest.mock import patch


class LayerTest(unittest.TestCase):
    def setUp(self):
        spec = importlib.util.spec_from_file_location(
            "mg_layers", Path(__file__).resolve().parents[1] / "mg_layers.py")
        layers = self.layers = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(layers)
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        env = patch.dict(os.environ, dict(PATH=os.defpath, HOME=str(root),
                         GIT_CONFIG_NOSYSTEM="1", GIT_ALLOW_PROTOCOL="", GIT_NO_LAZY_FETCH="1"),
                         clear=True)
        env.start()
        self.addCleanup(env.stop)
        self.repo = root / "repo"
        self.repo.mkdir()
        def git(*args):
            return subprocess.check_output(["git", *args], cwd=self.repo)
        git("init", "-q")
        self.file = self.repo / "build.gradle"
        self.file.write_text("0\na\nb\nc\nd\ne\n")
        git("add", "build.gradle")
        git("-c", "user.name=Test", "-c", "user.email=test@example.invalid",
            "commit", "-q", "-m", "base")
        layers.PIN = git("rev-parse", "HEAD").decode().strip()
        layers.LAYERS = root
        for i, name in enumerate(layers.BASE + layers.CORE):
            (root / (name + ".patch")).write_text(
                "diff --git a/build.gradle b/build.gradle\n--- a/build.gradle\n+++ b/build.gradle\n"
                f"@@ -1,4 +1,4 @@\n-{i}\n+{i+1}\n a\n b\n c\n")

    def chat_layers(self):
        # 独立模拟旧账号层、聊天层和最终重建，复用真实 Git 索引、升级及导出流程。
        layers = self.layers
        layers.FIRST_CORE = ("account-routes",)
        layers.CORE = layers.FIRST_CORE + ("chat-modules",)
        name = "TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java"
        self.home = self.repo / name
        self.home.parent.mkdir(parents=True)
        self.home.write_bytes(b"original\n")
        subprocess.run(["git", "add", name], cwd=self.repo, check=True)
        subprocess.run(["git", "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                        "commit", "-qm", "合成首页"], cwd=self.repo, check=True)
        layers.PIN = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=self.repo, text=True).strip()
        for layer, before, after in (("account-routes", "original", "account"),
                                     ("chat-modules", "account", "chat")):
            (layers.LAYERS / (layer + ".patch")).write_text(
                f"diff --git a/{name} b/{name}\n--- a/{name}\n+++ b/{name}\n"
                f"@@ -1 +1 @@\n-{before}\n+{after}\n")
        overlay = SimpleNamespace(DIALOGS=name, CHAT_LAYER_DIALOGS=sha256(b"chat\n").hexdigest(),
                                  PREVIOUS_PAGES={name: (sha256(b"old home\n").hexdigest(),)},
                                  render=lambda repo: ({}, {name: b"rebuilt\n"}))
        loader = patch.object(layers, "_overlay", return_value=overlay, create=True)
        loader.start()
        self.addCleanup(loader.stop)
        return name

    def test_rebuilt_home_export_and_reinstall(self):
        name = self.chat_layers()
        self.layers.install_core(self.repo)
        self.assertEqual(b"rebuilt\n", self.home.read_bytes())
        self.layers.install_core(self.repo)
        self.layers.verify_core(self.repo)
        with patch.dict(os.environ, GIT_INDEX_FILE=str(self.repo.parent / "chat-index")):
            def git(*args):
                return subprocess.check_output(["git", *args], cwd=self.repo)
            git("read-tree", self.layers.PIN)
            self.layers.stage_for_export(self.repo, True)
            self.assertEqual(b"rebuilt\n", git("show", ":" + name))
            depth = len(self.layers.BASE + self.layers.CORE)
            self.layers.verify_layer_files(self.repo, depth, export_tree=git("write-tree").decode().strip())
            git("update-index", "--chmod=+x", name)
            with self.assertRaisesRegex(SystemExit, "Export differs"):
                self.layers.verify_layer_files(self.repo, depth, export_tree=git("write-tree").decode().strip())
        self.home.write_bytes(b"rebuilt\nlocal edit\n")
        with self.assertRaises(SystemExit):
            self.layers.install_core(self.repo, update=True)
        self.assertEqual(b"rebuilt\nlocal edit\n", self.home.read_bytes())

    def test_rebuilt_home_rejects_changed_input_or_mode(self):
        self.chat_layers()
        layer = self.layers.LAYERS / "chat-modules.patch"
        original = layer.read_text()
        for change in (original.replace("+chat", "+changed"),
                       original.replace("--- a/", "old mode 100644\nnew mode 100755\n--- a/")):
            with self.subTest(change=change), self.assertRaisesRegex(SystemExit, "DialogsActivity"):
                layer.write_text(change)
                self.layers.composite(self.repo, True)

    def test_rebuilt_home_upgrade_requires_known_page_and_update(self):
        self.chat_layers()
        prefix = self.layers.composite(self.repo, True, stop=len(self.layers.BASE) + 1)
        self.assertTrue(self.layers.check(self.repo, prefix, install=True))
        for previous, update in ((b"old home\n", False), (b"old home\nlocal\n", True)):
            self.home.write_bytes(previous)
            with self.subTest(update=update), self.assertRaises(SystemExit):
                self.layers.install_core(self.repo, update=update)
            self.assertEqual(previous, self.home.read_bytes())
        self.home.write_bytes(b"old home\n")
        self.layers.install_core(self.repo, update=True)
        self.assertEqual(b"rebuilt\n", self.home.read_bytes())
        self.layers.verify_core(self.repo)

    def test_export_and_install_use_one_layer_list(self):
        with self.assertRaises(SystemExit):
            self.layers.stage_for_export(self.repo, True)
        for reduced in (False, True):
            scratch = self.repo.parent / "export-index"
            with patch.dict(os.environ, GIT_INDEX_FILE=str(scratch)):
                subprocess.run(["git", "read-tree", self.layers.PIN], cwd=self.repo, check=True)
                self.layers.stage_for_export(self.repo, reduced)
                staged = subprocess.check_output(["git", "show", ":build.gradle"], cwd=self.repo)
                depth = len(self.layers.BASE) + (len(self.layers.CORE) if reduced else 0)
                self.assertEqual(staged.splitlines()[0], str(depth).encode())
        self.assertEqual(self.file.read_bytes().splitlines()[0], b"0")

    def test_local_edit_outside_hunk_keeps_entire_file(self):
        original = self.file.read_bytes() + b"local change\n"
        self.file.write_bytes(original)
        with self.assertRaises(SystemExit):
            self.layers.install_core(self.repo)
            self.layers.verify_core(self.repo)
        self.assertEqual(self.file.read_bytes(), original)

    def test_standard_prefix_still_upgrades(self):
        self.file.write_text("2\na\nb\nc\nd\ne\n")
        self.layers.install_core(self.repo)
        count = len(self.layers.BASE + self.layers.CORE)
        self.assertEqual(self.file.read_text(), f"{count}\na\nb\nc\nd\ne\n")

    def test_append_layer_moves_export_tree_and_preserves_previous_prefix(self):
        # 用当前完整清单作为旧版。再追加一层，升级结果必须与从头导出的树完全相同。
        layers = self.layers
        depth = len(layers.BASE + layers.CORE)
        with patch.dict(os.environ, GIT_INDEX_FILE=str(self.repo.parent / "append-index")):
            def git(*args, **kwargs):
                return subprocess.check_output(["git", *args], cwd=self.repo, **kwargs)

            git("read-tree", layers.PIN)
            layers.stage_for_export(self.repo, True)
            previous = git("write-tree")
            name = "synthetic-next"
            (layers.LAYERS / (name + ".patch")).write_text(
                "diff --git a/build.gradle b/build.gradle\n--- a/build.gradle\n+++ b/build.gradle\n"
                f"@@ -1,4 +1,4 @@\n-{depth}\n+{depth + 1}\n a\n b\n c\n")
            layers.CORE += (name,)
            delta = layers.composite(self.repo, True, start=depth)
            git("apply", "--cached", "--whitespace=error-all", input=delta)
            upgraded = git("write-tree")
            self.assertNotEqual(upgraded, previous)
            self.assertEqual(git("show", ":build.gradle"), f"{depth + 1}\na\nb\nc\nd\ne\n".encode())
            git("read-tree", layers.PIN)
            layers.stage_for_export(self.repo, True)
            self.assertEqual(git("write-tree"), upgraded)
            self.file.write_bytes(git("show", ":build.gradle"))
            layers.verify_layer_files(self.repo, depth + 1, export_tree=upgraded.decode().strip())
            with self.assertRaisesRegex(SystemExit, "Export differs.*build.gradle"):
                layers.verify_layer_files(self.repo, depth + 1, export_tree=previous.decode().strip())
            git("apply", "--cached", "--reverse", input=delta)
            self.assertEqual(git("write-tree"), previous)

    def test_reapplying_complete_patch_does_not_ignore_other_edits(self):
        self.layers.install_core(self.repo)
        changed = self.file.read_bytes() + b"local edit\n"
        self.file.write_bytes(changed)
        with self.assertRaisesRegex(SystemExit, "differs from working file"):
            self.layers.install_core(self.repo)
        self.assertEqual(self.file.read_bytes(), changed)

    def test_device_upgrade_keeps_previous_prefix(self):
        self.file.write_text("9\na\nb\nc\nd\ne\n")
        # 追溯旧前缀时只应重放常数轮，仍使用真实的临时索引和补丁。
        depth = len(self.layers.BASE + self.layers.CORE)
        with patch.object(self.layers, "_apply_layer", wraps=self.layers._apply_layer) as apply:
            self.layers.install_core(self.repo)
        self.assertLessEqual(apply.call_count, 5 * depth)
        self.layers.verify_core(self.repo)
        self.assertEqual(self.file.read_text(), f"{len(self.layers.BASE + self.layers.CORE)}\na\nb\nc\nd\ne\n")

    def test_new_and_deleted_files(self):
        replacement = self.repo / "next.gradle"
        final = self.layers.LAYERS / (self.layers.CORE[-1] + ".patch")
        previous = len(self.layers.BASE + self.layers.CORE) - 1
        final.write_text("diff --git a/next.gradle b/next.gradle\nnew file mode 100644\n"
                         "--- /dev/null\n+++ b/next.gradle\n@@ -0,0 +1 @@\n+new\n"
                         "diff --git a/build.gradle b/build.gradle\ndeleted file mode 100644\n"
                         f"--- a/build.gradle\n+++ /dev/null\n@@ -1,6 +0,0 @@\n-{previous}\n-a\n-b\n-c\n-d\n-e\n")
        self.layers.install_core(self.repo)
        self.assertFalse(self.file.exists())
        self.assertEqual(replacement.read_text(), "new\n")

    def test_update_requires_explicit_switch(self):
        # Synthetic official checkout. Only replace the pinned commit in the copied script.
        root = self.repo.parent
        settings = self.repo / "TMessagesProj/src/main/java/org/telegram/ui/SettingsActivity.java"
        settings.parent.mkdir(parents=True)
        dialogs = settings.with_name("DialogsActivity.java")
        dialogs.write_text("private void showItemOptions() {\n"
                           "        io.add(isCurrentThemeDark ? R.drawable.menu_day_mode_24 : R.drawable.menu_night_mode_24,\n")
        settings.write_text("        items.add(SettingCell.Factory.of(1, IconBackgroundColors.BLUE.top,\n"
                            "        switch (item.id) {\n            case 1:\n")
        subprocess.run(["git", "add", "."], cwd=self.repo, check=True)
        subprocess.run(["git", "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                        "commit", "-qm", "settings"], cwd=self.repo, check=True)
        pin = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=self.repo).decode().strip()
        script = root / "scripts/apply.py"
        script.parent.mkdir()
        original = Path(__file__).resolve().parents[1] / "apply.py"
        script.write_text(original.read_text().replace("4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7", pin))
        for name in ("third_party/netgram/LICENSE", "third_party/tg-digest/LICENSE",
                     "android/src/org/fluxgram/Board.java"):
            (root / name).parent.mkdir(parents=True)
            (root / name).write_text("release\n")
        board = settings.parents[2] / "fluxgram/Board.java"
        board.parent.mkdir()
        board.write_text("local\n")
        invoke = [sys.executable, "-IB", script, self.repo]
        result = subprocess.run(invoke, cwd=root, capture_output=True)
        self.assertIn(b"Existing file conflicts", result.stderr)
        self.assertEqual(board.read_text(), "local\n")
        self.assertNotIn("91407", settings.read_text())
        subprocess.run([*invoke, "--update-overlay"], cwd=root, capture_output=True, check=True)
        self.assertEqual(board.read_text(), "release\n")
        self.assertNotIn("91407", settings.read_text())
        self.assertEqual(dialogs.read_text().count("IllgramMenuActivity.prepend"), 1)
        subprocess.run(invoke, cwd=root, capture_output=True, check=True)
        edited = dialogs.read_text() + "// user edit"
        dialogs.write_text(edited)
        failed = subprocess.run([*invoke, "--update-overlay"], cwd=root, capture_output=True)
        self.assertNotEqual(failed.returncode, 0)
        self.assertEqual(dialogs.read_text(), edited)


if __name__ == "__main__":
    unittest.main()
