// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import org.fluxgram.ui.NativeMenu;
import org.fluxgram.ui.TaskListView;
import org.fluxgram.ui.TaskListView.Row;
import org.fluxgram.ui.TaskTabsView;
import org.fluxgram.ui.TaskStore;
import org.fluxgram.ui.TaskStore.Item;
import org.fluxgram.ui.TodayChoices;
import org.fluxgram.ui.TodayView;
import org.fluxgram.ui.UiText;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.ItemOptions;

/** 消息只保留定位信息。每次展示和跳转前重新确认当前账号、原消息和权限。 */
public final class IllgramTasks extends BaseFragment implements TaskListView.Actions {
  private static final ExecutorService IO = Executors.newSingleThreadExecutor();
  private final int slot;
  private final long uid;
  private final FluxUpdates updates = new FluxUpdates(invalid -> {
    if (invalid) finishFragment();
    else reload();
  }, (s, o, d, ids) -> invalidateMessages(d, ids));
  private TaskListView list;
  private TodayView today;
  private volatile boolean todayPage;
  private final Runnable clock = this::reload;
  private boolean resumed;
  private int generation;
  // 列表刷新只淘汰旧读取。清空页面时才让排队的保存和重试一起失效。
  private volatile int todaySession;

  private IllgramTasks(int slot, long uid, boolean todayPage) {
    this.slot = slot;
    this.uid = uid;
    this.todayPage = todayPage;
  }

  static long owner(int slot) {
    if (slot != UserConfig.selectedAccount || !FluxHost.account(slot)
        || SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter) return 0;
    long user = UserConfig.getInstance(slot).getClientUserId();
    return ConnectionsManager.getInstance(slot).isTestBackend() ? -user : user;
  }

  private static boolean current(BaseFragment page, int slot, long uid) {
    Activity a = page.getParentActivity();
    return uid != 0 && a != null && a == LaunchActivity.instance && !a.isFinishing()
        && !a.isDestroyed() && slot == page.getCurrentAccount() && uid == owner(slot)
        && page.getParentLayout() != null && (page.getParentLayout().getLastFragment() == page
            || LaunchActivity.getLastFragmentIncludeMainTabs() == page);
  }

  private static boolean allowed(int slot, long dialog, boolean exact, TLRPC.UserFull profile) {
    if (!FluxHost.dialog(slot, dialog) || DialogObject.isEncryptedDialog(dialog)
        || !(DialogObject.isChatDialog(dialog) || DialogObject.isUserDialog(dialog))) return false;
    MessagesController mc = MessagesController.getInstance(slot);
    TLRPC.Dialog d = mc.getDialog(dialog);
    TLRPC.User user = dialog > 0 ? mc.getUser(dialog) : null;
    TLRPC.Chat chat = dialog < 0 ? mc.getChat(-dialog) : null;
    if (!(d instanceof TLRPC.TL_dialog) || (user == null && chat == null)
        || mc.isClearingDialog(dialog) || mc.isPeerNoForwards(dialog)
        || !FluxPolicy.visible(user, chat)) return false;
    if (!exact) return true;
    return (dialog < 0 || (profile != null && profile.id == dialog))
        && !FluxPolicy.restricted(dialog, d, profile,
            dialog < 0 ? mc.getChatFull(-dialog) : null);
  }

  private static boolean safe(int slot, long dialog, MessageObject msg) {
    return msg != null && msg.currentAccount == slot && msg.getId() > 0
        && msg.getDialogId() == dialog && !msg.scheduled && FluxHost.preview(msg)
        && FluxPolicy.preview(dialog, msg);
  }

  public static boolean canAdd(ChatActivity page, MessageObject msg) {
    int slot = page.getCurrentAccount();
    long dialog = page.getDialogId();
    return owner(slot) != 0 && allowed(slot, dialog, true,
        dialog > 0 ? MessagesController.getInstance(slot).getUserFull(dialog) : null)
        && safe(slot, dialog, msg);
  }

  public static String addLabel() { return UiText.pick("加入待办", "Add to tasks"); }

  public static void add(ChatActivity page, MessageObject msg) {
    int slot = page.getCurrentAccount();
    long owner = owner(slot);
    if (!current(page, slot, owner) || !canAdd(page, msg)) {
      unavailable(page);
      return;
    }
    Item item = new Item(owner, page.getDialogId(), msg.getId(), System.currentTimeMillis(), 0, false);
    save(page, slot, item, store -> store.add(item),
        () -> toast(page, UiText.pick("已加入待办", "Added to tasks")),
        () -> { if (current(page, slot, owner)) add(page, msg); });
  }

