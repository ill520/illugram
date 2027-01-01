// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.mobile;

import static org.fluxgram.mobile.Wire.*;

import java.util.*;
import java.util.function.Consumer;
import org.fluxgram.core.Desk;
import org.json.*;

/**
 * Small read-only TDLib proof. Single owner, one recent page of main-list dialogs. A main-list
 * snapshot is independent from permissions and local files. The proof does not implement sponsored
 * channel surfaces, secret chats, media fetching, or a send transport.
 */
final class Reader {
  static final int LIMIT = 40, HISTORY = 32;

  interface Sink {
    void chats(List<Desk.Chat> page, String status);

    void history(List<Conversation.Row> rows, String status);

    void invalidated();
  }

  private final Wire wire;
  private final Sink sink;
  private final long owner;
  private final String label;
  private final Map<Long, Desk.Chat> visible = new HashMap<>();
  private final Set<Long> order = new LinkedHashSet<>();
  private final Set<Long> pending = new HashSet<>(), removed = new HashSet<>();
  private final Map<String, JSONObject> scopes = new HashMap<>();
  private final Map<String, List<Consumer<JSONObject>>> waiting = new HashMap<>();
  private final TreeMap<Long, Conversation.Row> rows = new TreeMap<>();
  private long dialog, generation, page;
  private boolean closed, listing, historyDirty;
  private String status = "读取中…";

  Reader(Wire wire, Sink sink, long owner, String name) {
    if (owner <= 0) throw new IllegalArgumentException("No active Telegram identity");
    this.wire = wire;
    this.sink = sink;
    this.owner = owner;
    label = name.isEmpty() ? "当前账号" : name;
  }

  private void publish() {
    if (closed) return;
    List<Desk.Chat> ordered = new ArrayList<>();
    for (long id : order) if (visible.containsKey(id)) ordered.add(visible.get(id));
    sink.chats(ordered, status);
  }

  private int lost;

  void load(boolean askForPage) {
    if (closed) return;
    long run = ++generation;
    listing = true;
    pending.clear();
    removed.clear();
    scopes.clear();
    waiting.clear();
    status = "加载中…";
    publish();
    if (askForPage) {
      wire.send(
          obj("loadChats", "chat_list", obj("chatListMain"), "limit", LIMIT),
          r -> {
            if (!closed && run == generation) list(run);
          });
    } else list(run);
  }

  private void list(long run) {
    wire.send(
        obj("getChats", "chat_list", obj("chatListMain"), "limit", LIMIT),
        data -> {
          if (closed || run != generation) return;
          listing = false;
          JSONArray ids = data.optJSONArray("chat_ids");
          if (!"chats".equals(type(data)) || ids == null) {
            status = "聊天列表暂不可用";
            clear();
            publish();
            return;
          }
          order.clear();
          for (int i = 0; i < Math.min(ids.length(), LIMIT); i++) {
            long id = ids.optLong(i, 0);
            if (id != 0 && !removed.contains(id)) order.add(id);
          }
          removed.clear();
          boolean changed = visible.keySet().retainAll(order);
          if (dialog != 0 && !order.contains(dialog)) invalidate();
          pending.addAll(order);
          lost = 0;
          if (pending.isEmpty()) {
            status = "还没有已加载的聊天";
            publish();
          } else if (changed) publish();
          for (long id : order) {
            wire.send(
                obj("getChat", "chat_id", id),
                chat -> {
                  if (!active(run, id)) return;
                  if (!"chat".equals(type(chat)) || chat.optLong("id") != id) {
                    done(id, null, true);
                    return;
                  }
                  JSONObject kind = chat.optJSONObject("type"), lookup;
                  switch (type(kind)) {
                    case "chatTypePrivate":
                      lookup = obj("getUser", "user_id", kind.optLong("user_id"));
                      break;
                    case "chatTypeBasicGroup":
                      lookup =
                          obj("getBasicGroup", "basic_group_id", kind.optLong("basic_group_id"));
                      break;
                    case "chatTypeSupergroup":
                      if (kind.optBoolean("is_channel", true)) {
                        done(id, null, false);
                        return;
                      }
                      lookup = obj("getSupergroup", "supergroup_id", kind.optLong("supergroup_id"));
                      break;
                    default:
                      done(id, null, false);
                      return;
                  }
                  if (chat.optBoolean("has_protected_content", true)
                      || chat.optInt("message_auto_delete_time", -1) != 0) {
                    done(id, null, false);
                    return;
                  }
                  wire.send(
                      lookup,
                      peer -> {
                        if (!active(run, id)) return;
                        if (!TdContent.allowedPeer(peer)) {
                          done(id, null, "error".equals(type(peer)));
                          return;
                        }
                        withScope(
                            chat,
                            scope -> {
                              if (!active(run, id)) return;
                              try {
                                chat.put("_peer", peer);
                                chat.put("_scope", scope);
                                done(id, TdContent.chat(chat, owner, 0, label), false);
                              } catch (JSONException ignored) {
                                done(id, null, true);
                              }
                            });
                      });
                });
          }
        });
  }

