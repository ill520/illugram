// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.mobile;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.fluxgram.core.Desk;
import org.json.JSONArray;
import org.json.JSONObject;

/** Stateless conversion of account-local TDLib snapshots. Never forwards or mutates TDLib JSON. */
public final class TdContent {
  private static final long CHANNEL = 1_000_000_000_000L;
  private static final long MAX_CHANNEL = CHANNEL - (1L << 31);
  private static final long MAX_USER = (1L << 40) - 1;
  private static final long MAX_ID = (1L << 53) - 1;
  // An unknown entity could be a new kind of hidden text. Only show known visible entities.
  private static final Set<String> VISIBLE_ENTITIES = new HashSet<>(Arrays.asList(
      "textEntityTypeMention", "textEntityTypeHashtag", "textEntityTypeCashtag",
      "textEntityTypeBotCommand", "textEntityTypeUrl", "textEntityTypeEmailAddress",
      "textEntityTypePhoneNumber", "textEntityTypeBankCardNumber", "textEntityTypeBold",
      "textEntityTypeItalic", "textEntityTypeUnderline", "textEntityTypeStrikethrough",
      "textEntityTypeCode", "textEntityTypePre", "textEntityTypePreCode", "textEntityTypeBlockQuote",
      "textEntityTypeExpandableBlockQuote", "textEntityTypeTextUrl", "textEntityTypeMentionName",
      "textEntityTypeCustomEmoji", "textEntityTypeMediaTimestamp", "textEntityTypeDateTime"));

  private TdContent() {}

  private static Object field(JSONObject o, String key) {
    return o == null ? null : o.opt(key);
  }

  private static boolean present(JSONObject o, String key) {
    return o != null && !o.isNull(key);
  }

  private static JSONObject child(JSONObject o, String key) {
    return o == null ? null : o.optJSONObject(key);
  }

  private static String string(JSONObject o, String key) {
    Object value = field(o, key);
    return value instanceof String ? (String) value : "";
  }

  private static String type(JSONObject o) {
    return string(o, "@type");
  }

  // optLong() silently truncates doubles and converts numeric strings through floating point.
  private static long number(JSONObject o, String key) {
    Object value = field(o, key);
    if (value instanceof Integer || value instanceof Long) {
      long v = ((Number) value).longValue();
      if (v >= -MAX_ID && v <= MAX_ID) return v;
    }
    return Long.MIN_VALUE;
  }

  private static boolean zero(JSONObject o, String key) {
    Object value = field(o, key);
    return value instanceof Number && ((Number) value).doubleValue() == 0.0;
  }

  private static boolean no(JSONObject o, String key) {
    return Boolean.FALSE.equals(field(o, key));
  }

  private static boolean yes(JSONObject o, String key) {
    return Boolean.TRUE.equals(field(o, key));
  }

  private static String clean(String value, int limit, boolean singleLine) {
    if (value == null) return "";
    StringBuilder out = new StringBuilder(Math.min(value.length(), limit));
    for (int i = 0; i < value.length() && out.length() < limit; ) {
      int c = value.codePointAt(i);
      i += Character.charCount(c);
      if ((c >= 0xd800 && c <= 0xdfff) || (c >= 0x202a && c <= 0x202e)
          || (c >= 0x2066 && c <= 0x2069) || c == 0x200e || c == 0x200f || c == 0x061c) continue;
      if (Character.isISOControl(c) || c == 0x2028 || c == 0x2029) {
        if (!singleLine && c == '\n') out.append('\n');
        else out.append(' ');
      } else if (out.length() + Character.charCount(c) <= limit) {
        out.appendCodePoint(c);
      } else break;
    }
    return out.toString().trim();
  }

  // TDLib service users plus the Android client's UserObject.OAUTH (489001).
  private static boolean service(long id) {
    return id == 777000 || id == 489000 || id == 489001 || id == 333000 || id == 42777
        || id == 1271266957L || id == 708513 || id == 1087968824L || id == 552888
        || id == 136817688 || id == 936174 || id == 5434988373L || id == 2200583762L;
  }

  // DialogId.cpp: exclude the entire secret-chat interval and direct-message monoforums.
  private static boolean ordinary(long id) {
    return (id > 0 && id <= MAX_USER && !service(id))
        || (id < 0 && id > -CHANNEL)
        || (id < -CHANNEL && id > -CHANNEL - MAX_CHANNEL);
  }

  private static boolean restricted(JSONObject o) {
    return present(o, "restriction_info") || yes(o, "has_sensitive_content")
        || yes(o, "is_sensitive") || yes(o, "is_secret") || yes(o, "has_spoiler")
        || yes(o, "has_protected_content");
  }

