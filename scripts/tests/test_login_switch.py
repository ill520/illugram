# SPDX-License-Identifier: GPL-2.0-or-later
"""用合成回包执行登录页的 Firebase 分支、后台退出及邮箱重置取消逻辑。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def between(source, start, end):
    begin = source.index(start)
    return source[begin:source.index(end, begin)]


class LoginSwitch(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.login, = patched_sources("TMessagesProj/src/main/java/org/telegram/ui/LoginActivity.java")
        # 只截取进入已禁用的第三方服务之前的判断和跳页。替身记录展示的页和参数。
        firebase = between(cls.login, "if (res.type instanceof TLRPC.TL_auth_sentCodeTypeFirebaseSms",
                           "            if (false) {")
        resend = between(cls.login.split("private void resendCode()", 1)[1],
                         "TLRPC.TL_auth_resendCode req =", "int reqId =")
        pause = between(cls.login, "public void onPause() {", "\n    @Override")
        resume = between(cls.login, "public void onResume() {", "        if (activityMode == MODE_LOGIN && loginParamsKey(")
        resume += between(cls.login.split(resume, 1)[1], "        startLoginOptions();", "        if (currentViewNum == VIEW_PHONE_INPUT")
        save = between(cls.login, "public void saveSelfArgs(Bundle outState)", "        try {")
        cancel = between(cls.login, "private void clearEmailTimers()", "private String getTimePatternForTimer")
        probe = PROBE.replace("@FIREBASE@", firebase).replace("@RESEND@", resend)
        probe = probe.replace("@PAUSE@", pause).replace("@RESUME@", resume).replace("@CANCEL@", cancel)
        probe = probe.replace("@SAVE@", save)
        probe = probe.replace("@OPTIONS@", between(cls.login, "private void startLoginOptions()", "private void stopLoginOptions()"))
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name)
        file = cls.root / "Probe.java"
        file.write_text(probe, encoding="utf-8")
        cls.jdk = jdk_bin()
        subprocess.run([cls.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", cls.root, file], check=True, timeout=30)

    def run_case(self, case):
        result = subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "Probe", case],
                                text=True, capture_output=True, timeout=15)
        self.assertEqual(0, result.returncode, result.stderr)

    def test_firebase_unavailable_uses_server_choices_and_manual_failure_reason(self):
        self.run_case("firebase")
        sms = between(self.login, "public class LoginActivitySmsView", "public class LoadingTextView")
        self.assertIn("codeFieldContainer.setVisibility(firebaseUnavailable ? GONE : VISIBLE)", sms)
        self.assertIn("waitingForEvent = !firebaseUnavailable", sms)
        self.assertIn("if (firebaseUnavailable) return;", sms)
        self.assertIn("if (!canRequestNext(this)) return;", sms)

    def test_pause_stops_scan_and_countdown(self):
        self.run_case("pause")
        self.assertIn("startLoginOptions();", between(self.login, "public void onResume()", "\n    @Override"))
        self.assertIn("MgQrLogin.stop(this);", self.login.split("public void clearViews()", 1)[1])

    def test_retry_phone_submission_after_confirmed_stop(self):
        submit = between(self.login, "private void submit(TLObject request", "final Object owner = submission")
        self.assertIn("loginAbandoned = false;", submit)
        self.assertLess(submit.index("ensureLoginReady()"), submit.index("loginAbandoned = false;"))

    def test_accepted_scan_resumes_before_phone_autofill(self):
        self.run_case("accepted")
        resume = between(self.login, "public void onResume()", "\n    @Override")
        self.assertLess(resume.index("MgQrLogin.resume(this)"), resume.index("view.onShow()"))

    def test_accepted_scan_in_wait(self):
        self.run_case("waiting")
        show = between(self.login, "public void showLoginEnvironmentRequired()", "\n    }")
        self.assertIn("MgQrLogin.pause(this)", show)
        panel = between(self.login, "private void setLoginEnvironmentRequired(boolean", "\n    }")
        self.assertIn("!required && loginEnvironmentPanel.getVisibility() == View.VISIBLE", panel)
        self.assertIn("!reopenQrAfterEnvironment && !environmentOnStart", panel)
        self.assertLess(panel.index("editingLoginEnvironment = false"), panel.index("loginEnvironmentPanel.setVisibility("))

    def test_replacement_token_discards_old_login_before_resume(self):
        self.run_case("replacement")
        reset = between(self.login, "private void restartLoginAfterEnvironmentChange()", "\n    }")
        for required in ("pendingAuthorization = null", "loginStopRevision++", "MgQrLogin.stop(this)",
                         "setPage(VIEW_PHONE_INPUT", "Arrays.fill(loginWaits", "clearCodeRetry()",
                         "phone.cancelAutoLogin()", "phone.finishSubmission(true)", "clearVerificationInputs()"):
            self.assertIn(required, reset)
        self.assertNotIn("clearCurrentState()", reset)
        self.assertNotIn("abandonLogin()", reset)

    def test_wait_keeps_login_options_stopped(self):
        self.run_case("options")

    def test_environment_replaced_or_expired_restarts_only_once(self):
        self.run_restart("inputs")

    def test_r5_direct_token_replacement_while_authorization_waits(self):
        self.run_restart("direct")

    def run_restart(self, scenario):
        reset = between(self.login, "private static void clearLoginDigits(", "private void exitVerification(")
        refresh = between(self.login, "private boolean refreshLoginPair()", "private boolean loginNetworkReady()")
        gate = between(self.login, "private boolean pendingSwitchingAccount;",
                       "MessagesController.getInstance(currentAccount).cleanup();")
        foreground = between(self.login, "public void onResume() {", "        if (activityMode == MODE_LOGIN && loginParamsKey(")
        file = self.root / "Restart.java"
        file.write_text(RESTART_PROBE.replace("@RESET@", reset).replace("@REFRESH@", refresh)
                        .replace("@FOREGROUND@", foreground).replace("@GATE@", gate), encoding="utf-8")
        subprocess.run([self.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", self.root, file], check=True, timeout=30)
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "Restart", scenario], check=True, timeout=15)

    def test_replacement_clears_password_and_otp_inputs(self):
        reset = between(self.login, "private void restartLoginAfterEnvironmentChange()", "private void exitVerification(")
        for field in ('password.codeField.setText("")', 'password.currentPassword = null',
                      'change.emailCode = change.newPassword = change.passwordString = null',
                      'change.currentPassword = null', 'field.setText("")',
                      'clearLoginDigits(recovery.codeFieldContainer)', 'clearLoginDigits(sms.codeFieldContainer)',
                      'clearLoginDigits(mail.codeFieldContainer)', 'sms.catchedPhone = null'):
            self.assertIn(field, reset)

    def test_phone_success_reaches_authorization_gate(self):
        submit = between(self.login, "private void submit(TLObject request", "private void signInError(")
        callback = submit.split("finishSubmission(false);", 1)[1]
        self.assertIn("TL_auth_sentCodeSuccess", callback.split("!ensureLoginReady()", 1)[0])
        self.assertLess(submit.index("submission != owner"), submit.index("complete.run("))
        self.assertLess(callback.index("revision != loginStopRevision"), callback.index("complete.run("))

    def test_late_authorization_is_gated_before_writes(self):
        gate = between(self.login, "private void onAuthSuccess(TLRPC.TL_auth_authorization res, boolean",
                       "MessagesController.getInstance(currentAccount).cleanup();")
        self.assertIn("deferLoginAuthorization(res, afterSignup)", gate)
        self.assertLess(gate.index("deferLoginAuthorization"), gate.index("MgQrLogin.switchIfDuplicate"))

    def test_pending_result_only_commits_on_original_slot_page_and_revision(self):
        gate = between(self.login, "private boolean pendingSwitchingAccount;",
                       "MessagesController.getInstance(currentAccount).cleanup();")
        file = self.root / "Late.java"
        sms = self.login.split("public class LoginActivitySmsView", 1)[1].split("private void animateSuccess(", 1)[0]
        callback = next(line for line in sms.splitlines() if "animateSuccess(" in line and "TL_auth_authorization" in line)
        file.write_text(LATE_PROBE.replace("@GATE@", gate).replace("@CALLBACK@", callback), encoding="utf-8")
        subprocess.run([self.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", self.root, file], check=True, timeout=30)
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "Late"], check=True, timeout=15)

    def test_authorization_captured_before_animations(self):
        for start, end in (("public class LoginActivitySmsView", "private void animateSuccess("),
                           ("public class LoginActivityEmailCodeView", "private void animateSuccess("),
                           ("public class LoginActivityPasswordView", "public class LoginActivitySetupEmail"),
                           ("public class LoginActivityRegisterView", "private boolean showKeyboard(")):
            with self.subTest(page=start):
                page = between(self.login, start, end)
                self.assertTrue("authorizationAfterAnimation(" in page)
                self.assertFalse("onAuthSuccess((TLRPC.TL_auth_authorization) response" in page)

    def test_duplicate_or_stale_login_cannot_restore_old_input(self):
        self.run_case("save")
        gate = between(self.login, "private void onAuthSuccess(TLRPC.TL_auth_authorization res, boolean",
                       "MessagesController.getInstance(currentAccount).cleanup();")
        self.assertLess(gate.index("loginSlot != UserConfig.getInstance(currentAccount)"),
                        gate.index("MgQrLogin.switchIfDuplicate("))
        self.assertIn("this::discardDuplicateLogin", gate)
        self.assertNotIn("clearCurrentState();", gate)
        discard = between(self.login, "private void discardDuplicateLogin()", "\n    }")
        self.assertLess(discard.index("duplicateLogin = true"), discard.index("clearCurrentState();"))
        self.assertIn("loginStopRevision++;", discard)

    def test_leave_email_cancels_only_once_and_revokes_revision(self):
        self.run_case("email")
        self.assertEqual(1, self.login.count("new TLRPC.TL_auth_resetLoginEmail()"))
        self.assertIn("if (revision != emailRevision || views[currentViewNum] != this", self.login)

    def test_lost_route_cancels_locally_using_only_existing_connection(self):
        self.run_case("emailWait")
        for key, count in (("progressRequestId", 2), ("emailResetRequest", 1), ("pollingRequestId", 1)):
            self.assertEqual(count, self.login.count("loginRequestOwner.cancelRequest(" + key + ", loginNetworkReady())"))

    def test_environment_return_waits_for_foreground_then_refreshes_qr_once(self):
        self.assertIn("resumeLoginEnvironment", between(self.login, "public void onResume()", "\n    @Override"))
        self.assertIn("resumeLoginEnvironment", between(self.login, "public void onBecomeFullyVisible()", "\n    }"))
        phone = self.login.split("public class PhoneView extends", 1)[1]
        show = between(phone, "public void onShow()", "\n        }")
        self.assertLess(show.index("reopenQrAfterEnvironment"), show.index("fillNumber();"))
        page = between(self.login, "public void setPage(", "\n    }")
        self.assertIn("updateProxyButton(false, true)", page)
        self.assertIn("reopenQrAfterEnvironment = false", page)
        resume = between(self.login, "private void resumeLoginEnvironment()", "\n    }") + "\n    }"
        file = self.root / "ReturnProbe.java"
        file.write_text(RETURN_PROBE.replace("@RESUME@", resume), encoding="utf-8")
        subprocess.run([self.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", self.root, file], check=True, timeout=30)
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "ReturnProbe"], check=True, timeout=15)

    def test_email_resend_click_late_reply_and_independent_limits(self):
        self.assertTrue("private void resendEmailCode()" in self.login, "缺少邮箱验证码重发入口")
        probe = EMAIL_PROBE
        for tag, start, end in (
            ("FIELDS", "private enum LoginAction", "private void releaseLoginVerification()"),
            ("WAIT", "public int rememberLoginWait(String error)", "private boolean mustWaitForLogin()"),
            ("RESULT", "private RequestDelegate onLoginProgressResult(", "private void showEditDoneProgress("),
            ("RESEND", "private void resendEmailCode()", "private boolean requestingEmailReset;"),
        ):
            probe = probe.replace("@" + tag + "@", between(self.login, start, end))
        file = self.root / "EmailProbe.java"
        file.write_text(probe, encoding="utf-8")
        subprocess.run([self.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", self.root, file], check=True, timeout=30)
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "EmailProbe"], check=True, timeout=15)


RESTART_PROBE = """
class Restart extends Base {
    static final int MODE_LOGIN = 0, VIEW_PHONE_INPUT = 0;
    static class AccountRoute {
        static String token;
        static boolean ready;
        static boolean loginReady(int slot) { return ready; }
        static boolean hasLogin(int slot) { return token != null; }
        static boolean loginStorageReady() { return true; }
    }
    static class UserConfig {
        static UserConfig owner = new UserConfig();
        static UserConfig getInstance(int slot) { return owner; }
        boolean isClientActivated() { return false; }
        boolean hasLoginScreen() { return true; }
    }
    static class TLRPC { static class TL_auth_authorization { Object user = new Object(); } }
    static class MgQrLogin {
        static void stop(Restart owner) { owner.accepted = false; }
        static boolean switchIfDuplicate(Restart owner, int slot, Object auth, Runnable discard) {
            owner.duplicateChecks++;
            return false;
        }
    }
    static class AndroidUtilities { static void cancelRunOnUIThread(Object timer) { assert timer != null; } }
    static class EditTextBoldCursor {
        String text = "input";
        void setText(String value) { text = value; }
    }
    static class CodeNumberField extends EditTextBoldCursor {}
    static class CodeFieldContainer {
        CodeNumberField[] codeField = {new CodeNumberField(), new CodeNumberField()};
        boolean isFocusSuppressed = true;
    }
    static class SlideView {
        boolean nextPressed = true, isResendingCode = true;
        Object currentParams = this, nextCodeParams = this, nextCodeAuth = this, currentPassword = this;
        String passwordString = "input", phoneCode = "input";
        CodeFieldContainer codeFieldContainer = new CodeFieldContainer();
        EditTextBoldCursor codeField = new EditTextBoldCursor();
        int destroyed;
        void onDestroyActivity() { destroyed++; }
    }
    static class PhoneView extends SlideView {
        int showRevision, permissionRevision;
        boolean confirmedNumber = true, skipAutoFillOnce, submission = true, automatic = true;
        EditTextBoldCursor phoneField = new EditTextBoldCursor();
        void cancelAutoLogin() { automatic = false; }
        void finishSubmission(boolean cancel) { assert cancel; submission = false; }
    }
    static class LoginActivitySmsView extends SlideView { int openTime = 1, time = 99; Object catchedPhone = this; }
    static class LoginActivityPhraseView extends SlideView { Object checkPasteRunnable = this; }
    static class LoginActivityEmailCodeView extends SlideView { Object googleAccount = this; }
    static class LoginActivitySetupEmail extends SlideView { EditTextBoldCursor emailField = new EditTextBoldCursor(); }
    static class LoginActivityPasswordView extends SlideView {}
    static class LoginActivityRecoverView extends SlideView {}
    static class LoginActivityNewPasswordView extends SlideView {
        String newPassword = "input", emailCode = "input";
        EditTextBoldCursor[] codeField = {new EditTextBoldCursor(), new EditTextBoldCursor()};
    }
    static class LoginActivityResetWaitView extends SlideView { Object timeRunnable = this; }
    static class LoginActivityRegisterView extends SlideView { boolean createAfterUpload = true; }
    PhoneView phone = new PhoneView();
    LoginActivitySmsView sms = new LoginActivitySmsView();
    LoginActivityEmailCodeView mail = new LoginActivityEmailCodeView();
    LoginActivityPasswordView pass = new LoginActivityPasswordView();
    LoginActivityNewPasswordView change = new LoginActivityNewPasswordView();
    LoginActivityRecoverView recover = new LoginActivityRecoverView();
    LoginActivityResetWaitView wait = new LoginActivityResetWaitView();
    LoginActivityPhraseView phrase = new LoginActivityPhraseView();
    LoginActivitySetupEmail setup = new LoginActivitySetupEmail();
    LoginActivityRegisterView register = new LoginActivityRegisterView();
    SlideView[] views = {phone, sms, mail, pass, change, recover, wait, phrase, setup, register};
    java.util.Map<SlideView,Integer> loginOptions = java.util.Map.of(sms, 1, mail, 2, phrase, 3, setup, 4);
    UserConfig loginSlot = UserConfig.owner;
    Object keyboardHideCallback = this;
    String loginSessionToken = "a".repeat(32);
    int loginStopRevision, activityMode, currentViewNum = 1, currentAccount, jumps;
    long[] loginWaits = {999, 63};
    boolean isFinished, newAccount, loginPairBlocked, loginAbandoned, paired = true;
    boolean accepted = true, editingLoginEnvironment = true, reopenQrAfterEnvironment = true, retry = true;
    String currentLoginToken(int slot) { return AccountRoute.token; }
    boolean loginProgressMatches(boolean adding, int slot) { return paired; }
    int duplicateChecks, writes;
    boolean loginNetworkReady() { return AccountRoute.ready && !loginPairBlocked; }
    void showLoginEnvironmentRequired() {}
    void clearCurrentState() { throw new AssertionError("旧页不得清掉新进度"); }
    @GATE@
        writes++;
    }
    void needHideProgress(boolean cancel, boolean animate) { assert cancel && loginPairBlocked; }
    void clearCodeRetry() { retry = false; }
    void setPage(int page, boolean animated, Object args, boolean back) {
        assert page == 0 && !animated && back && args == null;
        currentViewNum = page;
        jumps++;
    }
    @RESET@
    @REFRESH@
    @FOREGROUND@
    }
    static void directReplacement(boolean oldProgressRemains) {
        Restart r = new Restart();
        r.currentAccount = 7;
        r.newAccount = true;
        AccountRoute.token = r.loginSessionToken;
        AccountRoute.ready = false;
        Runnable delayed = r.authorizationAfterAnimation(new TLRPC.TL_auth_authorization(), false);
        r.advanceEnvironmentRevision();
        r.onResume();
        assert r.pendingAuthorization != null && r.accepted && r.writes == 0;
        // 同槽直接看到新串，不经过 null、释放槽位或中途另一次 onResume。
        AccountRoute.token = "b".repeat(32);
        AccountRoute.ready = true;
        r.paired = !oldProgressRemains;
        r.onResume();
        assert r.currentViewNum == VIEW_PHONE_INPUT && r.jumps == 1 && r.sms.destroyed == 1
                : "同槽直接换串后旧验证页未退出，旧进度残留=" + oldProgressRemains;
        assert !r.accepted && r.pendingAuthorization == null && r.loginWaits[0] == 0;
        assert r.loginPairBlocked == oldProgressRemains && AccountRoute.token.equals(r.loginSessionToken);
        assert !r.resumeLoginAuthorization();
        delayed.run();
        r.paired = true;
        r.onResume();
        delayed.run();
        assert !r.loginPairBlocked && r.jumps == 1 && !r.resumeLoginAuthorization();
        assert r.duplicateChecks == 0 && r.writes == 0 : "迟到的旧结果触达新槽";
    }
    public static void main(String[] args) {
        if (args[0].equals("direct")) {
            directReplacement(false);
            directReplacement(true);
            return;
        }
        for (boolean expired : new boolean[]{true, false}) {
            Restart r = new Restart();
            r.newAccount = expired;
            r.mail.codeFieldContainer.codeField = null;
            AccountRoute.ready = true;
            AccountRoute.token = r.loginSessionToken;
            r.authorizationAfterAnimation(new TLRPC.TL_auth_authorization(), false);
            r.onResume();
            assert r.currentViewNum == 1 && r.pendingAuthorization != null && r.accepted && r.loginWaits[1] == 63;
            AccountRoute.ready = !expired;
            AccountRoute.token = expired ? null : "b".repeat(32);
            r.onResume();
            r.onResume();
            assert r.jumps == 1 && r.currentViewNum == 0 && r.sms.destroyed == 1 && r.loginStopRevision == 1;
            assert !r.accepted && !r.retry && !r.editingLoginEnvironment && !r.reopenQrAfterEnvironment;
            assert r.pendingAuthorization == null && r.keyboardHideCallback == null;
            assert r.loginWaits[0] == 0 && r.loginWaits[1] == 0 && r.wait.timeRunnable == null;
            assert !r.phone.automatic && !r.phone.submission && r.phone.permissionRevision == -1;
            assert r.phone.phoneField.text.isEmpty() && r.phone.codeField.text.isEmpty();
            assert r.sms.time == 0 && r.sms.openTime == 0 && r.sms.catchedPhone == null;
            for (SlideView view : new SlideView[]{r.sms, r.recover})
                for (CodeNumberField digit : view.codeFieldContainer.codeField) assert digit.text.isEmpty();
            assert r.pass.codeField.text.isEmpty() && r.pass.currentPassword == null && r.pass.passwordString == null;
            assert r.change.currentPassword == null && r.change.newPassword == null && r.change.emailCode == null;
            for (EditTextBoldCursor field : r.change.codeField) assert field.text.isEmpty();
            assert r.setup.emailField.text.isEmpty() && r.phrase.codeField.text.isEmpty() && r.mail.googleAccount == null;
            assert !r.register.createAfterUpload;
            for (int i = 1; i < r.views.length; i++) assert r.views[i].currentParams == null;
            r.restartLoginAfterEnvironmentChange();
            assert r.jumps == 1 && r.sms.destroyed == 1 && r.pendingAuthorization == null;
        }
    }
}
"""

LATE_PROBE = """
class Late {
    static final int MODE_LOGIN = 0;
    static class TLRPC { static class TL_auth_authorization { Object user = new Object(); } }
    static class UserConfig {
        static UserConfig[] slots = {new UserConfig(), new UserConfig()};
        static UserConfig getInstance(int slot) { return slots[slot]; }
        boolean active;
        boolean hasLoginScreen() { return true; }
        boolean isClientActivated() { return active; }
    }
    static class MgQrLogin {
        static boolean switchIfDuplicate(Late page, int slot, Object auth, Runnable discard) {
            assert page.ready : "环境失效时仍进入成功写槽流程";
            page.checked++;
            return false;
        }
    }
    static class AccountRoute {
        static boolean record;
        static boolean hasLogin(int slot) { return record; }
    }
    static class SlideView {}
    SlideView[] views = {new SlideView(), new SlideView()};
    UserConfig loginSlot = UserConfig.slots[0];
    int currentAccount, currentViewNum, activityMode, checked, writes, prompts;
    boolean loginAbandoned, ready, isFinished, registered;
    String loginSessionToken = "a".repeat(32);
    long loginStopRevision;
    boolean loginNetworkReady() { return ready; }
    void onAuthSuccess(TLRPC.TL_auth_authorization auth) { onAuthSuccess(auth, false); }
    Runnable animation;
    void animateSuccess(Runnable action) {
        long revision = loginStopRevision;
        animation = () -> { if (revision == loginStopRevision) action.run(); };
    }
    void receive(Object response) { @CALLBACK@ }
    void clearCurrentState() { throw new AssertionError(); }
    void showLoginEnvironmentRequired() { prompts++; }
    @GATE@
        writes++;
        registered = afterSignup;
    }
    public static void main(String[] args) throws Exception {
        AccountRoute.record = true;
        for (String mode : new String[]{"wait", "ordinary", "cancel", "replacement"}) {
            Late p = new Late();
            p.ready = true;
            p.receive(new TLRPC.TL_auth_authorization());
            assert p.writes == 0;
            if (mode.equals("wait")) {
                p.ready = false;
                p.advanceEnvironmentRevision();
                p.advanceEnvironmentRevision();
                p.ready = true;
            } else if (mode.equals("cancel")) {
                p.loginStopRevision++;
            } else if (mode.equals("replacement")) {
                p.loginSessionToken = "b".repeat(32);
            }
            p.animation.run();
            p.resumeLoginAuthorization();
            p.animation.run();
            assert p.writes == (mode.equals("cancel") || mode.equals("replacement") ? 0 : 1) : "动画结束前切换环境丢失结果或重复交付 " + mode;
        }
        for (String scenario : new String[]{"ok","page","slot","revision","done","active","exit","expired"}) {
            AccountRoute.record = true;
            UserConfig.slots[0].active = false;
            Late p = new Late();
            p.onAuthSuccess(new TLRPC.TL_auth_authorization(), true);
            assert p.checked == 0 && p.writes == 0 && p.prompts == 1;
            p.ready = true;
            switch (scenario) {
                case "page": p.currentViewNum++; break;
                case "slot": p.loginSlot = UserConfig.slots[++p.currentAccount]; break;
                case "revision": p.loginStopRevision++; break;
                case "done": p.isFinished = true; break;
                case "active": p.loginSlot.active = true; break;
                case "exit": p.loginAbandoned = true; break;
                case "expired": AccountRoute.record = false; break;
            }
            p.advanceEnvironmentRevision();
            p.advanceEnvironmentRevision();
            p.resumeLoginAuthorization();
            p.resumeLoginAuthorization();
            if (scenario.equals("ok")) assert p.checked == 1 && p.writes == 1 && p.registered;
            else assert p.checked == 0 && p.writes == 0 : scenario;
        }
    }
}
"""

RETURN_PROBE = """
class ReturnProbe {
    static class AndroidUtilities {
        static java.util.Queue<Runnable> queue = new java.util.ArrayDeque<>();
        static void runOnUIThread(Runnable job) { queue.add(job); }
        static void flush() { while (!queue.isEmpty()) queue.remove().run(); }
    }
    boolean environmentOnStart, editingLoginEnvironment, reopenQrAfterEnvironment, loginVisible;
    boolean paused, isFinished, busy;
    long loginStopRevision;
    int currentViewNum, scans, openings;
    static final int VIEW_PHONE_INPUT = 0;
    boolean isPaused() { return paused; }
    boolean loginNetworkReady() { return true; }
    void showLoginEnvironmentRequired() { throw new AssertionError(); }
    boolean canEditLoginEnvironment() { return !busy && !paused && !isFinished && currentViewNum == 0; }
    void openLoginEnvironment(boolean scan) {
        openings++;
        loginStopRevision++;
        editingLoginEnvironment = true;
        reopenQrAfterEnvironment = scan;
    }
    void startQrLogin() { assert !editingLoginEnvironment && !reopenQrAfterEnvironment; scans++; }
    @RESUME@
    void run() {
        environmentOnStart = true;
        resumeLoginEnvironment(); AndroidUtilities.flush(); assert openings == 0;
        loginVisible = true;
        resumeLoginEnvironment(); resumeLoginEnvironment(); AndroidUtilities.flush(); assert openings == 1;
        assert editingLoginEnvironment && !reopenQrAfterEnvironment;
        // 上次设置返回有两次生命周期通知。第一次消费后又打开了新的设置，迟到的第二次不得消费新请求。
        resumeLoginEnvironment(); resumeLoginEnvironment();
        AndroidUtilities.queue.remove().run(); assert !editingLoginEnvironment;
        openLoginEnvironment(true);
        AndroidUtilities.flush(); assert editingLoginEnvironment && reopenQrAfterEnvironment && scans == 0;
        resumeLoginEnvironment(); paused = true; AndroidUtilities.flush(); assert scans == 0;
        paused = false;
        resumeLoginEnvironment(); resumeLoginEnvironment(); AndroidUtilities.flush(); assert scans == 1;
        for (int i = 0; i < 4; i++) {
            editingLoginEnvironment = reopenQrAfterEnvironment = true;
            resumeLoginEnvironment();
            isFinished = i == 0; busy = i == 1; currentViewNum = i == 2 ? 1 : 0; loginVisible = i != 3;
            AndroidUtilities.flush(); assert scans == 1;
            isFinished = busy = false; currentViewNum = 0;
        }
    }
    public static void main(String[] args) { new ReturnProbe().run(); }
}
"""


EMAIL_PROBE = """
import java.util.*;
class EmailProbe {
    static class SystemClock { static long now = 1000; static long elapsedRealtime() { return now; } }
    static class LoginSteps { static int floodSeconds(String error) { return error == null ? 0 : 9; } }
    static class LoginOptions { long until; void limitUntil(long value) { until = value; } }
    static class Bundle { void putString(String key, String value) {} }
    static class TLRPC {
        static class TL_auth_resendCode { String phone_number, phone_code_hash; }
        static class auth_SentCode {}
        static class TL_auth_sentCode extends auth_SentCode {}
        static class TL_auth_sentCodePaymentRequired extends auth_SentCode {}
        static class TL_error { String text = "FLOOD_WAIT_9"; }
    }
    interface RequestDelegate { void run(Object response, TLRPC.TL_error error); }
    static class AndroidUtilities { static void runOnUIThread(Runnable task) { task.run(); } }
    static class ConnectionsManager {
        static final int RequestFlagFailOnServerErrors = 1, RequestFlagWithoutLogin = 2;
        RequestDelegate callback;
        int calls;
        int sendRequest(TLRPC.TL_auth_resendCode req, RequestDelegate action, int flags) {
            assert "synthetic".equals(req.phone_code_hash) && flags == 7;
            callback = action;
            return ++calls;
        }
    }
    static class R { static class string { static int IllgramSignInFailed, IllgramSignInUpdate; } }
    static final int MODE_LOGIN = 0;
    int activityMode, currentViewNum, requestId, transitions;
    long loginStopRevision;
    final ConnectionsManager client = new ConnectionsManager();
    final Email[] views = {new Email()};
    final HashMap<Email, LoginOptions> loginOptions = new HashMap<>();
    @FIELDS@
    @WAIT@
    @RESULT@
    LoginAction submissionAction() { return LoginAction.EMAIL_CODE; }
    boolean ready = true, loseReady;
    boolean acceptLoginReply() { return ready; }
    void saveLoginStep() { assert ready; }
    int required;
    void showLoginEnvironmentRequired() { required++; requestId = 0; views[0].nextPressed = false; }
    boolean ensureLoginReady() { return ready; }
    ConnectionsManager getConnectionsManager() { return client; }
    int loginWaitFlag() { return 4; }
    boolean canRequestNext(Email page) {
        if (loseReady) ready = false;
        return requestId == 0 && rememberResendWait(null) == 0;
    }
    void needShowProgress(int id) { requestId = id; }
    void needHideProgress(boolean cancel) { requestId = 0; }
    String getString(int id) { return ""; }
    void showSignInAlert(String text) {}
    void fillNextCodeParams(Bundle params, TLRPC.auth_SentCode sent) { transitions++; }
    class Email {
        static class Fields { boolean isFocusSuppressed; }
        Fields codeFieldContainer = new Fields();
        boolean requestingEmailReset, nextPressed;
        String phone, emailPhone, requestPhone, phoneHash = "synthetic";
        @RESEND@
    }
    void check() {
        Email page = views[0];
        LoginOptions controls = new LoginOptions();
        loginOptions.put(page, controls);
        ready = false;
        page.resendEmailCode();
        assert client.calls == 0 && !page.nextPressed : "等待选择登录环境时仍重发或锁死邮箱入口";
        ready = true;
        loseReady = true;
        page.resendEmailCode();
        assert client.calls == 0 && !page.nextPressed : "检查重发条件后线路丢失，邮箱重发按钮被锁死";
        loseReady = false;
        ready = true;
        page.requestingEmailReset = true;
        page.resendEmailCode();
        assert client.calls == 0;
        page.requestingEmailReset = false;
        page.resendEmailCode();
        page.resendEmailCode();
        assert requestId == 1 && client.calls == 1;
        RequestDelegate stale = client.callback;
        loginStopRevision++;
        requestId = 0;
        page.nextPressed = false;
        page.resendEmailCode();
        stale.run(new TLRPC.TL_auth_sentCode(), null);
        stale.run(null, new TLRPC.TL_error());
        assert requestId == 2 && transitions == 0 && rememberResendWait(null) == 0;
        client.callback.run(null, new TLRPC.TL_error());
        assert requestId == 0 && rememberResendWait(null) == 9 && controls.until == 10000;
        assert rememberLoginWait(null) == 0;
        for (LoginAction action : LoginAction.values()) {
            if (action != LoginAction.RESEND) assert rememberActionWait(action, null) == 0;
        }
        page.resendEmailCode();
        assert client.calls == 2;
        SystemClock.now += 9000;
        assert rememberLoginWait("FLOOD_WAIT_9") == 9;
        assert rememberResendWait(null) == 0 && controls.until == 10000;
        page.resendEmailCode();
        assert requestId == 3;
        client.callback.run(new TLRPC.TL_auth_sentCode(), null);
        client.callback.run(new TLRPC.TL_auth_sentCode(), null);
        assert requestId == 0 && transitions == 1;
        page.resendEmailCode();
        TLRPC.TL_error blocked = new TLRPC.TL_error();
        blocked.text = "LOGIN_ENVIRONMENT_UNAVAILABLE";
        client.callback.run(null, blocked);
        assert required == 1 && transitions == 1 && rememberResendWait(null) == 0 : "队列丢失登录环境后未引导重选，或误记为限流";
    }
    public static void main(String[] args) { new EmailProbe().check(); }
}
"""


PROBE = """
class Base { public void onPause() {} public void onResume() {} }
class Probe extends Base {
    static final int MODE_LOGIN = 0, VIEW_CODE_SMS = 2;
    int activityMode, currentAccount, classGuid, page = -1, stops, pauses, cancelled;
    boolean newAccount = true, isRequestingFirebaseSms, firebaseUnavailable, scan = true;
    String phoneHash = "synthetic", requestPhone = "synthetic";
    static class Bundle {
        Object next;
        boolean blocked;
        String hash;
        void putString(String key, String value) { if ("phoneHash".equals(key)) hash = value; }
        void putBoolean(String key, boolean value) { if ("firebaseUnavailable".equals(key)) blocked = value; }
    }
    static class TLRPC {
        static class Type { boolean verifiedFirebase; }
        static class TL_auth_sentCodeTypeFirebaseSms extends Type {}
        static class Sent {
            Type type = new TL_auth_sentCodeTypeFirebaseSms();
            Object next_type;
            String phone_code_hash = "synthetic";
        }
        static class TL_auth_resendCode { int flags; String phone_number, phone_code_hash, reason; }
    }
    static class LoginOptions {
        static void prepare(Bundle params, TLRPC.Sent res) { params.next = res.next_type; }
        int starts;
        void start(Bundle params, long deadline) { starts++; }
    }
    Bundle shown;
    void setPage(int target, boolean animate, Bundle params, boolean back) { page = target; shown = params; }
    void route(Bundle params, TLRPC.Sent res, boolean animate) {
        @FIREBASE@
        }
    }
    TLRPC.TL_auth_resendCode request() {
        @RESEND@
        return req;
    }
    boolean accepted;
    int delivered, autoFill;
    static class MgQrLogin {
        static void stop(Probe owner) { owner.scan = owner.accepted = false; }
        static void pause(Probe owner) { owner.scan = false; }
        static boolean resume(Probe owner) {
            assert !ConnectionsManager.paused;
            if (!owner.accepted) return false;
            owner.accepted = false;
            owner.delivered++;
            return true;
        }
    }
    static class AndroidUtilities {
        static void removeAltFocusable(Object parent, int id) {}
        static void requestAdjustResize(Object parent, int id) {}
        static void cancelRunOnUIThread(Runnable runnable) {}
    }
    static class ConnectionsManager {
        static boolean paused;
        static ConnectionsManager getInstance(int slot) { return new ConnectionsManager(); }
        void setAppPaused(boolean pause, boolean fromScreen) { assert !fromScreen; paused = pause; }
    }
    static class View { void requestLayout() {} }
    View fragmentView;
    boolean panel;
    void setLoginEnvironmentRequired(boolean required) { panel = required; }
    void resumeLoginEnvironment() {}
    void showLoginEnvironmentRequired() { panel = true; }
    boolean resumeLoginAuthorization() { assert !panel && routeReady; return false; }
    boolean routeReady = true;
    boolean replaced;
    boolean refreshLoginPair() { return replaced; }
    void restartLoginAfterEnvironmentChange() { MgQrLogin.stop(this); page = 0; }
    boolean loginPairReady() { return true; }
    boolean loginProgressMatches(boolean adding, int slot) { return true; }
    boolean loginNetworkReady() { return routeReady; }
    boolean loginAbandoned;
    void updateProxyButton(boolean animated, boolean force) {}
    enum LoginAction { RESEND }
    long[] loginWaits = {0};
    int currentViewNum;
    Object[] views = {this};
    LoginOptions options = new LoginOptions();
    java.util.Map<Object, LoginOptions> loginOptions = java.util.Map.of(this, options);
    Bundle activeLoginParams() { assert routeReady : "未配对就启动登录方式和计时器"; return new Bundle(); }
    @OPTIONS@
    void stopLoginOptions() { stops++; }
    Object getParentActivity() { return null; }
    @PAUSE@
    @RESUME@
        autoFill++;
    }
    static class UserConfig {
        static final UserConfig owner = new UserConfig();
        static UserConfig getInstance(int slot) { return owner; }
        boolean active;
        boolean hasLoginScreen() { return true; }
        boolean isClientActivated() { return active; }
    }
    UserConfig loginSlot = UserConfig.owner;
    boolean duplicateLogin, isFinished;
    int saves;
    @SAVE@
        saves++;
    }
    int emailRevision = 8, emailResetRequest = 27;
    boolean requestingEmailReset = true;
    Runnable resendCodeTimeout, updateResetPendingDateCallback, resetTimeout;
    Probe loginRequestOwner = this;
    Probe getConnectionsManager() { assert routeReady : "线路失效后又获取了连接"; return this; }
    void cancelRequest(int id, boolean notify) { assert id == 27 && notify == routeReady; cancelled++; }
    @CANCEL@
    void check(String test) {
        switch (test) {
            case "firebase":
                TLRPC.Sent res = new TLRPC.Sent();
                for (Object offered : new Object[]{new Object(), null}) {
                    res.next_type = offered;
                    route(new Bundle(), res, false);
                    assert page == VIEW_CODE_SMS && shown.blocked : "未进入不可用验证页";
                    assert shown.next == offered && phoneHash.equals(shown.hash);
                }
                firebaseUnavailable = shown.blocked;
                TLRPC.TL_auth_resendCode req = request();
                assert (req.flags & 1) != 0 && "FIREBASE_UNAVAILABLE".equals(req.reason);
                firebaseUnavailable = false;
                assert request().reason == null;
                break;
            case "pause":
                onPause();
                assert ConnectionsManager.paused;
                assert !scan && stops == 1 : "进入后台仍保留扫码或计时器";
                break;
            case "options":
                routeReady = false;
                startLoginOptions();
                assert options.starts == 0 && stops == 1;
                routeReady = true;
                startLoginOptions();
                assert options.starts == 1 && stops == 1;
                break;
            case "accepted":
                accepted = true;
                onPause();
                assert !scan && stops == 1 && accepted : "已确认的登录随窗口关闭被丢弃";
                onResume();
                assert delivered == 1 && autoFill == 0 : "登录交付前先触发了自动填号";
                onResume();
                assert delivered == 1 && autoFill == 1 : "重复交付或普通恢复被阻断";
                break;
            case "waiting":
                accepted = true;
                routeReady = false;
                onResume();
                assert panel && accepted && delivered == 0 && autoFill == 0 : "环境失效时交付了登录结果";
                routeReady = true;
                onResume();
                assert !panel && !accepted && delivered == 1 && autoFill == 0;
                break;
            case "replacement":
                accepted = true;
                page = VIEW_CODE_SMS;
                replaced = true;
                onResume();
                assert !accepted && delivered == 0 && page == 0 : "换新标识后仍交付旧扫码或停留旧页";
                break;
            case "save":
                saveSelfArgs(new Bundle());
                assert saves == 1;
                duplicateLogin = true;
                saveSelfArgs(new Bundle());
                assert saves == 1 : "重复账号仍保存已废止的登录输入";
                duplicateLogin = false;
                loginSlot.active = true;
                saveSelfArgs(new Bundle());
                loginSlot = null;
                saveSelfArgs(new Bundle());
                assert saves == 1 : "已激活或已释放的槽仍写登录恢复信息";
                break;
            case "emailWait":
                routeReady = false;
            case "email":
                int previous = emailRevision;
                clearEmailTimers();
                assert emailRevision != previous && !requestingEmailReset;
                clearEmailTimers();
                assert cancelled == 1 && emailResetRequest == 0 : "邮箱重置未正确取消";
                break;
            default: throw new AssertionError(test);
        }
    }
    public static void main(String[] args) { new Probe().check(args[0]); }
}
"""
