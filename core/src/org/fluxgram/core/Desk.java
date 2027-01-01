// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.core;

import java.io.IOException;
import java.util.*;

/** Immutable snapshots in, account-scoped actions out. Confined to the UI thread. */
public final class Desk {
  public static final class Chat {
    public final long owner, dialog, time;
    public final int slot, message, unread, mentions;
    public final String title, account, preview;
    public final boolean reply, muted, available;
    /** Presentation only. Pending profile details never grant access to a chat. */
    public final boolean detailsPending;
    /** Presentation only. The host still checks live policy before showing or filling anything. */
    public final boolean restricted;

    public Chat(
        long owner,
        int slot,
        long dialog,
        int message,
        String account,
        String title,
        String preview,
        int unread,
        int mentions,
        boolean reply,
        boolean muted,
        long time,
        boolean available) {
      this(owner, slot, dialog, message, account, title, preview, unread, mentions, reply, muted,
          time, available, false);
    }

    public Chat(
        long owner,
        int slot,
        long dialog,
        int message,
        String account,
        String title,
        String preview,
        int unread,
        int mentions,
        boolean reply,
        boolean muted,
        long time,
        boolean available,
        boolean detailsPending) {
      this(owner, slot, dialog, message, account, title, preview, unread, mentions, reply, muted,
          time, available, detailsPending, false);
    }

    public Chat(
        long owner,
        int slot,
        long dialog,
        int message,
        String account,
        String title,
        String preview,
        int unread,
        int mentions,
        boolean reply,
        boolean muted,
        long time,
        boolean available,
        boolean detailsPending,
        boolean restricted) {
      if (owner == 0 || dialog == 0) throw new IllegalArgumentException("Invalid identity");
      this.owner = owner;
      this.dialog = dialog;
      this.slot = slot;
      this.message = message;
      this.account = account;
      this.title = title;
      this.preview = preview;
      this.unread = Math.max(0, unread);
      this.mentions = Math.max(0, mentions);
      this.reply = reply && unread > 0;
      this.time = time;
      this.muted = muted;
      this.available = available;
      this.detailsPending = detailsPending;
      this.restricted = restricted;
    }

    public String key() {
      return owner + "/" + dialog;
    }

    private boolean sameSnapshot(Chat other) {
      return other != null
          && owner == other.owner
          && dialog == other.dialog
          && slot == other.slot
          && message == other.message
          && time == other.time
          && unread == other.unread
          && mentions == other.mentions
          && reply == other.reply
          && muted == other.muted
          && available == other.available
          && detailsPending == other.detailsPending
          && restricted == other.restricted
          && Objects.equals(account, other.account)
          && Objects.equals(title, other.title)
          && Objects.equals(preview, other.preview);
    }

    public boolean attention() {
      return mentions > 0 || reply;
    }
  }

  public interface Settings {
    int mode(String key);

    void mode(String key, int value);

    boolean marked(String key);

    void mark(String key, boolean value);
  }

  public static final class Draft {
    public final Chat target;
    public final String text;

    private final DraftBook.Record saved;

    private Draft(Chat chat, String text, DraftBook.Record saved) {
      this.target = chat;
      this.text = text;
      this.saved = saved;
    }
  }

  private final Settings store;
  private final DraftBook book;
  private boolean storageError, handingOff;
  private long selectedOwner;
  private long accessRevision;

  /** Changes invalidate pending one-shot authorizations, including revoke followed by re-grant. */
  public long accessRevision() { return accessRevision; }

  public boolean inActiveAccount(Chat c) {
    return current(c) && (selectedOwner == 0 || selectedOwner == c.owner);
  }
  private final Map<String, Chat> index = new LinkedHashMap<>();
  // One latest-message reference per visible chat. Never keep a Chat, text, media or a draft here.
  private final Map<String, Integer> later = new HashMap<>();
  private boolean released;
  private final Map<String, Draft> pending = new LinkedHashMap<>();
  private final FolderScope scope = new FolderScope();
  private final List<Chat> ordered = new ArrayList<>();

  public Desk(Settings settings) {
    this(settings, null);
  }

  public Desk(Settings settings, DraftBook book) {
    this.store = settings;
    this.book = book;
  }

