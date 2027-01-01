// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import java.util.List;
import java.util.Locale;
import java.util.BitSet;

/** One open thread, one bounded index. The index contains local row numbers, never Telegram IDs. */
final class ArchiveSearch {
  static final int LIMIT = 256;
  private final List<ExportReader.Entry> rows;
  private final int[] matches;
  private int count;
  private int selected = -1;
  private boolean filtered;

  ArchiveSearch(List<ExportReader.Entry> rows) {
    this.rows = rows;
    matches = new int[rows.size()];
  }

  static String normalize(String s) {
    return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
  }

  static boolean matches(ExportReader.Entry row, String term) {
    return term.isEmpty()
        || row.sender.toLowerCase(Locale.ROOT).contains(term)
        || row.text.toLowerCase(Locale.ROOT).contains(term);
  }

  void filter(String term, String sender, int preferredRow) {
    filter(term, sender, preferredRow, null);
  }

  void filter(String term, String sender, int preferredRow, BitSet allowedRows) {
    count = 0;
    selected = -1;
    filtered = true;
    if (term.length() > LIMIT || sender.length() > LIMIT) return;
    String q = normalize(term), who = normalize(sender);
    filtered = allowedRows != null || !q.isEmpty() || !who.isEmpty();
    for (int i = 0; i < rows.size(); i++) {
      if (allowedRows != null && !allowedRows.get(i)) continue;
      ExportReader.Entry entry = rows.get(i);
      if (!who.isEmpty() && !entry.sender.toLowerCase(Locale.ROOT).contains(who)) continue;
      if (!matches(entry, q)) continue;
      if (i == preferredRow || (allowedRows != null && preferredRow >= 0
          && i > preferredRow && selected < 0)) selected = count;
      matches[count++] = i;
    }
    if (selected < 0) selected = count - 1;
  }

  int count() {
    return count;
  }

  int index() {
    return selected;
  }

  boolean filtered() {
    return filtered;
  }

  int row(int position) {
    if (position < 0 || position >= count) throw new IndexOutOfBoundsException();
    return matches[position];
  }

  boolean move(int direction) {
    if ((direction != -1 && direction != 1)
        || selected < 0
        || selected + direction < 0
        || selected + direction >= count) return false;
    selected += direction;
    return true;
  }
}
