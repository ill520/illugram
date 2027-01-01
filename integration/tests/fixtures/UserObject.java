// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger;

import org.telegram.tgnet.TLRPC;

public final class UserObject {
  public static final long VERIFY = 489000L, OAUTH = 489001L;

  public static boolean isService(long id) {
    return id == 777000L || id == 333000L || id == 42777L;
  }

  public static boolean isDeleted(TLRPC.User user) {
    return user == null
        || user.deleted
        || user instanceof TLRPC.TL_userDeleted_old2
        || user instanceof TLRPC.TL_userEmpty;
  }

  public static boolean isReplyUser(TLRPC.User user) {
    return user != null && (user.id == 708513L || user.id == 1271266957L);
  }
}
