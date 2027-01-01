// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import org.fluxgram.core.Desk;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.ChatActivityEnterView;

/** Shared checks for both clients. Never flatten Telegram's protected spans into plain text. */
final class FluxPolicy {
  private FluxPolicy() {}

  static boolean visible(TLRPC.User user, TLRPC.Chat chat) {
    if (user != null && (UserObject.isDeleted(user) || !user.restriction_reason.isEmpty()))
      return false;
    return chat == null || (!ChatObject.isNotInChat(chat) && chat.restriction_reason.isEmpty());
  }

  private static boolean service(long id) {
    return UserObject.isService(id) || id == UserObject.VERIFY || id == UserObject.OAUTH;
  }

  /** 会话开启自动销毁后，设置之前的旧消息自身没有 ttl_period，只能查会话级设置。任一来源非零即拒绝。 */
  static boolean restricted(
      long id, TLRPC.Dialog dialog, TLRPC.UserFull user, TLRPC.ChatFull chat) {
    return service(id)
        || (dialog != null && dialog.ttl_period != 0)
        || (user != null && user.ttl_period != 0)
        || (chat != null && chat.ttl_period != 0);
  }

  static boolean preview(long id, MessageObject msg) {
    if (service(id)
        || DialogObject.isEncryptedDialog(id)
        || msg == null
        || msg.messageOwner == null
        || msg.messageOwner.action != null
        || msg.hasMediaSpoilers()
        || msg.messageOwner.ttl != 0
        || msg.messageOwner.ttl_period != 0
        || msg.messageOwner.destroyTime != 0
        || msg.messageOwner.destroyTimeMillis != 0
        || msg.messageOwner.expire_date != 0
        || msg.messageOwner.noforwards
        || (msg.messageOwner.media != null && msg.messageOwner.media.ttl_seconds != 0)
        || msg.isSecret()
        || msg.isSecretMedia()
        || msg.isEphemeralAndNotWelcome()
        || msg.isRestrictedMessage
        || msg.isHiddenSensitive()
        || !msg.messageOwner.restriction_reason.isEmpty()) return false;
    for (TLRPC.MessageEntity entity : msg.messageOwner.entities) {
      if (entity instanceof TLRPC.TL_messageEntitySpoiler) return false;
    }
    return true;
  }

  static boolean draft(long id, TLRPC.User user, TLRPC.Chat chat, boolean blocked) {
    if (service(id) || DialogObject.isEncryptedDialog(id) || !visible(user, chat)) return false;
    if (id > 0)
      return user != null
          && user.id == id
          && !blocked
          && !UserObject.isReplyUser(user)
          && !user.bot_forum_view;
    // A dialog ID alone does not identify a forum thread.
    return id < 0
        && chat != null
        && chat.id == -id
        && !chat.forum
        && !chat.monoforum
        && ChatObject.canWriteToChat(chat)
        && ChatObject.canSendPlain(chat);
  }

  static boolean occupied(MediaDataController data, long dialog) {
    // Text and voice drafts have separate stores. Only the main dialog is eligible.
    return data.getDraft(dialog, 0) != null || data.getDraftVoice(dialog, 0) != null;
  }

  static boolean atTarget(ChatActivity page, int slot, long dialog) {
    return page.getParentLayout() != null
        && page.getParentLayout().getLastFragment() == page
        && page.getCurrentAccount() == slot
        && page.getDialogId() == dialog;
  }

  static Desk.Draft reviewed(Desk source, Desk.Chat c, String text) {
    if (source == null || !source.writable(c)) return null;
    Desk.Draft pending = source.pending(c);
    return pending != null && pending.target == c && pending.text.equals(text) ? pending : null;
  }

  static boolean fillReviewed(
      Desk source, Desk.Draft approved, ChatActivity next, ChatActivityEnterView editor) {
    // Presenting a fragment runs lifecycle callbacks. The same text can belong to a newer review.
    if (approved == null) return false;
    Desk.Chat c = approved.target;
    return atTarget(next, c.slot, c.dialog)
        && reviewed(source, c, approved.text) == approved
        && fill(editor, approved.text);
  }

  static boolean editable(ChatActivityEnterView editor) {
    return editor != null
        && editor.getEditField() != null
        && editor.getEditField().isShown()
        && editor.getEditField().isEnabled()
        && !editor.isEditingMessage()
        && !editor.isRichDraftActive()
        && !editor.isRecordingAudioVideo()
        && !editor.hasAudioToSend(); // Includes recorded video.
  }

  static boolean fill(ChatActivityEnterView editor, String draft) {
    if (draft == null || draft.trim().isEmpty() || inlineQuery(draft)
        || !editable(editor) || editor.getFieldText() != null) return false;
    // This overload suppresses send-by-enter while changing text programmatically.
    editor.setFieldText(draft);
    CharSequence actual = editor.getFieldText();
    return actual != null && draft.contentEquals(actual);
  }

  static boolean inlineQuery(String text) {
    if (text == null) return false;
    // ChatActivity can trim the draft on pause, then restore it into the editor.
    return startsInlineQuery(text) || startsInlineQuery(text.trim());
  }

  private static boolean startsInlineQuery(String text) {
    // MentionsAdapter can query short aliases such as @gif before a send button is tapped.
    if (!text.startsWith("@")) return false;
    int end = text.indexOf(' ');
    if (end < 0) {
      if (!text.endsWith("bot")) return false;
      end = text.length();
    }
    // Both pinned hosts validate the username starting at its second character.
    for (int i = 2; i < end; i++) {
      char ch = text.charAt(i);
      if (!(ch >= '0' && ch <= '9'
          || ch >= 'a' && ch <= 'z'
          || ch >= 'A' && ch <= 'Z'
          || ch == '_')) return false;
    }
    return end > 1;
  }
}
