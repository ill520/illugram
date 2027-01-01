// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.os.SystemClock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import org.fluxgram.ui.EditPreview.Data;
import org.fluxgram.ui.RecallVault.Row;
import org.telegram.messenger.MessageObject;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.RecallSettings.State;

/** 每个聊天页独有。仅在主线程绑定和更新，后台任务只检查取消标记。 */
public final class InlineEdits implements PrivateRecalls.Listener {
  private final ChatActivity host;
  private final Map<ChatMessageCell, Entry> visible = new WeakHashMap<>();
  private final LinkedHashMap<Integer, Entry> cache = new LinkedHashMap<Integer, Entry>(64, .75f, true) {
    @Override protected boolean removeEldestEntry(Map.Entry<Integer, InlineEdits.Entry> first) {
      return size() > 64;
    }
  };

  InlineEdits(ChatActivity host) {
    this.host = host;
  }

  private final class Entry implements PrivateRecalls.Loaded {
    final State state;
    final long peer, sender;
    final int id, date, edited;
    volatile boolean cancelled;
    long retryAt;
    Data data;

    Entry(State state, MessageObject item) {
      this.state = state;
      peer = item.getDialogId();
      id = item.getId();
      date = item.messageOwner.date;
      edited = item.messageOwner.edit_date;
      sender = PrivateRecalls.sender(peer, item.messageOwner);
    }

    boolean matches(State now, MessageObject item) {
      return !cancelled && (retryAt == 0 || SystemClock.elapsedRealtime() < retryAt)
          && state.slot == now.slot && state.sameVault(now) && state.permits(now, 3)
          && peer == item.getDialogId() && id == item.getId() && date == item.messageOwner.date
          && edited == item.messageOwner.edit_date && sender == PrivateRecalls.sender(peer, item.messageOwner);
    }

    @Override public boolean cancelled() { return cancelled; }
    @Override public void unavailable() { cancelled = true; }
    @Override public void unreadable() { retryAt = SystemClock.elapsedRealtime() + 3000; }

    @Override public boolean show(List<Row> rows) {
      if (cancelled || cache.get(id) != this || host.getCurrentAccount() != state.slot
          || host.getDialogId() != peer || !state.permits(state.live(), 3)) return false;
      data = new Data(rows, peer, id, date, sender);
      if (!data.empty()) refresh(this);
      return true;
    }
  }

  public Data bind(ChatMessageCell cell, MessageObject item) {
    Entry old = visible.get(cell);
    if (item == null || item.messageOwner == null || item.currentAccount != host.getCurrentAccount()
        || (!item.mgDeletedGhost && item.messageOwner.edit_date <= 0) || !host.mgGhost.canShowHistory(item)) {
      detach(cell);
      return null;
    }
    State now = RecallSettings.active(item.currentAccount);
    if (now == null || now.edits == 0) {
      detach(cell);
      return null;
    }
    Entry entry = cache.get(item.getId());
    if (entry != null && !entry.matches(now, item)) {
      entry.cancelled = true;
      entry = null;
    }
    if (old != entry) detach(cell);
    if (entry == null) {
      PrivateRecalls.observe(this);
      entry = new Entry(now, item);
      cache.put(entry.id, entry);
      visible.put(cell, entry);
      PrivateRecalls.history(now.slot, entry.peer, entry.id, entry);
    } else {
      visible.put(cell, entry);
    }
    return entry.data == null || entry.data.empty() ? null : entry.data;
  }

  public void detach(ChatMessageCell cell) {
    Entry old = visible.remove(cell);
    if (old != null && old.data == null && old.retryAt == 0 && !visible.containsValue(old)) {
      old.cancelled = true;
      cache.remove(old.id, old);
    }
  }

  public void open(MessageObject item) {
    host.mgGhost.showHistory(item);
  }

  private void refresh(Entry entry) {
    for (ChatMessageCell cell : new ArrayList<>(visible.keySet())) {
      if (cell != null && visible.get(cell) == entry) cell.refreshInlineEdits();
    }
  }

  @Override public void editsSaved(int slot, long peer, int id) {
    if (slot != host.getCurrentAccount() || peer != host.getDialogId()) return;
    Entry entry = cache.remove(id);
    if (entry != null) {
      entry.cancelled = true;
      refresh(entry);
    }
  }

  @Override public void reset(int slot, long peer, Set<Integer> ids) {
    if (slot != host.getCurrentAccount() || peer != 0 && peer != host.getDialogId()) return;
    for (Entry entry : new ArrayList<>(cache.values())) {
      if (ids == null || ids.contains(entry.id)) {
        entry.cancelled = true;
        cache.remove(entry.id);
      }
    }
    for (ChatMessageCell cell : new ArrayList<>(visible.keySet())) {
      Entry entry = visible.get(cell);
      if (cell != null && entry != null && (ids == null || ids.contains(entry.id))) {
        visible.remove(cell);
        cell.clearInlineEdits();
      }
    }
  }

  void pause() {
    reset(host.getCurrentAccount(), 0, null);
    PrivateRecalls.detach(this);
  }
}
