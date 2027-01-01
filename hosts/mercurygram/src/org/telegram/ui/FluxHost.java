// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.UserConfig;
import it.belloworld.mercurygram.HiddenAccountHelper;
import it.belloworld.mercurygram.vault.MgVault;
import it.belloworld.mercurygram.vault.MgVaultCrypto;

/** Compiled only for the pinned Mercurygram tree. */
final class FluxHost {
  static final boolean HAS_UNIFIED_PUSH = true;

  private FluxHost() {}

  static boolean account(int slot) {
    return UserConfig.isValidAccount(slot) && HiddenAccountHelper.isVisibleActivatedAccount(slot);
  }

  static boolean dialog(int slot, long id) {
    if (!account(slot) || id == 0 || MgVault.isVaultDialog(slot, id)) return false;
    // A channel can appear in several accounts. Filter by id even before chat metadata loads.
    if (id < 0) {
      for (int i = 0; i < UserConfig.MAX_ACCOUNT_COUNT; i++) {
        if (MgVault.channelId(i) == -id) return false;
      }
    }
    return true;
  }

  static boolean preview(MessageObject msg) {
    return msg != null && msg.messageOwner != null && !msg.deleted && !msg.mgDeletedGhost
        && msg.mgVaultText == null && !MgVaultCrypto.isVaultMessage(msg.messageOwner.message);
  }
}
