// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.os.SystemClock;
import android.widget.Toast;
import it.belloworld.mercurygram.vault.MgVaultCrypto;
import java.io.File;
import java.util.*;
import org.fluxgram.ui.UiText;
import org.fluxgram.ui.RecallVault;
import org.fluxgram.ui.RecallAttachment;
import org.fluxgram.ui.RecallVault.Row;
import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.*;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_update;
import org.telegram.ui.RecallSettings.State;

/** Local display copies only. No Telegram writes, file downloads, account enumeration or server writes. */
public final class PrivateRecalls {
  // Only server deletion notices are tagged. Channel message ids are scoped to one dialog.
  public static final class RemoteIds extends ArrayList<Integer> {
    final long dialog;
    public RemoteIds() { dialog = 0; }
    public RemoteIds(long dialog) { this.dialog = dialog; }
    private transient State state;
    private final transient Map<Integer, RecallMedia.Pending> media = new HashMap<>();
    private transient final Map<Integer, Row> accepted = new LinkedHashMap<>();
    private final transient Map<File, RecallMedia.Pending> waiting = new HashMap<>();
    private transient Runnable cleanup;
    private final transient Map<Row, CaptionEvent> captions = new IdentityHashMap<>();
    private static final long serialVersionUID = 1;

    // UI thread only. Accepted metadata is not proof of a saved attachment.
    public boolean hasMedia(int slot, long peer) {
      if (state == null || state.slot != slot) return false;
      for (Row row : accepted.values()) if (row.peer == peer && row.kind != 0) return true;
      return false;
    }

    // 同一批次的存储回调：只延后已核对、尚无句柄的缓存，其他路径交回宿主照常清理。
    public synchronized void deferCleanup(ArrayList<File> files, java.util.function.Consumer<ArrayList<File>> delete) {
      if (waiting.isEmpty() || files.isEmpty() || cleanup != null) return;
      ArrayList<File> deferred = new ArrayList<>();
      for (File file : files) if (waiting.containsKey(file)) deferred.add(file);
      if (deferred.isEmpty()) return;
      Map<File, RecallMedia.Pending> originals = new HashMap<>(waiting);
      cleanup = () -> {
        deferred.removeIf(file -> !originals.get(file).originalFile());
        if (!deferred.isEmpty()) delete.accept(deferred);
      };
      files.removeAll(waiting.keySet());
    }

    private void releaseMedia() {
      for (RecallMedia.Pending source : media.values()) source.close();
      media.clear();
      Runnable action;
      synchronized (this) {
        waiting.clear();
        action = cleanup;
        cleanup = null;
      }
      if (action != null) RecallSettings.IO.execute(action);
    }
  }

  public interface Listener {
    void reset(int slot, long peer, Set<Integer> ids);
    default void restrict(int slot, long peer, int id) { reset(slot, peer, null); }
    default void editsSaved(int slot, long peer, int id) {}
  }
  private static final Set<Listener> pages = Collections.newSetFromMap(new WeakHashMap<>());
  public static void observe(Listener listener) { pages.add(listener); }
  public static void detach(Listener listener) { pages.remove(listener); }

  static void invalidate(int slot, long peer) {
    invalidate(slot, peer, null);
  }

  private static void invalidate(int slot, long peer, Set<Integer> ids) {
    synchronized (captionRestores) {
      String prefix = slot + "/" + (peer == 0 ? "" : peer + "/");
      long revision = RecallSettings.editRevision(slot);
      captionRestores.entrySet().removeIf(entry -> entry.getKey().startsWith(prefix)
          && (peer == 0 ? entry.getValue().revision != revision : ids == null || ids.contains(entry.getValue().id)));
    }
    for (Listener listener : new ArrayList<>(pages))
      if (listener != null) listener.reset(slot, peer, ids);
  }

  static boolean visibleId(State s, long peer, int id) {
    return s != null && id > 0 && (peer > 0 || peer < 0 && id > s.floor(peer));
  }

  public static void restrictHistory(int slot, long peer, int id) {
    if (id <= 0 || !DialogObject.isChatDialog(peer)) return;
    State s = RecallSettings.forRestriction(slot);
    if (s != null) restrictHistory(s, peer, id);
  }

  private static void restrictHistory(State s, long peer, int id) {
    try {
      if (!s.raiseFloor(peer, id)) return;
      AndroidUtilities.runOnUIThread(() -> {
        State now = RecallSettings.status(s.slot);
        if (now == null || !s.epoch.equals(now.epoch)) return;
        for (Listener listener : new ArrayList<>(pages))
          if (listener != null) listener.restrict(s.slot, peer, id);
      });
    } catch (RuntimeException unavailable) {
      RecallSettings.failure(s);
    }
  }

  private static boolean normalUser(long self, long peer, TLRPC.User user) {
    return self > 0 && peer != self && DialogObject.isUserDialog(peer)
        && user != null && user.id == peer && !user.min && !user.restricted
        && !UserObject.isDeleted(user) && !UserObject.isUserSelf(user) && !UserObject.isBot(user)
        && !UserObject.isService(peer) && !UserObject.isReplyUser(user) && !UserObject.isAnonymous(user)
        && peer != UserObject.VERIFY && peer != UserObject.OAUTH;
  }

  static boolean normalPeer(long self, long peer, TLRPC.User user, TLRPC.UserFull info) {
    return normalUser(self, peer, user)
        && info != null && info.id == peer && info.ttl_period == 0
        && !info.noforwards_my_enabled && !info.noforwards_peer_enabled;
  }

