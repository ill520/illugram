// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.UserConfig;


/** Compiled only for the pinned official Android tree. */
final class FluxHost {
  static final boolean HAS_UNIFIED_PUSH = false;

  private FluxHost() {}

  static boolean account(int slot) {
    return UserConfig.isValidAccount(slot);
  }

  static boolean dialog(int slot, long id) {
    return id != 0;
  }

  static boolean preview(MessageObject msg) {
    return !msg.deleted;
  }
}
