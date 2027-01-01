// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.*;
import org.fluxgram.core.DayBrief;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;

/** 本地导出文件专用。重新按本机时区分日，始终保留可回跳的原行号。 */
final class BoardArchive {
  private List<DayBrief.Day> days = Collections.emptyList();
  private int undated;
  private long selectedDay;
  private final SimpleDateFormat dayFormat = new SimpleDateFormat(UiText.pick("yyyy年M月d日", "MMM d, yyyy"), UiText.locale());

  void update(LocalArchive archive, Desk desk, long owner, TimeZone zone, BoardTaskState tasks) {
    dayFormat.setTimeZone(zone);
    DayBrief summary = new DayBrief(zone);
    for (Chat c : desk.chats()) {
      if ((owner != 0 && owner != c.owner) || !desk.enabled(c) || !c.available) continue;
      List<ExportReader.Entry> entries = archive.threads().get((int) c.dialog - 1).messages;
      Boolean marked = tasks.read(c);
      if (marked == null) {
        days = Collections.emptyList();
        undated = 0;
        return;
      }
      for (int i = 0; i < entries.size(); i++) {
        summary.add(c, i, entries.get(i).time, true, marked);
      }
    }
    days = summary.days();
    undated = summary.undated();
  }

  long selected() { return selectedDay; }
  int undated() { return undated; }
  int size() { return days.size(); }
  DayBrief.Day get(int i) { return days.get(i); }
  String label(DayBrief.Day day) { return dayFormat.format(new Date(day.time)); }

  boolean select(int index) {
    if (index < 0 || index >= days.size()) return false;
    selectedDay = days.get(index).time;
    return true;
  }

  int currentIndex() {
    int dayIndex = 0;
    if (selectedDay != 0) {
      String target = dayFormat.format(new Date(selectedDay));
      for (int k = 0; k < days.size(); k++) {
        if (target.equals(dayFormat.format(new Date(days.get(k).time)))) {
          dayIndex = k;
          break;
        }
      }
    }
    selectedDay = days.get(dayIndex).time;
    return dayIndex;
  }

  int append(LocalArchive archive, DayBrief.Day day, String query, List<Chat> visible,
      Map<String, String> hits, Map<String, DayBrief.Item> citations) {
    int marked = 0;
    for (DayBrief.Item item : day.items) {
      if (item.marked) marked++;
      Chat c = item.chat;
      ExportReader.Entry entry = archive.threads().get((int) c.dialog - 1).messages.get(item.row);
      String excerpt = entry.sender.isEmpty() ? entry.text : entry.sender + "  " + entry.text;
      if (!query.isEmpty()
          && !c.title.toLowerCase(Locale.ROOT).contains(query)
          && !excerpt.toLowerCase(Locale.ROOT).contains(query)) continue;
      citations.put(c.key(), item);
      hits.put(c.key(), excerpt);
      visible.add(c);
    }
    return marked;
  }

  // 文件可能含数千个日期，只在滚动到相应位置时生成标题。
  BaseAdapter picker(Board board, int index, int ink, int blue) {
    return new BaseAdapter() {
      @Override
      public int getCount() {
        return days.size();
      }

      @Override
      public DayBrief.Day getItem(int pos) {
        return days.get(pos);
      }

      @Override
      public long getItemId(int pos) {
        return getItem(pos).time;
      }

      @Override
      public View getView(int pos, View reuse, ViewGroup parent) {
        TextView label = reuse == null ? board.text("", 16, ink, false) : (TextView) reuse;
        DayBrief.Day value = getItem(pos);
        label.setText(
            label(value) + "  ·  " + value.messages + UiText.suffix(value.messages, " 条", " message", " messages"));
        label.setTextColor(pos == index ? blue : ink);
        label.setMaxLines(3);
        label.setMinHeight(board.dp(50));
        label.setPadding(board.dp(22), board.dp(8), board.dp(22), board.dp(8));
        return label;
      }
    };
  }
}