  public static boolean safe(long self, long peer, int since, TLRPC.Message m) {
    if (since <= 0 || peer == self || self <= 0
        || m == null || m.getClass() != TLRPC.TL_message.class || m.id <= 0 || m.date <= since || m.out
        || m.send_state != 0 || m.action != null || m.noforwards || MessageObject.isEphemeral(m)
        || m.ttl_period != 0 || m.ttl != 0 || m.destroyTime != 0 || m.destroyTimeMillis != 0
        || m.expire_date != 0 || m.saved_peer_id != null || m.grouped_id != 0
        || m.fwd_from != null || m.via_bot_id != 0 || m.via_business_bot_id != 0
        || m.guestchat_via_from != null || m.quick_reply_shortcut_id != 0 || m.paid_message_stars != 0
        || m.from_scheduled || m.offline || m.report_delivery_until_date != 0 || m.suggested_post != null
        || m.paid_suggested_post_stars || m.paid_suggested_post_ton || m.schedule_repeat_period != 0
        || m.reply_markup != null || m.rich_message != null
        || m.media != null && (m.media.ttl_seconds != 0 || m.media.spoiler)
        || m.restriction_reason != null && !m.restriction_reason.isEmpty()
        || m.message != null && (m.message.length() > 4096 || MgVaultCrypto.isVaultMessage(m.message))
        || m.dialog_id != 0 && m.dialog_id != peer) return false;
    if (m.entities != null) for (TLRPC.MessageEntity entity : m.entities)
      if (entity instanceof TLRPC.TL_messageEntitySpoiler) return false;
    if (DialogObject.isChatDialog(peer)) {
      if (!(m.peer_id instanceof TLRPC.TL_peerChat || m.peer_id instanceof TLRPC.TL_peerChannel)
          || MessageObject.getPeerId(m.peer_id) != peer) return false;
      if (m.post) return m.peer_id instanceof TLRPC.TL_peerChannel && (m.from_id == null
          || m.from_id instanceof TLRPC.TL_peerChannel && MessageObject.getPeerId(m.from_id) == peer);
      return m.from_id instanceof TLRPC.TL_peerUser && m.from_id.user_id > 0
          && m.from_id.user_id != self && !UserObject.isService(m.from_id.user_id)
          && m.from_id.user_id != UserObject.VERIFY && m.from_id.user_id != UserObject.OAUTH;
    }
    if (!DialogObject.isUserDialog(peer) || m.post || !(m.peer_id instanceof TLRPC.TL_peerUser)) return false;
    if (m.from_id != null && (!(m.from_id instanceof TLRPC.TL_peerUser) || m.from_id.user_id != peer))
      return false;
    return m.peer_id.user_id == peer || m.from_id != null && m.peer_id.user_id == self;
  }

  static boolean plain(long self, long peer, int since, TLRPC.Message m) {
    return safe(self, peer, since, m) && m.message != null && !m.message.isEmpty()
        && (m.media == null || m.media instanceof TLRPC.TL_messageMediaEmpty);
  }

  // 说明文字只走编辑库，不放宽撤回副本的 plain 条件，也不读取图片文件。
  private static boolean editable(long self, long peer, int since, TLRPC.Message m) {
    if (!safe(self, peer, since, m) || m.message == null) return false;
    if (m.media == null || m.media instanceof TLRPC.TL_messageMediaEmpty) return !m.message.isEmpty();
    // 清空单图说明也是一次编辑。允许空说明衔接前后两次修改，但不保存空版本。
    return RecallMedia.captionPhoto(m.media);
  }

  private static boolean normalChat(long peer, TLRPC.Chat chat) {
    return DialogObject.isChatDialog(peer) && chat != null && chat.id == -peer
        && (chat instanceof TLRPC.TL_chat || chat instanceof TLRPC.TL_channel)
        && !chat.min && !chat.noforwards && !chat.restricted && !chat.monoforum && !chat.forum
        && chat.migrated_to == null && !ChatObject.isNotInChat(chat) && !ChatObject.isKickedFromChat(chat)
        && (chat.restriction_reason == null || chat.restriction_reason.isEmpty());
  }

  // Do not call loadChatInfo: it can initiate a remote refresh on a cache miss.
  static boolean eligible(State s, long peer, MessagesStorage db) {
    if (peer == s.uid || !FluxHost.dialog(s.slot, peer)) return false;
    // A TTL update writes dialogs even if UserFull/ChatFull was not resident.
    try {
      SQLiteCursor ttl = db.getDatabase().queryFinalized("SELECT 1 FROM dialogs WHERE did=" + peer + " AND ttl_period=0");
      try {
        if (!ttl.next()) return false;
      } finally {
        ttl.dispose();
      }
    } catch (Exception unavailable) {
      RecallSettings.failure(s);
      return false;
    }
    if (DialogObject.isChatDialog(peer)) {
      if (!normalChat(peer, db.getChat(-peer))) return false;
      try {
        SQLiteCursor cursor = db.getDatabase().queryFinalized("SELECT info FROM chat_settings_v2 WHERE uid=" + (-peer));
        try {
          if (!cursor.next()) return false;
          NativeByteBuffer data = cursor.byteBufferValue(0);
          if (data == null) return false;
          try {
            TLRPC.ChatFull info = TLRPC.ChatFull.TLdeserialize(data, data.readInt32(true), true);
            if (info == null || info.id != -peer || info.ttl_period != 0) return false;
            restrictHistory(s, peer, info.available_min_id);
            return true;
          } finally {
            data.reuse();
          }
        } finally {
          cursor.dispose();
        }
      } catch (Exception unavailable) {
        RecallSettings.failure(s);
        return false;
      }
    }
    if (!DialogObject.isUserDialog(peer)) return false;
    TLRPC.User user = db.getUser(peer);
    for (TLRPC.UserFull info : db.loadUserInfos(new HashSet<>(Collections.singleton(peer))))
      if (info != null && info.id == peer) return normalPeer(s.uid, peer, user, info);
    return false;
  }

  // UI thread only. Evicting an already protected profile must not undo a restriction
  // seen after the last database update. Never share those observations across logins.
  private static final class LiveRestrictions {
    final String epoch;
    final Set<Long> peers = new HashSet<>();
    LiveRestrictions(String epoch) { this.epoch = epoch; }
  }
  private static final Map<Integer, LiveRestrictions> restrictions = new HashMap<>();

