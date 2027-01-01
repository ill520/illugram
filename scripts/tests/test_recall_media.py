# SPDX-License-Identifier: GPL-2.0-or-later
"""Run the media bridge on synthetic files and actual safe/sender predicates. No device or Android SDK."""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
HOST = ROOT / "hosts/mercurygram/src/org/telegram/ui"


def method(source, name):
    start = source.index(name)
    return source[start:source.index("\n  }", start) + 4]


class Media(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory(prefix="recall-media-")
        cls.addClassCleanup(temp.cleanup)
        cls.folder = Path(temp.name).resolve()
        cls.tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        cls.jdk = cls.tools["jdk_bin"]()
        production = (HOST / "RecallMedia.java").read_text(encoding="utf-8")
        production = "static " + production[production.index("public final class RecallMedia"):]
        recalls = (HOST / "PrivateRecalls.java").read_text(encoding="utf-8")
        checks = "\n".join(method(recalls, name) for name in
                           ("static boolean safe(", "static long sender(", "static boolean visibleId("))
        template = Path(__file__).with_name("RecallMediaProbe.java").read_text(encoding="utf-8")
        source = template.replace("// PRODUCTION", production).replace("// PREDICATES", checks)
        path = cls.folder / "RecallMediaProbe.java"
        path.write_text(source, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", cls.folder, path], cwd=cls.folder, check=True, timeout=30)

    def run_case(self, case, *flags):
        with tempfile.TemporaryDirectory(dir=self.folder) as work:
            subprocess.run([self.jdk / "java", "-ea", "-Djava.awt.headless=true", *flags, "-cp", self.folder,
                            "RecallMediaProbe", case], cwd=work, check=True, timeout=15)

    def test_protections_before_io(self):
        self.run_case("forbidden")

    def test_only_complete_trusted_cache_files(self):
        self.run_case("paths")

    def test_account_registered_document_in_telegram_files(self):
        self.run_case("named")

    def test_photo_auto_download_size_when_high_quality_is_missing(self):
        self.run_case("sizes")

    def test_unlinked_file_read_and_handle_release(self):
        self.run_case("unlink")

    def test_copy_windows_follow_screenshot_switch(self):
        """开关打开后副本预览和保存确认可截图，密码锁禁止截屏时仍然保护。"""
        for flags in (["-Dcapture=true"], ["-Dcapture=true", "-Dlocked=true"],
                      ["-Dcapture=true", "-Dlocked=true", "-DlockCapture=true"]):
            for case in ("preview", "modern"):
                with self.subTest(case=case, flags=flags):
                    self.run_case(case, *flags)

    def test_double_tap_opens_one_preview(self):
        self.run_case("doubleTap")

    def test_jpeg_bounds_preview_and_clear(self):
        self.run_case("photo")

    def test_preview_rechecks_account_dialog_and_row(self):
        self.run_case("preview")

    def test_export_checks_write_permission_only_on_legacy_storage(self):
        for case in ("modern", "legacyDenied", "legacyGranted", "legacyRevoke"):
            with self.subTest(case=case):
                self.run_case(case)

    def test_export_rechecks_account_protection_page_and_deletion(self):
        for case in ("switch", "protect", "page", "clear"):
            with self.subTest(case=case):
                self.run_case(case)

    def test_confirmed_export_survives_leaving_chat(self):
        for case in ("pauseConfirmed", "detachConfirmed", "pausePublish", "detachPublish", "legacyDetach"):
            with self.subTest(case=case):
                self.run_case(case)

    def test_leaving_chat_cannot_override_cancel_or_protection(self):
        for case in ("cancelWarning", "detachDenied"):
            with self.subTest(case=case):
                self.run_case(case)

    def test_preview_and_export_recheck_policy_after_waiting_for_io(self):
        for case in ("previewDb", "previewUi", "saveDb", "saveUi"):
            with self.subTest(case=case):
                self.run_case(case)

    def test_ghost_preview_hook(self):
        layers = self.tools["LAYERS"]
        for name in ("recall-history", "recall-media"):
            if name not in layers["CORE"]:
                layers["CORE"] += (name,)
        ghost, = self.tools["patched_sources"](
            "TMessagesProj/src/main/java/it/belloworld/mercurygram/ui/MgChatGhostController.java")
        hook = ghost[ghost.index("public void confirmRemove("):]
        self.assertIn("item.illgramRecallKind == org.fluxgram.ui.RecallAttachment.PHOTO", hook)
        self.assertIn("item.illgramRecallKind == org.fluxgram.ui.RecallAttachment.FILE", hook)
        self.assertIn("RecallMedia.preview(host, item)", hook)
        self.assertIn('UiText.pick("保存到手机", "Save to device")', hook)
        self.assertIn("host.mgMessagesDict0().get(id) != item", hook[:hook.index("RecallMedia.preview(host, item)")])
        self.assertIn("media || canShowHistory(item)", hook)
        dismissed = hook.index("host.showDialog(prompt,")
        posted = hook.index("AndroidUtilities.runOnUIThread(", dismissed)
        self.assertLess(posted, hook.index("RecallMedia.preview(host, item)"))
        self.assertLess(posted, hook.index("RecallMedia.confirmSave(host, item)"))
        self.assertLess(posted, hook.index("showHistory(item)"))
        allowed = ghost[ghost.index("public boolean canShowHistory("):ghost.index("public void cancelHistory(")]
        self.assertIn("org.fluxgram.ui.RecallAttachment.PHOTO", allowed)
        self.assertNotIn("org.fluxgram.ui.RecallAttachment.FILE", allowed)
        self.assertIn("PrivateRecalls.editsEnabled", allowed)
        self.assertIn("PrivateRecalls.remove(slot, peer", hook)
