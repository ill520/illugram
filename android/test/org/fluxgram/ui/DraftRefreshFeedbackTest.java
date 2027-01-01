// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.core.DraftBook;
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
import org.robolectric.shadows.ShadowToast;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public final class DraftRefreshFeedbackTest {
  private final Chat stable =
      new Chat(1, 0, 8, 9, "工作", "乙组", "提及", 1, 1, false, false, 9, true);

  private static Chat incoming(int message) {
    return new Chat(1, 0, 7, message, "工作", "甲组", "消息" + message,
        message, 0, false, false, message, true);
  }

  private final Chat before = incoming(1), after = incoming(2);
  private ActivityController<Activity> controller;
  private Desk desk;
  private Board board;
  private long now = 1800000000000L;
  private boolean expireWhileOpening;

  private static final class Memory implements DraftBook.Storage {
    private final Map<String, byte[]> data = new HashMap<>();
    public byte[] read(String key) { return data.get(key); }
    public void write(String key, byte[] bytes) { data.put(key, bytes.clone()); }
    public void remove(String key) { data.remove(key); }
  }

  @Before
  public void attach() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    desk = new Desk(
        new Prefs(activity.getSharedPreferences("draft-refresh", Activity.MODE_PRIVATE), 2),
        new DraftBook(new Memory(), () -> now));
    desk.replace(Arrays.asList(stable, before), 1);
    assertTrue(desk.propose(stable, "乙稿"));
    assertTrue(desk.propose(before, "甲稿"));
    board = new Board(activity, desk, new Board.Host() {
      public String source() { return "合成列表"; }
      public void refresh() {}
      public boolean nativeEditor() { return true; }
      public boolean currentAccount(Chat c) { return c.owner == 1; }
      public boolean open(Chat c, String text) {
        if (expireWhileOpening) {
          now += DraftBook.TTL;
          assertNull(desk.pending(c));
          return false;
        }
        throw new AssertionError("丢弃和清空不应打开编辑器");
      }
    }, false);
    activity.setContentView(board);
    settle();
  }

  @After
  public void close() {
    if (board != null) board.dismissOverlay();
    if (controller != null) controller.close();
  }

  private static void settle() {
    ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS);
  }

  private static View find(View view, String label) {
    if (view.getVisibility() != View.VISIBLE) return null;
    if (label == null ? view instanceof ListView
        : label.equals(view.getContentDescription())
            || (view instanceof TextView && label.contentEquals(((TextView) view).getText()))) {
      return view;
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = group.getChildCount() - 1; i >= 0; i--) {
        View match = find(group.getChildAt(i), label);
        if (match != null) return match;
      }
    }
    return null;
  }

  private void tap(String label) {
    View control = find(board, label);
    assertNotNull(label, control);
    while (!control.hasOnClickListeners() && control.getParent() instanceof View) {
      control = (View) control.getParent();
    }
    assertTrue(label, control.performClick());
    settle();
  }

  private static AlertDialog dialog() {
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(dialog);
    assertTrue(dialog.isShowing());
    return dialog;
  }

  private static void select(ListView list, Object item) {
    assertNotNull(list);
    for (int i = list.getHeaderViewsCount(); i < list.getCount(); i++) {
      if (!item.equals(list.getItemAtPosition(i))) continue;
      View row = list.getAdapter().getView(i, null, list);
      assertTrue(list.performItemClick(row, i, list.getItemIdAtPosition(i)));
      settle();
      return;
    }
    fail("未找到指定的聊天或菜单项");
  }

  private void requestClear() {
    tap("更多操作");
    select(dialog().getListView(), "清空待审批草稿");
  }

  private static void confirm(int which, String label) {
    TextView button = dialog().getButton(which);
    assertEquals(label, button.getText().toString());
    assertTrue(button.performClick());
    settle();
  }

  private void refreshWhileConfirming() {
    AlertDialog confirmation = dialog();
    assertTrue(desk.update(Arrays.asList(stable, after), 1));
    board.changed();
    settle();
    assertTrue("应在原确认框中提交", confirmation.isShowing());
  }

  private void assertBothKept() {
    assertNotNull("未变化的乙稿不应被部分清除", desk.pending(stable));
    assertNotNull("旧确认不能移除刷新后的甲稿", desk.pending(after));
    assertEquals("乙稿", desk.pending(stable).text);
    assertEquals("甲稿", desk.pending(after).text);
    String notice = ShadowToast.getTextOfLatestToast();
    assertTrue("应解释为何未删除草稿", notice != null && notice.contains("已变化"));
  }

  @Test
  public void expiryDuringHandoffCannotPromiseThatTheDraftStillExists() {
    tap("待办");
    select((ListView) find(board, null), before);
    confirm(DialogInterface.BUTTON_POSITIVE, "审核通过");
    expireWhileOpening = true;
    confirm(DialogInterface.BUTTON_POSITIVE, "填入编辑器");
    assertNull(desk.pending(before));
    String notice = ShadowToast.getTextOfLatestToast();
    assertNotNull(notice);
    assertFalse(notice.contains("仍在待办"));
    assertTrue(notice.contains("失效"));
  }

  @Test
  public void discardRequiresReviewAgainAfterNewMessage() {
    tap("待办");
    select((ListView) find(board, null), before);
    refreshWhileConfirming();
    confirm(DialogInterface.BUTTON_NEUTRAL, "丢弃");
    assertBothKept();

    select((ListView) find(board, null), after);
    confirm(DialogInterface.BUTTON_NEUTRAL, "丢弃");
    desk.replace(Arrays.asList(stable, after), 1);
    assertNull(desk.pending(after));
    assertEquals("乙稿", desk.pending(stable).text);
  }

  @Test
  public void staleBatchConfirmationDoesNotPartiallyClearOtherChats() {
    requestClear();
    refreshWhileConfirming();
    confirm(DialogInterface.BUTTON_POSITIVE, "清空");
    assertBothKept();

    requestClear();
    confirm(DialogInterface.BUTTON_POSITIVE, "清空");
    desk.replace(Arrays.asList(stable, after), 1);
    assertFalse(desk.hasDrafts());
  }
}