  // Called on the UI thread. Recheck protections that may not be committed to SQLite yet.
  static boolean allowedNow(State s, long peer) {
    if (!FluxHost.dialog(s.slot, peer)) return false;
    MessagesController controller = MessagesController.getInstance(s.slot);
    TLRPC.Dialog dialog = controller.dialogs_dict.get(peer);
    if (dialog != null && dialog.ttl_period != 0) return false;
    if (DialogObject.isChatDialog(peer)) {
      TLRPC.ChatFull info = controller.getChatFull(-peer);
      if (info != null && info.id == -peer) restrictHistory(s, peer, info.available_min_id);
      return normalChat(peer, controller.getChat(-peer))
          && (info == null || info.id == -peer && info.ttl_period == 0);
    }
    if (!DialogObject.isUserDialog(peer) || peer == s.uid) return false;
    TLRPC.UserFull info = controller.getUserFull(peer);
    TLRPC.User user = controller.getUser(peer);
    LiveRestrictions known = restrictions.get(s.slot);
    if (known != null && !known.epoch.equals(s.epoch)) {
      restrictions.remove(s.slot);
      known = null;
    }
    // Before the chat is opened, Telegram may have neither UI object. Capture and
    // loading still require a matching ordinary user, full policy and TTL in eligible().
    if (info == null) {
      return (known == null || !known.peers.contains(peer))
          && (user == null || normalUser(s.uid, peer, user));
    }
    if (info.id == peer) {
      if (info.ttl_period != 0 || info.noforwards_my_enabled || info.noforwards_peer_enabled) {
        restrictions.computeIfAbsent(s.slot, slot -> new LiveRestrictions(s.epoch)).peers.add(peer);
      } else if (known != null) {
        known.peers.remove(peer);
      }
    }
    return normalPeer(s.uid, peer, user, info);
  }

  private static int start(State s, long peer, boolean post) {
    return peer > 0 ? s.since : post ? s.channels : s.groups;
  }

  static boolean matchesChat(TLRPC.Chat chat, TLRPC.Message m) {
    return chat != null && (m.peer_id instanceof TLRPC.TL_peerChannel) == ChatObject.isChannel(chat)
        && m.post == (ChatObject.isChannel(chat) && !chat.megagroup);
  }

  static long sender(long peer, TLRPC.Message m) {
    return peer > 0 || m.post ? peer : m.from_id.user_id;
  }

  private static Set<Long> changing(List<TLRPC.Update> changes, List<TLRPC.Message> protections) {
    Set<Long> changing = new HashSet<>();
    if (changes != null) for (TLRPC.Update update : changes) {
      if (update instanceof TL_update.TL_updatePeerHistoryTTL)
        changing.add(MessageObject.getPeerId(((TL_update.TL_updatePeerHistoryTTL) update).peer));
      if (update instanceof TL_update.TL_updateChannel)
        changing.add(-((TL_update.TL_updateChannel) update).channel_id);
      if (update instanceof TL_update.TL_updateChat)
        changing.add(-((TL_update.TL_updateChat) update).chat_id);
    }
    if (protections != null) for (TLRPC.Message m : protections) {
      changing.add(MessageObject.getPeerId(m.peer_id));
      if (m.from_id != null) changing.add(MessageObject.getPeerId(m.from_id));
    }
    return changing;
  }

  public static void beforeDeletion(int slot, ArrayList<Integer> ids, List<TLRPC.Update> changes,
      List<TLRPC.Message> protections) {
    if (!(ids instanceof RemoteIds) || ids.isEmpty()) return;
    State s = RecallSettings.active(slot);
    if (s == null || s.since == 0 && s.groups == 0 && s.channels == 0 && !mediaEnabled(s)) return;
    RemoteIds batch = (RemoteIds) ids;
    capture(s, batch, batch.dialog, null, changing(changes, protections));
  }

  public static void beforeEdits(int slot, long peer, List<TLRPC.Message> replacements,
      List<TLRPC.Update> changes, List<TLRPC.Message> protections) {
    State s = RecallSettings.active(slot);
    if (s == null || s.edits == 0 || replacements == null || peer == 0) return;
    Map<Integer, List<TLRPC.Message>> incoming = new LinkedHashMap<>();
    Set<Integer> rejected = new HashSet<>();
    for (TLRPC.Message m : replacements) {
      if (m == null) continue;
      if (!editable(s.uid, peer, s.edits, m) || m.edit_date <= 0) rejected.add(m.id);
      else incoming.computeIfAbsent(m.id, ignored -> new ArrayList<>()).add(m);
    }
    incoming.keySet().removeAll(rejected);
    if (incoming.isEmpty()) return;
    RemoteIds ids = new RemoteIds();
    ids.addAll(incoming.keySet());
    capture(s, ids, peer, incoming, changing(changes, protections));
  }

  private static String selection(State s, long peer, boolean edit, StringBuilder keys) {
    if (!edit && peer == 0 && s.groups == 0 && !mediaEnabled(s))
      return "SELECT mid,uid,data FROM messages_v2 WHERE mid IN(" + keys
          + ") AND is_channel=0 AND uid>0 AND uid<4611686018427387904 AND out=0"
          + " AND ttl=0 AND send_state=0 AND date>" + s.since;
    String scope;
    if (edit) scope = "uid=" + peer;
    else if (peer < 0) scope = "is_channel=" + (-peer) + " AND uid=" + peer;
    else scope = "is_channel=0 AND " + (s.since == 0 && !mediaEnabled(s) ? "uid<0" : "uid<>0 AND uid<4611686018427387904");
    return "SELECT mid,uid,data FROM messages_v2 WHERE mid IN(" + keys + ") AND " + scope
        + " AND out=0 AND ttl=0 AND send_state=0 AND date>" + (edit ? s.edits : 0);
  }

  // 同一进程内的快速判断。重启或缓存淘汰后由加密库核对最近旧版的回填时间。
  private static final class CaptionRestore {
    final int id, date;
    final long revision;

    CaptionRestore(int id, int date, long revision) {
      this.id = id;
      this.date = date;
      this.revision = revision;
    }
  }

