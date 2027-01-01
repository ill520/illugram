// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Transient import-time state for a single export thread. Only local row numbers survive. */
final class ArchiveRepeats {
  private final IdentityHashMap<ExportReader.Entry, String> actors = new IdentityHashMap<>();

  // Never turn display names or bare numeric IDs into sender identities.
  private static boolean valid(String id) {
    if (id == null || id.length() > 26) return false;
    int start;
    if (id.startsWith("user")) start = 4;
    else if (id.startsWith("group")) start = 5;
    else if (id.startsWith("channel")) start = 7;
    else return false;
    if (start == id.length() || id.charAt(start) == '0') return false;
    long number = 0;
    for (int i = start; i < id.length(); i++) {
      int digit = id.charAt(i) - '0';
      if (digit < 0 || digit > 9 || number > (Long.MAX_VALUE - digit) / 10) return false;
      number = number * 10 + digit;
    }
    return true;
  }

  /** Call only for complete, visible, unambiguous text. Unknown timestamps cannot match. */
  void remember(ExportReader.Entry entry, String senderId) {
    if (entry.id > 0
        && entry.time > 0
        && entry.time <= ExportReader.MAX_DATE
        && !entry.sender.isEmpty()
        && !entry.text.isEmpty()
        && valid(senderId)) {
      actors.put(entry, senderId);
    }
  }

  void clear() {
    actors.clear();
  }

  void forget(ExportReader.Entry removed) {
    actors.remove(removed);
  }

  /**
   * Run once after the reader's stable sort. Zero means no earlier match. Otherwise the value is
   * the first matching row, one-based in the unfiltered local view. Never reorder or remove a row.
   */
  int[] finish(List<ExportReader.Entry> rows) {
    int[] first = new int[rows.size()];
    if (actors.size() > 1) {
      Comparator<ExportReader.Entry> order =
          (a, b) -> {
            int c = Integer.compare(a.id, b.id);
            if (c == 0) c = Long.compare(a.time, b.time);
            if (c == 0) c = actors.get(a).compareTo(actors.get(b));
            if (c == 0) c = a.sender.compareTo(b.sender);
            if (c == 0) c = a.text.compareTo(b.text);
            return c;
          };
      Map<ExportReader.Entry, Integer> seen = new TreeMap<>(order);
      for (int i = 0; i < rows.size(); i++) {
        ExportReader.Entry entry = rows.get(i);
        if (!actors.containsKey(entry)) continue;
        Integer original = seen.get(entry);
        if (original == null) seen.put(entry, i + 1);
        else first[i] = original;
      }
    }
    clear();
    return first;
  }
}
