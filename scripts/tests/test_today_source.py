# SPDX-License-Identifier: GPL-2.0-or-later
"""合成 Telegram 会话及异步回调，执行实际「今天」数据层与分组规则。"""
from pathlib import Path
import re
import sqlite3
import subprocess
import tempfile
import unittest

from mercury_sources import SCRIPTS, jdk_bin, patched_sources


UI = SCRIPTS.parent / "android/src/org/fluxgram/ui"
HOST = SCRIPTS.parent / "hosts/mercurygram/src/org/telegram/ui"


class TodaySourceTest(unittest.TestCase):
    def test_pinned_mention_lookup_returns_a_real_message(self):
        storage, = patched_sources("TMessagesProj/src/main/java/org/telegram/messenger/MessagesStorage.java")
        body = storage.split("public void getUnreadMention(", 1)[1].split("\n    }", 1)[0]
        self.assertIn("SELECT MIN(+mid) FROM messages_v2", body)
        self.assertIn("mention = 1 AND read_state IN(0, 1)", body)
        self.assertIn("AndroidUtilities.runOnUIThread(() -> callback.run(result))", body)
        host = (HOST / "IllgramToday.java").read_text()
        self.assertIn("storage.getUnreadMention(peer, 0,", host)
        self.assertIn("storage.getStorageQueue().postRunnable(", host)
        self.assertNotIn(".isUnread()", host)

    def test_mention_page_sql(self):
        storage, = patched_sources("TMessagesProj/src/main/java/org/telegram/messenger/MessagesStorage.java")
        method = storage.split("public void getUnreadMentionsAfter(", 1)[1].split("\n    }", 1)[0]
        sql = re.search(r'queryFinalized\("([^"]+)"', method)[1]
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        db.execute("CREATE TABLE messages_v2(uid INTEGER, mid INTEGER, mention INTEGER, read_state INTEGER)")
        db.executemany("INSERT INTO messages_v2 VALUES(?,?,?,?)", [
            (-8, 90, 1, 0), (-8, 21, 1, 1), (-8, 45, 1, 0), (-8, 19, 0, 0),
            (-8, 30, 1, 2), (-8, 31, 1, 3), (-9, 12, 1, 0), (-8, -1, 1, 0)])
        self.assertEqual(db.execute(sql, (-8, 0, 2)).fetchall(), [(21,), (45,)])
        self.assertEqual(db.execute(sql, (-8, 45, 2)).fetchall(), [(90,)])
        self.assertEqual(db.execute(sql, (-8, 90, 2)).fetchall(), [])

    def test_snapshot_and_async_invalidation(self):
        # 保留真实 Row 类型、分组、去重和回调逻辑，只替换 Android 与 Telegram 依赖。
        def section(file, start, end):
            text = (UI / file).read_text()
            return text[text.index(start):text.index(end, text.index(start))]

        row = section("TodayView.java", "public enum Group", "private final Actions actions;")
        task = section("TaskListView.java", "public static final class Row", "private enum Group")
        item = section("TaskStore.java", "public static final class Item", "private ContentValues values()")
        keys = section("TodayChoices.java", "public static String messageTarget", "public Set<String> hidden")
        src = (HOST / "IllgramToday.java").read_text()
        rules = (UI / "TodayRules.java").read_text().replace(
            "import java.util.*;", "import java.util.*;\nimport java.util.function.Consumer;")
        storage, = patched_sources("TMessagesProj/src/main/java/org/telegram/messenger/MessagesStorage.java")
        start = storage.index("public void getUnreadMentionsAfter(")
        page = storage[start:storage.index("\n    }", start)] + "\n    }"
        fixtures = ("class TodayView {" + row + "}\nclass TaskListView {" + task
                    + "}\nclass TaskStore {" + item + "}}\n" + FIXTURES.replace("/* KEYS */", keys)
                    .replace("/* MENTIONS */", page))
        host = src[src.index("final class IllgramToday"):]
        with tempfile.TemporaryDirectory() as tmp:
            file = Path(tmp, "Probe.java")
            file.write_text(rules + "\n" + fixtures + "\n" + host + "\n" + PROBE, encoding="utf-8")
            subprocess.run([jdk_bin() / "javac", "--release", "17", "-d", tmp, file],
                           check=True, timeout=20)
            subprocess.run([jdk_bin() / "java", "-ea", "-cp", tmp, "org.fluxgram.ui.Probe"],
                           check=True, timeout=20)


