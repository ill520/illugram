// SPDX-License-Identifier: GPL-2.0-or-later
// Synthetic Android/Mercurygram fixtures adapted from the 22a offline checks.
// test_recall.py inserts the production classes at compile time.
package org.fluxgram.ui;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.fluxgram.core.DraftBook;
import org.fluxgram.ui.RecallProbe.RecallSettings.State;
import org.fluxgram.ui.RecallProbe.RecallVault.Row;
import static org.fluxgram.ui.RecallProbe.PrivateRecalls.*;

public final class RecallProbe {
    static final class UiText {
        static boolean english;
        static String pick(String zh, String en) { return english ? en : zh; }
        static String suffix(long n, String zh, String one, String other) { return pick(zh, n == 1 ? one : other); }
    }
    // PRODUCTION_CLASSES

    static class Executors {
        static Executor newSingleThreadExecutor() { return IO_QUEUE::add; }
    }

    // Stand in for the device provider only. DraftFiles uses the JDK AES/GCM cipher.
    static class KeyStore {
        static final Map<String, SecretKey> keys = new HashMap<>();
        static boolean rejectErase;
        static KeyStore getInstance(String provider) {
            if (!provider.equals("AndroidKeyStore")) throw new AssertionError(provider);
            return new KeyStore();
        }
        void load(Object params) {}
        SecretKey getKey(String alias, Object password) { return keys.get(alias); }
        boolean containsAlias(String alias) { return keys.containsKey(alias); }
        void deleteEntry(String alias) throws IOException {
            if (rejectErase) throw new IOException("simulated unavailable store");
            keys.remove(alias);
        }
    }

    static class KeyGenerator {
        String alias;
        static KeyGenerator getInstance(String algorithm, String provider) {
            if (!algorithm.equals("AES") || !provider.equals("AndroidKeyStore"))
                throw new AssertionError(algorithm);
            return new KeyGenerator();
        }
        void init(KeyGenParameterSpec spec) { alias = spec.alias; }
        SecretKey generateKey() throws GeneralSecurityException {
            javax.crypto.KeyGenerator generator = javax.crypto.KeyGenerator.getInstance("AES");
            generator.init(256);
            SecretKey key = generator.generateKey();
            if (KeyStore.keys.putIfAbsent(alias, key) != null) throw new AssertionError("key replaced");
            return key;
        }
    }

    static class KeyProperties {
        static final int PURPOSE_ENCRYPT = 1, PURPOSE_DECRYPT = 2;
        static final String KEY_ALGORITHM_AES = "AES", BLOCK_MODE_GCM = "GCM",
                ENCRYPTION_PADDING_NONE = "NoPadding";
    }
    static class KeyGenParameterSpec {
        String alias;
        static class Builder {
            final KeyGenParameterSpec spec = new KeyGenParameterSpec();
            Builder(String alias, int purposes) { spec.alias = alias; }
            Builder setBlockModes(String mode) { return this; }
            Builder setEncryptionPaddings(String padding) { return this; }
            Builder setKeySize(int size) { return this; }
            KeyGenParameterSpec build() { return spec; }
        }
    }
    static class AtomicFile {
        static Path watchedEdit;
        static int editReads;
        public static boolean rejectCommit;
        static boolean rejectMarker;
        static int failMarkerRead;
        static int rejectNext;
        static Runnable onReject;
        static Runnable onMarker;
        static final List<Integer> attempts = new ArrayList<>();
        private final File base, next;
        public AtomicFile(File base) { this.base = base; next = new File(base + ".new"); }
        boolean pendingFile(){
            return base.getParentFile().getParentFile().getName().equals("pending");
        }
        boolean markerFile(){return !pendingFile() && base.getName().endsWith(".data");}
        public FileInputStream openRead() throws IOException {
            if (base.toPath().equals(watchedEdit)) editReads++;
            if (markerFile() && failMarkerRead > 0 && --failMarkerRead == 0)
                throw new IOException("模拟记录提交后回读失败");
            return new FileInputStream(base);
        }
        public FileOutputStream startWrite() throws IOException { return new FileOutputStream(next); }
        public void finishWrite(FileOutputStream out) throws IOException {
            out.close();
            if (!pendingFile()) attempts.add(Integer.parseInt(base.getParentFile().getName()));
            if (rejectNext > 0) {
                rejectNext--;
                if (onReject != null) onReject.run();
                throw new IOException("模拟单条写入失败");
            }
            if (rejectCommit || rejectMarker && markerFile())
                throw new IOException("模拟提交失败");
            Files.move(next.toPath(), base.toPath(), StandardCopyOption.REPLACE_EXISTING);
            if (onMarker != null && markerFile()) onMarker.run();
        }
        public void failWrite(FileOutputStream out) throws IOException {
            out.close();
            Files.deleteIfExists(next.toPath());
        }
        public void delete() throws IOException {
            Files.deleteIfExists(base.toPath());
            Files.deleteIfExists(next.toPath());
            Files.deleteIfExists(Path.of(base + ".bak"));
        }
    }

    static Deque<Runnable> IO_QUEUE = new ArrayDeque<>(), UI = new ArrayDeque<>(), DB = new ArrayDeque<>();
    static void drain() {
        int n = 0;
        while (!DB.isEmpty() || !UI.isEmpty() || !IO_QUEUE.isEmpty()) {
            if (++n > 2000) throw new AssertionError("queue did not quiesce");
            if (!DB.isEmpty()) DB.remove().run();
            else if (!UI.isEmpty()) UI.remove().run();
            else IO_QUEUE.remove().run();
        }
    }
    static class TLRPC {
        static class Update {}
        static class TL_messages_deleteHistory { Object peer; int flags, min_date, max_date; boolean revoke; }
        static class TL_messages_affectedHistory { int pts, pts_count, offset; }
        static class User {
            long id;
            boolean min, restricted, deleted, self, bot;
            User(long id) { this.id = id; }
        }
        static class UserFull {
            long id;
            int ttl_period;
            boolean noforwards_my_enabled, noforwards_peer_enabled;
            UserFull(long id) { this.id = id; }
        }
        static class Dialog { int ttl_period; }
        static class Chat {
            long id;
            boolean min, noforwards, restricted, monoforum, forum, left, kicked, megagroup;
            Object migrated_to;
            List<Object> restriction_reason = new ArrayList<>();
        }
        static class TL_chat extends Chat {}
        static class TL_channel extends Chat {}
        static class ChatFull {
            long id;
            int available_min_id;
            int ttl_period;
            static ChatFull TLdeserialize(NativeByteBuffer b, int type, boolean strict) { return b.info; }
        }
        static class Peer { long user_id, chat_id, channel_id; }
        static class TL_peerChannel extends Peer {}
        static class TL_peerUser extends Peer { TL_peerUser(long id) { user_id = id; } }
        static class TL_peerChat extends Peer {}
        static class DocumentAttribute { String file_name; }
        static class TL_documentAttributeFilename extends DocumentAttribute {}
        static class Document {
            String file_name;
            List<DocumentAttribute> attributes = new ArrayList<>();
        }
        static class MessageMedia {
            Document document;
            int ttl_seconds, syntheticKind;
            boolean spoiler;
            byte[] cached;
        }
        static class TL_messageMediaEmpty extends MessageMedia {}
        static class TL_messageMediaPhoto extends MessageMedia {}
        static class MessageEntity {}
        static class TL_messageEntitySpoiler extends MessageEntity {}
        static class Message {
            static Message TLdeserialize(NativeByteBuffer b, int type, boolean strict) { return b.m; }
            int id, date, send_state, ttl_period, ttl, destroyTime, expire_date, quick_reply_shortcut_id;
            long dialog_id, destroyTimeMillis, grouped_id, via_bot_id, via_business_bot_id, paid_message_stars;
            boolean out, post, noforwards, from_scheduled, offline, paid_suggested_post_stars, paid_suggested_post_ton;
            int edit_date, report_delivery_until_date, schedule_repeat_period;
            Object suggested_post;
            Peer from_id, peer_id, saved_peer_id, guestchat_via_from;
            Object action, fwd_from, reply_markup, rich_message;
            MessageMedia media;
            String message;
            List<Object> restriction_reason = new ArrayList<>();
            List<MessageEntity> entities = new ArrayList<>();
        }
        static class TL_message extends Message {}
        static class TL_messageService extends Message {}
        // The real secret constructors inherit from the normal message class.
        static class TL_message_secret extends TL_message {}
        static class TL_message_secret_layer72 extends TL_message {}
        static class TL_message_secret_old extends TL_message_secret {}
    }
    static class ChatObject {
        static boolean isNotInChat(TLRPC.Chat chat) { return chat.left; }
        static boolean isKickedFromChat(TLRPC.Chat chat) { return chat.kicked; }
        static boolean isChannel(TLRPC.Chat chat) { return chat instanceof TLRPC.TL_channel; }
    }
    static class DialogObject {
        static boolean isChatDialog(long id) { return id < 0; }
        static boolean isUserDialog(long id) { return id > 0 && (id & (3L << 61)) == 0; }
    }
    static class UserObject {
        static final long VERIFY = 489000, OAUTH = 489001;
        static boolean isDeleted(TLRPC.User u) { return u.deleted; }
        static boolean isUserSelf(TLRPC.User u) { return u.self; }
        static boolean isBot(TLRPC.User u) { return u.bot; }
        static boolean isAnonymous(TLRPC.User u) { return u.id == 2666000; }
        static boolean isReplyUser(TLRPC.User u) { return u.id == 708513 || u.id == 1271266957; }
        static boolean isService(long id) { return id == 333000 || id == 777000 || id == 42777; }
    }
    static class MgVaultCrypto {
        static boolean isVaultMessage(String text) { return text.startsWith("mgv1:"); }
    }

    static Runnable afterCommit;
    static class SharedPreferences {
        Map<String, String> values = new HashMap<>();
        Map<String, String> disk = new HashMap<>();
        boolean fail, alwaysFail, unavailable;
        int failAfter = -1;
        boolean contains(String k) {
            if (unavailable) throw new IllegalStateException("unavailable preferences");
            return values.containsKey(k);
        }
        String getString(String k, String d) { return values.getOrDefault(k, d); }
        Map<String, String> getAll() { return new HashMap<>(values); }
        Editor edit() { return new Editor(); }
        class Editor {
            Map<String, String> changes = new HashMap<>();
            Editor remove(String k) { changes.put(k, null); return this; }
            Editor putString(String k, String v) { changes.put(k, v); return this; }
            void apply() { changes.forEach((k, v) -> { if (v == null) values.remove(k); else values.put(k, v); }); }
            boolean commit() {
                apply();
                if (alwaysFail) return false;
                if (failAfter >= 0) {
                    if (failAfter == 0) return false;
                    failAfter--;
                }
                boolean result = !fail;
                fail = false;
                if (result) {
                    disk.clear();
                    disk.putAll(values);
                    if (afterCommit != null) {
                        Runnable next = afterCommit;
                        afterCommit = null;
                        next.run();
                    }
                }
                return result;
            }
        }
    }
    static class Context {
        static final int MODE_PRIVATE = 0;
        File getNoBackupFilesDir() { return new File("records"); }
        SharedPreferences journal = new SharedPreferences();
        SharedPreferences choices = new SharedPreferences();
        SharedPreferences getSharedPreferences(String n, int m) {
            return n.equals("illgram_recall_v1_choices") ? choices : journal;
        }
    }
    static class ApplicationLoader {
        static Context applicationContext = new Context();
        static boolean mainInterfacePaused;
    }
    static class SharedConfig { static boolean appLocked, isWaitingForPasscodeEnter; }
    static class RecallInstall {
        static boolean first;
        static boolean fresh() { return first; }
    }
    // 文件队列等待复核期间，存储和主线程仍按各自的先后顺序运行。
    static final Deque<Runnable> delayed = new ArrayDeque<>();
    static Deque<Runnable> stall;
    static int timeouts;
    static void post(Deque<Runnable> queue, Runnable task) {
        queue.add(task);
        if (task instanceof java.util.concurrent.FutureTask<?> check) {
            // 保持回调排队，生产代码真实触发 FutureTask.get 的超时。
            if (queue == stall) {
                stall = null;
                timeouts++;
                return;
            }
            while (!check.isDone()) queue.remove().run();
        }
    }
    static class AndroidUtilities {
        static void runOnUIThread(Runnable r) { post(UI,r); }
        static void runOnUIThread(Runnable r, long delay) {
            if (delay <= 0) post(UI,r); else delayed.add(r);
        }
    }
    static class SystemClock {
        static long elapsed=110000;
        static long elapsedRealtime() { return elapsed; }
    }
    static class Build { static class VERSION { static int SDK_INT = 34; } }
    static class Toast {
        static final int LENGTH_SHORT = 0;
        static String last = "";
        static Toast makeText(Context c, String msg, int d) { last = msg; return new Toast(); }
        static int shown;
        void show() { shown++; }
    }
    static class UserConfig {
        static final int MAX_ACCOUNT_COUNT = 8;
        static int selectedAccount = 0, loginTime = 1;
        static UserConfig[] owners = { new UserConfig(41), new UserConfig(42) };
        long uid;
        SharedPreferences prefs = new SharedPreferences();
        UserConfig(long n) { uid = n; }
        boolean loaded = true;
        boolean isConfigLoaded() { return loaded; }
        long getClientUserId() { return uid; }
        static boolean isValidAccount(int i) { return i >= 0 && i < owners.length; }
        static UserConfig getInstance(int i) { return owners[i]; }
        SharedPreferences getPreferences() { return prefs; }
    }
    static class FluxHost {
        static boolean visible = true;
        static boolean account(int i) { return visible && UserConfig.owners[i].uid > 0; }
        static boolean dialog(int i, long id) { return account(i) && id != 0; }
    }
    static class ConnectionsManager {
        static boolean test;
        static ConnectionsManager getInstance(int i) { return new ConnectionsManager(); }
        boolean isTestBackend() { return test; }
        int getCurrentTime() { return 100; }
    }
    static class IllgramMenuActivity {
        int slot = 0;
        boolean attached = true;
        AlertDialog dialog;
        boolean allowPrivateCopies() { return attached && slot == UserConfig.selectedAccount && dialog == null; }
        boolean canFinishEnabling() { return allowPrivateCopies(); }
        boolean ownsPrivateDialog(AlertDialog d) { return attached && dialog == d && slot == UserConfig.selectedAccount; }
        int getCurrentAccount() { return slot; }
        Context getParentActivity() { return ApplicationLoader.applicationContext; }
        AlertDialog getVisibleDialog() { return dialog; }
        void setVisibleDialog(AlertDialog d) { dialog = d; }
        AlertDialog showDialog(AlertDialog d) { return showDialog(d, null); }
        boolean refusesPages;
        RecallPage opened;
        boolean presentFragment(RecallPage page) {
            if (refusesPages) return false;
            page.slot = slot;
            opened = page;
            return true;
        }
        AlertDialog showDialog(AlertDialog d, java.util.function.Consumer<AlertDialog> closed) {
            d.owner = this;
            d.closed = closed;
            return dialog = d;
        }
    }
    static class UniversalAdapter {}
    static class View {}
    static class UItem {
        int id;
        String kind;
        CharSequence text;
        boolean checked, danger;
        static UItem of(String kind, int id, CharSequence text) {
            UItem item = new UItem();
            item.kind = kind; item.id = id; item.text = text;
            return item;
        }
        static UItem asCheck(int id, CharSequence text) { return of("check", id, text); }
        static UItem asButton(int id, CharSequence text) { return of("button", id, text); }
        static UItem asHeader(CharSequence text) { return of("header", 0, text); }
        static UItem asShadow(CharSequence text) { return of("shadow", 0, text); }
        UItem setChecked(boolean on) { checked = on; return this; }
        UItem red() { danger = true; return this; }
    }
    // 行内容和点击分发取自正式页面，列表控件由整体编译和真机覆盖。
    static class RecallPage extends IllgramMenuActivity {
        int refreshed;
        RecallPage(IllgramMenuActivity source) {}
        void refresh() { refreshed++; }
        List<UItem> rows() { ArrayList<UItem> rows = new ArrayList<>(); fill(rows, null); return rows; }
        void press(CharSequence text) {
            for (UItem row : rows()) if (text.equals(row.text)) { click(row, null, 0, 0, 0); return; }
            throw new AssertionError("没有这一行 " + text);
        }
        // RECALL_PAGE
    }
    static class AlertDialog {
        static int ALERT_TYPE_MESSAGE = 1;
        interface Click { void run(AlertDialog d, int which); }
        String posLabel;
        Click pos, neutral;
        java.util.function.Consumer<AlertDialog> closed;
        static class Builder {
            AlertDialog box;
            Builder(Context c) { box = new AlertDialog(c, 1); }
            void setTitle(String t) {}
            void setNegativeButton(String t, Click c) {}
            void setNeutralButton(String t, Click c) { box.neutral = c; }
            AlertDialog create() { return box; }
        }
        IllgramMenuActivity owner;
        AlertDialog(Context c, int kind) {}
        void setTitle(String t) {} void setMessage(String m) {}
        void setPositiveButton(String t, Click c) { pos = c; posLabel = t; }
        void setNegativeButton(String t, Click c) {}
        void setNeutralButton(String t, Click c) { neutral = c; }
        void click(Click c) { if (c != null) c.run(this, 1); dismiss(); }
        boolean isShowing() { return owner != null && owner.dialog == this; }
        void dismiss() {
            if (owner.dialog != this) return;
            if (closed != null) closed.accept(this);
            if (owner.dialog == this) owner.dialog = null;
        }
    }
    static class TL_update {
        static class TL_updateChannel extends TLRPC.Update { long channel_id; }
        static class TL_updateChat extends TLRPC.Update { long chat_id; }
        static class TL_updatePeerHistoryTTL extends TLRPC.Update { TLRPC.Peer peer; }
    }
    static class MessageObject {
        TLRPC.Message messageOwner;
        int type;
        int currentAccount;
        boolean mgDeletedGhost;
        boolean scheduled, isRestrictedMessage;
        String mgVaultText;
        MessageObject(TLRPC.Message m) { messageOwner = m; }
        int getId() { return messageOwner.id; }
        long getDialogId() { return getPeerId(messageOwner.peer_id); }
        static boolean isEphemeral(TLRPC.Message m) { return m.id == 999001; }
        static long getPeerId(TLRPC.Peer p) { return p == null ? 0 : p.user_id - p.channel_id - p.chat_id; }
    }
    static class MessagesController {
        static TLRPC.UserFull info = new TLRPC.UserFull(PEER);
        static TLRPC.User user;
        static boolean coldUser;
        static final Map<Long, TLRPC.Dialog> dialogs_dict = new HashMap<>();
        static TLRPC.Chat chat;
        static TLRPC.ChatFull full;
        TLRPC.Chat getChat(long id) { return chat; }
        TLRPC.ChatFull getChatFull(long id) { return full; }
        static MessagesController getInstance(int i) { return new MessagesController(); }
        TLRPC.User getUser(long p) { return coldUser ? null : user == null ? new TLRPC.User(p) : user; }
        TLRPC.UserFull getUserFull(long p) { return info; }
    }
    static class NativeByteBuffer {
        TLRPC.Message m;
        TLRPC.ChatFull info;
        int readInt32(boolean strict) { return 1; }
        void reuse() {}
    }
    static class SQLiteCursor {
        Iterator<TLRPC.Message> rows;
        TLRPC.Message next;
        SQLiteCursor(List<TLRPC.Message> list) { rows = list.iterator(); }
        boolean next() { if (!rows.hasNext()) return false; next = rows.next(); return true; }
        int intValue(int i) { return next.id; }
        long longValue(int i) { return MessageObject.getPeerId(next.peer_id); }
        NativeByteBuffer byteBufferValue(int i) { NativeByteBuffer b = new NativeByteBuffer(); b.m = next; b.info = MessagesStorage.full; return b; }
        void dispose() {}
    }
    static class MessagesStorage {
        static final MessagesStorage database = new MessagesStorage();
        static Map<Integer, TLRPC.Message> messages = new HashMap<>();
        static int queries, dialogTtl;
        static TLRPC.Chat chat;
        static TLRPC.ChatFull full;
        TLRPC.Chat getChat(long id) { return chat; }
        static boolean missing;
        static MessagesStorage getInstance(int slot) { return database; }
        MessagesStorage getDatabase() { return this; }
        MessagesStorage getStorageQueue() { return this; }
        boolean postRunnable(Runnable r) { post(DB,r); return true; }
        TLRPC.User getUser(long p) { return new TLRPC.User(p); }
        List<TLRPC.UserFull> loadUserInfos(HashSet<Long> peers) {
            return missing?List.of():List.of(new TLRPC.UserFull(peers.iterator().next()));
        }
        SQLiteCursor queryFinalized(String sql) {
            queries++;
            if (sql.startsWith("SELECT 1 FROM dialogs WHERE did=") && sql.endsWith(" AND ttl_period=0"))
                return new SQLiteCursor(dialogTtl == 0 ? List.of(new TLRPC.Message()) : List.of());
            if (sql.startsWith("SELECT info FROM chat_settings_v2 WHERE uid="))
                return new SQLiteCursor(full == null ? List.of() : List.of(new TLRPC.Message()));
            if (!sql.contains("AND out=0") || !sql.contains("ttl=0")
                    || !(sql.contains("is_channel=0") || sql.matches(".*is_channel=[1-9][0-9]* AND uid=-[1-9][0-9]* .*") || sql.contains(" AND uid=")))
                throw new AssertionError("scope");
            String ids = sql.substring(sql.indexOf("IN(") + 3, sql.indexOf(")"));
            List<TLRPC.Message> result = new ArrayList<>();
            for (String id : ids.split(",")) {
                TLRPC.Message m = messages.get(Integer.valueOf(id));
                if (m != null) result.add(m);
            }
            return new SQLiteCursor(result);
        }
    }