  private boolean active(long run, long id) {
    return !closed && run == generation && pending.contains(id);
  }

  // A single scope lookup per kind per page. A live update supersedes an outstanding lookup.
  private void withScope(JSONObject chat, Consumer<JSONObject> callback) {
    JSONObject settings = chat.optJSONObject("notification_settings");
    if (settings == null || !settings.optBoolean("use_default_mute_for")) {
      callback.accept(null);
      return;
    }
    String scope =
        "chatTypePrivate".equals(type(chat.optJSONObject("type")))
            ? "notificationSettingsScopePrivateChats"
            : "notificationSettingsScopeGroupChats";
    if (scopes.containsKey(scope)) {
      callback.accept(scopes.get(scope));
      return;
    }
    List<Consumer<JSONObject>> calls = waiting.computeIfAbsent(scope, k -> new ArrayList<>());
    calls.add(callback);
    if (calls.size() == 1) {
      wire.send(
          obj("getScopeNotificationSettings", "scope", obj(scope)),
          result -> {
            if (waiting.get(scope) == calls) receiveScope(scope, result);
          });
    }
  }

  private void receiveScope(String scope, JSONObject settings) {
    JSONObject value = "scopeNotificationSettings".equals(type(settings)) ? settings : null;
    scopes.put(scope, value);
    List<Consumer<JSONObject>> calls = waiting.remove(scope);
    if (calls != null) for (Consumer<JSONObject> callback : calls) callback.accept(value);
  }

  private void done(long id, Desk.Chat chat, boolean failed) {
    if (!pending.remove(id)) return;
    if (failed) lost++;
    boolean dropped = false;
    if (chat == null || !chat.available) {
      dropped = visible.remove(id) != null;
      if (id == dialog) invalidate();
    } else {
      Desk.Chat previous = visible.put(id, chat);
      if (id == dialog && previous != null && !chat.title.equals(previous.title)) invalidate();
      if (id == dialog && historyDirty) latest();
    }
    if (pending.isEmpty() || dropped) publishSnapshot();
  }

  private void publishSnapshot() {
    if (!listing && pending.isEmpty()) {
      status = "可查看 " + visible.size() + " 个聊天" + (lost > 0 ? " · 未加载 " + lost : "");
    }
    publish();
  }

  boolean accepts(Desk.Chat c) {
    if (closed || c == null || c.owner != owner || c.slot != 0 || !c.available) return false;
    Desk.Chat active = visible.get(c.dialog);
    return active != null && c.title.equals(active.title);
  }

  boolean open(Desk.Chat c) {
    if (!accepts(c)) return false;
    leave();
    dialog = c.dialog;
    wire.send(obj("openChat", "chat_id", dialog), null);
    latest();
    return true;
  }

  void latest() {
    if (closed || dialog == 0) return;
    historyDirty = false;
    final long run = ++page;
    final long id = dialog;
    wire.send(
        obj(
            "getChatHistory",
            "chat_id",
            id,
            "from_message_id",
            0,
            "offset",
            0,
            "limit",
            HISTORY,
            "only_local",
            false),
        result -> {
          if (closed || run != page || id != dialog || !visible.containsKey(id)) return;
          JSONArray items = result.optJSONArray("messages");
          rows.clear();
          if (!"messages".equals(type(result)) || items == null) {
            sink.history(Collections.emptyList(), "暂时无法加载消息");
            return;
          }
          for (int i = 0; i < Math.min(HISTORY, items.length()); i++) {
            JSONObject message = items.optJSONObject(i);
            Conversation.Row row = TdContent.row(message, id, "");
            if (row != null) rows.put(row.id, row);
          }
          sink.history(new ArrayList<>(rows.values()), rows.isEmpty() ? "没有可显示的普通消息" : "");
        });
  }

  void viewed(long[] ids) {
    if (closed || dialog == 0 || ids == null || !visible.containsKey(dialog)) return;
    JSONArray accepted = new JSONArray();
    Set<Long> unique = new HashSet<>();
    for (long id : ids) {
      Conversation.Row r = rows.get(id);
      if (r != null && !r.outgoing && unique.add(id)) accepted.put(id);
    }
    if (accepted.length() > 0)
      wire.send(
          obj(
              "viewMessages",
              "chat_id",
              dialog,
              "message_ids",
              accepted,
              "source",
              obj("messageSourceChatHistory"),
              "force_read",
              true),
          null);
  }

