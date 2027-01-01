// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.mobile;

import static org.fluxgram.mobile.Wire.*;
import static org.junit.Assert.*;

import java.util.*;
import java.util.function.Consumer;
import org.fluxgram.core.Desk;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public class ReaderRefreshTest implements Wire, Reader.Sink {
  private static final String PRIVATE = "notificationSettingsScopePrivateChats";
  private static final String GROUP = "notificationSettingsScopeGroupChats";
  private final Reader reader = new Reader(this, this, 99, "本机");
  private final Map<Long, Consumer<JSONObject>> chats = new HashMap<>(), peers = new HashMap<>();
  private final Map<String, Consumer<JSONObject>> scopes = new HashMap<>();
  private Consumer<JSONObject> list, history;
  private List<Desk.Chat> page;
  private int invalidations, histories, displays, views;

  public void chats(List<Desk.Chat> value, String status) {
    page = value;
  }

  public void history(List<Conversation.Row> rows, String status) {
    displays++;
  }

  public void invalidated() {
    invalidations++;
  }

  public void send(JSONObject request, Consumer<JSONObject> reply) {
    switch (type(request)) {
      case "getChats": list = reply; break;
      case "getChat": chats.put(request.optLong("chat_id"), reply); break;
      case "getUser": peers.put(request.optLong("user_id"), reply); break;
      case "getBasicGroup":
        reply.accept(obj("basicGroup", "id", request.optLong("basic_group_id"), "is_active", true,
            "status", obj("chatMemberStatusMember")));
        break;
      case "getScopeNotificationSettings":
        assertNull(scopes.put(type(request.optJSONObject("scope")), reply));
        break;
      case "getChatHistory": histories++; history = reply; break;
      case "viewMessages": views++; break;
      case "openChat":
      case "closeChat": break;
      default: fail(type(request));
    }
  }

  private static JSONObject user(long id, boolean access) {
    return obj("user", "id", id, "type", obj("userTypeRegular"), "have_access", access,
        "is_support", false);
  }

  private static JSONObject chat(long id, boolean inherit) {
    return obj("chat", "id", id, "title", "测试" + id,
        "type", id > 0 ? obj("chatTypePrivate", "user_id", id)
            : obj("chatTypeBasicGroup", "basic_group_id", -id),
        "notification_settings", obj("chatNotificationSettings",
            "use_default_mute_for", inherit, "mute_for", 0),
        "message_auto_delete_time", 0, "has_protected_content", false);
  }

  private void load(long... ids) {
    reader.load(false);
    JSONArray a = new JSONArray();
    for (long id : ids) a.put(id);
    list.accept(obj("chats", "chat_ids", a));
  }

  private void complete(long id, boolean inherit) {
    chats.get(id).accept(chat(id, inherit));
    if (id > 0) peers.get(id).accept(user(id, true));
  }

  @Test public void titleChangeBeforeFirstListUsesFreshMetadataWithoutAnExtraList() {
    reader.load(false);
    assertFalse(reader.update(obj("updateChatTitle","chat_id",42,"title","已更名")));
    assertFalse(reader.update(obj("updateMessageContent","chat_id",98)));
    list.accept(obj("chats","chat_ids",new JSONArray().put(42)));
    assertEquals(Collections.singleton(42L), chats.keySet());
    assertTrue(page.isEmpty());
    complete(42,false);
    assertEquals(1,page.size());
    assertEquals("测试42",page.get(0).title);
    assertEquals(0,views);
  }

  @Test public void titleAfterRemovalCannotBringBackARowWithAStaleList() {
    reader.load(false);
    reader.update(obj("updateChatRemovedFromList","chat_id",42,"chat_list",obj("chatListMain")));
    reader.update(obj("updateChatTitle","chat_id",42,"title","已更名"));
    reader.update(obj("updateChatHasProtectedContent","chat_id",43,"has_protected_content",true));
    reader.update(obj("updateMessageContent","chat_id",43));
    list.accept(obj("chats","chat_ids",new JSONArray().put(42).put(43).put(44)));
    assertEquals(Collections.singleton(44L),chats.keySet());
    complete(44,false);
    assertEquals(44,page.get(0).dialog);
  }

  @Test public void oauthServiceIsHiddenEvenWhenItsPeerLooksOrdinary() {
    load(489001, 42);
    complete(489001, false);
    complete(42, false);
    assertEquals(1, page.size());
    assertEquals(42, page.get(0).dialog);
    JSONObject sender = user(489001, true);
    assertFalse(TdContent.allowedPeer(sender));
    JSONObject m = obj("message", "id", 1, "chat_id", 42, "can_be_saved", true,
        "is_outgoing", false, "sender_id", obj("messageSenderUser", "user_id", 489001),
        "self_destruct_in", 0, "auto_delete_in", 0, "ephemeral_message_id", 0,
        "content", obj("messageText", "text", obj("formattedText", "text", "测试",
            "entities", new JSONArray())));
    assertNull(TdContent.row(m, 42, ""));
  }

  @Test public void unrelatedUpdatesLeaveThePageAndItsOrderingIntact() {
    load(42, 43);
    complete(43, false);
    assertFalse(reader.update(obj("updateUser", "user", user(91, true))));
    assertFalse(reader.update(obj("updateDeleteMessages", "chat_id", 92)));
    complete(42, false);
    assertEquals(2, page.size());
    assertEquals(42, page.get(0).dialog);
    assertTrue(reader.open(page.get(0)));
    assertTrue(reader.update(obj("updateUser", "user", user(42, true))));
    assertTrue(reader.update(obj("updateMessageMentionRead", "chat_id", 42)));
    assertEquals(0, invalidations);
  }

  @Test public void revocationCancelsOnlyTheAffectedPeerAndItsHistory() {
    load(42);
    complete(42, false);
    Desk.Chat previous = page.get(0);
    assertTrue(reader.open(previous));
    load(42, 43);
    chats.get(42L).accept(chat(42, false));
    assertTrue(reader.update(obj("updateUser", "user", user(42, false))));
    assertEquals(1, invalidations);
    assertTrue(page.isEmpty());
    history.accept(obj("messages", "messages", new JSONArray()));
    peers.get(42L).accept(user(42, true));
    complete(43, false);
    assertEquals(0, displays);
    assertFalse(reader.accepts(previous));
    assertEquals(1, page.size());
    assertEquals(43, page.get(0).dialog);
  }

  @Test public void removalWinsOverOutstandingListButArchiveChangesDoNot() {
    load(42);
    complete(42, false);
    reader.open(page.get(0));
    assertFalse(reader.update(obj("updateChatRemovedFromList", "chat_id", 42,
        "chat_list", obj("chatListArchive"))));
    assertEquals(0, invalidations);
    reader.load(false);
    assertTrue(reader.update(obj("updateChatPosition", "chat_id", 42, "position",
        obj("chatPosition", "list", obj("chatListMain"), "order", "0"))));
    assertEquals(1, invalidations);
    chats.clear();
    list.accept(obj("chats", "chat_ids", new JSONArray().put(42).put(43)));
    assertFalse(chats.containsKey(42L));
    complete(43, false);
    assertTrue(reader.update(obj("updateChatRemovedFromList", "chat_id", 43,
        "chat_list", obj("chatListMain"))));
    assertTrue(page.isEmpty());
  }

  @Test public void scopeUpdatesBeatStaleLookupsAndDoNotOverrideExplicitSettings() {
    load(42, 43, 44, -5);
    complete(42, true);
    complete(43, true);
    complete(44, false);
    complete(-5, true);
    assertEquals(2, scopes.size());
    assertTrue(reader.update(obj("updateScopeNotificationSettings", "scope", obj(PRIVATE),
        "notification_settings", obj("scopeNotificationSettings", "mute_for", 300))));
    scopes.get(PRIVATE).accept(obj("scopeNotificationSettings", "mute_for", 0));
    scopes.get(GROUP).accept(obj("scopeNotificationSettings", "mute_for", 0));
    assertEquals(4, page.size());
    assertTrue(page.get(0).muted);
    assertTrue(page.get(1).muted);
    assertFalse(page.get(2).muted);
    assertFalse(page.get(3).muted);
  }

  @Test public void lateScopeCannotRestoreAProtectedChatOrAClosedReader() {
    load(42, 43);
    complete(42, true);
    complete(43, true);
    reader.update(obj("updateChatHasProtectedContent", "chat_id", 42, "has_protected_content", true));
    scopes.get(PRIVATE).accept(obj("scopeNotificationSettings", "mute_for", 1));
    assertEquals(1, page.size());
    assertEquals(43, page.get(0).dialog);
    load(42);
    reader.dispose();
    peers.clear();
    chats.get(42L).accept(chat(42, false));
    assertTrue(peers.isEmpty());
  }

  @Test public void incomingBurstRefreshesOnceAfterRevalidationWithoutAutomaticReads() {
    load(42);
    complete(42, false);
    reader.open(page.get(0));
    for (int i = 0; i < 6; i++)
      reader.update(obj("updateNewMessage", "message", obj("message", "chat_id", 42)));
    assertEquals(1, histories);
    load(42);
    complete(42, false);
    assertEquals(2, histories);
    assertEquals(0, views);
    assertTrue(reader.update(obj("updateChatLastMessage", "chat_id", 42, "positions", new JSONArray())));
    assertTrue(page.isEmpty());
    assertEquals(1, invalidations);
  }
}
