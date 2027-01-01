# SPDX-License-Identifier: GPL-2.0-or-later
"""Exercise tool discovery and the preflight exit without starting a build."""
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

SCRIPTS = Path(__file__).resolve().parents[1]
select = runpy.run_path(str(SCRIPTS / "android_tools.py"))["select_tools"]


class ToolsTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(prefix="illugram sdk ")
        self.addCleanup(tmp.cleanup)
        self.sdk = Path(tmp.name).resolve()
        env = patch.dict(os.environ, {"PATH": os.environ["PATH"], "ANDROID_HOME": str(self.sdk)}, clear=True)
        env.start()
        self.addCleanup(env.stop)

    def tools(self, version, names=("aapt", "apksigner", "zipalign")):
        path = self.sdk / "build-tools" / version
        path.mkdir(parents=True, exist_ok=True)
        for name in names:
            (path / name).touch(0o700)
        return path

    def native_sdk(self):
        platform = self.sdk / "platforms/android-36/android.jar"
        platform.parent.mkdir(parents=True)
        platform.touch()
        self.tools("36.0.0", ("aapt2", "aidl", "d8"))

    def test_standalone_checks_select_one_complete_set(self):
        old = self.tools("35.0.0")
        self.assertEqual(select(), old)
        current = self.tools("36.0.0")
        self.assertEqual(select(), current)
        self.assertEqual(select(offline=True), old)
        (current / "zipalign").chmod(0o600)
        self.assertEqual(select(), old)
        (old / "aapt").unlink()
        with self.assertRaisesRegex(SystemExit, "zipalign.*aapt"):
            select()

    def test_pin_is_respected_without_fallback_or_path_expansion(self):
        current = self.tools("36.0.0")
        for version in ("35.0.0", "../36.0.0", str(current), "36.0.0 ", "36.0.0\n", "36.0", "３６.0.0"):
            with self.subTest(version=version), patch.dict(os.environ, BUILD_TOOLS=version):
                with self.assertRaisesRegex(SystemExit, "BUILD_TOOLS|Build Tools"):
                    select()
        pinned = self.tools("35.0.0")
        with patch.dict(os.environ, BUILD_TOOLS=pinned.name):
            self.assertEqual(select(), pinned)

    def test_rejects_missing_or_relative_sdk(self):
        for home in ("", ".", "missing", str(self.sdk / "unknown")):
            with self.subTest(home=home), patch.dict(os.environ, ANDROID_HOME=home):
                with self.assertRaisesRegex(SystemExit, "ANDROID_HOME"):
                    select()

    def test_candidate_requires_its_own_compile_environment(self):
        old = self.tools("35.0.0")
        with self.assertRaisesRegex(SystemExit, "Platform 36"):
            select(candidate=True)
        self.native_sdk()
        with self.assertRaisesRegex(SystemExit, "36.0.0"):
            select(candidate=True)
        current = self.tools("36.0.0")
        self.assertEqual(select(candidate=True), current)
        with patch.dict(os.environ, BUILD_TOOLS=old.name):
            self.assertEqual(select(candidate=True), old)
            (current / "aidl").unlink()
            with self.assertRaisesRegex(SystemExit, "aidl"):
                select(candidate=True)

    def test_candidate_exports_selected_version_before_its_first_verifier(self):
        # Use a copy with an unconditional stop at the first check. No SDK executable runs.
        scripts = self.sdk / "fixture" / "scripts"
        scripts.mkdir(parents=True)
        for name in ("build-candidate.sh", "android_tools.py"):
            shutil.copyfile(SCRIPTS / name, scripts / name)
        host = self.sdk / "synthetic host"
        host.mkdir()
        (host / "API_KEYS").write_text("fixture\n", encoding="utf-8")
        (scripts / "verify-privacy.py").write_text(
            "import os, sys\nprint(os.environ.get('BUILD_TOOLS'))\nsys.exit(41)\n", encoding="utf-8")

        def start():
            return subprocess.run(["bash", "--noprofile", "--norc", scripts / "build-candidate.sh", host],
                                  cwd=host, capture_output=True, text=True, timeout=8)
        self.tools("35.0.0")
        missing = start()
        self.assertNotIn(missing.returncode, (0, 41))
        self.assertIn("Platform 36", missing.stderr)
        self.assertFalse((host / "build").exists())
        self.native_sdk()
        self.tools("36.0.0")
        for pin, expected in (("", "36.0.0"), ("35.0.0", "35.0.0")):
            with patch.dict(os.environ, BUILD_TOOLS=pin):
                result = start()
            self.assertEqual(result.returncode, 41, result.stderr)
            self.assertEqual(result.stdout.strip(), expected)
        self.assertFalse((scripts.parent / "build").exists())
