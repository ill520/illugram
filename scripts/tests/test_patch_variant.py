# SPDX-License-Identifier: GPL-2.0-or-later
"""Check the variant gate with synthetic Git manifests, stopping before checkout."""
import importlib.util
import os
from pathlib import Path
from types import SimpleNamespace
import unittest
from unittest.mock import patch


ROOT = Path(os.environ.get("ILLGRAM_SOURCE_ROOT", Path(__file__).resolve().parents[2]))
spec = importlib.util.spec_from_file_location("verify_patch", ROOT / "scripts/verify-patch.py")
verify = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verify)

COMMON = "TMessagesProj_App/src/main/res/values/fluxgram_brand.xml"
BUILD = "TMessagesProj_Modules/fluxmp4/build.gradle"
SOURCE = "TMessagesProj_Modules/fluxmp4/isoparser-1.0.6.src.zip"


class ReadyToApply(Exception):
    """The manifest was accepted. Do not apply any patch."""


class PatchVariantTest(unittest.TestCase):
    def check_manifest(self, variant, additions, managed=(), omit=None, helper_status=None):
        original = ROOT / "integration/src/org/telegram/ui"
        host = "official" if variant == "Telegram" else "mercurygram"
        overlays = list(original.rglob("*.java")) + list((ROOT / f"hosts/{host}/src/org/telegram/ui").rglob("*.java"))
        paths = {"TMessagesProj/src/main/java/org/telegram/ui/" + path.name for path in overlays}
        paths.add("TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java")
        modified = {verify.CONTACTS, verify.DIALOGS, verify.PERMISSION_REQUEST} if variant == "MercurygramCore" else set()
        statuses = {key: "A" for key in set(additions) | paths}
        statuses.update(dict.fromkeys(modified, "M"))
        if variant == "MercurygramCore":
            for name in ("Components/FilterTabsView.java", "Adapters/DialogsAdapter.java"):
                statuses["TMessagesProj/src/main/java/org/telegram/ui/" + name] = "M"
            statuses.update(verify.BUILD_INPUTS)
            statuses.update(verify.PRIVACY_INPUTS)
        if helper_status is not None:
            statuses[verify.PERMISSION_REQUEST] = helper_status
        manifest = "".join(status + "\0" + key + "\0" for key, status in statuses.items() if key != omit).encode()

        def synthetic_git(command, **kwargs):
            if command[3] == "rev-parse":
                return verify.PINS[variant].encode()
            if "--name-status" in command:
                return manifest
            self.assertIn(command[3], ("read-tree", "apply", "diff", "show", "ls-tree"))
            return b""

        with patch.object(verify, "managed_files", return_value=set(managed)), \
                patch.object(verify.subprocess, "check_output", side_effect=synthetic_git), \
                patch.object(verify.subprocess, "run", side_effect=ReadyToApply):
            with self.assertRaises(ReadyToApply):
                verify.run(Path("synthetic-host"), variant, Path("synthetic-patches"))

    def test_correct_variants_reach_apply(self):
        for variant, files in (("Mercurygram", [COMMON]),
                               ("MercurygramCore", [COMMON, BUILD, SOURCE]),
                               ("Telegram", ["TMessagesProj/src/main/java/org/telegram/ui/FluxHost.java"])):
            with self.subTest(variant=variant):
                self.check_manifest(variant, files)

    def test_missing_import_or_menu_is_never_complete(self):
        for name in ("ArchiveImport", "IllgramMenuActivity", "DialogsActivity", "ContactsActivity"):
            with self.subTest(name=name), self.assertRaisesRegex(SystemExit, "integration"):
                self.check_manifest("MercurygramCore", [COMMON, BUILD, SOURCE],
                        omit=f"TMessagesProj/src/main/java/org/telegram/ui/{name}.java")

    def test_swapped_variants_rejected(self):
        for variant, files in (("Mercurygram", [COMMON, BUILD, SOURCE]),
                               ("MercurygramCore", [COMMON])):
            with self.subTest(variant=variant), self.assertRaisesRegex(SystemExit, "FAIL " + variant):
                self.check_manifest(variant, files)

    def test_missing_filter_pages_rejected(self):
        for name in ("Components/FilterTabsView.java", "Adapters/DialogsAdapter.java"):
            with self.subTest(name=name), self.assertRaisesRegex(SystemExit, "integration"):
                self.check_manifest("MercurygramCore", [COMMON, BUILD, SOURCE],
                                    omit="TMessagesProj/src/main/java/org/telegram/ui/" + name)

    def test_reduced_build_inputs_are_mandatory(self):
        for name in (".gitignore", "settings.gradle", "TMessagesProj/build.gradle",
                     "TMessagesProj_App/build.gradle",
                     "TMessagesProj/config/release/AndroidManifest_standalone.xml",
                     "TMessagesProj/illgram-reserved.sha256"):
            with self.subTest(name=name), self.assertRaisesRegex(SystemExit, "build inputs"):
                self.check_manifest("MercurygramCore", [COMMON, BUILD, SOURCE], omit=name)

    def test_reduced_privacy_inputs_are_mandatory(self):
        for name in ("TMessagesProj/src/main/AndroidManifest.xml",
                     "TMessagesProj/src/main/res/xml/illgram_network_security.xml",
                     "TMessagesProj/src/main/res/xml/illgram_data_extraction.xml",
                     "TMessagesProj_App/src/illgram/AndroidManifest.xml",
                     "TMessagesProj_App/src/bundleAfatRelease/AndroidManifest.xml"):
            with self.subTest(name=name), self.assertRaisesRegex(SystemExit, "privacy inputs"):
                self.check_manifest("MercurygramCore", [COMMON, BUILD, SOURCE], omit=name)

    def test_reduced_helper_must_modify_existing_file(self):
        for status in (None, "A", "D"):
            with self.subTest(status=status), self.assertRaisesRegex(SystemExit, "integration"):
                self.check_manifest("MercurygramCore", [COMMON, BUILD, SOURCE],
                                    omit=verify.PERMISSION_REQUEST if status is None else None,
                                    helper_status=status)

    def test_helper_excluded_from_other_variants(self):
        for variant in ("Mercurygram", "Telegram"):
            with self.subTest(variant=variant), self.assertRaisesRegex(SystemExit, "permission helper"):
                self.check_manifest(variant, [COMMON], helper_status="M")

    def test_export_stages_helper_only_after_reduced_verification(self):
        pin = verify.PINS["MercurygramCore"]
        prompts = SimpleNamespace(PIN=pin, verify=lambda repo: None)
        with patch.dict("sys.modules", prompt_overlay=prompts), \
                patch.dict(os.environ, GIT_INDEX_FILE="synthetic-index"), \
                patch.object(verify, "integration_files", return_value={}), \
                patch.object(Path, "is_file", return_value=True), \
                patch.object(Path, "is_symlink", return_value=False), \
                patch.object(verify.subprocess, "run") as git:
            verify.stage_integration(pin)
            git.assert_called_once_with(["git", "add", "--", verify.DIALOGS], check=True)
            git.reset_mock()
            with patch.object(prompts, "verify", side_effect=SystemExit("changed helper")), \
                    self.assertRaisesRegex(SystemExit, "changed helper"):
                verify.stage_integration(pin, True)
            git.assert_not_called()
            verify.stage_integration(pin, True)
            git.assert_called_once_with(["git", "add", "--", verify.DIALOGS, verify.CONTACTS,
                                         verify.PERMISSION_REQUEST,
                                         "TMessagesProj/src/main/java/org/telegram/ui/Components/FilterTabsView.java",
                                         "TMessagesProj/src/main/java/org/telegram/ui/Adapters/DialogsAdapter.java"],
                                        check=True)

    def test_partial_module_rejected_for_both(self):
        for variant in ("Mercurygram", "MercurygramCore"):
            for only in (BUILD, SOURCE):
                with self.subTest(variant=variant, only=only), self.assertRaisesRegex(SystemExit, "FAIL " + variant):
                    self.check_manifest(variant, [COMMON, only])

    def test_managed_paths_must_match(self):
        source = verify.MANAGED[0] + "Board.java"
        extra = verify.MANAGED[1] + "local.txt"
        for files in ([COMMON], [COMMON, source, extra]):
            with self.subTest(files=files), self.assertRaisesRegex(SystemExit, "overlay files"):
                self.check_manifest("Mercurygram", files, [source])
        self.check_manifest("Mercurygram", [COMMON, source], [source])

    def test_reduced_notices_only_in_core(self):
        notices = SimpleNamespace(verified_notices=lambda: {"assets/fluxgram/notices/NDK.txt": b"test"})
        with patch.dict("sys.modules", host_notices=notices):
            extra = verify.managed_files(True) - verify.managed_files(False)
        self.assertEqual(extra, {verify.MANAGED[1] + name for name in
                                 ("notices/NDK.txt", "isoparser/LICENSE", "isoparser/NOTICE",
                                  "isoparser/LICENSE-h264-MIT", "maplibre/LICENSE.md")})


if __name__ == "__main__":
    unittest.main()
