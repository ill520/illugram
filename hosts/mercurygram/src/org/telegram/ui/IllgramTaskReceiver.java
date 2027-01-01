// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.fluxgram.ui.TaskReminders;
import org.fluxgram.ui.TaskStore;
import org.fluxgram.ui.UiText;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;

/** 只排最近一次唤醒。闹钟和通知均不携带账号、聊天或消息内容。 */
public final class IllgramTaskReceiver extends BroadcastReceiver {
  private static final String OPEN = "org.fluxgram.action.OPEN_TASK";
  private static final String CHANNEL = "illgram.tasks";
  private static final String TICKET = "illgram.task.ticket";
  private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
  private static final AtomicBoolean QUEUED = new AtomicBoolean();

  public interface Result {
    void onResult(TaskStore.Item item);
  }

  @Override public void onReceive(Context context, Intent intent) {
    Context app = context.getApplicationContext();
    PendingResult pending = goAsync();
    WORK.execute(() -> {
      try {
        // 没有待提醒的期限时，系统时间广播不应触发 Telegram 的账号初始化。
        boolean active = false;
        for (TaskStore.Item item : new TaskStore(app).all()) {
          if (!item.done && item.due > 0) {
            active = true;
            break;
          }
        }
        if (!active) {
          reconcile(app);
          pending.finish();
          return;
        }
      } catch (RuntimeException failure) {
        retry(app);
        pending.finish();
        return;
      }
      AndroidUtilities.runOnUIThread(() -> {
        try {
          ApplicationLoader.postInitApplication();
          WORK.execute(() -> {
            try { reconcile(app); } finally { pending.finish(); }
          });
        } catch (RuntimeException failure) {
          retry(app);
          pending.finish();
        }
      });
    });
  }

  public static void refresh(Context context) {
    Context app = context.getApplicationContext();
    if (!QUEUED.compareAndSet(false, true)) return;
    WORK.execute(() -> {
      // 刷新开始后再来的变更必须再排一次，不能丢失本轮读库之后的更新。
      QUEUED.set(false);
      reconcile(app);
    });
  }

  public static void cancel(Context context, TaskStore.Item item) {
    Context app = context.getApplicationContext();
    WORK.execute(() -> {
      try { new Notifications(app).cancel(item); }
      catch (RuntimeException failure) { retry(app); }
    });
  }

  public static boolean isTaskIntent(Intent intent) {
    return intent != null && OPEN.equals(intent.getAction());
  }

  // 仅主线程访问。密码锁覆盖的点击只保留随机票据，不持有外部 Intent 或读取待办。
  private static final Set<String> DEFERRED = new HashSet<>();

  static void deferLocked(Intent intent) {
    try {
      String token = intent.getStringExtra(TICKET);
      if (token != null && token.length() == 36 && UUID.fromString(token).toString().equals(token))
        DEFERRED.add(token);
    } catch (RuntimeException malformed) {
      Log.w("illugram", "invalid deferred task ticket");
    }
  }

  static void restoreDeferred(Context context) {
    if (DEFERRED.isEmpty()) return;
    Set<String> pending = new HashSet<>(DEFERRED);
    DEFERRED.clear();
    Context app = context.getApplicationContext();
    WORK.execute(() -> {
      try {
        Notifications notifications = new Notifications(app, true);
        TaskStore store = new TaskStore(app);
        // 只处理本机仍有记录的票据，沿用领取与补回的可见性、完成和改期检查。
        for (Object token : notifications.tickets.getAll().values()) {
          if (!(token instanceof String) || !pending.remove(token)) continue;
          TaskStore.Item item = notifications.consume(store, (String) token);
          if (item != null) notifications.restore(store, item);
        }
      } catch (RuntimeException failure) {
        Log.w("illugram", "deferred task reminder unavailable");
      }
    });
  }

  /** 由 LaunchActivity 在通过原生密码锁后调用。只信任本机重新查询到的待办。 */
  public static void consume(Context context, Intent intent, Result result) {
    Context app = context.getApplicationContext();
    Intent copy = isTaskIntent(intent) ? new Intent(intent) : null;
    WORK.execute(() -> {
      TaskStore.Item found = null;
      try {
        if (copy != null) {
          String token = copy.getStringExtra(TICKET);
          found = new Notifications(app).consume(new TaskStore(app), token);
        }
      } catch (RuntimeException failure) {
        Log.w("illugram", "task reminder unavailable");
      }
      TaskStore.Item item = found;
      AndroidUtilities.runOnUIThread(() -> result.onResult(item));
    });
  }

