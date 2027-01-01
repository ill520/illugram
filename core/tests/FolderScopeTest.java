import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.fluxgram.core.FolderScope;

public final class FolderScopeTest {
  private static int cases;

  private static void check(boolean ok, String reason) {
    if (!ok) throw new AssertionError(reason);
    cases++;
  }

  public static void main(String[] args) throws Exception {
    FolderScope gate = new FolderScope();
    long a = 0L, b = 9007199254740993L, group = -4294967000L;
    List<Long> users = new ArrayList<>(Arrays.asList(26L, 26L, 13L, group));
    List<Long> blocked = new ArrayList<>(Arrays.asList(13L));
    List<Long> none = Collections.emptyList();
    check(!gate.allows(a, group), "deny before any selection");
    long x = gate.beginRefresh(a), y = gate.beginRefresh(b);
    check(!gate.commit(b, x, users, none), "ticket belongs to a specific account");
    check(gate.commit(a, x, users, blocked), "accept complete selection");
    check(gate.allows(a, group), "signed 64-bit dialog ID");
    check(gate.allows(a, 26L) && !gate.allows(a, 13L), "deduplicate and exclude");
    check(!gate.allows(b, group), "independent dialog permissions");
    check(gate.commit(b, y, users, none) && gate.allows(b, 13L), "64-bit account ID");
    check(!gate.commit(a, x, users, none), "prevent replay");
    users.clear();
    blocked.clear();
    check(gate.allows(a, 26L) && !gate.allows(a, 13L), "defensive snapshot");

    long stale = gate.beginRefresh(a);
    check(!gate.allows(a, group) && gate.allows(b, group), "revoke only refreshing account");
    long latest = gate.beginRefresh(a);
    check(!gate.commit(a, stale, Arrays.asList(26L), none), "late successful response");
    check(gate.commit(a, latest, Arrays.asList(77L), none), "latest succeeds");
    check(!gate.fail(a, stale) && gate.allows(a, 77L), "late failed response");
    long failed = gate.beginRefresh(a);
    check(gate.fail(a, failed) && !gate.allows(a, 77L), "errors keep scope closed");
    check(!gate.commit(a, failed, Arrays.asList(77L), none), "failure consumes ticket");
    check(!gate.commit(a, gate.beginRefresh(a), Arrays.asList(13L), null), "missing exclusions");
    check(!gate.commit(a, gate.beginRefresh(a), Arrays.asList(13L, null), none), "partial data");
    check(
        !gate.commit(a, gate.beginRefresh(a), Arrays.asList(13L), Arrays.asList(0L)), "invalid ID");
    check(!gate.allows(a, 13L), "malformed lists must never open access");
    check(gate.commit(a, gate.beginRefresh(a), none, none) && !gate.allows(a, 77L), "empty scope");
    long oldLogin = gate.beginRefresh(b);
    gate.forget(b);
    check(!gate.commit(b, oldLogin, Arrays.asList(26L), none), "cancel on logout");
    check(!gate.allows(b, group), "clear previous login");

    long ticket = gate.beginRefresh(b);
    boolean[] result = new boolean[2];
    Thread one = new Thread(() -> result[0] = gate.commit(b, ticket, Arrays.asList(6L), none));
    Thread two = new Thread(() -> result[1] = gate.commit(b, ticket, Arrays.asList(9L), none));
    one.start();
    two.start();
    one.join();
    two.join();
    check(result[0] != result[1], "exactly one completion can commit");
    check(gate.allows(b, 6L) == result[0] && gate.allows(b, 9L) == result[1], "winning scope");
    System.out.println("FolderScopeTest passed " + cases + " checks");
  }
}
