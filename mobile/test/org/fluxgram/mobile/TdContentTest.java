// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.mobile;

import static org.junit.Assert.*;

import org.fluxgram.core.Desk;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public class TdContentTest {
  private static JSONObject obj(String type, Object... pairs) throws JSONException {
    JSONObject value = new JSONObject().put("@type", type);
    for (int i = 0; i < pairs.length; i += 2) value.put((String) pairs[i], pairs[i + 1]);
    return value;
  }

  private static JSONObject msg() throws JSONException {
    return obj("message", "id", 4503599627370L, "chat_id", 42, "date", 1767225600,
        "sender_id", obj("messageSenderUser", "user_id", 42), "is_outgoing", false,
        "can_be_saved", true, "self_destruct_in", 0.0, "auto_delete_in", 0.0,
        "ephemeral_message_id", 0, "paid_message_star_count", 0,
        "content", obj("messageText", "text",
            obj("formattedText", "text", "上\n下", "entities", new JSONArray())));
  }

  private static JSONObject chat() throws JSONException {
    return obj("chat", "id", 42, "type", obj("chatTypePrivate", "user_id", 42),
        "title", "例\u202e子", "unread_count", 4, "unread_mention_count", 1, "last_message", msg(),
        "view_as_topics", false, "has_protected_content", false, "message_auto_delete_time", 0,
        "permissions", obj("chatPermissions", "can_send_basic_messages", true),
        "_peer", obj("user", "id", 42, "first_name", "小", "last_name", "林",
            "type", obj("userTypeRegular"), "is_support", false, "have_access", true,
            "restricts_new_chats", false, "paid_message_star_count", 0));
  }

  @Test public void mapsOnlyVisibleFields() throws Exception {
    JSONObject c = chat().put("notification_settings", obj("chatNotificationSettings",
        "use_default_mute_for", true)).put("_scope", obj("scopeNotificationSettings", "mute_for", 90));
    Desk.Chat d = TdContent.chat(c, 100, 2, "本机");
    assertEquals("100/42", d.key());
    assertEquals(2, d.slot);
    assertEquals("本机", d.account);
    assertEquals("例子", d.title);
    assertEquals("上 下", d.preview);
    assertEquals(4, d.unread);
    assertEquals(1, d.mentions);
    assertEquals(1767225600000L, d.time);
    assertEquals(0, d.message);
    assertFalse(d.reply);
    assertTrue(d.muted);
    assertTrue(TdContent.canWrite(c));
    assertEquals("小 林", TdContent.name(c.getJSONObject("_peer")));
    assertEquals("", TdContent.name(obj("user", "phone_number", "12345")));
    assertEquals("@alice", TdContent.name(obj("user", "usernames",
        obj("usernames", "active_usernames", new JSONArray().put("alice")))));
  }

  @Test public void filtersChatAndPeerBeforeReadingPreview() throws Exception {
    for (JSONObject c : new JSONObject[] {null, chat().put("_peer", JSONObject.NULL),
        chat().put("type", obj("chatTypeSecret")), chat().put("has_protected_content", true),
        chat().put("has_protected_content", "false"), chat().put("message_auto_delete_time", 1),
        chat().put("_peer", chat().getJSONObject("_peer").put("id", 43)),
        chat().put("_peer", chat().getJSONObject("_peer").put("is_support", true)),
        chat().put("_peer", chat().getJSONObject("_peer").put("restriction_info", obj("restrictionInfo")))}) {
      assertNull(TdContent.chat(c, 1, 0, ""));
      assertFalse(TdContent.canWrite(c));
    }
    assertNull(TdContent.chat(chat(), 0, 1, ""));
    assertNull(TdContent.chat(chat(), 1, -1, ""));
    assertEquals("", TdContent.chat(chat().put("last_message", msg().put("chat_id", 44)), 1, 0, "").preview);
  }

  @Test public void hidesRestrictedMessagesAndUnknownMetadata() throws Exception {
    for (JSONObject m : new JSONObject[] {null, msg().put("can_be_saved", false),
        msg().put("can_be_saved", JSONObject.NULL), msg().put("chat_id", 43),
        msg().put("chat_id", 42.1), msg().put("id", "123456"), msg().put("is_secret", true),
        msg().put("auto_delete_in", 0.1), msg().put("self_destruct_in", 1),
        msg().put("self_destruct_type", obj("messageSelfDestructTypeImmediately")),
        msg().put("ephemeral_message_id", 1), msg().put("restriction_info", obj("restrictionInfo")),
        msg().put("sender_id", obj("messageSenderUser", "user_id", 777000)),
        msg().put("content", obj("messagePhoto", "has_spoiler", true)),
        msg().put("content", obj("messagePaidMedia")), msg().put("content", obj("messageExpiredPhoto"))}) {
      assertNull(TdContent.row(m, 42, ""));
    }
    for (long id : new long[] {777000, 489000, -2000000000001L}) {
      assertNull(TdContent.row(msg().put("chat_id", id), id, ""));
    }
    for (String kind : new String[] {"textEntityTypeSpoiler", "textEntityTypeUnknown"}) {
      JSONObject m = msg();
      m.getJSONObject("content").getJSONObject("text").getJSONArray("entities")
          .put(obj("textEntity", "type", obj(kind)));
      assertNull(TdContent.row(m, 42, ""));
      assertEquals("", TdContent.chat(chat().put("last_message", m), 1, 0, "").preview);
    }
  }

  @Test public void mediaAndUnknownTypesNeverExposeCaptionsOrLinks() throws Exception {
    JSONObject m = msg().put("content", obj("messagePhoto", "caption", "私密",
        "url", "https://example.invalid/", "has_spoiler", false));
    assertEquals("[图片]", TdContent.row(m, 42, "").text);
    assertEquals("[图片]", TdContent.chat(chat().put("last_message", m), 1, 0, "").preview);
    m.getJSONObject("content").put("@type", "messageUnknown");
    assertEquals("[暂不支持的消息]", TdContent.row(m, 42, "").text);
  }

  @Test public void preservesFullMessageIdentityAndLocalState() throws Exception {
    JSONObject m = msg().put("is_outgoing", true).put("sending_state", obj("messageSendingStatePending"));
    Conversation.Row r = TdContent.row(m, 42, null);
    assertEquals(4503599627370L, r.id);
    assertEquals(1767225600000L, r.time);
    assertTrue(r.outgoing);
    assertEquals("", r.sender);
    assertEquals("上\n下", r.text);
    assertEquals("发送中", r.state);
    m.put("sending_state", obj("messageSendingStateFailed", "error", "do not expose"));
    assertEquals("发送失败", TdContent.row(m, 42, "").state);
    m.put("sending_state", JSONObject.NULL);
    assertEquals("", TdContent.row(m, 42, "").state);
  }

  @Test public void protectsDraftAndChecksWriteEvidence() throws Exception {
    JSONObject c = chat().put("draft_message", obj("draftMessage"));
    assertTrue(TdContent.hasDraft(c));
    assertFalse(TdContent.canWrite(c));
    assertFalse(TdContent.hasDraft(c.put("draft_message", JSONObject.NULL)));
    assertTrue(TdContent.canWrite(c));
    for (String field : new String[] {"action_bar", "block_list", "message_sender_id", "business_bot_manage_bar"}) {
      assertFalse(TdContent.canWrite(chat().put(field, obj("present"))));
    }
    assertFalse(TdContent.canWrite(chat().put("permissions", JSONObject.NULL)));
    assertFalse(TdContent.canWrite(chat().put("view_as_topics", true)));
    assertFalse(TdContent.canWrite(chat().put("last_message", msg().put("topic_id", obj("messageTopicForum")))));
    assertFalse(TdContent.canWrite(chat().put("last_message", msg().put("paid_message_star_count", 2))));
    c.getJSONObject("_peer").put("paid_message_star_count", 1);
    assertFalse(TdContent.canWrite(c));
    c.getJSONObject("_peer").put("paid_message_star_count", JSONObject.NULL);
    assertFalse(TdContent.canWrite(c));
  }

  @Test public void onlyWritableMembersOfOrdinaryGroupsCanDraft() throws Exception {
    JSONObject group = obj("basicGroup", "id", 9, "status", obj("chatMemberStatusMember"),
        "is_active", true, "upgraded_to_supergroup_id", 0);
    JSONObject c = chat().put("last_message", JSONObject.NULL).put("id", -9)
        .put("type", obj("chatTypeBasicGroup", "basic_group_id", 9)).put("_peer", group);
    assertTrue(TdContent.canWrite(c));
    group.put("status", obj("chatMemberStatusRestricted", "is_member", true));
    assertFalse(TdContent.canWrite(c));
    group.put("status", obj("chatMemberStatusLeft"));
    assertNull(TdContent.chat(c, 1, 0, ""));
    group = obj("supergroup", "id", 9, "status", obj("chatMemberStatusMember"), "is_channel", false,
        "is_direct_messages_group", false, "is_administered_direct_messages_group", false,
        "is_broadcast_group", false, "is_forum", false, "has_forum_tabs", false,
        "is_slow_mode_enabled", false, "paid_message_star_count", 0);
    c.put("id", -1000000000009L).put("_peer", group)
        .put("type", obj("chatTypeSupergroup", "supergroup_id", 9, "is_channel", false));
    assertTrue(TdContent.canWrite(c));
    for (String flag : new String[] {"is_forum", "has_forum_tabs", "is_broadcast_group", "is_slow_mode_enabled"}) {
      group.put(flag, true);
      assertFalse(TdContent.canWrite(c));
      group.put(flag, false);
    }
    group.put("is_channel", true);
    c.getJSONObject("type").put("is_channel", true);
    assertNotNull(TdContent.chat(c, 1, 0, ""));
    assertFalse(TdContent.canWrite(c));
  }
}