  private static final Map<String, CaptionRestore> captionRestores = new LinkedHashMap<String, CaptionRestore>() {
    @Override protected boolean removeEldestEntry(Map.Entry<String, CaptionRestore> first) { return size() > 256; }
  };

  private static final class CaptionEvent {
    final int previous, date;
    final boolean restore, afterEmpty;

    CaptionEvent(int previous, int date, boolean restore, boolean afterEmpty) {
      this.previous = previous;
      this.date = date;
      this.restore = restore;
      this.afterEmpty = afterEmpty;
    }
  }

  private static void collectEdits(State s, long peer, TLRPC.Message old, List<TLRPC.Message> updates,
      long received, List<Row> pending, RemoteIds batch) {
    if (updates == null) return;
    // 先检查完整链，避免遇到禁项或倒序更新时已留下同一条消息的部分旧版。
    TLRPC.Message previous = old;
    for (TLRPC.Message next : updates) {
      if (!editable(s.uid, peer, s.edits, next) || next.id != old.id || next.date != old.date
          || RecallMedia.captionPhoto(old.media) != RecallMedia.captionPhoto(next.media)
          || next.post != old.post || next.edit_date < old.date || next.edit_date < previous.edit_date
          || sender(peer, next) != sender(peer, old)) return;
      previous = next;
    }
    String key = RecallMedia.captionPhoto(old.media) ? s.slot + "/" + peer + "/" + s.epoch + "/" + old.id : null;
    previous = old;
    for (TLRPC.Message next : updates) {
      boolean changed = !previous.message.equals(next.message);
      Row row = changed && !previous.message.isEmpty()
          ? new Row(peer, old.id, old.date, received, previous.message, sender(peer, old)) : null;
      if (key != null) synchronized (captionRestores) {
        if (s.editRevision() != RecallSettings.editRevision(s.slot)) return;
        CaptionRestore restored = captionRestores.remove(key);
        boolean sameEvent = restored != null && restored.revision == s.editRevision() && restored.date == previous.edit_date;
        if (row != null) {
          batch.captions.put(row, new CaptionEvent(previous.edit_date, next.edit_date, false, sameEvent));
        } else if (!next.message.isEmpty() && (changed || previous.edit_date > 0 && next.edit_date != previous.edit_date)) {
          // 与历史写入走同一串行队列，保持同批内清空、回填、再改的顺序。此行仅核对，不保存正文。
          row = new Row(peer, old.id, old.date, received, next.message, sender(peer, old));
          batch.captions.put(row, new CaptionEvent(changed ? 0 : previous.edit_date, next.edit_date, true, false));
        }
        if (changed && previous.message.isEmpty() || !changed && sameEvent)
          captionRestores.put(key, new CaptionRestore(old.id, next.edit_date, s.editRevision()));
      }
      if (row != null) pending.add(row);
      previous = next;
    }
  }

  private static int scope(Row row, boolean edit) {
    if (edit) return 3;
    if (row.kind > 0) return row.kind == RecallAttachment.PHOTO ? 4 : 5;
    return row.peer > 0 ? 0 : row.sender == row.peer ? 2 : 1;
  }

  private static void capture(State s, RemoteIds batch, long dialog, Map<Integer, List<TLRPC.Message>> incoming,
      Set<Long> changing) {
    final long received = System.currentTimeMillis();
    final boolean edit = incoming != null;
    final MessagesStorage db = MessagesStorage.getInstance(s.slot);
    final List<Integer> ids = new ArrayList<>(batch);
    db.getStorageQueue().postRunnable(() -> {
      if (s.live() == null) return;
      Map<Long, Boolean> allowed = new HashMap<>();
      List<Row> revisions = edit ? new ArrayList<>() : null;
      // A stalled file database must not add one full timeout per message to the storage queue.
      long lookupDeadline = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(150);
      boolean posted = false;
      try {
        for (int start = 0; start < ids.size(); start += 100) {
          StringBuilder keys = new StringBuilder();
          for (int i = start; i < Math.min(ids.size(), start + 100); ++i) {
            Integer id = ids.get(i);
            if (id == null || id <= 0) continue;
            if (keys.length() > 0) keys.append(',');
            keys.append(id.intValue());
          }
          if (keys.length() == 0) continue;
          SQLiteCursor cursor = db.getDatabase().queryFinalized(selection(s, dialog, edit, keys));
          try {
            while (cursor.next()) {
              final long peer = cursor.longValue(1);
              if (dialog != 0 && dialog != peer || changing.contains(peer)
                  || !allowed.computeIfAbsent(peer, p -> eligible(s, p, db))) continue;
              if (!visibleId(s, peer, cursor.intValue(0))) continue;
              NativeByteBuffer data = cursor.byteBufferValue(2);
              if (data == null) continue;
              try {
                TLRPC.Message m = TLRPC.Message.TLdeserialize(data, data.readInt32(true), true);
                if (m == null || m.id != cursor.intValue(0)) continue;
                int kind = !edit && mediaEnabled(s) ? RecallMedia.kind(s, peer, m) : 0;
                if (edit ? !editable(s.uid, peer, s.edits, m)
                    : kind == 0 && !plain(s.uid, peer, start(s, peer, m.post), m)) continue;
                if (peer < 0) {
                  if (!matchesChat(db.getChat(-peer), m)) continue;
                  if (!m.post) {
                    TLRPC.User user = db.getUser(m.from_id.user_id);
                    if (user == null || user.id != m.from_id.user_id || user.min || user.restricted
                        || UserObject.isDeleted(user) || UserObject.isUserSelf(user) || UserObject.isBot(user)
                        || UserObject.isReplyUser(user) || UserObject.isAnonymous(user)) continue;
                  }
                }
                if (edit) {
                  collectEdits(s, peer, m, incoming.get(m.id), received, revisions, batch);
                  continue;
                }
                if (batch.accepted.containsKey(m.id)) continue;
                Row row = new Row(peer, m.id, m.date, received,
                    kind == 0 ? m.message : mediaText(kind, m), sender(peer, m), kind);
                if (kind != 0) {
                  State latest = s.live();
                  if (!s.permits(latest, scope(row, false))) continue;
                  RecallMedia.Pending source = RecallMedia.pin(latest, row, m, lookupDeadline);
                  if (source != null) {
                    batch.media.put(m.id, source);
                    if (source.deferred()) batch.waiting.put(source.file, source);
                  }
                }
                batch.accepted.put(m.id, row);
              } finally {
                data.reuse();
              }
            }
          } finally {
            cursor.dispose();
          }
        }
        if ((edit ? revisions.isEmpty() : batch.accepted.isEmpty()) || s.live() == null) return;
        AndroidUtilities.runOnUIThread(() -> persist(s, batch, revisions));
        posted = true;
      } catch (Exception failure) {
        RecallSettings.failure(s);
      } finally {
        if (!posted) batch.releaseMedia();
      }
    });
  }

