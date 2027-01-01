# SPDX-License-Identifier: GPL-2.0-or-later
"""复放固定宿主中的界面分派与账号回退，仅使用内存中的合成账号。"""
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest


def block(src, start, indent="    "):
    pos = src.index(start)
    return src[pos:src.index("\n" + indent + "}", pos) + len(indent) + 2]


class AccountRestore(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        if "b8-accounts" not in layers["CORE"]:
            layers["CORE"] += ("b8-accounts",)
        prefix = "TMessagesProj/src/main/java/"
        names = ("messenger/UserConfig", "ui/LaunchActivity", "messenger/MessagesController",
                 "ui/UserInfoActivity", "ui/ActionBar/BaseFragment", "ui/IntroActivity", "ui/LoginActivity",
                 "messenger/ApplicationLoader", "ui/MainTabsActivity", "ui/LogoutActivity", "ui/ProfileActivity")
        cfg, launch, msg, info, base, intro, login, app, tabs, logout, profile, hidden = tools["patched_sources"](
            *(prefix + "org/telegram/" + name + ".java" for name in names),
            prefix + "it/belloworld/mercurygram/HiddenAccountHelper.java")
        cls.jdk = tools["jdk_bin"]()
        cls.tmp = tempfile.TemporaryDirectory(prefix="restore-ui-")
        cls.addClassCleanup(cls.tmp.cleanup)
        cls.root = Path(cls.tmp.name)
        cls.ui = (base, intro, login, cfg, app, info, tabs, logout, profile)
        source = JAVA.replace("@LIMITS@", "\n".join(re.findall(r"public final static int MAX_ACCOUNT_\w+ = \d+;", cfg)))
        source = source.replace("@CONFIG@", "\n".join(block(cfg, "public static " + decl) for decl in (
            "int getActivatedAccountsCount(", "int getMaxAccountCount(", "boolean canAddAccount(", "boolean canResumeLogin(",
            "boolean isAccountSlotInUse(", "int nextLoginAccount(", "boolean isValidAccount(")))
        source = source.replace("@HELPER@", "\n".join(block(hidden, "public static " + decl) for decl in (
            "boolean isVisibleActivatedAccount(", "int getFallbackVisibleAccount(",
            "void collectVisibleAccountNumbers(ArrayList<Integer> out, int excludedAccount, Boolean")))
        source = source.replace("@LOGOUT@", block(launch, "private void switchToAvailableAccountOrLogout("))
        # 回放注册观察者前的账号选择，以及随后真正的页面选择。
        start = launch.index("\n", launch.index("AndroidUtilities.checkDisplaySize(this, getResources().getConfiguration());"))
        source = source.replace("@START@", launch[start:launch.index("if (BuildVars.DEBUG_VERSION ||", start)])
        root = launch.index("if (!UserConfig.getInstance(currentAccount).isClientActivated())",
                            launch.index("LiteMode.addOnPowerSaverAppliedListener("))
        source = source.replace("@ROOT@", launch[root:launch.index("            try {", root)])
        for tag, check in (("@PHONE@", "if (PhoneNumberUtils.compare(phone, userPhone)"),
                           ("@PASSKEY@", "if (userConfig.getClientUserId() == userId &&")):
            condition = login.index(check)
            loop = login.rindex("for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++)", 0, condition)
            source = source.replace(tag, login[loop:login.index("{", condition) + 1] + " return a; } }")
        source = source.replace("@SWITCH@", launch[launch.index("if (account == UserConfig.selectedAccount ||"):
                                                    launch.index("        checkCurrentAccount();", launch.index("if (account == UserConfig.selectedAccount ||"))])
        source = source.replace("@BACKGROUND@", block(msg, "if (shouldHandle) {", "        "))
        source = source.replace("@NETWORK@", block(app,
            "for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {", "                    "))
        source = source.replace("@CLICK@", info[info.index("\n", info.index("protected void onClick(UItem")):
                                                info.index(" else if (item.id == BUTTON_BIRTHDAY")])
        source = source.replace("@ADD@", re.search(r"private static final int BUTTON_ADD_ACCOUNT = \d+;", info).group())
        java = cls.root / "LaunchActivity.java"
        java.write_text(source.replace("it.belloworld.mercurygram.HiddenAccountHelper", "HiddenAccountHelper")
                        .replace("org.telegram.messenger.voip.CallRouteConsent", "CallRouteConsent")
                        .replace("org.telegram.ui.ActionBar.BaseFragment", "BaseFragment")
                        .replace("org.telegram.messenger.ApplicationLoader", "ApplicationLoader")
                        .replace("android.widget.Toast", "Toast")
                        .replace("org.fluxgram.ui.UiText", "UiText")
                        .replace("org.telegram.tgnet.AccountRoute", "AccountRoute"))
        subprocess.run([cls.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-sourcepath", Path(__file__).resolve().parents[2] / "core/src",
                        "-cp", cls.root, "-d", cls.root, java], check=True, timeout=30)

    def test_entry_points(self):
        base, intro, login, cfg, app, info, tabs, logout, profile = self.ui
        self.assertIn("int currentAccount = UserConfig.selectedAccount;", base)
        self.assertIn("new LoginActivity().setIntroView(", intro)
        self.assertIn("newAccount = true;", block(login, "public LoginActivity(int account)"))
        self.assertNotIn("selectedAccount =", block(cfg, "public void clearConfig()"))
        self.assertIn('selectedAccount = preferences.getInt("selectedAccount", 0)', cfg)
        self.assertIn("if (isAccountPending(a)) continue;\n"
                      "                        if (!UserConfig.isAccountSlotInUse(a)) continue;\n"
                      "                        if (!org.telegram.tgnet.AccountRoute.canAutoStart(a)) continue;\n"
                      "                        ConnectionsManager.getInstance(a).checkConnection();", app)
        for src in (tabs, info, logout):
            self.assertIn("UserConfig.nextLoginAccount(true)", src)
        self.assertIn("UserConfig.nextLoginAccount(false)", profile)

    def check_case(self, case):
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "org.telegram.ui.LaunchActivity", case],
                       check=True, timeout=10)

    def test_reentry(self):
        self.check_case("reentry")

    def test_visible(self):
        self.check_case("visible")

    def test_last_visible_logout(self):
        self.check_case("last")

    def test_background_logout(self):
        self.check_case("background")

    def test_locked_cold_start(self):
        self.check_case("cold")

    def test_cold_start_skips_pending_addition(self):
        self.check_case("pending")

    def test_only_hidden_at_start(self):
        self.check_case("only")

    def test_no_safe_login_slot(self):
        self.check_case("full")

    def test_unlocked_recreate_and_login_restore(self):
        self.check_case("unlocked")

    def test_phone_duplicate(self):
        self.check_case("phone")

    def test_passkey_duplicate(self):
        self.check_case("passkey")


