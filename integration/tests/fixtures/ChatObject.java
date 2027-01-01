// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger;

import org.telegram.tgnet.TLRPC;

public final class ChatObject {
  public static boolean isNotInChat(TLRPC.Chat chat) {
    return chat.left;
  }

  public static boolean canWriteToChat(TLRPC.Chat chat) {
    return chat.writable;
  }

  public static boolean canSendPlain(TLRPC.Chat chat) {
    return chat.plainAllowed;
  }
}
