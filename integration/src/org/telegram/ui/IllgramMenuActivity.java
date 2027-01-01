// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import org.fluxgram.ui.UiText;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import org.fluxgram.ui.NativeMenu;
import org.fluxgram.ui.command.CommandPanel;
import org.fluxgram.ui.command.CommandRoute;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.ItemOptions;

/** 新设置页与旧宿主共用账号归属检查和原确认弹窗。 */
public class IllgramMenuActivity extends BaseFragment {
  /** Available only in an Android host that supplies the matching local chat UI. */
  public interface PrivateCopies {
    void openPrivateCopies(IllgramMenuActivity page);
  }

  protected final boolean allowPrivateCopies() {
    Activity activity = getParentActivity();
    return area == NativeMenu.Area.EXTRAS && activity != null && activity.hasWindowFocus()
        && getVisibleDialog() == null && sameOwner(activity);
  }

  boolean ownsPrivateDialog(AlertDialog prompt) {
    Activity activity = getParentActivity();
    return area == NativeMenu.Area.EXTRAS && activity != null && prompt.isShowing()
        && getVisibleDialog() == prompt && sameOwner(activity);
  }

  boolean canFinishEnabling() {
    Activity activity = getParentActivity();
    return area == NativeMenu.Area.EXTRAS && activity != null && sameOwner(activity)
        && (getVisibleDialog() == null || !getVisibleDialog().isShowing());
  }

  private final NativeMenu.Area area;
  private final WeakReference<BaseFragment> origin;
  private final int slot;
  private final long owner;

  protected IllgramMenuActivity(BaseFragment settings) {
    this(NativeMenu.Area.EXTRAS, settings);
  }

  private IllgramMenuActivity(NativeMenu.Area area, BaseFragment source) {
    this.area = area;
    origin = new WeakReference<>(source);
    slot = source.getCurrentAccount();
    owner = area == NativeMenu.Area.EXTRAS ? identity() : 0;
  }

  private long identity() {
    if (slot != UserConfig.selectedAccount || !FluxHost.account(slot)) return 0;
    long uid = UserConfig.getInstance(slot).getClientUserId();
    return ConnectionsManager.getInstance(slot).isTestBackend() ? -uid : uid;
  }

  static void prepend(DialogsActivity parent, ItemOptions options, boolean dark) {
    Context context = parent.getParentActivity();
    if (context == null) return;
    // 已安装原生设置页的宿主即使保留旧调用也不会出现重复入口。
    if (context.getApplicationContext() instanceof PrivateCopies) return;
    // ItemOptions can remain attached for the duration of its dismissal animation.
    boolean[] handled = {false};
    options.addView(NativeMenu.entries(context, dark, area -> {
      if (handled[0]) return;
      handled[0] = true;
      options.dismiss();
      if (parent.getParentActivity() == context)
        parent.presentFragment(new IllgramMenuActivity(area, parent));
    }));
    options.addGap();
  }