  public boolean persistent() {
    return book != null;
  }

  public boolean storageError() {
    return storageError;
  }

  public List<Chat> chats() {
    return Collections.unmodifiableList(ordered);
  }

  public void replace(Collection<Chat> incoming) {
    replace(incoming, 0L);
  }

  // Topic zero is the main dialog. Threads are not eligible for hand-off yet.
  private static String draftKey(Chat c) {
    return DraftBook.key(c.owner, c.dialog, 0);
  }

  public void replace(Collection<Chat> incoming, long selectedOwner) {
    install(incoming, selectedOwner, false);
  }

  public boolean current(Chat c) {
    return c != null && index.get(c.key()) == c;
  }

  /** Resolve an open form only when the visible peer and account still match. */
  public Chat resolve(Chat c) {
    if (c == null) return null;
    Chat n = index.get(c.key());
    return n != null
            && n.slot == c.slot
            && n.available
            && c.available
            && Objects.equals(c.account, n.account)
            && Objects.equals(c.title, n.title)
        ? n
        : null;
  }

  /**
   * A passive notification must not invalidate unchanged selections or hit encrypted storage once
   * per chat on every incoming message. Explicit refreshes always re-read the backing store.
   */
  public boolean update(Collection<Chat> incoming, long owner) {
    // A late passive callback cannot reopen a released desk. Only replace() starts a new session.
    if (released) return false;
    if (owner != selectedOwner) {
      replace(incoming, owner);
      return true;
    }
    Map<String, Chat> next = new LinkedHashMap<>();
    boolean changes = false, sameOrder = true;
    Iterator<Chat> known = index.values().iterator();
    for (Chat c : incoming) {
      Chat previous = index.get(c.key());
      Chat value = c.sameSnapshot(previous) ? previous : c;
      if (previous != value) changes = true;
      if (!known.hasNext() || known.next() != value) sameOrder = false;
      next.put(c.key(), value);
    }
    if (!changes && next.size() == index.size()) return !sameOrder && reorder(next);
    install(next.values(), owner, true);
    return true;
  }

  /** 内容未变、仅输入次序改变。只更新排序，不影响授权、草稿和稍后看，返回最终顺序是否改变。 */
  private boolean reorder(Map<String, Chat> next) {
    index.clear();
    index.putAll(next);
    List<Chat> previous = new ArrayList<>(ordered);
    sort();
    return !ordered.equals(previous);
  }

  private void sort() {
    ordered.clear();
    ordered.addAll(index.values());
    Collections.sort(
        ordered,
        (a, b) ->
            Inbox.compare(
                a.mentions > 0,
                a.reply,
                Math.max(a.unread, a.mentions),
                a.time,
                b.mentions > 0,
                b.reply,
                Math.max(b.unread, b.mentions),
                b.time));
  }

  private void install(Collection<Chat> incoming, long selectedOwner, boolean passive) {
    released = false;
    if (this.selectedOwner != selectedOwner) later.clear();
    Map<String, Chat> markedBefore = new HashMap<>();
    for (String key : later.keySet()) markedBefore.put(key, index.get(key));
    Map<String, Chat> before = passive ? new HashMap<>(index) : Collections.emptyMap();
    accessRevision++;
    this.selectedOwner = selectedOwner;
    for (Chat c : index.values()) scope.forget(c.owner);
    index.clear();
    for (Chat c : incoming) index.put(c.key(), c);
    sort();
    rebuild();
    for (Map.Entry<String, Chat> entry : markedBefore.entrySet()) {
      Chat old = entry.getValue(), now = index.get(entry.getKey());
      if (old == null || !canSaveForLater(now) || old.slot != now.slot
          || old.message != now.message || old.time != now.time
          || !Objects.equals(old.preview, now.preview)) later.remove(entry.getKey());
    }
    if (book != null) {
      // No message body from a removed chat may survive in an old draft target.
      Map<String, Draft> previous = passive ? new LinkedHashMap<>(pending) : Collections.emptyMap();
      pending.clear();
      if (!passive) storageError = false;
      for (Chat c : ordered) {
        if ((selectedOwner != 0 && c.owner != selectedOwner) || !writable(c)) continue;
        Chat prior = before.get(c.key());
        if (prior != null && prior.slot == c.slot && prior.available) {
          Draft d = previous.get(c.key());
          if (d != null) {
            pending.put(c.key(), prior == c ? d : new Draft(c, d.text, d.saved));
            pending(c); // Drop and conditionally delete only the same expired revision.
          }
          continue;
        }
        try {
          DraftBook.Record saved = book.read(draftKey(c));
          if (saved != null) pending.put(c.key(), new Draft(c, saved.text, saved));
        } catch (IOException e) {
          storageError = true;
        }
      }
      return;
    }
    Iterator<Map.Entry<String, Draft>> iterator = pending.entrySet().iterator();
    while (iterator.hasNext()) {
      Map.Entry<String, Draft> entry = iterator.next();
      Draft d = entry.getValue();
      Chat c = index.get(d.target.key());
      if (c == null || c.slot != d.target.slot || !writable(c)) iterator.remove();
      else if (c != d.target) entry.setValue(new Draft(c, d.text, null));
    }
  }

