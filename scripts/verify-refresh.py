#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""工作台被动刷新的合成性能测量，约十几秒，需要 JDK 11 或更高版本。

从真实源码提取取数、建行和权限过滤方法，放进双账号各 5000 个聊天的内存宿主，
从 onChanges(false) 开始计时，并与完整刷新逐字段、逐顺序对照。不联网，不读取账号。
不包含 Board 界面重建，也不能代替手机实测。
只有结果不一致才返回失败，耗时仅供参考，受电脑负载影响。
"""
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parent.parent
FLUX = "integration/src/org/telegram/ui/"
EXTRACTS = {
    "ACTIVITY_METHODS": (FLUX + "FluxgramActivity.java",
                         ("onChanges", "refreshSnapshot", "detailsUser", "currentAccount",
                          "clearDetailsWait", "owner", "restricted")),
    "UPDATES_METHODS": (FLUX + "FluxUpdates.java", ("cleared",)),
    "POLICY_METHODS": (FLUX + "FluxPolicy.java", ("visible", "service", "restricted", "preview")),
    "HOST_METHODS": ("hosts/mercurygram/src/org/telegram/ui/FluxHost.java",
                     ("account", "dialog", "preview")),
}

HARNESS = r'''
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;
import org.fluxgram.core.Desk;
import org.fluxgram.core.DraftBook;
import org.fluxgram.core.Guard;

// 使用实际 Desk 和提取的方法。替代类只模仿宿主的查表、加锁和拼接开销。
final class RefreshHost {
  static final class UiText {
    static String pick(String zh, String en) { return zh; }
  }
  static final int PER_ACCOUNT = 5000, WARMUP = 40, RUNS = 200;

  static final class TLRPC {
    static class User {
      long id;
      boolean deleted;
      String first_name, last_name;
      ArrayList<Object> restriction_reason = new ArrayList<>();
    }
    static class Chat {
      long id;
      boolean left;
      String title;
      ArrayList<Object> restriction_reason = new ArrayList<>();
    }
    static class Dialog {
      long id;
      int top_message, unread_count, unread_mentions_count, last_message_date, ttl_period;
    }
    static class UserFull { int ttl_period; }
    static class ChatFull { int ttl_period; }
    static class TL_dialog extends Dialog {}
    static class Media { int ttl_seconds; }
    static class MessageEntity {}
    static class TL_messageEntitySpoiler extends MessageEntity {}
    static class Message {
      int id, ttl, ttl_period, destroyTime, expire_date;
      long destroyTimeMillis;
      boolean noforwards, unread, out;
      String message;
      Object action;
      Media media;
      ArrayList<Object> restriction_reason = new ArrayList<>();
      ArrayList<MessageEntity> entities = new ArrayList<>();
    }
  }
  static final class MessageObject {
    TLRPC.Message messageOwner;
    MessageObject replyMessageObject;
    boolean deleted, mgDeletedGhost, isRestrictedMessage;
    String mgVaultText;
    int getId() { return messageOwner.id; }
    boolean isSecret() { return false; }
    boolean isSecretMedia() { return messageOwner.media != null && messageOwner.media.ttl_seconds != 0; }
    boolean isUnread() { return messageOwner.unread; }
    boolean isOutOwner() { return messageOwner.out; }
    boolean hasMediaSpoilers() { return false; }
    boolean isEphemeralAndNotWelcome() { return false; }
    boolean isHiddenSensitive() { return false; }
  }
  static final class DialogObject {
    static boolean isEncryptedDialog(long id) {
      return (id & 0x4000000000000000L) != 0 && (id & 0x8000000000000000L) == 0;
    }
    static boolean isUserDialog(long id) { return !isEncryptedDialog(id) && id > 0; }
    static boolean isChatDialog(long id) { return !isEncryptedDialog(id) && id < 0; }
    static String getDialogTitle(Object peer) {
      return peer instanceof TLRPC.User ? UserObject.getUserName((TLRPC.User) peer)
          : peer != null ? ((TLRPC.Chat) peer).title : "";
    }
  }
  static final class UserObject {
    static final long VERIFY = 489000, OAUTH = 489001;
    static final Pattern MARKS = Pattern.compile("([\\u0300-\\u036f]{1,2})[\\u0300-\\u036f]+");
    static final Pattern RTL = Pattern.compile("[\\u200E\\u200F\\u202A-\\u202E]");
    static boolean isDeleted(TLRPC.User u) { return u == null || u.deleted; }
    static boolean isService(long id) { return id == 333000 || id == 777000 || id == 42777; }
    // 宿主每次都会重拼姓名并跑两次正则。
    static String getUserName(TLRPC.User u) {
      String name = u.first_name.trim() + " " + u.last_name.trim();
      return RTL.matcher(MARKS.matcher(name).replaceAll("$1")).replaceAll("");
    }
  }
  static final class ChatObject {
    static boolean isNotInChat(TLRPC.Chat c) { return c == null || c.left; }
  }
  static final class Vault { long vaultChannelId; }
  static final class UserConfig {
    static final int MAX_ACCOUNT_COUNT = 8;
    static int selectedAccount;
    static final UserConfig[] ALL = new UserConfig[MAX_ACCOUNT_COUNT];
    static UserConfig getInstance(int slot) { return ALL[slot]; }
    static boolean isValidAccount(int slot) {
      return slot >= 0 && slot < MAX_ACCOUNT_COUNT && ALL[slot].isClientActivated();
    }
    final Vault mg = new Vault();
    TLRPC.User user;
    synchronized boolean isClientActivated() { return user != null; }
    synchronized TLRPC.User getCurrentUser() { return user; }
    synchronized long getClientUserId() { return user == null ? 0 : user.id; }
  }
  static final class ConnectionsManager {
    static ConnectionsManager getInstance(int slot) { return new ConnectionsManager(); }
    boolean isTestBackend() { return false; }
  }
  static final class HiddenAccountHelper {
    static final Preferences PREFS = new Preferences();
    // 宿主每次都从偏好存储读取隐藏标记。
    static boolean isVisibleActivatedAccount(int slot) {
      return UserConfig.isValidAccount(slot) && UserConfig.getInstance(slot).isClientActivated()
          && !(PREFS.get("hash_" + slot, 0) != 0 && PREFS.get("salt_" + slot, 0) != 0);
    }
  }
  static final class MgVault {
    static long channelId(int slot) { return UserConfig.getInstance(slot).mg.vaultChannelId; }
    static boolean isVaultDialog(int slot, long id) {
      return channelId(slot) != 0 && id == -channelId(slot);
    }
  }
  static final class MgVaultCrypto {
    static boolean isVaultMessage(CharSequence s) { return s != null && s.toString().startsWith("vault:"); }
  }
  // 与安卓 LongSparseArray 一样按键二分查找。
  static final class Sparse<T> {
    long[] keys = {};
    Object[] values = {};
    void put(long key, T value) {
      int i = Arrays.binarySearch(keys, key);
      if (i < 0) {
        i = ~i;
        long[] k = new long[keys.length + 1];
        Object[] v = new Object[k.length];
        System.arraycopy(keys, 0, k, 0, i);
        System.arraycopy(values, 0, v, 0, i);
        System.arraycopy(keys, i, k, i + 1, keys.length - i);
        System.arraycopy(values, i, v, i + 1, values.length - i);
        keys = k;
        values = v;
        keys[i] = key;
      }
      values[i] = value;
    }
    @SuppressWarnings("unchecked")
    T get(long key) {
      int i = Arrays.binarySearch(keys, key);
      return i < 0 ? null : (T) values[i];
    }
  }
  // SharedPreferences 每次读取都加锁并查哈希表。
  static final class Preferences {
    final Map<String, Integer> values = new HashMap<>();
    synchronized int get(String key, int initial) {
      Integer v = values.get(key);
      return v == null ? initial : v;
    }
  }
  static final class MessagesController {
    static final MessagesController[] ALL = new MessagesController[UserConfig.MAX_ACCOUNT_COUNT];
    static MessagesController getInstance(int slot) { return ALL[slot]; }
    final ArrayList<TLRPC.Dialog> dialogs = new ArrayList<>();
    final Sparse<ArrayList<MessageObject>> dialogMessage = new Sparse<>();
    final Sparse<TLRPC.UserFull> full = new Sparse<>();
    final Sparse<Object> clearing = new Sparse<>(), guarded = new Sparse<>();
    final Map<Long, TLRPC.User> users = new ConcurrentHashMap<>();
    final Map<Long, TLRPC.Chat> chats = new ConcurrentHashMap<>();
    final Preferences notifications = new Preferences();
    ArrayList<TLRPC.Dialog> getAllDialogs() { return dialogs; }
    TLRPC.Dialog getDialog(long id) {
      for (TLRPC.Dialog d : dialogs) if (d.id == id) return d;
      return null;
    }
    TLRPC.User getUser(Long id) { return users.get(id); }
    TLRPC.Chat getChat(Long id) { return chats.get(id); }
    TLRPC.UserFull getUserFull(long id) { return full.get(id); }
    TLRPC.ChatFull getChatFull(long id) { return null; }
    boolean isClearingDialog(long id) { return clearing.get(id) != null; }
    boolean isPeerNoForwards(long id) {
      return id > 0 ? getUserFull(id) != null && guarded.get(id) != null : guarded.get(id) != null;
    }
    boolean isDialogMuted(long id, long topic) {
      int type = notifications.get("notify2_" + id, -1);
      return type == -1 ? notifications.get(id > 0 ? "EnableAll2" : "EnableGroup2", 0) != 0 : type == 2;
    }
  }
  static final class FluxHost {
    // HOST_METHODS
  }
  static final class FluxPolicy {
    // POLICY_METHODS
  }
  static final class Updates {
    final Map<Integer, Long> owners = new HashMap<>();
    final Map<Integer, Map<Long, Integer>> clearedThrough = new HashMap<>();
    void watch(int slot, long owner) { owners.put(slot, owner); }
    // UPDATES_METHODS
  }
  static final class Board {
    int rebuilds;
    void changed() { rebuilds++; }
    void dismissOverlay() {}
    void removeCallbacks(Runnable task) {}
  }
  static final class Store implements Desk.Settings, DraftBook.Storage {
    final Preferences modes;
    final Map<String, byte[]> files;
    Store(Preferences modes, Map<String, byte[]> files) { this.modes = modes; this.files = files; }
    public int mode(String key) { return modes.get("p:" + key, 0); }
    public void mode(String key, int value) { modes.values.put("p:" + key, value); }
    public boolean marked(String key) { return false; }
    public void mark(String key, boolean value) {}
    public byte[] read(String key) { return files.get(key); }
    public void write(String key, byte[] value) { files.put(key, value); }
    public void remove(String key) { files.remove(key); }
  }

  final Board board = new Board();
  final Updates updates = new Updates();
  final Store store;
  final Desk desk;
  final Runnable detailsTimeout = () -> {};
  boolean resumed = true, referencesChanged;
  Desk.Chat awaitingDetails;

  RefreshHost(Store store) {
    this.store = store;
    desk = new Desk(store, new DraftBook(store, System::currentTimeMillis));
  }
  int getCurrentAccount() { return UserConfig.selectedAccount; }
  boolean hasPickerHost() { return true; }
  void syncArchiveAccount() {}

  // ACTIVITY_METHODS

  static void check(boolean ok, String label) { if (!ok) throw new AssertionError(label); }

  static int clock = 1700000000;

  static MessageObject message(int id, String text) {
    MessageObject m = new MessageObject();
    m.messageOwner = new TLRPC.Message();
    m.messageOwner.id = id;
    m.messageOwner.message = text;
    m.messageOwner.unread = true;
    return m;
  }

  static void fill() {
    for (int slot = 0; slot < UserConfig.MAX_ACCOUNT_COUNT; slot++) {
      UserConfig config = UserConfig.ALL[slot] = new UserConfig();
      if (slot > 1) continue;
      config.user = new TLRPC.User();
      config.user.id = 101 + slot;
      config.user.first_name = "合成账号";
      config.user.last_name = "" + slot;
      MessagesController mc = MessagesController.ALL[slot] = new MessagesController();
      for (int n = 0; n < PER_ACCOUNT; n++) {
        boolean person = n % 2 == 0;
        long id = person ? 1000000L + n : -(2000000L + n);
        if (person) {
          TLRPC.User u = new TLRPC.User();
          u.id = id;
          u.first_name = "合成联系人";
          u.last_name = "Example " + n;
          mc.users.put(id, u);
          if (n % 10 != 0) mc.full.put(id, new TLRPC.UserFull()); // 五分之一的私聊尚未加载资料。
        } else {
          TLRPC.Chat c = new TLRPC.Chat();
          c.id = -id;
          c.title = "合成群组 Example " + n;
          mc.chats.put(-id, c);
        }
        TLRPC.Dialog d = new TLRPC.TL_dialog();
        d.id = id;
        d.top_message = 10 + n;
        d.unread_count = n % 3;
        d.unread_mentions_count = n % 31 == 0 ? 1 : 0;
        d.last_message_date = clock - n / 2; // 每两个聊天同一秒。
        mc.dialogs.add(d);
        mc.dialogMessage.put(id, new ArrayList<>(List.of(message(d.top_message,
            "合成消息正文，用于近似常见预览长度 " + n))));
        if (n % 7 == 0) mc.notifications.values.put("notify2_" + id, 2);
      }
    }
  }

  // 模仿收到新消息：未读加一，换末条消息，并移到最前。
  static void arrive(int slot, int position) {
    MessagesController mc = MessagesController.ALL[slot];
    TLRPC.Dialog d = mc.dialogs.remove(position);
    d.top_message += 10000;
    d.unread_count++;
    d.last_message_date = ++clock;
    mc.dialogMessage.put(d.id, new ArrayList<>(List.of(message(d.top_message, "新到的合成消息 " + clock))));
    mc.dialogs.add(0, d);
  }

  // 用全新的工作台做完整刷新，逐字段、逐顺序对照。
  void compare(String label) throws Exception {
    RefreshHost fresh = new RefreshHost(store);
    fresh.updates.clearedThrough.putAll(updates.clearedThrough);
    fresh.refreshSnapshot(false);
    List<Desk.Chat> got = desk.chats(), want = fresh.desk.chats();
    check(got.size() == want.size(), label + " 数量不一致");
    for (int i = 0; i < want.size(); i++) {
      Desk.Chat a = got.get(i), b = want.get(i);
      for (java.lang.reflect.Field f : Desk.Chat.class.getFields())
        check(Objects.equals(f.get(a), f.get(b)), label + " 第 " + i + " 行 " + f.getName());
      check(desk.level(a) == fresh.desk.level(b) && desk.enabled(a) == fresh.desk.enabled(b)
          && desk.writable(a) == fresh.desk.writable(b), label + " 权限不一致");
      Desk.Draft p = desk.pending(a), q = fresh.desk.pending(b);
      check((p == null) == (q == null) && (p == null || p.text.equals(q.text)), label + " 草稿不一致");
    }
  }

  void measure(String label, IntConsumer change, int rebuildsPerRun) throws Exception {
    long[] nanos = new long[RUNS], cpu = new long[RUNS];
    java.lang.management.ThreadMXBean thread = java.lang.management.ManagementFactory.getThreadMXBean();
    for (int i = -WARMUP; i < RUNS; i++) {
      change.accept(i + WARMUP);
      int before = board.rebuilds;
      long cpuStart = thread.getCurrentThreadCpuTime(), start = System.nanoTime();
      onChanges(false);
      long spent = System.nanoTime() - start, cpuSpent = thread.getCurrentThreadCpuTime() - cpuStart;
      check(board.rebuilds - before == rebuildsPerRun, label + " 界面重建次数不符");
      if (i >= 0) {
        nanos[i] = spent;
        cpu[i] = cpuSpent;
      }
    }
    compare(label);
    report(label + " 实际", nanos);
    report(label + " 仅本线程", cpu); // 不含被其他进程抢占的时间。
  }

  static void report(String label, long[] nanos) {
    Arrays.sort(nanos);
    double p95 = nanos[RUNS * 95 / 100 - 1] / 1e6;
    System.out.printf(Locale.ROOT,
        "%s：中位 %.2f 毫秒，P95 %.2f 毫秒，最大 %.2f 毫秒，P95 按 10 倍折算 %.0f 毫秒%n",
        label, (nanos[RUNS / 2 - 1] + nanos[RUNS / 2]) / 2e6, p95, nanos[RUNS - 1] / 1e6, p95 * 10);
  }

  // 改变权限和过滤条件，确认每一步的行数与完整刷新都一致。
  void filters() throws Exception {
    MessagesController mc = MessagesController.ALL[0];
    int size = desk.chats().size();
    check(size == 2 * PER_ACCOUNT, "初始行数不符");
    long user = 1000002, chat = -2000001;
    mc.clearing.put(user, true);
    onChanges(false);
    check(desk.chats().size() == --size, "清空中的聊天未过滤");
    compare("清空中");
    mc.guarded.put(1000004, true);
    mc.users.get(1000006L).deleted = true;
    mc.chats.get(-chat).left = true;
    mc.chats.get(2000003L).restriction_reason.add("合成限制");
    UserConfig.ALL[1].mg.vaultChannelId = 2000005; // 按编号过滤，两个账号都不可见。
    onChanges(false);
    check(desk.chats().size() == (size -= 6), "受保护、已注销、已退出、受限或保险库聊天未过滤");
    compare("权限过滤");
    // 预览过滤：剧透、自动销毁、已清空记录。
    mc.dialogMessage.get(-2000007).get(0).messageOwner.entities.add(new TLRPC.TL_messageEntitySpoiler());
    mc.dialogMessage.get(-2000009).get(0).messageOwner.ttl_period = 60;
    updates.clearedThrough.put(0, new HashMap<>(Map.of(-2000011L, Integer.MAX_VALUE)));
    onChanges(false);
    for (Desk.Chat c : desk.chats())
      if (c.slot == 0 && (c.dialog == -2000007 || c.dialog == -2000009 || c.dialog == -2000011))
        check(c.preview.isEmpty() && c.message == 0, "受限预览未清除");
    compare("预览过滤");
  }

  public static void main(String[] args) throws Exception {
    fill();
    RefreshHost h = new RefreshHost(new Store(new Preferences(), new HashMap<>()));
    h.refreshSnapshot(false);
    int granted = 0;
    for (Desk.Chat c : new ArrayList<>(h.desk.chats()))
      if (c.slot == 0 && c.available && granted < 200) {
        h.desk.level(c, granted++ % 2 == 0 ? Guard.Level.REVIEW : Guard.Level.READ);
        if (granted <= 40 && granted % 2 == 1) check(h.desk.propose(c, "合成草稿"), "草稿未保存");
      }
    h.compare("初始");
    h.measure("无变化", i -> {}, 0);
    h.measure("单条变化", i -> arrive(i % 2, (i * 37) % PER_ACCOUNT), 1);
    h.measure("32 条突发", i -> {
      for (int k = 0; k < 32; k++) arrive(k % 2, (i * 37 + k * 151) % PER_ACCOUNT);
    }, 1);
    // 把同一秒的一对聊天对调，内容不变，只有顺序不同。
    List<TLRPC.Dialog> dialogs = MessagesController.ALL[0].dialogs;
    dialogs.get(0).last_message_date = dialogs.get(1).last_message_date;
    dialogs.get(0).unread_mentions_count = dialogs.get(1).unread_mentions_count = 1;
    h.onChanges(false);
    int before = h.board.rebuilds;
    Collections.swap(dialogs, 0, 1);
    h.onChanges(false);
    check(h.board.rebuilds == before + 1, "同秒对调未更新");
    h.compare("同秒对调");
    h.filters();
    System.out.println("与完整刷新逐字段、逐顺序对照一致");
  }
}
'''


def methods(path, names):
    # 只提取类一级的完整方法，结束括号按两个空格缩进。同名方法只取这一类的唯一一个。
    source = (ROOT / path).read_text(encoding="utf-8")
    for name in names:
        found = re.findall(rf"^  (?:(?:public|private|static) )*[\w.]+ {name}\([^)]*\) \{{.*?^  \}}$",
                           source, re.MULTILINE | re.DOTALL)
        if len(found) != 1:
            raise SystemExit(f"无法从 {path} 唯一提取方法 {name}")
        yield found[0]


def main():
    code = HARNESS
    for marker, (path, names) in EXTRACTS.items():
        code = code.replace(f"// {marker}", "\n".join(methods(path, names)))
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "LANG") if k in os.environ}
    build = ROOT / "build"
    build.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=build) as tmp:
        source = Path(tmp) / "RefreshHost.java"
        source.write_text(code, encoding="utf-8")
        subprocess.run(["javac", "--release", "11", "-proc:none", "-encoding", "UTF-8",
                        "-sourcepath", ROOT / "core/src", "-d", tmp, source],
                       env=env, check=True, timeout=60)
        return subprocess.run(["java", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Xmx512m",
                               "-cp", tmp, "RefreshHost"], env=env, timeout=120).returncode


if __name__ == "__main__":
    raise SystemExit(main())