  static void restoreForAccount(Context context, TaskStore.Item item) {
    Context app = context.getApplicationContext();
    WORK.execute(() -> {
      try {
        new Notifications(app, true).restore(new TaskStore(app), item);
      } catch (RuntimeException failure) {
        Log.w("illugram", "task reminder restore unavailable");
      }
    });
  }

  private static void reconcile(Context app) {
    try {
      schedule(app, new Notifications(app).sync(new TaskStore(app), System.currentTimeMillis()));
    } catch (RuntimeException failure) {
      retry(app);
    }
  }

  private static void retry(Context app) {
    Log.w("illugram", "retrying task reminder refresh");
    try { schedule(app, System.currentTimeMillis() + 15 * 60_000L); }
    catch (RuntimeException failure) { Log.w("illugram", "task alarm scheduling failed"); }
  }

  private static void schedule(Context app, long at) {
    AlarmManager alarms = app.getSystemService(AlarmManager.class);
    PendingIntent tick = PendingIntent.getBroadcast(app, 0,
        new Intent(app, IllgramTaskReceiver.class).setAction("org.fluxgram.action.CHECK_TASKS"),
        PendingIntent.FLAG_IMMUTABLE);
    if (at == 0) alarms.cancel(tick);
    else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tick);
  }

  private static final class Notifications extends TaskReminders {
    private final Context app;
    private final NotificationManager manager;
    private final SharedPreferences tickets;
    private final boolean silent;

    Notifications(Context app) { this(app, false); }

    Notifications(Context app, boolean silent) {
      this.app = app;
      this.silent = silent;
      manager = app.getSystemService(NotificationManager.class);
      tickets = app.getSharedPreferences("illgram-task-tickets", Context.MODE_PRIVATE);
    }

    @Override protected boolean visible(TaskStore.Item item) {
      for (int slot = 0; slot < UserConfig.MAX_ACCOUNT_COUNT; slot++) {
        if (!FluxHost.account(slot)) continue;
        long uid = UserConfig.getInstance(slot).getClientUserId();
        if (ConnectionsManager.getInstance(slot).isTestBackend()) uid = -uid;
        if (uid == item.owner && FluxHost.dialog(slot, item.dialog)) return true;
      }
      return false;
    }

    @Override protected Set<String> tags() { return tickets.getAll().keySet(); }

    @Override protected String ticket(String tag) { return tickets.getString(tag, null); }

    @Override protected boolean enabled() {
      if (!manager.areNotificationsEnabled()) return false;
      if (Build.VERSION.SDK_INT < 26) return true;
      manager.createNotificationChannel(new NotificationChannel(CHANNEL,
          UiText.pick("待办提醒", "Task reminders"), NotificationManager.IMPORTANCE_DEFAULT));
      return manager.getNotificationChannel(CHANNEL).getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    @Override protected boolean post(String tag, String ticket) {
      if (!tickets.edit().putString(tag, ticket).commit()) return false;
      // extras 不参与 PendingIntent 身份比较，用独立随机类别区分同一时刻的多条通知。
      Intent open = new Intent(app, LaunchActivity.class).setAction(OPEN)
          .addCategory(UUID.randomUUID().toString()).putExtra(TICKET, ticket)
          .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
      PendingIntent click = PendingIntent.getActivity(app, 0, open,
          PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
      Notification.Builder builder = Build.VERSION.SDK_INT >= 26
          ? new Notification.Builder(app, CHANNEL) : new Notification.Builder(app);
      // 已撤销的通知重新发布时 onlyAlertOnce 不生效。仅补回的通知静音，不改原通道。
      if (silent) {
        if (Build.VERSION.SDK_INT >= 26)
          builder.setGroup(tag).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY);
        else builder.setDefaults(0).setSound(null).setVibrate(null);
      }
      manager.notify(tag, 1, builder.setSmallIcon(R.drawable.notification)
          .setContentTitle("illugram").setContentText(UiText.pick("有一条待办已到期", "A task is due"))
          .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true)
          .setContentIntent(click).setAutoCancel(true).build());
      return true;
    }

    @Override protected boolean withdraw(String tag) {
      manager.cancel(tag, 1);
      return tickets.edit().remove(tag).commit();
    }
  }
}