  private void rebuild() {
    Map<Long, List<Long>> included = new HashMap<>();
    for (Chat c : ordered) {
      List<Long> ids = included.get(c.owner);
      if (ids == null) {
        ids = new ArrayList<>();
        included.put(c.owner, ids);
      }
      if (Guard.interactive(level(c), false) == Guard.Decision.ALLOW) ids.add(c.dialog);
    }
    for (Map.Entry<Long, List<Long>> e : included.entrySet()) {
      long id = e.getKey();
      scope.commit(id, scope.beginRefresh(id), e.getValue(), Collections.<Long>emptyList());
    }
  }

  public Guard.Level level(Chat c) {
    int n = store.mode(c.key());
    // Full access is intentionally not an Android setting. Unknown values fail closed.
    return n == 1 ? Guard.Level.READ : n == 2 ? Guard.Level.REVIEW : Guard.Level.OFF;
  }

  public void level(Chat c, Guard.Level mode) {
    if (index.get(c.key()) != c || (selectedOwner != 0 && c.owner != selectedOwner)) return;
    int n = mode == Guard.Level.READ ? 1 : mode == Guard.Level.REVIEW ? 2 : 0;
    if (book != null && (n != 2 || level(c) != Guard.Level.REVIEW)) {
      // A failed removal must never reopen an old grant.
      try {
        book.revoke(draftKey(c));
      } catch (IOException e) {
        storageError = true;
        if (n == 2) return;
      }
    }
    accessRevision++;
    later.remove(c.key());
    store.mode(c.key(), n);
    if (n != 2) pending.remove(c.key());
    rebuild();
  }

  public boolean enabled(Chat c) {
    return scope.allows(c.owner, c.dialog) && level(c) != Guard.Level.OFF;
  }

  public boolean writable(Chat c) {
    return current(c)
        && (selectedOwner == 0 || c.owner == selectedOwner)
        && c.available
        && enabled(c)
        && Guard.interactive(level(c), true) == Guard.Decision.QUEUE;
  }

  public boolean marked(Chat c) {
    return store.marked(c.key());
  }

  /** A live reference is deliberately unavailable when no single signed-in owner is selected. */
  public boolean canSaveForLater(Chat c) {
    return !released && current(c) && c.owner == selectedOwner && c.available
        && c.message > 0 && enabled(c);
  }

  public boolean savedForLater(Chat c) {
    if (!current(c)) return false;
    Integer id = later.get(c.key());
    if (id == null) return false;
    if (canSaveForLater(c) && id == c.message) return true;
    later.remove(c.key());
    return false;
  }

  public boolean changeLater(Chat c, boolean save, long revision) {
    if (revision != accessRevision || !canSaveForLater(c)) return false;
    if (save) later.put(c.key(), c.message);
    else later.remove(c.key());
    return true;
  }

  public void clearLater() {
    accessRevision++;
    later.clear();
  }

  public interface MessageMatch {
    boolean test(int id);
  }