  private static void persist(State s, RemoteIds batch, List<Row> revisions) {
    boolean queued = false;
    try {
      State now = s.live();
      if (now == null) return;
      boolean edit = revisions != null;
      Collection<Row> rows = edit ? revisions : batch.accepted.values();
      rows.removeIf(r -> !s.permits(now, scope(r, edit)) || !allowedNow(s, r.peer) || !visibleId(s, r.peer, r.id));
      if (rows.isEmpty()) return;
      if (!edit) batch.state = s;
      List<Row> pending = new ArrayList<>(rows);
      RecallSettings.IO.execute(() -> writeRows(s, batch, pending, edit));
      queued = true;
    } catch (RuntimeException failure) {
      RecallSettings.failure(s);
    } finally {
      if (!queued) batch.releaseMedia();
    }
  }

  private static void writeRows(State s, RemoteIds batch, List<Row> pending, boolean edit) {
    try {
      RecallVault vault = s.files();
      boolean writeFailed = false;
      Set<Integer> saved = new HashSet<>();
      for (int i = 0; i < pending.size(); ++i) {
        State latest = s.live();
        if (latest == null) break;
        if (!edit && i % RecallMedia.BATCH_SIZE == 0 && !batch.media.isEmpty()) {
          // 文件线程逐批取得句柄。预取失败不会阻塞；轮到该行时仍有一个保留名额。
          for (int j = i; j < Math.min(i + RecallMedia.BATCH_SIZE, pending.size()); ++j) {
            Row next = pending.get(j);
            RecallMedia.Pending source = batch.media.get(next.id);
            if (source != null && source.deferred() && s.permits(latest, scope(next, false))
                && visibleId(s, next.peer, next.id)) source.prepare(false);
          }
        }
        Row row = pending.get(i);
        if (!s.permits(latest, scope(row, edit)) || !visibleId(s, row.peer, row.id)) {
          RecallMedia.Pending skipped = batch.media.remove(row.id);
          if (skipped != null) skipped.close();
          continue;
        }
        try {
          if (edit) {
            CaptionEvent event = batch.captions.get(row);
            if (event == null) vault.appendEdit(row);
            else {
              String cycle = s.edits + "/" + s.editCycle;
              if (event.restore) {
                vault.restoreCaption(row, event.previous, event.date, cycle);
                continue;
              }
              vault.appendEdit(row, event.afterEmpty, event.previous, event.date, cycle);
            }
            saved.add(row.id);
          } else if (row.kind == 0) vault.put(row);
          else try (RecallMedia.Pending source = batch.media.remove(row.id)) {
            saveMedia(latest, vault, row, source);
          }
        } catch (java.io.IOException | RuntimeException unavailable) {
          // 单条写入失败后继续处理同批副本，原消息删除后无法再从缓存补回。
          writeFailed = true;
        }
      }
      // 主界面可能早于落盘完成绑定，写完后逐条更新同一会话，含同秒多次编辑。
      if (!saved.isEmpty()) AndroidUtilities.runOnUIThread(() -> {
        if (!s.permits(s.live(), 3)) return;
        for (Listener listener : new ArrayList<>(pages)) {
          if (listener != null) for (int id : saved) listener.editsSaved(s.slot, pending.get(0).peer, id);
        }
      });
      if (writeFailed) RecallSettings.failure(s);
      else if (vault.hasUnreadableEdits()) AndroidUtilities.runOnUIThread(() -> warnUnreadableEdits(s, true));
    } catch (Exception failure) {
      RecallSettings.failure(s);
    } finally {
      batch.releaseMedia();
    }
  }

  private static boolean mediaEnabled(State s) {
    return s.photos > 0 || s.filesSince > 0;
  }

  // 照片说明随副本一起加密保存。来源文字已限 4096 字符。
  private static String mediaText(int kind, TLRPC.Message m) {
    String label = RecallMedia.label(kind);
    return kind == RecallAttachment.PHOTO && m.message != null && !m.message.isEmpty()
        ? label + "\n" + m.message : label;
  }

  private static String originalName(TLRPC.Document document) {
    if (document == null) return "";
    if (document.file_name != null && !document.file_name.isEmpty()) return document.file_name;
    for (TLRPC.DocumentAttribute attr : document.attributes) {
      if (attr instanceof TLRPC.TL_documentAttributeFilename) return attr.file_name;
    }
    return "";
  }

  // 仅串行文件队列限时等待。存储线程和主线程各查自己的数据，不把写入重新排到清除操作后面。
  // 队列超时或应用锁定不等于会话禁止保存，两者必须分开。
  private static final int DENIED = 0, ALLOWED = 1, UNKNOWN = 2;

  private static int refused(State s) {
    return RecallSettings.locked(s.slot) && s.sameVault(RecallSettings.status(s.slot)) ? UNKNOWN : DENIED;
  }

