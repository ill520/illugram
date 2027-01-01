# SPDX-License-Identifier: GPL-2.0-or-later
"""截取最终宿主的快捷方式与直接分享分支，在合成账号和系统替身上执行。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def section(source, start, end, offset=0):
    begin = source.index(start, offset)
    return source[begin:source.index(end, begin)]


def probe(media, launch, notice, config, chat_receiver, bot_receiver, hidden):
    build = media.index("public void buildShortcuts()")
    pin = media.index("public void installShortcut(long dialogId, int type,")
    creation = media.index("Intent shortcutIntent = new Intent(", build)
    callback = media.index("PendingIntent callbackIntent =", pin)
    notification = notice.index("private String createNotificationShortcut(")
    route = launch.index("boolean taskIntent =")
    guards = section(media, "public static int SHORTCUT_TYPE_USER_OR_CHAT", "private Intent createIntrnalShortcutIntent")
    # 旧宿主尚无归属标记，仍要用原代码跑出错误的发送目标。
    owner = "shortcutOwner(currentAccount)" if "String shortcutOwner(" in guards else "null"
    if "private boolean isShareShortcutToRefresh(" in media:
        guards += section(media, "private boolean isShareShortcutToRefresh(", "public void buildShortcuts()")
    cleanup = media.index("currentFetchingEmoji.clear();", media.index("public void cleanup()"))
    pieces = {
        "CHAT_RECEIVER": chat_receiver[chat_receiver.index("public class OpenChatReceiver"):],
        "BOT_RECEIVER": bot_receiver[bot_receiver.index("public class OpenAttachedMenuBotReceiver"):],
        "SORT": section(hidden, "public static void setVisibleAccountOrder(", "public static boolean canHideAccount("),
        "LOAD": section(config, 'loginTime = preferences.getInt("loginTime"', "syncContacts = preferences."),
        "SAVE": section(config, 'editor.putInt("loginTime"', 'editor.putBoolean("syncContacts"'),
        "LOGIN": section(config, "TLRPC.User oldUser = currentUser;", "checkPremiumSelf(oldUser, user);"),
        "CHAT": section(media, 'shortcutIntent.putExtra("currentAccount"', "return shortcutIntent;",
                        media.index("private Intent createIntrnalShortcutIntent")),
        "BOT": section(media, 'shortcutIntent.putExtra("currentAccount"', "return shortcutIntent;",
                       media.index("private Intent createIntrnalAttachedBotShortcutIntent")),
        "CLEANUP": section(media, "try {", "\n            });", cleanup),
        "GUARDS": guards,
        "OWNER": owner,
        "DIRECT": section(media, 'shortcutIntent.putExtra("currentAccount"', "Bitmap bitmap =", creation)
                  + section(media, "String id = ", "if (TextUtils.isEmpty(name))", creation),
        "PIN": section(media, "String idPrefix =", "if (bitmap != null)", pin),
        "LOOKUP": section(media, "public boolean isShortcutAdded(", "public boolean canCreateAttachedMenuBotShortcut("),
        "DELETE": section(media, "ArrayList<String> arrayList =", "ShortcutManagerCompat.removeDynamicShortcuts(",
                          media.index("public void uninstallShortcut(")),
        "NOTICE": section(notice, "String id = ", "ShortcutInfoCompat.Builder shortcutBuilder", notification),
        "CALLBACK": section(media, "PendingIntent callbackIntent =", "ShortcutManagerCompat.requestPinShortcut(", callback),
        "PREPARE": section(launch, "Intent intent = taskIntent ?", "if (GiftInfoBottomSheet.", route),
        "SWITCH": section(launch, "int flags = intent.getFlags();", "final boolean isVoipIntent =", route),
        "OPEN_BOT": section(launch, 'botId = intent.getLongExtra("botId"', '                } else if (intent.getAction().equals("com.tmessages.openplayer"))', route),
        "SHARE": section(launch, "if (SharedConfig.directShare &&", "boolean error =", route),
        "CHOOSE": section(launch, "if (dialogId == 0) {", "\n            } else if (open_settings == 7", launch.index("} else if (videoPath != null || voicePath", route)),
    }
    if "private Intent normalizeShortcutIntent(" in launch:
        pieces["GUARDS"] += section(launch, "private Intent normalizeShortcutIntent(", "\n    }") + "\n    }"
    source = JAVA
    for key, fragment in pieces.items():
        source = source.replace("@" + key + "@", fragment)
    return source


class ReviewShareTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        sources = patched_sources(*(prefix + name + ".java" for name in (
            "messenger/MediaDataController", "ui/LaunchActivity", "messenger/NotificationsController",
            "messenger/UserConfig", "messenger/OpenChatReceiver", "messenger/OpenAttachedMenuBotReceiver")),
            "TMessagesProj/src/main/java/it/belloworld/mercurygram/HiddenAccountHelper.java")
        tmp = tempfile.TemporaryDirectory(prefix="illgram-share-")
        cls.addClassCleanup(tmp.cleanup)
        cls.out = Path(tmp.name)
        java = cls.out / "MediaDataController.java"
        java.write_text(probe(*sources), encoding="utf-8")
        cls.jdk = jdk_bin()
        subprocess.run([cls.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", cls.out, java], cwd=cls.out, check=True, timeout=25)

    def check_case(self, case):
        result = subprocess.run([self.jdk / "java", "-ea", "-cp", self.out, "MediaDataController", case],
                                cwd=self.out, text=True, capture_output=True, timeout=10)
        self.assertEqual(0, result.returncode, result.stderr)

    def test_share_account_and_dialog(self):
        self.check_case("share")

    def test_share_hidden_logout_reuse_and_legacy(self):
        self.check_case("stale")

    def test_pin_lookup_and_removal(self):
        self.check_case("pin")

    def test_notification_shortcut(self):
        self.check_case("notice")

    def test_cleanup_keeps_other_accounts(self):
        self.check_case("cleanup")

    def test_expired_shortcut_open(self):
        self.check_case("open")

    def test_concurrent_pin_callbacks(self):
        self.check_case("callback")

    def test_pinned_chats_and_bots_after_order_change(self):
        self.check_case("sort")

    def test_pinned_login_lifetime(self):
        self.check_case("login")

    def test_pinned_same_dialog_across_slots(self):
        self.check_case("move")

    def test_pinned_log_out_and_legacy_owner(self):
        self.check_case("gone")

    def test_bot_does_not_open_when_account_switch_fails(self):
        self.check_case("denied")


JAVA = r"""
import java.util.*;
class MediaDataController {
    static class TLRPC { static class User { long id; User(long id) { this.id=id; } } }
    static class Prefs extends HashMap<String,Object> {
        String getString(String key,String fallback) { return (String)getOrDefault(key,fallback); }
        int getInt(String key,int fallback) { return (int)getOrDefault(key,fallback); }
        void putString(String key,String value) { put(key,value); }
        void putInt(String key,int value) { put(key,value); }
    }
    static class UserConfig {
        static int selectedAccount;
        static Map<Integer,UserConfig> active = new HashMap<>();
        static Iterable<UserConfig> allocatedConfigs() {
            active.forEach((id,config) -> config.currentAccount=id);
            return active.values();
        }
        long user;
        int loginTime = 100;
        String shortcutLogin = "100";
        int currentAccount;
        TLRPC.User currentUser;
        long clientUserId;
        Prefs editor = new Prefs();
        void saveConfig(boolean withFile) { @SAVE@ }
        void load(Prefs preferences) { @LOAD@ }
        void login(TLRPC.User user) { @LOGIN@ }
        UserConfig(long user) { this.user = user; }
        static boolean isValidAccount(int account) { return active.containsKey(account); }
        static boolean isDeferredSlot(int account) { return false; }
        static UserConfig getInstance(int account) { return active.get(account); }
        long getClientUserId() { return user; }
    }
    static class HiddenAccountHelper {
        @SORT@
        static boolean hidden, unlocked;
        static boolean isAccountHidden(int account) { return hidden; }
        static boolean isUnlockedHiddenAccount(int account) { return hidden && unlocked; }
    }
    static class ConnectionsManager {
        static boolean test;
        static ConnectionsManager getInstance(int account) { return new ConnectionsManager(); }
        boolean isTestBackend() { return test; }
    }
    static class DialogObject {
        static long makeEncryptedDialogId(long id) { return (1L << 62) | id; }
    }
    static class ApplicationLoader { static Object applicationContext; }
    static class FileLog { static void e(Throwable e) { throw new AssertionError(e); } }
    static class SharedConfig { static String directShareHash="本地", passcodeHash=""; static boolean directShare=true; }
    static class Build { static class VERSION { static int SDK_INT=31; } }
    static class Toast {
        static int shown;
        static String last;
        static final int LENGTH_SHORT=0;
        static Toast makeText(Object context,String text,int length) { last=text; return new Toast(); }
        void show() { shown++; }
    }
    static class org {
        static class telegram { static class messenger { static class voip { static class CallRoutePreferences {
            static void forget(int slot) {}
        }}}}
        static class fluxgram { static class ui { static class UiText {
        static String pick(String zh,String en) { return zh; }
    }}}}
    static class LaunchActivity {}
    static class Activity {
        Intent original, forwarded;
        protected void onCreate(Bundle state) {}
        Intent getIntent() { return original; }
        void startActivity(Intent intent) { forwarded=intent; }
        void finish() {}
        Intent forward(Intent source) {
            original=source;
            onCreate(null);
            assert forwarded!=null && forwarded.getAction().equals(source.getAction()) : "接收器未转发原入口";
            assert forwarded.extras.equals(source.extras) : "接收器丢失归属或目标";
            return forwarded;
        }
    }
    static @CHAT_RECEIVER@
    static @BOT_RECEIVER@
    static class ShortcutResultReceiver {}
    static class Bundle extends HashMap<String,Object> {
        long getLong(String key,long fallback) { return (long)getOrDefault(key,fallback); }
        int getInt(String key,int fallback) { return get(key) instanceof Integer i ? i : fallback; }
        String getString(String key,String fallback) { return (String)getOrDefault(key,fallback); }
        String getString(String key) { return getString(key,null); }
    }
    static class Intent {
        static final String ACTION_MAIN="MAIN", ACTION_SEND="SEND", CATEGORY_BROWSABLE="BROWSE";
        static final int FLAG_ACTIVITY_CLEAR_TOP=1;
        Bundle extras = new Bundle();
        String action;
        Intent(Object context,Class<?> cls) {}
        Intent(String action) { this.action=action; }
        Intent(Intent other) { this(other.action); extras.putAll(other.extras); }
        void setAction(String value) { action=value; }
        String getAction() { return action; }
        void addFlags(int flags) {}
        int getFlags() { return 0; }
        boolean hasCategory(String name) { return false; }
        boolean hasExtra(String name) { return extras.containsKey(name); }
        boolean getBooleanExtra(String name,boolean fallback) { return (boolean)extras.getOrDefault(name,fallback); }
        Intent putExtra(String name,Object value) { extras.put(name,value); return this; }
        Intent putExtras(Intent source) { extras.putAll(source.extras); return this; }
        void removeExtra(String name) { extras.remove(name); }
        Bundle getExtras() { return extras; }
        int getIntExtra(String key,int fallback) { return extras.getInt(key,fallback); }
        long getLongExtra(String key,long fallback) { return extras.getLong(key,fallback); }
        String getStringExtra(String key) { return extras.getString(key); }
    }
    record ShortcutInfoCompat(String getId,Intent getIntent) {
        static class Builder {
            String id;
            Builder(Object context,String id) { this.id=id; }
            Builder setShortLabel(String label) { return this; }
            Builder setIntent(Intent intent) { return this; }
        }
    }
    static class ShortcutManagerCompat {
        static final String EXTRA_SHORTCUT_ID="shortcut";
        static final int FLAG_MATCH_PINNED=2;
        static List<ShortcutInfoCompat> dynamic=List.of(), pinned=List.of();
        static void removeAllDynamicShortcuts(Object context) { dynamic=List.of(); }
        static void removeDynamicShortcuts(Object context,List<String> ids) {
            dynamic=dynamic.stream().filter(i -> !ids.contains(i.getId())).toList();
        }
        static List<ShortcutInfoCompat> getDynamicShortcuts(Object context) { return dynamic; }
        static List<ShortcutInfoCompat> getShortcuts(Object context,int flags) { return pinned; }
    }
    static class Utilities {
        static Random fastRandom=new Random(123);
        static String bytesToHex(byte[] bytes) { return HexFormat.of().formatHex(bytes); }
    }
    // 同一接收器和操作类型，附加参数不参与系统的 PendingIntent 身份比较。
    record PendingIntent(int code,String action) {
        static final int FLAG_MUTABLE=1, FLAG_UPDATE_CURRENT=2, FLAG_IMMUTABLE=4, FLAG_ONE_SHOT=8;
        static PendingIntent getBroadcast(Object context,int code,Intent intent,int flags) {
            return new PendingIntent(code,intent.getAction());
        }
    }
    static class MessagesStorage { record TopicKey(long did) {
        static TopicKey of(long did,int topic) { return new TopicKey(did); }
    }}
    @GUARDS@
    @LOOKUP@
    int currentAccount;
    MediaDataController(int account) { currentAccount=account; }
    Intent chat(long dialogId) {
        Intent shortcutIntent=new Intent("chat").putExtra("userId",dialogId);
        @CHAT@
        return shortcutIntent;
    }
    Intent bot(long botId) {
        Intent shortcutIntent=new Intent("bot").putExtra("botId",botId);
        @BOT@
        return shortcutIntent;
    }
    ShortcutInfoCompat direct(long peerId) {
        String owner=@OWNER@;
        Intent shortcutIntent=new Intent("direct");
        @DIRECT@
        return new ShortcutInfoCompat(id,shortcutIntent);
    }
    String pin(long dialogId,int type) {
        String owner=@OWNER@, name="合成";
        Intent shortcutIntent=new Intent("pin");
        @PIN@
        return pinShortcutInfo.id;
    }
    List<String> delete(long dialogId,int type) {
        String owner=@OWNER@;
        @DELETE@
        return arrayList;
    }
    ShortcutInfoCompat notice(long did) {
        String owner=@OWNER@;
        @NOTICE@
        return new ShortcutInfoCompat(id,shortcutIntent);
    }
    PendingIntent callback() {
        String owner=@OWNER@;
        Object callback=new Object();
        Map<String,Object> shortcutCallbacks=new HashMap<>();
        @CALLBACK@
        return callbackIntent;
    }
    boolean denySwitch;
    void switchToAccount(int account,boolean remove) {
        if (!denySwitch && UserConfig.isValidAccount(account) && (!HiddenAccountHelper.hidden || HiddenAccountHelper.unlocked))
            currentAccount=UserConfig.selectedAccount=account;
    }
    long sent;
    void openDialogsToSend(boolean value) { sent=0; }
    void didSelectDialogs(Object ignored,List<MessagesStorage.TopicKey> list,Object x,boolean a,boolean b,int c,int d,Object e) {
        sent=list.get(0).did();
    }
    void cleanup() {
        @CLEANUP@
    }
    String open(Intent incomingIntent) {
        boolean taskIntent=false;
        @PREPARE@
        return intent.getAction();
    }
    void openPin(Intent incomingIntent, int account, long target) {
        Activity receiver=incomingIntent.hasExtra("botId") ? new OpenAttachedMenuBotReceiver() : new OpenChatReceiver();
        incomingIntent=receiver.forward(incomingIntent);
        boolean taskIntent=false;
        UserConfig.selectedAccount=currentAccount=199;
        @PREPARE@
        @SWITCH@
        assert currentAccount==account && intent.getAction().equals(incomingIntent.getAction()) : "排序后未打开原账号";
        assert intent.getLongExtra("userId", intent.getLongExtra("botId", 0))==target : "目标聊天变化";
    }
    boolean openBotPin(Intent incomingIntent) {
        incomingIntent=new OpenAttachedMenuBotReceiver().forward(incomingIntent);
        boolean taskIntent=false, openBot=false;
        long botId=0;
        UserConfig.selectedAccount=currentAccount=199;
        @PREPARE@
        @SWITCH@
        if (intent.getAction().startsWith(OpenAttachedMenuBotReceiver.ACTION)) {
            @OPEN_BOT@
        }
        return openBot;
    }
    void expect(Intent incomingIntent,long expected) {
        int before=UserConfig.selectedAccount=currentAccount;
        boolean taskIntent=false,pushOpened=false;
        @PREPARE@
        @SWITCH@
        long dialogId=0;
        @SHARE@
        sent=Long.MIN_VALUE;
        @CHOOSE@
        assert before==currentAccount && sent==expected : "直接分享切换了账号或目标不符";
    }
    static Intent share(ShortcutInfoCompat info) {
        ShortcutManagerCompat.dynamic=List.of(info);
        return new Intent(Intent.ACTION_SEND).putExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID,info.getId());
    }
    public static void main(String[] args) {
        UserConfig.active.put(1,new UserConfig(123));
        UserConfig.active.put(199,new UserConfig(456));
        var a=new MediaDataController(1);
        var b=new MediaDataController(199);
        switch(args[0]) {
            case "denied" -> {
                var entry=a.bot(72);
                b.denySwitch=true;
                assert !b.openBotPin(entry) && b.currentAccount==199 : "切号拒绝后打开了错误账号的机器人";
                b.denySwitch=false;
                assert b.openBotPin(entry) && b.currentAccount==1;
            }
            case "move" -> {
                var aChat=a.chat(72);
                var bChat=b.chat(72);
                var aBot=a.bot(72);
                assert aChat.getLongExtra("shortcutUserId",0)==123L && aBot.getLongExtra("shortcutUserId",0)==123L;
                assert a.direct(72).getIntent().getLongExtra("shortcutUserId",0)==123L;
                UserConfig.active.put(1,new UserConfig(999));
                UserConfig.active.put(17,new UserConfig(123));
                new MediaDataController(199).openPin(aChat,17,72L);
                new MediaDataController(199).openPin(aBot,17,72L);
                new MediaDataController(199).openPin(bChat,199,72L);
                assert b.open(new Intent(aChat).putExtra("shortcutUserId",456L)).equals(Intent.ACTION_MAIN);
                HiddenAccountHelper.hidden=true;
                assert b.open(aChat).equals(Intent.ACTION_MAIN);
                HiddenAccountHelper.hidden=false;
                ConnectionsManager.test=true;
                assert b.open(aChat).equals(Intent.ACTION_MAIN);
                ConnectionsManager.test=false;
                UserConfig.active.put(11,new UserConfig(123));
                assert b.open(aChat).equals(Intent.ACTION_MAIN) : "多个候选时不应猜测槽位";
            }
            case "gone" -> {
                var entry=a.chat(72);
                var legacy=new Intent(entry);
                legacy.removeExtra("shortcutUserId");
                legacy.removeExtra("shortcutTestBackend");
                UserConfig.active.put(1,new UserConfig(789));
                assert b.open(entry).equals(Intent.ACTION_MAIN) && Toast.last.contains("这个账号已退出");
                assert b.open(legacy).equals(Intent.ACTION_MAIN) && Toast.last.contains("重新固定");
                assert Toast.last.contains("长按") && Toast.last.contains("聊天菜单");
                assert b.currentAccount==199;
            }
            case "sort", "login" -> {
                var cfg=UserConfig.getInstance(1);
                var legacy=new Prefs();
                legacy.putInt("loginTime",100);
                cfg.load(legacy);
                String owner="1_"+UUID.nameUUIDFromBytes("1_123_100_false".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                assert owner.equals(shortcutOwner(1)) : "升级破坏已有固定入口";
                for(int type : new int[]{0,1}) {
                    String id=a.pin(72,type);
                    var entry=new Intent((type==0?"com.tmessages.openchat":OpenAttachedMenuBotReceiver.ACTION)+id)
                        .putExtra("currentAccount",1).putExtra("shortcutOwner",owner).putExtra(type==0?"userId":"botId",72L);
                    ShortcutManagerCompat.pinned=List.of(new ShortcutInfoCompat(id,entry));
                    if (args[0].equals("sort")) {
                        UserConfig.getInstance(199).loginTime=cfg.loginTime+100;
                        HiddenAccountHelper.setVisibleAccountOrder(new ArrayList<>(List.of(199,1)));
                        new MediaDataController(199).openPin(entry,1,72L);
                        assert a.isShortcutAdded(72,type) && !b.isShortcutAdded(72,type);
                        var restarted=new UserConfig(123);
                        restarted.load(cfg.editor);
                        assert restarted.loginTime==cfg.loginTime;
                        UserConfig.active.put(1,cfg=restarted);
                        new MediaDataController(199).openPin(entry,1,72L);
                    } else {
                        UserConfig.active.remove(1);
                        int before=Toast.shown;
                        assert b.open(entry).equals(Intent.ACTION_MAIN) && Toast.shown>before;
                        var fresh=new UserConfig(123);
                        fresh.login(new TLRPC.User(123));
                        UserConfig.active.put(1,fresh);
                        assert b.open(entry).equals(Intent.ACTION_MAIN) : "重新登录复用了旧入口";
                        String token=shortcutOwner(1);
                        fresh.login(new TLRPC.User(123));
                        assert token.equals(shortcutOwner(1)) : "刷新资料错误轮换了登录标识";
                        UserConfig.active.put(1,cfg);
                    }
                }
            }
            case "share" -> {
                for (long target:new long[]{72,-72}) {
                    var info=a.direct(target);
                    var request=share(info);
                    a.expect(request,target);
                    b.expect(request,0);
                    b.expect(new Intent(request).putExtra("currentAccount",1),0);
                    a.expect(new Intent(request).putExtra("currentAccount",199),0);
                    assert !info.getId().equals(b.direct(target).getId());
                    info.getIntent().putExtra("dialogId",target+1);
                    a.expect(request,0);
                    a.expect(share(b.direct(target)),0);
                    b.expect(share(b.direct(target)),target);
                }
            }
            case "stale" -> {
                var info=a.direct(72);
                var request=share(info);
                HiddenAccountHelper.hidden=true;
                a.expect(request,0);
                HiddenAccountHelper.unlocked=true;
                a.expect(request,72);
                HiddenAccountHelper.hidden=false;
                UserConfig.active.remove(1);
                a.expect(request,0);
                UserConfig.active.put(1,new UserConfig(789));
                a.expect(request,0);
                var old=new Intent("legacy").putExtra("dialogId",72L).putExtra("hash","本地").putExtra("currentAccount",1);
                a.expect(share(new ShortcutInfoCompat("did3_72",old)),0);
                a.expect(new Intent(Intent.ACTION_SEND).putExtra("dialogId",72L).putExtra("hash","本地"),0);
                var previous=share(a.direct(72));
                ConnectionsManager.test=true;
                a.expect(previous,0);
                var current=a.direct(72);
                current.getIntent().putExtra("hash","失效");
                a.expect(share(current),0);
            }
            case "pin" -> {
                for (int type:new int[]{1,0}) {
                    String id=a.pin(72,type);
                    ShortcutManagerCompat.pinned=List.of(new ShortcutInfoCompat(id,null));
                    assert a.isShortcutAdded(72,type);
                    assert !b.isShortcutAdded(72,type) : "同一目标在另一账号误报已固定";
                    assert !a.isShortcutAdded(73,type) && !a.isShortcutAdded(72,1-type);
                    assert a.delete(72,type).contains(id) && !b.delete(72,type).contains(id);
                    UserConfig.getInstance(1).user++;
                    assert !a.isShortcutAdded(72,type) : "新号继承旧槽的固定入口";
                }
            }
            case "notice" -> {
                var na=a.notice(-72);
                assert !na.getId().equals(b.notice(-72).getId()) : "通知会话标识跨号相同";
                assert na.getIntent().getIntExtra("currentAccount",-1)==1;
                assert a.delete(-72,0).contains(na.getId()) && !b.delete(-72,0).contains(na.getId());
            }
            case "cleanup" -> {
                var mine=a.direct(72);
                var other=b.direct(72);
                ShortcutManagerCompat.dynamic=List.of(mine,other);
                a.cleanup();
                assert ShortcutManagerCompat.dynamic.equals(List.of(other)) : "清理本号误删其他账号的动态分享";
                SharedConfig.passcodeHash="已锁定";
                a.cleanup();
                assert ShortcutManagerCompat.dynamic.isEmpty();
            }
            case "open" -> {
                var entry=a.direct(72).getIntent();
                assert b.open(entry).equals(entry.getAction());
                UserConfig.getInstance(1).user++;
                assert b.open(entry).equals(Intent.ACTION_MAIN) : "复用槽位后仍打开旧快捷方式";
                var old=new Intent("com.tmessages.openchat72").putExtra("userId",72L).putExtra("currentAccount",1);
                assert b.open(old).equals(Intent.ACTION_MAIN);
                var notice=new Intent("com.tmessages.openchat0.735").putExtra("userId",72L).putExtra("currentAccount",1);
                assert b.open(notice).equals(notice.getAction());
                var bot=new Intent(OpenAttachedMenuBotReceiver.ACTION+"72").putExtra("botId",72L).putExtra("currentAccount",1);
                assert b.open(bot).equals(Intent.ACTION_MAIN);
            }
            case "callback" -> {
                assert Set.of(a.callback(),b.callback(),a.callback()).size()==3 : "回调覆盖";
            }
        }
    }
}
"""