  private interface Edit { boolean update(TaskStore store); }
  private static void save(BaseFragment page, int slot, Item item, Edit edit, Runnable success,
      Runnable retry) {
    if (!current(page, slot, item.owner)) return;
    Context app = page.getParentActivity().getApplicationContext();
    IO.execute(() -> {
      boolean ok = edit.update(new TaskStore(app));
      if (ok) {
        if (item.due > 0) IllgramTaskReceiver.cancel(app, item);
        IllgramTaskReceiver.refresh(app);
      }
      AndroidUtilities.runOnUIThread(() -> {
        if (!current(page, slot, item.owner)) return;
        if (ok) success.run();
        else failed(page, retry);
      });
    });
  }

  private static void failed(BaseFragment page, Runnable retry) {
    Activity a = page.getParentActivity();
    if (a == null || a.isFinishing() || a.isDestroyed()) return;
    new AlertDialog.Builder(a)
        .setMessage(UiText.pick("待办未更新，请检查可用空间后重试。", "Tasks weren’t updated. Check available storage and try again."))
        .setNegativeButton(UiText.pick("取消", "Cancel"), null)
        .setPositiveButton(UiText.pick("重试", "Retry"), (d, i) -> retry.run()).show();
  }

  public static void home(DialogsActivity parent, ItemOptions options) {
    int slot = parent.getCurrentAccount();
    long uid = owner(slot);
    Activity a = parent.getParentActivity();
    if (uid == 0 || a == null) return;
    TextView row = new TextView(a);
    int p = Math.round(16 * a.getResources().getDisplayMetrics().density);
    row.setPaddingRelative(p, 0, p, 0);
    row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    row.setMinHeight(3 * p);
    row.setTextSize(16);
    row.setTextColor(Theme.isCurrentThemeDark() ? 0xfff2f6fa : 0xff17212b);
    String title = UiText.pick("今天与待办", "Today & Tasks");
    row.setText(title);
    row.setOnClickListener(v -> {
      if (!row.isEnabled() || !row.isAttachedToWindow() || !current(parent, slot, uid)) return;
      row.setEnabled(false);
      // ItemOptions 的关闭回调可能早于退场动画完成。等这一行真正脱离窗口再跳转。
      row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View view) {}
        @Override public void onViewDetachedFromWindow(View view) {
          view.removeOnAttachStateChangeListener(this);
          AndroidUtilities.runOnUIThread(() -> {
            if (!current(parent, slot, uid) || parent.getParentActivity() != a || parent.isPaused()
                || parent.isFinished || parent.isRemovingFromStack() || parent.getVisibleDialog() != null
                || options.isShown()) return;
            if (MessagesController.getMainSettings(slot).getBoolean(pageKey(uid), true)) showToday(parent);
            else show(parent);
          });
        }
      });
      options.dismiss();
    });
    options.addView(row);
    IO.execute(() -> {
      int total = 0;
      try {
        for (Item i : new TaskStore(a).all()) if (i.owner == uid && !i.done) total++;
      } catch (IllegalStateException unavailable) {
        total = -1;
      }
      String label = total < 0 ? title + UiText.pick(" · 点击重试", " · Tap to retry") : title + "  " + total;
      AndroidUtilities.runOnUIThread(() -> {
        if (uid == owner(slot) && parent.getParentActivity() == a) row.setText(label);
      });
    });
  }

  // 登录槽可能被其他账号复用。沿用 owner 的正负编号区分正式服和测试服。
  private static String pageKey(long owner) { return "illgram_today_tab_" + owner; }

  public static void show(BaseFragment parent) {
    int slot = parent.getCurrentAccount();
    long uid = owner(slot);
    if (uid != 0) parent.presentFragment(new IllgramTasks(slot, uid, false));
  }

  public static void showToday(BaseFragment parent) {
    int slot = parent.getCurrentAccount();
    long uid = owner(slot);
    if (uid != 0) parent.presentFragment(new IllgramTasks(slot, uid, true));
  }

  @Override public View createView(Context context) {
    actionBar.setBackButtonImage(R.drawable.ic_ab_back);
    actionBar.setBackButtonContentDescription(UiText.pick("返回", "Back"));
    actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
      @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
    });
    TaskTabsView tabs = new TaskTabsView(context, Theme.isCurrentThemeDark());
    tabs.setOnSelect(next -> {
      if (fragmentView != tabs || !resumed || !current(this, slot, uid) || next == todayPage) return;
      clear();
      list = null;
      today = null;
      todayPage = next;
      tabs.display(todayPage, pageContent(context));
      reload();
    });
    if (list != null) clear();
    tabs.display(todayPage, pageContent(context));
    return fragmentView = tabs;
  }

  private View pageContent(Context context) {
    actionBar.setTitle((todayPage ? NativeMenu.Target.REPORT : NativeMenu.Target.TODO).displayLabel());
    if (uid == owner(slot)) MessagesController.getMainSettings(slot).edit().putBoolean(pageKey(uid), todayPage).apply();
    if (todayPage) {
      if (today != null) clear();
      today = new TodayView(context, Theme.isCurrentThemeDark(), new TodayActions());
      return today;
    }
    list = new TaskListView(context, Theme.isCurrentThemeDark(), this);
    return list;
  }

  @Override public void onResume() {
    super.onResume();
    resumed = true;
    if (uid != owner(slot)) { clear(); finishFragment(); return; }
    updates.watch(slot, uid);
    reload();
  }

  @Override public void onPause() {
    resumed = false;
    updates.pause();
    if (list != null && current(this, slot, uid)) {
      generation++;
      list.pauseReschedule();
    } else clear();
    super.onPause();
  }

  @Override public void onFragmentDestroy() {
    updates.pause();
    clear();
    list = null;
    today = null;
    super.onFragmentDestroy();
  }

  private void invalidateMessages(long dialog, IntPredicate affected) {
    if (list == null || !resumed || uid != owner(slot)) {
      clear();
      return;
    }
    generation++;
    list.invalidateMessages(dialog, affected);
  }

  private void clear() {
    generation++;
    todaySession++;
    if (list != null) list.submit(Collections.emptyList());
    if (today != null) {
      today.stopClock();
      today.submit(uid, Collections.emptyList());
    }
  }

  private boolean checkActive(int request) {
    if (request != generation || !resumed || (todayPage ? today == null : list == null)) return false;
    if (uid == owner(slot)) return true;
    // 切号或锁定发生在异步读取期间时，清掉上次刷新留下的内容。
    clear();
    return false;
  }

  private void reload() {
    if (!checkActive(generation)) return;
    int request = ++generation;
    if (today != null) today.watchClock(clock, true);
    TaskStore store = new TaskStore(fragmentView.getContext());
    IO.execute(() -> {
      List<Item> tasks;
      try { tasks = store.all(); }
      catch (IllegalStateException e) {
        AndroidUtilities.runOnUIThread(() -> {
          if (checkActive(request)) failed(this, this::reload);
        });
        return;
      }
      if (todayPage) {
        AndroidUtilities.runOnUIThread(() -> {
          if (!checkActive(request)) return;
          IllgramToday.load(slot, uid, tasks, result -> {
            if (!checkActive(request)) return;
            if (result == null) {
              failed(this, this::reload);
              return;
            }
            today.submit(uid, result);
            today.watchClock(clock, false);
          });
        });
        return;
      }
      ArrayList<TLRPC.Message> records = new ArrayList<>();
      for (Item item : tasks) {
        records.add(item.owner == uid && item.message > 0 && owner(slot) == uid
            ? MessagesStorage.getInstance(slot).getMessage(item.dialog, item.message) : null);
      }
      AndroidUtilities.runOnUIThread(() -> {
        if (!checkActive(request)) return;
        withProfiles(slot, uid, tasks, profiles -> {
          if (!checkActive(request)) return;
          ArrayList<Row> rows = new ArrayList<>();
          for (int i = 0; i < tasks.size(); i++) {
            Item item = tasks.get(i);
            if (item.owner == uid) rows.add(row(slot, item, records.get(i), profiles.get(item.dialog)));
          }
          list.submit(rows);
        });
      });
    });
  }

  private void openItem(Item item) {
    int request = generation;
    if (!checkActive(request) || !current(this, slot, item.owner)) return;
    resolve(slot, item, row -> {
      if (checkActive(request)) jump(this, slot, item, row);
    });
  }

  private final class TodayActions implements TodayView.Actions {
    @Override public void open(TodayView.Row row) {
      if (row.owner != uid) return;
      Item item = row.item != null ? row.item : new Item(uid, row.dialog, row.message, 0, 0, false);
      openItem(item);
    }

    @Override public void later(TodayView.Row row) { choose(row, false); }
    @Override public void ignore(TodayView.Row row) { choose(row, true); }

    private boolean active() {
      return checkActive(generation) && current(IllgramTasks.this, slot, uid);
    }

    private void choose(TodayView.Row row, boolean ignore) {
      if (row.owner != uid || !active()) return;
      Context app = today.getContext().getApplicationContext();
      int session = todaySession;
      String target = TodayChoices.target(row);
      IO.execute(() -> {
        if (session != todaySession) return;
        boolean ok = IllgramToday.defer(app, row, ignore);
        AndroidUtilities.runOnUIThread(() -> {
          if (session != todaySession || !active()) return;
          if (ok) reload();
          else failed(IllgramTasks.this, () -> {
            if (!active()) return;
            TodayView.Row match = session == todaySession ? today.findTarget(target) : null;
            if (match != null) choose(match, ignore);
            else toast(IllgramTasks.this, UiText.pick("列表已更新，请重新选择。", "The list has changed. Please select an item again."));
          });
        });
      });
    }
  }

  private static String peer(MessagesController mc, long id) {
    if (id == 0) return "";
    String title = DialogObject.getDialogTitle(id > 0 ? mc.getUser(id) : mc.getChat(-id));
    return title == null ? "" : title;
  }

  // 只在 UI 线程读宿主内存缓存。缺失的私聊资料按账号批量查询，不回填全局缓存。
  private static void withProfiles(int slot, long uid, List<Item> items,
      Consumer<Map<Long, TLRPC.UserFull>> ready) {
    HashSet<Long> ids = new HashSet<>();
    if (uid != 0 && owner(slot) == uid) {
      MessagesController mc = MessagesController.getInstance(slot);
      for (Item item : items) {
        if (item.owner == uid && item.message > 0 && DialogObject.isUserDialog(item.dialog)
            && FluxHost.dialog(slot, item.dialog) && mc.getUserFull(item.dialog) == null)
          ids.add(item.dialog);
      }
    }
    if (ids.isEmpty()) {
      ready.accept(Collections.emptyMap());
      return;
    }
    MessagesStorage db = MessagesStorage.getInstance(slot);
    if (!db.getStorageQueue().postRunnable(() -> {
      Map<Long, TLRPC.UserFull> profiles = new HashMap<>();
      if (owner(slot) == uid) {
        for (TLRPC.UserFull info : db.loadUserInfos(ids)) {
          if (info != null && ids.contains(info.id)) profiles.put(info.id, info);
        }
      }
      AndroidUtilities.runOnUIThread(() -> ready.accept(profiles));
    })) ready.accept(Collections.emptyMap());
  }

  private static Row row(int slot, Item item, TLRPC.Message raw, TLRPC.UserFull local) {
    Row missing = new Row(item, "", "", 0, false);
    if (owner(slot) != item.owner || !FluxHost.dialog(slot, item.dialog)) return missing;
    MessagesController mc = MessagesController.getInstance(slot);
    if (mc.getDialog(item.dialog) == null) return Row.missingProfile(item);
    TLRPC.UserFull profile = null;
    if (item.message > 0 && DialogObject.isUserDialog(item.dialog)) {
      profile = mc.getUserFull(item.dialog);
      if (profile == null) profile = local;
      if (profile == null || profile.id != item.dialog || mc.getUser(item.dialog) == null)
        return Row.missingProfile(item);
    }
    if (!allowed(slot, item.dialog, item.message != 0, profile)) return missing;
    String chat = peer(mc, item.dialog);
    if (item.message == 0)
      return Row.legacy(item, chat);
    if (raw == null || raw.id != item.message) return missing;
    MessageObject msg = new MessageObject(slot, raw, false, false);
    if (!safe(slot, item.dialog, msg)) return missing;
    String sender = peer(mc, msg.getSenderId());
    String text = raw.message;
    if (text == null || text.trim().isEmpty()) text = UiText.pick("查看原消息", "View original message");
    if (LaunchActivity.instance == null) return missing;
    if (NativeMenu.hidePreviews(LaunchActivity.instance)) text = UiText.pick("已隐藏消息预览", "Message preview hidden");
    return new Row(item, text, sender.isEmpty() ? chat : sender, raw.date * 1000L, true);
  }

  static void resolve(int slot, Item item, Consumer<Row> ready) {
    IO.execute(() -> {
      TLRPC.Message raw = readOriginal(slot, item);
      AndroidUtilities.runOnUIThread(() -> withProfiles(slot, item.owner, Collections.singletonList(item),
          profiles -> ready.accept(row(slot, item, raw, profiles.get(item.dialog)))));
    });
  }

  public static void openReminder(LaunchActivity activity, Item item) {
    int request = ++reminderRequest;
    Context app = activity.getApplicationContext();
    BaseFragment page = LaunchActivity.getLastFragmentIncludeMainTabs();
    if (page == null || page.getParentActivity() != activity) {
      IllgramTaskReceiver.restoreForAccount(app, item);
      return;
    }
    long selected = owner(page.getCurrentAccount());
    if (item.owner != selected) {
      IllgramTaskReceiver.restoreForAccount(app, item);
      if (selected != 0)
        toast(page, UiText.pick("请切换到创建待办的账号", "Switch to the account that created this task"));
      return;
    }
    openCurrentReminder(app, page, item, request);
  }

  // LaunchActivity 领取票据后仍要异步读取消息。下一次点击使旧定位和重试失效。
  private static int reminderRequest;

  static void supersedeReminderLookup() { reminderRequest++; }

  private static TLRPC.Message readOriginal(int slot, Item item) {
    return item.message > 0 && owner(slot) == item.owner
        ? MessagesStorage.getInstance(slot).getMessage(item.dialog, item.message) : null;
  }

  private static boolean reminderActive(BaseFragment page, int slot, Item item, int request) {
    return request == reminderRequest && !ApplicationLoader.mainInterfacePaused
        && !page.isPaused() && current(page, slot, item.owner);
  }

  private static void openCurrentReminder(Context app, BaseFragment page, Item item, int request) {
    int slot = page.getCurrentAccount();
    if (!reminderActive(page, slot, item, request)) {
      IllgramTaskReceiver.restoreForAccount(app, item);
      return;
    }
    withProfiles(slot, item.owner, Collections.singletonList(item), profiles -> {
      if (!reminderActive(page, slot, item, request))
        IllgramTaskReceiver.restoreForAccount(app, item);
      else readReminder(app, page, slot, item, request, profiles.get(item.dialog));
    });
  }

  private static void readReminder(Context app, BaseFragment page, int slot, Item item, int request,
      TLRPC.UserFull local) {
    IO.execute(() -> {
      try {
        TaskStore store = new TaskStore(app);
        if (store.currentReminder(item)) {
          TLRPC.Message raw = readOriginal(slot, item);
          // 取原文期间可能刚好完成、改期或删除。复核仍在后台队列执行。
          if (store.currentReminder(item)) {
            AndroidUtilities.runOnUIThread(() -> {
              if (!reminderActive(page, slot, item, request)) {
                IllgramTaskReceiver.restoreForAccount(app, item);
                return;
              }
              Row target = row(slot, item, raw, local);
              if (target.missingProfile) IllgramTaskReceiver.restoreForAccount(app, item);
              jump(page, slot, item, target);
            });
            return;
          }
        }
      } catch (RuntimeException error) {
        AndroidUtilities.runOnUIThread(() -> {
          if (reminderActive(page, slot, item, request))
            failed(page, () -> openCurrentReminder(app, page, item, request));
          else IllgramTaskReceiver.restoreForAccount(app, item);
        });
        return;
      }
      AndroidUtilities.runOnUIThread(() -> {
        if (reminderActive(page, slot, item, request))
          toast(page, UiText.pick("这条待办已失效", "This task is no longer available"));
      });
    });
  }

  private static void jump(BaseFragment page, int slot, Item item, Row row) {
    if (!current(page, slot, item.owner)) return;
    if (row.missingProfile) { toast(page, row.title); return; }
    if (!row.available) { unavailable(page); return; }
    Bundle args = new Bundle();
    args.putLong(item.dialog < 0 ? "chat_id" : "user_id", Math.abs(item.dialog));
    if (item.message > 0) args.putInt("message_id", item.message);
    if (MessagesController.getInstance(slot).checkCanOpenChat(args, page))
      page.presentFragment(new ChatActivity(args));
  }

  private static void toast(BaseFragment page, String text) {
    if (page.getParentActivity() != null) Toast.makeText(page.getParentActivity(), text, Toast.LENGTH_SHORT).show();
  }

  private static void unavailable(BaseFragment page) {
    toast(page, UiText.pick("原消息已删除或无权查看", "Message deleted or inaccessible"));
  }

  @Override public void open(Row row) { openItem(row.item); }
  @Override public void done(Row row) { update(row, s -> s.toggle(row.item)); }
  @Override public void due(Row row, long when) { update(row, s -> s.due(row.item, when)); }
  @Override public void remove(Row row) { update(row, s -> s.remove(row.item)); }

  private void update(Row row, Edit edit) {
    if (!resumed || row.item.owner != uid) return;
    save(this, slot, row.item, edit, this::reload, () -> update(row, edit));
  }
}
