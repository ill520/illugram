/*
 * Adapted from NetGram, Copyright (c) 2026 Dmitrii Galkin.
 * MIT license and upstream snippets in third_party/netgram/.
 */
package org.fluxgram.core;

/** Per-account, per-chat rules. This class never reads message content or sends a request. */
public final class Guard {
  public enum Level {
    OFF,
    READ,
    REVIEW,
    FULL
  }

  public enum Decision {
    DENY,
    QUEUE,
    ALLOW
  }

  private Guard() {}

  /**
   * NetGram compatibility. REVIEW maps to upstream "write". Both sends and callbacks are writes.
   */
  public static Decision decide(Level level, boolean write) {
    if (level == Level.FULL) return Decision.ALLOW;
    if (level == Level.REVIEW) return write ? Decision.QUEUE : Decision.ALLOW;
    if (level == Level.READ && !write) return Decision.ALLOW;
    return Decision.DENY;
  }

  /** Android's interactive path always requires confirmation of a permitted write. */
  public static Decision interactive(Level level, boolean write) {
    Decision result = decide(level, write);
    return write && result == Decision.ALLOW ? Decision.QUEUE : result;
  }

  /**
   * Recheck the latest level for the target at approval time. The caller must additionally verify
   * the draft and serialize pending sends.
   */
  public static boolean canApprove(Level level, boolean alreadySent) {
    return !alreadySent && interactive(level, true) == Decision.QUEUE;
  }
}
