// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import org.fluxgram.ui.UiText;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.view.View;
import java.lang.ref.WeakReference;
import org.fluxgram.ui.NativeMenu;
import org.fluxgram.ui.command.CommandPanel;
import org.fluxgram.ui.command.CommandRoute;
import org.telegram.messenger.FlagSecureReason;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AlertsCreator;

/** Navigation only. Account metadata is checked here and never passed to the model. */
public final class IllgramCommandActivity extends BaseFragment
    implements CommandPanel.Host, NotificationCenter.NotificationCenterDelegate {
  private final WeakReference<DialogsActivity> source;
  private final int slot;
  private final long owner;
  private FlagSecureReason secure;
  private CommandPanel panel;
  private Runnable unsubscribe;
  private boolean resumed, revoked;
  private Object chooser;

  IllgramCommandActivity(DialogsActivity origin) {
    source = new WeakReference<>(origin);
    slot = origin.getCurrentAccount();
    owner = identity(slot);
  }

  private static long identity(int slot) {
    if (slot != UserConfig.selectedAccount || !FluxHost.account(slot)) return 0;
    long uid = UserConfig.getInstance(slot).getClientUserId();
    return ConnectionsManager.getInstance(slot).isTestBackend() ? -uid : uid;
  }

  @Override public boolean onFragmentCreate() {
    // ActionBarLayout checks this before assigning the new page a parent.
    Activity activity = LaunchActivity.instance;
    return super.onFragmentCreate() && !revoked && getCurrentAccount() == slot
        && allowed(activity) && CommandPanel.isolatedAvailable(activity);
  }

  @Override public View createView(Context context) {
    if (panel != null) panel.clearSession();
    actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back);
    actionBar.setBackButtonContentDescription(UiText.pick("返回", "Back"));
    actionBar.setTitle(UiText.pick("模型与指令", "Model and commands"));
    actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
      @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
    });
    panel = new CommandPanel(context, Theme.isCurrentThemeDark(), this);
    return fragmentView = panel;
  }

  private boolean allowed(Activity activity) {
    return activity != null && activity == LaunchActivity.instance && !activity.isFinishing()
        && !activity.isDestroyed() && !SharedConfig.appLocked && !SharedConfig.isWaitingForPasscodeEnter
        && NativeMenu.consoleEnabled(activity) && owner != 0 && owner == identity(slot);
  }

  private boolean current() {
    return resumed && !revoked && !isPaused() && !isFinishing() && getCurrentAccount() == slot
        && allowed(getParentActivity()) && getParentLayout() != null
        && getParentLayout().getLastFragment() == this && !getParentLayout().isSwipeInProgress()
        && !getParentLayout().isTransitionAnimationInProgress();
  }

  @Override public boolean active() {
    return current() && getParentActivity().hasWindowFocus() && getVisibleDialog() == null
        && panel != null && panel.isShown() && panel.isAttachedToWindow();
  }

  @Override public void onResume() {
    super.onResume();
    Activity activity = getParentActivity();
    boolean alreadyResumed = resumed;
    resumed = true;
    if (revoked || getCurrentAccount() != slot || !allowed(activity)) {
      revoke();
      return;
    }
    if (alreadyResumed) return;
    secure = new FlagSecureReason(activity.getWindow(), () -> true);
    secure.attach();
    NotificationCenter.getInstance(slot).updateObserver(true, this, NotificationCenter.appDidLogout);
    unsubscribe = NativeMenu.watchConsole(activity, this::revoke);
  }

  private void revoke() {
    revoked = true;
    chooser = null;
    if (panel != null) panel.clearSession();
    if (getVisibleDialog() != null) getVisibleDialog().dismiss();
    closeIfRevoked();
  }

  // onResume can run while the host is still swapping its two navigation containers.
  // Invalidate synchronously, but only pop this exact view after the host has settled.
  private void closeIfRevoked() {
    CommandPanel expected = panel;
    if (!revoked || expected == null || !resumed) return;
    expected.post(() -> {
      if (panel != expected || !resumed || isPaused() || isFinishing()
          || !expected.isAttachedToWindow() || getParentLayout() == null
          || getParentLayout().getLastFragment() != this || getParentLayout().isSwipeInProgress()
          || getParentLayout().isTransitionAnimationInProgress()) return;
      Activity activity = getParentActivity();
      if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) finishFragment();
    });
  }

  @Override public void onBecomeFullyVisible() {
    super.onBecomeFullyVisible();
    closeIfRevoked();
  }

  @Override public void didReceivedNotification(int id, int account, Object... args) {
    if (id == NotificationCenter.appDidLogout && account == slot) revoke();
  }

  private void release() {
    resumed = false;
    chooser = null;
    if (panel != null) panel.clearSession();
    if (unsubscribe != null) {
      unsubscribe.run();
      unsubscribe = null;
      NotificationCenter.getInstance(slot).updateObserver(false, this, NotificationCenter.appDidLogout);
    }
    if (secure != null) {
      secure.detach();
      secure = null;
    }
  }

  @Override public void onPause() { release(); super.onPause(); }

  @Override public void prepareFragmentToSlide(boolean topFragment, boolean beginSlide) {
    if (topFragment && beginSlide && panel != null) panel.clearSession();
    super.prepareFragmentToSlide(topFragment, beginSlide);
    if (topFragment && !beginSlide) closeIfRevoked();
  }

  @Override public void onFragmentDestroy() {
    release();
    panel = null;
    super.onFragmentDestroy();
  }

  @Override public String open(CommandRoute route) {
    if (!active()) return UiText.pick("请回到当前账号重新确认。", "Return to this account and confirm again.");
    if (route == CommandRoute.ACCOUNT) return chooseAccount();
    if (route == CommandRoute.SEARCH || route == CommandRoute.CHAT_LIST) return returnToChats(route);
    BaseFragment next = CommandDestinations.page(route, slot);
    if (next == null) return UiText.pick("当前账号无法打开这个页面，请使用原生入口查看原因。", "This account can’t open that page. Try the original menu for details.");
    if (!active()) return UiText.pick("当前页面已改变，操作已取消。", "Page changed. Action canceled.");
    if (!presentFragment(next, true) && next.getParentLayout() == null)
      return UiText.pick("未能打开页面，请从聊天列表重新进入。", "Can’t open page. Try again from Chats.");
    return null;
  }

  private String returnToChats(CommandRoute route) {
    Activity activity = getParentActivity();
    DialogsActivity original = source.get();
    BaseFragment behind = getParentLayout().getBackgroundFragment();
    if (behind instanceof MainTabsActivity) behind = ((MainTabsActivity) behind).getCurrentVisibleFragment();
    if (original == null || behind != original || original.getCurrentAccount() != slot || !original.isMainDialogList()
        || original.isArchive() || original.isCommunity() || !finishFragment(false))
      return UiText.pick("请先回到主聊天列表。", "Return to the main chat list first.");
    if (route == CommandRoute.SEARCH && allowed(activity)
        && LaunchActivity.getLastFragmentIncludeMainTabs() == original && !original.isPaused()
        && original.getParentActivity() == activity && original.getActionBar() != null
        && !original.getActionBar().isSearchFieldVisible()) {
      original.search("", true);
    }
    return null;
  }

  private String chooseAccount() {
    LaunchActivity activity = LaunchActivity.instance;
    Object decision = new Object();
    Dialog picker = AlertsCreator.createAccountSelectDialog(activity, selected -> {
      if (chooser != decision) return;
      chooser = null;
      // The native picker removes its dismiss listener before invoking this callback.
      setVisibleDialog(null);
      if (!current() || selected == slot || !FluxHost.account(selected)
          || !UserConfig.getInstance(selected).isClientActivated()) return;
      revoke();
      activity.switchToAccount(selected, true);
    });
    if (picker == null) return UiText.pick("当前没有其他可切换的账号。", "No other accounts available.");
    chooser = decision;
    if (showDialog(picker) == null) {
      chooser = null;
      if (getVisibleDialog() == picker) setVisibleDialog(null);
      return UiText.pick("暂时无法打开账号选择，请稍后再试。", "Can’t open account selection. Try again later.");
    }
    return null;
  }

  @Override protected void onDialogDismiss(Dialog dialog) {
    if (getVisibleDialog() == dialog) chooser = null;
    super.onDialogDismiss(dialog);
  }
}
