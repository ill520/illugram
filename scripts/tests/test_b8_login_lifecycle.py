# SPDX-License-Identifier: GPL-2.0-or-later
"""复放槽位分配、登录页创建和销毁、网络变化分派。只用合成账号。"""
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest


def block(source, start, indent="    "):
    pos = source.index(start)
    return source[pos:source.index("\n" + indent + "}", pos) + len(indent) + 2]


class LoginLifecycle(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        if "b8-accounts" not in layers["CORE"]:
            layers["CORE"] += ("b8-accounts",)
        cfg, login, app = tools["patched_sources"](*("TMessagesProj/src/main/java/org/telegram/" + name + ".java"
            for name in ("messenger/UserConfig", "ui/LoginActivity", "messenger/ApplicationLoader")))
        fields = re.findall(r"private volatile (?:boolean loginOpened|int loginScreenCount);", cfg)
        limits = re.findall(r"public final static int MAX_ACCOUNT_\w+ = \d+;", cfg)
        methods = cfg[cfg.index("public static int getMaxAccountCount()"):cfg.index("public int getNewMessageId()")]
        source = JAVA.replace("@CONFIG@", "\n".join(limits + fields + [
            block(cfg, "public static int getActivatedAccountsCount("), block(cfg, "public static boolean canResumeLogin("), methods]))
        source = source.replace("@LOGIN@", "\n".join(re.findall(r"private (?:UserConfig loginSlot|boolean loginAttached);", login) + [
            block(login, "public LoginActivity()"), block(login, "public LoginActivity(int account)"),
            block(login, "private static String currentLoginToken("), block(login, "private boolean loginPairReady("),
            block(login, "private boolean refreshLoginPair("),
            block(login, "public boolean onFragmentCreate("),
            block(login, "public void onFragmentDestroy(")]))
        start = login.index("super.onResume();", login.index("public void onResume()"))
        source = source.replace("@RESUME@", login[start:login.index("updateProxyButton(false, true);", start)])
        source = source.replace("@NETWORK@", block(app,
            "for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {", "                    "))
        cls.tmp = tempfile.TemporaryDirectory(prefix="login-lifecycle-")
        cls.addClassCleanup(cls.tmp.cleanup)
        cls.root = Path(cls.tmp.name)
        cls.jdk = tools["jdk_bin"]()
        java = cls.root / "LoginActivity.java"
        java.write_text(source.replace("org.telegram.tgnet.AccountRoute", "AccountRoute"), encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-sourcepath", Path(__file__).resolve().parents[2] / "core/src",
                        "-cp", cls.root, "-d", cls.root, java], check=True, timeout=30)

    def test_lifecycle(self):
        for case in ("cancel", "rejected", "overlap", "signedIn", "restart"):
            with self.subTest(case=case):
                p = subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "org.telegram.ui.LoginActivity", case],
                                   capture_output=True, text=True, timeout=10)
                self.assertEqual(p.returncode, 0, p.stderr)

    def test_resume_without_implicit_cancel(self):
        for case in ("destroy", "resume", "reserved", "welcome", "wait", "sparse", "expired",
                     "firstMismatch", "additionMismatch", "expiredInSettings", "replacedInSettings",
                     "directChangeWithOldProgress"):
            with self.subTest(case=case):
                p = subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "org.telegram.ui.LoginActivity", case],
                                   capture_output=True, text=True, timeout=10)
                self.assertEqual(p.returncode, 0, p.stderr)


