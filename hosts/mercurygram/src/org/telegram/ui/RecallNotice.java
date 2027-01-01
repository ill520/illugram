// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;

import org.fluxgram.ui.SettingsRegistry;
import org.fluxgram.ui.UiText;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.UItem;

/** 首次说明随设置列表滚动，所有决定均交给原账号的防撤回设置处理。 */
public final class RecallNotice {
  private RecallNotice() {}

  static String enabledText() {
    boolean zh = "zh".equals(UiText.locale().getLanguage());
    return String.format(UiText.pick("防撤回已开启，副本仅加密保存在本机，可在 %1$s → %2$s 中关闭。", "Copies of deleted messages and edits are encrypted on this device only. Turn this off in %1$s → %2$s."),
        SettingsRegistry.pageTitle(zh), SettingsRegistry.RECALL.title(zh));
  }

  public static void add(ArrayList<UItem> items, IllgramMenuActivity page, Runnable refresh) {
    Context context = page.getParentActivity();
    if (context == null) return;
    RecallSettings.State state = RecallSettings.notice(page.getCurrentAccount());
    if (state == null) return;
    boolean enabled = RecallSettings.autoEnabled(state);
    boolean[] seen = {false};
    LinearLayout card = new LinearLayout(context) {
      private boolean posted;

      @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
        super.dispatchDraw(canvas);
        if (!enabled || posted || !fullyVisible(page, this)) return;
        // 仅在说明完整绘出后记一次。列表预绑定、离页和旧账号的回调均不消费提示。
        posted = true;
        post(() -> {
          if (fullyVisible(page, this) && RecallSettings.autoEnabled(state))
            seen[0] = RecallSettings.dismissNotice(state);
        });
      }
    };
    card.setOrientation(LinearLayout.VERTICAL);
    card.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite, page.getResourceProvider()));
    int side = AndroidUtilities.dp(12);
    card.setPadding(side, AndroidUtilities.dp(6), side, AndroidUtilities.dp(6));

    LinearLayout header = new LinearLayout(context);
    TextView text = new TextView(context);
    text.setTextSize(15);
    text.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, page.getResourceProvider()));
    int inset = AndroidUtilities.dp(8);
    text.setPadding(inset, inset, inset, inset);
    text.setText(enabled ? enabledText()
        : UiText.pick("要开启防撤回和编辑记录吗？副本仅加密保存在本机。", "Keep deleted messages and edit history? Copies are encrypted and stored only on this device."));
    header.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    Runnable keep = () -> {
      if (current(page, card) && (seen[0] || RecallSettings.dismissNotice(state))) refresh.run();
    };
    Button close = button(page, "×", keep);
    close.setTextSize(22);
    close.setContentDescription(UiText.pick("关闭提示", "Dismiss notice"));
    header.addView(close, AndroidUtilities.dp(48), ViewGroup.LayoutParams.WRAP_CONTENT);
    card.addView(header);

    if (!enabled) {
      LinearLayout actions = new LinearLayout(context);
      Button all = button(page, UiText.pick("全部打开", "Enable all"), () -> {
        // 保持现状只记录选择，不改六项。旧卡片退场期间不能再据空设置开启。
        if (current(page, card) && RecallSettings.notice(page.getCurrentAccount()) != null)
          RecallSettings.enableAll(state, page::allowPrivateCopies, refresh);
      });
      Button unchanged = button(page, UiText.pick("保持现状", "Keep current"), keep);
      Button choose = button(page, UiText.pick("逐项选择", "Choose individually"), () -> {
        if (!current(page, card) || !RecallSettings.dismissNotice(state)) return;
        refresh.run();
        RecallSettings.show(page);
      });
      // 窄屏或放大字体时逐行排列，避免把动作文字截断。
      android.content.res.Configuration config = context.getResources().getConfiguration();
      boolean stack = config.screenWidthDp < (UiText.locale() == java.util.Locale.ENGLISH ? 480 : 320) * config.fontScale;
      actions.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
      for (Button action : new Button[]{all, unchanged, choose}) {
        actions.addView(action, new LinearLayout.LayoutParams(stack ? ViewGroup.LayoutParams.MATCH_PARENT : 0,
            ViewGroup.LayoutParams.WRAP_CONTENT, stack ? 0 : 1));
      }
      card.addView(actions);
    }
    items.add(UItem.asCustom(card, ViewGroup.LayoutParams.WRAP_CONTENT));
  }

  private static boolean fullyVisible(IllgramMenuActivity page, LinearLayout card) {
    android.graphics.Rect rect = new android.graphics.Rect();
    return current(page, card) && card.hasWindowFocus() && card.getAlpha() > 0
        && card.getGlobalVisibleRect(rect) && rect.width() >= card.getWidth() && rect.height() >= card.getHeight();
  }

  private static boolean current(IllgramMenuActivity page, LinearLayout card) {
    return card.isAttachedToWindow() && card.isShown() && card.getContext() == page.getParentActivity()
        && page.allowPrivateCopies();
  }

  private static Button button(IllgramMenuActivity page, String label, Runnable click) {
    Button button = new Button(page.getParentActivity(), null, android.R.attr.borderlessButtonStyle);
    button.setBackground(Theme.createSelectorDrawable(
        Theme.getColor(Theme.key_listSelector, page.getResourceProvider()), Theme.RIPPLE_MASK_ALL));
    button.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText, page.getResourceProvider()));
    button.setAllCaps(false);
    button.setSingleLine(false);
    button.setTextSize(14);
    button.setText(label);
    button.setGravity(Gravity.CENTER);
    button.setMinWidth(0);
    button.setMinHeight(AndroidUtilities.dp(48));
    int pad = AndroidUtilities.dp(6);
    button.setPadding(pad, pad, pad, pad);
    button.setOnClickListener(v -> click.run());
    return button;
  }
}