  /** Called only for the selected slot. Never guess a peer from a message id alone. */
  public void invalidateLater(int slot, long owner, long dialog, MessageMatch affected) {
    if (slot < 0 || owner == 0 || owner != selectedOwner || dialog == 0 || affected == null) {
      clearLater();
      return;
    }
    String key = owner + "/" + dialog;
    Chat chat = index.get(key);
    if (chat != null && chat.slot != slot) {
      clearLater();
      return;
    }
    // A confirmation can be open even when no reference has been saved yet.
    accessRevision++;
    Integer id = later.get(key);
    if (id != null && (chat == null || !canSaveForLater(chat) || id != chat.message
        || affected.test(id))) later.remove(key);
  }

  public void toggle(Chat c) {
    if (inActiveAccount(c)) store.mark(c.key(), !marked(c));
  }

  public Coverage count(long owner) {
    Coverage out = new Coverage();
    for (Chat c : ordered)
      if (owner == 0 || owner == c.owner)
        out.add(c.unread, c.mentions, c.muted, enabled(c), c.available);
    return out;
  }

  public Draft pending(Chat c) {
    if (!current(c)) return null;
    Draft d = pending.get(c.key());
    // Another screen can revoke the grant. Drop only this cache entry, never a newer disk record.
    if (d != null && !writable(c)) {
      pending.remove(c.key());
      return null;
    }
    if (d != null && book != null && !book.valid(d.saved)) {
      pending.remove(c.key());
      try {
        book.consume(d.saved);
      } catch (IOException e) {
        storageError = true;
      }
      return null;
    }
    return d;
  }

  public boolean propose(Chat c, String text) {
    if (index.get(c.key()) != c
        || !writable(c)
        || text == null
        || text.trim().isEmpty()
        || text.length() > 4096) return false;
    Draft existing = pending(c);
    DraftBook.Record saved = null;
    if (book != null) {
      try {
        saved = book.save(c.owner, c.dialog, 0, text, existing == null ? null : existing.saved);
        if (saved == null) return false;
      } catch (IOException e) {
        storageError = true;
        return false;
      }
    }
    pending.put(c.key(), new Draft(c, text, saved));
    return true;
  }

  public void discard(Draft d) {
    if (d == null || pending(d.target) != d) return;
    if (book != null) {
      try {
        book.consume(d.saved);
      } catch (IOException e) {
        storageError = true;
        return;
      }
    }
    pending.remove(d.target.key());
  }

  public void clearDrafts() {
    for (Draft d : new ArrayList<>(pending.values())) discard(d);
  }

  public void release() {
    released = true;
    clearLater();
    pending.clear();
    for (Chat c : index.values()) scope.forget(c.owner);
    index.clear();
    ordered.clear();
  }

  public boolean hasDrafts() {
    // pending() may evict an expired or revoked entry.
    for (Draft draft : new ArrayList<>(pending.values()))
      if (pending(draft.target) != null) return true;
    return false;
  }

  public interface Editor {
    boolean open(Chat chat, String text);
  }

  public enum Result {
    OPENED,
    INVALID,
    FAILED,
    CLEANUP_FAILED
  }

  /** The target is opened manually. A failed launch leaves the exact original record in place. */
  public Result handoff(Draft d, Editor editor) {
    if (handingOff || d == null || pending(d.target) != d) return Result.INVALID;
    Chat c = index.get(d.target.key());
    if (c == null
        || c.slot != d.target.slot
        || !writable(c)
        || !Guard.canApprove(level(c), false)) {
      discard(d);
      return Result.INVALID;
    }
    handingOff = true;
    boolean opened = false;
    try {
      if (book != null && !d.saved.same(book.read(d.saved.key()))) {
        pending.remove(c.key());
        return Result.INVALID;
      }
      if (!editor.open(c, d.text)) return Result.FAILED;
      opened = true;
      if (pending.get(c.key()) == d) pending.remove(c.key());
      if (book != null && !book.consume(d.saved)) {
        storageError = true;
        return Result.CLEANUP_FAILED;
      }
      return Result.OPENED;
    } catch (IOException e) {
      storageError = true;
      return opened ? Result.CLEANUP_FAILED : Result.FAILED;
    } finally {
      handingOff = false;
    }
  }

  public Chat take(Draft d) {
    return handoff(d, (chat, text) -> true) == Result.OPENED ? index.get(d.target.key()) : null;
  }
}
