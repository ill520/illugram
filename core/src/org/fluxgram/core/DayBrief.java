// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.core;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;

/**
 * Groups one local archive snapshot by civil day and account-scoped chat. Feed each original row
 * once, on one thread. Rebuild after changing the archive, permissions, marks or time zone.
 */
public final class DayBrief {
  // The archive uses zero for a missing timestamp. Reject dates beyond the four-digit UTC years.
  private static final long MAX_TIME = 253402300799999L;
  private final GregorianCalendar calendar;
  private final Map<Integer, Map<String, Group>> groups =
      new TreeMap<>(Collections.reverseOrder());
  private int undated;

  /** The original chat and local row are enough for the reader to open the exact source. */
  public static final class Item {
    public final Desk.Chat chat;
    public final int row, messages;
    public final boolean marked;
    public final long time;

    private Item(Group group) {
      chat = group.chat;
      row = group.row;
      messages = group.messages;
      marked = group.marked;
      time = group.time;
    }
  }

  private static final Comparator<Item> PRIORITY =
      (a, b) -> {
        if (a.marked != b.marked) return a.marked ? -1 : 1;
        int comparison = Long.compare(b.time, a.time);
        if (comparison != 0) return comparison;
        comparison = Long.compare(a.chat.owner, b.chat.owner);
        return comparison != 0 ? comparison : Long.compare(a.chat.dialog, b.chat.dialog);
      };

  public static final class Day {
    /** The latest instant in this day, independent of the ordering of the items. */
    public final long time;

    public final int messages, sources;
    public final List<Item> items;

    private Day(Map<String, Group> groups) {
      long latest = 0;
      int count = 0;
      List<Item> result = new ArrayList<>(groups.size());
      for (Group group : groups.values()) {
        count += group.messages;
        latest = Math.max(latest, group.time);
        result.add(new Item(group));
      }
      Collections.sort(result, PRIORITY);
      time = latest;
      messages = count;
      sources = result.size();
      items = Collections.unmodifiableList(result);
    }
  }

  private static final class Group {
    Desk.Chat chat;
    int row, messages;
    boolean marked;
    long time;
  }

  public DayBrief(TimeZone zone) {
    calendar = new GregorianCalendar((TimeZone) zone.clone(), Locale.ROOT);
  }

  public void add(
      Desk.Chat chat, int zeroBasedRow, long epochMillis, boolean enabled, boolean marked) {
    if (!enabled || chat == null || !chat.available || zeroBasedRow < 0) return;
    if (epochMillis <= 0 || epochMillis > MAX_TIME) {
      undated++;
      return;
    }
    // Calendar fields account for the actual UTC offset at this instant, including DST folds.
    calendar.setTimeInMillis(epochMillis);
    int date = calendar.get(Calendar.YEAR) * 1000 + calendar.get(Calendar.DAY_OF_YEAR);
    Map<String, Group> day = groups.get(date);
    if (day == null) {
      day = new HashMap<>();
      groups.put(date, day);
    }
    String key = chat.key();
    Group group = day.get(key);
    if (group == null) {
      group = new Group();
      day.put(key, group);
    }
    group.messages++;
    group.marked |= marked;
    if (epochMillis > group.time || (epochMillis == group.time && zeroBasedRow > group.row)) {
      group.chat = chat;
      group.time = epochMillis;
      group.row = zeroBasedRow;
    }
  }

  /** Count only undated rows that passed the same visibility checks as the daily totals. */
  public int undated() {
    return undated;
  }

  /** Both list levels and their values remain fixed when additional rows are fed to this builder. */
  public List<Day> days() {
    List<Day> snapshot = new ArrayList<>(groups.size());
    for (Map<String, Group> day : groups.values()) snapshot.add(new Day(day));
    return Collections.unmodifiableList(snapshot);
  }
}