FIXTURES = """
class System { static long currentTimeMillis() { return java.time.Instant.parse("2026-03-08T08:30:00Z").toEpochMilli(); } }
class UiText { static String pick(String a,String b) { return a; } }
class Context {}
class ApplicationLoader { static Context applicationContext = new Context(); }
class AndroidUtilities { static void runOnUIThread(Runnable r) { r.run(); } }
class Looper { static Looper getMainLooper() { return null; } }
class Handler {
    static Runnable timeout;
    Handler(Looper l) {}
    void postDelayed(Runnable r,long ms) { timeout = r; }
    void removeCallbacks(Runnable r) { timeout = null; }
}
class TodayChoices implements AutoCloseable {
    /* KEYS */
    static final Set<String> skipped = new HashSet<>();
    TodayChoices(Context c) {}
    Set<String> hidden(long owner,long now) { return skipped; }
    boolean save(Row row,boolean ignore,long now) { return skipped.add(target(row)); }
    public void close() {}
}
class TLRPC {
    static class Dialog { long id; int top_message, unread_mentions_count, ttl_period; }
    static class TL_dialog extends Dialog {}
    static class Chat { long id; }
    static class User { long user_id; }
    static class Message { boolean out; User from_id; }
}
class DialogObject {
    static boolean isUserDialog(long id) { return id > 0; }
    static boolean isChatDialog(long id) { return id < 0; }
}
class MessageObject {
    int currentAccount, id; long dialog; boolean scheduled, protectedText;
    TLRPC.Message messageOwner = new TLRPC.Message();
    int getId() { return id; }
    long getDialogId() { return dialog; }
    boolean isOutOwner() { return messageOwner.out; }
}
class MessagesController {
    static MessagesController mc = new MessagesController();
    static MessagesController getInstance(int i) { return mc; }
    Map<Long,TLRPC.Dialog> dialogs = new HashMap<>();
    Map<Long,List<MessageObject>> dialogMessage = new HashMap<>();
    static class Blocked { int indexOfKey(long id) { return -1; } }
    Blocked blockePeers = new Blocked();
    long noForward;
    Collection<TLRPC.Dialog> getAllDialogs() { return dialogs.values(); }
    TLRPC.Dialog getDialog(long id) { return dialogs.get(id); }
    TLRPC.User getUser(long id) { return new TLRPC.User(); }
    Object getUserFull(long id) { return id == 7 ? null : this; }
    Object getChatFull(long id) { return this; }
    TLRPC.Chat getChat(long id) { TLRPC.Chat c = new TLRPC.Chat(); c.id = id; return c; }
    boolean isClearingDialog(long id) { return false; }
    boolean isPeerNoForwards(long id) { return noForward == id; }
    MessageObject add(long peer,int id) {
        TLRPC.Dialog d = new TLRPC.TL_dialog(); d.id = peer; d.top_message = id;
        dialogs.put(peer,d);
        MessageObject m = new MessageObject(); m.id = id; m.dialog = peer;
        dialogMessage.put(peer, Collections.singletonList(m));
        return m;
    }
}
class MessagesStorage {
    static Queue<Runnable> pages = new ArrayDeque<>();
    static boolean fail, reject;
    static int closed, errors;
    final MessagesStorage storageQueue = this, database = this;
    void checkSQLException(Exception e) { errors++; }
    static class SQLiteCursor {
        int id, end;
        boolean next() {
            if (fail) throw new IllegalStateException();
            return ++id <= end;
        }
        int intValue(int column) { return id; }
        void dispose() { closed++; }
    }
    SQLiteCursor queryFinalized(String sql,long peer,int after,int count) {
        assert peer == -8 && count == 32;
        SQLiteCursor c = new SQLiteCursor();
        c.id = after;
        c.end = Math.min(after + count, 34);
        return c;
    }
    /* MENTIONS */
    static java.util.function.IntConsumer mention;
    static MessagesStorage getInstance(int slot) { return new MessagesStorage(); }
    static class ChoicesQueue { void postRunnable(Runnable r) { r.run(); } }
    ChoicesQueue getStorageQueue() { return new ChoicesQueue(); }
    boolean postRunnable(Runnable r) {
        if (reject) return false;
        pages.add(r);
        return true;
    }
    void getUnreadMention(long peer,long topic,java.util.function.IntConsumer callback) {
        assert (peer == -8 || peer == 3) && topic == 0;
        mention = callback;
    }
}
class FluxHost {
    static boolean dialog(int slot,long id) { return true; }
    static boolean preview(MessageObject m) { return !m.protectedText; }
}
class FluxPolicy {
    static boolean visible(Object a,Object b) { return true; }
    static boolean restricted(long id, Object a,Object b,Object c) { return false; }
    static boolean preview(long id,MessageObject m) { return !m.protectedText; }
}
class PrivateRecalls {
    static boolean normalPeer(long owner,long id,Object u,Object full) {
        return owner != id && id != 777000 && id != 6 && full != null;
    }
}
class UserConfig { static int selectedAccount; }
class IllgramTasks {
    static boolean hold;
    static int reads;
    static TaskStore.Item unavailable;
    static Queue<Runnable> replies = new ArrayDeque<>();
    static long owner(int slot) { return UserConfig.selectedAccount == slot ? 42 : 0; }
    static void resolve(int slot,TaskStore.Item item,java.util.function.Consumer<TaskListView.Row> callback) {
        reads++;
        Runnable reply = () -> callback.accept(new TaskListView.Row(item,"合成消息","合成姓名",900,
            item.dialog != 10 && item != unavailable));
        if (hold) replies.add(reply); else reply.run();
    }
}
"""

