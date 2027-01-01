# SPDX-License-Identifier: GPL-2.0-or-later
"""验证宿主登录页面与协议、取消及敏感字段保护的接线。交互另用真实宿主控件测试。"""
import unittest
from mercury_sources import patched_sources


class LoginFirst(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.login, cls.log, cls.tokens = patched_sources(*(
            "TMessagesProj/src/main/java/org/telegram/" + name + ".java"
            for name in ("ui/LoginActivity", "messenger/FileLog", "messenger/AuthTokensHelper")))

    def test_qr_precedes_number_only_in_login(self):
        phone = self.login.split("public PhoneView(Context context)", 1)[1].split("HashMap<String, String> languageMap", 1)[0]
        self.assertLess(phone.index("MgQrLogin.addButton"), phone.index("addView(titleView"))
        self.assertIn("activityMode == MODE_LOGIN", phone[:phone.index("MgQrLogin.addButton")])
        self.assertIn("addView(phoneOutlineView", phone)
        self.assertEqual(1, self.login.count("MgQrLogin.addButton"))

    def test_code_and_email_use_server_choices(self):
        self.assertIn("LoginOptions.prepare(params, res)", self.login)
        self.assertEqual(3, self.login.count("!canRequestNext(this)"))
        self.assertEqual(2, self.login.count("addLoginOptions(this, this::resendCode)"))
        self.assertEqual(2, self.login.count("addLoginOptions(this, null)"))
        self.assertIn('activityMode != MODE_LOGIN && !restore && params.containsKey("nextType")', self.login)
        self.assertIn("LoginSteps.hint(", self.login)
        self.assertIn("rememberActionWait(action, error.text)", self.login)

    def test_restored_phone_prevents_sim_overwrite(self):
        phone = self.login.split("public class PhoneView extends", 1)[1].split("public class LoginActivitySmsView", 1)[0]
        restore = phone.split("public void restoreStateParams(Bundle bundle)", 1)[1].split("        @Override", 1)[0]
        self.assertIn('bundle.getString("phoneview_code")', restore)
        self.assertIn('bundle.getString("phoneview_phone")', restore)
        self.assertIn("numberFilled = true;", restore)
        self.assertIn("if (numberFilled || activityMode != MODE_LOGIN)", phone)

    def test_restored_back_actions_do_not_open_empty_forms(self):
        back = self.login.split("public boolean onBackPressed(boolean invoked)", 1)[1].split("    @Override", 1)[0]
        self.assertIn("((LoginActivityPasswordView) views[VIEW_PASSWORD]).currentPassword == null", back)
        self.assertIn("? VIEW_PHONE_INPUT : VIEW_PASSWORD", back)
        self.assertIn("((LoginActivitySetupEmail) views[VIEW_ADD_EMAIL]).currentParams == null", back)
        self.assertIn("? VIEW_PHONE_INPUT : VIEW_ADD_EMAIL", back)

    def test_email_code_reuses_native_resend_without_setup_entry(self):
        setup, email = self.login.split("public class LoginActivityEmailCodeView", 1)
        self.assertNotIn(".bindEmail(", setup)
        self.assertIn(".bindEmail(resendCodeView, this::resendEmailCode)", email)
        self.assertIn("LoginOptions.prepareEmail(params, 0)", setup)
        self.assertIn("page instanceof LoginActivityEmailCodeView email) return email.currentParams;", setup)
        self.assertIn("options.start(activeLoginParams(), loginWaits[LoginAction.RESEND.ordinal()])", setup)
        self.assertIn("if (activityMode != MODE_LOGIN) {\n                resendFrameLayout.addView(resendCodeView,", email)

    def test_resend_limit_does_not_gate_qr_code_or_password(self):
        self.assertNotIn("private long loginLimitedUntil;", self.login)
        self.assertIn("if (scan && mustWaitForLogin(LoginAction.QR)) return;", self.login)
        self.assertEqual(3, self.login.count("sendRequest(req, onResendResult("))
        self.assertIn("mustWaitForLogin(LoginAction.EMAIL_RESET)", self.login)

    def test_switch_invalidates_pending_results(self):
        self.assertIn("public void startQrLogin()", self.login)
        switch = self.login.split("private void exitVerification(", 1)[1].split("public void startQrLogin()", 1)[0]
        for s in ("loginStopRevision++", "finishSubmission(true)", "needHideProgress(true", "VIEW_PHONE_INPUT", "onDestroyActivity()"):
            self.assertIn(s, switch)
        self.assertIn("cancelRequest(emailResetRequest", self.login)
        self.assertIn("MgQrLogin.stop(this)", self.login)
        self.assertIn("if (revision != loginStopRevision) return;", self.login)

    def test_secrets_stay_off_debug_and_copy_paths(self):
        self.assertNotIn('FileLog.d("login token to check', self.login)
        self.assertNotIn('FileLog.d("saveLogInToken ', self.tokens)
        self.assertNotIn('phone_code_hash=" + phoneHash', self.login)
        self.assertIn('requestSimpleName.startsWith("TL_auth_")', self.log)
        self.assertIn("FlagSecureReason", self.login)
        self.assertIn("android.R.id.copy", self.login)
        self.assertIn("android.R.id.cut", self.login)
