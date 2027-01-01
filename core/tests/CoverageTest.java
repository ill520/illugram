// SPDX-License-Identifier: GPL-2.0-or-later
import org.fluxgram.core.Coverage;

/** Standalone checks. Run with plain java, no assertion flags or test runner needed. */
public final class CoverageTest {
  private static int checks;

  private static void expect(String label, int expected, int actual) {
    if (actual != expected) {
      throw new AssertionError(label + " expected " + expected + ", got " + actual);
    }
    checks++;
  }

  private static void snapshot(
      Coverage c,
      int total,
      int covered,
      int excluded,
      int missing,
      int unread,
      int mentions,
      int muted) {
    expect("total", total, c.totalChats());
    expect("covered", covered, c.coveredChats());
    expect("excluded", excluded, c.excludedChats());
    expect("missing", missing, c.missingChats());
    expect("unread", unread, c.unreadCount());
    expect("mentions", mentions, c.mentionCount());
    expect("muted", muted, c.mutedChats());
    expect("partition", c.totalChats(), c.coveredChats() + c.excludedChats() + c.missingChats());
  }

  public static void main(String[] args) {
    Coverage c = new Coverage();
    snapshot(c, 0, 0, 0, 0, 0, 0, 0);
    c.add(0, 0, false, true, true);
    snapshot(c, 1, 1, 0, 0, 0, 0, 0);
    c.add(8, 3, true, true, true);
    snapshot(c, 2, 2, 0, 0, 8, 3, 1);
    c.add(10, 1, true, false, true);
    c.add(20, 2, true, false, false);
    snapshot(c, 4, 2, 2, 0, 8, 3, 1);
    c.add(30, 3, true, true, false);
    snapshot(c, 5, 2, 2, 1, 8, 3, 1);
    c.add(2, 1, false, true, true);
    snapshot(c, 6, 3, 2, 1, 10, 4, 1);

    // A refresh must not accumulate values from earlier snapshots.
    Coverage fresh = new Coverage();
    fresh.add(-1, 2, false, true, true);
    fresh.add(5, Integer.MIN_VALUE, false, true, true);
    snapshot(fresh, 2, 2, 0, 0, 5, 2, 0);
    fresh.add(Integer.MAX_VALUE, Integer.MAX_VALUE, true, true, true);
    snapshot(fresh, 3, 3, 0, 0, Integer.MAX_VALUE, Integer.MAX_VALUE, 1);
    snapshot(c, 6, 3, 2, 1, 10, 4, 1);

    // The same dialog may be missing on first load and available on refresh.
    Coverage loading = new Coverage();
    loading.add(0, 0, false, true, false);
    snapshot(loading, 1, 0, 0, 1, 0, 0, 0);
    Coverage loaded = new Coverage();
    loaded.add(0, 0, false, true, true);
    snapshot(loaded, 1, 1, 0, 0, 0, 0, 0);
    System.out.println("CoverageTest passed " + checks + " checks");
  }
}
