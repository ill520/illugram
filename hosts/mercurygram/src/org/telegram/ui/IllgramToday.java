// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.fluxgram.ui.TaskListView;
import org.fluxgram.ui.TaskStore;
import org.fluxgram.ui.TodayChoices;
import org.fluxgram.ui.TodayView.Group;
import org.fluxgram.ui.TodayView.Row;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

/** 只读当前账号本机已加载的会话。消息正文由待办的同一校验路径临时提供。 */
final class IllgramToday {
  private static final int MENTION_PAGE_SIZE = 32;
  private final int slot;
  private final long owner;
  private final MessagesController controller;
  private final MessagesStorage storage;
  private Consumer<List<Row>> ready;
  private final List<Row> rows = new ArrayList<>();
  private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
  private final Set<String> requested = new HashSet<>();
  private final Set<String> mentions = new HashSet<>();
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final Runnable timeout = () -> finish(null);
  private Set<String> hidden;
  private int reading;
  private boolean draining;
  private boolean finished;

  private IllgramToday(int slot, long owner, Consumer<List<Row>> ready) {
    this.slot = slot;
    this.owner = owner;
    this.ready = ready;
    controller = MessagesController.getInstance(slot);
    storage = MessagesStorage.getInstance(slot);
  }

  /** 主线程调用和回传。null 表示读取失败，空列表表示没有可显示内容。 */
  static void load(int slot, long owner, List<TaskStore.Item> tasks, Consumer<List<Row>> ready) {
    if (owner == 0 || IllgramTasks.owner(slot) != owner) {
      ready.accept(Collections.emptyList());
      return;
    }
    new IllgramToday(slot, owner, ready).start(tasks);
  }

  /** 从后台调用。只保存该行所代表的位置，不改变待办期限、已读状态或聊天内容。 */
  static boolean defer(Context context, Row row, boolean ignore) {
    if (row == null || row.owner == 0 || IllgramTasks.owner(UserConfig.selectedAccount) != row.owner)
      return false;
    try (TodayChoices choices = new TodayChoices(context)) {
      return choices.save(row, ignore, System.currentTimeMillis());
    } catch (RuntimeException error) {
      return false;
    }
  }

  private void start(List<TaskStore.Item> tasks) {
    // 原生 getUnreadMention 遇到数据库异常时可能不回调，不能让页面一直等待。
    ui.postDelayed(timeout, 15_000L);
    storage.getStorageQueue().postRunnable(() -> {
      try (TodayChoices choices = new TodayChoices(ApplicationLoader.applicationContext)) {
        long now = System.currentTimeMillis();
        Set<String> saved = choices.hidden(owner, now);
        Calendar end = Calendar.getInstance();
        end.setTimeInMillis(now);
        end.add(Calendar.DAY_OF_MONTH, 1);
        end.set(Calendar.HOUR_OF_DAY, 0);
        end.set(Calendar.MINUTE, 0);
        end.set(Calendar.SECOND, 0);
        end.set(Calendar.MILLISECOND, 0);
        long tomorrow = end.getTimeInMillis();
        List<TaskStore.Item> due = new ArrayList<>();
        for (TaskStore.Item item : tasks) {
          if (item.owner != owner || item.done || item.due <= 0 || item.due >= tomorrow) continue;
          // 与保存选择共用位置键，不为识别「稍后」或「不用管」读取正文。
          if (!saved.isEmpty() && saved.contains(TodayChoices.taskTarget(item))) continue;
          due.add(item);
        }
        AndroidUtilities.runOnUIThread(() -> collect(due, saved));
      } catch (RuntimeException error) {
        AndroidUtilities.runOnUIThread(() -> finish(null));
      }
    });
  }

  private boolean visible(long id) {
    if (IllgramTasks.owner(slot) != owner || !FluxHost.dialog(slot, id)
        || controller.isClearingDialog(id) || controller.isPeerNoForwards(id)) return false;
    TLRPC.Dialog dialog = controller.getDialog(id);
    if (!(dialog instanceof TLRPC.TL_dialog) || dialog.ttl_period != 0) return false;
    if (DialogObject.isUserDialog(id)) {
      TLRPC.User user = controller.getUser(id);
      return PrivateRecalls.normalPeer(Math.abs(owner), id, user, controller.getUserFull(id))
          && controller.blockePeers.indexOfKey(id) < 0 && FluxPolicy.visible(user, null);
    }
    if (!DialogObject.isChatDialog(id)) return false;
    TLRPC.Chat chat = controller.getChat(-id);
    return chat != null && chat.id == -id && FluxPolicy.visible(null, chat)
        && !FluxPolicy.restricted(id, dialog, null, controller.getChatFull(-id));
  }