  public static String name(JSONObject user) {
    if (!"user".equals(type(user)) || restricted(user) || yes(user, "is_support")
        || service(number(user, "id")) || "userTypeDeleted".equals(type(child(user, "type"))))
      return "";
    String full = clean(string(user, "first_name") + " " + string(user, "last_name"), 128, true);
    if (!full.isEmpty()) return full;
    JSONObject names = child(user, "usernames");
    JSONArray list = names == null ? null : names.optJSONArray("active_usernames");
    Object first = list == null ? null : list.opt(0);
    if (!(first instanceof String)) return "";
    String handle = clean((String) first, 64, true);
    return handle.isEmpty() ? "" : "@" + handle;
  }

  private static boolean member(JSONObject status) {
    switch (type(status)) {
      case "chatMemberStatusMember":
      case "chatMemberStatusAdministrator":
        return true;
      case "chatMemberStatusCreator":
      case "chatMemberStatusRestricted":
        return yes(status, "is_member");
      default:
        return false;
    }
  }

  // Apply the same access checks to a fresh lookup and a peer update already in flight.
  static boolean allowedPeer(JSONObject peer) {
    long id = number(peer, "id");
    if (id <= 0 || restricted(peer)) return false;
    switch (type(peer)) {
      case "user":
        String userType = type(child(peer, "type"));
        return ordinary(id) && yes(peer, "have_access") && no(peer, "is_support")
            && ("userTypeRegular".equals(userType) || "userTypeBot".equals(userType));
      case "basicGroup":
        return id < CHANNEL && yes(peer, "is_active")
            && member(child(peer, "status"));
      case "supergroup":
        return id < MAX_CHANNEL && field(peer, "is_channel") instanceof Boolean
            && no(peer, "is_direct_messages_group") && no(peer, "is_administered_direct_messages_group")
            && member(child(peer, "status"));
      default:
        return false;
    }
  }

  /** _peer is added locally from the matching account's updateUser/BasicGroup/Supergroup cache. */
  private static boolean visible(JSONObject chat) {
    long id = number(chat, "id");
    JSONObject kind = child(chat, "type"), peer = child(chat, "_peer");
    if (!"chat".equals(type(chat)) || !ordinary(id) || !no(chat, "has_protected_content")
        || !zero(chat, "message_auto_delete_time") || restricted(chat) || !allowedPeer(peer))
      return false;
    long peerId = number(peer, "id");
    switch (type(kind)) {
      case "chatTypePrivate":
        return "user".equals(type(peer)) && id == peerId && id == number(kind, "user_id");
      case "chatTypeBasicGroup":
        return "basicGroup".equals(type(peer)) && id == -peerId
            && peerId == number(kind, "basic_group_id");
      case "chatTypeSupergroup":
        return "supergroup".equals(type(peer)) && id == -CHANNEL - peerId
            && peerId == number(kind, "supergroup_id")
            && field(peer, "is_channel").equals(field(kind, "is_channel"));
      default:
        return false;
    }
  }

  public static boolean hasDraft(JSONObject chat) {
    return present(chat, "draft_message");
  }

  /** Text drafting only. An affirmative result is never authorization to send. */
  public static boolean canWrite(JSONObject chat) {
    if (!visible(chat) || hasDraft(chat) || !no(chat, "view_as_topics")
        || present(chat, "block_list") || present(chat, "message_sender_id")
        || present(chat, "business_bot_manage_bar") || present(chat, "action_bar")) return false;
    JSONObject permissions = child(chat, "permissions"), peer = child(chat, "_peer");
    if (!"chatPermissions".equals(type(permissions)) || !yes(permissions, "can_send_basic_messages"))
      return false;
    JSONObject last = child(chat, "last_message");
    if (present(chat, "last_message") && (last == null || number(last, "chat_id") != number(chat, "id")
        || present(last, "topic_id") || !zero(last, "paid_message_star_count")
        || yes(last, "is_channel_post") || present(last, "suggested_post_info")
        || "messagePaidMedia".equals(type(child(last, "content"))))) return false;
    if ("user".equals(type(peer))) {
      return "userTypeRegular".equals(type(child(peer, "type")))
          && no(peer, "restricts_new_chats") && zero(peer, "paid_message_star_count");
    }
    JSONObject status = child(peer, "status");
    if (!"chatMemberStatusMember".equals(type(status))
        && !("chatMemberStatusCreator".equals(type(status)) && no(status, "is_anonymous"))
        && !("chatMemberStatusAdministrator".equals(type(status))
            && no(child(status, "rights"), "is_anonymous"))) return false;
    if ("basicGroup".equals(type(peer))) return zero(peer, "upgraded_to_supergroup_id");
    return no(peer, "is_channel") && no(peer, "is_broadcast_group") && no(peer, "is_forum")
        && no(peer, "has_forum_tabs") && no(peer, "is_slow_mode_enabled")
        && zero(peer, "paid_message_star_count");
  }