  @Override
  public View createView(Context context) {
    actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back);
    actionBar.setBackButtonContentDescription(UiText.pick("返回", "Back"));
    actionBar.setTitle(area.displayTitle());
    actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
      @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
    });
    boolean isolated = area == NativeMenu.Area.AI && CommandPanel.isolatedAvailable(context);
    return fragmentView = NativeMenu.panel(context, area, Theme.isCurrentThemeDark(), isolated, target -> {
      if (!current(context)) return;
      if (target == NativeMenu.Target.BACKGROUND) {
        showBackground(context);
        return;
      }
      if (target == NativeMenu.Target.COMMAND) {
        BaseFragment source = origin.get();
        DialogsActivity from = source instanceof DialogsActivity ? (DialogsActivity) source : null;
        if (!isolated || !NativeMenu.consoleEnabled(context)) return;
        if (from == null || from.getCurrentAccount() != getCurrentAccount()
            || getCurrentAccount() != UserConfig.selectedAccount || !FluxHost.account(getCurrentAccount())) {
          Toast.makeText(context, UiText.pick("当前账号不可用，请回到聊天列表重新选择账号。", "Account unavailable. Go back to Chats and select an account again."), Toast.LENGTH_SHORT).show();
          return;
        }
        if (!presentFragment(new IllgramCommandActivity(from), true))
          Toast.makeText(context, UiText.pick("未能打开指令页，请核对当前账号和测试包。", "Can’t open commands. Check the current account and test build."), Toast.LENGTH_SHORT).show();
        return;
      }
      openWorkspace(target);
    }, context.getApplicationContext() instanceof PrivateCopies ? () -> {
      if (allowPrivateCopies()) ((PrivateCopies) context.getApplicationContext()).openPrivateCopies(this);
    } : null);
  }

  private boolean current(Context context) {
    return !isPaused() && !isFinishing() && getParentActivity() == context
        && getParentLayout() != null && getParentLayout().getLastFragment() == this
        && !getParentLayout().isSwipeInProgress() && !getParentLayout().isTransitionAnimationInProgress();
  }

  protected final boolean sameOwner(Context context) {
    Activity activity = getParentActivity();
    BaseFragment from = origin.get();
    return current(context) && activity != null && activity == LaunchActivity.instance
        && !activity.isFinishing() && !activity.isDestroyed()
        && !SharedConfig.appLocked && !SharedConfig.isWaitingForPasscodeEnter
        && from != null && from.getCurrentAccount() == slot && getCurrentAccount() == slot
        && owner != 0 && owner == identity();
  }

  protected final void openSection(Context context, NativeMenu.Target target) {
    if (!sameOwner(context) || getVisibleDialog() != null) return;
    if (target == NativeMenu.Target.BACKGROUND) showBackground(context);
    else openWorkspace(target);
  }

  protected boolean openLocalPage(NativeMenu.Target target) { return false; }

  private void openWorkspace(NativeMenu.Target target) {
    if (target == null || target == NativeMenu.Target.COMMAND || target == NativeMenu.Target.BACKGROUND) return;
    if (openLocalPage(target)) return;
    presentFragment(new FluxgramActivity(target));
  }

  private void showBackground(Context context) {
    Activity activity = getParentActivity();
    if (area != NativeMenu.Area.EXTRAS || getVisibleDialog() != null
        || activity == null || !activity.hasWindowFocus()) return;
    if (!sameOwner(context)) {
      Toast.makeText(context, UiText.pick("请回到聊天列表重新选择账号。", "Go back to Chats and select an account again."), Toast.LENGTH_SHORT).show();
      return;
    }
    AlertDialog prompt = new BackgroundDialog(context);
    prompt.setTitle(NativeMenu.Target.BACKGROUND.displayLabel());
    prompt.setMessage(BackgroundStatus.describe(context, slot));
    if (!sameOwner(context) || !activity.hasWindowFocus()) return;
    // A covering sheet can intercept showDialog without giving this page ownership.
    if (showDialog(prompt) == null || getVisibleDialog() != prompt) {
      if (getVisibleDialog() == prompt) setVisibleDialog(null);
      if (prompt.isShowing()) prompt.dismiss();
      Toast.makeText(context, UiText.pick("无法显示检查结果，请稍后重试。", "Can’t display results. Try again later."), Toast.LENGTH_SHORT).show();
    }
  }

  // The dialog owns window focus while the activity behind it is unfocused.
  private final class BackgroundDialog extends AlertDialog {
    private final Context ownerContext;
    private boolean focused, expired;

    BackgroundDialog(Context context) {
      super(context, AlertDialog.ALERT_TYPE_MESSAGE);
      ownerContext = context;
      setDismissDialogByButtons(false);
      setNegativeButton(UiText.pick("关闭", "Close"), (dialog, which) -> close());
      setPositiveButton(UiText.pick("打开应用内通知设置", "Open in-app notification settings"), (dialog, which) -> {
        if (dialog != this || !active() || !focused) return;
        expired = true;
        BaseFragment next = CommandDestinations.page(CommandRoute.NOTIFICATIONS, slot);
        boolean allowed = sameOwner(context) && focused && isShowing() && getVisibleDialog() == this;
        close();
        if (!allowed || !sameOwner(context)) return;
        if (next == null || (!presentFragment(next) && next.getParentLayout() == null))
          Toast.makeText(context, UiText.pick("无法打开通知设置，请从应用设置进入。", "Can’t open notification settings. Use app settings instead."), Toast.LENGTH_SHORT).show();
      });
    }

    private boolean active() {
      if (expired || !isShowing()) return false;
      if (getVisibleDialog() == this && sameOwner(ownerContext)) return true;
      close();
      return false;
    }

    void close() {
      expired = true;
      focused = false;
      if (isShowing()) dismiss();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
      super.onWindowFocusChanged(hasFocus);
      // The notification shade can briefly take focus without pausing this page.
      focused = active() && hasFocus;
    }
  }

  private void closeBackground() {
    if (getVisibleDialog() instanceof BackgroundDialog) {
      ((BackgroundDialog) getVisibleDialog()).close();
      setVisibleDialog(null);
    }
  }

  @Override public void onPause() { closeBackground(); super.onPause(); }
  @Override public void onFragmentDestroy() { closeBackground(); super.onFragmentDestroy(); }
  @Override public void prepareFragmentToSlide(boolean topFragment, boolean beginSlide) {
    if (topFragment && beginSlide) closeBackground();
    super.prepareFragmentToSlide(topFragment, beginSlide);
  }
}
