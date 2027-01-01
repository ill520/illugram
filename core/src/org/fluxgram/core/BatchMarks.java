// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.core;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.fluxgram.core.Desk.Chat;

/** UI-thread-only batch changes to local reminder flags, with one conditional undo. */
public final class BatchMarks {
  public interface AccountCheck {
    boolean current(Chat chat);
  }

  public static final class Result {
    public final int changed, skipped, failed;

    private Result(int changed, int skipped, int failed) {
      this.changed = changed;
      this.skipped = skipped;
      this.failed = failed;
    }
  }

  // A deleted row may contain private text. Never keep a chat alive for the undo button.
  private static final class Entry {
    final WeakReference<Chat> row;
    final Boolean before;

    Entry(Chat chat, Boolean before) {
      this.row = new WeakReference<>(chat);
      this.before = before;
    }
  }

  private static final Result EMPTY = new Result(0, 0, 0);
  private final Desk desk;
  private final AccountCheck account;
  private final Map<String, Entry> active = new LinkedHashMap<>();
  private final List<Entry> history = new ArrayList<>();
  private long owner, undoOwner;
  private int slot, undoSlot;
  private boolean busy;

  public BatchMarks(Desk desk) {
    this(desk, chat -> true);
  }

  public BatchMarks(Desk desk, AccountCheck account) {
    this.desk = Objects.requireNonNull(desk);
    this.account = Objects.requireNonNull(account);
  }

  private boolean current(Chat chat) {
    return desk.current(chat) && chat.available && chat.slot >= 0;
  }

  private boolean allowed(Chat chat) {
    return desk.inActiveAccount(chat) && account.current(chat);
  }

  // Reject the whole batch on a scope change. Removed rows still follow the normal skip rules.
  private boolean allowed(Iterable<Entry> entries) {
    for (Entry entry : entries) {
      Chat chat = entry.row.get();
      if (desk.current(chat) && !allowed(chat)) return false;
    }
    return true;
  }

  public boolean toggle(Chat chat) {
    if (busy || !current(chat) || !allowed(chat)) return false;
    if (!active.isEmpty() && (owner != chat.owner || slot != chat.slot)) return false;
    String key = chat.key();
    Entry selected = active.get(key);
    if (selected != null) {
      if (selected.row.get() != chat) return false;
      active.remove(key);
      if (active.isEmpty()) clear();
      return true;
    }
    if (active.isEmpty()) {
      owner = chat.owner;
      slot = chat.slot;
      if (owner != undoOwner || slot != undoSlot) history.clear();
    }
    Boolean before;
    try {
      before = desk.marked(chat);
    } catch (RuntimeException storageFailure) {
      // Never guess the previous value. Surface this row in the batch result.
      before = null;
    }
    active.put(key, new Entry(chat, before));
    return true;
  }

  public boolean selected(Chat chat) {
    if (chat == null || chat.owner != owner || chat.slot != slot) return false;
    Entry entry = active.get(chat.key());
    return entry != null && entry.row.get() == chat && current(chat);
  }

  public int size() {
    return active.size();
  }

  public long owner() {
    return owner;
  }

  /** Cancel only this selection. A previous successful operation can still be undone. */
  public void clear() {
    if (busy) return;
    active.clear();
    owner = 0;
    slot = -1;
  }

  public Result apply(boolean mark) {
    if (busy || active.isEmpty()) return EMPTY;
    if (!allowed(active.values())) {
      Result blocked = new Result(0, active.size(), 0);
      clear();
      return blocked;
    }
    history.clear();
    undoOwner = owner;
    undoSlot = slot;
    busy = true;
    try {
      return update(active.values(), mark, false);
    } finally {
      busy = false;
      clear();
    }
  }

  public boolean canUndo() {
    return !busy && !history.isEmpty() && allowed(history);
  }

  public Result undo() {
    if (!canUndo()) return EMPTY;
    busy = true;
    try {
      return update(history, false, true);
    } finally {
      history.clear();
      busy = false;
    }
  }

  private Result update(Iterable<Entry> entries, boolean mark, boolean undo) {
    Set<Chat> rows = Collections.newSetFromMap(new IdentityHashMap<Chat, Boolean>());
    rows.addAll(desk.chats());
    int changed = 0, skipped = 0, failed = 0;
    for (Entry entry : entries) {
      Chat chat = entry.row.get();
      if (chat == null || !rows.contains(chat)) {
        skipped++;
        continue;
      }
      if (entry.before == null) {
        failed++;
        continue;
      }
      boolean target = undo ? entry.before : mark;
      boolean expected = undo ? !entry.before : entry.before;
      try {
        if (expected == target || desk.marked(chat) != expected || !allowed(chat)) {
          skipped++;
          continue;
        }
        // Desk itself checks identity against its live index immediately before changing a flag.
        desk.toggle(chat);
        if (desk.marked(chat) != target) {
          failed++;
          continue;
        }
        changed++;
        if (!undo) history.add(entry);
      } catch (RuntimeException storageFailure) {
        failed++;
      }
    }
    return new Result(changed, skipped, failed);
  }
}
