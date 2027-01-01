// SPDX-License-Identifier: GPL-2.0-or-later
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.fluxgram.core.BatchMarks;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.core.Guard;

public final class BatchMarksTest {
  private static int cases;

  private static void check(boolean ok) {
    if (!ok) throw new AssertionError("check " + (cases + 1));
    cases++;
  }

  private static void result(BatchMarks.Result r, int changed, int skipped, int failed) {
    check(r.changed == changed && r.skipped == skipped && r.failed == failed);
  }

  private static Chat chat(long owner, int slot, long dialog, boolean loaded) {
    return new Chat(owner, slot, dialog, 5, "account", "title", "text", 4, 1, false, false, 1, loaded);
  }

  private static final class Store implements Desk.Settings {
    final Set<String> marks = new HashSet<>();
    String unreadable, unwritable, silent;
    Runnable callback;
    int writes;

    public int mode(String key) {
      return Guard.Level.REVIEW.ordinal();
    }

    public void mode(String key, int value) {
      throw new AssertionError("Permission changed");
    }

    public boolean marked(String key) {
      if (key.equals(unreadable)) throw new IllegalStateException("read");
      return marks.contains(key);
    }

    public void mark(String key, boolean value) {
      if (key.equals(unwritable)) throw new IllegalStateException("write");
      if (key.equals(silent)) return;
      writes++;
      if (value) marks.add(key);
      else marks.remove(key);
      if (callback != null) callback.run();
    }
  }

  public static void main(String[] args) {
    Store s = new Store();
    Desk d = new Desk(s);
    BatchMarks batch = new BatchMarks(d);
    Chat a = chat(6, 0, -3, true), b = chat(6, 0, -4, true), c = chat(6, 0, 8, true);
    Chat other = chat(7, 1, -3, true), unknown = chat(6, 0, -6, false);
    Chat copy = chat(6, 0, -3, true), moved = chat(6, 1, -3, true);
    d.replace(Arrays.asList(a, b, c, other, unknown));
    check(batch.size() == 0 && batch.owner() == 0 && !batch.canUndo());
    result(batch.apply(true), 0, 0, 0);
    result(batch.undo(), 0, 0, 0);
    check(!batch.toggle(null) && !batch.selected(null));
    check(!batch.toggle(unknown) && !batch.toggle(copy));
    check(batch.toggle(a) && batch.selected(a) && !batch.selected(copy));
    check(!batch.toggle(other) && batch.size() == 1 && batch.owner() == 6);
    check(batch.toggle(a) && batch.owner() == 0 && batch.size() == 0);
    check(batch.toggle(other) && batch.owner() == 7);
    batch.clear();
    check(batch.owner() == 0 && !batch.selected(other) && s.writes == 0);

    d.toggle(b);
    check(d.propose(a, "private draft"));
    Desk.Draft pending = d.pending(a);
    check(batch.toggle(a) && batch.toggle(b) && batch.toggle(c));
    result(batch.apply(true), 2, 1, 0);
    check(d.marked(a) && d.marked(b) && d.marked(c) && !d.marked(other));
    check(batch.canUndo() && batch.size() == 0 && batch.owner() == 0);
    check(pending == d.pending(a) && a.unread == 4 && a.mentions == 1);
    d.toggle(c);
    result(batch.undo(), 1, 1, 0);
    check(!d.marked(a) && d.marked(b) && !d.marked(c) && !batch.canUndo());
    result(batch.undo(), 0, 0, 0);
    check(batch.toggle(a) && batch.toggle(b));
    result(batch.apply(false), 1, 1, 0);
    batch.clear();
    result(batch.undo(), 1, 0, 0);
    check(d.marked(b) && !d.marked(a) && pending == d.pending(a));

    check(batch.toggle(a));
    d.toggle(a); // External edit after selection must not be overwritten.
    result(batch.apply(false), 0, 1, 0);
    check(d.marked(a) && !batch.canUndo());
    check(batch.toggle(a) && batch.toggle(b) && batch.toggle(c));
    d.replace(Arrays.asList(copy, c, other));
    check(!batch.selected(a) && !batch.toggle(copy) && !batch.selected(copy));
    result(batch.apply(true), 1, 2, 0);
    d.replace(Collections.singletonList(other));
    result(batch.undo(), 0, 1, 0);
    check(d.marked(c) && !d.marked(other));
    d.replace(Arrays.asList(copy, b));
    check(batch.toggle(copy));
    d.replace(Arrays.asList(moved, b));
    check(!batch.toggle(moved));
    result(batch.apply(false), 0, 1, 0);
    check(d.marked(moved));
    check(batch.toggle(moved) && !batch.toggle(b));
    result(batch.apply(false), 1, 0, 0);
    d.replace(Arrays.asList(a, other));
    result(batch.undo(), 0, 1, 0);
    check(!d.marked(a));
    check(batch.toggle(a));
    result(batch.apply(true), 1, 0, 0);
    check(batch.toggle(other) && !batch.canUndo());
    batch.clear();

    // Per-row errors, a silently ignored write, and re-entry from a settings listener.
    Chat e = chat(6, 0, 9, true), f = chat(6, 0, -10, true);
    d.replace(Arrays.asList(a, b, c, e, f));
    s.unreadable = a.key();
    s.unwritable = b.key();
    s.silent = c.key();
    d.toggle(e);
    d.toggle(f);
    check(batch.toggle(a) && batch.toggle(b) && batch.toggle(c) && batch.toggle(e) && batch.toggle(f));
    s.callback = () -> {
      check(!batch.toggle(a) && !batch.canUndo());
      batch.clear();
      result(batch.apply(false), 0, 0, 0);
      result(batch.undo(), 0, 0, 0);
    };
    result(batch.apply(false), 2, 0, 3);
    s.callback = null;
    check(!d.marked(e) && !d.marked(f) && d.marked(b) && d.marked(c));
    s.unwritable = e.key();
    result(batch.undo(), 1, 0, 1);
    check(!d.marked(e) && d.marked(f) && !batch.canUndo());
    result(batch.undo(), 0, 0, 0);
    s.unreadable = null;
    check(batch.toggle(a));
    s.unreadable = a.key();
    result(batch.apply(false), 0, 0, 1);
    check(!batch.canUndo() && batch.size() == 0);
    // A host may switch accounts before the next desk snapshot arrives.
    Store local = new Store();
    Desk scoped = new Desk(local);
    scoped.replace(Arrays.asList(a, b, other), a.owner);
    long[] selected = {a.owner};
    BatchMarks guarded = new BatchMarks(scoped, chat -> chat.owner == selected[0]);
    check(guarded.toggle(a) && guarded.toggle(b));
    selected[0] = other.owner;
    result(guarded.apply(true), 0, 2, 0);
    check(local.writes == 0 && guarded.size() == 0 && !guarded.toggle(other));
    selected[0] = a.owner;
    check(guarded.toggle(a) && guarded.toggle(b));
    result(guarded.apply(true), 2, 0, 0);
    selected[0] = other.owner;
    check(!guarded.canUndo());
    result(guarded.undo(), 0, 0, 0);
    check(local.writes == 2 && scoped.marked(a) && scoped.marked(b));
    selected[0] = a.owner;
    scoped.replace(Arrays.asList(a, b, other), other.owner);
    check(!guarded.canUndo() && !guarded.toggle(a));
    scoped.replace(Arrays.asList(a, b, other), a.owner);
    check(guarded.canUndo());
    result(guarded.undo(), 2, 0, 0);
    check(local.writes == 4 && local.marks.isEmpty() && !guarded.canUndo());
    System.out.println("BatchMarksTest passed " + cases + " checks");
  }
}
