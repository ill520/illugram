// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.ListView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.core.Guard;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

/** API 34 ListView dispatch with a paused clock and synthetic chat snapshots. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public final class RowTargetTest {
  private static Chat chat(long owner, long dialog, int message) {
    return new Chat(owner, 0, dialog, message, "测试", "项目组", "合成文本",
        1, 0, false, false, 1, true);
  }

  private final Chat first = chat(1, 7, 10);
  private final List<Chat> opened = new ArrayList<>();
  private ActivityController<Activity> controller;
  private Desk desk;
  private Board board;
  private ListView list;
  private int pos, x, y;
  private long downTime;

  @Before
  public void mount() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    desk = new Desk(new Prefs(activity.getSharedPreferences("row-target", Context.MODE_PRIVATE), 1));
    desk.replace(Collections.singletonList(first), first.owner);
    board = new Board(activity, desk, new Board.Host() {
      @Override public String source() { return "合成列表"; }
      @Override public void refresh() {}
      @Override public boolean currentAccount(Chat chat) { return desk.inActiveAccount(chat); }
      @Override public boolean open(Chat chat, String draft) {
        assertNull(draft);
        opened.add(chat);
        return true;
      }
    }, false);
    activity.setContentView(board);
    idle(240);
    list = findList(board);
    assertNotNull(list);
    pos = list.getHeaderViewsCount();
    assertSame(first, list.getItemAtPosition(pos));
    Rect bounds = new Rect();
    cell().getHitRect(bounds);
    assertTrue(bounds.intersect(0, 0, list.getWidth(), list.getHeight()));
    x = bounds.centerX();
    y = bounds.centerY();
    assertEquals(pos, list.pointToPosition(x, y));
  }

  @After
  public void close() {
    if (board != null) board.dismissOverlay();
    if (controller != null) controller.close();
  }

  private static ListView findList(View view) {
    if (view instanceof ListView) return (ListView) view;
    if (view instanceof ViewGroup) {
      ViewGroup parent = (ViewGroup) view;
      for (int i = 0; i < parent.getChildCount(); i++) {
        ListView found = findList(parent.getChildAt(i));
        if (found != null) return found;
      }
    }
    return null;
  }

  private View cell() {
    View child = list.getChildAt(pos - list.getFirstVisiblePosition());
    assertNotNull(child);
    return child;
  }

  private static void idle(long ms) {
    ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS);
  }

  private void dispatch(int action) {
    long now = SystemClock.uptimeMillis();
    if (action == MotionEvent.ACTION_DOWN) downTime = now;
    MotionEvent event = MotionEvent.obtain(downTime, now, action, x, y, 0);
    event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
    try {
      boolean handled = list.dispatchTouchEvent(event);
      if (action == MotionEvent.ACTION_DOWN) assertTrue(handled);
    } finally {
      event.recycle();
    }
  }

  private void release() {
    idle(8);
    dispatch(MotionEvent.ACTION_UP);
    idle(ViewConfiguration.getPressedStateDuration() + 180);
  }

  private void redraw(Chat target) {
    long oldId = list.getItemIdAtPosition(pos);
    board.changed();
    idle(48);
    assertEquals(pos, list.pointToPosition(x, y));
    assertSame(target, list.getItemAtPosition(pos));
    assertNotEquals(oldId, list.getItemIdAtPosition(pos));
  }

  private void replace(Chat next) {
    desk.replace(Collections.singletonList(next), next.owner);
    redraw(next);
  }

  private void freshTap(Chat target) {
    assertTrue(opened.isEmpty());
    dispatch(MotionEvent.ACTION_DOWN);
    release();
    assertEquals(Collections.singletonList(target), opened);
  }

  @Test
  public void stableTapOpensExactlyOnce() {
    freshTap(first);
  }

  @Test
  public void sameMessageRedrawnDuringPressStillOpens() {
    dispatch(MotionEvent.ACTION_DOWN);
    redraw(first);
    release();
    assertEquals(Collections.singletonList(first), opened);
  }

  @Test
  public void replacementAtSamePositionRequiresANewPress() {
    Chat second = chat(1, 8, 10);
    dispatch(MotionEvent.ACTION_DOWN);
    replace(second);
    release();
    freshTap(second);
  }

  @Test
  public void reusedSlotAndIdenticalDialogAndMessageIdsDoNotTransferAPress() {
    Chat otherAccount = chat(2, first.dialog, first.message);
    dispatch(MotionEvent.ACTION_DOWN);
    replace(otherAccount);
    release();
    freshTap(otherAccount);
  }

  @Test
  public void replacementAfterUpCannotReceiveTheDeferredClick() {
    Chat second = chat(1, 8, 10);
    dispatch(MotionEvent.ACTION_DOWN);
    idle(8);
    dispatch(MotionEvent.ACTION_UP);
    assertTrue(opened.isEmpty());
    replace(second);
    idle(ViewConfiguration.getPressedStateDuration() + 180);
    freshTap(second);
  }

  @Test
  public void cancelledSecondPressCannotInheritTheFirstDeferredClick() {
    Chat second = chat(1, 8, 10);
    dispatch(MotionEvent.ACTION_DOWN);
    idle(8);
    dispatch(MotionEvent.ACTION_UP);
    long released = SystemClock.uptimeMillis();
    replace(second);
    assertTrue(SystemClock.uptimeMillis() - released < ViewConfiguration.getPressedStateDuration());
    assertTrue(opened.isEmpty());
    dispatch(MotionEvent.ACTION_DOWN);
    dispatch(MotionEvent.ACTION_CANCEL);
    idle(ViewConfiguration.getPressedStateDuration() + 180);
    freshTap(second);
  }

  @Test
  public void revocationCancelsThePressButDoesNotDisableNormalInboxReading() {
    dispatch(MotionEvent.ACTION_DOWN);
    desk.level(first, Guard.Level.OFF);
    redraw(first);
    release();
    freshTap(first);
  }

  // Adjacent regression for an already displayed menu, not a simulated long-press gesture.
  private ListView showMenu() {
    assertTrue(list.getOnItemLongClickListener().onItemLongClick(
        list, cell(), pos, list.getItemIdAtPosition(pos)));
    idle(100);
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(dialog);
    assertTrue(dialog.isShowing());
    ListView options = dialog.getListView();
    assertEquals("添加待办", options.getItemAtPosition(0));
    return options;
  }

  private void addTodo(ListView options) {
    View option = options.getAdapter().getView(0, null, options);
    assertTrue(options.performItemClick(option, 0, options.getItemIdAtPosition(0)));
    idle(120);
  }

  @Test
  public void currentMenuCanMarkTheDisplayedChat() {
    addTodo(showMenu());
    assertTrue(desk.marked(first));
  }

  @Test
  public void staleMenuCannotMarkANewerMessageInTheSameChat() {
    ListView options = showMenu();
    Chat newer = chat(first.owner, first.dialog, first.message + 1);
    replace(newer);
    addTodo(options);
    assertFalse(desk.marked(newer));
  }

  @Test
  public void revokeAndRestoreDoesNotReauthorizeAnOpenMenu() {
    ListView options = showMenu();
    desk.level(first, Guard.Level.OFF);
    desk.level(first, Guard.Level.READ);
    redraw(first);
    addTodo(options);
    assertFalse(desk.marked(first));
  }
}
