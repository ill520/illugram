// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.core;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.TimeZone;

/** 仅判断当次菜单动作，不保存聊天信息。 */
public final class LocatePolicy {
  private LocatePolicy() {}

  public static boolean samePage(int account, long owner, long dialog, long topic,
      int currentAccount, long currentOwner, long currentDialog, long currentTopic) {
    return account >= 0 && owner > 0 && dialog != 0 && topic >= 0
        && account == currentAccount && owner == currentOwner
        && dialog == currentDialog && topic == currentTopic;
  }

  public static long sender(boolean enabled, boolean allowed, boolean group, long fromUserId, long resolvedId) {
    return enabled && allowed && group && fromUserId > 0 && fromUserId == resolvedId ? fromUserId : 0;
  }

  /** 当地午夜可能重复或不存在，取当天第一个有效时刻。 */
  public static int day(boolean enabled, boolean allowed, int date, TimeZone zone) {
    if (!enabled || !allowed || date <= 0 || zone == null) return 0;
    try {
      ZoneId local = zone.toZoneId();
      long seconds = Instant.ofEpochSecond(date).atZone(local).toLocalDate().atStartOfDay(local).toEpochSecond();
      return seconds > 0 && seconds <= date ? (int) seconds : 0;
    } catch (DateTimeException unknownZone) {
      // 系统时区不在设备规则库中时，仅隐藏日期定位。
      return 0;
    }
  }
}