  private boolean waiting(TLRPC.Dialog dialog, int id) {
    if (!DialogObject.isUserDialog(dialog.id) || id <= 0 || dialog.top_message != id) return false;
    List<MessageObject> latest = controller.dialogMessage.get(dialog.id);
    if (latest == null) return false;
    for (MessageObject m : latest) {
      if (m == null || m.messageOwner == null || m.currentAccount != slot || m.getId() != id) continue;
      // 读过但没回也算。绝不能跳过已发出的末条，把前一条又当成等我回复。
      return m.getDialogId() == dialog.id && !m.scheduled && !m.isOutOwner() && !m.messageOwner.out
          && (m.messageOwner.from_id == null || m.messageOwner.from_id.user_id == dialog.id)
          && FluxHost.preview(m) && FluxPolicy.preview(dialog.id, m);
    }
    return false;
  }

  private void collect(List<TaskStore.Item> tasks, Set<String> saved) {
    if (finished) return;
    hidden = saved;
    if (IllgramTasks.owner(slot) == owner) {
      for (TaskStore.Item item : tasks) {
        queue.add(() -> IllgramTasks.resolve(slot, item, task -> {
          if (!finished && task.available && task.item == item) add(Row.task(task, true));
          complete();
        }));
      }
      for (TLRPC.Dialog dialog : controller.getAllDialogs()) {
        if (!(dialog instanceof TLRPC.TL_dialog)) continue;
        long peer = dialog.id;
        if (!DialogObject.isUserDialog(peer) && dialog.unread_mentions_count <= 0) continue;
        if (!visible(peer)) continue;
        if (waiting(dialog, dialog.top_message)) resolve(peer, dialog.top_message, false);
        if (dialog.unread_mentions_count > 1) {
          readMentions(peer, 0);
        } else if (dialog.unread_mentions_count == 1) {
          queue.add(() -> storage.getUnreadMention(peer, 0, message -> {
            if (!finished && message > 0 && visible(peer)) resolve(peer, message, true);
            complete();
          }));
        }
      }
    }
    drain();
  }

  private void readMentions(long peer, int after) {
    queue.add(() -> storage.getUnreadMentionsAfter(peer, after, MENTION_PAGE_SIZE, ids -> {
      if (!finished && visible(peer) && controller.getDialog(peer).unread_mentions_count > 0) {
        if (ids == null) {
          finish(null);
          return;
        }
        for (int id : ids) resolve(peer, id, true);
        // 按已查到的末条翻页，整页都被「不用管」隐藏时仍可继续。
        if (ids.size() == MENTION_PAGE_SIZE) readMentions(peer, ids.get(ids.size() - 1));
      }
      complete();
    }));
  }

  private void resolve(long peer, int message, boolean mention) {
    String key = TodayChoices.messageTarget(peer, message);
    if (mention) mentions.add(key);
    if (hidden.contains(key) || !requested.add(key)) return;
    TaskStore.Item item = new TaskStore.Item(owner, peer, message, 0, 0, false);
    queue.add(() -> IllgramTasks.resolve(slot, item, result -> {
      if (!finished && result != null && result.available && item.key().equals(result.item.key())) {
        add(Row.message(owner, peer, message, result.title, result.sender, result.sentAtMillis,
            true, DialogObject.isUserDialog(peer), !mention, false, mention));
      }
      complete();
    }));
  }

  private void add(Row row) {
    if (row.group != null && !hidden.contains(TodayChoices.target(row))) rows.add(row);
  }

  private void complete() {
    reading--;
    drain();
  }

  private void drain() {
    // 限制发往宿主存储队列的请求数。切号或超时后不再批量读取旧会话。
    if (finished || draining) return;
    draining = true;
    try {
      while (reading < 8 && !queue.isEmpty()) {
        if (IllgramTasks.owner(slot) != owner) {
          finish(Collections.emptyList());
          return;
        }
        reading++;
        queue.remove().run();
      }
    } finally {
      draining = false;
    }
    if (reading > 0) return;
    List<Row> current = new ArrayList<>();
    for (Row row : rows) {
      if (!visible(row.dialog)) continue;
      TLRPC.Dialog dialog = controller.getDialog(row.dialog);
      if (row.item != null || (row.group == Group.REPLY && waiting(dialog, row.message))) {
        current.add(row);
      } else if (dialog.unread_mentions_count > 0 && mentions.contains(TodayChoices.target(row))) {
        current.add(Row.message(owner, row.dialog, row.message, row.title, row.sender,
            row.sentAtMillis, true, DialogObject.isUserDialog(row.dialog), false, false, true));
      }
    }
    finish(current);
  }

  private void finish(List<Row> result) {
    if (finished) return;
    finished = true;
    ui.removeCallbacks(timeout);
    rows.clear();
    queue.clear();
    Consumer<List<Row>> callback = ready;
    ready = null;
    callback.accept(IllgramTasks.owner(slot) == owner ? result : Collections.emptyList());
  }
}
