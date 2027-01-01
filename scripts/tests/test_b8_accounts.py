# SPDX-License-Identifier: GPL-2.0-or-later
"""重放固定宿主补丁。只执行真实槽分配、启动循环、通知隔离和原生单例代码，账号均为合成数据。"""
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest


def block(source, start, indent="    "):
    begin = source.index(start)
    return source[begin:source.index("\n" + indent + "}", begin) + len(indent) + 2]


class AccountTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        if "b8-accounts" not in layers["CORE"]:
            layers["CORE"] += ("b8-accounts",)
        cls.jdk = tools["jdk_bin"]()
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        classes = ("messenger/UserConfig", "messenger/ApplicationLoader", "messenger/NotificationsController",
                   "messenger/MessagesStorage", "messenger/FilePathDatabase", "tgnet/ConnectionsManager",
                   "ui/MainTabsActivity", "ui/LogoutActivity", "ui/ProfileActivity", "ui/UserInfoActivity",
                   "ui/LoginActivity", "ui/NotificationPermissionDialog", "messenger/WearReplyReceiver")
        cls.sources = tools["patched_sources"](
            *(prefix + c + ".java" for c in classes),
            "TMessagesProj/jni/tgnet/Defines.h", "TMessagesProj/jni/tgnet/ConnectionsManager.cpp",
            "TMessagesProj/jni/TgNetWrapper.cpp")
        cls.tmp = tempfile.TemporaryDirectory(prefix="illgram-accounts-")
        cls.addClassCleanup(cls.tmp.cleanup)
        cls.root = Path(cls.tmp.name)

    def test_limits_login_restore_and_notification_isolation(self):
        config, app, notifications = self.sources[:3]
        limits = re.findall(r"public final static int MAX_ACCOUNT_\w+ = \d+;", config)
        self.assertIn("public static volatile int MAX_ACCOUNT_COUNT = 1;", config)
        limits += ["static int MAX_ACCOUNT_COUNT = 1;", block(config, "public static synchronized void includeSlot(")]
        methods = [block(config, "public static " + declaration) for declaration in (
            "int getActivatedAccountsCount(", "int getMaxAccountCount(", "boolean canAddAccount(", "boolean canResumeLogin(",
            "boolean isAccountSlotInUse(", "int nextLoginAccount(", "boolean isValidAccount(",
            "ArrayList<Long> getLoggedInAccountIds(")]
        methods += [block(config, "public synchronized void " + name + "(")
                    for name in ("retainLoginSlot", "releaseLoginSlot")]
        from test_scale_startup import startup_parts
        actions, scheduler = startup_parts(app)
        self.assertIn("startAccountNow(UserConfig.selectedAccount)", actions)
        source = JAVA.replace("@LIMITS@", "\n".join(limits)).replace("@METHODS@", "\n".join(methods))
        tags = notifications[notifications.index("private String accountNotificationTag("):
                             notifications.index("private int notificationId;")]
        receiver = self.sources[12]
        guard = receiver[receiver.index("if (dialogId == 0"):receiver.index("AccountInstance accountInstance =")]
        source = source.replace("@START@", actions).replace("@SCHEDULER@", scheduler).replace("@TAGS@", tags)
        source = source.replace("@GUARD@", guard.replace("NotificationsController.", "Accounts."))
        java = self.root / "Accounts.java"
        java.write_text(source, encoding="utf-8")
        subprocess.run([self.jdk / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-sourcepath", Path(__file__).resolve().parents[2] / "core/src",
                        "-cp", self.root, "-d", self.root, java], check=True, timeout=30)
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "org.telegram.ui.Accounts"],
                       check=True, timeout=10)

    def test_clear_legacy_message_notifications_once(self):
        app = self.sources[1]
        # An upgrade broadcast can start the app without any account or pending reminder.
        startup = block(app, "public void onCreate(")
        self.assertIn("Utilities.globalQueue.postRunnable(ApplicationLoader::clearLegacyMessageNotifications);",
                      startup)
        method = block(app, "private static void clearLegacyMessageNotifications(")
        java = self.root / "Upgrade.java"
        java.write_text(UPGRADE.replace("@CLEANUP@", method.replace("android.app.", "")
                                     .replace("android.service.notification.", "")), encoding="utf-8")
        subprocess.run([self.jdk / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-cp", self.root, "-d", self.root, java], check=True, timeout=30)
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "Upgrade"],
                       check=True, timeout=10)

    def test_all_login_paths_and_slot_ten_click(self):
        tabs, logout, profile, info, login = self.sources[6:11]
        opening = r"UserConfig\.nextLoginAccount\(true\);\s*if \(availableAccount >= 0\) \{\s*"
        direct = r"presentFragment\(AccountProxyActivity\.addAccount\(availableAccount\)\);\s*\}"
        # 编辑资料入口只在成功打开未完成的登录时提示，打开的仍须是同一个添加账号页面。
        resume = (r"org\.telegram\.ui\.ActionBar\.BaseFragment next = AccountProxyActivity\.addAccount\(availableAccount\);\s*"
                  r"if \(presentFragment\(next\) && next instanceof LoginActivity\) \{\s*"
                  r"android\.widget\.Toast\.makeText\([^;]*正在继续上次没完成的添加[^;]*\.show\(\);\s*\}\s*\}")
        for source, action in ((tabs, direct), (logout, direct), (info, resume)):
            self.assertIn("UserConfig.canAddAccount()", source)
            self.assertEqual(1, len(re.findall(opening + action, source)))
            self.assertEqual(1, source.count("AccountProxyActivity.addAccount("))
            self.assertNotIn("freeAccounts -=", source)
        self.assertIn("UserConfig.nextLoginAccount(false)", profile)
        self.assertIn("f.presentFragment(AccountProxyActivity.addAccount(freeAccount))", profile)
        self.assertIn("!item.instanceOf(SettingsActivity.AccountCell.Factory.class) && item.id == BUTTON_ADD_ACCOUNT", info)
        self.assertIn("switchToAccount(account, true)", info)
        self.assertGreaterEqual(login.count("a < UserConfig.MAX_ACCOUNT_COUNT"), 2)

    def test_storage_and_startup(self):
        config, app, notifications, storage, files, net = self.sources[:6]
        self.assertIn('getSharedPreferences("userconfing",', config)
        self.assertIn('getSharedPreferences("userconfig" + currentAccount,', config)
        self.assertIn('selectedAccount = preferences.getInt("selectedAccount", 0)', config)
        for source in (storage, files):
            self.assertIn('"account" + currentAccount + "/"', source)
        self.assertIn('"account" + instance', net)
        for source in (config, storage, notifications, net):
            self.assertNotIn("[UserConfig.MAX_ACCOUNT_COUNT]", source)
            self.assertIn("AccountSlots<", source)
        self.assertEqual(4, net.count("if (!UserConfig.isAccountSlotInUse(a)) continue;"))
        self.assertIn("if (isAccountPending(a)) continue;\n"
                      "                        if (!UserConfig.isAccountSlotInUse(a)) continue;\n"
                      "                        if (!org.telegram.tgnet.AccountRoute.canAutoStart(a)) continue;\n"
                      "                        ConnectionsManager.getInstance(a).checkConnection();", app)
        self.assertIn("UserConfig.isAccountSlotInUse(a)", self.sources[11])
        self.assertIn("notificationManager.notify(accountNotificationTag(false), id,", notifications)
        self.assertIn("notificationManager.cancel(accountNotificationTag(false), id)", notifications)
        self.assertIn("notificationManager.cancel(accountNotificationTag(true), notificationId)", notifications)
        self.assertIn("accountAction(replyIntent, false)", notifications)
        self.assertIn("accountAction(msgHeardIntent, false)", notifications)

    def test_jni_rejects_invalid_slot_before_side_effects(self):
        _, cm, wrap = self.sources[-3:]
        wrappers = list(re.finditer(r'^(void|jlong|jint) (\w+)\(JNIEnv \*env, jclass c, +jint instanceNum\b([^\n]*)\{\n', wrap, re.M))
        registered = set(re.findall(r'\{"native_\w+", "\(I[^"]*", \(void \*\) (\w+)\}', wrap.split('ConnectionsManagerMethods[] = {')[1]))
        assert len(wrappers) == 40 and len(registered) == 39
        assert 'startNetwork' in registered
        assert 'setPrivateProfile' in registered
        assert set(m[2] for m in wrappers) == registered | {'setUserPremium'}
        manager = cm[cm.index('ConnectionsManager& ConnectionsManager::getInstance('):cm.index('int ConnectionsManager::callEvents')]
        binding = wrap[wrap.index('auto &manager = ConnectionsManager::getInstance(instanceNum);'):wrap.index('manager.init(')]
        assert 'getInstance(' not in wrap.split('void setJava(')[1].split('\n}')[0]
        thread = block(cm, 'void *ConnectionsManager::ThreadProc(', '')
        assert 'networkManager->delegate->' not in thread
        assert thread.index('AttachCurrentThread(&jniEnv[') < thread.index('networkManager->select()')
        assert 'delete delegate' not in cm
        header = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))["patched_sources"](
            "TMessagesProj/jni/tgnet/ConnectionsManager.h")[0]
        tools_header = header[header.index("template<typename T> class AccountTable"):header.index("extern AccountTable<")]
        src = r'''
#include <array>
#include <atomic>
#include <cassert>
#include <climits>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <thread>
#include <utility>
using jint = int32_t; using jlong = int64_t; using jbyte = signed char;
using jboolean = unsigned char; using jclass = void*; using jobject = void*; using jstring = void*;
#include <mutex>
#include <map>
''' + tools_header + r'''
struct JNIEnv {
    int exceptions = 0, refs = 0;
    jclass FindClass(const char *s) {
        assert(!strcmp(s,"java/lang/IllegalArgumentException")); ++refs; return this;
    }
    void ThrowNew(jclass c, const char *msg) { assert(c == this && msg); ++exceptions; }
    void DeleteLocalRef(jclass c) { assert(c == this); --refs; }
};
struct Delegate {};
std::atomic_int created[200]{};
struct ConnectionsManager {
    int id; Delegate *delegate = nullptr;
    explicit ConnectionsManager(int slot): id(slot) { ++created[id]; }
    static ConnectionsManager &getInstance(int32_t);
    void setDelegate(Delegate *d) { assert(!delegate); delegate = d; }
};
''' + manager + 'void bindSlot(int instanceNum) {\n' + binding + '}\n'
        helper = re.search(r'static bool checkAccountSlot\(.*?\n\}', wrap, re.S)
        src += (helper[0] if helper else '') + '\nint touched = 0;\n'
        calls = ''
        for m in wrappers:
            # Keep the actual entry sequence. Replace the resource-using body with a tripwire.
            first = wrap[m.end():].splitlines()[0]
            src += m[0] + (first if 'checkAccountSlot(' in first else '') + '\n++touched;'
            src += (' return 1;' if m[1] != 'void' else '') + '}\n'
            calls += m[2] + '(&env, nullptr, slot' + ', {}' * m[3].count(',') + ');\n'
        src += r'''
int main() {
    for (int slot : {INT_MIN, -1, 50, 51, 199, INT_MAX-1, INT_MAX, 0, 7, 8, 49}) {
        JNIEnv env;
        touched = 0;
''' + calls + r'''
        bool ok = slot >= 0 && slot < INT_MAX;
        if (touched != (ok ? 40 : 0) || env.exceptions != (ok ? 0 : 40) || env.refs)
            return 10;
    }
    std::thread workers[8];
    for (auto &worker : workers)
        worker = std::thread([] {
            for (int a=0; a<200; ++a)
                assert(ConnectionsManager::getInstance(a).id == a);
        });
    for (auto &worker : workers) worker.join();
    for (int a=0; a<200; ++a) {
        assert(created[a] == 1 && !ConnectionsManager::getInstance(a).delegate);
        bindSlot(a);
        auto *delegate = ConnectionsManager::getInstance(a).delegate;
        assert(delegate);
        for (int b=0; b<a; ++b) assert(delegate != ConnectionsManager::getInstance(b).delegate);
    }
}
'''
        exe = self.root / "jni"
        subprocess.run(["c++", "-std=c++17", "-pthread", "-x", "c++", "-", "-o", str(exe)],
                       text=True, input=src, check=True, timeout=30)
        subprocess.run([exe], check=True, timeout=10)

    def test_native_slots_are_lazy_thread_safe_and_never_aliased(self):
        defines, native, wrapper = self.sources[-3:]
        self.assertNotIn("#define MAX_ACCOUNT_COUNT", defines)
        capacity = "#include <map>\n#include <mutex>"
        begin = native.find("template <size_t Slot>")
        if begin < 0:
            begin = native.index("ConnectionsManager& ConnectionsManager::getInstance(")
        dispatch = native[begin:native.index("int ConnectionsManager::callEvents", begin)]
        src = self.root / "slots.cpp"
        src.write_text(CPP.replace("@LIMIT@", capacity).replace("@DISPATCH@", dispatch), encoding="utf-8")
        exe = self.root / "slots"
        subprocess.run(["c++", "-std=c++17", "-pthread", str(src), "-o", str(exe)], check=True, timeout=30)
        for parameters, expected in (([], 0), (["-1"], 91), (["2147483647"], 91)):
            self.assertEqual(expected, subprocess.run([exe, *parameters], timeout=10).returncode)
        self.assertNotIn("getInstance(", block(wrapper, "void setJava(", ""))
        self.assertLess(wrapper.index("manager.setDelegate(&delegates[instanceNum])"), wrapper.index("manager.init("))
        self.assertIn("AccountTable<JNIEnv *> &jniEnv = *new AccountTable<JNIEnv *>()", native)


