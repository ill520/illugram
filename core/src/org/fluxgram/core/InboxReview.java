/*
 * SPDX-License-Identifier: MIT
 * Adapted from tg-digest, Copyright (c) 2026 Ikromjon Ochilov.
 * src/tools.ts:347-352,567 at 4010a4191bed959a96c813953771cc674dddd086.
 * See third_party/tg-digest/LICENSE and docs/inbox-review.md.
 */
package org.fluxgram.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import org.fluxgram.core.Desk.Chat;

/** Read-only suggestions for one ordinary chat snapshot. Do not use on imported archives. */
public final class InboxReview {
  private InboxReview() {}

  public static final class Item {
    public final Chat chat;
    public final String reason;

    private Item(Chat chat) {
      this.chat = chat;
      String counts = chat.unread > 0 ? chat.unread + " 条未读" : "";
      if (chat.mentions > 0) counts += (counts.isEmpty() ? "" : " · ") + chat.mentions + " 次提及";
      reason = chat.muted ? counts + " · 已静音" : counts;
    }
  }

  // review_chats backlog first, then the upstream unread comparator for equal backlogs.
  private static final Comparator<Item> ORDER =
      (left, right) -> {
        Chat a = left.chat, b = right.chat;
        int n = Integer.compare(b.unread, a.unread);
        if (n == 0) n = Integer.compare(b.mentions, a.mentions);
        if (n == 0) n = Boolean.compare(a.muted, b.muted);
        if (n == 0) n = Long.compare(Math.max(0L, b.time), Math.max(0L, a.time));
        if (n == 0) n = Long.compare(a.owner, b.owner);
        return n != 0 ? n : Long.compare(a.dialog, b.dialog);
      };

  /** Recheck at selection time, using the current account filter and the original object. */
  public static boolean eligible(Desk desk, long owner, Chat chat) {
    if (chat == null
        || (owner != 0 && owner != chat.owner)
        || !chat.available
        || chat.slot < 0
        || (chat.unread == 0 && chat.mentions == 0)
        || !desk.current(chat)) return false;
    try {
      return desk.enabled(chat) && !desk.marked(chat);
    } catch (RuntimeException storageFailure) {
      // Unknown consent or an unreadable local mark must never be treated as a new candidate.
      return false;
    }
  }

  /** Zero selects all loaded accounts. Rebuild when the desk, permissions or local marks change. */
  public static List<Item> candidates(Desk desk, long owner) {
    List<Item> result = new ArrayList<>();
    for (Chat chat : desk.chats()) {
      if (eligible(desk, owner, chat)) result.add(new Item(chat));
    }
    Collections.sort(result, ORDER);
    return Collections.unmodifiableList(result);
  }
}
