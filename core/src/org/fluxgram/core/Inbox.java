/*
 * Adapted from tg-digest, Copyright (c) 2026 Ikromjon Ochilov.
 * MIT license and upstream snippets in third_party/tg-digest/.
 */
package org.fluxgram.core;

import java.util.regex.Pattern;

/** Pure metadata operations. The caller supplies incoming mentions and replies to the account. */
public final class Inbox {
  private static final Pattern USERNAME = Pattern.compile("[a-zA-Z0-9_]{1,32}");

  private Inbox() {}

  /** Hide stale attention flags after the chat is read. */
  public static int rank(boolean mention, boolean reply, boolean unread) {
    if (!unread) return 3;
    if (mention) return 0;
    if (reply) return 1;
    return 2;
  }

  /** More urgent first, then newer first. Equal keys preserve the caller's stable order. */
  public static int compare(
      boolean mentionA,
      boolean replyA,
      int unreadA,
      long timeA,
      boolean mentionB,
      boolean replyB,
      int unreadB,
      long timeB) {
    int priority =
        Integer.compare(rank(mentionA, replyA, unreadA > 0), rank(mentionB, replyB, unreadB > 0));
    return priority != 0 ? priority : Long.compare(timeB, timeA);
  }

  /**
   * Port of messageLinkBase from tg-digest. Use a Telegram server message number, never a TDLib
   * message ID. For native TDLib callers prefer getMessageLink. Null means this metadata cannot
   * safely identify a message.
   */
  public static String messageLink(
      boolean channelOrSupergroup, String username, long markedChatId, long serverMessageId) {
    if (!channelOrSupergroup || serverMessageId <= 0 || serverMessageId > Integer.MAX_VALUE) {
      return null;
    }
    if (username != null && !username.isEmpty()) {
      String name = username.startsWith("@") ? username.substring(1) : username;
      if (!USERNAME.matcher(name).matches()) return null;
      return "https://t.me/" + name + "/" + serverMessageId;
    }
    String id = Long.toString(markedChatId);
    if (!id.startsWith("-100") || id.length() == 4) return null;
    String raw = id.substring(4);
    if (Long.parseLong(raw) == 0) return null;
    return "https://t.me/c/" + raw + "/" + serverMessageId;
  }
}