PROBE = """
class Probe {
    static List<Row> result;
    static int callbacks;
    static void load() {
        result = null; callbacks = 0;
        IllgramToday.load(0,42,List.of(), rows -> {
            callbacks++;
            result = rows == null ? null : TodayRules.select(42,rows,1000,TimeZone.getDefault());
        });
    }
    public static void main(String[] args) {
        MessagesController mc = MessagesController.mc;
        mc.add(42,1); mc.add(777000,2); mc.add(6,3); mc.add(7,4);
        mc.add(5,5).messageOwner.out = true;
        mc.add(9,6).protectedText = true;
        mc.add(10,7);
        mc.add(3,51);
        mc.add(-8,99); mc.getDialog(-8).unread_mentions_count = 1;
        load();
        assert callbacks == 0;
        MessagesStorage.mention.accept(21);
        assert callbacks == 1 && result.size() == 2;
        Row reply = result.get(0);
        assert reply.group == Group.REPLY && reply.dialog == 3 && reply.message == 51;
        assert result.get(1).group == Group.MENTION && result.get(1).message == 21;
        assert IllgramToday.defer(new Context(),reply,true);
        load(); MessagesStorage.mention.accept(0);
        assert result.isEmpty();
        mc.add(3,52);
        load(); mc.noForward = -8; MessagesStorage.mention.accept(21);
        assert result.size() == 1 && result.get(0).message == 52;
        mc.noForward = 0;
        load(); mc.getDialog(3).top_message = 53; mc.getDialog(-8).unread_mentions_count = 0;
        MessagesStorage.mention.accept(21);
        assert result.isEmpty();
        mc.getDialog(-8).unread_mentions_count = 1;
        load(); UserConfig.selectedAccount = 1; MessagesStorage.mention.accept(21);
        assert callbacks == 1 && result.isEmpty() && !IllgramToday.defer(new Context(),reply,false);
        UserConfig.selectedAccount = 0;
        load(); Handler.timeout.run(); MessagesStorage.mention.accept(21);
        assert callbacks == 1 && result == null;
        mc.getDialog(-8).unread_mentions_count = 0;
        List<TaskStore.Item> tasks = new ArrayList<>();
        tasks.add(new TaskStore.Item(42,-8,0,10,900,false));
        tasks.add(new TaskStore.Item(-42,-8,0,10,900,false));
        tasks.add(new TaskStore.Item(42,-8,55,10,900,true));
        IllgramTasks.unavailable = new TaskStore.Item(42,-8,56,10,900,false);
        tasks.add(IllgramTasks.unavailable);
        IllgramToday.load(0,42,tasks,rows -> result = rows);
        assert result.size() == 1 && result.get(0).group == Group.DUE && result.get(0).message == 0;
        mc.dialogs.clear(); mc.add(-8,99); tasks.clear();
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
        long end = TodayRules.midnight(System.currentTimeMillis(),TimeZone.getDefault(),1);
        assert end == java.time.Instant.parse("2026-03-09T07:00:00Z").toEpochMilli();
        for (int i = 1; i <= 2000; i++) tasks.add(new TaskStore.Item(42,-8,i,1,end+i-1,false));
        for (int i = 2001; i <= 2500; i++) {
            TaskStore.Item item = new TaskStore.Item(42,-8,i,1,500,false);
            tasks.add(item);
            Row row = Row.task(new TaskListView.Row(item,"已隐藏","群",900,true),true);
            assert IllgramToday.defer(new Context(),row,i%2 == 0);
        }
        tasks.add(new TaskStore.Item(42,-8,2501,1,500,false));
        tasks.add(new TaskStore.Item(42,-8,2502,1,end-1,false));
        for (int pass = 0; pass < 2; pass++) {
            IllgramTasks.reads = 0;
            IllgramToday.load(0,42,tasks,rows -> result = rows);
            assert IllgramTasks.reads == 2 : "每次刷新只需定位两条消息，实际 " + IllgramTasks.reads;
            assert result.size() == 2 && result.get(0).message == 2501 && result.get(1).message == 2502;
        }
        tasks.set(2000,new TaskStore.Item(42,-8,2001,1,501,false));
        IllgramToday.load(0,42,tasks,rows -> result = rows);
        assert result.size() == 3 && result.get(0).message == 2001 : "改期后应重新显示";
        IllgramTasks.hold = true;
        for (int i = 2503; i < 2603; i++) tasks.add(new TaskStore.Item(42,-8,i,1,500,false));
        IllgramToday.load(0,42,tasks,rows -> result = rows);
        assert IllgramTasks.replies.size() == 8;
        Handler.timeout.run();
        while (!IllgramTasks.replies.isEmpty()) IllgramTasks.replies.remove().run();
        assert result == null : "超时后不可回填旧结果";
        IllgramTasks.hold = false;
        mc.dialogs.clear(); mc.add(3,80); mc.getDialog(3).unread_mentions_count = 1;
        IllgramTasks.reads = 0;
        load(); MessagesStorage.mention.accept(80);
        assert IllgramTasks.reads == 1 && result.size() == 1 && result.get(0).group == Group.REPLY;
        load(); mc.getDialog(3).top_message = 81; MessagesStorage.mention.accept(80);
        assert result.size() == 1 && result.get(0).group == Group.MENTION;
        mc.dialogs.clear(); mc.add(-8,99); mc.getDialog(-8).unread_mentions_count = 34;
        load();
        assert callbacks == 0 && MessagesStorage.pages.size() == 1;
        MessagesStorage.pages.remove().run();
        assert callbacks == 0 && MessagesStorage.pages.size() == 1;
        MessagesStorage.pages.remove().run();
        assert callbacks == 1 && result.size() == 34 && MessagesStorage.closed == 2;
        assert IllgramToday.defer(new Context(),result.get(0),true);
        load(); MessagesStorage.pages.remove().run(); MessagesStorage.pages.remove().run();
        assert callbacks == 1 && result.size() == 33 && result.get(0).message == 2
                : "忽略第一条不应遮住同群的其余未读提及";
        for (Row r : result) {
            assert r.group == Group.MENTION && r.dialog == -8;
            if (r.message <= 32) assert IllgramToday.defer(new Context(),r,true);
        }
        load(); MessagesStorage.pages.remove().run(); MessagesStorage.pages.remove().run();
        assert callbacks == 1 && result.size() == 2 : "首批提及被忽略后仍应显示后续项";
        assert result.get(0).message == 33 && result.get(1).message == 34;
        load(); MessagesStorage.fail = true; MessagesStorage.pages.remove().run();
        assert callbacks == 1 && result == null && MessagesStorage.closed == 7 && MessagesStorage.errors == 1;
        MessagesStorage.fail = false;
        MessagesStorage.reject = true; load();
        assert callbacks == 1 && result == null && MessagesStorage.pages.isEmpty();
        MessagesStorage.reject = false;
        load(); Handler.timeout.run(); MessagesStorage.pages.remove().run();
        assert callbacks == 1 && result == null && MessagesStorage.pages.isEmpty();
        load(); UserConfig.selectedAccount = 1; MessagesStorage.pages.remove().run();
        assert callbacks == 1 && result.isEmpty() && MessagesStorage.pages.isEmpty();
        UserConfig.selectedAccount = 0;
        mc.dialogs.clear();
        for (int i = 100; i < 200; i++) mc.add(i,200);
        IllgramTasks.hold = true;
        load();
        assert IllgramTasks.replies.size() == 8;
        IllgramTasks.replies.remove().run();
        assert IllgramTasks.replies.size() == 8;
        UserConfig.selectedAccount = 1;
        while (!IllgramTasks.replies.isEmpty()) IllgramTasks.replies.remove().run();
        assert callbacks == 1 && result.isEmpty();
    }
}
"""
