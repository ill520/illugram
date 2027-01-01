# SPDX-License-Identifier: GPL-2.0-or-later
"""合成配置与网络边界，回放真实的启动顺序、账号恢复和网络模式下发。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources
from test_scale_startup import added_source, method, startup_parts


def methods(source, names):
    pattern = r"^    (?:public |private )?static [^\n(]+ (?:" + names + r")\([^\n]*\) \{.*?^    \}"
    return "\n".join(re.findall(pattern, source, flags=re.M | re.S))


class AccountStartup(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        base = "TMessagesProj/src/main/java/org/telegram/"
        app, cfg, shared, login, rotation, cls.image, cls.send, media = patched_sources(*(base + file + ".java" for file in (
            "messenger/ApplicationLoader", "messenger/UserConfig", "messenger/SharedConfig", "ui/LoginActivity",
            "messenger/ProxyRotationController", "messenger/ImageLoader", "messenger/SendMessagesHelper", "messenger/MediaController")))
        cls.jdk = jdk_bin()
        tmp = tempfile.TemporaryDirectory(prefix="account-startup-")
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name)
        table = base + "messenger/AccountSlots.java"
        folders, center = patched_sources("TMessagesProj/src/main/java/it/belloworld/mercurygram/folders/MgFolderSync.java",
                                          base + "messenger/NotificationCenter.java")
        (cls.root / table).parent.mkdir(parents=True)
        (cls.root / table).write_text(added_source(table))
        start = app.index("java.util.TreeSet<Integer> savedSlots =")
        end = app.index("SharedConfig.maybeClearReducedTrackingExhaustedOnUpgrade();", start)
        startup = app[start:end]
        _, scheduler = startup_parts(app)
        if not scheduler:
            media_start = app.index("        MediaController.getInstance();", end)
            startup += app[media_start:app.index("        for (int a : savedSlots)", media_start)]
        early = app[app.index("public void onCreate()"):app.index("private static void clearLegacyMessageNotifications")]
        early = "\n".join(re.findall(r"^ +(?:ProxyRotationController.init|SharedConfig.applyReduceTrackingFingerprintToNative)\(\);", early, re.M))
        login_call = login[login.index("loginSlot.retainLoginSlot();"):login.index("private Space statusBarSpacer")]
        source = PROBE.replace("@STARTUP@", startup).replace("@EARLY@", early).replace("@SCHEDULER@", scheduler)
        source = source.replace("@FOLDER@", methods(folders, "attachAccount"))
        has_observer = "boolean hasObserver(NotificationCenterDelegate observer, int id)"
        source = source.replace("@OBSERVER@", method(center, has_observer) if has_observer in center else "")
        image = method(cls.image, "public void attachAccount(final int currentAccount)")
        if "bindUploadDelegate(" in image:
            image = re.search(r"private final .*? attachedUploads = .*?;", cls.image).group() + "\n" + image
        else:
            image = image[:image.index("FileLoader.getInstance(")] + "bindUploadDelegate(currentAccount); }"
        source = source.replace("@IMAGE@", image)
        retain = login.index("boolean ready = AccountRoute.beginLogin(")
        resume = login.index("if (loginSlot != null && !loginAttached", login.index("public void onResume()"))
        # 第 91 层增加登录进度配对。保留真实的标识校验和刷新，只替换进度存储。
        paired = "private boolean loginPairReady()" in login
        pairing = ("private static String currentLoginToken(", "private boolean loginPairReady(",
                   "private boolean refreshLoginPair(")
        source = source.replace("@PAIRING@", "\n".join(method(login, sig) for sig in pairing) if paired else "")
        source = source.replace("@REFRESH@", 'if (refreshLoginPair()) throw new AssertionError("同一登录期被重置");'
                                if paired else "")
        source = source.replace("@CHECK_PAIR@", str(paired).lower())
        source = source.replace("@CREATE@", login[retain:login.index("\n        }", retain)])
        source = source.replace("@RESUME@", login[resume:login.index("\n        }", resume) + 10])
        source = source.replace("@ROTATE@", methods(rotation, "attachAccount"))
        attach = media.index("public void attachAccount(int a)")
        source = source.replace("@MEDIA@", media[attach:media.index("\n    }", attach) + 6])
        retry = cls.send.index("public void checkUnsentMessages()")
        source = source.replace("@RETRY@", cls.send[retry:cls.send.index("\n    }", retry) + 6])
        source = source.replace("@HOOKS@", methods(app, "canAutoAttach|attachAccount|attachRestoredAccount|bindAccount"))
        # 重放单例在登录页等待恢复时的补接筛选。
        auto = re.search(r"if \((?:ApplicationLoader.canAutoAttach|UserConfig.isAccountSlotInUse)\(a\)\) attachAccount\(a\);", cls.image)
        source = source.replace("@AUTO@", auto.group())
        source = source.replace("@LOGIN@", "\n".join(re.findall(r"ApplicationLoader.attachAccount\(currentAccount\);", login_call)))
        source = source.replace("@SHARED@", methods(shared, "applyReduceTrackingFingerprintToNative|maybeClearReducedTrackingExhaustedOnUpgrade"))
        source = source.replace("@CONFIG@", methods(cfg, "isAccountSlotInUse|allocatedConfigs|allocatedConfig|includeSlot|deferSlot|isDeferredSlot|canResumeLogin"))
        source = source.replace("org.telegram.tgnet.", "").replace("it.belloworld.mercurygram.tor.", "")
        source = source.replace("it.belloworld.mercurygram.folders.", "")
        probe = cls.root / "StartupProbe.java"
        probe.write_text(source, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", cls.root, "-d", cls.root, probe, cls.root / table], check=True, timeout=30)

    def run_case(self, case):
        with tempfile.TemporaryDirectory(prefix="startup-case-") as folder:
            result = subprocess.run([self.jdk / "java", "-ea", "-cp", self.root,
                                     "org.telegram.messenger.StartupProbe", case],
                                    cwd=folder, capture_output=True, text=True, timeout=10)
        self.assertEqual(0, result.returncode, result.stderr)

    def test_restored_file_delegates_before_pending_sends(self):
        signature = ("private void bindUploadDelegate(final int currentAccount)" if "bindUploadDelegate(" in self.image
                     else "public void attachAccount(final int currentAccount)")
        attach = method(self.image, signature)
        self.assertIn("FileLoader.getInstance(currentAccount).setDelegate(", attach)
        for event in ("fileUploaded", "fileUploadFailed"):
            self.assertIn("NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter." + event, attach)
            self.assertIn("getNotificationCenter().addObserver(SendMessagesHelper.this, NotificationCenter." + event + ")", self.send)
        self.run_case("files")

    def test_restored_rotation_and_tracking_on_reused_slot(self):
        self.run_case("tracking")

    def test_interrupted_add_resume_attaches_once(self):
        self.run_case("resume")

    def test_sparse_backup_and_stale_selection(self):
        for case in ("sparse", "selected", "highBackup", "successive"):
            with self.subTest(case=case):
                self.run_case(case)


PROBE = r"""
package org.telegram.messenger;
import java.io.File;
import java.util.*;

