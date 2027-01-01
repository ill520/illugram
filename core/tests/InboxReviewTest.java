// SPDX-License-Identifier: GPL-2.0-or-later
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.core.InboxReview;
import org.fluxgram.core.InboxReview.Item;

public final class InboxReviewTest {
  private static int checks;

  private static void check(boolean ok, String label) {
    if (!ok) throw new AssertionError(label);
    checks++;
  }

  private static final class Store implements Desk.Settings {
    String denied, review, marked, badMode, badMark;

    public int mode(String key) {
      if (key.equals(badMode)) throw new IllegalStateException("unknown grant");
      return key.equals(denied) ? 0 : key.equals(review) ? 2 : 1;
    }

    public boolean marked(String key) {
      if (key.equals(badMark)) throw new IllegalStateException("unknown mark");
      return key.equals(marked);
    }

    public void mode(String key, int value) {
      throw new AssertionError("consent changed");
    }

    public void mark(String key, boolean value) {
      throw new AssertionError("automatic mark");
    }
  }

  private static Chat chat(long owner, long id, int unread, int mentions, boolean muted, long t) {
    return new Chat(
        owner, (int) owner - 1, id, 0, "同名", "同名", "绝密正文", unread, mentions, true, muted, t, true);
  }

  private static void order(List<Item> items, Chat... expected) {
    check(items.size() == expected.length, "candidate count");
    for (int i = 0; i < expected.length; i++) check(items.get(i).chat == expected[i], "row " + i);
  }

  private static void ranking() {
    Desk desk = new Desk(new Store());
    Chat a = chat(1, 4, Integer.MAX_VALUE, 0, true, 0);
    Chat b = chat(1, 2, 42, 2, true, 12);
    Chat c = chat(1, 6, 42, 1, false, Long.MAX_VALUE);
    Chat d = chat(1, 7, 42, 1, false, 7);
    Chat e = chat(1, -2, 42, 1, true, 9);
    Chat f = chat(1, 2_000_000, 0, 1, false, -1);
    Chat g = chat(2, -2, 42, 1, true, 9);
    Chat h = chat(1, Long.MIN_VALUE, 42, 1, true, 9);
    desk.replace(Arrays.asList(e, f, g, d, a, c, b, h));
    List<Chat> before = new ArrayList<>(desk.chats());
    List<Item> items = InboxReview.candidates(desk, 0);
    order(items, a, b, c, d, h, e, g, f);
    order(InboxReview.candidates(desk, 2), g);
    order(InboxReview.candidates(desk, 3));
    check(items.get(1).reason.equals("42 条未读 · 2 次提及 · 已静音"), "observable counts");
    check(items.get(7).reason.equals("1 次提及"), "mention without unread count");
    check(before.equals(desk.chats()), "preserve inbox order");
    try {
      items.clear();
      throw new AssertionError("mutable result");
    } catch (UnsupportedOperationException expected) {
      checks++;
    }
  }

  private static void boundaries() {
    Store s = new Store();
    Desk desk = new Desk(s);
    Chat a = chat(1, -4, 1, 0, false, 5), other = chat(2, -4, 1, 0, false, 6);
    Chat denied = chat(1, 9, 99, 1, false, 7), read = chat(1, 5, 0, 0, true, 8);
    Chat hidden = new Chat(1, 0, 6, 0, "", "", "", 100, 1, false, false, 42, false);
    Chat invalid = new Chat(1, -1, 8, 0, "", "", "", 100, 1, false, false, 42, true);
    s.review = a.key();
    s.denied = denied.key();
    desk.replace(Arrays.asList(a, other, denied, read, hidden, invalid));
    check(desk.propose(a, "local draft"), "fixture");
    Desk.Draft draft = desk.pending(a);
    order(InboxReview.candidates(desk, 0), other, a);
    check(desk.pending(a) == draft, "draft untouched");
    check(!InboxReview.eligible(desk, 2, a), "account changed");
    check(!InboxReview.eligible(desk, 1, null), "missing");
    s.marked = a.key();
    order(InboxReview.candidates(desk, 0), other);
    check(!InboxReview.eligible(desk, 1, a), "already marked");
    s.marked = null;
    s.denied = a.key();
    check(!InboxReview.eligible(desk, 1, a), "consent revoked after listing");
    s.denied = denied.key();
    s.badMode = a.key();
    s.badMark = other.key();
    order(InboxReview.candidates(desk, 0));
    s.badMode = s.badMark = null;
    Chat replacement = chat(1, -4, 1, 0, false, 5);
    desk.replace(Collections.singletonList(replacement));
    check(!InboxReview.eligible(desk, 1, a), "same key, stale object");
    check(!InboxReview.eligible(desk, 0, other), "removed");
    order(InboxReview.candidates(desk, 1), replacement);
  }

  public static void main(String[] args) {
    ranking();
    boundaries();
    System.out.println("InboxReviewTest: " + checks + " checks passed");
  }
}