    static final long SELF = 41, SECRET = (1L << 62) | 9, FOLDER = (1L << 61) | 7;
    static final int SINCE = 100;
    static int total;
    static final List<String> failed = new ArrayList<>();
    static void check(String label, boolean expected, boolean actual) {
        total++;
        if (expected != actual) failed.add(label + " expected " + expected + ", got " + actual);
    }
    static TLRPC.Message inbound(TLRPC.Message m, long peer) {
        m.id = 17;
        m.date = SINCE + 1;
        m.peer_id = new TLRPC.TL_peerUser(peer);
        m.from_id = new TLRPC.TL_peerUser(peer);
        m.message = "示例文字";
        return m;
    }
    static void message(String label, boolean expected, Consumer<TLRPC.Message> edit) {
        TLRPC.Message m = inbound(new TLRPC.TL_message(), PEER);
        edit.accept(m);
        check(label, expected, plain(SELF, PEER, SINCE, m));
    }
    static void peer(String label, Consumer<TLRPC.User> edit, Consumer<TLRPC.UserFull> policy) {
        TLRPC.User u = new TLRPC.User(PEER);
        TLRPC.UserFull f = new TLRPC.UserFull(PEER);
        edit.accept(u);
        policy.accept(f);
        check(label, false, normalPeer(SELF, PEER, u, f));
    }
    static void coldPrivate() throws Exception {
        toggle();
        toggle(3);
        State s = RecallSettings.active(0);
        MessagesController.info = null;
        // SQLite has the matching ordinary user, policy and dialog. No chat was opened yet.
        capture(event(41, 41));
        drain();
        ok(s.files().get(PEER, 41) != null, "cold private deletion was dropped without live UserFull");
        ok(history(Set.of()).equals(List.of(41)), "cold private copy did not load");
        MessagesController.coldUser = true;
        capture(event(53, 53)); drain();
        ok(s.files().get(PEER, 53) != null, "cold UI user must not override validated database user");
        MessagesController.coldUser = false;
        event(42, 42);
        TLRPC.Message replacement = new TLRPC.TL_message();
        replacement.id = 42;
        replacement.peer_id = new TLRPC.TL_peerUser(PEER);
        replacement.date = 143;
        replacement.edit_date = 150;
        replacement.message = "编辑后";
        PrivateRecalls.beforeEdits(0, PEER, List.of(replacement), null, null);
        drain();
        ok(s.files().edits(PEER, 42).size() == 1, "cold edit not captured");
        ok(s.files().edits(PEER, 42).get(0).text.equals("合成文本42"), "cold edit replaced original");
        TLRPC.Dialog dialog = new TLRPC.Dialog();
        dialog.ttl_period = 30;
        MessagesController.dialogs_dict.put(PEER, dialog);
        capture(event(43, 43)); drain();
        ok(s.files().get(PEER, 43) == null, "live dialog TTL ignored");
        dialog.ttl_period = 0;
        MessagesStorage.dialogTtl = 30;
        capture(event(44, 44)); drain();
        ok(s.files().get(PEER, 44) == null, "stored dialog TTL ignored");
        MessagesStorage.dialogTtl = 0;
        PrivateRecalls.RemoteIds batch = event(45, 47);
        MessagesStorage.messages.get(45).noforwards = true;
        MessagesStorage.messages.get(46).ttl = 10;
        MessagesStorage.messages.get(47).ttl_period = 10;
        capture(batch); drain();
        for (int id = 45; id <= 47; id++)
            ok(s.files().get(PEER, id) == null, "restricted cold message "+id);
        MessagesStorage.missing = true;
        capture(event(48, 48)); drain();
        ok(s.files().get(PEER, 48) == null, "no stored policy and no live policy");
        MessagesStorage.missing = false;
        MessagesController.user = new TLRPC.User(PEER);
        MessagesController.user.bot = true;
        capture(event(49, 49)); drain();
        ok(s.files().get(PEER, 49) == null, "live bot accepted without UserFull");
        MessagesController.user = null;
        MessagesController.info = new TLRPC.UserFull(PEER + 1);
        capture(event(54, 54)); drain();
        ok(s.files().get(PEER, 54) == null, "wrong live profile");
        MessagesController.info = new TLRPC.UserFull(PEER);
        MessagesController.info.noforwards_my_enabled = true;
        capture(event(50, 50)); drain();
        ok(s.files().get(PEER, 50) == null, "live noforwards ignored after load");
        MessagesController.info = null;
        capture(event(51, 51)); drain();
        ok(s.files().get(PEER, 51) == null, "eviction forgot known protection");
        MessagesController.info = new TLRPC.UserFull(PEER);
        capture(event(52, 52)); drain();
        ok(s.files().get(PEER, 52) != null, "fresh unprotected profile did not restore capture");
    }

    static void eligibility() {
        TLRPC.User u = new TLRPC.User(PEER);
        TLRPC.UserFull f = new TLRPC.UserFull(PEER);
        check("normal user", true, normalPeer(SELF, PEER, u, f));
        check("inactive account", false, normalPeer(0, PEER, u, f));
        check("unknown user", false, normalPeer(SELF, PEER, null, f));
        check("unknown policy", false, normalPeer(SELF, PEER, u, null));
        for (long id : new long[]{SELF, 0, -8, SECRET, FOLDER, 333000, 777000, 42777,
                                  708513, 1271266957, 2666000, 489000, 489001}) {
            check("excluded peer " + id, false, normalPeer(SELF, id,
                    new TLRPC.User(id), new TLRPC.UserFull(id)));
        }
        peer("wrong user", x -> x.id++, x -> {});
        peer("wrong policy", x -> {}, x -> x.id++);
        peer("minimal user", x -> x.min = true, x -> {});
        peer("restricted user", x -> x.restricted = true, x -> {});
        peer("deleted user", x -> x.deleted = true, x -> {});
        peer("self flag", x -> x.self = true, x -> {});
        peer("bot", x -> x.bot = true, x -> {});
        peer("dialog auto-delete", x -> {}, x -> x.ttl_period = 86400);
        peer("my content protection", x -> {}, x -> x.noforwards_my_enabled = true);
        peer("peer content protection", x -> {}, x -> x.noforwards_peer_enabled = true);

        message("ordinary inbound", true, m -> {});
        message("implicit sender", true, m -> m.from_id = null);
        message("empty media", true, m -> { m.media = new TLRPC.TL_messageMediaEmpty(); m.dialog_id = PEER; });
        message("explicit recipient", true, m -> m.peer_id.user_id = SELF);
        message("4096", true, m -> m.message = "字".repeat(4096));
        message("4097", false, m -> m.message = "字".repeat(4097));
        check("null message", false, plain(SELF, PEER, SINCE, null));
        TLRPC.Message regular = inbound(new TLRPC.TL_message(), PEER);
        check("disabled", false, plain(SELF, PEER, 0, regular));
        check("logged out", false, plain(0, PEER, SINCE, regular));
        for (long id : new long[]{SELF, 0, -8, SECRET, FOLDER}) {
            check("excluded dialog " + id, false, plain(SELF, id, SINCE, inbound(new TLRPC.TL_message(), id)));
        }
        for (TLRPC.Message m : new TLRPC.Message[]{new TLRPC.TL_messageService(),
                new TLRPC.TL_message_secret(), new TLRPC.TL_message_secret_layer72(),
                new TLRPC.TL_message_secret_old()}) {
            check("wrong constructor " + m.getClass().getSimpleName(), false,
                    plain(SELF, PEER, SINCE, inbound(m, PEER)));
        }
        message("before opt-in", false, m -> m.date = SINCE - 1);
        message("same second", false, m -> m.date = SINCE);
        message("local id", false, m -> m.id = -1);
        message("outbound", false, m -> m.out = true);
        message("sending", false, m -> m.send_state = 1);
        message("post", false, m -> m.post = true);
        message("service action", false, m -> m.action = new Object());
        message("protected", false, m -> m.noforwards = true);
        message("auto-delete", false, m -> m.ttl_period = 60);
        message("TTL", false, m -> m.ttl = 5);
        message("destroy seconds", false, m -> m.destroyTime = 1100);
        message("destroy millis", false, m -> m.destroyTimeMillis = 1100000);
        message("expiry", false, m -> m.expire_date = 1100);
        message("saved", false, m -> m.saved_peer_id = m.peer_id);
        message("album", false, m -> m.grouped_id = 7);
        message("forwarded", false, m -> m.fwd_from = new Object());
        message("via bot", false, m -> m.via_bot_id = 1);
        message("business bot", false, m -> m.via_business_bot_id = 1);
        message("guest", false, m -> m.guestchat_via_from = m.from_id);
        message("quick reply", false, m -> m.quick_reply_shortcut_id = 1);
        message("paid", false, m -> m.paid_message_stars = 1);
        message("markup", false, m -> m.reply_markup = new Object());
        message("rich text", false, m -> m.rich_message = new Object());
        message("media", false, m -> m.media = new TLRPC.MessageMedia());
        message("expiring empty media", false, m -> {
            m.media = new TLRPC.TL_messageMediaEmpty();
            m.media.ttl_seconds = 3;
        });
        message("restricted", false, m -> m.restriction_reason.add(new Object()));
        message("null text", false, m -> m.message = null);
        message("empty text", false, m -> m.message = "");
        message("vault text", false, m -> m.message = "mgv1:example");
        message("wrong dialog", false, m -> m.dialog_id = PEER + 1);
        message("missing peer", false, m -> m.peer_id = null);
        message("group peer", false, m -> m.peer_id = new TLRPC.TL_peerChat());
        message("group sender", false, m -> m.from_id = new TLRPC.TL_peerChat());
        message("different sender", false, m -> m.from_id.user_id++);
        message("wrong recipient", false, m -> m.peer_id.user_id++);
        message("ambiguous self", false, m -> { m.from_id = null; m.peer_id.user_id = SELF; });
        message("spoiler", false, m -> m.entities.add(new TLRPC.TL_messageEntitySpoiler()));

        if (!failed.isEmpty()) throw new AssertionError(failed);
    }

    static int n;
    static void ok(boolean v, String why) { n++; if (!v) throw new AssertionError(why); }
    static final long PEER = 72;
    static final IllgramMenuActivity menu = new IllgramMenuActivity();
    static void toggle() { toggle(0); }
    static void toggle(int index) {
        RecallSettings.toggle(menu, index, null);
        drain();
    }
    static PrivateRecalls.RemoteIds event(int first, int last) {
        PrivateRecalls.RemoteIds batch = new PrivateRecalls.RemoteIds();
        for (int id = first; id <= last; ++id) {
            TLRPC.Message m = new TLRPC.TL_message();
            m.id = id;
            m.peer_id = new TLRPC.TL_peerUser(PEER);
            m.date = 101 + id;
            m.message = "合成文本" + id;
            batch.add(id);
            MessagesStorage.messages.put(id, m);
        }
        return batch;
    }
    static List<Integer> history(Set<Integer> present) {
        List<Integer> ids = new ArrayList<>();
        PrivateRecalls.load(0, PEER, 1, Integer.MAX_VALUE, present, rows -> {
            ok(!rows.isEmpty() && rows.size() <= 24, "bounded UI work");
            for (Row row : rows) ids.add(row.id);
            return true;
        });
        drain();
        return ids;
    }
    static void capture(PrivateRecalls.RemoteIds batch) {
        PrivateRecalls.beforeDeletion(0, batch, null, null);
    }
    static void clear() {
        RecallSettings.confirmErase(menu, null);
        ok(menu.dialog.posLabel.equals("确认清除"), "destructive confirmation");
        menu.dialog.click(menu.dialog.pos);
        drain();
    }
    static void lifecycle() throws Exception {
        capture(event(1, 2));
        drain();
        ok(!PrivateRecalls.enabled(0) && MessagesStorage.queries == 0, "升级缺记录，选择前不得保存");
        RecallSettings.confirmErase(menu, null);
        ok(menu.dialog == null, "没有副本时不提供清除");
        UserConfig.selectedAccount = 1;
        toggle();
        ok(KeyStore.keys.isEmpty(), "切换账号后旧页面的开关不生效");
        UserConfig.selectedAccount = 0;
        RecallSettings.toggle(menu, 0, null);
        UserConfig.selectedAccount = 1;
        drain();
        ok(RecallSettings.active(0) == null, "准备期间切换账号不开启");
        UserConfig.selectedAccount = 0;
        toggle();
        ok(PrivateRecalls.enabled(0) && !PrivateRecalls.enabled(1), "one account");
        String original = RecallSettings.active(0).epoch;
        UserConfig.getInstance(0).prefs.unavailable = true;
        capture(event(1, 1));
        drain();
        ok(!PrivateRecalls.enabled(0) && MessagesStorage.queries == 0, "failed settings read must leave deletion untouched");
        UserConfig.getInstance(0).prefs.unavailable = false;
        ok(PrivateRecalls.enabled(0), "usable again without changing the saved switch");
        UserConfig.loginTime = 200;
        ok(original.equals(RecallSettings.active(0).epoch), "reordered");
        ConnectionsManager.test = true;
        ok(!PrivateRecalls.enabled(0), "test backend isolated");
        ConnectionsManager.test = false;
        FluxHost.visible = false;
        ok(!PrivateRecalls.enabled(0), "hidden");
        FluxHost.visible = true;
        PrivateRecalls.beforeDeletion(0, new ArrayList<>(List.of(1)), null, null);
        drain();
        ok(MessagesStorage.queries == 0, "local delete");
        PrivateRecalls.RemoteIds batch = event(1, 2);
        MessagesStorage.messages.get(2).ttl = 1;
        MessageObject item = new MessageObject(MessagesStorage.messages.get(1));
        capture(batch);
        drain();
        ok(PrivateRecalls.live(0, PEER, batch, item) != null, "live inline");
        ok(PrivateRecalls.live(1, PEER, batch, item) == null, "slot binding");
        ok(PrivateRecalls.live(0, PEER+1, batch, item) == null, "peer binding");
        ok(PrivateRecalls.live(0, PEER, new ArrayList<>(batch), item) == null, "local event cannot acquire marker");
        MessagesStorage.messages.clear();
        ok(history(Set.of()).equals(List.of(1)), "reopen without originals");
        toggle();
        ok(history(Set.of()).isEmpty() && !PrivateRecalls.enabled(0), "hidden after disable");
        ok(PrivateRecalls.live(0, PEER, batch, item) == null, "old batch revoked");
        int queries = MessagesStorage.queries;
        capture(event(8, 9));
        drain();
        ok(MessagesStorage.queries == queries, "disabled switch prevents capture");
        toggle();
        ok(history(Set.of()).equals(List.of(1)), "recover on re-enable");
        MessagesStorage.missing = true;
        capture(event(3, 3));
        drain();
        MessagesStorage.missing = false;
        TL_update.TL_updatePeerHistoryTTL ttl = new TL_update.TL_updatePeerHistoryTTL();
        ttl.peer = new TLRPC.TL_peerUser(PEER);
        PrivateRecalls.beforeDeletion(0, event(4, 4), List.of(ttl), null);
        PrivateRecalls.beforeDeletion(0, event(5, 5), null, List.of(item.messageOwner));
        drain();
        ok(history(Set.of()).equals(List.of(1)), "unknown info, TTL and protection changes");
        TLRPC.UserFull protectedInfo = new TLRPC.UserFull(PEER);
        protectedInfo.noforwards_peer_enabled = true;
        capture(event(6, 6));
        DB.remove().run();
        MessagesController.info = protectedInfo;
        drain();
        ok(history(Set.of()).isEmpty(), "protection between storage and UI");
        MessagesController.info = null;
        PrivateRecalls.beforeDeletion(0, event(11, 11), null, List.of(item.messageOwner));
        drain();
        capture(event(12, 12));
        drain();
        ok(history(Set.of()).isEmpty(), "unknown current privacy hides cached copies");
        MessagesController.info = new TLRPC.UserFull(PEER);
        ok(history(Set.of()).equals(List.of(1)), "blocked row not written");
        ok(RecallSettings.active(0).files().get(PEER, 12) == null, "old cached policy is not consent");
        capture(event(7, 7));
        PrivateRecalls.remove(0, PEER, null);
        drain();
        ok(history(Set.of()).isEmpty(), "clear behind pending lookup");
        capture(event(1, 243));
        drain();
        List<Integer> all = history(Set.of(11, 12));
        ok(all.size() == 241 && all.contains(243) && !all.contains(11), "past 200 and skip existing");
        PrivateRecalls.removeRange(0, PEER, 102, 103);
        drain();
        PrivateRecalls.remove(0, PEER, Set.of(243));
        drain();
        List<Integer> after = history(Set.of());
        ok(after.size() == 240 && !after.contains(1) && !after.contains(2) && !after.contains(243), "inclusive range and one");
        int[] calls = {0 };
        PrivateRecalls.load(0, PEER, 7, 230, Set.of(), rows -> { calls[0]++; return false; }); drain();
        ok(calls[0] == 1, "page cancellation");
        RecallSettings.confirmErase(menu, null);
        toggle(1);
        ok(RecallSettings.active(0).groups == 0, "确认框打开时开关不生效");
        menu.dialog.dismiss();
        ok(PrivateRecalls.enabled(0), "cancel clear");
        UserConfig.getInstance(0).prefs.fail = true;
        toggle();
        ok(!PrivateRecalls.enabled(0) && Toast.last.contains("未能保存"), "failed switch commit");
        toggle();
        ok(PrivateRecalls.enabled(0), "retry");
        UserConfig.getInstance(0).prefs.values.put(RecallSettings.KEY, "invalid");
        ok(!PrivateRecalls.enabled(0) && RecallSettings.status(0).epoch.equals(original), "bad settings keep erase handle");
        Path saved = record(RecallSettings.status(0), 4);
        KeyStore.rejectErase = true;
        clear();
        ok(!PrivateRecalls.enabled(0) && RecallSettings.cleanup().contains(original), "pending cleanup");
        ok(Files.exists(saved), "failed erasure still pending");
        KeyStore.rejectErase = false;
        RecallSettings.resumeCleanup();
        drain();
        ok(KeyStore.keys.isEmpty() && RecallSettings.cleanup().getAll().isEmpty(), "cleanup after restart");
        ok(!Files.exists(saved), "retried erasure removed files");
        toggle();
        ok(!RecallSettings.active(0).epoch.equals(original), "fresh generation");
        capture(event(4, 9));
        RecallSettings.logout(0);
        UserConfig.owners[0] = new UserConfig(97);
        drain();
        ok(KeyStore.keys.isEmpty() && !PrivateRecalls.enabled(0), "logout invalidates pending work");
    }

    static Path record(State state, int id) throws IOException {
        Path root = Path.of("records", "illgram-recalls-v1", state.epoch);
        try (var paths = Files.walk(root)) {
            return paths.filter(Files::isRegularFile)
                    .filter(p -> p.getParent().getFileName().toString().equals(Integer.toString(id)))
                    .findFirst().orElseThrow();
        }
    }

    static void accounts() throws Exception {
        String marker = "sample-recall-text-";
        for (int slot = 0; slot < 2; slot++) {
            UserConfig.selectedAccount = menu.slot = slot;
            toggle();
            var batch = event(7, 7);
            MessagesStorage.messages.get(7).message = marker + slot + "中文";
            PrivateRecalls.beforeDeletion(slot, batch, null, null);
            drain();
        }
        State first = RecallSettings.active(0), second = RecallSettings.active(1);
        ok(!first.epoch.equals(second.epoch) && KeyStore.keys.size() == 2, "separate keys");
        Path file = record(first, 7), other = record(second, 7);
        byte[] original = Files.readAllBytes(file);
        ok(!new String(original, StandardCharsets.ISO_8859_1).contains(marker), "no plaintext marker");
        Row row = first.files().get(PEER, 7);
        first.files().put(new Row(PEER, 7, 120, row.received + 1, "duplicate"));
        ok(Arrays.equals(original, Files.readAllBytes(file)), "redelivery preserves text and time");
        ok(first.files().get(PEER + 1, 7) == null, "other peer");
        // Rebuild both account objects with only saved preferences, test keys and encrypted files.
        MessagesStorage.messages.clear();
        for (int slot = 0; slot < 2; slot++) {
            UserConfig old = UserConfig.owners[slot];
            UserConfig fresh = new UserConfig(old.uid);
            fresh.prefs.values.putAll(old.prefs.values);
            UserConfig.owners[slot] = fresh;
            List<String> loaded = new ArrayList<>();
            PrivateRecalls.load(slot, PEER, 1, 10, Set.of(), rows -> {
                for (Row item : rows) loaded.add(item.text);
                return true;
            });
            drain();
            ok(loaded.equals(List.of(marker + slot + "中文")), "same id across logins " + slot);
        }
        clear();
        ok(!Files.exists(other) && !PrivateRecalls.enabled(1), "clear selected account only");
        ok(history(Set.of()).equals(List.of(7)) && KeyStore.keys.size() == 1, "first account intact");
        FluxHost.visible = false;
        RecallSettings.logout(0);
        UserConfig.owners[0] = new UserConfig(SELF);
        drain();
        FluxHost.visible = true;
        ok(!PrivateRecalls.enabled(0) && !Files.exists(file) && KeyStore.keys.isEmpty(),
                "hidden logout erases files and same-user relogin defaults off");
    }

