import java.util.*;
import org.fluxgram.core.*;

public class DeskTest {
  static int cases;

  static void check(boolean ok) {
    if (!ok) throw new AssertionError("case " + cases);
    cases++;
  }

  static Desk.Chat chat(long owner, int slot, int count, boolean seen) {
    return new Desk.Chat(
        owner,
        slot,
        -7,
        101,
        "owner",
        "chat",
        "",
        count,
        owner == 2 ? 1 : 0,
        false,
        false,
        99,
        seen);
  }

  static Desk.Chat withPendingDetails(Desk.Chat c) {
    return new Desk.Chat(
        c.owner, c.slot, c.dialog, c.message, c.account, c.title, c.preview, c.unread, c.mentions,
        c.reply, c.muted, c.time, c.available, true);
  }

  public static void main(String[] args) {
    Map<String, Integer> modes = new HashMap<>();
    Set<String> flags = new HashSet<>();
    Desk desk =
        new Desk(
            new Desk.Settings() {
              public int mode(String key) {
                return modes.getOrDefault(key, 0);
              }

              public void mode(String key, int value) {
                modes.put(key, value);
              }

              public boolean marked(String key) {
                return flags.contains(key);
              }

              public void mark(String key, boolean value) {
                if (value) flags.add(key);
                else flags.remove(key);
              }
            });
    Desk.Chat a = chat(1, 0, 5, true), b = chat(2, 1, 1, true), c = chat(3, 2, 10, false);
    desk.replace(Arrays.asList(a, b, a, c));
    check(desk.chats().size() == 3);
    check(desk.chats().get(0) == b);
    check(desk.count(0).excludedChats() == 3);
    check(!desk.propose(a, "abc"));
    desk.toggle(a);
    check(desk.marked(a) && !desk.marked(b));
    desk.level(a, Guard.Level.READ);
    check(!desk.propose(a, "abc"));
    desk.level(c, Guard.Level.REVIEW);
    check(!desk.propose(c, "abc"));
    check(desk.count(0).missingChats() == 1 && desk.count(0).unreadCount() == 5);
    desk.level(a, Guard.Level.FULL);
    check(!desk.enabled(a));
    desk.level(a, Guard.Level.REVIEW);
    check(
        !desk.propose(a, "   ") && !desk.propose(a, new String(new char[4097]).replace('\0', 'x')));
    check(desk.propose(a, "first"));
    check(desk.hasDrafts());
    Desk.Draft old = desk.pending(a);
    check(desk.propose(a, "second"));
    check(desk.take(old) == null);
    Desk.Draft live = desk.pending(a);
    check(desk.take(live) == a && desk.take(live) == null);
    check(!desk.hasDrafts());
    desk.propose(a, "third");
    live = desk.pending(a);
    desk.level(a, Guard.Level.READ);
    check(desk.take(live) == null);
    check(!desk.hasDrafts());
    desk.level(a, Guard.Level.REVIEW);
    desk.propose(a, "fourth");
    live = desk.pending(a);
    desk.replace(Arrays.asList(chat(1, 2, 5, true), b));
    check(desk.take(live) == null);
    check(!desk.propose(a, "stale"));
    check(desk.count(2).unreadCount() == 0);
    desk.replace(Arrays.asList(a, b));
    desk.propose(a, "again");
    live = desk.pending(a);
    modes.clear();
    check(desk.take(live) == null);
    desk.replace(Collections.emptyList());
    check(!desk.enabled(a));
    desk.replace(Collections.singletonList(a), a.owner);
    desk.level(a, Guard.Level.REVIEW);
    check(desk.propose(a, "before close"));
    Desk.Draft closed = desk.pending(a);
    desk.release();
    check(!desk.propose(a, "late callback") && !desk.writable(a));
    check(!desk.update(Collections.singletonList(a), a.owner));
    check(!desk.current(a) && desk.resolve(a) == null && desk.chats().isEmpty());
    check(!desk.hasDrafts() && desk.take(closed) == null);
    desk.replace(Collections.singletonList(a), a.owner);
    check(desk.propose(a, "new session") && desk.take(closed) == null);
    // Identical dialog IDs in two visible accounts must not grant cross-account edits.
    flags.clear();
    desk.replace(Arrays.asList(a, b), a.owner);
    desk.toggle(b);
    check(flags.isEmpty());
    desk.replace(Arrays.asList(a, b), b.owner);
    desk.toggle(b);
    check(desk.marked(b) && !desk.marked(a));
    desk.replace(Arrays.asList(a, b), a.owner);
    desk.toggle(b);
    check(desk.marked(b) && !desk.marked(a));
    desk.replace(Arrays.asList(a, b), b.owner);
    desk.toggle(b);
    check(flags.isEmpty());
    // A change in profile loading status alone must refresh the UI without granting access.
    desk.replace(Collections.singletonList(c), c.owner);
    desk.level(c, Guard.Level.REVIEW);
    check(!c.detailsPending);
    Desk.Chat loading = withPendingDetails(c);
    check(desk.update(Collections.singletonList(loading), c.owner));
    check(desk.current(loading) && desk.chats().get(0).detailsPending && !desk.writable(loading));
    check(!desk.update(Collections.singletonList(withPendingDetails(c)), c.owner));
    check(desk.current(loading));
    check(desk.update(Collections.singletonList(c), c.owner));
    check(desk.current(c) && !desk.chats().get(0).detailsPending && !desk.writable(c));
    // 仅「不允许」状态变化也要刷新列表，且不影响授权。
    Desk.Chat denied = new Desk.Chat(c.owner, c.slot, c.dialog, c.message, c.account, c.title,
        c.preview, c.unread, c.mentions, c.reply, c.muted, c.time, c.available, false, true);
    Guard.Level before = desk.level(c);
    check(!c.restricted && desk.update(Collections.singletonList(denied), c.owner));
    check(desk.chats().get(0).restricted && desk.level(denied) == before);
    check(desk.update(Collections.singletonList(c), c.owner));
    check(!desk.chats().get(0).restricted && desk.level(c) == before);
    System.out.println("DeskTest OK " + cases);
  }
}