JAVA = r"""
package org.telegram.ui;
import java.io.File;
import java.util.*;
class IllgramFeatures {
    static boolean enabled;
    public static boolean on(String key) { assert key.equals("moreaccounts"); return enabled; }
}
class TLRPC { static class User { long id; User(long id) { this.id = id; } } }
class AccountInstance {
    static UserConfig getInstance(int i) { return UserConfig.getInstance(i); }
}
class AccountRoute {
    static int resumeSlot() { return -1; }
    static boolean hasLogin(int slot) { return false; }
    static boolean isAddingLogin(int slot) { return false; }
    static boolean canAutoStart(int slot) { return UserConfig.isAccountSlotInUse(slot); }
    static boolean prepareAutoStart(int slot) { return canAutoStart(slot); }
}
class AccountProxyActivity {
    static void cancelProfile(int slot) { assert !UserConfig.getInstance(slot).isClientActivated(); }
}
class UserConfig {
    @LIMITS@
    static boolean isDeferredSlot(int slot) { return false; }
    static void deferSlot(int slot) { throw new AssertionError("正常账号不应延迟恢复"); }
    static UserConfig allocatedConfig(int slot) { return slots[slot]; }
    boolean hasLoginScreen() { return loginScreenCount > 0; }
    static int selectedAccount;
    static UserConfig[] slots = new UserConfig[201];
    static final Map<Integer, Long> saved = new HashMap<>();
    private final int slot, currentAccount;
    private int loginScreenCount;
    private TLRPC.User user;
    UserConfig(int slot) { this.slot = currentAccount = slot; }
    static UserConfig getInstance(int i) {
        if (slots[i] == null) slots[i] = new UserConfig(i);
        return slots[i];
    }
    void loadConfig() { if (saved.containsKey(slot)) user = new TLRPC.User(saved.get(slot)); }
    UserConfig getUserConfig() { return this; }
    TLRPC.User getCurrentUser() { return user; }
    long getClientUserId() { return user == null ? 0 : user.id; }
    boolean isClientActivated() { return user != null; }
    @METHODS@
}
class Intent {
    String category;
    Intent addCategory(String name) { category = name; return this; }
    boolean hasCategory(String name) { return name.equals(category); }
}
class Accounts {
    static java.io.File getFilesDirFixed() { throw new AssertionError("正常账号不应检查高位目录"); }
    int currentAccount;
    @TAGS@
    static int accepted;
    static void receive(Intent intent, int currentAccount) {
        long dialogId = -12345;
        int maxId = 42;
        @GUARD@
        accepted++;
    }
    static final Set<Integer> open = new HashSet<>();
    static final Set<Integer> contacts = new HashSet<>();
    static final ArrayDeque<Runnable> ticks = new ArrayDeque<>();
    static class AndroidUtilities {
        static void runOnUIThread(Runnable task) { task.run(); }
        static void runOnUIThread(Runnable task, long delay) { assert delay > 0; ticks.add(task); }
    }
    static class MgFolderSync {
        static void attachAccount(int slot) { assert contacts.contains(slot); }
    }
    static class MediaController {
        static MediaController getInstance() { return new MediaController(); }
        void attachAccount(int slot) { assert contacts.contains(slot); }
    }
    static void bindAccount(int slot) { assert UserConfig.isAccountSlotInUse(slot); }
    @SCHEDULER@
    static class SharedConfig { static String pushStringStatus; }
    static class MessagesController {
        static MessagesController getInstance(int i) { open.add(i); return new MessagesController(); }
        void putUser(TLRPC.User user, boolean flag) {}
    }
    static class ConnectionsManager {
        static ConnectionsManager getInstance(int i) { assert open.contains(i); return new ConnectionsManager(); }
        int getCurrentTime() { return 0; }
    }
    static class ContactsController {
        static ContactsController getInstance(int i) { contacts.add(i); return new ContactsController(); }
        void checkAppAccount() {}
    }
    static class DownloadController { static void getInstance(int i) { assert contacts.contains(i); } }
    static class SendMessagesHelper {
        static SendMessagesHelper getInstance(int i) { assert UserConfig.isValidAccount(i); return new SendMessagesHelper(); }
        void checkUnsentMessages() {}
    }
    static class FeedReports { static void resume(int i) { assert UserConfig.isValidAccount(i); } }
    static void restart() {
        Arrays.fill(UserConfig.slots, null);
        open.clear(); contacts.clear();
        TreeSet<Integer> savedSlots = new TreeSet<>(UserConfig.saved.keySet());
        savedSlots.add(UserConfig.selectedAccount);
        UserConfig.MAX_ACCOUNT_COUNT = savedSlots.last() + 1;
        @START@
        assert open.equals(Set.of(UserConfig.selectedAccount)) && contacts.equals(open);
        while (!ticks.isEmpty()) {
            int size = open.size();
            ticks.remove().run();
            assert open.size() == size + 1;
        }
        assert open.equals(savedSlots);
        assert open.equals(contacts);
    }
    public static void main(String[] args) {
        restart();
        assert open.equals(Set.of(0));
        assert UserConfig.nextLoginAccount(true) == 7;
        assert UserConfig.nextLoginAccount(false) == 0;
        for (int i = 0; i < 8; i++) UserConfig.saved.put(i, 1000L + i);
        restart();
        assert UserConfig.getMaxAccountCount() == Integer.MAX_VALUE;
        assert UserConfig.canAddAccount() && UserConfig.nextLoginAccount(false) == 8;
        IllgramFeatures.enabled = true;
        restart();
        assert open.size() == 8;
        assert UserConfig.getMaxAccountCount() == Integer.MAX_VALUE;
        for (int i = 8; i < 50; i++) {
            assert UserConfig.canAddAccount() && UserConfig.nextLoginAccount(i % 2 == 0) == i;
            assert !UserConfig.isAccountSlotInUse(i);
            UserConfig.getInstance(i).retainLoginSlot();
            assert UserConfig.isAccountSlotInUse(i);
            UserConfig.saved.put(i, 1000L + i);
            UserConfig.getInstance(i).loadConfig();
            UserConfig.getInstance(i).releaseLoginSlot();
            assert UserConfig.isAccountSlotInUse(i);
        }
        // Same group ID in every slot. FLAG_UPDATE_CURRENT replaces extras for matching identities.
        Accounts probe = new Accounts();
        Map<String, Integer> dialogs = new HashMap<>(), replies = new HashMap<>();
        Set<String> actions = new HashSet<>();
        int group = -12345;
        receive(new Intent(), 7);
        assert accepted == 0 : "a pre-upgrade reply with no account category was accepted";
        for (int i = 0; i < 50; i++) {
            probe.currentAccount = i;
            Intent reply = probe.accountAction(new Intent(), false);
            receive(reply, i);
            assert accepted == i + 1 : "valid reply rejected for slot " + i;
            receive(reply, (i + 1) % 50);
            assert accepted == i + 1 : "mismatched account accepted for slot " + i;
            dialogs.put(probe.accountNotificationTag(false) + ":" + group, i);
            replies.put(probe.accountAction(new Intent(), false).category + ":" + group, i);
        }
        assert dialogs.size() == 50 && replies.size() == 50 :
            "50 slots produced " + dialogs.size() + " notifications and " + replies.size() + " reply targets";
        for (int i = 0; i < 50; i++) {
            probe.currentAccount = i;
            for (boolean summary : new boolean[]{true, false}) {
                String category = probe.accountAction(new Intent(), summary).category;
                assert category != null && category.equals(probe.accountNotificationTag(summary));
                assert actions.add(category);
            }
            assert dialogs.remove(probe.accountNotificationTag(false) + ":" + group) == i;
            assert replies.get(probe.accountAction(new Intent(), false).category + ":" + group) == i;
        }
        assert UserConfig.canAddAccount() && UserConfig.nextLoginAccount(true) == 50;
        for (int slot = 50; slot < 200; slot++) {
            assert UserConfig.nextLoginAccount(false) == slot;
            UserConfig.saved.put(slot, 1000L + slot);
            UserConfig.getInstance(slot).loadConfig();
        }
        restart();
        assert open.size() == 200 && UserConfig.nextLoginAccount(true) == 200;
        UserConfig.saved.keySet().removeIf(i -> i >= 50);
        IllgramFeatures.enabled = false;
        restart();
        assert open.size() == 50 && UserConfig.getActivatedAccountsCount() == 50;
        for (int i = 0; i < 50; i++) assert UserConfig.getLoggedInAccountIds().get(i) == 1000L + i;
        assert !UserConfig.isValidAccount(-1) && !UserConfig.isValidAccount(50);
        assert !UserConfig.isAccountSlotInUse(-1) && !UserConfig.isAccountSlotInUse(50);
        UserConfig.saved.remove(1);
        restart();
        assert UserConfig.nextLoginAccount(true) == 1;
        IllgramFeatures.enabled = true;
        assert UserConfig.nextLoginAccount(true) == 1;
        IllgramFeatures.enabled = false;
        UserConfig.saved.keySet().removeIf(i -> i != 49 && i != 32 && i != 31 && i != 7);
        restart();
        assert open.size() == 5 && open.containsAll(List.of(7, 31, 32, 49)) && !open.contains(8);
        assert UserConfig.nextLoginAccount(true) == 6;
    }
}
"""