class UserConfig {
    static int MAX_ACCOUNT_COUNT = 1, selectedAccount;
    static final int MAX_ACCOUNT_DEFAULT_COUNT = 8;
    static final AccountSlots<UserConfig> Instance = new AccountSlots<>(null);
    static final Set<Integer> deferredSlots = new HashSet<>();
    static final Set<Integer> saved = new TreeSet<>(List.of(0, 7, 49));
    static final Set<Integer> loaded = new TreeSet<>();
    static int selected = 7, creations;
    final int currentAccount;
    int loginScreenCount;
    boolean active, mgReducedTrackingExhausted;
    final UserConfig mg = this;
    UserConfig(int slot) { currentAccount = slot; }
    static UserConfig getInstance(int slot) {
        if (Instance.get(slot) == null) {
            assert ++creations < 32 : "启动为无配置空槽创建了对象";
            Instance.put(slot, new UserConfig(slot));
        }
        return Instance.get(slot);
    }
    void loadConfig() {
        assert loaded.add(currentAccount) : "重复加载配置或备份";
        active = saved.contains(currentAccount);
        if (currentAccount == 0) selectedAccount = selected;
    }
    boolean isClientActivated() { return active; }
    TLRPC.User getCurrentUser() { return active ? new TLRPC.User() : null; }
    boolean isConfigLoaded() { return loaded.contains(currentAccount); }
    boolean hasLoginScreen() { return loginScreenCount > 0; }
    void retainLoginSlot() { loginScreenCount++; }
    void saveConfig(boolean flag) { throw new AssertionError("不应回写配置"); }
    @CONFIG@
}
class AccountRoute {
    static int adding = -1;
    static boolean ready;
    static boolean loginStorageReady() { return true; }
    static String loginToken(int slot) { return slot == adding ? "a".repeat(32) : null; }
    static boolean isAddingLogin(int slot) { return slot == adding; }
    static boolean hasLogin(int slot) { return slot == adding; }
    static boolean canAutoStart(int slot) { return slot != adding || ready; }
    static boolean prepareAutoStart(int slot) { return canAutoStart(slot); }
    static boolean beginLogin(int slot, boolean add) { assert add && slot == adding; return ready; }
    static boolean loginReady(int slot) { return slot == adding && ready; }
}
class SharedPreferences {
    String getString(String key, String fallback) { return fallback; }
    SharedPreferences edit() { return this; }
    SharedPreferences putString(String key, String value) { return this; }
    void apply() {}
}
class Activity { static int MODE_PRIVATE; }
class BuildVars { static String BUILD_VERSION_STRING = "test"; }
class FileLog { static void e(Throwable t) { throw new AssertionError(t); } }
class AndroidUtilities {
    static boolean ui;
    static final ArrayDeque<Runnable> ticks = new ArrayDeque<>();
    static void runOnUIThread(Runnable r, long delay) { assert delay > 0; ticks.add(r); }
    static void runOnUIThread(Runnable r) {
        boolean old = ui;
        ui = true;
        try { r.run(); } finally { ui = old; }
    }
}
class SharedConfig {
    static String pushStringStatus;
    static boolean reduceTrackingFingerprint = true;
    static int earlyLimit;
    static void loadConfig() { earlyLimit = UserConfig.MAX_ACCOUNT_COUNT; }
    @SHARED@
}
class SharedPrefsHelper { static void init(Object context) {} }
class MgTorClient {
    static void migrateLegacyOrbotEntry() {}
    static void preInit() {}
}
class ImageLoader {
    static final ImageLoader instance = new ImageLoader();
    static final Set<Integer> delegates = new TreeSet<>();
    static final Map<Integer, Integer> uploads = new HashMap<>();
    static ImageLoader getInstance() { return instance; }
    static { instance.attachAccount(0); }
    void attachAvailable() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            @AUTO@
        }
    }
    @IMAGE@
    void bindUploadDelegate(int slot) { delegates.add(slot); uploads.merge(slot, 1, Integer::sum); }
}
class ProxyRotationController {
    static final Set<Integer> observers = new TreeSet<>();
    static final NotificationCenterDelegate INSTANCE = new NotificationCenterDelegate() {};
    static void init() { observers.add(0); }
    @ROTATE@
}
interface NotificationCenterDelegate {}
class NotificationCenter {
    final int slot;
    NotificationCenter(int slot) { this.slot = slot; }
    static final Map<Integer,NotificationCenter> centers = new HashMap<>();
    static final Map<List<Object>,Integer> counts = new HashMap<>();
    final Map<Integer,ArrayList<NotificationCenterDelegate>> observers = new HashMap<>(),
            addAfterBroadcast = new HashMap<>(), removeAfterBroadcast = new HashMap<>();
    boolean containsObserver(ArrayList<NotificationCenterDelegate> list, NotificationCenterDelegate observer) {
        return list.contains(observer);
    }
    @OBSERVER@
    static final int didUpdateConnectionState = 1;
    static final int fileLoaded=2, httpFileDidLoad=3, didReceiveNewMessages=4, messagesDeleted=5,
        removeAllMessagesFromDialog=6, musicDidLoad=7, mediaDidLoad=8, musicListLoaded=9;
    static NotificationCenter getInstance(int slot) { return centers.computeIfAbsent(slot, NotificationCenter::new); }
    void addObserver(NotificationCenterDelegate observer, int event) {
        counts.merge(List.of(slot, observer, event), 1, Integer::sum);
        observers.computeIfAbsent(event, key -> new ArrayList<>()).add(observer);
        if (observer == MediaController.instance) {
            assert AndroidUtilities.ui : "文件订阅必须在主线程";
            if (event == fileLoaded) MediaController.observers.add(slot);
            if (event == httpFileDidLoad) MediaController.http.add(slot);
            return;
        }
        assert observer == ProxyRotationController.INSTANCE && event == didUpdateConnectionState;
        ProxyRotationController.observers.add(slot);
    }
}
class MediaController implements NotificationCenterDelegate {
    static final MediaController instance = new MediaController();
    static final Set<Integer> observers = new TreeSet<>(Set.of(0)), http = new TreeSet<>(Set.of(0));
    static MediaController getInstance() { return instance; }
    @MEDIA@
}
class MgFolderSync {
    static final Set<Integer> observers = new TreeSet<>();
    static final Map<Integer, Integer> registrations = new HashMap<>();
    static final AccountSlots<MgFolderSync> instances = new AccountSlots<>(null);
    MgFolderSync(int slot) {
        observers.add(slot);
        registrations.merge(slot, 1, Integer::sum);
    }
    @FOLDER@
}
record ConnectionsManager(int slot) {
    static final Map<Integer,Boolean> modes = new TreeMap<>();
    static ConnectionsManager getInstance(int slot) { return new ConnectionsManager(slot); }
    int getCurrentTime() { return 0; }
    void setReducedTempKeyMode(boolean enabled) { modes.put(slot, enabled); }
    void rotateTempAuthKeys() { assert UserConfig.getInstance(slot).active; }
}
class TLRPC { static class User {} }
class MessagesController {
    static MessagesController getInstance(int slot) { return new MessagesController(); }
    void putUser(TLRPC.User user, boolean fromCache) {}
}
class FeedReports { static void resume(int slot) {} }
class ContactsController {
    static ContactsController getInstance(int i) { return new ContactsController(); }
    void checkAppAccount() {}
}
class DownloadController { static void getInstance(int i) {} }
record SendMessagesHelper(int slot) {
    static final Set<Integer> readyBeforeLoad = new TreeSet<>();
    static SendMessagesHelper getInstance(int slot) { return new SendMessagesHelper(slot); }
    SendMessagesHelper getMessagesStorage() { return this; }
    void getUnsentMessages(int limit) {
        if (ImageLoader.delegates.contains(slot)) readyBeforeLoad.add(slot);
    }
    @RETRY@
}
class ApplicationLoader {
    static ApplicationLoader applicationContext = new ApplicationLoader();
    SharedPreferences getSharedPreferences(String name, int mode) { return new SharedPreferences(); }
    static File getFilesDirFixed() { return new File("."); }
    @HOOKS@
    @SCHEDULER@
    static void boot(String[] files) {
        @EARLY@
        @STARTUP@
        for (int step = 0; !AndroidUtilities.ticks.isEmpty(); step++) {
            assert step < 30 : "不应反复唤醒闲置槽位";
            AndroidUtilities.runOnUIThread(AndroidUtilities.ticks.remove());
        }
    }
    static void login(int currentAccount) { AndroidUtilities.runOnUIThread(() -> { @LOGIN@ }); }
}
class Login {
    final int currentAccount;
    final UserConfig loginSlot;
    boolean newAccount = true, loginAttached;
    boolean loginPairBlocked, isFinished, duplicateLogin, paired = true;
    String loginSessionToken;
    boolean loginProgressMatches(boolean adding, int slot) { return adding && slot == currentAccount && paired; }
    @PAIRING@
    Login(int slot) { currentAccount = slot; loginSlot = UserConfig.getInstance(slot); }
    void create() { @CREATE@ }
    void resume() { @REFRESH@ @RESUME@ }
}
class StartupProbe {
    static void checkAttachedOnce(int slot) {
        assert Integer.valueOf(1).equals(ImageLoader.uploads.get(slot)) : "上传回调次数 " + ImageLoader.uploads;
        assert Integer.valueOf(1).equals(MgFolderSync.registrations.get(slot))
                : "文件夹订阅次数 " + MgFolderSync.registrations;
        for (int event = 2; event <= 9; event++) {
            Integer n = NotificationCenter.counts.get(List.of(slot, MediaController.instance, event));
            assert Integer.valueOf(1).equals(n) : "媒体注册次数 " + slot + "/" + event + "=" + n;
        }
    }

