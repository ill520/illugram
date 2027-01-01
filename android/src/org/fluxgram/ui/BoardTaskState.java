// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.view.Gravity;
import android.view.View;
import android.widget.TextView;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;

/** 一次刷新内只报告一次故障。未知状态不能当作未勾选，也不能用于确认操作。 */
final class BoardTaskState {
  private final Desk desk;
  private final TextView retry;

  BoardTaskState(Board board, Desk desk, int color) {
    this.desk = desk;
    retry = board.text(UiText.pick("待办读取失败，点此重试", "Couldn’t load tasks. Tap to retry."), 15, color, true);
    retry.setVisibility(View.GONE);
    retry.setMinHeight(board.dp(48));
    retry.setMaxLines(3);
    retry.setGravity(Gravity.CENTER);
    retry.setFocusable(true);
    retry.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    retry.setOnClickListener(v -> board.changed());
    board.addView(retry, Board.LayoutParams.MATCH_PARENT, Board.LayoutParams.WRAP_CONTENT);
  }

  void refresh() { retry.setVisibility(View.GONE); }
  boolean failed() { return retry.getVisibility() == View.VISIBLE; }
  void showRetry() { retry.setVisibility(View.VISIBLE); }

  Boolean read(Chat chat) {
    if (failed()) return null;
    try {
      return desk.marked(chat);
    } catch (IllegalStateException unavailable) {
      showRetry();
      return null;
    }
  }
}
