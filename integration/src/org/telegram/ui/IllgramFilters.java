// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import java.util.ArrayList;
import java.util.function.Predicate;
import org.fluxgram.ui.HomeFilterTabs;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.fluxgram.ui.UiText;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLRPC;

/** 首页只读取当前账号的原生列表。筛选不注册服务器文件夹，也不持有聊天快照。 */
public final class IllgramFilters {
  public static final String KEY = "illgram_home_filters";

  private IllgramFilters() {}

  public static boolean enabled(int account) {
    return MessagesController.getMainSettings(account).getBoolean(KEY, true);
  }

  public static void setEnabled(int account, boolean enabled) {
    MessagesController.getMainSettings(account).edit().putBoolean(KEY, enabled).apply();
  }

  static boolean chinese() {
    return "zh".equals(UiText.locale().getLanguage());
  }

  static ArrayList<TLRPC.Dialog> select(MessagesController controller, int type,
                                         Predicate<TLRPC.Dialog> unread) {
    ArrayList<TLRPC.Dialog> source = controller.getDialogs(0);
    if (!HomeFilterTabs.isQuick(type)) return source;
    ArrayList<TLRPC.Dialog> result = new ArrayList<>();
    for (TLRPC.Dialog dialog : source) {
      if (dialog == null || dialog.id == 0 || dialog instanceof TLRPC.TL_dialogFolder
          || DialogObject.isFolderDialogId(dialog.id)) continue;
      if (matches(controller, dialog, type, unread)) result.add(dialog);
    }
    return result;
  }

  private static boolean matches(MessagesController controller, TLRPC.Dialog dialog, int type,
                                 Predicate<TLRPC.Dialog> unread) {
    long id = dialog.id;
    switch (type) {
      case HomeFilterTabs.UNREAD:
        return unread.test(dialog);
      case HomeFilterTabs.MENTIONS:
        TLRPC.Chat forum = DialogObject.isChatDialog(id) ? controller.getChat(-id) : null;
        if (forum != null && forum.forum && controller.getTopicsController().getTopics(forum.id) != null) {
          return controller.getTopicsController().getForumUnreadCount(forum.id)[1] > 0;
        }
        return dialog.unread_mentions_count > 0;
      case HomeFilterTabs.GROUPS:
        if (!DialogObject.isChatDialog(id)) return false;
        TLRPC.Chat chat = controller.getChat(-id);
        return chat != null && !ChatObject.isChannelAndNotMegaGroup(chat) && !ChatObject.isMonoForum(chat);
      case HomeFilterTabs.PRIVATE:
        return DialogObject.isUserDialog(id) || DialogObject.isEncryptedDialog(id);
      case HomeFilterTabs.UNMUTED:
        return !controller.isDialogMuted(id, 0);
      default:
        return false;
    }
  }
}