    public static void main(String[] args) throws Exception {
        List<String> files = new ArrayList<>(List.of("userconfig7.xml", "userconfig7.xml.bak", "userconfig49.xml.bak"));
        if ("resume".equals(args[0])) {
            AccountRoute.adding = 49;
            UserConfig.saved.remove(49);
            ApplicationLoader.boot(files.toArray(String[]::new));
            assert !ImageLoader.delegates.contains(49) && !MediaController.observers.contains(49)
                    && !MgFolderSync.observers.contains(49) : "中断添加槽在冷启动期间被补接";
            AndroidUtilities.runOnUIThread(() -> {
                Login page = new Login(49);
                page.create();
                page.resume();
                UserConfig.includeSlot(49);
                ImageLoader.getInstance().attachAvailable();
                assert !page.loginAttached && !ImageLoader.delegates.contains(49);
                AccountRoute.ready = true;
                if (@CHECK_PAIR@) {
                    page.paired = false;
                    page.resume();
                    assert page.loginPairBlocked && !page.loginAttached && !ImageLoader.delegates.contains(49)
                            && !MediaController.observers.contains(49) && !MgFolderSync.observers.contains(49)
                            : "进度未配对就补接了监听";
                    page.paired = true;
                }
                page.resume();
                assert page.loginAttached : "恢复后没有走续登补接";
                assert ImageLoader.delegates.contains(49) && MediaController.observers.contains(49)
                        && MediaController.http.contains(49) && MgFolderSync.observers.contains(49)
                        : "续登时缺少媒体、上传或文件夹监听";
                UserConfig.getInstance(49).active = true;
                page.resume();
                for (int slot : List.of(49, 0, 7)) checkAttachedOnce(slot);
                NotificationCenter center = NotificationCenter.getInstance(49);
                center.addAfterBroadcast.put(NotificationCenter.fileLoaded, new ArrayList<>(List.of(MediaController.instance)));
                center.removeAfterBroadcast.put(NotificationCenter.fileLoaded, new ArrayList<>(List.of(MediaController.instance)));
                for (int slot : List.of(49, 0, 7)) {
                    ApplicationLoader.attachAccount(slot);
                    ApplicationLoader.attachAccount(slot);
                    checkAttachedOnce(slot);
                }
            });
            return;
        }
        if ("selected".equals(args[0])) {
            UserConfig.saved.clear();
            UserConfig.selected = 49;
            ApplicationLoader.boot(new String[0]);
            assert UserConfig.selectedAccount == 49 && UserConfig.isAccountSlotInUse(49);
            assert UserConfig.MAX_ACCOUNT_COUNT == 50;
            return;
        }
        if ("highBackup".equals(args[0]) || "successive".equals(args[0])) {
            UserConfig.selected = 6000;
            UserConfig.saved.add(6000);
            files.add("userconfig6000.xml.bak");
            if ("successive".equals(args[0])) {
                UserConfig.saved.addAll(List.of(65000, 120000));
                files.addAll(List.of("userconfig65000.xml", "userconfig120000.xml.bak"));
                UserConfig.selected = 120000;
            }
            ApplicationLoader.boot(files.toArray(String[]::new));
            assert UserConfig.loaded.containsAll(UserConfig.saved) : "单独备份或连续增长的高位未恢复";
            assert UserConfig.MAX_ACCOUNT_COUNT == UserConfig.selected + 1;
            assert UserConfig.selectedAccount == UserConfig.selected;
            return;
        }
        if ("sparse".equals(args[0])) {
            UserConfig.selected = 2147483646;
            UserConfig.saved.addAll(List.of(200, 6000, 2147483644));
            files.addAll(List.of("userconfig200.xml.bak", "userconfig6000.xml.bak", "userconfig2147483646.xml.bak",
                                 "userconfig2147483645.xml", "userconfig2147483644.xml", "userconfig999999999999.xml"));
            assert new File("account6000").mkdir();
            assert new File("account6000/synthetic").createNewFile();
            assert new File("account2147483645").mkdir();
            assert new File("account2147483644").mkdir();
            assert new File("account2147483644/synthetic").createNewFile();
            assert new File("userconfig2147483646.xml.bak").createNewFile();
        }
        ApplicationLoader.boot(files.toArray(String[]::new));
        if ("files".equals(args[0])) {
            assert ImageLoader.delegates.equals(UserConfig.saved) : "恢复待发送文件之前缺少回调 " + ImageLoader.delegates;
            assert SendMessagesHelper.readyBeforeLoad.equals(UserConfig.saved) : "待发送队列加载早于文件回调绑定";
            assert MediaController.observers.equals(UserConfig.saved) && MediaController.http.equals(UserConfig.saved)
                : "提前创建的媒体单例漏订文件事件 " + MediaController.observers;
        } else if ("tracking".equals(args[0])) {
            assert ProxyRotationController.observers.equals(UserConfig.saved) : "漏订代理轮换 " + ProxyRotationController.observers;
            assert ConnectionsManager.modes.equals(Map.of(0,true, 7,true, 49,true)) : "漏设减少跟踪";
            UserConfig.getInstance(49).active = false;
            UserConfig.getInstance(49).loginScreenCount = 1;
            SharedConfig.reduceTrackingFingerprint = false;
            MediaController.observers.clear();
            NotificationCenter.getInstance(49).observers.remove(NotificationCenter.fileLoaded);
            NotificationCenter.counts.remove(List.of(49, MediaController.instance, NotificationCenter.fileLoaded));
            MgFolderSync.observers.clear();
            MgFolderSync.instances.put(49, null);
            ApplicationLoader.login(49);
            ApplicationLoader.login(49);
            assert Boolean.FALSE.equals(ConnectionsManager.modes.get(49)) : "复用槽位沿用旧值";
            assert MediaController.observers.equals(Set.of(49)) && MgFolderSync.observers.equals(Set.of(49));
        } else {
            assert SharedConfig.earlyLimit == 1 : "尚未验证配置就扩大了遍历范围";
            assert UserConfig.loaded.containsAll(Set.of(0, 7, 49, 200, 6000));
            assert UserConfig.MAX_ACCOUNT_COUNT == 6001 : "目录非空且合成配置激活仍不得放大极端上界 " + UserConfig.MAX_ACCOUNT_COUNT;
            assert !UserConfig.loaded.contains(2147483646) : "读取了孤立异常文件";
            assert !UserConfig.loaded.contains(2147483645) : "空目录不能证明存在账号";
            assert !UserConfig.loaded.contains(2147483644) : "极端编号不应打开配置";
            assert new File("account2147483644/synthetic").isFile() && new File("userconfig2147483646.xml.bak").isFile();
            assert !UserConfig.canResumeLogin(2147483644) && !UserConfig.canResumeLogin(2147483646);
            assert UserConfig.deferredSlots.equals(Set.of(2147483644, 2147483645, 2147483646));
            assert UserConfig.MAX_ACCOUNT_COUNT == 6001 && UserConfig.selectedAccount == 0 : "陈旧选择扩大了上界";
            for (int i = 0; i < 6001; i++) assert UserConfig.isAccountSlotInUse(i) == UserConfig.saved.contains(i);
            SharedConfig.maybeClearReducedTrackingExhaustedOnUpgrade();
            assert UserConfig.creations <= 7 : "升级分配了空槽";
        }
    }
}
"""
