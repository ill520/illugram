import org.fluxgram.core.Guard;
import org.fluxgram.core.Guard.Decision;
import org.fluxgram.core.Guard.Level;

public final class GuardTest {
  private static int checks;

  private static void check(boolean ok, String label) {
    if (!ok) throw new AssertionError(label);
    checks++;
  }

  private static void row(
      Level level, Decision read, Decision write, Decision manual, boolean canApprove) {
    check(Guard.decide(level, false) == read, level + " read");
    check(Guard.decide(level, true) == write, level + " write");
    check(Guard.interactive(level, false) == read, level + " manual read");
    check(Guard.interactive(level, true) == manual, level + " manual write");
    check(Guard.canApprove(level, false) == canApprove, level + " pending");
    check(!Guard.canApprove(level, true), level + " sent");
  }

  public static void main(String[] args) {
    row(null, Decision.DENY, Decision.DENY, Decision.DENY, false);
    row(Level.OFF, Decision.DENY, Decision.DENY, Decision.DENY, false);
    row(Level.READ, Decision.ALLOW, Decision.DENY, Decision.DENY, false);
    row(Level.REVIEW, Decision.ALLOW, Decision.QUEUE, Decision.QUEUE, true);
    row(Level.FULL, Decision.ALLOW, Decision.ALLOW, Decision.QUEUE, true);

    Level current = Level.REVIEW;
    check(Guard.interactive(current, true) == Decision.QUEUE, "create draft");
    current = Level.READ;
    check(!Guard.canApprove(current, false), "revoke before confirmation");
    current = Level.FULL;
    check(Guard.canApprove(current, false), "eligible for human approval");
    check(!Guard.canApprove(current, true), "no repeated approval");
    System.out.println("GuardTest passed " + checks + " checks");
  }
}
