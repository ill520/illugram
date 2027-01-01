# SPDX-License-Identifier: GPL-2.0-or-later
"""截取欢迎页点击和原登录页入口，合成账号槽与设置页，不创建账号或联网。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def method(source, name):
    start = source.index(name)
    return source[start:source.index("\n    }", start) + 6]


class LoginEnvironmentTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.intro, cls.login, cls.qr = patched_sources(*(
            "TMessagesProj/src/main/java/" + name + ".java" for name in
            ("org/telegram/ui/IntroActivity", "org/telegram/ui/LoginActivity",
             "it/belloworld/mercurygram/MgQrLogin")))

    def test_only_explicit_exit_or_expiry_abandons_login(self):
        for signature in ("public void onFragmentDestroy()", "public void onPause()"):
            body = method(self.login, signature)
            for forbidden in ("AccountRoute.cancel(", "abandonLogin(", "clearCurrentState("):
                self.assertNotIn(forbidden, body)
        self.assertIn("abandonLogin()", method(self.login, "public boolean onBackPressed(boolean invoked)"))
        self.assertIn("AccountRoute.abandonLogin(", method(self.login, "public static Bundle loadCurrentState("))
        self.assertIn("expireLoginEnvironment()", method(self.login, "public void onResume()"))

    def test_invalid_route_blocks_login_until_reselection(self):
        self.assertTrue("private boolean loginNetworkReady()" in self.login, "缺少登录环境检查")
        self.assertIn("AccountRoute.loginReady(", method(self.login, "private boolean loginNetworkReady()"))
        self.assertIn("ensureLoginReady()", method(self.login, "private boolean mustWaitForLogin(LoginAction action)"))

    def test_wait_checked_before_connection_and_automatic_requests(self):
        create = method(self.login, "public View createView(Context context)")
        self.assertLess(create.index("loadCurrentState(newAccount, currentAccount)"), create.index("new PhoneView(context)"))
        phone = self.login.split("public PhoneView(Context context)", 1)[1].split("\n        }", 1)[0]
        for label, body, operation in (
                ("首次检查测试线路", phone, "getConnectionsManager().isTestBackend()"),
                ("识别地区", phone.split("String country = null;", 1)[1], "TL_help_getNearestDc"),
                ("国家列表", self.login.split("private void loadCountries()", 1)[1], ".sendRequest("),
                ("显示连接状态", method(self.login, "private void updateProxyButton("), "getConnectionsManager()"),
                ("取消旧验证码", self.login.split("TL_auth_cancelCode", 1)[1], ".sendRequest("),
                ("后台暂停", method(self.login, "public void onPause()"), "ConnectionsManager.getInstance("),
                ("回到前台", method(self.login, "public void onResume()"), "ConnectionsManager.getInstance(")):
            with self.subTest(action=label):
                self.assertTrue(operation in body, "缺少用于检查的调用点")
                self.assertTrue(any(guard in body.split(operation, 1)[0]
                                    for guard in ("loginNetworkReady()", "ensureLoginReady()")),
                                "首次获取连接或派发请求前没有检查登录环境")
        resume = method(self.login, "public void onResume()")
        self.assertIn("登录环境需要重新选择", self.login)
        self.assertIn("refreshLoginPair()) restartLoginAfterEnvironmentChange()", resume)
        self.assertLess(resume.index("refreshLoginPair()"), resume.index("expireLoginEnvironment()"))
        self.assertLess(resume.index("refreshLoginPair()"), resume.index("ApplicationLoader.attachAccount("))
        mismatch = create[create.index("LOGIN_ENVIRONMENT_MISMATCH"):create.index("new PhoneView(context)")]
        self.assertIn("loginPairBlocked = true", mismatch)
        self.assertIn("currentViewNum = VIEW_PHONE_INPUT", mismatch)
        self.assertIn("savedInstanceState = null", mismatch)
        self.assertLess(resume.index("expireLoginEnvironment()"), resume.index("setAppPaused(false"))

    def test_initial_slot_and_inactive_modes(self):
        self.assertTrue("private void startWithEnvironment()" in self.intro, "欢迎页没有同槽环境入口")
        self.assertTrue("private boolean canEditLoginEnvironment()" in self.login, "登录页缺少槽位保护")
        source = JAVA.replace("/*欢迎页*/", method(self.intro, "private void startWithEnvironment()"))
        welcome = self.intro.split("NotificationCenter.configLoaded);", 1)[1].split("justCreated = true;", 1)[0]
        source = source.replace("/*加载欢迎页*/", welcome)
        source = source.replace("/*登录条件*/", method(self.login, "private boolean canEditLoginEnvironment()"))
        source = source.replace("/*打开环境设置*/", method(self.login, "public void openLoginEnvironment("))
        source = source.replace("/*环境可用*/", method(self.login, "private boolean loginNetworkReady()"))
        source = source.replace("/*环境配对*/", "\n".join(method(self.login, name) for name in (
            "private static String currentLoginToken(", "private boolean loginPairReady()",
            "private boolean refreshLoginPair()")))
        source = source.replace("/*添加记录*/", method(self.login, "private boolean missingAddingLogin()"))
        source = source.replace("/*请求前检查*/", method(self.login, "private boolean ensureLoginReady()"))
        source = source.replace("/*系统销毁*/", method(self.login, "public void onFragmentDestroy()"))
        with tempfile.TemporaryDirectory() as name:
            probe = Path(name) / "Entry.java"
            probe.write_text(source, encoding="utf-8")
            jdk = jdk_bin()
            subprocess.run([jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                            "-d", name, probe], check=True, timeout=20)
            subprocess.run([jdk / "java", "-ea", "-cp", name, "Entry"], check=True, timeout=10)

    def test_environment_entry_keeps_login_and_route(self):
        self.assertTrue("environmentButton.setOnClickListener" in self.intro, "缺少欢迎页环境设置按钮")
        self.assertIn("登录环境设置", self.intro)
        self.assertIn("Login environment", self.intro)
        self.assertIn("new LoginActivity().setIntroView(", self.intro)
        self.assertIn("openLoginEnvironment(false)", self.login)
        self.assertIn("openLoginEnvironment(true)", self.qr)
        self.assertIn("登录环境设置", self.login)
        opening = method(self.login, "public void openLoginEnvironment(")
        self.assertIn("!canEditLoginEnvironment()", opening)
        self.assertIn("AccountProxyActivity.forLogin(currentAccount)", opening)
        for token in ("new LoginActivity(", "releaseLoginSlot(", "AccountRoute.select(",
                      "AccountRoute.cancel(", "clearCurrentState(", "DevicePrivacy.", "nextLoginAccount("):
            self.assertNotIn(token, opening)
        self.assertIn("updateProxyButton(false, true)", method(self.login, "public void onResume()"))
        self.assertIn("currentViewNum != VIEW_PHONE_INPUT", method(self.login, "private void showProxyButton("))

    def test_late_language_change_rechecks_route(self):
        callback = method(self.intro, "private void checkContinueText()")
        self.assertIn("AccountRoute.loginReady(currentAccount)", callback.split("MessagesController.getInstance(", 1)[0])
        language = self.intro.split("switchLanguageTextView.setOnClickListener", 1)[1].split(".applyLanguage(", 1)[0]
        self.assertIn("AccountRoute.loginReady(currentAccount)", language)

    def test_missing_addition_cannot_save_as_first_login(self):
        for signature in ("public void openLoginEnvironment(", "public void showLoginEnvironmentRequired()"):
            body = method(self.login, signature)
            self.assertIn("missingAddingLogin()", body)
            self.assertIn("returnToAddAccount()", body)
        opening = method(self.login, "public void openLoginEnvironment(")
        self.assertLess(opening.index("missingAddingLogin()"), opening.index("AccountProxyActivity.forLogin("))
        self.assertIn("finishFragment()", method(self.login, "private void returnToAddAccount()"))
        self.assertIn("setLoginEnvironmentRequired(true)", method(self.login, "public void showLoginEnvironmentRequired()"))
        self.assertIn("setLoginEnvironmentRequired(false)", method(self.login, "public void onResume()"))


JAVA = """
class Entry {
    static class UserConfig {
        static final UserConfig[] slots = { new UserConfig(), new UserConfig() };
        static int selectedAccount;
        static UserConfig getInstance(int index) { return slots[index]; }
        boolean active, occupied;
        boolean isClientActivated() { return active; }
        boolean hasLoginScreen() { return occupied; }
        void releaseLoginSlot() { assert occupied; occupied = false; }
    }
    static class AccountRoute {
        static final String[] route = {"proxy-A", "proxy-B"};
        static final String[] model = {"model-A", "model-B"};
        static final String[] tokens = {"a".repeat(32), "b".repeat(32)};
        static final String[] progress = new String[2];
        static long age;
        static boolean storageReady = true;
        static String loginToken(int slot) {
            return slot == 0 && age >= 86400000L ? null : tokens[slot];
        }
        static boolean hasLogin(int slot) { return loginToken(slot) != null; }
        static boolean loginReady(int slot) { return route[slot] != null && model[slot] != null; }
        static boolean adding = true;
        static boolean isAddingLogin(int slot) { return slot == 1 && adding; }
        static boolean loginStorageReady() { return storageReady; }
        static void cancel(int slot) { throw new AssertionError("系统销毁不能取消线路"); }
        static void abandonLogin(int slot) { throw new AssertionError("系统销毁不能放弃登录"); }
    }
    static class ConnectionsManager {
        static int connections, refreshes;
        static ConnectionsManager getInstance(int slot) {
            connections++;
            return new ConnectionsManager();
        }
        void updateDcSettings() { refreshes++; }
    }
    static class LocaleController {
        static int remote;
        static LocaleController getInstance() { return new LocaleController(); }
        void loadRemoteLanguages(int slot) { remote++; }
    }
    static class AccountProxyActivity {
        static int opened = -1, count;
        static AccountProxyActivity forLogin(int slot) {
            assert UserConfig.getInstance(slot).hasLoginScreen();
            opened = slot;
            count++;
            return new AccountProxyActivity();
        }
    }
    static class AndroidUtilities {
        static void hideKeyboard(Object view) {}
        static void runOnUIThread(Runnable callback) { callback.run(); }
        static void cancelRunOnUIThread(Runnable callback) {}
    }
    static class UiText { static String pick(String zh, String en) { return zh; } }
    static class SlideView { void onDestroyActivity() {} }
    static class PhoneView extends SlideView {
        boolean nextPressed, fpnvDestroyed, cancelled;
        Object submission;
        long permissionRevision = -1, showRevision;
        void cancelAutoLogin() { cancelled = true; }
    }
    static class BaseFragment { void onFragmentDestroy() {} }
    static class NotificationCenter {
        static int didUpdateConnectionState, newSuggestionsAvailable;
        void removeObserver(Object o, int id) {}
    }
    static class Dialog { void dismiss() {} }
    static class LoginActivity extends BaseFragment {
        int currentAccount = UserConfig.selectedAccount, currentViewNum, activityMode;
        static final int VIEW_PHONE_INPUT = 0, MODE_LOGIN = 0;
        boolean requested, paused, busy, isFinished, duplicateLogin;
        Object phoneNumberConfirmView, dialog;
        UserConfig loginSlot;
        SlideView[] views = {new PhoneView(), new SlideView()};
        Object keyboardHideCallback, fragmentView;
        boolean editingLoginEnvironment, reopenQrAfterEnvironment, isRequestingFirebaseSms;
        boolean refuse, informed;
        long loginStopRevision;
        void advanceEnvironmentRevision() { loginStopRevision++; }
        boolean loginAbandoned, loginAttached;
        String loginSessionToken = AccountRoute.loginToken(0);
        boolean loginPairBlocked;
        static boolean loginProgressMatches(boolean adding, int slot) {
            String saved = AccountRoute.progress[slot];
            return saved == null || saved.equals(AccountRoute.loginToken(slot));
        }
        /*环境配对*/
        boolean newAccount, returned;
        void returnToAddAccount() { returned = true; }
        /*添加记录*/
        Dialog cancelDeleteProgressDialog;
        Runnable[] editDoneCallback = {};
        NotificationCenter getNotificationCenter() { return new NotificationCenter(); }
        void releaseLoginVerification() {}
        void clearLoginPrompt() {}
        int prompts, requests;
        void showLoginEnvironmentRequired() { prompts++; }
        void request() {
            if (!ensureLoginReady()) return;
            assert "proxy-A".equals(AccountRoute.route[currentAccount]);
            assert "model-A".equals(AccountRoute.model[currentAccount]);
            requests++;
        }
        boolean presentFragment(AccountProxyActivity page) { return !refuse; }
        void showSignInAlert(String message) { informed = !message.isEmpty(); }
        LoginActivity openEnvironmentOnStart() { requested = true; return this; }
        LoginActivity setIntroView(Object container, Object button) { return this; }
        boolean isPaused() { return paused; }
        boolean isLoginBusy() { return busy; }
        Object getParentActivity() { return this; }
        Object getVisibleDialog() { return dialog; }
        /*登录条件*/
        /*打开环境设置*/
        /*环境可用*/
        /*请求前检查*/
        /*系统销毁*/
    }
    boolean startPressed, destroyed, paused, isFinished, refuse;
    int currentAccount, opened;
    Object frameContainerView, startMessagingButton;
    LoginActivity login;
    boolean isPaused() { return paused; }
    boolean presentFragment(LoginActivity next, boolean remove) {
        assert remove && next.requested;
        if (refuse) return false;
        opened++;
        login = next;
        login.loginSlot = UserConfig.getInstance(login.currentAccount);
        login.loginSlot.occupied = true;
        return true;
    }
    /*欢迎页*/
    int suggestions;
    void checkContinueText() { suggestions++; }
    void loadWelcome() { /*加载欢迎页*/ }
    public static void main(String[] args) {
        Entry e = new Entry();
        AccountRoute.route[0] = null;
        e.loadWelcome();
        assert ConnectionsManager.connections == 0 : "欢迎页在等待重新选择时提前获取连接";
        assert LocaleController.remote == 0 && e.suggestions == 0;
        UserConfig config = UserConfig.getInstance(0);
        config.active = true;
        e.startWithEnvironment();
        assert e.opened == 0;
        config.active = false;
        config.occupied = true;
        e.startWithEnvironment();
        assert e.opened == 0;
        config.occupied = false;
        e.refuse = true;
        e.startWithEnvironment();
        assert !e.startPressed && !e.destroyed && !config.occupied;
        e.refuse = false;
        e.startWithEnvironment();
        e.startWithEnvironment();
        assert e.opened == 1 && e.login.currentAccount == 0;
        assert ConnectionsManager.connections == 0;
        AccountRoute.route[0] = "proxy-A";
        Entry ready = new Entry();
        ready.loadWelcome();
        assert ConnectionsManager.connections == 1 && ConnectionsManager.refreshes == 1;
        assert LocaleController.remote == 1 && ready.suggestions == 1;
        LoginActivity p = e.login;
        assert p.canEditLoginEnvironment();
        PhoneView phone = (PhoneView) p.views[0];
        phone.submission = new Object();
        p.openLoginEnvironment(false);
        assert AccountProxyActivity.count == 0;
        phone.submission = null;
        phone.permissionRevision = 1;
        p.openLoginEnvironment(false);
        assert AccountProxyActivity.count == 0;
        phone.permissionRevision = -1;
        for (int mode = 1; mode <= 3; mode++) {
            p.activityMode = mode;
            assert !p.canEditLoginEnvironment();
        }
        p.activityMode = 0;
        p.loginSlot.active = true;
        assert !p.canEditLoginEnvironment();
        p.loginSlot.active = false;
        p.loginSlot.occupied = false;
        assert !p.canEditLoginEnvironment();
        p.loginSlot.occupied = true;
        p.loginSlot = UserConfig.getInstance(1);
        p.loginSlot.occupied = true;
        assert !p.canEditLoginEnvironment();
        p.loginSlot = config;
        p.busy = true;
        assert !p.canEditLoginEnvironment();
        p.busy = false;
        p.paused = true;
        assert !p.canEditLoginEnvironment();
        p.paused = false;
        p.currentViewNum = 1;
        assert !p.canEditLoginEnvironment();
        p.currentViewNum = 0;
        p.duplicateLogin = true;
        assert !p.canEditLoginEnvironment();
        p.duplicateLogin = false;
        assert p.canEditLoginEnvironment();
        p.loginSlot = null;
        assert !p.canEditLoginEnvironment();
        p.loginSlot = config;
        p.refuse = true;
        p.loginAbandoned = true;
        p.openLoginEnvironment(true);
        assert p.informed && !p.editingLoginEnvironment && !p.reopenQrAfterEnvironment && p.loginAbandoned;
        assert config.occupied && !config.active;
        p.refuse = false;
        p.openLoginEnvironment(false);
        p.openLoginEnvironment(false);
        assert !p.loginAbandoned : "重新开始登录后未允许保存及再次放弃";
        assert AccountProxyActivity.count == 2 && AccountProxyActivity.opened == 0;
        assert config.occupied && !config.active && phone.cancelled;
        assert p.editingLoginEnvironment && !p.reopenQrAfterEnvironment;
        LoginActivity other = new LoginActivity();
        other.currentAccount = 1;
        other.loginSessionToken = AccountRoute.loginToken(1);
        other.newAccount = true;
        other.loginSlot = UserConfig.getInstance(1);
        AccountRoute.adding = false;
        other.openLoginEnvironment(false);
        assert other.returned && AccountProxyActivity.opened == 0 : "已失去记录的添加账号不能以首登身份保存";
        AccountRoute.adding = true;
        other = new LoginActivity();
        other.currentAccount = 1;
        other.loginSessionToken = AccountRoute.loginToken(1);
        other.newAccount = true;
        other.loginSlot = UserConfig.getInstance(1);
        other.openLoginEnvironment(true);
        assert AccountProxyActivity.opened == 1 && other.reopenQrAfterEnvironment;
        other.onFragmentDestroy();
        assert !UserConfig.getInstance(1).occupied;
        assert "proxy-B".equals(AccountRoute.route[1]) && "model-B".equals(AccountRoute.model[1]);
        assert config.occupied;
        p.editingLoginEnvironment = false;
        p.currentViewNum = 1;
        AccountRoute.route[0] = null;
        p.request();
        assert p.prompts == 1 && p.requests == 0;
        assert p.canEditLoginEnvironment();
        p.openLoginEnvironment(false);
        assert AccountProxyActivity.opened == 0 && p.editingLoginEnvironment;
        p.editingLoginEnvironment = false;
        AccountRoute.route[0] = "proxy-A";
        AccountRoute.model[0] = null;
        p.request();
        assert p.prompts == 2 && p.requests == 0;
        AccountRoute.model[0] = "model-A";
        p.request();
        assert p.requests == 1 && !p.canEditLoginEnvironment();
        p.loginPairBlocked = true;
        p.request();
        assert p.requests == 1 && p.prompts == 3 : "进度未配对，仍发出登录请求";
        AccountRoute.progress[0] = "a".repeat(32);
        assert !p.refreshLoginPair() && !p.loginPairBlocked && p.currentViewNum == 1 : "同一环境恢复原步骤";
        assert p.loginNetworkReady();
        AccountRoute.route[0] = null;
        p.openLoginEnvironment(false);
        assert p.editingLoginEnvironment;
        p.editingLoginEnvironment = false;
        assert !p.refreshLoginPair() && !p.loginNetworkReady() : "取消设置不能解除等待";
        p.request();
        assert p.requests == 1 && p.currentViewNum == 1;
        AccountRoute.tokens[0] = "c".repeat(32);
        AccountRoute.route[0] = "proxy-A";
        assert p.refreshLoginPair() && p.loginPairBlocked && !p.loginNetworkReady()
                : "同槽换串必须立即清页，旧进度还在时不能接入";
        p.request();
        assert p.requests == 1;
        AccountRoute.progress[0] = null;
        assert !p.refreshLoginPair() && p.loginNetworkReady() : "同一新串解除等待时不能二次清页";
        assert "c".repeat(32).equals(p.loginSessionToken) && !p.refreshLoginPair();
        AccountRoute.age = 86399000L;
        AccountRoute.route[0] = null;
        p.openLoginEnvironment(false);
        assert p.editingLoginEnvironment && !p.refreshLoginPair();
        AccountRoute.age += 1000L;
        AccountRoute.storageReady = false;
        assert !p.refreshLoginPair() && !p.loginNetworkReady() : "存储不可读不能当成过期";
        AccountRoute.storageReady = true;
        assert p.refreshLoginPair() && p.loginSessionToken == null : "在设置页跨过 24 小时必须回到起点";
        assert !p.refreshLoginPair() && !p.loginNetworkReady();
        p.request();
        assert p.requests == 1 && "b".repeat(32).equals(AccountRoute.loginToken(1));
        AccountRoute.age = 0;
        AccountRoute.route[0] = "proxy-A";
        AccountRoute.tokens[0] = "d".repeat(32);
        assert p.refreshLoginPair() && p.loginNetworkReady() && !p.refreshLoginPair();
        p.onFragmentDestroy();
        assert !config.occupied && "proxy-A".equals(AccountRoute.route[0]);
        assert "model-A".equals(AccountRoute.model[0]);
    }
}
"""