    static void range() throws Exception {
        toggle();
        capture(event(1, 4));
        drain();
        State state = RecallSettings.active(0);
        Path unreadable = record(state, 3);
        Files.write(unreadable, new byte[0]);
        PrivateRecalls.removeRange(0, PEER, 102, 103);
        drain();
        ok(state.files().ids(PEER).equals(List.of(4, 3)),
                "unreadable record must not prevent deleting readable rows in range");
        ok(Toast.last.contains("不可用"), "unreadable record reported");
        clear();
        ok(!Files.exists(unreadable), "confirmed clear also deletes unreadable records");
    }

    static void blockedRange() throws Exception {
        toggle();
        RecallVault vault = RecallSettings.active(0).files();
        ok(vault.ids(PEER).isEmpty() && vault.get(PEER, 1) == null
                && vault.edits(PEER, 1).isEmpty(), "no directories on first use");
        vault.put(new Row(PEER, 1, 102, 501, "sample"));
        Path epoch = vault.root.toPath(), aside = epoch.resolveSibling("aside");
        Files.move(epoch, aside);
        Files.createFile(epoch);
        try {
            Toast.last = "";
            PrivateRecalls.removeRange(0, PEER, 102, 102);
            drain();
            ok(Toast.last.contains("不可用"), "blocked ancestor reported during date cleanup");
            try {
                vault.get(PEER, 1);
                throw new AssertionError("blocked record looked absent");
            } catch (IOException expected) {}
            try {
                vault.edits(PEER, 1);
                throw new AssertionError("blocked history looked empty");
            } catch (IOException expected) {}
        } finally {
            Files.delete(epoch);
            Files.move(aside, epoch);
        }
        ok(vault.get(PEER, 1).text.equals("sample"), "blocked original survives");
        PrivateRecalls.removeRange(0, PEER, 102, 102);
        drain();
        ok(vault.ids(PEER).isEmpty(), "retry after recovery");
    }

    static void batchFailure(int failures, boolean replaceAccount) throws Exception {
        toggle();
        State state = RecallSettings.active(0);
        AtomicFile.rejectNext = failures;
        if (replaceAccount) AtomicFile.onReject = () -> UserConfig.owners[0] = new UserConfig(97);
        var batch = event(1, 5);
        MessagesStorage.messages.get(5).ttl = 1;
        capture(batch);
        DB.remove().run();
        UI.remove().run();
        IO_QUEUE.remove().run();
        ok(UI.size() == 1, "queue only one failure report for the batch");
        drain();
        MessagesStorage.messages.clear();
        List<Integer> attempts = AtomicFile.attempts;
        if (replaceAccount) {
            ok(attempts.size() == 1 && !PrivateRecalls.enabled(0), "stop when the login changes");
            ok(!Toast.last.contains("不可用"), "do not show the previous login's failure");
        } else {
            ok(Toast.last.contains("不可用"), "failed writes reported");
            ok(attempts.size() == 4 && new HashSet<>(attempts).equals(Set.of(1, 2, 3, 4)),
                    "attempt each eligible row exactly once despite failures, got " + attempts);
        }
        for (int id = 1; id <= 5; id++) {
            Row row = state.files().get(PEER, id);
            if (attempts.indexOf(id) < failures) ok(row == null, "failed or excluded row " + id);
            else ok(row != null && row.text.equals("合成文本" + id), "later row survives " + id);
        }
    }

    static void storage() throws Exception {
        toggle();
        State state = RecallSettings.active(0);
        capture(event(1, 1));
        drain();
        Path file = record(state, 1);
        byte[] original = Files.readAllBytes(file);
        var keys = new HashMap<>(KeyStore.keys);
        KeyStore.keys.clear();
        capture(event(2, 2));
        drain();
        ok(KeyStore.keys.isEmpty(), "missing key never regenerated during capture");
        ok(state.files().get(PEER, 2) == null, "no fallback write");
        ok(Arrays.equals(original, Files.readAllBytes(file)), "original preserved");
        KeyStore.keys.putAll(keys);
        ok(history(Set.of()).equals(List.of(1)), "readable after key returns");
        AtomicFile.rejectCommit = true;
        capture(event(3, 3));
        drain();
        ok(state.files().get(PEER, 3) == null, "failed commit unpublished");
        AtomicFile.rejectCommit = false;
        capture(event(3, 3));
        drain();
        ok(history(Set.of()).equals(List.of(3, 1)), "retry succeeds");
    }

    static void chat(long peer, boolean megagroup) {
        TLRPC.Chat chat = (peer == -80) ? new TLRPC.TL_chat() : new TLRPC.TL_channel();
        chat.id = -peer;
        chat.megagroup = megagroup;
        MessagesStorage.chat = MessagesController.chat = chat;
        TLRPC.ChatFull full = new TLRPC.ChatFull();
        full.id = -peer;
        MessagesStorage.full = MessagesController.full = full;
    }

    static TLRPC.Message groupMessage(long peer, int id, String text) {
        TLRPC.Message m = inbound(new TLRPC.TL_message(), PEER);
        m.id = id;
        m.dialog_id = peer;
        m.message = text;
        if (peer == -80) {
            m.peer_id = new TLRPC.TL_peerChat();
            m.peer_id.chat_id = -peer;
        } else {
            m.peer_id = new TLRPC.TL_peerChannel();
            m.peer_id.channel_id = -peer;
            m.post = !MessagesStorage.chat.megagroup;
            if (m.post) m.from_id = null;
        }
        return m;
    }

    static PrivateRecalls.RemoteIds removeRemote(TLRPC.Message m) {
        MessagesStorage.messages.put(m.id, m);
        PrivateRecalls.RemoteIds ids = m.peer_id instanceof TLRPC.TL_peerChannel
                ? new PrivateRecalls.RemoteIds(m.dialog_id) : new PrivateRecalls.RemoteIds();
        ids.add(m.id);
        capture(ids);
        drain();
        return ids;
    }

    static List<String> versions(long peer, int id) {
        List<String> result = new ArrayList<>();
        PrivateRecalls.history(0, peer, id, rows -> {
            for (Row row : rows) result.add(row.text);
            return true;
        });
        drain();
        return result;
    }

    static void scopes() throws Exception {
        chat(-80, false);
        TLRPC.Message group = groupMessage(-80, 17, "ordinary");
        removeRemote(group);
        ok(MessagesStorage.queries == 0 && KeyStore.keys.isEmpty(), "未确认新旧账号前不应读消息或创建存储");
        toggle(1);
        State s = RecallSettings.active(0);
        ok(s.groups == 100 && s.since == 0 && s.channels == 0 && s.edits == 0
                && s.photos == 0 && s.filesSince == 0, "group-only consent");
        var removed = removeRemote(group);
        ok(PrivateRecalls.live(0, -80, removed, new MessageObject(group)).sender == PEER, "group inline sender");
        ok(s.files().get(-80, 17).text.equals("ordinary"), "basic group");
        capture(event(17, 17));
        drain();
        ok(s.files().get(PEER, 17) == null, "no private consent");
        chat(-81, true);
        removeRemote(groupMessage(-81, 17, "mega"));
        ok(s.files().get(-81, 17).text.equals("mega"), "megagroup");
        chat(-82, false);
        TLRPC.Message post = groupMessage(-82, 17, "post");
        removeRemote(post);
        ok(s.files().get(-82, 17) == null, "channel off");
        toggle(2);
        s = RecallSettings.active(0);
        var channel = removeRemote(post);
        ok(PrivateRecalls.live(0, -82, channel, new MessageObject(post)).sender == -82, "channel inline");
        ok(s.files().get(-82, 17).text.equals("post") && s.files().get(-81, 17).text.equals("mega"),
                "same numeric id isolated by dialog");
        List<Row> rows = new ArrayList<>();
        PrivateRecalls.load(0, -82, 1, 20, Set.of(), rows::addAll);
        drain();
        ok(rows.size() == 1 && rows.get(0).sender == -82, "channel reload");
        MessagesController.chat.noforwards = true;
        ok(!PrivateRecalls.available(0, -82), "changed protection hides copies");
        MessagesController.chat.noforwards = false;
        toggle(2);
        ok(!PrivateRecalls.available(0, -82) && RecallSettings.active(0).groups > 0, "independent disable");
        PrivateRecalls.remove(0, -82, null);
        drain();
        ok(s.files().get(-82, 17) == null && s.files().get(-81, 17) != null, "dialog-only cleanup");
        RecallSettings.logout(0);
        drain();
        ok(KeyStore.keys.isEmpty() && s.files().ids(-81).isEmpty(), "logout clears all scopes");
    }

    static void policies() throws Exception {
        toggle(1);
        toggle(2);
        State s = RecallSettings.active(0);
        chat(-81, true);
        for (long peer : new long[]{-80, -81, -82}) {
            chat(peer, peer == -81);
            TLRPC.Message protectedRow = groupMessage(peer, 88, "policy");
            MessagesStorage.dialogTtl = 60;
            removeRemote(protectedRow);
            MessagesStorage.dialogTtl = 0;
            ok(s.files().ids(peer).isEmpty(), "storage-only dialog TTL " + peer);
            TLRPC.Dialog refreshed = new TLRPC.Dialog();
            refreshed.ttl_period = 60;
            MessagesController.dialogs_dict.put(peer, refreshed);
            removeRemote(protectedRow);
            MessagesController.dialogs_dict.clear();
            ok(s.files().ids(peer).isEmpty(), "UI-only dialog TTL " + peer);
            MessagesStorage.chat.noforwards = true;
            removeRemote(protectedRow);
            ok(s.files().ids(peer).isEmpty(), "protected chat " + peer);
            chat(peer, peer == -81);
            MessagesController.chat = new TLRPC.TL_channel();
            MessagesController.chat.id = -peer;
            MessagesController.chat.noforwards = true;
            removeRemote(protectedRow);
            ok(s.files().ids(peer).isEmpty(), "new UI protection " + peer);
        }
        chat(-81, true);
        TLRPC.Message m = groupMessage(-81, 42, "deny");
        List<Consumer<TLRPC.Message>> changes = List.of(
                x -> x.out = true, x -> x.noforwards = true, x -> x.ttl_period = 1, x -> x.ttl = 1,
                x -> x.from_id.user_id = SELF, x -> x.from_id.user_id = 777000, x -> x.date = 100,
                x -> x.peer_id.channel_id++, x -> x.post = true, x -> x.destroyTimeMillis = 1,
                x -> x.entities.add(new TLRPC.TL_messageEntitySpoiler()), x -> x.from_scheduled = true,
                x -> x.paid_suggested_post_stars = true, x -> x.report_delivery_until_date = 2,
                x -> x.id = 999001, x -> x.suggested_post = new Object(), x -> x.message = "mgv1:vault");
        for (Consumer<TLRPC.Message> change : changes) {
            TLRPC.Message blocked = groupMessage(-81, 42, "deny");
            change.accept(blocked);
            removeRemote(blocked);
            ok(s.files().ids(-81).isEmpty(), "filtered group message " + n);
        }
        MessagesStorage.full = null;
        removeRemote(m);
        chat(-81, true);
        MessagesStorage.full.ttl_period = 5;
        removeRemote(m);
        chat(-81, true);
        MessagesStorage.chat.left = true;
        removeRemote(m);
        chat(-81, true);
        MessagesStorage.chat.noforwards = true;
        removeRemote(m);
        chat(-81, true);
        MessagesController.chat = new TLRPC.TL_channel();
        MessagesController.chat.id = 81;
        MessagesController.chat.noforwards = true;
        removeRemote(m);
        chat(-81, true);
        TL_update.TL_updatePeerHistoryTTL ttl = new TL_update.TL_updatePeerHistoryTTL();
        ttl.peer = m.peer_id;
        var ids = new PrivateRecalls.RemoteIds(-81);
        ids.add(42);
        PrivateRecalls.beforeDeletion(0, ids, List.of(ttl), null);
        drain();
        ok(s.files().ids(-81).isEmpty(), "unknown metadata, membership, TTL and both protection sources");
        removeRemote(m);
        ok(s.files().ids(-81).equals(List.of(42)), "valid group after exclusions");
        PrivateRecalls.removeRange(0, -81, 101, 101);
        drain();
        ok(s.files().ids(-81).isEmpty(), "inclusive group-date cleanup");
    }

    static TLRPC.Message version(int id, String text, int time) {
        TLRPC.Message result = groupMessage(-81, id, text);
        result.edit_date = time;
        return result;
    }

    static void editBatch(TLRPC.Message... updates) {
        PrivateRecalls.beforeEdits(0, -81, Arrays.asList(updates), null, null);
        // 宿主把整个批次的覆盖任务排在读取旧版之后。同一 ID 也逐条覆盖。
        DB.add(() -> {
            for (TLRPC.Message update : updates) MessagesStorage.messages.put(update.id, update);
        });
    }

    static Path revisionFile(State s, int n) throws IOException {
        return revisionFile(s, 17, n);
    }

    static Path revisionFile(State s, int id, int n) throws IOException {
        Path dir = s.files().directory(-81, id).toPath().resolve(Integer.toString(n));
        try (var entries = Files.list(dir)) {
            return entries.filter(Files::isRegularFile).findFirst().orElseThrow();
        }
    }

    static void editDate(String mode) throws Exception {
        chat(-81, true);
        toggle(3);
        State s = RecallSettings.active(0);
        RecallVault vault = s.files();
        Path dir = vault.directory(-81, 17).toPath();
        ok(vault.forDate(-81,17) == null, "absent message has no date");
        boolean readable = mode.equals("dateDamagedLatest") || mode.equals("dateEmptyLatest");
        if (mode.equals("dateEmptyMessage")) {
            Files.createDirectories(dir);
        } else if (mode.equals("dateEmptyVersion")) {
            Files.createDirectories(dir.resolve("1"));
        } else {
            vault.appendEdit(new Row(-81,17,101,501,"A",PEER));
            vault.appendEdit(new Row(-81,17,101,502,"B",PEER));
            if (mode.equals("dateEmptyLatest")) Files.delete(revisionFile(s, 2));
            else Files.write(revisionFile(s, 2), new byte[]{1});
            if (!readable) Files.write(revisionFile(s, 1), new byte[0]);
        }
        vault.appendEdit(new Row(-81,18,101,503,"healthy",PEER));
        Toast.last = "";
        if (readable) {
            Row fallback = vault.forDate(-81,17);
            ok(fallback != null && fallback.date == 101 && fallback.text.equals("A"),
                    "use the newest intact original date");
            PrivateRecalls.removeRange(0,-81,501,502);
            drain();
            ok(Files.isDirectory(dir), "receipt time is not the original date");
        }
        PrivateRecalls.removeRange(0,-81,101,101);
        drain();
        ok(vault.forDate(-81,18) == null, "other readable messages still cleared");
        if (readable) {
            ok(Files.notExists(dir), "remove matching history despite the bad latest version");
        } else {
            ok(Files.isDirectory(dir), "unknown date must be preserved");
            ok(Toast.last.contains("不可用"), "report range entries without a verifiable date");
            if (mode.equals("dateDamagedAll"))
                ok(Files.size(revisionFile(s,1)) == 0 && Arrays.equals(Files.readAllBytes(revisionFile(s,2)),new byte[]{1}),
                        "unreadable ciphertext remains unchanged");
        }
    }

    static void damagedEdits(boolean all) throws Exception {
        chat(-81, true);
        toggle(3);
        State s = RecallSettings.active(0);
        MessagesStorage.messages.put(17, version(17, "A", 0));
        editBatch(version(17, "B", 101), version(17, "A", 102));
        drain();
        ok(versions(-81, 17).equals(List.of("B", "A")), "two independent records before damage");
        Path first = revisionFile(s, 1), second = revisionFile(s, 2);
        byte[] one = Files.readAllBytes(first), two = Files.readAllBytes(second);
        Files.write(second, new byte[]{1});
        if (all) Files.write(first, new byte[0]);
        Toast.last = "";
        List<String> healthy = versions(-81, 17);
        ok(healthy.equals(all ? List.of() : List.of("A")), "keep every readable version");
        ok(Toast.last.contains("编辑记录"), "warn on unreadable history");
        Toast.last = "";
        // When B is unreadable, the next A must not be deduplicated against the older A.
        editBatch(version(17, "C", 103));
        drain();
        ok(Toast.last.contains("编辑记录"), "warn when appending past damaged history");
        editBatch(version(17, "D", 104));
        drain();
        ok(versions(-81, 17).equals(all ? List.of("C", "A") : List.of("C", "A", "A")),
                "continue past the damaged revision without overwriting it");
        ok(Arrays.equals(Files.readAllBytes(second), new byte[]{1}), "truncated record unchanged");
        ok(Arrays.equals(Files.readAllBytes(first), all ? new byte[0] : one), "earlier record unchanged");
        ok(Files.isRegularFile(revisionFile(s, 3)) && Files.isRegularFile(revisionFile(s, 4)),
                "preserve occupied version numbers");
        if (all) Files.write(first, one);
        Files.write(second, two);
        Toast.last = "";
        ok(versions(-81, 17).equals(List.of("C", "A", "B", "A")), "manual restoration recovers the chain");
        ok(Toast.last.isEmpty(), "healthy history should not warn");
    }

    // 宿主身份与屏幕绑定用合成对象，缓存、异步回读、策略、存储和摘要运行生产代码。
    static class ChatActivity {
        final ChatActivity mgGhost = this;
        long dialog = -81;
        int opens;
        int getCurrentAccount() { return 0; }
        long getDialogId() { return dialog; }
        boolean canShowHistory(MessageObject item) {
            return UserConfig.selectedAccount == 0 && item.getDialogId() == dialog
                && (item.mgDeletedGhost || PrivateRecalls.editCandidate(0, dialog, item));
        }
        void showHistory(MessageObject item) { if (canShowHistory(item)) opens++; }
    }
    static class ChatMessageCell {
        final InlineEdits page;
        MessageObject item;
        Data data;
        ChatMessageCell(InlineEdits page) { this.page = page; }
        void bind(MessageObject next) { item = next; refreshInlineEdits(); }
        void refreshInlineEdits() { data = page.bind(this, item); }
        void clearInlineEdits() { data = null; }
    }
    static void inlineBinding() throws Exception {
        chat(-81, true);
        toggle(3);
        MessagesStorage.messages.put(10, version(10, "甲", 0));
        MessagesStorage.messages.put(11, version(11, "乙", 0));
        TLRPC.Message a = version(10, "A", 112), b = version(11, "B", 112);
        editBatch(a, b);
        drain();
        ChatActivity host = new ChatActivity();
        InlineEdits page = new InlineEdits(host);
        ChatMessageCell cell = new ChatMessageCell(page);
        MessageObject first = new MessageObject(a), second = new MessageObject(b);
        cell.bind(first);
        ok(cell.data == null && !DB.isEmpty() && IO_QUEUE.isEmpty(), "no synchronous disk access");
        DB.remove().run();
        IO_QUEUE.remove().run();
        cell.bind(second);
        drain();
        ok(cell.data.lines()[0].endsWith("乙") && b.message.equals("B"), "late result after reuse");
        Data hit = cell.data;
        for (int i = 0; i < 100; i++) {
            page.detach(cell);
            cell.bind(second);
            ok(cell.data == hit && DB.isEmpty() && IO_QUEUE.isEmpty(), "scroll cache");
        }
        second.currentAccount = 1;
        cell.bind(second);
        ok(cell.data == null, "different slot");
        second.currentAccount = 0;
        host.dialog = -82;
        cell.bind(second);
        ok(cell.data == null, "different dialog");
        host.dialog = -81;
        cell.bind(second);
        page.open(second);
        ok(host.opens == 1, "open original dialog");
        editBatch(version(11, "C", 112));
        drain();
        ok(cell.data.lines().length == 2 && cell.data.lines()[1].endsWith("B"), "same-second write invalidates");
        MessageObject ghost = new MessageObject(version(11, "C", 0));
        ghost.mgDeletedGhost = true;
        cell.bind(ghost);
        drain();
        ok(cell.data.lines().length == 2, "recalled copy without edit_date");
        cell.bind(first);
        page.pause();
        drain();
        ok(cell.data == null, "pause cancels queued work");
        TLRPC.ChatFull full = MessagesStorage.full;
        MessagesStorage.full = null;
        cell.bind(first);
        drain();
        ok(cell.data == null, "no preview without local policy");
        MessagesStorage.full = full;
        cell.bind(first);
        drain();
        ok(cell.data.lines()[0].endsWith("甲"), "retry with policy after resume");
        toggle(3);
        ok(cell.data == null, "switch hides visible preview");
        cell.bind(first);
        ok(cell.data == null && DB.isEmpty(), "switch off");
    }

