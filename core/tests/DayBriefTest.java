// SPDX-License-Identifier: GPL-2.0-or-later
import java.time.Instant;
import java.util.List;
import java.util.TimeZone;
import org.fluxgram.core.DayBrief;
import org.fluxgram.core.DayBrief.Day;
import org.fluxgram.core.DayBrief.Item;
import org.fluxgram.core.Desk.Chat;

public final class DayBriefTest {
  private static int checks;

  private static void check(boolean ok, String label) {
    if (!ok) throw new AssertionError(label);
    checks++;
  }

  private static long at(String isoUtc) {
    return Instant.parse(isoUtc + "Z").toEpochMilli();
  }

  private static Chat chat(long owner, long dialog, boolean available) {
    return new Chat(owner, 0, dialog, 333, "同名", "同名", "无关", 99, 1, true, true, 13L, available);
  }

  private static void readOnly(List<?> list) {
    try {
      list.clear();
      throw new AssertionError("mutable result");
    } catch (UnsupportedOperationException expected) {
      checks++;
    }
  }

  private static void scopeAndDates() {
    TimeZone zone = TimeZone.getTimeZone("GMT+05:30");
    DayBrief brief = new DayBrief(zone);
    zone.setRawOffset(0);
    Chat a = chat(1, 5, true), missing = chat(2, 5, false);
    long boundary = at("2024-12-31T18:30:00");
    brief.add(a, 0, boundary, false, true);
    brief.add(missing, 1, boundary, true, true);
    brief.add(a, 2, 0, false, true);
    brief.add(missing, 3, 0, true, true);
    brief.add(null, 4, boundary, true, false);
    brief.add(a, -1, 0, true, false);
    brief.add(a, -1, boundary, true, false);
    check(brief.days().isEmpty() && brief.undated() == 0, "unavailable or invalid rows");
    brief.add(a, 5, 0, true, false);
    brief.add(a, 6, -1, true, false);
    brief.add(a, 7, Long.MAX_VALUE, true, true);
    check(brief.undated() == 3 && brief.days().isEmpty(), "date fallback");
    brief.add(a, 8, boundary, true, false);
    brief.add(a, 9, boundary - 1, true, false);
    List<Day> days = brief.days();
    check(days.size() == 2 && days.get(0).time == boundary, "local New Year, copied zone");
    check(days.get(1).time == boundary - 1, "one millisecond before local midnight");
    check(days.get(0).messages == 1 && days.get(1).messages == 1, "undated excluded");
    check(!days.get(0).items.get(0).marked, "hidden rows cannot prioritize a source");
  }

  private static void priorityAndSnapshots() {
    DayBrief brief = new DayBrief(TimeZone.getTimeZone("UTC"));
    Chat a = chat(2, 5, true), b = chat(1, 5, true), c = chat(1, -5, true);
    Chat d = chat(1, -3, true), e = chat(3, 5, true), replacement = chat(2, 5, true);
    long time = at("2024-02-29T08:15:00");
    brief.add(a, 10, time, true, false);
    brief.add(b, 2, time, true, false);
    brief.add(c, 0, time, true, false);
    brief.add(d, 0, time - 1000, true, true);
    brief.add(e, 2, time - 2000, true, true);
    brief.add(replacement, 17, time, true, false);
    brief.add(a, 30, time - 1, true, false);
    brief.add(a, 3, time, true, false);
    List<Day> days = brief.days();
    Day day = days.get(0);
    check(days.size() == 1 && day.messages == 8, "leap day total");
    check(day.sources == 5 && day.items.size() == 5, "separate accounts and signed dialogs");
    check(day.time == time, "day time independent of marks");
    List<Item> items = day.items;
    check(items.get(0).chat == d && items.get(1).chat == e, "marked first then newest");
    check(items.get(2).chat == c && items.get(3).chat == b, "stable equal-time ordering");
    Item target = items.get(4);
    check(target.chat == replacement && target.messages == 4, "retains exact original chat");
    check(target.row == 17 && target.time == time, "highest local index for latest instant");
    check(!target.marked && items.get(0).marked, "explicit marks");
    readOnly(days);
    readOnly(items);
    brief.add(a, 19, time + 1, true, true);
    brief.add(a, 20, at("2024-03-01T00:00:00"), true, true);
    check(days.size() == 1 && day.messages == 8 && target.row == 17, "old snapshot");
    check(!target.marked && target.messages == 4, "snapshot item");
    List<Day> next = brief.days();
    check(next.size() == 2 && next.get(1).messages == 9, "refreshed days");
    check(next.get(1).items.get(0).row == 19, "refreshed priority");
  }

  private static void daylightSaving() {
    DayBrief brief = new DayBrief(TimeZone.getTimeZone("America/New_York"));
    Chat a = chat(1, 7, true);
    String[] times = {
      "2024-03-10T04:59:59", "2024-03-10T05:00:00", "2024-03-11T03:59:59",
      "2024-03-11T04:00:00", "2024-11-03T03:59:59", "2024-11-03T04:00:00",
      "2024-11-03T05:30:00", "2024-11-03T06:30:00", "2024-11-04T04:59:59",
      "2024-11-04T05:00:00"
    };
    for (int row = times.length - 1; row >= 0; row--) {
      brief.add(a, row, at(times[row]), true, false);
    }
    List<Day> days = brief.days();
    check(days.size() == 6, "DST date count");
    check(days.get(1).messages == 4 && days.get(1).items.get(0).row == 8, "25-hour day");
    check(days.get(4).messages == 2 && days.get(4).items.get(0).row == 2, "23-hour day");
    check(days.get(0).time == at(times[9]) && days.get(5).time == at(times[0]), "date order");
  }

  private static void fullArchive() {
    DayBrief brief = new DayBrief(TimeZone.getTimeZone("UTC"));
    long start = at("2024-02-01T00:00:00");
    for (int source = 0; source < 100; source++) {
      Chat chat = chat(source + 1, -4, true);
      for (int row = 99; row >= 0; row--) {
        brief.add(chat, row, start + row * 60000L + source, true, source == 0);
      }
    }
    List<Day> days = brief.days();
    Day day = days.get(0);
    check(days.size() == 1 && day.messages == 10000 && day.sources == 100, "10k entries");
    check(day.items.get(0).chat.owner == 1 && day.items.get(1).chat.owner == 100, "rank");
    boolean valid = true;
    for (Item item : day.items) {
      valid &= item.messages == 100 && item.row == 99;
    }
    check(valid && brief.undated() == 0, "every source counted and located");
  }

  public static void main(String[] args) {
    scopeAndDates();
    priorityAndSnapshots();
    daylightSaving();
    fullArchive();
    System.out.println("DayBriefTest passed " + checks + " checks");
  }
}
