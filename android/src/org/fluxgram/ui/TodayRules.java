// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import java.util.*;
import org.fluxgram.ui.TodayView.Group;
import org.fluxgram.ui.TodayView.Row;

/** 只处理当前快照，时间和时区由调用方传入。 */
final class TodayRules {
  private TodayRules() {}

  static Group message(boolean privateChat, boolean latest, boolean outgoing, boolean unreadMention) {
    if (outgoing) return null;
    if (privateChat && latest) return Group.REPLY;
    return unreadMention ? Group.MENTION : null;
  }

  static long midnight(long now, TimeZone zone, int offsetDays) {
    Calendar day = Calendar.getInstance(zone);
    day.setTimeInMillis(now);
    day.add(Calendar.DAY_OF_MONTH, offsetDays);
    day.set(Calendar.HOUR_OF_DAY, 0);
    day.set(Calendar.MINUTE, 0);
    day.set(Calendar.SECOND, 0);
    day.set(Calendar.MILLISECOND, 0);
    return day.getTimeInMillis();
  }

  static List<Row> select(long owner, List<Row> rows, long now, TimeZone zone) {
    if (owner == 0) return Collections.emptyList();
    long end = midnight(now, zone, 1);
    Map<String, Row> unique = new LinkedHashMap<>();
    for (Row row : rows) {
      if (row.owner != owner || row.dialog == 0 || row.group == null) continue;
      if (row.item != null) {
        if (row.item.done || row.item.due <= 0 || row.item.due >= end) continue;
        unique.put("task/" + row.item.key(), row);
      } else if (row.message > 0) {
        // 独立提及查询与私聊末条可能返回同一条消息。优先保留等我回复。
        String id = row.dialog + "/" + row.message;
        if (row.group == Group.REPLY || !unique.containsKey(id)) unique.put(id, row);
      }
    }
    List<Row> visible = new ArrayList<>(unique.values());
    Collections.sort(visible, (a, b) -> {
      int group = a.group.compareTo(b.group);
      if (group != 0) return group;
      return a.group == Group.DUE ? Long.compare(a.item.due, b.item.due)
          : Long.compare(b.sentAtMillis, a.sentAtMillis);
    });
    return visible;
  }
}
