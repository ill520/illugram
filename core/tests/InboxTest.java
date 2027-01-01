import org.fluxgram.core.Inbox;

public final class InboxTest {
  private static int checks;

  private static void check(boolean ok, String label) {
    if (!ok) throw new AssertionError(label);
    checks++;
  }

  public static void main(String[] args) {
    check(Inbox.rank(true, true, true) == 0, "mention wins on a reply");
    check(Inbox.rank(true, false, true) == 0, "mention");
    check(Inbox.rank(false, true, true) == 1, "reply");
    check(Inbox.rank(false, false, true) == 2, "other unread");
    check(Inbox.rank(true, true, false) == 3, "ignore stale flags");
    check(Inbox.rank(false, false, false) == 3, "read");

    // Ordered test vectors cover all priority transitions and comparator symmetry.
    boolean[] mention = {true, true, false, false, false, true};
    boolean[] reply = {false, true, true, false, false, true};
    int[] unread = {1, 4, 8, 1, Integer.MAX_VALUE, 0};
    long[] time = {5, 3, 99, Long.MAX_VALUE, Long.MIN_VALUE, 100};
    for (int a = 0; a < time.length; a++) {
      for (int b = 0; b < time.length; b++) {
        int result =
            Inbox.compare(
                mention[a], reply[a], unread[a], time[a], mention[b], reply[b], unread[b], time[b]);
        check(Integer.signum(result) == Integer.compare(a, b), "order " + a + "/" + b);
      }
    }
    check(Inbox.compare(false, false, 1, 7, false, false, 90, 7) == 0, "equal priority and date");
    check(Inbox.compare(false, true, -2, 7, false, false, 0, 7) == 0, "invalid count");

    check(
        "https://t.me/demo_group/71".equals(Inbox.messageLink(true, "demo_group", 0, 71)),
        "public");
    check(
        "https://t.me/demo_group/71".equals(Inbox.messageLink(true, "@demo_group", 0, 71)),
        "@ prefix");
    check(
        "https://t.me/c/1234567890/71".equals(Inbox.messageLink(true, null, -1001234567890L, 71)),
        "private group");
    check(Inbox.messageLink(false, "demo_group", -1001234567890L, 71) == null, "unsupported chat");
    check(Inbox.messageLink(true, "", -123, 71) == null, "invalid peer");
    check(Inbox.messageLink(true, null, -100, 71) == null, "missing peer");
    check(Inbox.messageLink(true, null, -100000, 71) == null, "zero peer");
    check(Inbox.messageLink(true, "../other?x=1", -1001234567890L, 71) == null, "unsafe path");
    check(Inbox.messageLink(true, "@", 0, 71) == null, "empty name");
    check(Inbox.messageLink(true, "demo_group", 0, 0) == null, "invalid message");
    check(Inbox.messageLink(true, "demo_group", 0, 2147483648L) == null, "out of range");
    System.out.println("InboxTest passed " + checks + " checks");
  }
}