  // Revoke this ID, including any unfinished lookup. Other IDs in the same page remain valid.
  private boolean revoke(long id) {
    if (id == 0) return false;
    if (listing) removed.add(id);
    return discardSnapshot(id);
  }

  private boolean discardSnapshot(long id) {
    if (id == 0) return false;
    if (pending.contains(id)) done(id, null, false);
    else if (visible.remove(id) != null) {
      if (dialog == id) invalidate();
      publishSnapshot();
    }
    return order.contains(id);
  }

  private boolean peerChanged(JSONObject peer, long id) {
    if (!TdContent.allowedPeer(peer) || peer.optBoolean("is_channel")) return revoke(id);
    return order.contains(id);
  }

  private static boolean mainPosition(JSONObject position) {
    return position != null && "chatListMain".equals(type(position.optJSONObject("list")));
  }

  private static boolean stillInMain(JSONArray positions) {
    if (positions == null) return true;
    for (int i = 0; i < positions.length(); i++) {
      JSONObject p = positions.optJSONObject(i);
      if (mainPosition(p) && p.optLong("order") != 0) return true;
    }
    return false;
  }

  /** Return true to request a coalesced refresh from the activity. */
  boolean update(JSONObject change) {
    if (closed || change == null) return false;
    long id = change.optLong("chat_id");
    switch (type(change)) {
      case "updateDeleteMessages":
      case "updateMessageContent":
      case "updateChatTitle":
        // Invalidate stale content, but a pending ID-only list can still request fresh
        // metadata. An actual removal or protection event remains in the exclusion set.
        return discardSnapshot(id);
      case "updateChatHasProtectedContent":
        return change.optBoolean("has_protected_content", true) ? revoke(id) : order.contains(id);
      case "updateChatMessageAutoDeleteTime":
        return change.optInt("message_auto_delete_time", -1) != 0 ? revoke(id) : order.contains(id);
      case "updateChatRemovedFromList":
        return "chatListMain".equals(type(change.optJSONObject("chat_list"))) && revoke(id);
      case "updateChatPosition":
        JSONObject p = change.optJSONObject("position");
        if (!mainPosition(p)) return false;
        return p.optLong("order") != 0 || revoke(id);
      case "updateBasicGroup":
        JSONObject group = change.optJSONObject("basic_group");
        return group != null && peerChanged(group, -group.optLong("id"));
      case "updateSupergroup":
        JSONObject channel = change.optJSONObject("supergroup");
        return channel != null && peerChanged(channel, -1000000000000L - channel.optLong("id"));
      case "updateUser":
        JSONObject user = change.optJSONObject("user");
        return user != null && peerChanged(user, user.optLong("id"));
      case "updateScopeNotificationSettings":
        String scope = type(change.optJSONObject("scope"));
        if (!"notificationSettingsScopePrivateChats".equals(scope)
            && !"notificationSettingsScopeGroupChats".equals(scope)) return false;
        receiveScope(scope, change.optJSONObject("notification_settings"));
        return true;
      case "updateNewMessage":
        JSONObject m = change.optJSONObject("message");
        if (dialog != 0 && m != null && m.optLong("chat_id") == dialog) historyDirty = true;
        return true;
      case "updateChatDraftMessage":
      case "updateChatLastMessage":
        if (!stillInMain(change.optJSONArray("positions"))) return revoke(id);
        if (dialog == id && "updateChatLastMessage".equals(type(change))) historyDirty = true;
        return true;
      case "updateMessageMentionRead":
      case "updateChatReadInbox":
      case "updateChatNotificationSettings":
      case "updateChatUnreadMentionCount":
        return order.contains(id);
      case "updateChatAddedToList":
        return "chatListMain".equals(type(change.optJSONObject("chat_list")));
      case "updateNewChat":
        return true;
      default:
        return false;
    }
  }

  void leave() {
    page++;
    historyDirty = false;
    rows.clear();
    long old = dialog;
    dialog = 0;
    if (old != 0) wire.send(obj("closeChat", "chat_id", old), null);
  }

  private void invalidate() {
    leave();
    sink.invalidated();
  }

  private void clear() {
    if (dialog != 0) invalidate();
    order.clear();
    pending.clear();
    removed.clear();
    scopes.clear();
    waiting.clear();
    visible.clear();
  }

  void dispose() {
    closed = true;
    generation++;
    leave();
    clear();
  }
}
