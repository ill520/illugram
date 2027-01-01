// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

/** UI-thread state. A picker, read and deferred result belong to one visible account. */
final class ArchiveImport<T> {
  private int slot = -1;
  private long owner;
  private boolean picking, destroyed;
  private Object request;
  private T waiting;

  boolean select(int selected, long uid) {
    if (selected < 0 || uid == 0) {
      selected = -1;
      uid = 0;
    }
    if (destroyed || (slot == selected && owner == uid)) return false;
    invalidate();
    slot = selected;
    owner = uid;
    return true;
  }

  void invalidate() {
    slot = -1;
    owner = 0;
    request = null;
    waiting = null;
    // The host has one fixed picker code. Drain its outstanding result before reusing it.
  }

  void destroy() {
    invalidate();
    destroyed = true;
    picking = false;
  }

  int pendingSlot() {
    return busy() && !destroyed ? slot : -1;
  }

  boolean loggedOut(int account) {
    if (slot < 0 || slot != account) return false;
    invalidate();
    return true;
  }

  boolean busy() {
    return picking || request != null || waiting != null;
  }

  boolean beginPicker() {
    if (destroyed || owner == 0 || busy()) return false;
    picking = true;
    request = new Object();
    return true;
  }

  Object picked(boolean accepted) {
    if (!picking) return null;
    picking = false;
    if (!accepted) request = null;
    return request;
  }

  boolean complete(Object ticket, T result) {
    if (ticket == null || ticket != request || picking) return false;
    request = null;
    waiting = result;
    return true;
  }

  T take(boolean resumed) {
    if (!resumed) return null;
    T result = waiting;
    waiting = null;
    return result;
  }
}