    static void unreadableInline(String mode) throws Exception {
        chat(-81, true);
        toggle(3);
        State s = RecallSettings.active(0);
        MessagesStorage.messages.put(17, version(17, "旧甲", 0));
        MessagesStorage.messages.put(18, version(18, "旧乙", 0));
        var first = version(17, "甲", 112);
        var second = version(18, "乙", 112);
        editBatch(first, second);
        drain();
        Path file = revisionFile(s, 17, 1);
        byte[] original = Files.readAllBytes(file);
        Files.write(file, new byte[]{1});
        Files.write(revisionFile(s, 18, 1), new byte[]{1});
        AtomicFile.watchedEdit = file;
        int warnings = Toast.shown;
        InlineEdits page = new InlineEdits(new ChatActivity());
        ChatMessageCell cell = new ChatMessageCell(page);
        MessageObject item = new MessageObject(first);
        cell.bind(item);
        drain();
        ok(cell.data == null && AtomicFile.editReads == 1 && Toast.shown == warnings + 1
                && Toast.last.contains("编辑记录"), "首条损坏记录须提示一次");
        if (mode.equals("inlineThrottle")) {
            var other = new ChatMessageCell(page);
            other.bind(new MessageObject(second));
            drain();
            ok(other.data == null && Toast.shown == warnings + 1, "同账号的第二条坏记录重复提示");
            SystemClock.elapsed += 60000;
            other.bind(new MessageObject(second));
            drain();
            ok(Toast.shown == warnings + 2, "限频结束后仍须告知读取失败");
        } else if (mode.equals("inlineRetry")) {
            for (int i = 0; i < 8; i++) {
                SystemClock.elapsed += 30;
                if (i % 2 == 1) page.detach(cell);
                cell.bind(item);
                drain();
                ok(cell.data == null, "坏文件不得产生预览");
            }
            ok(AtomicFile.editReads == 1 && Toast.shown == warnings + 1,
                    "反复绑定损坏记录，读取=" + AtomicFile.editReads + "，提示=" + (Toast.shown - warnings));
            ok(Arrays.equals(Files.readAllBytes(file), new byte[]{1}), "不得改写损坏文件");
            Files.write(file, original);
            SystemClock.elapsed += 60000;
            cell.bind(item);
            drain();
            ok(AtomicFile.editReads == 2 && cell.data != null && cell.data.lines()[0].endsWith("旧甲"),
                    "缓存到期可重读恢复后的版本");
        } else {
            Files.write(file, original);
            if (mode.equals("inlineSaved")) page.editsSaved(0, -81, 17);
            else page.reset(0, -81, Set.of(17));
            cell.bind(item);
            drain();
            ok(AtomicFile.editReads == 2 && cell.data != null && cell.data.lines()[0].endsWith("旧甲"),
                    "明确失效通知不能被失败缓存挡住");
        }
        page.pause();
    }

    static void inlineEdits() throws Exception {
        chat(-81, true);
        toggle(3);
        State s = RecallSettings.active(0);
        List<Integer> saved = new ArrayList<>();
        PrivateRecalls.Listener listener = new PrivateRecalls.Listener() {
            public void reset(int slot, long peer, Set<Integer> ids) {}
            public void editsSaved(int slot, long peer, int id) {
                ok(slot == 0 && peer == -81, "notification scope");
                saved.add(id);
            }
        };
        PrivateRecalls.observe(listener);
        MessagesStorage.messages.put(17, version(17, "A", 0));
        editBatch(version(17, "B", 111));
        drain();
        ok(versions(-81, 17).equals(List.of("A")), "one edit");
        editBatch(version(17, "A", 111));
        drain();
        ok(versions(-81, 17).equals(List.of("B", "A")), "two edits returning to original");
        editBatch(version(17, "C", 111), version(17, "D", 111), version(17, "E", 111));
        drain();
        ok(versions(-81, 17).equals(List.of("D", "C", "A", "B", "A")), "five same-second edits");
        ok(saved.equals(List.of(17, 17, 17)), "one refresh per committed batch");
        PrivateRecalls.detach(listener);
        toggle(1);
        removeRemote(MessagesStorage.messages.get(17));
        ok(s.files().get(-81, 17).text.equals("E") && versions(-81, 17).size() == 5, "edited then recalled");

        for (int id = 20; id <= 25; ++id) {
            TLRPC.Message old = version(id, "图片说明".repeat(64), 0);
            TLRPC.Message next = version(id, "新说明", 112);
            old.media = new TLRPC.TL_messageMediaPhoto();
            next.media = new TLRPC.TL_messageMediaPhoto();
            if (id == 21) old.media.spoiler = true;
            if (id == 22) next.media.ttl_seconds = 3;
            if (id == 23) old.grouped_id = 8;
            if (id == 24) next.noforwards = true;
            if (id == 25) next.media = null;
            MessagesStorage.messages.put(id, old);
            editBatch(next);
            drain();
            if (id == 20) {
                ok(versions(-81, id).equals(List.of(old.message)), "caption text only");
                ok(PrivateRecalls.editCandidate(0, -81, new MessageObject(next)), "caption menu");
                removeRemote(next);
                ok(s.files().get(-81, id) == null && RecallMedia.saves == 0, "no photo or deletion opt-in");
            } else ok(versions(-81, id).isEmpty(), "protected or mixed caption " + id);
        }
    }

    static TLRPC.Message captionVersion(int id, String text, int time) {
        TLRPC.Message message = version(id, text, time);
        message.media = new TLRPC.TL_messageMediaPhoto();
        return message;
    }

    static void clearedCaption(boolean batched) throws Exception {
        chat(-81, true);
        toggle(3);
        MessagesStorage.messages.put(31, captionVersion(31, "A", 0));
        TLRPC.Message changed = captionVersion(31, "B", 112);
        TLRPC.Message cleared = captionVersion(31, "", 113);
        if (batched) {
            editBatch(changed, cleared);
        } else {
            editBatch(changed);
            drain();
            ok(versions(-81, 31).equals(List.of("A")), "initial caption saved");
            editBatch(cleared);
        }
        drain();
        ok(versions(-81, 31).equals(List.of("B", "A")), "cleared caption must retain B and A");
        ChatMessageCell cell = new ChatMessageCell(new InlineEdits(new ChatActivity()));
        cell.bind(new MessageObject(cleared));
        drain();
        ok(cell.data != null && cell.data.lines()[1].endsWith("B"), "history after clearing caption");
        editBatch(captionVersion(31, "C", 114), captionVersion(31, "D", 115));
        drain();
        ok(versions(-81, 31).equals(List.of("C", "B", "A")), "skip empty version, keep subsequent edits");
        ok(RecallMedia.saves == 0, "no photo copy for edits");
        for (int id = 32; id <= 35; ++id) {
            MessagesStorage.messages.put(id, captionVersion(id, "A", 0));
            TLRPC.Message removed = captionVersion(id, "", 113);
            if (id == 32) removed.noforwards = true;
            if (id == 33) removed.media.ttl_seconds = 3;
            if (id == 34) removed.media.spoiler = true;
            if (id == 35) removed.entities.add(new TLRPC.TL_messageEntitySpoiler());
            editBatch(captionVersion(id, "B", 112), removed);
            drain();
            ok(versions(-81, id).isEmpty(), "forbidden caption chain " + id);
            ok(!PrivateRecalls.editCandidate(0, -81, new MessageObject(removed)), "forbidden menu " + id);
        }
        MessagesStorage.messages.put(36, version(36, "A", 0));
        editBatch(version(36, "", 113));
        drain();
        ok(versions(-81, 36).isEmpty(), "plain text policy unchanged");
    }

    static void revisionBatch() throws Exception {
        chat(-81, true);
        toggle(3);
        State s = RecallSettings.active(0);
        for (int id = 1; id <= 8; ++id) MessagesStorage.messages.put(id, version(id, "A", 0));
        TLRPC.Message protectedText = version(3, "B", 110);
        protectedText.noforwards = true;
        TLRPC.Message differentAuthor = version(4, "B", 110);
        differentAuthor.from_id.user_id++;
        TLRPC.Message timer = version(5, "B", 110);
        timer.ttl_period = 45;
        editBatch(version(1, "B", 110), version(2, "B", 110), protectedText, differentAuthor, timer,
                version(1, "B", 110), version(1, "C", 120), version(2, "A", 120),
                version(3, "C", 120), version(4, "C", 120), version(5, "C", 120),
                version(6, "B", 120), version(6, "C", 110), version(7, "B", 110),
                version(7, "C", 110), version(8, "B", 110));
        editBatch(version(1, "C", 120));
        editBatch(version(1, "D", 130));
        drain();
        List<String> history = versions(-81, 1);
        ok(history.equals(List.of("C", "B", "A")), "same id in one batch + retry + later edit: " + history);
        ok(versions(-81, 2).equals(List.of("B", "A")), "restore original within batch");
        for (int id = 3; id <= 6; ++id)
            ok(s.files().edits(-81, id).isEmpty(), "invalid intermediate invalidates id " + id);
        ok(versions(-81, 7).equals(List.of("B", "A")), "same second uses host order");
        ok(versions(-81, 8).equals(List.of("A")), "another message survives invalid neighbors");
        List<Row> rows = s.files().edits(-81, 1);
        ok(rows.get(0).received > rows.get(1).received && rows.get(1).received > rows.get(2).received,
                "distinct receive times across adjacent batches");
        editBatch(version(1, "stale", 125));
        drain();
        ok(versions(-81, 1).equals(history), "stale edit must not archive current text");
        editBatch(version(8, "C", 120), version(8, "D", 130));
        PrivateRecalls.remove(0, -81, Set.of(8));
        drain();
        ok(s.files().edits(-81, 8).isEmpty(), "remove after queued multi-edit");
        toggle(3);
        PrivateRecalls.remove(0, -81, null);
        drain();
        ok(s.files().ids(-81).isEmpty(), "dialog cleanup while history disabled");
    }

    static void revisions() throws Exception {
        chat(-81, true);
        TLRPC.Message old = groupMessage(-81, 7, "sample-before");
        TLRPC.Message first = groupMessage(-81, 7, "first");
        TLRPC.Message second = groupMessage(-81, 7, "second");
        first.edit_date = 110;
        second.edit_date = 120;
        MessagesStorage.messages.put(7, old);
        PrivateRecalls.beforeEdits(0, -81, List.of(first), null, null);
        drain();
        ok(MessagesStorage.queries == 0, "edits off");
        toggle(3);
        State s = RecallSettings.active(0);
        ok(s.edits == 100 && s.groups == 0 && s.since == 0 && s.channels == 0, "independent edits");
        first.noforwards = true;
        PrivateRecalls.beforeEdits(0, -81, List.of(first), null, null);
        drain();
        first.noforwards = false;
        old.ttl = 5;
        PrivateRecalls.beforeEdits(0, -81, List.of(first), null, null);
        drain();
        old.ttl = 0;
        ok(versions(-81, 7).isEmpty(), "check both old and new content");
        for (int i = 0; i < 2; i++) {
            PrivateRecalls.beforeEdits(0, -81, List.of(first), null, null);
            drain();
        }
        MessagesStorage.messages.put(7, first);
        PrivateRecalls.beforeEdits(0, -81, List.of(second), null, null);
        drain();
        ok(versions(-81, 7).equals(List.of("first", "sample-before")), "encrypted history newest first dedup");
        ok(s.files().get(-81, 7) == null && s.files().edits(-82, 7).isEmpty(), "not a ghost, separate dialogs");
        ok(PrivateRecalls.editCandidate(0, -81, new MessageObject(second)), "menu for edited text");
        try (var paths = Files.walk(Path.of("records"))) {
            for (Path p : paths.filter(Files::isRegularFile).toList())
                ok(!Files.readString(p, StandardCharsets.ISO_8859_1).contains("sample-before"), "encrypted");
        }
        MessagesController.chat.noforwards = true;
        ok(versions(-81, 7).isEmpty(), "deny on policy update");
        MessagesController.chat.noforwards = false;
        toggle(3);
        ok(versions(-81, 7).isEmpty(), "off hides existing history");
        toggle(3);
        ok(versions(-81, 7).size() == 2, "reopen history");
        PrivateRecalls.removeRange(0, -81, 101, 101);
        drain();
        ok(s.files().ids(-81).isEmpty(), "date cleanup includes edit-only messages");
        event(9, 9);
        TLRPC.Message next = inbound(new TLRPC.TL_message(), PEER);
        next.id = 9;
        next.date = 110;
        next.edit_date = 120;
        PrivateRecalls.beforeEdits(0, PEER, List.of(next), null, null);
        drain();
        ok(versions(PEER, 9).equals(List.of("合成文本9")), "private edit");
        PrivateRecalls.remove(0, PEER, Set.of(9));
        drain();
        ok(versions(PEER, 9).isEmpty(), "single item removes revisions");
        chat(-82, false);
        TLRPC.Message post = groupMessage(-82, 7, "post");
        TLRPC.Message after = groupMessage(-82, 7, "after");
        after.edit_date = 116;
        MessagesStorage.messages.put(7, post);
        PrivateRecalls.beforeEdits(0, -82, List.of(after), null, null);
        drain();
        ok(versions(-82, 7).equals(List.of("post")), "channel edit");
        clear();
        ok(KeyStore.keys.isEmpty() && s.files().ids(-82).isEmpty(), "erase encrypted versions");
    }

