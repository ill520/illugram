// SPDX-License-Identifier: GPL-2.0-or-later
import java.util.*;
import org.fluxgram.core.*;
import org.fluxgram.core.Desk.Chat;

public class RefreshTest {
  static int assertions;

  static void check(boolean value) {
    if (!value) throw new AssertionError("#" + assertions);
    assertions++;
  }

  static class Store extends DraftBookTest.Local {
    int reads;

    @Override
    public byte[] read(String key) throws java.io.IOException {
      reads++;
      return super.read(key);
    }
  }

  static long now = 1800000000000L;

  static Chat chat(long owner, int slot, String title, int message, String preview) {
    return new Chat(
        owner, slot, -99, message, "work", title, preview, 1, 1, false, false, 100, true);
  }

  private static void replaceInMemory() {
    Desk desk = new Desk(new Store());
    Chat old = chat(9, 0, "one", 10, "removed");
    Chat fresh = chat(9, 0, "one", 0, "");
    desk.replace(Collections.singletonList(old), 9);
    desk.level(old, Guard.Level.REVIEW);
    check(desk.propose(old, "my note"));
    Desk.Draft previous = desk.pending(old);
    desk.replace(Collections.singletonList(fresh), 9);
    Desk.Draft live = desk.pending(fresh);
    check(live != null && live.target == fresh && live.text.equals("my note"));
    check(desk.pending(old) == null);
    check(desk.handoff(previous, (c, t) -> {
      throw new AssertionError("stale approval");
    }) == Desk.Result.INVALID);
    desk.discard(previous);
    check(desk.pending(fresh) == live && desk.take(live) == fresh);
  }

  private static Chat peer(long dialog, long time) {
    return new Chat(9, 0, dialog, 5, "work", "peer" + dialog, "hi", 1, 0, false, false, time, true);
  }

  private static void incomingOrder() {
    Store store = new Store();
    Desk desk = new Desk(store, new DraftBook(store, () -> now));
    Chat a = peer(1, 100), b = peer(2, 100), newer = peer(3, 200);
    desk.replace(Arrays.asList(newer, a, b), 9);
    desk.level(a, Guard.Level.REVIEW);
    check(desk.propose(a, "my note"));
    check(desk.changeLater(a, true, desk.accessRevision()));
    Desk.Draft draft = desk.pending(a);
    long revision = desk.accessRevision();
    int reads = store.reads;
    // 输入次序变了，但排序结果不变，不应触发界面重建。重复通知也一样。
    check(!desk.update(Arrays.asList(peer(1, 100), peer(3, 200), peer(2, 100)), 9));
    check(!desk.update(Arrays.asList(a, b, newer), 9));
    check(desk.chats().equals(Arrays.asList(newer, a, b)));
    // 同级同秒的两个聊天对调，结果须与完整刷新一致。
    List<Chat> swapped = Arrays.asList(peer(3, 200), peer(2, 100), peer(1, 100));
    check(desk.update(swapped, 9));
    check(desk.chats().equals(Arrays.asList(newer, b, a)));
    check(!desk.update(swapped, 9));
    // 内容未变，已选聊天、草稿、稍后看和待确认操作都保留，也不重读草稿存储。
    check(desk.current(a) && desk.current(b) && desk.writable(a));
    check(desk.pending(a) == draft && desk.savedForLater(a));
    check(desk.accessRevision() == revision && store.reads == reads);
    check(desk.update(Arrays.asList(newer, a, b), 9));
    check(desk.chats().equals(Arrays.asList(newer, a, b)));
  }

  public static void main(String[] args) {
    replaceInMemory();
    incomingOrder();
    Store store = new Store();
    Desk desk = new Desk(store, new DraftBook(store, () -> now));
    Chat a = chat(9, 0, "one", 10, "sensitive"), b = chat(10, 1, "two", 3, "hello");
    desk.replace(Arrays.asList(a, b), 9);
    desk.level(a, Guard.Level.REVIEW);
    check(desk.propose(a, "approved by a human"));
    Desk.Draft before = desk.pending(a);
    int reads = store.reads;
    check(!desk.update(Arrays.asList(chat(9, 0, "one", 10, "sensitive"), b), 9));
    check(desk.current(a) && desk.resolve(a) == a);
    check(store.reads == reads && desk.pending(a) == before);
    Chat changed = chat(10, 1, "two", 4, "incoming");
    check(desk.update(Arrays.asList(chat(9, 0, "one", 10, "sensitive"), changed), 9));
    check(desk.pending(a) == before && desk.resolve(b) == changed);
    check(!desk.current(b));
    check(store.reads == reads);
    Chat deleted = chat(9, 0, "one", 0, "");
    check(desk.update(Arrays.asList(deleted, changed), 9));
    check(!desk.current(a) && !desk.writable(a) && desk.resolve(a) == deleted);
    check(desk.pending(deleted) != before);
    check(desk.pending(deleted).target.preview.isEmpty());
    check(!desk.propose(a, "outdated form"));
    check(
        desk.handoff(
                before,
                (c, t) -> {
                  throw new AssertionError("stale hand-off");
                })
            == Desk.Result.INVALID);
    check(desk.pending(deleted).text.equals("approved by a human"));
    check(store.reads == reads);
    Chat renamed = chat(9, 0, "three", 1, "incoming");
    check(desk.update(Arrays.asList(renamed, changed), 9));
    check(desk.resolve(deleted) == null && desk.resolve(null) == null);
    check(desk.pending(renamed).target == renamed);
    check(desk.update(Arrays.asList(changed), 9));
    check(desk.pending(renamed) == null && desk.resolve(renamed) == null);
    check(desk.update(Arrays.asList(renamed, changed), 9));
    check(desk.pending(renamed) != null && store.reads > reads);
    check(desk.update(Arrays.asList(renamed, changed), 10));
    check(!desk.hasDrafts() && !desk.writable(renamed));
    check(desk.update(Arrays.asList(renamed, changed), 9));
    check(desk.pending(renamed) != null);
    now += DraftBook.TTL;
    check(desk.update(Arrays.asList(renamed, b), 9));
    check(!desk.hasDrafts() && store.files.isEmpty());
    check(desk.resolve(chat(9, 1, "three", 1, "incoming")) == null);
    check(desk.update(Collections.emptyList(), 9));
    check(desk.chats().isEmpty() && desk.count(0).totalChats() == 0);
    System.out.println("Passive refresh OK (" + assertions + " checks)");
  }
}
