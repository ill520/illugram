// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.core;

/** 只根据首页行的当前显示状态决定标记，不读取聊天或账号。 */
public final class DialogHighlights {
  private DialogHighlights() {}

  public static final int UNREAD = 1;
  public static final int PINNED = 2;

  public static int flags(boolean home, boolean busy, boolean unreadEnabled, boolean unread,
      boolean pinEnabled, boolean pinned) {
    if (!home || busy) return 0;
    return (unreadEnabled && unread ? UNREAD : 0) | (pinEnabled && pinned ? PINNED : 0);
  }

  /** 沿用主题强调色，深色界面略微加深底色。 */
  public static int tint(int color, boolean dark) {
    return (color & 0x00ffffff) | ((dark ? 36 : 26) << 24);
  }

  public static int stripeLeft(int width, int thickness, boolean rtl) {
    return rtl && width > thickness && thickness > 0 ? width - thickness : 0;
  }
}