JAVA = """
package org.telegram.ui;
import java.util.*;
class IllgramFeatures { static boolean on(String key) { return false; } }
class CallRouteConsent {
    static final List<Integer> switched = new ArrayList<>();
    static void onForegroundAccountChanged() { switched.add(UserConfig.selectedAccount); }
}
class IllgramLocalNotes {
    static final List<Integer> dismissed = new ArrayList<>();
    static void dismissAll() { dismissed.add(UserConfig.selectedAccount); }
}
class AccountInstance { static UserConfig getInstance(int i) { return UserConfig.getInstance(i); } }
class AccountRoute {
    static int pending = -1;
    static int waiting = -1;
    static boolean canAutoStart(int slot) { return slot != pending && slot != waiting; }
    static int resumeSlot() { return pending; }
    static boolean hasLogin(int slot) { return pending == slot; }
    static boolean isAddingLogin(int slot) { return pending == slot; }
}
class UserConfig {
    @LIMITS@
    static int deferred = -1;
    static boolean isDeferredSlot(int slot) { return slot == deferred; }
    static UserConfig allocatedConfig(int slot) { return slots[slot]; }
    static int MAX_ACCOUNT_COUNT = 50;
    static void includeSlot(int slot) { MAX_ACCOUNT_COUNT = Math.max(MAX_ACCOUNT_COUNT, slot + 1); }
    static int selectedAccount;
    static final UserConfig[] slots = new UserConfig[51];
    boolean active, hidden;
    int loginScreenCount;
    boolean hasLoginScreen() { return loginScreenCount > 0; }
    long loginTime;
    static UserConfig getInstance(int i) {
        if (slots[i] == null) slots[i] = new UserConfig();
        return slots[i];
    }
    UserConfig getUserConfig() { return this; }
    boolean isClientActivated() { return active; }
    String phone;
    long id;
    UserConfig getCurrentUser() { assert !hidden : "read hidden phone"; return this; }
    long getClientUserId() { assert !hidden : "read hidden user id"; return id; }
    void saveConfig(boolean flag) {}
    @CONFIG@
}
class HiddenAccountHelper {
    static int unlocked = -1;
    static boolean isAccountHidden(int i) { return UserConfig.getInstance(i).hidden; }
    static boolean isUnlockedHiddenAccount(int i) { return i == unlocked && isAccountHidden(i); }
    static void clearUnlockedHiddenAccount() { unlocked = -1; }
    @HELPER@
}
class ConnectionsManager {
    static Set<Integer> checked = new HashSet<>();
    int slot;
    ConnectionsManager(int slot) { this.slot = slot; }
    static ConnectionsManager getInstance(int i) { return new ConnectionsManager(i); }
    void checkConnection() { checked.add(slot); }
    boolean isTestBackend() { return false; }
    void setAppPaused(boolean a, boolean b) {}
}
class FileLoader {
    static FileLoader getInstance(int i) { return new FileLoader(); }
    void onNetworkChanged(boolean slow) {}
}
class SettingsActivity { static class AccountCell { static class Factory {} } }
interface BaseFragment {}
record LoginActivity(int slot) implements BaseFragment {}
record AccountProxyActivity(int slot, boolean adding) implements BaseFragment {
    static BaseFragment addAccount(int slot) {
        return AccountRoute.isAddingLogin(slot) ? new LoginActivity(slot) : new AccountProxyActivity(slot, true);
    }
}
class ApplicationLoader { static final Object applicationContext = new Object(); }
class UiText {
    static String pick(String zh, String en) {
        assert zh.equals("正在继续上次没完成的添加") && en.equals("Resuming your unfinished sign-in.");
        return zh;
    }
}
class Toast {
    static final int LENGTH_SHORT = 0;
    static int shown;
    static Toast makeText(Object context, String text, int duration) {
        assert context == ApplicationLoader.applicationContext && duration == LENGTH_SHORT;
        return new Toast();
    }
    void show() { shown++; }
}
class IntroActivity { IntroActivity setOnLogout() { return this; } }
class MainTabsActivity {}
class PhoneNumberUtils { static boolean compare(String phone, String other) { return phone.equals(other); } }
class Activity { boolean finished; void onCreate(Object state) {} void finish() { finished = true; } }
class UItem {
    int id, intValue;
    boolean accountCell = true;
    boolean instanceOf(Class<?> type) { return accountCell && type == SettingsActivity.AccountCell.Factory.class; }
}
class View {
    static final int GONE = 8;
    void setVisibility(int v) {}
    void rebuildLogout() {}
    Object root;
    void addFragmentToStack(Object fragment) { root = fragment; }
}
class AndroidUtilities { static boolean isTablet() { return false; } }
class RestrictedLanguagesSelectActivity { static void checkRestrictedLanguages(boolean x) {} }
class LaunchActivity extends Activity {
    @ADD@
    static LaunchActivity instance;
    int currentAccount;
    View termsOfServiceView, actionBarLayout = new View(), layersActionBarLayout, rightActionBarLayout;
    boolean switchingAccount, cleared;
    Object presented;
    void clearFragments() { cleared = true; }
    boolean presentFragment(Object f) { presented = f; return true; }
    void switchToAccount(int account, boolean removeAll) { @SWITCH@ }
    void click(UItem item) { @CLICK@ }
    void background(boolean shouldHandle) { @BACKGROUND@ }
    static int pendingSlot = -1;
    static boolean isAccountPending(int slot) { return slot == pendingSlot; }
    void networkChanged(boolean isSlow) { @NETWORK@ }
    Object restored;
    Object getClientNotActivatedFragment() { return new LoginActivity(currentAccount); }
    void create(Object savedInstanceState) {
        @START@
        currentAccount = UserConfig.selectedAccount; // checkCurrentAccount()
        @ROOT@
        restored = savedInstanceState;
    }
    int duplicate(String phone, long userId, boolean testBackend) {
        if (phone != null) { @PHONE@ } else { @PASSKEY@ }
        return -1;
    }
    @LOGOUT@
    public static void main(String[] args) {
        LaunchActivity ui = instance = new LaunchActivity();
        UserConfig.selectedAccount = ui.currentAccount = 49;
        if (args[0].equals("reentry")) {
            // The last signed-in account logged out. A fresh process restores only its selected index.
            assert !UserConfig.isValidAccount(49);
            ui.networkChanged(false);
            assert ConnectionsManager.checked.contains(49) : "selected login slot skipped on restart";
            assert !ConnectionsManager.checked.contains(48);
            UserConfig.getInstance(47).active = true;
            pendingSlot = 47;
            ui.networkChanged(true);
            assert !ConnectionsManager.checked.contains(47);
            pendingSlot = -1;
            AccountRoute.waiting = 47;
            ui.networkChanged(false);
            assert !ConnectionsManager.checked.contains(47) : "网络恢复越过等待状态";
            AccountRoute.waiting = -1;
            ui.networkChanged(false);
            assert ConnectionsManager.checked.contains(47);
            return;
        }
        UserConfig.getInstance(8).active = UserConfig.getInstance(8).hidden = true;
        if (args[0].equals("pending")) {
            AccountRoute.pending = 49;
            ui.networkChanged(false);
            assert !ConnectionsManager.checked.contains(49) : "冷启动提前连接未完成的添加槽";
            UserConfig.getInstance(32).active = true;
            ui.create(null);
            assert ui.currentAccount == 32 && !ui.finished;
            assert UserConfig.nextLoginAccount(true) == 49 : "添加入口没有恢复待登录槽";
            UserConfig.getInstance(32).active = false;
            AccountRoute.pending = 0;
            UserConfig.selectedAccount = 8;
            ui.create(null);
            assert ui.currentAccount == 1 : "隐藏账号回退抢占未完成的添加槽";
            UserConfig.deferred = 1;
            UserConfig.selectedAccount = 8;
            ui.create(null);
            assert ui.currentAccount == 2 : "隐藏账号回退覆盖待核验槽";
            assert UserConfig.nextLoginAccount(false) == 0;
            AccountRoute.pending = -1;
            UserConfig.getInstance(0).active = true;
            assert UserConfig.nextLoginAccount(false) == 2 : "分配到了待核验槽";
        } else if (args[0].equals("cold")) {
            UserConfig.getInstance(32).active = true;
            UserConfig.selectedAccount = 8;
            ui.create(null);
            assert ui.currentAccount == 32 && !ui.finished : "opened slot " + ui.currentAccount;
            UserConfig.selectedAccount = 8;
            ui.create("old chat");
            assert ui.currentAccount == 32 : "opened slot " + ui.currentAccount;
            assert ui.actionBarLayout.root instanceof MainTabsActivity && ui.restored == null;
            ui.create("visible chat");
            assert ui.currentAccount == 32 && "visible chat".equals(ui.restored);
            assert CallRouteConsent.switched.equals(List.of(32, 32));
        } else if (args[0].equals("only")) {
            UserConfig.getInstance(0).active = UserConfig.getInstance(0).hidden = true;
            UserConfig.selectedAccount = 8;
            ui.create("old chat");
            assert !UserConfig.getInstance(ui.currentAccount).active : "opened hidden slot " + ui.currentAccount;
            assert ui.actionBarLayout.root instanceof IntroActivity && ui.restored == null;
            assert UserConfig.getInstance(0).active && UserConfig.getInstance(0).hidden;
        } else if (args[0].equals("full")) {
            for (int i = 0; i < UserConfig.MAX_ACCOUNT_COUNT; i++) {
                UserConfig.getInstance(i).active = UserConfig.getInstance(i).hidden = true;
            }
            UserConfig.selectedAccount = 8;
            ui.create(null);
            assert !ui.finished && ui.currentAccount == 50 && ui.actionBarLayout.root instanceof IntroActivity;
            for (int slot = 0; slot < 50; slot++) assert UserConfig.getInstance(slot).active && UserConfig.getInstance(slot).hidden;
        } else if (args[0].equals("unlocked")) {
            ui.create("pending login");
            assert ui.currentAccount == 49 && ui.actionBarLayout.root instanceof LoginActivity;
            HiddenAccountHelper.unlocked = 8;
            ui.switchToAccount(8, true);
            ui.create("unlocked chat");
            assert ui.currentAccount == 8 && "unlocked chat".equals(ui.restored);
        } else if (args[0].equals("phone") || args[0].equals("passkey")) {
            UserConfig hidden = UserConfig.getInstance(8), visible = UserConfig.getInstance(32);
            hidden.phone = "800"; hidden.id = 80;
            visible.phone = "3200"; visible.id = 320; visible.active = true;
            boolean phone = args[0].equals("phone");
            assert ui.duplicate(phone ? "800" : null, 80, false) == -1;
            assert ui.duplicate(phone ? "3200" : null, 320, false) == 32;
            assert ui.duplicate(phone ? "3200" : null, 320, true) == -1;
        } else if (args[0].equals("last")) {
            ui.switchToAvailableAccountOrLogout();
            assert ui.cleared && ui.presented instanceof IntroActivity : "logout never opened intro";
        } else if (args[0].equals("background")) {
            UserConfig.getInstance(32).active = true;
            ui.background(true);
            assert UserConfig.selectedAccount == 32 : "expected visible slot 32, got " + UserConfig.selectedAccount;
            assert CallRouteConsent.switched.equals(List.of(32));
        } else {
            for (int slot : new int[]{0,1,2,3,4,5,6,7,9,31,32,49}) {
                UserConfig.getInstance(slot).active = true;
                UserConfig.getInstance(slot).loginTime = slot;
            }
            ArrayList<Integer> accounts = new ArrayList<>();
            HiddenAccountHelper.collectVisibleAccountNumbers(accounts, 49, null);
            assert !accounts.contains(8) && accounts.get(10) == 32 && UserConfig.canAddAccount();
            UItem row = new UItem();
            row.id = 10;
            row.intValue = accounts.get(10);
            ui.click(row);
            assert UserConfig.selectedAccount == 32 && ui.presented == null;
            assert IllgramLocalNotes.dismissed.equals(List.of(49));
            ui.switchToAccount(8, true);
            assert UserConfig.selectedAccount == 32;
            assert IllgramLocalNotes.dismissed.equals(List.of(49));
            UserConfig.getInstance(32).active = false;
            ui.switchToAvailableAccountOrLogout();
            assert UserConfig.selectedAccount == 0;
            assert IllgramLocalNotes.dismissed.equals(List.of(49, 32));
            assert CallRouteConsent.switched.equals(List.of(32, 0));
            UItem add = new UItem();
            add.accountCell = false;
            add.id = BUTTON_ADD_ACCOUNT;
            ui.click(add);
            assert ui.presented instanceof AccountProxyActivity && Toast.shown == 0;
            AccountRoute.pending = 32;
            ui.click(add);
            assert ui.presented.equals(new LoginActivity(32)) && Toast.shown == 1;
        }
        assert UserConfig.getInstance(8).active && UserConfig.getInstance(8).hidden;
    }
}
"""

if __name__ == "__main__":
    unittest.main()
