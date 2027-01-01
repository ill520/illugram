# SPDX-License-Identifier: GPL-2.0-or-later
"""Verify exported layer coverage with a synthetic host and a real scratch index."""
import contextlib
import importlib.util
import io
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch


def load(name):
    path = Path(__file__).resolve().parents[1] / (name + ".py")
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class StageTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name).resolve()
        env = patch.dict(os.environ, dict(PATH=os.defpath, HOME=str(root),
                         GIT_CONFIG_NOSYSTEM="1", GIT_ALLOW_PROTOCOL="", GIT_NO_LAZY_FETCH="1"),
                         clear=True)
        env.start()
        self.addCleanup(env.stop)
        verify, layers = load("verify-patch"), load("mg_layers")
        modules = patch.dict(sys.modules, mg_layers=layers,
                             prompt_overlay=SimpleNamespace(verify=lambda stage: None))
        modules.start()
        self.addCleanup(modules.stop)
        repo = self.repo = root / "host"
        repo.mkdir()
        out = root / "export"
        out.mkdir()
        self.export = out / "Fluxgram-MercurygramCore.patch"

        def git(*args):
            return subprocess.check_output(["git", *args], cwd=repo)

        git("init", "-q")
        for name in ("menu", "edited", "obsolete"):
            (repo / name).write_text("base\n")
        git("add", ".")
        git("-c", "user.name=Test", "-c", "user.email=test@example.invalid",
            "commit", "-qm", "synthetic base")
        layers.PIN = git("rev-parse", "HEAD").decode().strip()
        layers.LAYERS, layers.BASE, layers.CORE = root, ("base",), ("extra",)
        verify.PINS["MercurygramCore"] = verify.PINS["Mercurygram"] = layers.PIN
        verify.CORE_ADDITIONS = verify.REDUCED_PROMPTS = ()
        verify.BUILD_INPUTS = verify.PRIVACY_INPUTS = {}
        verify.DIALOGS = "menu"
        verify.managed_files = lambda reduced: set()
        verify.integration_files = lambda revision: {}
        self.verify = lambda variant="MercurygramCore": verify.run(repo, variant, out)
        (repo / "edited").write_text("changed\n")
        (repo / "obsolete").unlink()
        (repo / "added").write_text("new\n")
        (repo / "menu").write_text("integration\n")
        git("add", "-N", "added")
        self.parts = {name: git("diff", "--binary", "--", name)
                      for name in ("edited", "obsolete", "added", "menu")}
        (root / "base.patch").write_bytes(self.parts["edited"])
        (root / "extra.patch").write_bytes(self.parts["added"] + self.parts["obsolete"])
        index = repo / ".git/index"
        self.assert_index = lambda before=index.read_bytes(): self.assertEqual(index.read_bytes(), before)

    def test_complete_export_with_deletion_and_unrelated_menu(self):
        self.export.write_bytes(b"".join(self.parts.values()))
        with contextlib.redirect_stdout(io.StringIO()):
            self.verify()
        self.assert_index()

    def test_omitted_change_addition_deletion_or_layer(self):
        for missing in (("edited",), ("added",), ("obsolete",), ("added", "obsolete")):
            with self.subTest(missing=missing):
                self.export.write_bytes(b"".join(data for name, data in self.parts.items() if name not in missing))
                with self.assertRaisesRegex(SystemExit, "Export differs"):
                    self.verify()
                self.assert_index()

    def test_altered_content(self):
        self.export.write_bytes(b"".join(self.parts.values()).replace(b"+changed\n", b"+different\n"))
        with self.assertRaisesRegex(SystemExit, "Export differs.*edited"):
            self.verify()
        self.assert_index()

    def test_altered_mode(self):
        self.export.write_bytes(b"".join(self.parts.values()).replace(b"new file mode 100644", b"new file mode 100755"))
        with self.assertRaisesRegex(SystemExit, "Export differs.*added"):
            self.verify()
        self.assert_index()

    def test_standard_requires_base_only(self):
        standard = self.export.with_name("Fluxgram-Mercurygram.patch")
        # A base-only export must not read any of the later core layers.
        (self.repo.parent / "extra.patch").unlink()
        standard.write_bytes(self.parts["edited"] + self.parts["menu"])
        with contextlib.redirect_stdout(io.StringIO()):
            self.verify("Mercurygram")
        standard.write_bytes(self.parts["menu"])
        with self.assertRaisesRegex(SystemExit, "Export differs.*edited"):
            self.verify("Mercurygram")
        self.assert_index()


if __name__ == "__main__":
    unittest.main()