UPGRADE = r"""
import java.util.*;
class Upgrade {
    record Notification(String category) { static final String CATEGORY_MESSAGE = "msg"; }
    record StatusBarNotification(String getTag, int getId, Notification getNotification) {}
    static class NotificationManager {
        int scans;
        boolean fail = true;
        List<StatusBarNotification> active = new ArrayList<>();
        StatusBarNotification[] getActiveNotifications() {
            scans++;
            return active.toArray(new StatusBarNotification[0]);
        }
        void cancel(int id) {
            if (fail) throw new SecurityException();
            active.removeIf(item -> item.getTag() == null && item.getId() == id);
        }
    }
    static class SharedPreferences {
        Map<String, Boolean> values = new HashMap<>();
        boolean getBoolean(String key, boolean fallback) { return values.getOrDefault(key, fallback); }
        SharedPreferences edit() { return this; }
        SharedPreferences putBoolean(String key, boolean value) { values.put(key, value); return this; }
        void apply() {}
    }
    static class Context {
        static final int MODE_PRIVATE = 0;
        NotificationManager manager = new NotificationManager();
        SharedPreferences prefs = new SharedPreferences();
        NotificationManager getSystemService(Class<NotificationManager> service) { return manager; }
        SharedPreferences getSharedPreferences(String name, int mode) { return prefs; }
    }
    static class FileLog { static int errors; static void e(Throwable t) { errors++; } }
    static Context applicationContext = new Context();
    @CLEANUP@
    public static void main(String[] args) {
        NotificationManager manager = applicationContext.manager;
        Notification msg = new Notification("msg");
        StatusBarNotification tagged = new StatusBarNotification("illgram.dialog.8", -12345, msg);
        StatusBarNotification reminder = new StatusBarNotification(null, 300, new Notification("reminder"));
        StatusBarNotification service = new StatusBarNotification(null, 301, new Notification(null));
        manager.active.addAll(List.of(new StatusBarNotification(null, -12345, msg),
            new StatusBarNotification(null, 1, msg), tagged, reminder, service));
        clearLegacyMessageNotifications();
        assert FileLog.errors == 1 && manager.active.size() == 5;
        manager.fail = false;
        clearLegacyMessageNotifications();
        assert manager.active.equals(List.of(tagged, reminder, service));
        clearLegacyMessageNotifications();
        assert manager.scans == 2;
    }
}
"""

CPP = r"""
#include <array>
#include <atomic>
#include <csignal>
#include <cstdlib>
#include <cstdint>
#include <thread>
#include <utility>
@LIMIT@
static std::atomic<int> built(0);
struct ConnectionsManager {
    int slot;
    explicit ConnectionsManager(int slot) : slot(slot) { built.fetch_add(1); }
    static ConnectionsManager &getInstance(int32_t);
};
@DISPATCH@
int main(int argc, char **argv) {
    if (argc == 2) {
        std::signal(SIGABRT, [](int) { std::_Exit(91); });
        ConnectionsManager::getInstance(std::atoi(argv[1]));
        return 1;
    }
    std::thread workers[8];
    for (auto &w : workers) w = std::thread([] { ConnectionsManager::getInstance(199); });
    for (auto &w : workers) w.join();
    if (built != 1) return 2;
    for (int i = 0; i < 200; i++) {
        auto &instance = ConnectionsManager::getInstance(i);
        if (instance.slot != i || &instance != &ConnectionsManager::getInstance(i)) return 3;
    }
    return built == 200 ? 0 : 4;
}
"""
