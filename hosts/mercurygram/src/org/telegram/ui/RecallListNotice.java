// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Set;
import java.util.function.BooleanSupplier;

import it.belloworld.mercurygram.ui.MercurygramSettingsActivity;
import org.fluxgram.ui.UiText;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BlockingUpdateView;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.TermsOfServiceView;
import org.telegram.ui.Stories.recorder.HintView2;

/** 每次进入主聊天列表只尝试一次。自动开启可能稍后完成，收到写入通知再读配置。 */
final class RecallListNotice implements PrivateRecalls.Listener {
  private final DialogsActivity page;
  private final View compose;
  private final BooleanSupplier clear;
  private final int slot;
  private final long owner;
  private final Runnable attempt = this::show;
  private Bulletin bulletin;
  private boolean stopped, shown, open;

  private RecallListNotice(DialogsActivity page, View compose, BooleanSupplier clear) {
    this.page = page;
    this.compose = compose;
    this.clear = clear;
    slot = page.getCurrentAccount();
    owner = UserConfig.getInstance(slot).getClientUserId();
  }

  static RecallListNotice start(DialogsActivity page, View compose, BooleanSupplier clear) {
    RecallListNotice notice = new RecallListNotice(page, compose, clear);
    PrivateRecalls.observe(notice);
    AndroidUtilities.runOnUIThread(notice.attempt, 500);
    return notice;
  }

  @Override public void reset(int account, long peer, Set<Integer> ids) {
    if (!stopped && account == slot && peer == 0 && bulletin == null) {
      AndroidUtilities.cancelRunOnUIThread(attempt);
      AndroidUtilities.runOnUIThread(attempt, 500);
    }
  }

  void stop() {
    stopped = true;
    PrivateRecalls.detach(this);
    AndroidUtilities.cancelRunOnUIThread(attempt);
    if (bulletin != null && bulletin.isShowing()) bulletin.hide(false, 0);
  }