JAVA = """
package org.telegram.ui;
import java.util.*;
class IllgramFeatures { static boolean on(String key) { return true; } }
class AccountInstance { static UserConfig getInstance(int i) { return UserConfig.getInstance(i); } }
class AccountProxyActivity {
    static int clears;
    static void cancelProfile(int slot) {
        assert UserConfig.getInstance(slot).hasLoginScreen();
        assert !UserConfig.getInstance(slot).isClientActivated();
        clears++;
    }
}
class UserConfig {
    static boolean isDeferredSlot(int slot) { return false; }
    static UserConfig allocatedConfig(int slot) { return slots[slot]; }
    int currentAccount;
    static int selectedAccount;
    static final UserConfig[] slots = new UserConfig[201];
    boolean active;
    @CONFIG@
    static int MAX_ACCOUNT_COUNT = 50;
    static void includeSlot(int slot) { MAX_ACCOUNT_COUNT = Math.max(MAX_ACCOUNT_COUNT, slot + 1); }
    static UserConfig getInstance(int slot) {
        if (slots[slot] == null) slots[slot] = new UserConfig();
        slots[slot].currentAccount = slot;
        return slots[slot];
    }
    UserConfig getUserConfig() { return this; }
    boolean isClientActivated() { return active; }
}
record ConnectionsManager(int slot) {
    static Set<Integer> seen = new HashSet<>();
    static ConnectionsManager getInstance(int i) { return new ConnectionsManager(i); }
    void checkConnection() { seen.add(slot); }
}
class FileLoader {
    static FileLoader getInstance(int i) { return new FileLoader(); }
    void onNetworkChanged(boolean slow) {}
}
class AndroidUtilities { static void cancelRunOnUIThread(Runnable r) {} }
class NotificationCenter {
    static int didUpdateConnectionState, newSuggestionsAvailable;
    void addWeakObserver(Object o, int id) {}
    void removeObserver(Object o, int id) {}
}
class BaseFragment {
    int currentAccount = UserConfig.selectedAccount;
    void onResume() {}
    boolean onFragmentCreate() { return true; }
    void onFragmentDestroy() {}
    NotificationCenter getNotificationCenter() { return new NotificationCenter(); }
}
class ApplicationLoader {
    static int attached;
    static void attachAccount(int slot) {
        assert UserConfig.getInstance(slot).hasLoginScreen();
        assert AccountRoute.started == slot && AccountRoute.loginReady(slot);
        attached++;
    }
}
class AccountRoute {
    static int pending = -1, started = -1, cancels;
    static boolean ready = true, adding;
    static int resumeSlot() { return pending; }
    static boolean hasLogin(int slot) { return slot == pending; }
    static boolean isAddingLogin(int slot) { return hasLogin(slot) && adding; }
    static boolean canAutoStart(int slot) {
        return UserConfig.getInstance(slot).isClientActivated() || (ready && (!isAddingLogin(slot) || started == slot));
    }
    // 此探针不存过期标记。跨入口重开由真实宿主的 LoginRecoveryTest 覆盖。
    static boolean loginEntry(int slot, boolean extra) { return extra; }
    static boolean beginLogin(int slot, boolean extra) {
        started = slot;
        adding = extra;
        if (ready) pending = slot;
        return ready;
    }
    static boolean loginReady(int slot) { return ready; }
    static boolean loginStorageReady() { return true; }
    static String token = "a".repeat(32);
    static String loginToken(int slot) { return token; }
    static void cancel(int slot) { assert slot >= 0; cancels++; }
    static void abandonLogin(int slot) {
        assert pending == slot;
        AccountProxyActivity.cancelProfile(slot);
        pending = -1;
        cancels++;
    }
}
class LoginActivity extends BaseFragment {
    static class Widget {
        void onDestroyActivity() {}
        void dismiss() {}
    }
    Widget[] views = {new Widget()};
    Widget cancelDeleteProgressDialog;
    Runnable[] editDoneCallback = {};
    int loginStopRevision, activityMode;
    static final int MODE_LOGIN = 0;
    boolean newAccount;
    boolean loginPairBlocked;
    String loginSessionToken;
    static boolean paired = true;
    static boolean loginProgressMatches(boolean adding, int slot) { return paired; }
    int restarts;
    boolean isFinished, duplicateLogin, settings;
    void restartLoginAfterEnvironmentChange() {
        assert settings && restarts == 0 : "标识未改变或重复重启";
        assert ApplicationLoader.attached == 0 : "应先废弃旧步骤再接入";
        restarts++;
        currentViewNum = VIEW_PHONE_INPUT;
    }
    void clearLoginPrompt() {}
    void releaseLoginVerification() {}
    int currentViewNum, VIEW_PHONE_INPUT;
    boolean expired, returned;
    static class Bundle {}
    String loginParamsKey(int page) { return expired ? "code" : null; }
    Bundle activeLoginParams() { return new Bundle(); }
    long loginMillis(Bundle params, String key) { return 1; }
    boolean expiredLoginCode(long sent) { return expired; }
    void expireLoginEnvironment() {
        assert ApplicationLoader.attached == 0 : "先接入网络，后判断过期";
        AccountRoute.ready = false;
    }
    void returnToAddAccount() { returned = true; }
    void setPage(int page, boolean animated, Bundle params, boolean back) {}
    void saveSelfArgs(Bundle bundle) {}
    void startLoginOptions() {}
    @LOGIN@
    public void onResume() { @RESUME@ }
    static boolean isAccountPending(int slot) { return false; }
    static boolean dispatched(int slot) {
        ConnectionsManager.seen.clear();
        boolean isSlow = false;
        @NETWORK@
        assert ConnectionsManager.seen.contains(0) == UserConfig.isAccountSlotInUse(0);
        assert ConnectionsManager.seen.contains(7) == UserConfig.isAccountSlotInUse(7);
        assert !ConnectionsManager.seen.contains(48);
        return ConnectionsManager.seen.contains(slot);
    }
    public static void main(String[] args) {
        if (args[0].equals("expiredInSettings") || args[0].equals("replacedInSettings")
                || args[0].equals("directChangeWithOldProgress")) {
            boolean expired = args[0].equals("expiredInSettings");
            boolean stale = args[0].equals("directChangeWithOldProgress");
            UserConfig.selectedAccount = 8;
            AccountRoute.ready = false;
            AccountRoute.pending = 8;
            LoginActivity login = new LoginActivity();
            assert login.onFragmentCreate();
            login.currentViewNum = 1;
            login.settings = true;
            login.onResume();
            assert login.restarts == 0 && login.currentViewNum == 1 && ApplicationLoader.attached == 0;
            assert "a".repeat(32).equals(login.loginSessionToken);
            AccountRoute.token = expired ? null : "d".repeat(32);
            AccountRoute.pending = expired ? -1 : 8;
            AccountRoute.ready = !expired;
            paired = !stale;
            login.onResume();
            if (stale) {
                assert login.restarts == 1 && login.currentViewNum == 0 : "直接换串仍保留旧页";
                assert login.loginPairBlocked && ApplicationLoader.attached == 0 : "残留旧进度时提前接入";
                assert AccountRoute.token.equals(login.loginSessionToken);
                login.onResume();
                assert login.restarts == 1 && login.loginPairBlocked && ApplicationLoader.attached == 0;
                paired = true;
                login.onResume();
                assert !login.loginPairBlocked && ApplicationLoader.attached == 1;
            }
            login.onResume();
            assert login.restarts == 1 && login.currentViewNum == 0;
            assert ApplicationLoader.attached == (expired ? 0 : 1);
            login.onFragmentDestroy();
            assert AccountRoute.cancels == 0;
            return;
        }
        if (args[0].equals("restart")) {
            UserConfig.selectedAccount = 49;
            assert dispatched(49) : "selected login slot missed on restart";
            return;
        }
        for (int i = 0; i < 8; i++) UserConfig.getInstance(i).active = true;
        if (args[0].equals("firstMismatch") || args[0].equals("additionMismatch")) {
            UserConfig.selectedAccount = 8;
            paired = false;
            LoginActivity login = args[0].equals("firstMismatch") ? new LoginActivity() : new LoginActivity(9);
            assert login.onFragmentCreate();
            assert ApplicationLoader.attached == 0 : "进度配对失败仍在创建时接入";
            assert login.loginSlot.hasLoginScreen();
            login.onResume();
            assert ApplicationLoader.attached == 0 : "进度配对失败仍在前台接入";
            login.onFragmentDestroy();
            assert AccountRoute.cancels == 0;
            return;
        }
        if (args[0].equals("sparse")) {
            AccountRoute.adding = true;
            AccountRoute.pending = 2147483646;
            assert UserConfig.nextLoginAccount(true) == 8;
            assert UserConfig.MAX_ACCOUNT_COUNT == 50 : "孤立登录元数据扩大了上界";
            AccountRoute.pending = 200;
            assert UserConfig.nextLoginAccount(false) == 200;
            assert UserConfig.MAX_ACCOUNT_COUNT == 201;
            return;
        }
        if (args[0].equals("resume")) {
            AccountRoute.pending = 49;
            AccountRoute.adding = true;
            assert !dispatched(49) : "未点击添加就提前启用未完成槽位";
            assert UserConfig.nextLoginAccount(true) == 49 : "未优先恢复原添加槽";
            assert UserConfig.nextLoginAccount(false) == 49;
            UserConfig.getInstance(49).retainLoginSlot();
            assert UserConfig.nextLoginAccount(true) == 8 : "重复打开同一槽";
            UserConfig.getInstance(49).releaseLoginSlot();
            UserConfig.getInstance(49).active = true;
            assert UserConfig.nextLoginAccount(false) == 8 : "覆盖已登录槽";
            return;
        }
        if (args[0].equals("reserved")) {
            AccountRoute.pending = 8;
            assert UserConfig.nextLoginAccount(false) == 9 : "把首登中的原槽当成新的添加槽";
            return;
        }
        if (args[0].equals("welcome")) {
            UserConfig.selectedAccount = 8;
            LoginActivity welcome = new LoginActivity();
            assert welcome.onFragmentCreate();
            assert AccountRoute.started == 8 && !AccountRoute.adding : "欢迎页未在原槽恢复线路";
            welcome.onResume();
            assert ApplicationLoader.attached == 1;
            welcome.onFragmentDestroy();
            assert AccountRoute.cancels == 0 && AccountRoute.pending == 8;
            return;
        }
        int id = UserConfig.nextLoginAccount(true);
        assert id == 8;
        LoginActivity first = new LoginActivity(id);
        if (args[0].equals("rejected")) {
            assert !dispatched(id) && AccountRoute.started == -1 : "rejected navigation kept slot live";
            return;
        }
        if (args[0].equals("wait") || args[0].equals("expired")) AccountRoute.ready = false;
        assert first.onFragmentCreate();
        if (args[0].equals("wait") || args[0].equals("expired")) {
            assert !dispatched(id) : "等待恢复时提前分发网络事件";
        } else assert dispatched(id);
        if (args[0].equals("expired")) {
            first.expired = true;
            AccountRoute.ready = true;
            AccountRoute.pending = id;
            first.onResume();
            assert first.returned && ApplicationLoader.attached == 0;
            first.onFragmentDestroy();
            return;
        }
        first.onResume();
        if (args[0].equals("wait")) {
            assert ApplicationLoader.attached == 0;
            AccountRoute.ready = true;
            AccountRoute.pending = id;
            first.onResume();
            assert dispatched(id) && ApplicationLoader.attached == 1 : "环境恢复后未分发或补接";
        }
        first.onResume();
        assert ApplicationLoader.attached == 1 : "重复接线或漏接";
        if (args[0].equals("destroy") || args[0].equals("wait")) {
            first.onFragmentDestroy();
            assert !first.loginAttached;
            assert AccountRoute.cancels == 0 && AccountProxyActivity.clears == 0 : "系统销毁误清登录环境";
            assert AccountRoute.started == id && AccountRoute.adding;
            assert !dispatched(id);
            if (AccountRoute.ready) assert AccountRoute.pending == id;
            return;
        }
        if (args[0].equals("overlap")) {
            LoginActivity second = new LoginActivity(id);
            assert second.onFragmentCreate();
            first.onFragmentDestroy();
            assert dispatched(id) : "second page still needs the slot";
            assert AccountProxyActivity.clears == 0;
            AccountRoute.abandonLogin(id);
            second.onFragmentDestroy();
        } else if (args[0].equals("signedIn")) {
            UserConfig.getInstance(id).active = true;
            first.newAccount = false;
            first.onFragmentDestroy();
            assert dispatched(id) : "signed in slot stopped";
            UserConfig.getInstance(id).active = false;
        } else {
            AccountRoute.abandonLogin(id);
            first.onFragmentDestroy();
        }
        assert !dispatched(id) : "stale slot still receives network events";
        assert AccountProxyActivity.clears == (args[0].equals("signedIn") ? 0 : 1);
    }
}
"""
