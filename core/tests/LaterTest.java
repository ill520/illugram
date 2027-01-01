// SPDX-License-Identifier: GPL-2.0-or-later
import java.util.*;
import org.fluxgram.core.*;
import org.fluxgram.core.Desk.Chat;

public final class LaterTest {
  private static int cases;

  private static void check(boolean ok) {
    if (!ok) throw new AssertionError("later #" + cases);
    cases++;
  }

  private static Chat row(long owner, int slot, int id, String text, int unread) {
    return new Chat(owner, slot, -7, id, "demo", "thread", text, unread, 0, false, false, 9, true);
  }

  private static void save(Desk desk, Chat c) {
    check(desk.changeLater(c, true, desk.accessRevision()));
    check(desk.savedForLater(c));
  }

  private static void scopedEvents(Desk.Settings settings) {
    Desk desk = new Desk(settings);
    Chat a = row(101, 0, 11, "first topic", 0);
    Chat b = new Chat(101, 0, -8, 11, "demo", "other", "same id", 0, 0, false, false, 9, true);
    Chat sameNumber = new Chat(101, 0, 7, 11, "demo", "user", "same id", 0, 0, false, false, 9, true);
    Chat other = row(202, 1, 11, "another account", 0);
    List<Chat> rows = Arrays.asList(a, b, sameNumber, other);
    desk.replace(rows, 101);
    save(desk, a);
    save(desk, b);
    save(desk, sameNumber);
    check(!desk.canSaveForLater(other));
    // The board has one latest message per dialog. A different topic has a distinct message id.
    desk.invalidateLater(0, 101, -7, id -> id == 12);
    desk.invalidateLater(0, 101, -7, id -> id <= 10);
    check(desk.savedForLater(a) && desk.savedForLater(b) && desk.savedForLater(sameNumber));
    long stale = desk.accessRevision();
    desk.invalidateLater(0, 101, -7, id -> id == 11);
    check(!desk.savedForLater(a) && desk.savedForLater(b) && desk.savedForLater(sameNumber));
    check(!desk.changeLater(a, true, stale));
    stale = desk.accessRevision();
    desk.invalidateLater(0, 101, -7, id -> true);
    check(!desk.changeLater(a, true, stale)); // No saved entry yet, but a confirmation was open.
    save(desk, a);
    desk.invalidateLater(0, 101, -7, id -> id <= 11);
    check(!desk.savedForLater(a) && desk.savedForLater(b) && desk.savedForLater(sameNumber));
    save(desk, a);
    desk.invalidateLater(0, 101, -7, id -> true);
    desk.update(Arrays.asList(b, sameNumber, other), 101);
    check(!desk.savedForLater(a) && desk.savedForLater(b) && desk.savedForLater(sameNumber));
    desk.update(rows, 101);
    check(!desk.savedForLater(a));
    desk.invalidateLater(0, 101, 0, id -> true);
    check(!desk.savedForLater(b) && !desk.savedForLater(sameNumber));
    save(desk, b);
    desk.invalidateLater(0, -101, -7, id -> true);
    check(!desk.savedForLater(b));
    save(desk, b);
    desk.invalidateLater(1, 101, -7, id -> true);
    check(!desk.savedForLater(b));
    save(desk, a);
    save(desk, b);
    stale = desk.accessRevision();
    desk.level(a, Guard.Level.OFF);
    desk.level(a, Guard.Level.READ);
    check(!desk.changeLater(a, true, stale) && !desk.savedForLater(a) && desk.savedForLater(b));
  }

  public static void main(String[] args) {
    Map<String, Integer> modes = new HashMap<>();
    Desk.Settings settings = new Desk.Settings() {
      public int mode(String key) { return modes.getOrDefault(key, 1); }
      public void mode(String key, int value) { modes.put(key, value); }
      public boolean marked(String key) { throw new AssertionError("read persistent marks"); }
      public void mark(String key, boolean value) { throw new AssertionError("wrote mark"); }
    };
    Chat a = row(101, 0, 11, "a", 4), b = row(202, 1, 11, "a", 4);
    List<Chat> all = Arrays.asList(a, b);
    Desk desk = new Desk(settings);
    desk.replace(all);
    check(!desk.canSaveForLater(a));
    desk.replace(all, 101);
    save(desk, a);
    check(a.unread == 4 && modes.isEmpty() && !desk.hasDrafts());
    check(!desk.changeLater(b, true, desk.accessRevision()) && !desk.savedForLater(b));
    long stale = desk.accessRevision();
    desk.update(all, 202);
    check(!desk.savedForLater(a) && !desk.savedForLater(b));
    desk.update(all, 101);
    check(!desk.changeLater(a, true, stale) && !desk.savedForLater(a));
    save(desk, a);
    desk.update(Collections.singletonList(b), 101);
    check(!desk.savedForLater(a));
    desk.update(all, 101);
    check(!desk.savedForLater(a));
    for (Chat replacement : Arrays.asList(row(101, 0, 0, "", 4), row(101, 0, 12, "a", 4),
        row(101, 0, 11, "edited", 4), row(101, 2, 11, "a", 4))) {
      save(desk, a);
      desk.update(Arrays.asList(replacement, b), 101);
      check(!desk.savedForLater(replacement) && !desk.savedForLater(a));
      if (replacement.message == 0) check(!desk.canSaveForLater(replacement));
      desk.replace(all, 101);
      check(!desk.savedForLater(a));
    }
    save(desk, a);
    Chat read = row(101, 0, 11, "a", 0);
    desk.update(Arrays.asList(read, b), 101);
    check(desk.savedForLater(read) && read.unread == 0 && !desk.savedForLater(a));
    stale = desk.accessRevision();
    desk.level(read, Guard.Level.OFF);
    check(!desk.canSaveForLater(read) && !desk.savedForLater(read));
    desk.level(read, Guard.Level.READ);
    check(!desk.savedForLater(read) && !desk.changeLater(read, true, stale));
    save(desk, read);
    stale = desk.accessRevision();
    desk.clearLater();
    check(!desk.savedForLater(read) && !desk.changeLater(read, true, stale));
    save(desk, read);
    desk.release();
    check(!desk.savedForLater(read) && !desk.changeLater(read, true, desk.accessRevision()));
    Desk restarted = new Desk(settings);
    restarted.replace(all, 101);
    check(!restarted.savedForLater(a) && !restarted.savedForLater(b));
    scopedEvents(settings);
    System.out.println("Later OK (" + cases + " checks, synthetic owners)");
  }
}
