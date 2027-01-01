// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.Context;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import java.util.List;
import org.fluxgram.core.Desk.Chat;

/** 触摸、按键和无障碍操作都须核对按下时的聊天，不能只看列表位置。 */
final class BoardChatList extends ListView {
  interface Target {
    boolean matches(Chat chat);
  }

  interface Factory {
    Row create(Chat chat);
  }

  private final Runnable staleRow;
  private final List<Chat> visible;
  private final Factory factory;
  private final Rows rows = new Rows();
  private long rowVersion, queryVersion, appliedQueryVersion;

  BoardChatList(Context context, View header, List<Chat> visible, Factory factory, Runnable staleRow) {
    super(context);
    this.visible = visible;
    this.factory = factory;
    this.staleRow = staleRow;
    addHeaderView(header, null, false);
    setAdapter(rows);
  }

  long queryVersion() { return queryVersion; }
  void queryChanged() { queryVersion++; }
  void beginRows() { rowVersion++; }

  void finishRows() {
    appliedQueryVersion = queryVersion;
    rows.notifyDataSetChanged();
  }

  abstract static class Row extends LinearLayout {
    private final BoardChatList list;
    private long boundId;

    Row(BoardChatList list) {
      super(list.getContext());
      this.list = list;
    }

    abstract Target target();
    abstract void bind(Chat chat);

    @Override
    public boolean performAccessibilityAction(int action, android.os.Bundle args) {
      if (action != android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK
          && action != android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK)
        return super.performAccessibilityAction(action, args);
      int position = list.getPositionForView(this);
      if (position == ListView.INVALID_POSITION || list.boundChat(this, position, boundId) == null) {
        list.staleRow.run();
        return false;
      }
      Press previous = list.dispatch;
      list.dispatch = list.new Press(position);
      try {
        return super.performAccessibilityAction(action, args);
      } finally {
        list.dispatch = previous;
      }
    }
  }

  private final class Rows extends BaseAdapter {
    public int getCount() {
      return visible.size();
    }

    public Chat getItem(int i) {
      return visible.get(i);
    }

    public long getItemId(int i) {
      return (rowVersion << 32) | i;
    }

    public View getView(int i, View recycled, ViewGroup parent) {
      Chat c = getItem(i);
      // An accessibility service can cache a node without ever focusing it. Do not let its
      // framework view ID migrate to a different account, message, page or grant.
      Row cell = recycled instanceof Row && ((Row) recycled).target().matches(c)
          ? (Row) recycled : factory.create(c);
      cell.boundId = getItemId(i);
      cell.bind(c);
      return cell;
    }
  }

  // A delayed callback can carry the old view, or a recycled view with the old item ID.
  private Chat boundChat(View view, int position, long id) {
    // Scrolling can rebind an old result while the new query is still debouncing.
    if (appliedQueryVersion != queryVersion) return null;
    int index = position - getHeaderViewsCount();
    if (!(view instanceof Row) || index < 0 || index >= rows.getCount()) return null;
    Row cell = (Row) view;
    if (cell.boundId != rows.getItemId(index)) return null;
    // Some callers pass only a position. Check the generation whenever an adapter ID is present.
    if ((id >>> 32) != 0 && id != cell.boundId) return null;
    Chat c = rows.getItem(index);
    return cell.target().matches(c) ? c : null;
  }

  private final class Press {
    final Target target;
    boolean cancelled;

    Press(int position) {
      if (position < getHeaderViewsCount() || position >= getCount()) {
        target = null;
        return;
      }
      View child = getChildAt(position - getFirstVisiblePosition());
      target = boundChat(child, position, getItemIdAtPosition(position)) == null
          ? null : ((Row) child).target();
    }
  }

  private Press touch, key, dispatch, deferred;
  private boolean releasing;
  private Runnable platformReset, guardedReset;

  void cancelGestures() {
    if (touch != null) touch.cancelled = true;
    if (key != null) key.cancelled = true;
    if (deferred != null) deferred.cancelled = true;
  }

  @Override
  public void onCancelPendingInputEvents() {
    cancelGestures();
    super.onCancelPendingInputEvents();
  }

  Chat verified(View child, int position, long id, boolean longPress) {
    Chat c = boundChat(child, position, id);
    Press press = dispatch;
    if (press == null && longPress) press = key != null ? key : touch;
    if (press != null) {
      boolean valid = !press.cancelled && press.target != null && press.target.matches(c);
      press.cancelled = true;
      if (!valid) {
        staleRow.run();
        return null;
      }
    }
    return c;
  }

  @Override
  public boolean dispatchTouchEvent(MotionEvent event) {
    int action = event.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
      if (key != null || touch != null) cancelPendingInputEvents();
      key = null;
      touch = new Press(pointToPosition((int) event.getX(), (int) event.getY()));
    }
    if (action == MotionEvent.ACTION_CANCEL) cancelGestures();
    if (touch != null && (action == MotionEvent.ACTION_CANCEL
        || action == MotionEvent.ACTION_POINTER_DOWN)) touch.cancelled = true;
    Press previous = dispatch;
    dispatch = touch != null ? touch : new Press(INVALID_POSITION);
    try {
      return super.dispatchTouchEvent(event);
    } finally {
      dispatch = previous;
      if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) touch = null;
    }
  }

  @Override
  public boolean onTouchEvent(MotionEvent event) {
    releasing = event.getActionMasked() == MotionEvent.ACTION_UP;
    try {
      return super.onTouchEvent(event);
    } finally {
      releasing = false;
    }
  }

  // AbsListView posts its pressed-state reset from UP and invokes performItemClick inside it.
  // Bind that callback directly so an unrelated click cannot consume the previous target.
  @Override
  public boolean postDelayed(Runnable action, long delay) {
    if (!releasing || dispatch == null || delay != ViewConfiguration.getPressedStateDuration())
      return super.postDelayed(action, delay);
    Press origin = dispatch;
    deferred = origin;
    platformReset = action;
    guardedReset = () -> {
      if (platformReset == action) {
        platformReset = guardedReset = null;
        deferred = null;
      }
      Press previous = dispatch;
      dispatch = origin;
      try {
        action.run();
      } finally {
        dispatch = previous;
      }
    };
    return super.postDelayed(guardedReset, delay);
  }

  @Override
  public boolean removeCallbacks(Runnable action) {
    if (action != null && action == platformReset) {
      action = guardedReset;
      platformReset = guardedReset = null;
      deferred = null;
    }
    return super.removeCallbacks(action);
  }

  @Override
  public boolean dispatchKeyEvent(KeyEvent event) {
    int code = event.getKeyCode();
    if (code != KeyEvent.KEYCODE_ENTER && code != KeyEvent.KEYCODE_NUMPAD_ENTER
        && code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_BUTTON_A)
      return super.dispatchKeyEvent(event);
    if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
      if (touch != null || key != null) cancelPendingInputEvents();
      key = new Press(getSelectedItemPosition());
    }
    if (event.isCanceled() && key != null) key.cancelled = true;
    Press previous = dispatch;
    dispatch = key != null ? key : new Press(INVALID_POSITION);
    try {
      return super.dispatchKeyEvent(event);
    } finally {
      dispatch = previous;
      if (event.getAction() == KeyEvent.ACTION_UP) key = null;
    }
  }
}