  private static int count(JSONObject o, String key) {
    long n = number(o, key);
    return n >= 0 && n <= Integer.MAX_VALUE ? (int) n : 0;
  }

  public static Desk.Chat chat(JSONObject chat, long owner, int slot, String account) {
    if (owner == 0 || slot < 0 || !visible(chat)) return null;
    long id = number(chat, "id");
    String title = clean(string(chat, "title"), 160, true);
    if (title.isEmpty()) title = name(child(chat, "_peer"));
    JSONObject last = child(chat, "last_message");
    String preview = body(last, id);
    long message = preview == null ? 0 : number(last, "id");
    JSONObject settings = child(chat, "notification_settings");
    boolean muted = count(yes(settings, "use_default_mute_for") ? child(chat, "_scope") : settings,
        "mute_for") > 0;
    // TDLib's int53 message ID is not a Telegram server message ID. Do not narrow large IDs.
    return new Desk.Chat(owner, slot, id, message > Integer.MAX_VALUE ? 0 : (int) message,
        clean(account, 128, true), title.isEmpty() ? "未命名聊天" : title,
        clean(preview, 320, true), count(chat, "unread_count"), count(chat, "unread_mention_count"),
        false, muted, preview == null ? 0 : count(last, "date") * 1000L, !title.isEmpty());
  }

  private static boolean safeSender(JSONObject sender) {
    if ("messageSenderUser".equals(type(sender))) {
      long user = number(sender, "user_id");
      return user > 0 && user <= MAX_USER && !service(user);
    }
    return "messageSenderChat".equals(type(sender)) && ordinary(number(sender, "chat_id"));
  }

  private static String body(JSONObject m, long expectedChatId) {
    if (!ordinary(expectedChatId) || !"message".equals(type(m))
        || number(m, "chat_id") != expectedChatId || number(m, "id") <= 0
        || !(field(m, "is_outgoing") instanceof Boolean) || !yes(m, "can_be_saved")
        || !safeSender(child(m, "sender_id")) || restricted(m)
        || present(m, "self_destruct_type") || !zero(m, "self_destruct_in")
        || !zero(m, "auto_delete_in") || present(m, "receiver_id")
        || !zero(m, "ephemeral_message_id") || present(m, "scheduling_state")) return null;
    JSONObject origin = child(child(m, "forward_info"), "origin");
    if (service(number(origin, "sender_user_id"))) return null;
    JSONObject content = child(m, "content");
    if (content == null || restricted(content)) return null;
    switch (type(content)) {
      case "messageText":
        JSONObject text = child(content, "text");
        if (!"formattedText".equals(type(text)) || restricted(text)) return null;
        JSONArray entities = text.optJSONArray("entities");
        if (entities == null) return null;
        for (int i = 0; i < entities.length(); i++) {
          JSONObject entity = entities.optJSONObject(i);
          String kind = type(child(entity, "type"));
          if (!"textEntity".equals(type(entity)) || !VISIBLE_ENTITIES.contains(kind)) return null;
        }
        String value = clean(string(text, "text"), 4096, false);
        return value.isEmpty() ? null : value;
      case "messageExpiredPhoto":
      case "messageExpiredVideo":
      case "messageExpiredVideoNote":
      case "messageExpiredVoiceNote":
      case "messagePaidMedia":
        return null;
      case "messagePhoto": return "[图片]";
      case "messageVideo": return "[视频]";
      case "messageDocument": return "[文件]";
      case "messageAnimation": return "[动画]";
      case "messageSticker": return "[贴纸]";
      case "messageAudio": return "[音频]";
      case "messageVoiceNote": return "[语音]";
      case "messageVideoNote": return "[视频消息]";
      case "messagePoll": return "[投票]";
      case "": return null;
      default: return "[暂不支持的消息]";
    }
  }

  /** expectedChatId must come from a still-visible chat in the same client session. */
  public static Conversation.Row row(JSONObject message, long expectedChatId, String sender) {
    String value = body(message, expectedChatId);
    if (value == null) return null;
    String state = "";
    if (present(message, "sending_state")) {
      switch (type(child(message, "sending_state"))) {
        case "messageSendingStatePending": state = "发送中"; break;
        case "messageSendingStateFailed": state = "发送失败"; break;
        default: state = "状态未知";
      }
    }
    return new Conversation.Row(number(message, "id"), count(message, "date") * 1000L,
        yes(message, "is_outgoing"), clean(sender, 128, true), value, state);
  }
}
