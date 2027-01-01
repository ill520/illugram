# SPDX-License-Identifier: GPL-2.0-or-later
"""Test the permission overlay in a synthetic Git checkout."""
import importlib.util
from hashlib import sha256
from pathlib import Path
import subprocess
import tempfile
import unittest

SPEC = importlib.util.spec_from_file_location("prompt_overlay", Path(__file__).resolve().parents[1] / "prompt_overlay.py")
overlay = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(overlay)


class PromptOverlayTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="illugram pages ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.repo = self.root / "clean"
        self.repo.mkdir()

        def git(*cmd):
            return subprocess.check_output(["git", "-C", self.repo, *cmd])

        git("init", "-q")
        self.menu = b"home\nold-menu\n"
        self.files = {overlay.DIALOGS: b"home\n", overlay.CONTACTS: b"contacts\n",
                      overlay.PERMISSION_REQUEST: b"helper\n"}
        self.new = {overlay.DIALOGS: b"home\nold-menu\nno-media\n",
                    overlay.CONTACTS: b"contacts\non-demand\n",
                    overlay.PERMISSION_REQUEST: b"helper\nonce-only\n"}
        for name, data in self.files.items():
            dest = self.repo / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(data)
        git("add", "--", *self.files)
        git("-c", "user.email=test@example.invalid", "-c", "user.name=Fixture", "commit", "-qm", "fixed pages")
        overlay.PIN = git("rev-parse", "HEAD").decode().strip()
        for name, data in self.new.items():
            (self.repo / name).write_bytes(data)
        overlay.PATCH = self.root / "prompts.patch"
        overlay.PATCH.write_bytes(git("diff", "--no-color", "--no-ext-diff"))
        overlay.EXPECTED = {k: sha256(v).hexdigest() for k, v in self.new.items()}
        self.write(self.files)

    def write(self, data):
        for name, value in data.items():
            (self.repo / name).write_bytes(value)

    def test_clean_menu_upgrade_and_repeated_apply(self):
        menu_only = {**self.files, overlay.DIALOGS: self.menu}
        previous_pages = {**self.new, overlay.PERMISSION_REQUEST: self.files[overlay.PERMISSION_REQUEST]}
        for files in (self.files, menu_only, previous_pages, self.new):
            with self.subTest(inputs=files):
                self.write(files)
                prepared = overlay.prepare(self.repo, self.menu)
                self.assertEqual(prepared, {self.repo / k: v for k, v in self.new.items()})
                self.assertTrue(all((self.repo / k).read_bytes() == v for k, v in files.items()))
                self.write(prepared)
                overlay.verify(self.repo)

    def test_reject_unrecognized_edits_before_writing_either_page(self):
        for key in self.files:
            with self.subTest(key=key):
                files = {**self.files, key: b"unrelated edit\n"}
                self.write(files)
                with self.assertRaises(SystemExit):
                    overlay.prepare(self.repo, self.menu)
                self.assertTrue(all((self.repo / k).read_bytes() == v for k, v in files.items()))

    def test_previous_pages_require_explicit_update_and_exact_contents(self):
        previous = {k: self.new[k] + b"prior version\n" for k in self.new}
        old = overlay.PREVIOUS_PAGES
        self.addCleanup(setattr, overlay, "PREVIOUS_PAGES", old)
        overlay.PREVIOUS_PAGES = {k: (sha256(v).hexdigest(),) for k, v in previous.items()}
        self.write(previous)
        with self.assertRaises(SystemExit):
            overlay.prepare(self.repo, self.menu)
        prepared = overlay.prepare(self.repo, self.menu, update=True)
        self.assertEqual(prepared, {self.repo / k: v for k, v in self.new.items()})
        for name in previous:
            with self.subTest(page=name):
                changed = {**previous, name: previous[name] + b"local edit\n"}
                self.write(changed)
                with self.assertRaises(SystemExit):
                    overlay.prepare(self.repo, self.menu, update=True)
                self.assertTrue(all((self.repo / k).read_bytes() == v for k, v in changed.items()))

    def test_legacy_menu_exception_does_not_apply_to_helper(self):
        files = {**self.new, overlay.PERMISSION_REQUEST: self.menu}
        self.write(files)
        with self.assertRaises(SystemExit):
            overlay.prepare(self.repo, self.menu)
        self.assertTrue(all((self.repo / k).read_bytes() == v for k, v in files.items()))

    def test_each_missing_old_and_altered_page_blocks_build(self):
        for key in self.files:
            self.write(self.new)
            file = self.repo / key
            for data in (self.files[key], self.new[key] + b"x\n", None):
                with self.subTest(key=key, data=data):
                    if data is None:
                        file.unlink()
                    else:
                        file.write_bytes(data)
                    with self.assertRaises(SystemExit):
                        overlay.verify(self.repo)

    def test_symlinked_file_and_parent_rejected(self):
        self.write(self.new)
        file = self.repo / overlay.CONTACTS
        external = self.root / "external"
        file.rename(external)
        file.symlink_to(external)
        with self.assertRaises(SystemExit):
            overlay.verify(self.repo)
        file.unlink()
        external.rename(file)
        directory = file.parent
        directory.rename(external)
        directory.symlink_to(external, target_is_directory=True)
        with self.assertRaises(SystemExit):
            overlay.prepare(self.repo, self.menu)

    def test_modified_patch_rejected(self):
        patch = overlay.PATCH
        original = patch.read_bytes()
        for token in (b"on-demand", b"once-only"):
            with self.subTest(token=token):
                patch.write_bytes(original.replace(token, b"automatic"))
                with self.assertRaises(SystemExit):
                    overlay.prepare(self.repo, self.menu)
                self.assertTrue(all((self.repo / k).read_bytes() == v for k, v in self.files.items()))


if __name__ == "__main__":
    unittest.main()