  // 同一窗口内的引导层也可能持有焦点，不能只判断 hasWindowFocus。
  private static boolean overlay(View view, View own) {
    if (view == own || view.getVisibility() != View.VISIBLE || view.getAlpha() == 0) return false;
    if (view instanceof BlockingUpdateView || view instanceof TermsOfServiceView
        || view instanceof Bulletin.Layout || view instanceof HintView2 && ((HintView2) view).isShowing()
        || view instanceof UpdateLayoutWrapper && ((UpdateLayoutWrapper) view).isUpdateLayoutVisible()) return true;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++)
        if (overlay(group.getChildAt(i), own)) return true;
    }
    return false;
  }

  private boolean ready(Bulletin own) {
    LaunchActivity activity = LaunchActivity.instance;
    BaseFragment top = LaunchActivity.getLastFragment();
    return !stopped && owner > 0 && slot == page.getCurrentAccount() && slot == UserConfig.selectedAccount
        && UserConfig.getInstance(slot).getClientUserId() == owner && !page.isPaused() && clear.getAsBoolean()
        && activity != null && page.getParentActivity() == activity && !activity.isFinishing() && !activity.isDestroyed()
        && activity.hasWindowFocus() && activity.visibleDialogs.isEmpty() && top != null
        && LaunchActivity.getLastFragmentIncludeMainTabs() == page && page.getParentLayout() != null
        && !page.getParentLayout().isSwipeInProgress() && !page.getParentLayout().isTransitionAnimationInProgress()
        && top.getVisibleDialog() == null && page.getVisibleDialog() == null
        && !BaseFragment.hasSheets(top) && !BaseFragment.hasSheets(page)
        && page.getFragmentView() != null && page.getFragmentView().isShown()
        && page.getBulletinDelegate() != null && Bulletin.getVisibleBulletin() == own
        && !overlay(activity.getWindow().getDecorView(), own == null ? null : own.getLayout());
  }

  private static boolean aboveFirstRow(Rect area, ViewGroup list) {
    Rect first = null;
    for (int i = 0; i < list.getChildCount(); i++) {
      View row = list.getChildAt(i);
      Rect rect = new Rect();
      if (row.isShown() && row.getGlobalVisibleRect(rect) && (first == null || rect.top < first.top)) first = rect;
    }
    return first == null || area.top >= first.bottom;
  }

  static boolean fits(View banner, ViewGroup list, View compose) {
    Rect area = new Rect(), button = new Rect();
    return banner.isAttachedToWindow() && banner.isShown() && banner.getAlpha() > 0
        && banner.getGlobalVisibleRect(area) && area.width() >= banner.getWidth() && area.height() >= banner.getHeight()
        && aboveFirstRow(area, list) && (compose == null || !compose.isShown()
        || !compose.getGlobalVisibleRect(button) || !Rect.intersects(area, button));
  }

  private void show() {
    if (stopped || bulletin != null) return;
    RecallSettings.State state = RecallSettings.notice(slot);
    if (state == null) return;
    PrivateRecalls.detach(this);
    if (!RecallSettings.listPending(state) || !ready(null)) return;
    FrameLayout container = page.getBulletinLayoutContainer();
    if (container == null || !container.isShown()) return;
    boolean automatic = RecallSettings.autoEnabled(state);
    String label = automatic ? RecallNotice.enabledText()
        : UiText.pick("可以开启防撤回了，点这里选择", "You can now keep deleted messages. Tap here to choose.");
    Bulletin.Layout banner = new Bulletin.Layout(container.getContext(), page.getResourceProvider()) {
      @Override protected CharSequence getAccessibilityText() { return label; }
    };
    LinearLayout row = new LinearLayout(container.getContext());
    row.setGravity(Gravity.CENTER_VERTICAL);
    int color = Theme.getColor(Theme.key_undo_infoColor, page.getResourceProvider());
    TextView body = new TextView(row.getContext());
    body.setTextColor(color);
    body.setTextSize(15);
    body.setText(label);
    body.setGravity(Gravity.CENTER_VERTICAL);
    body.setMinHeight(AndroidUtilities.dp(48));
    row.addView(body, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    Button close = new Button(row.getContext(), null, android.R.attr.borderlessButtonStyle);
    close.setTextColor(color);
    close.setTextSize(22);
    close.setText("×");
    close.setPadding(0, 0, 0, 0);
    close.setContentDescription(UiText.pick("关闭提示", "Dismiss notice"));
    row.addView(close, AndroidUtilities.dp(48), AndroidUtilities.dp(48));
    banner.addView(row, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    // 先用实际字体测量。首行空间不够时不入场，避免小屏横向遮挡。
    Rect area = new Rect();
    if (!container.getGlobalVisibleRect(area)) return;
    banner.measure(View.MeasureSpec.makeMeasureSpec(area.width(), View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
    area.bottom -= page.getBulletinDelegate().getBottomOffset(0);
    area.top = area.bottom - banner.getMeasuredHeight();
    if (area.top < 0 || !aboveFirstRow(area, page.getListView())) return;
    bulletin = Bulletin.make(page, banner, 8000);
    close.setOnClickListener(v -> bulletin.hide());
    if (!automatic) body.setOnClickListener(v -> {
      if (!shown || !ready(bulletin) || !state.current()) return;
      open = true;
      bulletin.hide();
    });
    banner.addCallback(new Bulletin.Layout.Callback() {
      @Override public void onEnterTransitionEnd(Bulletin.Layout layout) {
        // onShow 发生在入场动画之前；位置稳定后再确认整个提示已经呈现。
        layout.postOnAnimation(() -> {
          if (!bulletin.isShowing()) return;
          shown = ready(bulletin) && fits(layout, page.getListView(), compose)
              && RecallSettings.markListShown(state);
          if (!shown) bulletin.hide(false, 0);
        });
      }

      @Override public void onDetach(Bulletin.Layout layout) {
        if (!open) return;
        open = false;
        AndroidUtilities.runOnUIThread(() -> {
          if (layout.isAttachedToWindow() || !ready(null) || !state.current() || RecallSettings.notice(slot) == null) return;
          if (!page.presentFragment(new MercurygramSettingsActivity(page)))
            Toast.makeText(page.getParentActivity(), UiText.pick("请从 illugram 设置选择防撤回选项。", "Open illugram Settings to choose how to keep deleted messages."), Toast.LENGTH_LONG).show();
        });
      }
    });
    bulletin.show();
  }
}
