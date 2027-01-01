# SPDX-License-Identifier: GPL-2.0-or-later
"""重放扫码类、宿主弹窗挂接和关闭流程。安卓窗口、动画结束信号及网络用合成数据。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def section(source, start, end):
    begin = source.index(start)
    return source[begin:source.index(end, begin)]


class QrProbeCase(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        qr, base, dialog, digit, log, login = patched_sources(*(
            "TMessagesProj/src/main/java/" + name + ".java" for name in (
                "it/belloworld/mercurygram/MgQrLogin", "org/telegram/ui/ActionBar/BaseFragment",
                "org/telegram/ui/ActionBar/AlertDialog", "org/telegram/ui/CodeNumberField",
                "org/telegram/messenger/FileLog", "org/telegram/ui/LoginActivity")))
        cls.login = login
        source = Path(__file__).with_suffix("").joinpath("QrProbe.java").read_text(encoding="utf-8")
        source = source.replace("// 扫码类", "static " + qr[qr.index("public final class MgQrLogin"):])
        source = source.replace("// 宿主挂接", section(base, "public Dialog showDialog(Dialog dialog) {",
                                                    "protected void onDialogDismiss("))
        dismiss = section(dialog, "private boolean dismissed;", "    /*")
        dismiss += section(dialog, "private void finishExitIfDone()", "private AnimatorSet createWindowAnimator")
        dismiss += section(dialog, "public boolean isShowing() {", "    @Override")
        source = source.replace("// 宿主关闭", dismiss)
        marker = "public boolean onTextContextMenuItem("
        if marker in digit:
            begin = digit.index(marker)
            source = source.replace("// 验证码菜单", digit[begin:digit.index("\n    }", begin)+6])
        source = source.replace("// 调试过滤", section(log, "String requestSimpleName =", "long time ="))
        for event in ("Pause", "Resume"):
            body = section(login, "public void on" + event + "() {", "\n    }")
            calls = [line for line in body.splitlines() if "MgQrLogin." in line or "super.on" + event + "();" in line]
            source = source.replace("// 生命周期" + event, "\n".join(calls))
        gate = section(login, "private void onAuthSuccess(TLRPC.TL_auth_authorization res, boolean afterSignup) {",
                       "MessagesController.getInstance(currentAccount).cleanup();")
        source = source.replace("// 写槽前查重", gate.split("{", 1)[1])
        folder = tempfile.TemporaryDirectory(prefix="login-qr-")
        cls.addClassCleanup(folder.cleanup)
        cls.folder = folder.name
        cls.jdk = jdk_bin()
        probe = Path(cls.folder, "QrProbe.java")
        probe.write_text(source, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-d", cls.folder,
                        probe], check=True, timeout=30)

    def run_case(self, name, *args):
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.folder, "QrProbe", name, *args],
                       check=True, timeout=15)


class QrLoginTest(QrProbeCase):
    def test_secure_entry_and_refused_window(self):
        self.run_case("entry")

    def test_cancel_during_request_and_refresh(self):
        self.run_case("cancel")

    def test_offline_notice_and_retry_after_reconnect(self):
        self.run_case("offlineWait")

    def test_slow_response_notice_retry_and_close(self):
        self.run_case("slowWait")

    def test_expired_token_and_automatic_refresh(self):
        self.run_case("refresh")

    def test_account_route_migration_and_window_closed_before_auth(self):
        self.run_case("migrate")

    def test_password_required_and_cancel_pending_password(self):
        self.run_case("password")

    def test_stop_during_exit_and_stale_reply(self):
        self.run_case("stop")

    def test_render_error_redacted_and_rate_limit(self):
        self.run_case("error")

    def test_auth_request_dump_and_digit_clipboard(self):
        self.run_case("privacy")

    def test_background_before_or_after_window_close(self):
        self.run_case("background")

    def test_destroy_invalidates_success_and_pause_cancels_pending(self):
        self.run_case("abandon")

    def test_duplicate_after_scan_switches_without_saving_slot(self):
        self.run_case("duplicate")
        self.run_case("logout")
        self.run_case("relock")
        self.run_case("exitLock")

    def test_duplicate_after_password_and_locked_accounts(self):
        self.run_case("locked")

    def test_testserver_and_existing_session_are_isolated(self):
        self.run_case("backend")

    def test_environment_invalidates_code_before_settings_and_restarts(self):
        self.run_case("environment")