  private static int review(State s, Row row) {
    if (!s.permits(s.live(), scope(row, false)) || !visibleId(s, row.peer, row.id)) return refused(s);
    java.util.concurrent.FutureTask<Boolean> storage = new java.util.concurrent.FutureTask<>(
        () -> s.live() != null && eligible(s, row.peer, MessagesStorage.getInstance(s.slot)));
    java.util.concurrent.FutureTask<Boolean> ui = new java.util.concurrent.FutureTask<>(
        () -> s.live() != null && allowedNow(s, row.peer));
    try {
      if (!MessagesStorage.getInstance(s.slot).getStorageQueue().postRunnable(storage)) return UNKNOWN;
      if (!storage.get(3, java.util.concurrent.TimeUnit.SECONDS)) return refused(s);
      AndroidUtilities.runOnUIThread(ui);
      return ui.get(3, java.util.concurrent.TimeUnit.SECONDS)
          && s.permits(s.live(), scope(row, false)) && visibleId(s, row.peer, row.id) ? ALLOWED : refused(s);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return UNKNOWN;
    } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | RuntimeException failure) {
      return UNKNOWN;
    } finally {
      storage.cancel(false);
      ui.cancel(false);
    }
  }

  // Keep incomplete cache reads out of the timeline. All writes use the same serial
  // queue as erase and logout. Redelivery must not replace or remove an older copy.
  private static void saveMedia(State s, RecallVault vault, Row row, RecallMedia.Pending source)
      throws java.io.IOException {
    if (vault.isPending(row.peer, row.id) || vault.get(row.peer, row.id) != null) return;
    if (source == null) {
      RecallSettings.mediaMiss(s);
      return;
    }
    RecallAttachment attachment = new RecallAttachment(ApplicationLoader.applicationContext, s.epoch, s.owner);
    boolean existed = attachment.contains(row.peer, row.id);
    int verdict = review(s, row);
    if (verdict != ALLOWED) {
      if (verdict == UNKNOWN) RecallSettings.failure(s);
      return;
    }
    Row marker = row.kind == RecallAttachment.FILE
        ? new Row(row.peer, row.id, row.date, row.received, row.text, row.sender, row.kind,
            originalName(source.message.media.document))
        : row;
    boolean written = false;
    try {
      // 先留凭据再写附件。此后任何中断都能分清哪些文件属于本次写入。
      vault.begin(marker, System.currentTimeMillis(), s.starts()[scope(row, false)], existed);
      written = RecallMedia.save(s, row, source);
      if (!written && s.permits(s.live(), scope(row, false)) && visibleId(s, row.peer, row.id))
        RecallSettings.mediaMiss(s);
    } finally {
      if (!written) {
        if (!existed) vault.rollbackMedia(marker, true);
        vault.settle(row.peer, row.id);
      }
    }
    if (!written) return;
    boolean settled = false;
    try {
      settled = publish(s, vault, marker, existed);
    } finally {
      if (!settled && vault.isPending(row.peer, row.id)) retryLater(s);
    }
  }

  // 写正式记录前后各复核一次。凭据清除之前，聊天页和预览都读不到这份副本。
  private static boolean publish(State s, RecallVault vault, Row row, boolean existed) throws java.io.IOException {
    Exception trouble = null;
    int verdict = review(s, row);
    if (verdict == ALLOWED) {
      try {
        vault.put(row);
        if (!vault.holds(row))
          throw new java.io.IOException(UiText.pick("本机附件记录写入失败", "Cannot save the attachment record"));
      } catch (java.io.IOException | RuntimeException failure) {
        // 提交后的回读可能暂时出错。再读一次，确实没有落盘才回滚。
        trouble = failure;
      }
      verdict = trouble != null && !vault.holds(row) ? DENIED : review(s, row);
    }
    if (verdict == UNKNOWN) return false;
    if (verdict == DENIED) vault.rollbackMedia(row, !existed);
    vault.settle(row.peer, row.id);
    if (verdict == ALLOWED) AndroidUtilities.runOnUIThread(() -> {
      if (s.permits(s.live(), scope(row, false)) && allowedNow(s, row.peer) && visibleId(s, row.peer, row.id))
        invalidate(s.slot, row.peer, Collections.singleton(row.id));
    });
    if (trouble != null) RecallSettings.failure(s);
    return true;
  }

  // 以下状态只在串行文件队列使用。每个本机库最多一个定时器。
  private static final long PENDING_LIFE = java.util.concurrent.TimeUnit.HOURS.toMillis(24);
  private static final Map<String, Integer> retries = new HashMap<>();
  private static final Set<String> timers = new HashSet<>(), warned = new HashSet<>();

  private static void retryLater(State s) {
    if (!timers.add(s.epoch)) return;
    int count = retries.merge(s.epoch, 1, Integer::sum);
    AndroidUtilities.runOnUIThread(() -> RecallSettings.IO.execute(() -> {
      timers.remove(s.epoch);
      resumePending(RecallSettings.status(s.slot), System.currentTimeMillis());
    }), 5000L << Math.min(count - 1, 9));
  }

  /** 启动清理之后、登录完成、解锁和回到前台时调用。没有待复核凭据时只列一次目录。 */
  static void resumeAll() {
    for (int slot = 0; slot < UserConfig.MAX_ACCOUNT_COUNT; ++slot) {
      State s = RecallSettings.status(slot);
      if (s != null && s.epoch != null)
        RecallSettings.IO.execute(() -> resumePending(s, System.currentTimeMillis()));
    }
  }

  static void resumePending(State s, long now) {
    if (s == null || !s.sameVault(RecallSettings.status(s.slot)) || RecallSettings.locked(s.slot)) return;
    boolean waiting = false;
    try {
      RecallVault vault = s.files();
      RecallAttachment attachments = new RecallAttachment(ApplicationLoader.applicationContext, s.epoch, s.owner);
      for (String name : vault.pendingNames()) {
        RecallVault.Pending item;
        try {
          item = vault.pending(name);
        } catch (java.io.IOException | RuntimeException unreadable) {
          // 无法确认归属的凭据继续隐藏原内容，不盲删，也不反复提示。
          if (warned.add(name)) RecallSettings.failure(s);
          continue;
        }
        if (item == null) continue;
        Row row = item.row;
        try {
          // 过期、开关重新开过或附件没写成，都按本次失败收回。
          if (now - item.started > PENDING_LIFE || s.starts()[scope(row, false)] != item.since
              || !attachments.contains(row.peer, row.id)) {
            vault.rollbackMedia(row, !item.existed);
            vault.settle(row.peer, row.id);
            continue;
          }
          byte[] bytes = attachments.get(row.peer, row.id, row.kind);
          if (bytes == null) throw new java.io.IOException();
          Arrays.fill(bytes, (byte) 0);
          if (publish(s, vault, row, item.existed)) continue;
          waiting = true;
          // 队列仍然拥堵或刚被锁定。其余凭据留到下次，避免逐条等待。
          break;
        } catch (java.io.IOException | RuntimeException unavailable) {
          waiting = true;
          if (warned.add(name)) RecallSettings.failure(s);
        }
      }
    } catch (java.io.IOException | RuntimeException unavailable) {
      if (warned.add(s.epoch)) RecallSettings.failure(s);
    }
    if (waiting) retryLater(s);
    else retries.remove(s.epoch);
  }

  public static Row live(int slot, long peer, ArrayList<Integer> ids, MessageObject item) {
    if (!(ids instanceof RemoteIds) || item == null || item.scheduled || item.isRestrictedMessage
        || item.mgVaultText != null || item.getDialogId() != peer) return null;
    RemoteIds batch = (RemoteIds) ids;
    State s = batch.state;
    if (s == null || slot != s.slot || !allowedNow(s, peer) || !visibleId(s, peer, item.getId())
        || !plain(s.uid, peer, start(s, peer, item.messageOwner != null && item.messageOwner.post), item.messageOwner))
      return null;
    Row row = batch.accepted.get(item.getId());
    return row != null && row.kind == 0 && s.permits(s.live(), scope(row, false)) && row.peer == peer && row.sender == sender(peer, item.messageOwner) && row.text.equals(item.messageOwner.message) ? row : null;
  }

  public static boolean enabled(int slot) { return RecallSettings.active(slot) != null; }

  private static boolean enabledFor(State s, long peer) {
    if (DialogObject.isUserDialog(peer)) return s.since > 0 || mediaEnabled(s);
    if (!DialogObject.isChatDialog(peer)) return false;
    TLRPC.Chat chat = MessagesController.getInstance(s.slot).getChat(-peer);
    return normalChat(peer, chat) && (mediaEnabled(s) || start(s, peer, ChatObject.isChannel(chat) && !chat.megagroup) > 0);
  }

  public static boolean available(int slot, long peer) {
    State s = RecallSettings.active(slot);
    return s != null && enabledFor(s, peer) && allowedNow(s, peer);
  }

  public static boolean editsEnabled(int slot) {
    State s = RecallSettings.active(slot);
    return s != null && s.edits > 0;
  }

  public static boolean editCandidate(int slot, long peer, MessageObject item) {
    State s = RecallSettings.active(slot);
    return s != null && s.edits > 0 && item != null && !item.scheduled && !item.isRestrictedMessage
        && item.mgVaultText == null && item.getDialogId() == peer && item.messageOwner != null
        && item.messageOwner.edit_date > 0 && editable(s.uid, peer, 1, item.messageOwner)
        && allowedNow(s, peer) && visibleId(s, peer, item.getId());
  }

  // 仅在主线程使用。列表滚动产生的读取提示不能盖住写入时首次发现的损坏。
  private static final Map<Integer, EditWarnings> editWarnings = new HashMap<>();
  private static final class EditWarnings {
    final State state;
    long nextRead, nextWrite;
    EditWarnings(State state) { this.state = state; }
  }

  private static void warnUnreadableEdits(State s, boolean writing) {
    if (s.slot != UserConfig.selectedAccount || !s.permits(s.live(), 3)) return;
    EditWarnings warnings = editWarnings.get(s.slot);
    if (warnings == null || !warnings.state.sameVault(s) || !warnings.state.permits(s, 3)) {
      warnings = new EditWarnings(s);
      editWarnings.put(s.slot, warnings);
    }
    long now = SystemClock.elapsedRealtime();
    if (now < (writing ? warnings.nextWrite : warnings.nextRead)) return;
    if (writing) warnings.nextWrite = now + 30000;
    else warnings.nextRead = now + 30000;
    Toast.makeText(ApplicationLoader.applicationContext, UiText.pick("有些编辑记录暂时无法读取，原文件已保留。", "Some edits cannot be read right now. The original files have been kept."), Toast.LENGTH_SHORT).show();
  }

  public static void history(int slot, long peer, int id, Loaded done) {
    State s = RecallSettings.active(slot);
    if (s == null || s.edits == 0 || id <= 0 || !allowedNow(s, peer) || !visibleId(s, peer, id)) {
      done.unavailable();
      return;
    }
    MessagesStorage db = MessagesStorage.getInstance(slot);
    db.getStorageQueue().postRunnable(() -> {
      try {
        if (done.cancelled() || !s.permits(s.live(), 3) || !eligible(s, peer, db) || !visibleId(s, peer, id)) {
          done.unavailable();
          return;
        }
        RecallSettings.IO.execute(() -> {
          if (done.cancelled() || !s.permits(s.live(), 3)) {
            done.unavailable();
            return;
          }
          try {
            RecallVault vault = s.files();
            List<Row> rows = vault.edits(peer, id);
            AndroidUtilities.runOnUIThread(() -> {
              if (done.cancelled() || !s.permits(s.live(), 3) || !allowedNow(s, peer) || !visibleId(s, peer, id)) {
                done.unavailable();
                return;
              }
              if (vault.hasUnreadableEdits()) {
                warnUnreadableEdits(s, false);
                if (rows.isEmpty()) {
                  done.unreadable();
                  return;
                }
              }
              if (!done.show(rows)) done.unavailable();
            });
          } catch (Exception unavailable) {
            done.unavailable();
            RecallSettings.failure(s);
          }
        });
      } catch (RuntimeException unavailable) {
        done.unavailable();
        RecallSettings.failure(s);
      }
    });
  }

  public interface Loaded {
    boolean show(List<Row> rows);
    default boolean cancelled() { return false; }
    // 已通过权限检查，但本机的编辑记录都无法解码。
    default void unreadable() { unavailable(); }
    // 任意队列都可能终止一次读取。不能把暂时失败当成已确认无旧版。
    default void unavailable() {}
  }

  public static void load(int slot, long peer, int first, int last, Set<Integer> present, Loaded done) {
    State s = RecallSettings.active(slot);
    if (s == null || s.uid == peer || !enabledFor(s, peer)) return;
    MessagesStorage db = MessagesStorage.getInstance(slot);
    db.getStorageQueue().postRunnable(() -> {
      try {
        if (s.live() == null || !eligible(s, peer, db)) return;
        AndroidUtilities.runOnUIThread(() -> {
          if (s.live() == null || !allowedNow(s, peer)) return;
          RecallSettings.IO.execute(() -> {
            if (s.live() == null) return;
            try {
              List<Integer> ids = new ArrayList<>(s.files().ids(peer));
              ids.removeIf(id -> id < first || id > last || present.contains(id) || !visibleId(s, peer, id));
              if (!ids.isEmpty()) page(s, peer, ids.iterator(), done);
            } catch (Exception unavailable) {
              RecallSettings.failure(s);
            }
          });
        });
      } catch (RuntimeException unavailable) {
        RecallSettings.failure(s);
      }
    });
  }

  // A slow Keystore must not hold the UI thread. Yield between pages so clear and logout can run.
  private static void page(State s, long peer, Iterator<Integer> it, Loaded done) {
    if (s.live() == null) return;
    List<Row> rows = new ArrayList<>(24);
    RecallVault vault = s.files();
    for (int i = 0; i < 24 && it.hasNext(); i++) {
      try {
        Row r = vault.get(peer, it.next());
        if (r == null) continue;
        if (r.kind == 0) {
          if (start(s, peer, r.sender == peer) > 0) rows.add(r);
        } else if ((r.kind == RecallAttachment.PHOTO ? s.photos : s.filesSince) > 0
            && new RecallAttachment(ApplicationLoader.applicationContext, s.epoch, s.owner).contains(peer, r.id)) {
          rows.add(r);
        }
      } catch (Exception unavailable) {
        RecallSettings.failure(s);
      }
    }
    AndroidUtilities.runOnUIThread(() -> {
      State now = s.live();
      if (now == null || !allowedNow(s, peer)) return;
      rows.removeIf(row -> !s.permits(now, scope(row, false)) || !visibleId(s, peer, row.id));
      if ((rows.isEmpty() || done.show(rows)) && it.hasNext())
        RecallSettings.IO.execute(() -> page(s, peer, it, done));
    });
  }

  public static void remove(int slot, long peer, Collection<Integer> ids) {
    remove(RecallSettings.status(slot), peer, ids == null ? null : new HashSet<>(ids), 0, 0);
  }

  public static void removeRange(int slot, long peer, int first, int last) {
    if (first >= 0 && last >= first && last > 0)
      remove(RecallSettings.status(slot), peer, null, first, last);
  }

  // One immutable binding for the entire request, including its continuation pages.
  public static final class RangeRemoval implements Runnable {
    private final State state;
    private final int slot, first, last;
    private final long uid, peer;
    private final boolean test;

    public RangeRemoval(int slot, long peer, int first, int last) {
      this.slot = slot;
      this.peer = peer;
      this.first = first;
      this.last = last;
      uid = UserConfig.getInstance(slot).getClientUserId();
      test = ConnectionsManager.getInstance(slot).isTestBackend();
      state = RecallSettings.status(slot);
    }

    public boolean sameAccount() {
      return uid > 0 && UserConfig.getInstance(slot).getClientUserId() == uid
          && ConnectionsManager.getInstance(slot).isTestBackend() == test;
    }

    @Override public void run() {
      if (first >= 0 && last >= first && last > 0 && sameAccount() && state != null
          && state.uid == uid && state.sameVault(RecallSettings.status(slot)))
        remove(state, peer, null, first, last);
    }
  }

  private static void remove(State s, long peer, Set<Integer> ids, int first, int last) {
    if (!DialogObject.isUserDialog(peer) && !DialogObject.isChatDialog(peer)) return;
    if (s == null || s.epoch == null || peer == s.uid) return;
    int slot = s.slot;
    // Same storage -> UI -> file queue order as writes. An earlier lookup cannot resurrect a cleared row.
    MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(() ->
        AndroidUtilities.runOnUIThread(() -> RecallSettings.IO.execute(() -> {
          try {
            RecallVault vault = s.files();
            Set<Integer> removed = ids;
            if (ids == null && last != 0) {
              removed = new HashSet<>();
              boolean unreadable = false;
              for (int id : vault.ids(peer)) {
                Row row;
                try {
                  row = vault.forDate(peer, id);
                } catch (Exception unavailable) {
                  // 与分页读取一致。无法确认日期的副本保留并提示，不阻断其他记录。
                  unreadable = true;
                  continue;
                }
                if (row != null && row.date >= first && row.date <= last) removed.add(id);
              }
              if (unreadable) RecallSettings.failure(s);
            }
            if (!s.sameVault(RecallSettings.status(slot))) return;
            Collection<Integer> targets = removed == null ? vault.ids(peer) : removed;
            // 先让已排队的预览失效。页面重新加载也经过同一文件队列，排在本批删除之后。
            final Set<Integer> clearing = removed;
            AndroidUtilities.runOnUIThread(() -> {
              State now = RecallSettings.status(slot);
              if (now != null && s.epoch.equals(now.epoch)) invalidate(slot, peer, clearing);
            });
            boolean failed = false;
            for (Integer id : targets) {
              if (id == null || id <= 0) continue;
              try {
                vault.remove(peer, id);
              } catch (java.io.IOException | RuntimeException unavailable) {
                failed = true;
              }
            }
            if (failed) RecallSettings.failure(s);
          } catch (Exception failure) {
            RecallSettings.failure(s);
          }
        })));
  }

  private PrivateRecalls() {}
}
