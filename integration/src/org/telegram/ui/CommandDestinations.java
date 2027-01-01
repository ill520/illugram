// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.os.Bundle;
import org.fluxgram.ui.command.CommandRoute;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;

/** Constructs a destination after confirmation. Only the caller may present it. */
final class CommandDestinations {
  private CommandDestinations() {}

  static BaseFragment page(CommandRoute route, int slot) {
    if (route == null || slot != UserConfig.selectedAccount || !UserConfig.isValidAccount(slot))
      return null;
    switch (route) {
      case SETTINGS:
        return new SettingsActivity();
      case GROUP:
      case CHANNEL:
        if (MessagesController.getInstance(slot).isFrozen()) return null;
        if (route == CommandRoute.GROUP) return new GroupCreateActivity(new Bundle());
        // The channel form itself sends a username check from its constructor.
        return new ActionIntroActivity(ActionIntroActivity.ACTION_TYPE_CHANNEL_CREATE);
      case APPEARANCE:
        return new ThemeActivity(ThemeActivity.THEME_TYPE_BASIC);
      case PRIVACY:
        return new PrivacySettingsActivity();
      case NOTIFICATIONS:
        return new NotificationsSettingsActivity();
      case STORAGE:
        return new DataSettingsActivity();
      case FOLDERS:
        return new FiltersSetupActivity();
      case POWER:
        return new LiteModeSettingsActivity();
      case LANGUAGE:
        return new LanguageSelectActivity();
      case ARCHIVE:
        return new ArchiveSettingsActivity();
      case NIGHT:
        return new ThemeActivity(ThemeActivity.THEME_TYPE_NIGHT);
      case CONTACTS:
        return new ContactsActivity(null);
      default:
        return null;
    }
  }
}
