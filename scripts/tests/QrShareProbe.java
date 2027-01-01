// SPDX-License-Identifier: GPL-2.0-or-later
// 在内存中生成临时测试地址，任何失败都不打印地址或令牌。
class QrShareProbe {
    @interface Nullable {}
    static class TextUtils { static boolean isEmpty(String s) { return s == null || s.isEmpty(); } }
    static class UserConfig {
        static int selectedAccount = 3;
        static long user = 41;
        static UserConfig getInstance(int slot) { return new UserConfig(); }
        long getClientUserId() { return user; }
    }
    static class TLRPC {
        static class User { String username; }
        static class Chat { String title; }
        static class TL_exportedContactToken { String url; int expires; }
        static class TL_exportedNoPaidMessagesToken { String url, token; int expires; }
        static class TL_contacts_exportContactToken {}
    }
    static class UserObject { static String getPublicUsername(TLRPC.User u) { return u.username; } }
    static class ContactsController { static String formatName(TLRPC.User u) { return "Test"; } }
    static class ChatObject {
        static String getPublicUsername(TLRPC.Chat c) { return null; }
        static boolean canChangeChatInfo(TLRPC.Chat c) { return false; }
    }
    static class MessagesController {
        static MessagesController one = new MessagesController();
        static MessagesController getInstance(int slot) { return one; }
        String linkPrefix = "t.me";
        TLRPC.User user = new TLRPC.User();
        TLRPC.TL_exportedContactToken cached;
        TLRPC.User getUser(long id) { return user; }
        TLRPC.Chat getChat(long id) { return null; }
        TLRPC.TL_exportedContactToken getCachedContactToken() { return cached; }
        void requestContactToken(java.util.function.Consumer<TLRPC.TL_exportedContactToken> callback) {
            if (cached != null) callback.accept(cached);
        }
    }
    static class ConnectionsManager {
        static final int ConnectionStateWaitingForNetwork = 2;
        static ConnectionsManager one = new ConnectionsManager();
        static ConnectionsManager getInstance(int slot) { assert slot == 3; return one; }
        int state = 3, count, cancelled;
        boolean rejected;
        int getConnectionState() { return state; }
        java.util.function.BiConsumer<Object, Object> reply;
        int sendRequest(Object req, java.util.function.BiConsumer<Object, Object> callback) {
            reply = callback;
            if (rejected) return 0;
            return ++count;
        }
        void cancelRequest(int id, boolean notifyServer) { cancelled = id; }
    }
    static class SystemClock { static long now = 9000; static long elapsedRealtime() { return now; } }
    static class AndroidUtilities {
        static void runOnUIThread(Runnable r) { r.run(); }
        static void runOnUIThread(Runnable r, long ms) {}
        static void cancelRunOnUIThread(Runnable r) {}
    }
    static class QrShareView {
        static final int FEE_TIMER = 2;
        String shown;
        int expires;
        void setLinkExpires(long seconds) { expires = (int)seconds; }
        void setLinks(String url, String caption, boolean username) { shown = url; }
        void clearContactCode() { shown = null; }
        void clearOwnerCodes() { shown = null; }
    }
    static class QrShareStatus {
        int state;
        static final int LOADING=1, OFFLINE=2, ERROR=3, INVALID=4, SWITCHED=5, EXPIRED=6;
        void show(int value, Runnable retry) { state=value; action=retry; }
        Runnable action;
    }
    final int account = 3;
    int mode;
    boolean released;
    Link link;
    QrShareView view = new QrShareView();
    QrShareStatus status = new QrShareStatus();
    TLRPC.TL_exportedContactToken contactToken;
    long contactTokenRequestTime;
    static final long CONTACT_TOKEN_RETRY = 5000;
    final Runnable tick = this::tick;
    boolean isTemporaryCodeDue() { return false; }
    void requestToken(boolean revoke, boolean temporary) { throw new AssertionError(); }
    // SERVER
    static TLRPC.TL_exportedContactToken contact(String url, int seconds) {
        var t = new TLRPC.TL_exportedContactToken();
        t.url = url;
        t.expires = (int)(System.currentTimeMillis()/1000) + seconds;
        return t;
    }
    public static void main(String[] args) { new QrShareProbe().run(args[0]); }
    void run(String scenario) {
        String host = "https://" + "t.me/";
        String path = host + "contact/";
        String good = path + "sample:one.test%2B";
        String phone = host + "+000000";
        var mc = MessagesController.one;
        var cm = ConnectionsManager.one;
        mc.cached = contact(phone, 60);
        link = resolveLink(account, UserConfig.user, 0);
        switch (scenario) {
            case "path":
                for (String domain : new String[]{"t.me", "telegram.me", "telegram.dog"})
                    assert isContactLink(good.replace("t.me", domain)) : "有效网址被拒";
                assert isContactLink(path + "a_B-c==");
                assert !validContact(contact(good, -1));
                break;
            case "privacy":
                for (String invalid : new String[]{null, phone, path, path+"a/b", path+"a?", path+"a#x",
                        path+"a%xx", path+"a?extra=1", path+"a b", path+".", path+"..",
                        good.replace("t.me","t.me:443"), good.replace("t.me","example.invalid@t.me"),
                        good.replace("https:", "http:"), good.replace("t.me", "t.me.invalid")})
                    assert !isContactLink(invalid) : "不应展示该地址";
                break;
            case "free":
                var t = new TLRPC.TL_exportedNoPaidMessagesToken();
                t.url = good + "?free=a.b:c%2B==";
                assert t.url.equals(getFreeLink(t)) : "有效免费链接被拒";
                for (String invalid : new String[]{phone + "?free=x", good+"?free=", good+"?free=a&b=x",
                        good+"?free=x#fragment", good+"?free=x?free=z", good+"?free=%", good+"?free=x/y"}) {
                    t.url = invalid;
                    assert getFreeLink(t) == null;
                }
                mc.user.username = "sample_user";
                link = resolveLink(account, UserConfig.user, 0);
                t.url = null;
                t.token = "tmp:a.b";
                assert getFreeLink(t) != null;
                t.url = phone + "?free=x";
                assert getFreeLink(t) == null;
                break;
            case "cache":
                assert link.contactToken && link.url == null;
                requestContactToken();
                assert cm.count == 1 : "被拒缓存阻止了新请求";
                cm.reply.accept(contact(good, 60), null);
                assert good.equals(view.shown);
                mc.user.username = "sample_user";
                Link permanent = resolveLink(account, UserConfig.user, 0);
                assert permanent.captionIsUsername && !permanent.contactToken && permanent.url.endsWith("/sample_user");
                break;
            case "offline":
                cm.state = 2;
                requestContactToken();
                assert status.state == QrShareStatus.OFFLINE && status.action != null : "断网无重试";
                cm.state = 3;
                status.action.run();
                assert cm.count == 1 && status.state == QrShareStatus.LOADING;
                cm.reply.accept(null, new Object());
                assert status.state == QrShareStatus.ERROR && status.action != null;
                status.action.run();
                cm.reply.accept(contact(phone, 60), null);
                assert status.state == QrShareStatus.INVALID && view.shown == null;
                status.action.run();
                cm.reply.accept(contact(good, 60), null);
                assert good.equals(view.shown);
                break;
            case "busy":
                cm.rejected = true;
                requestContactToken();
                assert status.state == QrShareStatus.ERROR && status.action != null;
                cm.rejected = false;
                status.action.run();
                requestContactToken();
                tick();
                assert cm.count == 1 && status.state == QrShareStatus.LOADING;
                cm.reply.accept(contact(phone, 60), null);
                for (int i = 0; i < 20; i++) {
                    SystemClock.now += 1000;
                    tick();
                }
                assert cm.count == 1 && status.state == QrShareStatus.INVALID;
                status.action.run();
                assert cm.count == 2;
                cm.reply.accept(contact(good, 60), null);
                assert good.equals(view.shown);
                break;
            case "late":
                requestContactToken();
                assert status.state == QrShareStatus.LOADING : "等待中没有说明";
                var stale = cm.reply;
                SystemClock.now += 20000;
                tick();
                assert cm.cancelled == 1 && status.action != null;
                status.action.run();
                stale.accept(contact(good, 60), null);
                assert view.shown == null;
                cm.reply.accept(contact(good, -1), null);
                assert status.state == QrShareStatus.EXPIRED && view.shown == null;
                status.action.run();
                cm.reply.accept(contact(good, 60), null);
                contactToken.expires = 1;
                tick();
                assert view.shown == null && status.state == QrShareStatus.LOADING;
                break;
            case "owner":
                requestContactToken();
                assert cm.reply != null : "没有独立请求";
                UserConfig.selectedAccount = 4;
                cm.reply.accept(contact(good, 60), null);
                assert view.shown == null;
                UserConfig.selectedAccount = 3;
                requestContactToken();
                UserConfig.user++;
                cm.reply.accept(contact(good, 60), null);
                assert view.shown == null;
                UserConfig.user--;
                requestContactToken();
                released = true;
                cm.reply.accept(contact(good, 60), null);
                assert view.shown == null;
                break;
            default: throw new AssertionError();
        }
    }
}