    static void upgrade() throws Exception {
        toggle();
        State s = RecallSettings.active(0);
        UserConfig.getInstance(0).prefs.values.put(RecallSettings.KEY, s.owner + "/" + s.epoch + "/100/" + UUID.randomUUID());
        State legacy = RecallSettings.active(0);
        ok(legacy.since == 100 && legacy.groups == 0 && legacy.channels == 0 && legacy.edits == 0
                && legacy.photos == 0 && legacy.filesSince == 0, "v1 opt-in remains private only");
        RecallVault vault = legacy.files();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream data = new DataOutputStream(bytes)) {
            data.writeByte(1);
            data.writeInt(123);
            data.writeLong(456L);
            data.writeUTF("v1");
        }
        vault.record(PEER, 9).write(vault.label(PEER, 9), bytes.toByteArray());
        toggle(2);
        Row original = RecallSettings.active(0).files().get(PEER, 9);
        ok(original.kind == 0 && original.sender == PEER && original.text.equals("v1")
                && original.received == 456L, "v1 ciphertext readable after upgrade");
        vault.put(new Row(-80, 9, 123, 456, "file", PEER, 2));
        Path marker = vault.record(-80, 9).path(vault.label(-80, 9)).toPath();
        byte[] before = Files.readAllBytes(marker);
        Row old = vault.get(-80, 9);
        ok(old.kind == 2 && old.fileName.isEmpty() && original.fileName.isEmpty(), "unnamed v1/v2 rows");
        vault.put(new Row(-80, 9, 123, 456, "file", PEER, 2, "later.txt"));
        ok(Arrays.equals(before, Files.readAllBytes(marker)), "no migration or overwrite on redelivery");
        String longName = "📝报告".repeat(90) + ".pdf";
        vault.put(new Row(-80, 10, 123, 456, "file", PEER, 2, longName));
        String clipped = vault.get(-80, 10).fileName;
        ok(clipped.getBytes(StandardCharsets.UTF_8).length <= 220 && clipped.endsWith(".pdf")
                && StandardCharsets.UTF_8.newEncoder().canEncode(clipped), "safe UTF-8 length and extension");
        ok(new Row(PEER, 11, 123, 456, "file", PEER, 2, "../..").fileName.isEmpty(),
                "invalid name falls back");
        Row spaces = new Row(PEER, 12, 123, 456, "file", PEER, 2, "x".repeat(219) + " tail");
        vault.put(spaces);
        ok(spaces.fileName.equals(vault.get(PEER, 12).fileName), "stable name after clipping at a space");
        bytes.reset();
        try (DataOutputStream data = new DataOutputStream(bytes)) {
            data.writeByte(3);
            data.writeByte(RecallAttachment.FILE);
            data.writeLong(PEER);
            data.writeInt(123);
            data.writeLong(456L);
            data.writeUTF("file");
            data.writeUTF("../../folder\\draft\r.txt");
        }
        vault.record(PEER, 13).write(vault.label(PEER, 13), bytes.toByteArray());
        ok(vault.get(PEER, 13).fileName.equals("draft_.txt"), "sanitize again at read time");
    }

    static List<Integer> restored(long peer) {
        List<Integer> result = new ArrayList<>();
        PrivateRecalls.load(0, peer, 1, Integer.MAX_VALUE, Set.of(), rows -> {
            for (Row row : rows) result.add(row.id);
            return true;
        });
        drain();
        return result;
    }

    static void visibility() throws Exception {
        toggle(2);
        toggle(3);
        State s = RecallSettings.active(0);
        chat(-82, false);
        for (int id = 1; id <= 5; id++) removeRemote(groupMessage(-82, id, "post-" + id));
        ok(restored(-82).equals(List.of(5, 4, 3, 2, 1)), "initial history");
        TLRPC.Message old = groupMessage(-82, 2, "old"), next = groupMessage(-82, 2, "next");
        next.edit_date = 105;
        MessagesStorage.messages.put(2, old);
        PrivateRecalls.beforeEdits(0, -82, List.of(next), null, null);
        drain();
        ok(versions(-82, 2).equals(List.of("old")), "initial edit");
        MessagesStorage.full = new TLRPC.ChatFull();
        MessagesStorage.full.id = 82;
        MessagesStorage.full.available_min_id = 2;
        ok(restored(-82).equals(List.of(5, 4, 3)), "database boundary is inclusive");
        ok(versions(-82, 2).isEmpty(), "hide edits below floor");
        MessagesStorage.full.available_min_id = 0;
        MessagesController.full.available_min_id = 3;
        ok(restored(-82).equals(List.of(5, 4)), "live metadata narrows history");
        MessagesController.full.available_min_id = 0;
        toggle(2);
        PrivateRecalls.restrictHistory(0, -82, 4);
        PrivateRecalls.restrictHistory(0, -82, 1);
        drain();
        toggle(2);
        UserConfig replacement = new UserConfig(SELF);
        replacement.prefs.values.putAll(UserConfig.owners[0].prefs.values);
        UserConfig.owners[0] = replacement;
        ok(restored(-82).equals(List.of(5)), "restriction persists while hidden and after restart");
        ok(s.files().ids(-82).size() == 5, "no deletion of prior copies");
        PrivateRecalls.remove(0, -82, List.of(2));
        drain();
        removeRemote(old);
        PrivateRecalls.beforeEdits(0, -82, List.of(next), null, null);
        drain();
        ok(s.files().get(-82, 2) == null && s.files().edits(-82, 2).isEmpty(), "blocked capture and edits");
        chat(-83, false);
        removeRemote(groupMessage(-83, 2, "other"));
        ok(restored(-83).equals(List.of(2)), "channel isolation");
        TLRPC.Message race = groupMessage(-83, 6, "pending");
        MessagesStorage.messages.put(6, race);
        var ids = new PrivateRecalls.RemoteIds(-83);
        ids.add(6);
        capture(ids);
        DB.remove().run();
        UI.remove().run();
        PrivateRecalls.restrictHistory(0, -83, 6);
        drain();
        ok(s.files().get(-83, 6) == null && PrivateRecalls.live(0, -83, ids, new MessageObject(race)) == null,
                "boundary racing a queued write");
        clear();
        ok(replacement.prefs.values.keySet().stream().noneMatch(k -> k.contains("_min_")), "clear metadata");
    }

    // Synthetic cache lookup only. The real predicates, row store, attachment encryption and cleanup run together.
    static class RecallMedia {
        static Runnable afterAttachment;
        static boolean captionPhoto(TLRPC.MessageMedia media) {
            return media instanceof TLRPC.TL_messageMediaPhoto;
        }
        static int saves;
        static int kind(State s, long peer, TLRPC.Message m) {
            if (m == null || m.media == null) return 0;
            int k = m.media.syntheticKind;
            int since = k == RecallAttachment.PHOTO ? s.photos : k == RecallAttachment.FILE ? s.filesSince : 0;
            return safe(s.uid,peer,since,m) && visibleId(s,peer,m.id) ? k : 0;
        }
        static final int PHOTO = RecallAttachment.PHOTO, FILE = RecallAttachment.FILE;
        // MEDIA_LABEL
        static final int BATCH_SIZE = 32;
        static int open, peak, failId, replaced;
        static File file(int id) { return new File("cache", id + ".txt"); }
        static class Pending implements AutoCloseable {
            TLRPC.Message message;
            File file;
            byte[] cache;
            boolean opened;
            boolean deferred() { return !opened; }
            boolean originalFile() { return message.id != replaced; }
            boolean prepare(boolean prefetch) {
                if (opened) return true;
                if (open >= (prefetch ? BATCH_SIZE - 1 : BATCH_SIZE) || !originalFile()) return false;
                opened = true;
                peak = Math.max(peak, ++open);
                return true;
            }
            public void close() {
                ok(cache != null, "duplicate release");
                if (opened) open--;
                cache = null;
            }
        }
        static Pending pin(State s, Row row, TLRPC.Message m, long deadline) {
            if (m.media.cached == null) return null;
            Pending source = new Pending();
            source.message = m;
            source.file = file(m.id);
            source.cache = m.media.cached;
            source.prepare(true);
            return source;
        }
        static boolean save(State s, Row row, Pending source) throws IOException {
            TLRPC.Message m = source.message;
            if (!source.prepare(false)) return false;
            if (m.id == failId) throw new IOException("合成写入中断");
            saves++;
            ok(s.current() && s.enabled() && row.kind != 0 && kind(s,row.peer,m) == row.kind
                    && row.id == m.id && row.date == m.date && row.sender == sender(row.peer,m),
                    "storage must not receive a stale, protected or mismatched media record");
            attachments(s).put(row.peer,row.id,row.kind,source.cache);
            if (afterAttachment != null) afterAttachment.run();
            return true;
        }
    }

    static RecallAttachment attachments(State s) {
        return new RecallAttachment(ApplicationLoader.applicationContext,s.epoch,s.owner);
    }

    static TLRPC.Message medium(long peer,int id,int kind) {
        TLRPC.Message m = peer > 0 ? inbound(new TLRPC.TL_message(),peer) : groupMessage(peer,id,"");
        m.dialog_id = peer;
        m.id = id;
        m.message = "";
        m.media = new TLRPC.MessageMedia();
        m.media.syntheticKind = kind;
        m.media.cached = ("synthetic/" + peer + "/" + id + "/" + kind).getBytes(StandardCharsets.UTF_8);
        return m;
    }

    static void mediaSaved(State s,TLRPC.Message m) throws IOException {
        Row row = s.files().get(m.dialog_id,m.id);
        String expected = RecallMedia.label(m.media.syntheticKind);
        if (m.media.syntheticKind == RecallAttachment.PHOTO && m.message != null && !m.message.isEmpty())
            expected += "\n" + m.message;
        ok(row != null && row.kind == m.media.syntheticKind && row.text.equals(expected)
                && row.sender == sender(m.dialog_id,m), "typed marker " + m.dialog_id + "/" + m.id);
        byte[] data = attachments(s).get(m.dialog_id,m.id,row.kind);
        ok(Arrays.equals(m.media.cached,data), "decrypt original attachment " + m.id);
        byte[] disk = Files.readAllBytes(attachments(s).path(m.dialog_id,m.id).toPath());
        ok(!new String(disk,StandardCharsets.ISO_8859_1).contains("synthetic/"),"no plaintext file");
    }

    static void mediaAbsent(State s,TLRPC.Message m) throws IOException {
        ok(s.files().get(m.dialog_id,m.id)==null, "no residual marker " + m.id);
        ok(attachments(s).get(m.dialog_id,m.id,m.media.syntheticKind)==null, "no residual attachment " + m.id);
    }

    static void mediaSwitch(int index) {
        RecallSettings.show(menu);
        long switches = menu.opened.rows().stream().filter(row -> row.kind.equals("check")).count();
        ok(switches == 7, "照片和文件须各有单独开关");
        toggle(index);
    }

    static void mediaConsent() throws Exception {
        TLRPC.Message p=medium(PEER,11,RecallAttachment.PHOTO), f=medium(PEER,12,RecallAttachment.FILE);
        removeRemote(p);removeRemote(f);
        ok(MessagesStorage.queries==0 && KeyStore.keys.isEmpty(),"media off before consent");
        toggle();
        State s=RecallSettings.active(0);
        UserConfig.getInstance(0).prefs.values.put(RecallSettings.KEY,s.owner+"/"+s.epoch+"/100/"+UUID.randomUUID());
        State legacy=RecallSettings.active(0);
        ok(legacy.photos==0 && legacy.filesSince==0,"legacy text opt-in does not authorize media");
        p.message="caption is not a text record";
        removeRemote(p);removeRemote(f);mediaAbsent(legacy,p);mediaAbsent(legacy,f);
        capture(event(13,13));drain();
        ok(restored(PEER).equals(List.of(13)),"text continues after migration");
        toggle();mediaSwitch(4);
        s=RecallSettings.active(0);
        ok(s.since==0 && s.photos==100 && s.filesSince==0,"photo only");
        removeRemote(p);removeRemote(f);capture(event(14,14));drain();
        mediaSaved(s,p);mediaAbsent(s,f);
        ok(s.files().get(PEER,14)==null && restored(PEER).equals(List.of(11)),"photo only on reload");
        mediaSwitch(5);mediaSwitch(4);
        s=RecallSettings.active(0);
        ok(s.since==0 && s.photos==0 && s.filesSince==100,"file only");
        removeRemote(f);mediaSaved(s,f);
        TLRPC.Message hidden=medium(PEER,15,RecallAttachment.PHOTO);
        removeRemote(hidden);mediaAbsent(s,hidden);
        ok(restored(PEER).equals(List.of(12)),"disable photo without deleting it");
        mediaSwitch(4);
        ok(restored(PEER).equals(List.of(12,11)),"both kinds and no plain text");
        toggle();
        ok(restored(PEER).equals(List.of(13,12,11)),"old text and media coexist");
    }

    static void photoCaption(String mode) throws Exception {
        mediaSwitch(4);
        State s = RecallSettings.active(0);
        RecallVault vault = s.files();
        UiText.english = mode.equals("photoCaptionMax");
        var m = medium(PEER, 92, RecallAttachment.PHOTO);
        String label = RecallMedia.label(RecallAttachment.PHOTO);
        if (mode.equals("photoCaptionLegacy")) {
            var buffer = new ByteArrayOutputStream();
            try (var data = new DataOutputStream(buffer)) {
                data.writeByte(2);
                data.writeByte(RecallAttachment.PHOTO);
                data.writeLong(PEER);
                data.writeInt(m.date);
                data.writeLong(456L);
                data.writeUTF(label);
            }
            attachments(s).put(PEER, m.id, RecallAttachment.PHOTO, m.media.cached);
            vault.record(PEER, m.id).write(vault.label(PEER, m.id), buffer.toByteArray());
        } else {
            if (mode.equals("photoCaption")) m.message = "图注 caption-sentinel\n第二行 📷";
            if (mode.equals("photoCaptionMax")) m.message = "图".repeat(4096);
            if (mode.equals("photoCaptionTooLong")) m.message = "图".repeat(4097);
            removeRemote(m);
        }
        if (mode.equals("photoCaptionTooLong")) {
            mediaAbsent(s, m);
            ok(RecallMedia.saves == 0, "不能放宽来源文字的 4096 字符限制");
            return;
        }
        String expected = label + (m.message.isEmpty() ? "" : "\n" + m.message);
        Row row = vault.get(PEER, m.id);
        ok(row != null && row.text.equals(expected), mode + " 照片标签或说明不完整");
        mediaSaved(s, m);
        String key = vault.label(PEER, m.id);
        byte[] plaintext = vault.record(PEER, m.id).read(key);
        ok(plaintext[0] == 2, "照片行必须兼容 v2");
        byte[] disk = Files.readAllBytes(vault.record(PEER, m.id).path(key).toPath());
        ok(!new String(disk, StandardCharsets.ISO_8859_1).contains("caption-sentinel"), "照片说明明文泄露");
        var page = new MediaPage();
        page.prime();
        drain();
        ok(page.shown.containsKey(m.id) && page.shown.get(m.id).text.equals(expected), "重开聊天后说明缺失");
        PrivateRecalls.detach(page);
    }

    static void mediaScopes() throws Exception {
        mediaSwitch(4);mediaSwitch(5);
        State s=RecallSettings.active(0);
        ok(s.since==0 && s.groups==0 && s.channels==0 && s.edits==0,"media independent from text");
        for(long peer:new long[]{PEER,-80,-81,-82}){
            if(peer<0)chat(peer,peer==-81);
            TLRPC.Message p=medium(peer,21,RecallAttachment.PHOTO), f=medium(peer,22,RecallAttachment.FILE);
            removeRemote(p);removeRemote(f);
            mediaSaved(s,p);mediaSaved(s,f);
            ok(restored(peer).equals(List.of(22,21)),"private, group, supergroup and channel media " + peer);
            if(peer<0) {
                removeRemote(groupMessage(peer,23,"text still off"));
                ok(s.files().get(peer,23)==null,"group or channel text still off");
            }
        }
        MessagesController.chat.noforwards=true;
        ok(restored(-82).isEmpty(),"new channel protection blocks reload");
        MessagesController.chat.noforwards=false;
        PrivateRecalls.restrictHistory(0,-82,21);drain();
        ok(restored(-82).equals(List.of(22)),"channel history boundary also hides media");
    }

    static void mediaExclusions() throws Exception {
        mediaSwitch(4);mediaSwitch(5);
        State s=RecallSettings.active(0);
        for(int kind:new int[]{RecallAttachment.PHOTO,RecallAttachment.FILE}){
            int id=kind*100;
            for(Consumer<TLRPC.Message> reject:List.<Consumer<TLRPC.Message>>of(
                    m->m.noforwards=true,m->m.ttl_period=1,m->m.ttl=1,m->m.media.ttl_seconds=1,
                    m->m.media.spoiler=true,m->m.date=SINCE,m->m.out=true)){
                TLRPC.Message m=medium(PEER,++id,kind);
                reject.accept(m);removeRemote(m);mediaAbsent(s,m);
            }
            TLRPC.Message chatProtected=medium(PEER,++id,kind);
            MessagesController.info.noforwards_peer_enabled=true;
            removeRemote(chatProtected);mediaAbsent(s,chatProtected);
            MessagesController.info.noforwards_peer_enabled=false;
            ok(RecallMedia.saves==0,"protected messages never reach the cache reader");
            TLRPC.Message miss=medium(PEER,++id,kind);
            miss.media.cached=null;
            RemoteIds batch=removeRemote(miss);
            mediaAbsent(s,miss);
            ok(PrivateRecalls.live(0,PEER,batch,new MessageObject(miss))==null,"missing attachment has no live marker");
            ok(RecallMedia.saves==0 && restored(PEER).isEmpty(),"cache miss leaves nothing to reload");
        }
    }

    // Replay the patched host's real accept and prime. Replace only adapter insertion with a row map.
    static final class MediaPage implements PrivateRecalls.Listener {
        final MediaPage host=this;
        int generation;
        final List<MessageObject> messages=new ArrayList<>();
        final Map<Integer,Row> pending=new HashMap<>(), shown=new HashMap<>();
        int getCurrentAccount(){return 0;}
        long peer=PEER;
        long getDialogId(){return peer;}
        boolean available(){return PrivateRecalls.available(0,peer);}
        boolean isPaused(){return false;}
        int mgGhostWindowMin(){return Integer.MIN_VALUE;}
        int mgGhostWindowMax(){return Integer.MAX_VALUE;}
        void inject(){shown.putAll(pending);pending.clear();}
        public void reset(int slot,long peer,Set<Integer> ids){
            if(slot==0 && peer==PEER && ids!=null)AndroidUtilities.runOnUIThread(this::prime);
        }
        // HOST_MEDIA
    }

    static void mediaPage() throws Exception {
        mediaSwitch(4); mediaSwitch(5);
        for(boolean fast:List.of(true,false)){
            MediaPage chat=new MediaPage();
            TLRPC.Message m=medium(PEER,fast?85:86,fast?RecallAttachment.PHOTO:RecallAttachment.FILE);
            MessagesStorage.messages.put(m.id,m);
            chat.messages.add(new MessageObject(m));
            RemoteIds ids=new RemoteIds();ids.add(m.id);capture(ids);
            DB.remove().run();UI.remove().run();
            if(fast)drain();
            ok(!chat.accept(ids,chat.messages,0,false) && chat.shown.isEmpty(),"no speculative text or media");
            chat.messages.clear();
            MessagesStorage.messages.clear();
            drain();
            ok(chat.shown.containsKey(m.id) && chat.shown.get(m.id).kind==m.media.syntheticKind,
                    "deleted media not reloaded in open page, fast="+fast);
            PrivateRecalls.detach(chat);
        }
        MediaPage reopened=new MediaPage();
        reopened.prime();drain();
        ok(reopened.shown.keySet().equals(Set.of(85,86)),"new page reloads both committed markers");
    }

    static void mediaPolicy(boolean storage, boolean afterWrite, boolean prior) throws Exception {
        mediaSwitch(5);
        State s = RecallSettings.active(0);
        TLRPC.Message m = medium(PEER, 93, RecallAttachment.FILE);
        if (prior) {
            s.files().appendEdit(new Row(PEER, m.id, 101, 199, "旧版本"));
            attachments(s).put(PEER, m.id, m.media.syntheticKind, m.media.cached);
        }
        MessagesStorage.messages.put(m.id, m);
        RemoteIds ids = new RemoteIds();
        ids.add(m.id);
        capture(ids);
        DB.remove().run();
        UI.remove().run();
        ok(RecallMedia.open == 1 && !IO_QUEUE.isEmpty(), "已持有句柄并进入文件队列");
        Runnable restrict = () -> {
            if (storage) MessagesStorage.dialogTtl = 20;
            else MessagesController.info.noforwards_peer_enabled = true;
        };
        if (afterWrite) AtomicFile.onMarker = restrict;
        else restrict.run();
        drain();
        ok(RecallMedia.open == 0, "权限变化后释放句柄");
        ok(RecallMedia.saves == (afterWrite ? 1 : 0), "读取次数不符 " + RecallMedia.saves);
        ok((storage ? MessagesStorage.dialogTtl > 0 : MessagesController.info.noforwards_peer_enabled),
                "未触发保护策略");
        if (prior) {
            ok(s.files().get(PEER, m.id) == null, "仅回滚新建标记");
            ok(s.files().edits(PEER, m.id).get(0).text.equals("旧版本"), "保留旧编辑记录");
            ok(Arrays.equals(attachments(s).get(PEER, m.id, m.media.syntheticKind), m.media.cached),
                    "不误删重试前的附件");
        } else {
            mediaAbsent(s, m);
            ok(!s.files().ids(PEER).contains(m.id), "回滚后不应残留消息编号");
        }
    }

    static void mediaQueueOrder() throws Exception {
        mediaSwitch(4);
        State s = RecallSettings.active(0);
        TLRPC.Message m = medium(PEER, 94, RecallAttachment.PHOTO);
        MessagesStorage.messages.put(m.id, m);
        RemoteIds ids = new RemoteIds();
        ids.add(m.id);
        capture(ids);
        PrivateRecalls.remove(0, PEER, ids);
        drain();
        ok(RecallMedia.saves == 1 && RecallMedia.open == 0, "先保存再清除，句柄已释放");
        mediaAbsent(s, m);
    }

    static void mediaAbort() throws Exception {
        mediaSwitch(5);
        State s=RecallSettings.active(0);
        for(int step=0;step<3;step++){
            TLRPC.Message m=medium(PEER,90+step,RecallAttachment.FILE);
            MessagesStorage.messages.put(m.id,m);
            RemoteIds ids=new RemoteIds();ids.add(m.id);capture(ids);
            DB.remove().run();
            ok(RecallMedia.open==1 && RecallMedia.saves==0,"only hold descriptor");
            if(step==0)MessagesController.info.noforwards_peer_enabled=true;
            if(step==1)FluxHost.visible=false;
            if(step==2){UI.remove().run();s.set(s.epoch,5,0,"off");}
            drain();
            MessagesController.info.noforwards_peer_enabled=false;
            FluxHost.visible=true;
            ok(RecallMedia.open==0 && RecallMedia.saves==0,"cancel and release without consuming bytes at "+step);
            mediaAbsent(s,m);
        }
    }

    static void nativeCleanup() throws Exception {
        mediaSwitch(4); mediaSwitch(5);
        State s = RecallSettings.active(0);
        TLRPC.Message p = medium(PEER, 71, RecallAttachment.PHOTO);
        TLRPC.Message f = medium(PEER, 73, RecallAttachment.FILE);
        f.media.document = new TLRPC.Document();
        TLRPC.DocumentAttribute name = new TLRPC.TL_documentAttributeFilename();
        name.file_name = "../folder\\private-report\n2026\u202e.pdf";
        f.media.document.attributes.add(name);
        byte[] photo = p.media.cached, file = f.media.cached;
        MessagesStorage.messages.put(71, p);
        MessagesStorage.messages.put(73, f);
        RemoteIds ids = new RemoteIds();
        ids.addAll(List.of(71, 73));
        Set<Integer> seen = new HashSet<>();
        PrivateRecalls.Listener page = (slot, peer, updates) -> {
            if (slot == 0 && peer == PEER && updates != null) seen.addAll(updates);
        };
        PrivateRecalls.observe(page);
        capture(ids);
        DB.remove().run();
        ok(RecallMedia.saves == 0, "no media read or write before live policy check");
        // MessagesStorage and FileLoader delete original paths while the main queue is busy.
        MessagesStorage.messages.clear();
        p.media.cached = f.media.cached = null;
        drain();
        ok(seen.equals(Set.of(71, 73)), "open chat missed both media after native cache cleanup: " + seen);
        ok(RecallMedia.open == 0, "no outstanding descriptors");
        PrivateRecalls.detach(page);
        p.media.cached = photo;
        f.media.cached = file;
        mediaSaved(s,p); mediaSaved(s,f);
        RecallVault vault = s.files();
        ok(vault.get(PEER, 71).fileName.isEmpty()
                && vault.get(PEER, 73).fileName.equals("private-report_2026_.pdf"),
                "only safe document basename retained after native removal");
        byte[] marker = Files.readAllBytes(vault.record(PEER,73).path(vault.label(PEER,73)).toPath());
        ok(!new String(marker, StandardCharsets.ISO_8859_1).contains("private-report"), "encrypted name");
        ok(restored(PEER).equals(List.of(73, 71)), "re-enter with no original messages");
    }

    static void mediaNotice() throws Exception {
        mediaSwitch(5);
        TLRPC.Message miss = medium(PEER, 75, RecallAttachment.FILE);
        miss.media.cached = null;
        Toast.last = "";
        removeRemote(miss);
        mediaAbsent(RecallSettings.active(0),miss);
        ok(Toast.last.contains("未能保留") && Toast.last.contains("下载"), "cache miss disappeared silently");
    }

    static void mediaRepeat() throws Exception {
        mediaSwitch(4);mediaSwitch(5);
        State s=RecallSettings.active(0);
        TLRPC.Message p=medium(PEER,51,RecallAttachment.PHOTO);
        Set<Integer> refreshed=new HashSet<>();
        PrivateRecalls.Listener listener=(slot,peer,ids)->{
            if(slot==0 && peer==PEER && ids!=null)refreshed.addAll(ids);
        };
        PrivateRecalls.observe(listener);
        removeRemote(p);mediaSaved(s,p);
        PrivateRecalls.detach(listener);
        ok(refreshed.equals(Set.of(51)),"refresh just the newly persisted media row");
        Row original=s.files().get(PEER,p.id);
        Path file=attachments(s).path(PEER,p.id).toPath();
        byte[] ciphertext=Files.readAllBytes(file);
        removeRemote(p);
        TLRPC.Message changed=medium(PEER,p.id,RecallAttachment.PHOTO);
        changed.media.cached=new byte[]{1,2,3};removeRemote(changed);
        changed.media.cached=null;removeRemote(changed);
        removeRemote(medium(PEER,p.id,RecallAttachment.FILE));
        mediaSaved(s,p);
        ok(Arrays.equals(ciphertext,Files.readAllBytes(file)) && s.files().get(PEER,p.id).received==original.received,
                "redelivery neither replaces nor drops existing attachment");
        ok(restored(PEER).equals(List.of(p.id)),"single row after redelivery");
        TLRPC.Message next=medium(PEER,52,RecallAttachment.FILE);
        removeRemote(next);mediaSaved(s,next);
    }

    static List<Path> pendingFiles(State state) throws Exception {
        Path dir = Path.of("records", "illgram-recalls-v1", state.epoch, "pending");
        if (!Files.exists(dir)) return List.of();
        try (var files = Files.walk(dir)) {
            return files.filter(Files::isRegularFile).toList();
        }
    }

    static void pendingMedia(String mode) throws Exception {
        mediaSwitch(5);
        State s = RecallSettings.active(0);
        var m = medium(PEER, 93, RecallAttachment.FILE);
        m.media.document = new TLRPC.Document();
        m.media.document.file_name = "pending-test-data.pdf";
        boolean afterMarker = mode.startsWith("marker");
        boolean prior = mode.endsWith("Prior");
        if (prior) {
            s.files().appendEdit(new Row(PEER, m.id, 101, 199, "原编辑记录"));
            attachments(s).put(PEER, m.id, m.media.syntheticKind, m.media.cached);
        }
        if (afterMarker) AtomicFile.onMarker = () -> stall = DB;
        else RecallMedia.afterAttachment = () -> stall = UI;
        removeRemote(m);
        AtomicFile.onMarker = RecallMedia.afterAttachment = null;
        ok(timeouts == 1 && RecallMedia.open == 0 && RecallMedia.saves == 1, "复核超时注入不正确");
        ok(s.files().get(PEER, m.id) == null && !restored(PEER).contains(m.id), "待复核记录出现在聊天");
        ok(Arrays.equals(m.media.cached, attachments(s).get(PEER, m.id, m.media.syntheticKind)),
                mode + " 复核超时删除了已写好的附件");
        var files = pendingFiles(s);
        ok(files.size() == 1 && !new String(Files.readAllBytes(files.get(0)), StandardCharsets.ISO_8859_1)
                .contains(m.media.document.file_name), "待复核凭据缺失或文件名泄露");
        ok(!delayed.isEmpty(), "未安排延迟复核");
        if (mode.endsWith("Restart")) {
            delayed.clear();
            RecallSettings.revisions.clear();
            RecallSettings.resumeCleanup();
        } else if (mode.endsWith("Expire")) {
            long future = System.currentTimeMillis() + java.util.concurrent.TimeUnit.HOURS.toMillis(25);
            PrivateRecalls.class.getDeclaredMethod("resumePending", State.class, long.class).invoke(null, s, future);
        } else if (mode.endsWith("Delete")) {
            PrivateRecalls.remove(0, PEER, Set.of(m.id));
        } else if (mode.endsWith("Range")) {
            PrivateRecalls.removeRange(0, PEER, m.date, m.date);
        } else if (mode.endsWith("Deny") || prior) {
            MessagesController.info.noforwards_peer_enabled = true;
        }
        drain();
        for (Runnable retry : new ArrayList<>(delayed)) {
            delayed.remove(retry);
            retry.run();
            drain();
        }
        ok(pendingFiles(s).isEmpty(), "复核或清理后残留凭据 " + mode);
        if (mode.endsWith("Restart") || mode.endsWith("Allow")) {
            mediaSaved(s, m);
            ok(restored(PEER).contains(m.id) && m.media.document.file_name.equals(s.files().get(PEER, m.id).fileName),
                    "通过后未恢复原文件名或聊天条目");
        } else if (prior) {
            ok(s.files().get(PEER,m.id) == null && s.files().edits(PEER,m.id).size() == 1
                    && Arrays.equals(m.media.cached, attachments(s).get(PEER,m.id,m.media.syntheticKind)),
                    "拒绝时不得删除本次写入前已有的附件与编辑记录");
        } else {
            mediaAbsent(s, m);
        }
    }

    static void mediaMarkerFailure() throws Exception {
        mediaSwitch(4);
        State s = RecallSettings.active(0);
        // DraftFiles.write 自验、saveMedia 再次读取，两个阶段均可能遇到暂时的读取错误。
        for (int read = 1; read <= 2; read++) {
            TLRPC.Message m = medium(PEER, 60 + read, RecallAttachment.PHOTO);
            AtomicFile.failMarkerRead = read;
            removeRemote(m);
            ok(AtomicFile.failMarkerRead == 0 && Toast.last.contains("不可用"), "read failure exercised");
            mediaSaved(s, m);
            ok(restored(PEER).contains(m.id), "intact copy available after transient read failure");
        }
        TLRPC.Message rejected = medium(PEER, 63, RecallAttachment.PHOTO);
        AtomicFile.rejectMarker = true;
        removeRemote(rejected);
        mediaAbsent(s, rejected);
        TLRPC.Message existing = medium(PEER, 64, RecallAttachment.PHOTO);
        attachments(s).put(PEER, existing.id, RecallAttachment.PHOTO, existing.media.cached);
        removeRemote(existing);
        ok(s.files().get(PEER, existing.id) == null && attachments(s).contains(PEER, existing.id),
                "never roll back an attachment that predates this write");
        AtomicFile.rejectMarker = false;
        removeRemote(rejected);
        removeRemote(existing);
        mediaSaved(s, rejected);
        mediaSaved(s, existing);
    }

    static void mediaPartialCleanup(String scope) throws Exception {
        mediaSwitch(4);
        State s = RecallSettings.active(0);
        TLRPC.Message first = medium(PEER, 73, RecallAttachment.PHOTO);
        TLRPC.Message blocked = medium(PEER, 72, RecallAttachment.PHOTO);
        TLRPC.Message last = medium(PEER, 71, RecallAttachment.PHOTO);
        TLRPC.Message outside = medium(PEER, 70, RecallAttachment.PHOTO);
        first.date = blocked.date = last.date = 110;
        outside.date = 111;
        for (TLRPC.Message m : List.of(first, blocked, last, outside)) {
            removeRemote(m);
            mediaSaved(s, m);
        }
        // A malformed auxiliary entry blocks exactly one deletion even on privileged test hosts.
        Path obstruction = Path.of(attachments(s).path(PEER, blocked.id) + ".new");
        Files.createDirectory(obstruction);
        Set<Integer> requested = Set.of(first.id, blocked.id, last.id);
        boolean dialog = scope.equals("dialog");
        List<Set<Integer>> resets = new ArrayList<>();
        PrivateRecalls.Listener pending = (slot, peer, ids) -> {
            if (slot == 0 && peer == PEER) resets.add(ids);
        };
        PrivateRecalls.observe(pending);
        if (dialog) PrivateRecalls.remove(0, PEER, null);
        else if (scope.equals("range")) PrivateRecalls.removeRange(0, PEER, 110, 110);
        else PrivateRecalls.remove(0, PEER, requested);
        drain();
        PrivateRecalls.detach(pending);
        ok(resets.size() == 1 && Objects.equals(resets.get(0), dialog ? null : requested),
                "cancel queued previews only within the requested scope");
        ok(Toast.last.contains("不可用"), "partial cleanup reported");
        mediaAbsent(s, first);
        mediaAbsent(s, last);
        if (dialog) mediaAbsent(s, outside);
        else mediaSaved(s, outside);
        Files.delete(obstruction);
        mediaSaved(s, blocked);
        PrivateRecalls.remove(0, PEER, List.of(blocked.id));
        drain();
        mediaAbsent(s, blocked);
    }

    static void mediaCleanup() throws Exception {
        mediaSwitch(4);mediaSwitch(5);
        State s=RecallSettings.active(0);
        TLRPC.Message p=medium(PEER,41,RecallAttachment.PHOTO), f=medium(PEER,42,RecallAttachment.FILE);
        f.date=105;
        removeRemote(p);removeRemote(f);mediaSaved(s,p);mediaSaved(s,f);
        chat(-80,false);
        TLRPC.Message group=medium(-80,41,RecallAttachment.FILE);
        removeRemote(group);mediaSaved(s,group);
        Path attachment=attachments(s).path(PEER,41).toPath();
        Files.copy(attachment,Path.of(attachment+".bak"));
        Files.copy(attachment,Path.of(attachment+".new"));
        PrivateRecalls.remove(0,PEER,List.of(41));drain();
        mediaAbsent(s,p);mediaSaved(s,f);mediaSaved(s,group);
        ok(Files.notExists(attachment.getParent()),"single cleanup removes attachment and backup files");
        PrivateRecalls.removeRange(0,PEER,105,105);drain();
        mediaAbsent(s,f);mediaSaved(s,group);
        PrivateRecalls.remove(0,-80,null);drain();
        mediaAbsent(s,group);
        removeRemote(p);mediaSaved(s,p);
        clear();mediaAbsent(s,p);
        ok(KeyStore.keys.isEmpty(),"clear removes vault key");
        mediaSwitch(5);
        State fresh=RecallSettings.active(0);
        removeRemote(f);mediaSaved(fresh,f);
        RecallSettings.logout(0);drain();mediaAbsent(fresh,f);
        ok(KeyStore.keys.isEmpty(),"logout removes key and attachment");
    }

    static void queuedScope(int target, boolean saving) throws Exception {
        toggle();
        State original = RecallSettings.active(0);
        capture(event(5, 5));
        drain();
        RecallSettings.toggle(menu, target, null);
        IO_QUEUE.remove().run();
        if (saving) UI.remove().run();
        capture(event(7, 7));
        DB.add(MessagesStorage.messages::clear);
        if (!saving) {
            UI.remove().run();
            IO_QUEUE.remove().run();
        }
        drain();
        State updated = RecallSettings.active(0);
        ok(updated.epoch.equals(original.epoch) && updated.since == original.since
                && updated.starts()[target] > 0, "independent consent");
        ok(history(Set.of()).equals(List.of(7, 5)), "capture while switching " + target + "/" + saving);
    }

    static void queuedCancellation() throws Exception {
        toggle();
        toggle(3);
        State active = RecallSettings.active(0);
        var batch = event(81, 81);
        MessageObject item = new MessageObject(MessagesStorage.messages.get(81));
        capture(batch);
        DB.remove().run();
        UI.remove().run();
        Runnable delayed = IO_QUEUE.remove();
        toggle();
        toggle();
        delayed.run();
        drain();
        ok(active.files().get(PEER, 81) == null && PrivateRecalls.live(0, PEER, batch, item) == null,
                "same-second off/on must still reject stale text");

        capture(event(82, 82));
        Runnable oldQuery = DB.remove();
        clear();
        toggle();
        oldQuery.run();
        drain();
        ok(history(Set.of()).isEmpty(), "clearing and re-enabling invalidates old work");
        capture(event(83, 83));
        oldQuery = DB.remove();
        UserConfig.owners[0] = new UserConfig(97);
        toggle();
        oldQuery.run();
        drain();
        ok(history(Set.of()).isEmpty(), "replacing the login invalidates old work");

        toggle(4);
        TLRPC.Message photo = medium(PEER, 84, RecallAttachment.PHOTO);
        var media = event(84, 84);
        MessagesStorage.messages.put(84, photo);
        capture(media);
        oldQuery = DB.remove();
        toggle(1);
        oldQuery.run();
        drain();
        mediaSaved(RecallSettings.active(0), photo);
        photo = medium(PEER, 85, RecallAttachment.PHOTO);
        media = event(85, 85);
        MessagesStorage.messages.put(85, photo);
        capture(media);
        oldQuery = DB.remove();
        toggle(4);
        oldQuery.run();
        drain();
        mediaAbsent(RecallSettings.active(0), photo);

        toggle(3);
        event(9, 9);
        TLRPC.Message next = inbound(new TLRPC.TL_message(), PEER);
        next.id = 9; next.date = 110; next.edit_date = 120;
        PrivateRecalls.beforeEdits(0, PEER, List.of(next), null, null);
        oldQuery = DB.remove();
        toggle(2);
        oldQuery.run();
        drain();
        ok(versions(PEER, 9).equals(List.of("合成文本9")), "editing survives channel toggle");
    }

    // Execute the actual host range method, supplying only its asynchronous boundaries.
    static class NotificationCenter { static int messagesDeleted; }
    static class RangeHost {
        int currentAccount, requests, completed, marks;
        java.util.function.BiConsumer<Object, Object> pending;
        RangeHost getConnectionsManager() { return this; }
        RangeHost getMessagesStorage() { return this; }
        RangeHost getNotificationCenter() { return this; }
        RangeHost getStorageQueue() { return this; }
        Object getInputPeer(long id) { return new Object(); }
        void sendRequest(Object req, java.util.function.BiConsumer<Object, Object> callback) {
            requests++;
            pending = callback;
        }
        void postRunnable(Runnable r) { DB.add(r); }
        void postNotificationName(Object... args) {}
        void processNewDifferenceParams(Object... args) {}
        ArrayList<Integer> getCachedMessagesInRange(Object... args) { return new ArrayList<>(); }
        void markMessagesAsDeleted(Object... args) { marks++; }
        void updateDialogsWithDeletedMessages(Object... args) {}
        void begin() { deleteMessagesRange(PEER, 0, 102, 102, false, () -> completed++); }
        void respond(int offset) {
            TLRPC.TL_messages_affectedHistory response = new TLRPC.TL_messages_affectedHistory();
            response.offset = offset;
            var handler = pending;
            pending = null;
            handler.accept(response, offset < 0 ? new Object() : null);
            drain();
        }
        // HOST_RANGE
    }

    static void rangeOwner() throws Exception {
        toggle();
        capture(event(1, 2));
        drain();
        RangeHost host = new RangeHost();
        host.begin();
        host.respond(-1);
        ok(host.completed == 1 && host.marks == 0 && history(Set.of()).equals(List.of(2, 1)),
                "failed or cancelled request must not delete local copies");
        host.begin();
        host.respond(1);
        ok(host.pending != null && host.completed == 1 && host.marks == 1
                && history(Set.of()).equals(List.of(2)), "first successful page cleans matching dates only");
        clear();
        toggle();
        capture(event(1, 1));
        drain();
        host.respond(0);
        ok(host.completed == 2 && history(Set.of()).equals(List.of(1)), "pagination cannot rebind a new vault");
        host.begin();
        int requests = host.requests;
        int marks = host.marks;
        UserConfig.owners[0] = new UserConfig(97);
        toggle();
        capture(event(1, 1));
        drain();
        host.respond(1);
        ok(history(Set.of()).equals(List.of(1)) && host.requests == requests && host.marks == marks
                && host.completed == 3, "late response cannot touch a replacement account or continue pagination");
        host.begin();
        host.respond(0);
        ok(host.completed == 4 && history(Set.of()).isEmpty(), "ordinary direct range still works");
    }

    static void chatProtectionRace() throws Exception {
        toggle(0);
        toggle(1);
        toggle(3);
        toggle(4);
        State s = RecallSettings.active(0);
        // 普通群 -80 当前在本地库与内存里尚未刷新 noforwards，但同批下发了 TL_updateChat(80)。
        chat(-80, false);
        TL_update.TL_updateChat chatUpdate = new TL_update.TL_updateChat();
        chatUpdate.chat_id = 80;

        // 1. 普通群文本撤回（走 deletedMessages.get(0)，batch.dialog == 0）同批带 TL_updateChat 时必须拦截，
        //    同时不能误伤同批里的其他未变更私聊。
        TLRPC.Message groupMsg = groupMessage(-80, 101, "group-race-delete");
        TLRPC.Message privateMsg = inbound(new TLRPC.TL_message(), PEER);
        privateMsg.id = 102;
        privateMsg.message = "private-unaffected";
        MessagesStorage.messages.put(101, groupMsg);
        MessagesStorage.messages.put(102, privateMsg);
        PrivateRecalls.RemoteIds mixed = new PrivateRecalls.RemoteIds();
        mixed.add(101);
        mixed.add(102);
        PrivateRecalls.beforeDeletion(0, mixed, List.of(chatUpdate), null);
        drain();
        ok(s.files().get(-80, 101) == null, "basic group delete racing TL_updateChat must be skipped");
        ok(PrivateRecalls.live(0, -80, mixed, new MessageObject(groupMsg)) == null,
                "basic group live ghost racing TL_updateChat must be rejected");
        ok(s.files().get(PEER, 102) != null && s.files().get(PEER, 102).text.equals("private-unaffected"),
                "unrelated dialog in same batch must still be captured");

        // 2. 普通群媒体撤回同批带 TL_updateChat 时必须拦截且不触发缓存读取。
        int savesBefore = RecallMedia.saves;
        TLRPC.Message groupPhoto = medium(-80, 103, RecallAttachment.PHOTO);
        MessagesStorage.messages.put(103, groupPhoto);
        PrivateRecalls.RemoteIds mediaBatch = new PrivateRecalls.RemoteIds();
        mediaBatch.add(103);
        PrivateRecalls.beforeDeletion(0, mediaBatch, List.of(chatUpdate), null);
        drain();
        mediaAbsent(s, groupPhoto);
        ok(RecallMedia.saves == savesBefore, "basic group media racing TL_updateChat must not reach cache save");

        // 3. 普通群编辑同批带 TL_updateChat 时必须拦截。
        TLRPC.Message beforeEdit = groupMessage(-80, 104, "group-before-edit");
        TLRPC.Message afterEdit = groupMessage(-80, 104, "group-after-edit");
        afterEdit.edit_date = 150;
        MessagesStorage.messages.put(104, beforeEdit);
        PrivateRecalls.beforeEdits(0, -80, List.of(afterEdit), List.of(chatUpdate), null);
        drain();
        ok(s.files().edits(-80, 104).isEmpty(), "basic group edit racing TL_updateChat must be skipped");

        // 4. 其他群的 TL_updateChat 不应误拦截普通群 -80；且无变更通知时正常捕获删除与编辑。
        TL_update.TL_updateChat otherChat = new TL_update.TL_updateChat();
        otherChat.chat_id = 89;
        TLRPC.Message normalDelete = groupMessage(-80, 105, "group-normal-delete");
        MessagesStorage.messages.put(105, normalDelete);
        PrivateRecalls.RemoteIds okBatch = new PrivateRecalls.RemoteIds();
        okBatch.add(105);
        PrivateRecalls.beforeDeletion(0, okBatch, List.of(otherChat), null);
        PrivateRecalls.beforeEdits(0, -80, List.of(afterEdit), List.of(otherChat), null);
        drain();
        ok(s.files().get(-80, 105) != null && s.files().get(-80, 105).text.equals("group-normal-delete"),
                "other basic group's TL_updateChat must not block unrelated group delete");
        ok(versions(-80, 104).equals(List.of("group-before-edit")),
                "other basic group's TL_updateChat must not block unrelated group edit");
    }

    static void commitFailureEnablePreservesExisting() throws Exception {
        toggle(0);
        toggle(3);
        mediaSwitch(4);
        State before = RecallSettings.active(0);
        capture(event(201, 201));
        drain();
        TLRPC.Message editNext = inbound(new TLRPC.TL_message(), PEER);
        editNext.id = 201; editNext.date = 302; editNext.edit_date = 310; editNext.message = "已编辑";
        PrivateRecalls.beforeEdits(0, PEER, List.of(editNext), null, null);
        drain();
        TLRPC.Message photo = medium(PEER, 202, RecallAttachment.PHOTO);
        removeRemote(photo);
        String savedKey = UserConfig.getInstance(0).prefs.values.get(RecallSettings.KEY);
        String savedCopy = UserConfig.getInstance(0).prefs.values.get(RecallSettings.COPY);

        // Single commit failure when enabling another switch must not wipe existing switches.
        Toast.last = "";
        UserConfig.getInstance(0).prefs.fail = true;
        toggle(1);
        ok(Toast.last.contains("未能保存"), "enable failure must report storage error");
        State afterSingle = RecallSettings.active(0);
        ok(afterSingle != null && afterSingle.epoch.equals(before.epoch), "existing vault preserved on enable failure");
        ok(afterSingle.since == before.since && afterSingle.edits == before.edits
                && afterSingle.photos == before.photos && afterSingle.groups == 0,
                "existing switches preserved and failed switch stays off");
        ok(savedKey.equals(UserConfig.getInstance(0).prefs.values.get(RecallSettings.KEY))
                && savedCopy.equals(UserConfig.getInstance(0).prefs.values.get(RecallSettings.COPY)),
                "memory preferences restored exactly");
        ok(savedKey.equals(UserConfig.getInstance(0).prefs.disk.get(RecallSettings.KEY))
                && savedCopy.equals(UserConfig.getInstance(0).prefs.disk.get(RecallSettings.COPY)),
                "persisted preferences untouched");
        ok(history(Set.of()).equals(List.of(202, 201)) && versions(PEER, 201).equals(List.of("合成文本201")),
                "existing copies and edit history remain accessible");

        // Sustained commit failure (e.g., disk full) must also roll back memory and keep disk intact.
        Toast.last = "";
        UserConfig.getInstance(0).prefs.alwaysFail = true;
        toggle(2);
        ok(Toast.last.contains("未能保存"), "sustained enable failure reported");
        State afterSustained = RecallSettings.active(0);
        ok(afterSustained != null && afterSustained.since == before.since && afterSustained.edits == before.edits
                && afterSustained.photos == before.photos && afterSustained.channels == 0,
                "sustained failure keeps previous switches and does not enable target");
        ok(savedKey.equals(UserConfig.getInstance(0).prefs.disk.get(RecallSettings.KEY))
                && savedCopy.equals(UserConfig.getInstance(0).prefs.disk.get(RecallSettings.COPY)),
                "sustained failure preserves persisted KEY and COPY");
        UserConfig.getInstance(0).prefs.alwaysFail = false;

        // Retry enabling switch 1 succeeds without losing earlier switches.
        toggle(1);
        State retried = RecallSettings.active(0);
        ok(retried != null && retried.since == before.since && retried.edits == before.edits
                && retried.photos == before.photos && retried.groups > 0,
                "retry enables new switch alongside existing ones");
    }

    static void commitFailureFirstEnable() throws Exception {
        Toast.last = "";
        UserConfig.getInstance(0).prefs.fail = true;
        toggle(0);
        ok(Toast.last.contains("未能保存"), "first enable failure reported");
        ok(!PrivateRecalls.enabled(0) && RecallSettings.status(0).epoch == null,
                "first enable failure leaves no active switch or epoch");
        ok(!UserConfig.getInstance(0).prefs.values.containsKey(RecallSettings.KEY)
                && !UserConfig.getInstance(0).prefs.values.containsKey(RecallSettings.COPY),
                "first enable failure removes uncommitted KEY and COPY from memory");
        ok(!UserConfig.getInstance(0).prefs.disk.containsKey(RecallSettings.KEY)
                && !UserConfig.getInstance(0).prefs.disk.containsKey(RecallSettings.COPY),
                "first enable failure leaves disk empty");
        ok(KeyStore.keys.isEmpty(), "uncommitted vault key discarded on first enable failure");

        Toast.last = "";
        UserConfig.getInstance(0).prefs.alwaysFail = true;
        toggle(0);
        UserConfig.getInstance(0).prefs.alwaysFail = false;
        ok(Toast.last.contains("未能保存") && !PrivateRecalls.enabled(0)
                && RecallSettings.status(0).epoch == null && KeyStore.keys.isEmpty(),
                "sustained first enable failure also leaves clean state");

        toggle(0);
        ok(PrivateRecalls.enabled(0) && RecallSettings.active(0).since > 0, "subsequent enable works");
    }

    static void commitFailureDisableOnePreservesOthers() throws Exception {
        toggle(0);
        toggle(3);
        State before = RecallSettings.active(0);
        capture(event(211, 211));
        drain();
        TLRPC.Message editNext = inbound(new TLRPC.TL_message(), PEER);
        editNext.id = 211; editNext.date = 312; editNext.edit_date = 320; editNext.message = "改动";
        PrivateRecalls.beforeEdits(0, PEER, List.of(editNext), null, null);
        drain();
        String savedKey = UserConfig.getInstance(0).prefs.disk.get(RecallSettings.KEY);

        // Disabling one switch when commit fails must fail-closed for that switch without wiping other switches.
        capture(event(212, 212));
        Runnable stalePrivate = DB.remove();
        Toast.last = "";
        UserConfig.getInstance(0).prefs.fail = true;
        toggle(0);
        stalePrivate.run();
        drain();
        ok(Toast.last.contains("未能保存"), "disable failure reported");
        State after = RecallSettings.active(0);
        ok(after != null && after.epoch.equals(before.epoch), "vault handle kept when disabling one switch fails");
        ok(after.since == 0, "disabled target switch fails closed in memory");
        ok(after.edits == before.edits, "unrelated edits switch survives failed disable of private switch");
        ok(after.files().get(PEER, 212) == null, "queued capture for disabled target cancelled");
        ok(versions(PEER, 211).equals(List.of("合成文本211")), "edit history remains readable");
        ok(savedKey.equals(UserConfig.getInstance(0).prefs.disk.get(RecallSettings.KEY)),
                "persisted KEY not destroyed by remove(KEY)");
    }

    static void commitFailureClearConsistency() throws Exception {
        toggle(0);
        toggle(2);
        toggle(3);
        State before = RecallSettings.active(0);
        chat(-82, false);
        PrivateRecalls.restrictHistory(0, -82, 4);
        drain();
        capture(event(221, 221));
        drain();
        ok(before.floor(-82) == 4, "floor recorded before clear");

        // 1. Cleanup journal commit fails: memory journal must not remain polluted.
        Toast.last = "";
        ApplicationLoader.applicationContext.journal.fail = true;
        clear();
        ok(Toast.last.contains("未能保存"), "journal commit failure reported");
        ok(!RecallSettings.cleanup().contains(before.epoch), "failed journal write must not pollute cleanup memory");
        State afterJournalFail = RecallSettings.active(0);
        ok(afterJournalFail != null && afterJournalFail.since == before.since
                && afterJournalFail.channels == before.channels && afterJournalFail.edits == before.edits
                && afterJournalFail.floor(-82) == 4,
                "all switches and floors intact after journal commit failure");

        // 2. Journal commit succeeds, preferences commit fails once: rollback cleanup and preferences cleanly.
        Toast.last = "";
        UserConfig.getInstance(0).prefs.fail = true;
        clear();
        ok(Toast.last.contains("未能保存"), "clear prefs commit failure reported");
        ok(!RecallSettings.cleanup().contains(before.epoch),
                "cleanup journal rolled back when clear commit fails so erasePending is consistent");
        State afterClearFail = RecallSettings.active(0);
        ok(afterClearFail != null && afterClearFail.epoch.equals(before.epoch)
                && afterClearFail.since == before.since && afterClearFail.channels == before.channels
                && afterClearFail.edits == before.edits && afterClearFail.floor(-82) == 4,
                "all switches, COPY and floors restored when clear commit fails");
        ok(history(Set.of()).equals(List.of(221)), "copies survive failed clear");
        RecallSettings.resumeCleanup();
        drain();
        ok(history(Set.of()).equals(List.of(221)) && !KeyStore.keys.isEmpty(),
                "resumeCleanup does not erase vault after rolled-back clear");

        // 3. Journal commit succeeds, then both preferences commit and journal revert fail:
        //    cleanup memory stays aligned with disk (fail-closed) and prefs disk is not clobbered by remove(KEY).
        String savedDiskKey = UserConfig.getInstance(0).prefs.disk.get(RecallSettings.KEY);
        Toast.last = "";
        ApplicationLoader.applicationContext.journal.failAfter = 1;
        UserConfig.getInstance(0).prefs.alwaysFail = true;
        clear();
        UserConfig.getInstance(0).prefs.alwaysFail = false;
        ApplicationLoader.applicationContext.journal.failAfter = -1;
        ok(Toast.last.contains("未能保存"), "double failure reported");
        ok(RecallSettings.cleanup().contains(before.epoch),
                "unreverted cleanup stays marked in memory to match disk");
        ok(!PrivateRecalls.enabled(0), "account stays fail-closed when cleanup remains on disk");
        ok(savedDiskKey.equals(UserConfig.getInstance(0).prefs.disk.get(RecallSettings.KEY)),
                "no stray remove(KEY) overwrote persisted preferences");
    }

    // 26g 只有明确新注册或确认全新安装，才允许无记录时建立新的加密库。
    static State six(int slot) {
        State state = RecallSettings.active(slot);
        ok(state != null && Arrays.equals(state.starts(), new int[]{100,100,100,100,100,100}),
                "本次登录的六项必须同时生效");
        return state;
    }

    static void defaultsCapture() throws Exception {
        RecallInstall.first = true;
        RecallSettings.foreground(0);
        RecallSettings.foreground(0);
        ok(!PrivateRecalls.enabled(0), "准备未完成不能捕获");
        drain();
        State s = six(0);
        ok(KeyStore.keys.size() == 1 && !PrivateRecalls.enabled(1), "只准备一个账号一次");
        ok(RecallSettings.autoEnabled(RecallSettings.notice(0)), "有一次性提示");
        ok(RecallSettings.dismissNotice(s) && RecallSettings.notice(0) == null, "关闭提示");
        UserConfig restored = new UserConfig(s.uid);
        restored.prefs.values.putAll(UserConfig.owners[0].prefs.values);
        UserConfig.owners[0] = restored;
        RecallSettings.foreground(0);
        drain();
        ok(s.sameVault(six(0)) && RecallSettings.notice(0) == null, "重开不重复提示或更换副本");
        var batch = event(31, 35);
        MessagesStorage.messages.get(32).date = 100;
        MessagesStorage.messages.get(33).noforwards = true;
        MessagesStorage.messages.get(34).ttl_period = 10;
        MessagesStorage.messages.get(35).destroyTime = 1000;
        capture(batch);
        drain();
        ok(history(Set.of()).equals(List.of(31)), "只保存开启后的合规私聊文字");
        byte[] disk = Files.readAllBytes(record(s, 31));
        ok(!new String(disk, StandardCharsets.UTF_8).contains("合成文本31"), "不得明文落盘");
        for (long peer : new long[]{-80, -82}) {
            chat(peer, false);
            removeRemote(groupMessage(peer, 51, "合成群或频道"));
            ok("合成群或频道".equals(s.files().get(peer, 51).text), "按对话隔离的文字副本");
        }
        for (int kind : new int[]{RecallAttachment.PHOTO, RecallAttachment.FILE}) {
            TLRPC.Message m = medium(PEER, 60 + kind, kind);
            removeRemote(m);
            mediaSaved(s, m);
        }
        chat(-81, true);
        MessagesStorage.messages.put(70, groupMessage(-81, 70, "旧版"));
        TLRPC.Message edited = groupMessage(-81, 70, "新版");
        edited.edit_date = 140;
        PrivateRecalls.beforeEdits(0, -81, List.of(edited), null, null);
        drain();
        ok(versions(-81, 70).equals(List.of("旧版")), "可读回编辑前的文字");
        capture(event(75, 75));
        RecallSettings.show(menu);
        UItem all = menu.opened.rows().get(0);
        ok(all.kind.equals("check") && all.checked, "总开关在六项前");
        menu.opened.click(all, null, 0, 0, 0);
        ok(!PrivateRecalls.enabled(0), "点总关时立即停止");
        capture(event(76, 76));
        drain();
        ok(s.files().get(PEER, 75) == null && s.files().get(PEER, 76) == null, "队列和新增都不能保存");
        ok(s.files().get(PEER, 31) != null, "关闭不删历史");
        RecallSettings.foreground(0);
        drain();
        ok(!PrivateRecalls.enabled(0) && RecallSettings.notice(0) == null, "手动关闭后保持");
        clear();
        Context restarted = new Context();
        restarted.choices.values.putAll(ApplicationLoader.applicationContext.choices.disk);
        ok(!restarted.choices.values.isEmpty(), "清除前已持久保存关闭决定");
        ApplicationLoader.applicationContext = restarted;
        RecallSettings.foreground(0);
        drain();
        ok(!PrivateRecalls.enabled(0) && RecallSettings.notice(0) == null, "清除不复开");
        RecallSettings.logout(0);
        drain();
        UserConfig.owners[0] = new UserConfig(99);
        UserConfig.owners[1] = new UserConfig(s.uid);
        UserConfig.selectedAccount = 1;
        RecallSettings.foreground(1);
        drain();
        ok(!PrivateRecalls.enabled(1) && RecallSettings.notice(1) == null, "跨槽重登仍关闭");
        UserConfig.selectedAccount = 0;
        RecallSettings.foreground(0);
        drain();
        six(0);
    }

    static void defaultsUpgrade() {
        RecallSettings.foreground(0);
        drain();
        State prompt = RecallSettings.notice(0);
        ok(prompt != null && !prompt.enabled() && KeyStore.keys.isEmpty(), "旧版无记录不能擅自保存");
        UserConfig.selectedAccount = 1;
        ok(!RecallSettings.dismissNotice(prompt), "换号后旧卡无效");
        RecallSettings.newLogin(1);
        RecallSettings.foreground(1);
        drain();
        six(1);
        UserConfig.selectedAccount = 0;
        ok(RecallSettings.dismissNotice(prompt), "保留现状");
        RecallSettings.foreground(0);
        drain();
        ok(RecallSettings.notice(0) == null && !PrivateRecalls.enabled(0), "下次不重复询问");
        UserConfig.owners[0] = new UserConfig(123);
        State legacy = RecallSettings.status(0);
        String prefix = legacy.owner + "/" + UUID.randomUUID();
        SharedPreferences prefs = legacy.preferences;
        prefs.values.put(RecallSettings.COPY, prefix);
        for (String suffix : new String[]{"", "/0/50/0/80/0"}) {
            for (int start : new int[]{0, 42}) {
                String raw = prefix + "/" + start + "/" + UUID.randomUUID() + suffix;
                prefs.values.put(RecallSettings.KEY, raw);
                RecallSettings.foreground(0);
                drain();
                int[] expected = suffix.isEmpty() ? new int[]{start,0,0,0,0,0} : new int[]{start,0,50,0,80,0};
                State loaded = RecallSettings.status(0);
                ok(Arrays.equals(loaded.starts(), expected) && loaded.raw.equals(raw)
                        && RecallSettings.notice(0) == null, "原有四段或九段逐项不变");
            }
        }
        RecallInstall.first = true;
        prefs.values.remove(RecallSettings.KEY);
        RecallSettings.foreground(0);
        drain();
        ok(!PrivateRecalls.enabled(0), "只有副本索引不得开启");
        prefs.values.put(RecallSettings.KEY, "invalid");
        RecallSettings.foreground(0);
        drain();
        ok(!PrivateRecalls.enabled(0), "损坏记录不得开启");
    }

    static void defaultsLock() {
        RecallInstall.first = true;
        UserConfig u = UserConfig.owners[0];
        for (int i = 0; i < 6; i++) {
            u.loaded = i != 0;
            SharedConfig.appLocked = i == 1;
            SharedConfig.isWaitingForPasscodeEnter = i == 2;
            ApplicationLoader.mainInterfacePaused = i == 3;
            FluxHost.visible = i != 4;
            u.prefs.unavailable = i == 5;
            RecallSettings.foreground(0);
            drain();
            ok(!PrivateRecalls.enabled(0) && KeyStore.keys.isEmpty() && u.prefs.values.isEmpty(),
                    "未就绪或已锁定时禁止默认开启 " + i);
        }
        u.prefs.unavailable = false;
        RecallSettings.foreground(0);
        IO_QUEUE.remove().run();
        SharedConfig.appLocked = true;
        drain();
        ok(u.prefs.values.isEmpty() && KeyStore.keys.isEmpty(), "准备后锁定，放弃写入");
        SharedConfig.appLocked = false;
        RecallSettings.foreground(0);
        UserConfig.selectedAccount = 1;
        drain();
        ok(!PrivateRecalls.enabled(0) && !PrivateRecalls.enabled(1), "切号时旧任务不能开");
        UserConfig.selectedAccount = 0;
        RecallSettings.foreground(0);
        drain();
        six(0);
        SharedConfig.appLocked = true;
        capture(event(4, 4));
        drain();
        ok(MessagesStorage.queries == 0 && !PrivateRecalls.enabled(0), "锁定时不读消息");
    }

    static void defaultsNotice() {
        State old = RecallSettings.notice(0);
        ok(RecallSettings.listPending(old), "旧账号尚未提示");
        SharedConfig.appLocked = true;
        ok(!RecallSettings.markListShown(old), "锁定不计入已显示");
        SharedConfig.appLocked = false;
        UserConfig.selectedAccount = 1;
        ok(!RecallSettings.markListShown(old), "切号后不替原账号登记");
        RecallSettings.newLogin(1);
        RecallSettings.foreground(1);
        drain();
        State registered = six(1);
        ok(RecallSettings.listPending(registered) && RecallSettings.autoEnabled(registered),
                "新账号列表提示显示前保留设置页说明");
        ok(RecallSettings.markListShown(registered) && !RecallSettings.listPending(registered)
                && RecallSettings.notice(1) == null, "自动开启说明只需展示一次");
        UserConfig.selectedAccount = 0;
        ok(RecallSettings.listPending(old) && RecallSettings.markListShown(old), "旧账号独立提示");
        ok(!RecallSettings.listPending(old) && !RecallSettings.markListShown(old), "不重复提示");
        ok(RecallSettings.notice(0) != null && !PrivateRecalls.enabled(0), "列表提示不代替用户选择");
        ok(RecallSettings.dismissNotice(old) && RecallSettings.notice(0) == null, "关掉选择卡后不再询问");
    }

    // 26h 退出会清空槽位偏好。以下用新实例模拟同一账号重新登录。
    static int opened(int slot) {
        int[] starts = RecallSettings.status(slot).starts();
        int scopes = 0;
        for (int i = 0; i < starts.length; i++) if (starts[i] > 0) scopes |= 1 << i;
        return scopes;
    }

    static void leave(int slot) {
        long uid = UserConfig.owners[slot].uid;
        RecallSettings.logout(slot);
        // 宿主紧接着清空偏好。重复收到退出通知也不能改写已记下的选择。
        UserConfig.owners[slot] = new UserConfig(uid);
        RecallSettings.logout(slot);
        drain();
    }

    static void returnTo(int from, int to) {
        leave(from);
        long uid = UserConfig.owners[from].uid;
        if (from != to) UserConfig.owners[from] = new UserConfig(9000 + uid);
        UserConfig.owners[to] = new UserConfig(uid);
        UserConfig.selectedAccount = menu.slot = to;
        Toast.last = "";
        RecallSettings.foreground(to);
        RecallSettings.foreground(to);
        drain();
    }

    static void reloginRestores() throws Exception {
        for (int scopes = 1; scopes < 64; scopes++) {
            int from = scopes % 2, to = scopes / 2 % 2;
            UserConfig.selectedAccount = menu.slot = from;
            UserConfig.owners[from] = new UserConfig(600 + scopes);
            for (int i = 0; i < 6; i++) if ((scopes >> i & 1) != 0) toggle(i);
            State before = RecallSettings.active(from);
            ok(opened(from) == scopes, "退出前的选择 " + scopes);
            returnTo(from, to);
            ok(opened(to) == scopes && PrivateRecalls.enabled(to), "重登后须与退出前一致 " + scopes);
            State after = RecallSettings.active(to);
            ok(!after.epoch.equals(before.epoch) && KeyStore.keys.size() == 1, "旧副本已清，使用新的加密库");
            ok(Toast.last.contains("已恢复"), "恢复后告知一次");
            ok(RecallSettings.notice(to) == null, "不再重复询问");
            Toast.last = "";
            RecallSettings.foreground(to);
            drain();
            ok(Toast.last.isEmpty() && after.sameVault(RecallSettings.active(to)), "回到前台不重复恢复");
            clear();
        }
        // 恢复之后立即生效，且只保存之后收到的内容。
        UserConfig.selectedAccount = menu.slot = 0;
        UserConfig.owners[0] = new UserConfig(700);
        toggle(0);
        returnTo(0, 0);
        var batch = event(31, 32);
        MessagesStorage.messages.get(32).date = 100;
        capture(batch);
        drain();
        ok(history(Set.of()).equals(List.of(31)), "重登后保存新收到的私聊文字，不补存旧消息");
        returnTo(0, 0);
        ok(opened(0) == 1 && history(Set.of()).isEmpty(), "连续重登仍恢复，旧副本不带回");
    }

    static List<Boolean> switches() {
        return menu.opened.rows().stream().filter(row -> row.kind.equals("check")).map(row -> row.checked).toList();
    }

    static void settingsPage() {
        menu.refusesPages = true;
        RecallSettings.show(menu);
        ok(menu.opened == null && Toast.last.contains("无法打开"), "打不开时有提示");
        menu.refusesPages = false;
        RecallSettings.show(menu);
        RecallPage page = menu.opened;
        ok(switches().equals(Collections.nCopies(7, false)), "进入页面不代表同意");
        ok(KeyStore.keys.isEmpty() && page.rows().stream().noneMatch(row -> row.kind.equals("button")), "无副本时不显示清除");
        for (UItem row : page.rows()) ok(!row.text.toString().contains("已开启") && !row.text.toString().contains("已关闭"), "状态只看开关");
        // 页面顺序与存储顺序不同，逐行核对没有接错。
        List<String> labels = List.of("私聊", "群组", "频道", "照片和照片说明", "文件", "保留编辑前的文字");
        int[] scopes = {0, 1, 2, 4, 5, 3};
        for (int i = 0; i < 6; i++) {
            page.press(labels.get(i));
            drain();
            State s = RecallSettings.active(0);
            for (int j = 0; j < 6; j++) ok(s.starts()[scopes[j]] == (i == j ? 100 : 0), "只打开 " + labels.get(i));
            ok(switches().get(0) && switches().get(i + 1) && page.refreshed > 0, "开关显示实际状态");
            page.press(labels.get(i));
            drain();
            ok(RecallSettings.active(0) == null && switches().equals(Collections.nCopies(7, false)), "单独关闭 " + labels.get(i));
        }
        page.press("保留撤回和编辑前的内容");
        // 保存期间连点不排队，也不会反向。
        page.press("保留撤回和编辑前的内容");
        ok(Toast.last.contains("正在保存"), "连点时说明正在保存");
        drain();
        ok(switches().equals(Collections.nCopies(7, true)), "总开关打开六项");
        UserConfig.getInstance(0).prefs.fail = true;
        page.press("群组");
        drain();
        ok(Toast.last.contains("未能保存"), "保存失败有提示");
        UserConfig.getInstance(0).prefs.fail = false;
        List<UItem> shown = page.rows();
        UItem erase = shown.get(shown.size() - 2);
        ok(erase.kind.equals("button") && erase.danger, "清除在最后并用红色");
        page.press("清除全部副本");
        ok(page.dialog.posLabel.equals("确认清除") && RecallSettings.active(0) != null, "清除前先确认");
        page.dialog.click(page.dialog.pos);
        drain();
        ok(KeyStore.keys.isEmpty() && switches().equals(Collections.nCopies(7, false)), "确认后清除并全部关闭");
        UserConfig.selectedAccount = 1;
        page.press("私聊");
        drain();
        ok(KeyStore.keys.isEmpty(), "切号后旧页面不能操作");
        UserConfig.selectedAccount = 0;
    }

    static void reloginKeepsOff() {
        // 逐项关闭、全部关闭、清除副本及从未打开。
        for (int action = 0; action < 9; action++) {
            UserConfig.selectedAccount = menu.slot = 0;
            UserConfig.owners[0] = new UserConfig(500 + action);
            int expected = 0;
            if (action < 8) {
                RecallSettings.toggleAll(menu, null);
                drain();
                six(0);
                returnTo(0, 0);
                ok(opened(0) == 63, "先恢复一次");
                if (action < 6) {
                    toggle(action);
                    expected = 63 & ~(1 << action);
                } else if (action == 6) RecallSettings.disableAll(six(0));
                else clear();
                drain();
            } else ok(RecallSettings.dismissNotice(RecallSettings.notice(0)), "保持现状");
            for (int turn = 0; turn < 2; turn++) {
                returnTo(turn, 1 - turn);
                ok(opened(1 - turn) == expected, "关闭过的项目重登后不得打开 " + action);
                ok(RecallSettings.notice(1 - turn) == null, "关闭后不再询问 " + action);
            }
        }
        // 正在保存关闭时退出，按关闭处理。
        UserConfig.selectedAccount = menu.slot = 0;
        UserConfig.owners[0] = new UserConfig(520);
        toggle(0);
        RecallSettings.disableAll(RecallSettings.active(0));
        returnTo(0, 0);
        ok(opened(0) == 0 && !PrivateRecalls.enabled(0), "关闭尚未落盘就退出，也不得恢复");
    }

    static void reloginGuards() {
        toggle(0);
        toggle(3);
        leave(0);
        UserConfig u = UserConfig.owners[0];
        for (int i = 0; i < 6; i++) {
            u.loaded = i != 0;
            SharedConfig.appLocked = i == 1;
            SharedConfig.isWaitingForPasscodeEnter = i == 2;
            ApplicationLoader.mainInterfacePaused = i == 3;
            FluxHost.visible = i != 4;
            u.prefs.unavailable = i == 5;
            RecallSettings.foreground(0);
            drain();
            ok(!PrivateRecalls.enabled(0) && KeyStore.keys.isEmpty() && u.prefs.values.isEmpty(),
                    "未就绪或已锁定时不得恢复 " + i);
        }
        u.prefs.unavailable = false;
        ok(RecallSettings.changing.isEmpty(), "读取失败后不能一直占用");
        // 另一账号不受影响。
        UserConfig.selectedAccount = 1;
        RecallSettings.foreground(1);
        drain();
        ok(opened(1) == 0 && RecallSettings.notice(1) != null, "其他账号按自己的状态处理");
        ConnectionsManager.test = true;
        UserConfig.selectedAccount = 0;
        RecallSettings.foreground(0);
        drain();
        ok(opened(0) == 0, "测试后端的同号账号不得沿用");
        ConnectionsManager.test = false;
        // 准备途中锁定、切号，或写入失败，都保留选择，下次再试。
        RecallSettings.foreground(0);
        IO_QUEUE.remove().run();
        SharedConfig.appLocked = true;
        drain();
        ok(u.prefs.values.isEmpty() && KeyStore.keys.isEmpty(), "准备后锁定，放弃写入");
        SharedConfig.appLocked = false;
        RecallSettings.foreground(0);
        UserConfig.selectedAccount = 1;
        drain();
        ok(opened(0) == 0 && opened(1) == 0, "切号时旧任务不能写入");
        UserConfig.selectedAccount = 0;
        u.prefs.fail = true;
        RecallSettings.foreground(0);
        drain();
        ok(opened(0) == 0 && KeyStore.keys.isEmpty() && Toast.last.contains("未能保存"), "写入失败如实提示");
        RecallSettings.foreground(0);
        drain();
        ok(opened(0) == 9, "下次进入前台再恢复原来两项");
        // 恢复前本人已重新选择，以新选择为准。
        returnTo(0, 1);
        leave(1);
        UserConfig.selectedAccount = menu.slot = 1;
        toggle(4);
        RecallSettings.foreground(1);
        drain();
        ok(opened(1) == 16, "本人的新选择不被旧选择覆盖");
        returnTo(1, 1);
        ok(opened(1) == 16, "之后按新选择恢复");
        // 记录损坏或越界时不得打开任何一项。
        for (String bad : new String[]{"", "0", "-1", "64", "x", "99999999999"}) {
            leave(1);
            ApplicationLoader.applicationContext.choices.values.put("kept/" + RecallSettings.status(1).account, bad);
            RecallSettings.foreground(1);
            drain();
            ok(opened(1) == 0, "损坏的记录不得开启 " + bad);
            toggle(4);
        }
    }

    static void reloginLegacy() {
        // 旧版只有私聊一项。退出前仍开着就恢复这一项，不扩大到其他项目。
        for (int start : new int[]{0, 42}) {
            UserConfig.selectedAccount = menu.slot = 0;
            UserConfig.owners[0] = new UserConfig(800 + start);
            State old = RecallSettings.status(0);
            String vault = old.owner + "/" + UUID.randomUUID();
            old.preferences.values.put(RecallSettings.COPY, vault);
            old.preferences.values.put(RecallSettings.KEY, vault + "/" + start + "/" + UUID.randomUUID());
            returnTo(0, 0);
            ok(opened(0) == (start > 0 ? 1 : 0) && RecallSettings.notice(0) == null, "旧格式按原值 " + start);
            leave(0);
            ok(KeyStore.keys.isEmpty(), "样本账号退出后不留加密库");
        }
        // 全新安装自动打开、说明还没看过就退出，重登仍打开并保留一次性说明。
        RecallInstall.first = true;
        UserConfig.owners[0] = new UserConfig(850);
        RecallSettings.foreground(0);
        drain();
        returnTo(0, 1);
        State s = six(1);
        ok(RecallSettings.autoEnabled(RecallSettings.notice(1)) && Toast.last.isEmpty(), "首次说明只出现一种");
        ok(RecallSettings.dismissNotice(s), "看过说明");
        returnTo(1, 0);
        six(0);
        ok(RecallSettings.notice(0) == null, "看过后重登不再说明");
        // 隐藏账号退出后同样按原选择恢复。
        FluxHost.visible = false;
        RecallSettings.logout(0);
        drain();
        FluxHost.visible = true;
        UserConfig.owners[0] = new UserConfig(850);
        RecallSettings.foreground(0);
        drain();
        six(0);
        ok(KeyStore.keys.size() == 1, "旧加密库已清理");
    }

    static void featureLogout() {
        RecallSettings.toggleAll(menu, null);
        drain();
        ok(opened(0) == 63, "初始六项开启");
        afterCommit = () -> {
            RecallSettings.logout(0);
            ok(RecallSettings.kept(RecallSettings.status(0)) == 62, "退出时排除正在关闭的私聊");
            UserConfig.owners[0].prefs.values.clear();
            UserConfig.owners[0].uid = 0;
        };
        toggle(0);
        UserConfig.owners[0].uid = SELF;
        RecallSettings.foreground(0);
        drain();
        ok(opened(0) == 62, "退出时其余五项应恢复，实际位图 " + opened(0));
        ok(RecallSettings.kept(RecallSettings.status(0)) == 0, "同槽恢复成功后已消费旧选择");
        clear();
        returnTo(0, 0);
        ok(opened(0) == 0, "同槽清除后不能再次恢复选择");
    }

    static void featureMerged() throws Exception {
        chat(-81, true);
        mediaSwitch(5);
        TLRPC.Message item = medium(-81, 47, RecallAttachment.FILE);
        removeRemote(item);
        mediaSaved(RecallSettings.active(0), item);
        for (long peer : new long[]{-81, -80}) {
            MediaPage page = new MediaPage();
            page.peer = -81;
            page.messages.add(new MessageObject(groupMessage(-81, 48, "后")));
            page.messages.add(new MessageObject(groupMessage(-81, 45, "前")));
            page.messages.add(new MessageObject(groupMessage(peer, 47, "同号")));
            page.prime();
            drain();
            ok(page.shown.containsKey(47) == (peer == -80), "只能按当前会话判断同号消息 " + peer);
            PrivateRecalls.detach(page);
        }
    }

    static void featureCaption() {
        chat(-81, true);
        toggle(3);
        for (boolean batched : List.of(false, true)) {
            int id = batched ? 33 : 31;
            MessagesStorage.messages.put(id, captionVersion(id, "A", 0));
            TLRPC.Message cleared = captionVersion(id, "", 112);
            TLRPC.Message back = captionVersion(id, "A", 113);
            TLRPC.Message last = captionVersion(id, "C", 114);
            if (batched) editBatch(cleared, back, last);
            else for (TLRPC.Message change : List.of(cleared, back, last)) {
                editBatch(change);
                drain();
            }
            drain();
            editBatch(last);
            drain();
            ok(versions(-81, id).equals(List.of("A", "A")), "重填后应保留两次非空说明，实际 " + versions(-81, id));
        }
        for (boolean logout : List.of(false, true)) {
            int id = logout ? 46 : 45;
            MessagesStorage.messages.put(id, captionVersion(id, "A", 0));
            editBatch(captionVersion(id, "", 120), captionVersion(id, "A", 121));
            drain();
            ok(PrivateRecalls.captionRestores.size() == 1, "回填事件只留一条");
            if (logout) returnTo(0, 0);
            else { clear(); toggle(3); }
            ok(PrivateRecalls.captionRestores.isEmpty(), "同槽清除或退出时须清除旧说明标志");
        }
    }

    // 只保留已落盘的偏好、合成宿主数据库、测试密钥和密文，丢弃进程内的回填事件。
    static void restartCaption() {
        drain();
        UserConfig prior = UserConfig.owners[0];
        UserConfig fresh = new UserConfig(prior.uid);
        fresh.prefs.values.putAll(prior.prefs.disk);
        fresh.prefs.disk.putAll(prior.prefs.disk);
        UserConfig.owners[0] = fresh;
        PrivateRecalls.captionRestores.clear();
        RecallSettings.revisions.clear();
    }

    static void captionRestart(String scenario) throws Exception {
        chat(-81, true);
        toggle(3);
        int id = 47;
        MessagesStorage.messages.put(id, captionVersion(id, "甲", 0));
        editBatch(captionVersion(id, "", 112));
        restartCaption();
        ok(versions(-81, id).equals(List.of("甲")), "清空后仅保存首次非空说明");
        State state = RecallSettings.active(0);
        Path original = revisionFile(state, id, 1);
        byte[] ciphertext = Files.readAllBytes(original);
        int restored = scenario.equals("captionRestartSameSecond") ? 112 : 113;
        editBatch(captionVersion(id, "甲", restored));
        drain();
        ok(Arrays.equals(ciphertext, Files.readAllBytes(original)), "回填不能重写旧版密文");
        if (scenario.equals("captionRestartFormat")) {
            editBatch(captionVersion(id, "甲", 114));
            restored = 114;
        }
        if (scenario.equals("captionRestartToggle")) {
            toggle(3);
            toggle(3);
        } else if (scenario.equals("captionRestartAllOff")) {
            RecallSettings.disableAll(RecallSettings.active(0));
            restartCaption();
            toggle(3);
        } else if (scenario.equals("captionRestartOther")) toggle(0);
        restartCaption();
        ok(versions(-81, id).equals(List.of("甲")), "回填本身不应提前保存当前说明");
        if (scenario.equals("captionRestartStale")) {
            MessagesStorage.messages.put(id, captionVersion(id, "甲", 114));
        }
        boolean skip = scenario.equals("captionRestartToggle") || scenario.equals("captionRestartStale")
                || scenario.equals("captionRestartAllOff");
        int time = restored == 112 ? 112 : 115;
        if (scenario.equals("captionRestartRetry")) {
            AtomicFile.rejectNext = 1;
            editBatch(captionVersion(id, "乙", time));
            restartCaption();
            ok(versions(-81, id).equals(List.of("甲")), "未写入的版本不应显示");
            MessagesStorage.messages.put(id, captionVersion(id, "甲", restored));
        }
        editBatch(captionVersion(id, "乙", time));
        restartCaption();
        List<String> expected = skip ? List.of("甲") : List.of("甲", "甲");
        ok(versions(-81, id).equals(expected), "重启再编辑，预期 " + expected.size() + " 版，实际 " + versions(-81, id).size());
        // 宿主未及时写回，重新投递同一旧版和更新，不能重复记。
        MessagesStorage.messages.put(id, captionVersion(id, "甲", restored));
        editBatch(captionVersion(id, "乙", time));
        restartCaption();
        ok(versions(-81, id).equals(expected), "同一旧版重投后重复记账");
        ok(RecallMedia.saves == 0, "编辑说明不复制照片");
        PrivateRecalls.remove(0, -81, List.of(id));
        drain();
        ok(Files.notExists(original.getParent().getParent()), "删除历史需一并清除标记");
    }

    static void captionRestartReplay() {
        chat(-81, true);
        toggle(3);
        for (int id : List.of(49, 50)) {
            TLRPC.Message restored = captionVersion(id, "甲", 113);
            TLRPC.Message last = captionVersion(id, id == 49 ? "" : "乙", 114);
            for (int attempt = 0; attempt < 2; attempt++) {
                // 主聊天库未完成回写，重启后从同一空说明开始重放完整批次。
                MessagesStorage.messages.put(id, captionVersion(id, "", 112));
                editBatch(restored, last);
                restartCaption();
                ok(versions(-81, id).equals(List.of("甲")), "整批重投后版本数 " + versions(-81, id).size());
            }
        }
    }

    static void captionOfflineReplay(boolean sameSecond) {
        chat(-81, true);
        toggle(3);
        int id = 51;
        TLRPC.Message original = captionVersion(id, "甲", 0);
        TLRPC.Message first = captionVersion(id, "乙", 111);
        TLRPC.Message second = captionVersion(id, "甲", sameSecond ? 111 : 112);
        TLRPC.Message last = captionVersion(id, "丙", sameSecond ? 111 : 113);
        MessagesStorage.messages.put(id, original);
        editBatch(first, second, last);
        restartCaption();
        List<String> expected = List.of("甲", "乙", "甲");
        ok(versions(-81, id).equals(expected), "改回原文应保留三个版本");
        MessagesStorage.messages.put(id, first);
        editBatch(second);
        restartCaption();
        ok(versions(-81, id).equals(expected), "离线旧回调重复入账");
        MessagesStorage.messages.put(id, original);
        editBatch(first, second, last);
        restartCaption();
        ok(versions(-81, id).equals(expected), "多个旧版本整批重放后重复入账");
    }

    static void captionRestartCycles() throws Exception {
        chat(-81, true);
        toggle(3);
        int id = 48;
        String text = "caption-restart-secret";
        RecallVault vault = RecallSettings.active(0).files();
        // 模拟升级前已存在的普通 v2 记录。旧记录没有回填证据，同文重投应继续去重。
        vault.appendEdit(new Row(-81, id, 101, 501, text, PEER));
        MessagesStorage.messages.put(id, captionVersion(id, text, 0));
        editBatch(captionVersion(id, "", 112));
        restartCaption();
        ok(versions(-81, id).equals(List.of(text)), "升级前的记录重复");
        for (int i = 0; i < 3; ++i) {
            editBatch(captionVersion(id, text, 113 + i * 2));
            restartCaption();
            editBatch(captionVersion(id, "", 114 + i * 2));
            restartCaption();
            ok(versions(-81, id).equals(Collections.nCopies(i + 2, text)), "连续回填漏记或重复");
        }
        Path directory = vault.directory(-81, id).toPath();
        try (var files = Files.walk(directory)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                ok(!new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1).contains(text),
                        "说明不能以明文写入标记或旧版");
            }
        }
        clear();
        ok(Files.notExists(directory), "清除账号副本不能留下回填标记");
    }

    static void featureCaptionToggle() {
        chat(-81, true);
        toggle(3);
        for (int scope : List.of(0, 3)) {
            int id = 61 + scope;
            MessagesStorage.messages.put(id, captionVersion(id, "A", 0));
            editBatch(captionVersion(id, "", 120), captionVersion(id, "A", 121));
            drain();
            toggle(scope);
            if (scope == 3) {
                ok(PrivateRecalls.captionRestores.isEmpty(), "关闭编辑后不应保留标记");
                toggle(3);
            }
            editBatch(captionVersion(id, "C", 122));
            drain();
            List<String> expected = scope == 3 ? List.of("A") : List.of("A", "A");
            ok(versions(-81, id).equals(expected), "切换分项 " + scope + " 后版本为 " + versions(-81, id));
        }
    }

    static void featureFiles(int count, String mode) throws Exception {
        mediaSwitch(5);
        State state = RecallSettings.active(0);
        RemoteIds batch = new RemoteIds();
        ArrayList<File> deletes = new ArrayList<>(), resumed = new ArrayList<>();
        for (int id = 1; id <= count; id++) {
            MessagesStorage.messages.put(id, medium(PEER, id, RecallAttachment.FILE));
            batch.add(id);
            deletes.add(RecallMedia.file(id));
        }
        deletes.add(RecallMedia.file(999));
        capture(batch);
        DB.remove().run();
        batch.deferCleanup(deletes, resumed::addAll);
        ok(deletes.contains(RecallMedia.file(999)) && deletes.contains(RecallMedia.file(1))
                && !deletes.contains(RecallMedia.file(33)), "仅延后本批待取文件");
        int planned = count + 1 - deletes.size();
        if (mode.equals("cancel")) SharedConfig.appLocked = true;
        if (mode.equals("fail")) RecallMedia.failId = 33;
        if (mode.equals("replace")) RecallMedia.replaced = 33;
        if (mode.equals("logout")) {
            RecallSettings.logout(0);
            UserConfig.owners[0].uid = 0;
        }
        if (mode.equals("revoke")) MessagesController.info.noforwards_peer_enabled = true;
        drain();
        boolean stopped = Set.of("cancel", "logout", "revoke").contains(mode);
        int expected = stopped ? 0 : count - (mode.equals("ok") ? 0 : 1);
        ok(RecallMedia.open == 0 && RecallMedia.peak <= 32 && RecallMedia.saves == expected,
                "本批应保留 " + expected + " 件，实际 " + RecallMedia.saves);
        if (!stopped) ok(RecallMedia.peak == 32, "应能使用全部 32 个名额");
        if (mode.equals("replace")) ok(!resumed.contains(RecallMedia.file(33)), "不得碰同名替换文件");
        ok(resumed.size() == planned - (mode.equals("replace") ? 1 : 0)
                && Collections.disjoint(deletes, resumed), "本批延后清理的原缓存须且仅须归还一次");
        if (!stopped) for (TLRPC.Message m : MessagesStorage.messages.values()) {
            if (m.id == RecallMedia.failId || m.id == RecallMedia.replaced) mediaAbsent(state, m);
            else mediaSaved(state, m);
        }
    }

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "featureLogout" -> featureLogout();
            case "featureMerged" -> featureMerged();
            case "featureCaption" -> featureCaption();
            case "featureCaptionToggle" -> featureCaptionToggle();
            case "captionRestart", "captionRestartOther", "captionRestartSameSecond",
                    "captionRestartToggle", "captionRestartStale", "captionRestartFormat",
                    "captionRestartRetry", "captionRestartAllOff" -> captionRestart(args[0]);
            case "captionRestartCycles" -> captionRestartCycles();
            case "captionRestartReplay" -> captionRestartReplay();
            case "captionOfflineReplay" -> captionOfflineReplay(false);
            case "captionSameSecondReplay" -> captionOfflineReplay(true);
            case "feature33" -> featureFiles(33, "ok");
            case "feature65" -> featureFiles(65, "ok");
            case "cancel", "logout", "revoke", "fail", "replace" -> featureFiles(35, args[0]);
            case "reloginRestores" -> reloginRestores();
            case "reloginKeepsOff" -> reloginKeepsOff();
            case "settingsPage" -> settingsPage();
            case "reloginGuards" -> reloginGuards();
            case "reloginLegacy" -> reloginLegacy();
            case "defaultsCapture" -> defaultsCapture();
            case "defaultsUpgrade" -> defaultsUpgrade();
            case "defaultsLock" -> defaultsLock();
            case "defaultsNotice" -> defaultsNotice();
            case "chatProtectionRace" -> chatProtectionRace();
            case "mediaConsent" -> mediaConsent();
            case "mediaScopes" -> mediaScopes();
            case "photoCaption", "photoCaptionNone", "photoCaptionMax", "photoCaptionTooLong",
                    "photoCaptionLegacy" -> photoCaption(args[0]);
            case "mediaExclusions" -> mediaExclusions();
            case "nativeCleanup" -> nativeCleanup();
            case "mediaNotice" -> mediaNotice();
            case "mediaPage" -> mediaPage();
            case "mediaAbort" -> mediaAbort();
            case "mediaBeforeUI", "mediaBeforeDB", "mediaAfterUI", "mediaAfterDB", "mediaAfterPrior" ->
                mediaPolicy(args[0].endsWith("DB"), args[0].startsWith("mediaAfter"), args[0].endsWith("Prior"));
            case "mediaQueueOrder" -> mediaQueueOrder();
            case "mediaRepeat" -> mediaRepeat();
            case "mediaCleanup" -> mediaCleanup();
            case "mediaMarkerFailure" -> mediaMarkerFailure();
            case "attachmentAllow", "markerAllow", "markerRestart", "attachmentDeny", "markerPrior",
                    "attachmentDelete", "markerRange", "markerExpire" -> pendingMedia(args[0]);
            case "mediaPartialDialog" -> mediaPartialCleanup("dialog");
            case "mediaPartialRange" -> mediaPartialCleanup("range");
            case "mediaPartialIds" -> mediaPartialCleanup("ids");
            case "mediaSql" -> {
                mediaSwitch(4);
                State s = RecallSettings.active(0);
                for (long peer : new long[]{0,-82})
                    System.out.println(PrivateRecalls.selection(s,peer,false,new StringBuilder("20")));
            }
            case "coldPrivate" -> coldPrivate();
            case "eligibility" -> eligibility();
            case "scopes" -> scopes();
            case "policies" -> policies();
            case "revisions" -> revisions();
            case "revisionBatch" -> revisionBatch();
            case "inlineEdits" -> inlineEdits();
            case "clearedCaption" -> clearedCaption(false);
            case "batchClearedCaption" -> clearedCaption(true);
            case "inlineBinding" -> inlineBinding();
            case "inlineRetry", "inlineThrottle", "inlineSaved", "inlineReset" -> unreadableInline(args[0]);
            case "damagedLatest" -> damagedEdits(false);
            case "damagedAll" -> damagedEdits(true);
            case "dateDamagedLatest", "dateEmptyLatest", "dateDamagedAll",
                    "dateEmptyMessage", "dateEmptyVersion" -> editDate(args[0]);
            case "upgrade" -> upgrade();
            case "rangeOwner" -> rangeOwner();
            case "scopeCancel" -> queuedCancellation();
            case "savingGroup" -> queuedScope(1, true);
            case "queuedGroup" -> queuedScope(1, false);
            case "savingEdits" -> queuedScope(3, true);
            case "queuedEdits" -> queuedScope(3, false);
            case "visibility" -> visibility();
            case "sql" -> {
                toggle(1);
                toggle(2);
                State s = RecallSettings.active(0);
                for (long peer : new long[]{0, -81, -82, -3000000001L})
                    System.out.println(PrivateRecalls.selection(s, peer, false, new StringBuilder("20")));
            }
            case "lifecycle" -> lifecycle();
            case "accounts" -> accounts();
            case "range" -> range();
            case "blockedRange" -> blockedRange();
            case "storage" -> storage();
            case "oneFailure" -> batchFailure(1, false);
            case "twoFailures" -> batchFailure(2, false);
            case "loginChange" -> batchFailure(1, true);
            case "commitFailEnable" -> commitFailureEnablePreservesExisting();
            case "commitFailFirst" -> commitFailureFirstEnable();
            case "commitFailDisable" -> commitFailureDisableOnePreservesOthers();
            case "commitFailClear" -> commitFailureClearConsistency();
            default -> throw new IllegalArgumentException(args[0]);
        }
        System.out.println(args[0] + " passed (" + (n + total) + " checks)");
    }
}
