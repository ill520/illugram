package org.fluxgram.core;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Local scope for explicitly selected assistant dialogs. It never grants send permission. Use a
 * stable account ID and the Android client's signed dialog IDs. Resolve folder membership outside
 * this class and call fail() if the membership is incomplete.
 */
public final class FolderScope {
  private static final AtomicLong NEXT_TICKET = new AtomicLong();
  private final Map<Long, Long> pending = new HashMap<>();
  private final Map<Long, Set<Long>> visible = new HashMap<>();

  /** Closes the previous scope immediately. A ticket can be consumed only once. */
  public synchronized long beginRefresh(long accountId) {
    long ticket = NEXT_TICKET.incrementAndGet();
    visible.remove(accountId);
    pending.put(accountId, ticket);
    return ticket;
  }

  /**
   * Installs a defensive snapshot. Lists must be complete, with no null or zero IDs. An empty
   * exclusion list is valid. A missing exclusion list cannot be trusted.
   */
  public boolean commit(
      long accountId, long ticket, Collection<Long> included, Collection<Long> excluded) {
    Set<Long> snapshot = new HashSet<>();
    if (included == null || excluded == null) {
      fail(accountId, ticket);
      return false;
    }
    for (Long id : included) {
      if (id == null || id == 0) {
        fail(accountId, ticket);
        return false;
      }
      snapshot.add(id);
    }
    for (Long id : excluded) {
      if (id == null || id == 0) {
        fail(accountId, ticket);
        return false;
      }
      snapshot.remove(id);
    }
    synchronized (this) {
      if (!consume(accountId, ticket)) return false;
      visible.put(accountId, snapshot);
      return true;
    }
  }

  /** A stale error must not revoke a newer successful refresh. */
  public synchronized boolean fail(long accountId, long ticket) {
    return consume(accountId, ticket);
  }

  private boolean consume(long accountId, long ticket) {
    Long expected = pending.get(accountId);
    if (expected == null || expected != ticket) return false;
    pending.remove(accountId);
    return true;
  }

  public synchronized boolean allows(long accountId, long dialogId) {
    Set<Long> dialogs = visible.get(accountId);
    return dialogs != null && dialogs.contains(dialogId);
  }

  /** Call on sign-out as well as when removing an account from the assistant. */
  public synchronized void forget(long accountId) {
    pending.remove(accountId);
    visible.remove(accountId);
  }
}
