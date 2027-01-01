// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.tgnet;

import java.util.ArrayList;

/** Only the parts of the Telegram schema read by the local policy. */
public final class TLRPC {
  public static class RestrictionReason {}

  public static class User {
    public long id;
    public boolean deleted, bot_forum_view;
    public final ArrayList<RestrictionReason> restriction_reason = new ArrayList<>();
  }

  public static class TL_userEmpty extends User {}
  public static class TL_userDeleted_old2 extends User {}
  public static class DraftMessage {}

  public static class Dialog {
    public int ttl_period;
  }

  public static class UserFull {
    public int ttl_period;
  }

  public static class ChatFull {
    public int ttl_period;
  }

  public static class Chat {
    public long id;
    public boolean forum, monoforum;
    public boolean left, writable = true, plainAllowed = true;
    public final ArrayList<RestrictionReason> restriction_reason = new ArrayList<>();
  }

  public static class MessageEntity {}

  public static class TL_messageEntitySpoiler extends MessageEntity {}

  public static class MessageMedia {
    public int ttl_seconds;
  }

  public static class MessageAction {}
  public static class Message {
    public MessageAction action;
    public int ttl, ttl_period, destroyTime, expire_date;
    public long destroyTimeMillis;
    public boolean noforwards;
    public MessageMedia media;
    public final ArrayList<RestrictionReason> restriction_reason = new ArrayList<>();
    public final ArrayList<MessageEntity> entities = new ArrayList<>();
  }
}
