// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.core;

/**
 * Counts a single snapshot of dialogs. The caller supplies each (account, dialog) once and starts a
 * new instance on refresh. No message content or IDs are kept.
 */
public final class Coverage {
  private int total;
  private int excluded;
  private int missing;
  private int unread;
  private int mentions;
  private int muted;

  /**
   * Disabled dialogs take precedence over unavailable ones. Available dialogs with zero unread
   * messages still count as covered. Mute affects notification settings only, so it does not hide
   * unread messages or mentions.
   */
  public void add(int unread, int mentions, boolean muted, boolean enabled, boolean available) {
    total++;
    if (!enabled) {
      excluded++;
    } else if (!available) {
      missing++;
    } else {
      this.unread = addCounter(this.unread, unread);
      this.mentions = addCounter(this.mentions, mentions);
      if (muted) {
        this.muted++;
      }
    }
  }

  // Ignore negative placeholders. A large combined badge must never wrap below zero.
  private static int addCounter(int current, int incoming) {
    return (int) Math.min(Integer.MAX_VALUE, (long) current + Math.max(0, incoming));
  }

  public int totalChats() {
    return total;
  }

  public int coveredChats() {
    return total - excluded - missing;
  }

  public int excludedChats() {
    return excluded;
  }

  public int missingChats() {
    return missing;
  }

  public int unreadCount() {
    return unread;
  }

  public int mentionCount() {
    return mentions;
  }

  /** Muted dialogs within the covered set. */
  public int mutedChats() {
    return muted;
  }
}
