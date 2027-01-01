// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

/** 工作台使用合成聊天。原生首页只核对标签绑定，不能用工作台收件箱代替宿主。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class BoardWorkspaceClickTest implements Board.Host, Desk.Settings {
  private static final String RETRY = "待办读取失败，点此重试";
  private final Chat mention = new Chat(1, 0, 7, 11, "工作", "设计", "确认", 2, 1, false, false, 1, true);
  private final Chat reply = new Chat(2, 1, 7, 12, "生活", "聚餐", "菜谱", 1, 0, true, false, 2, true);
  private final Chat muted = new Chat(1, 0, 8, 13, "工作", "通知", "归档", 0, 0, false, true, 3, true);
  private final Set<String> tasks = new HashSet<>();
  private ActivityController<Activity> controller;
  private Board board;
  private ListView rows;
  private int writes, opens, readsBeforeFailure = -1;

  public String source() { return "离线示例"; }
  public void refresh() { board.changed(); }
  public boolean open(Chat chat, String draft) { opens++; return true; }
  public int mode(String key) { return 1; }
  public void mode(String key, int value) { fail("不应更改权限"); }
  public boolean marked(String key) {
    if (readsBeforeFailure == 0) throw new TaskStore.ReadFailure(new IllegalStateException("合成故障"));
    if (readsBeforeFailure > 0) readsBeforeFailure--;
    return tasks.contains(key);
  }
  public void mark(String key, boolean value) {
    writes++;
    if (value) tasks.add(key);
    else tasks.remove(key);
  }

  private void mount(Chat... chats) {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Desk desk = new Desk(this);
    desk.replace(Arrays.asList(chats));
    board = new Board(controller.get(), desk, this, false);
    controller.get().setContentView(board);
    settle();
    rows = (ListView) find(board, ListView.class, null);
    assertNotNull(rows);
  }

  @After public void close() {
    if (controller != null) controller.close();
  }

  private static void settle() { ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS); }

  private static View find(View root, Class<?> type, String label) {
    if (!root.isShown()) return null;
    if (type.isInstance(root) && (label == null || label.equals(root.getContentDescription())
        || (root instanceof TextView && label.equals(((TextView) root).getText().toString()))))
      return root;
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      // 从底栏开始，避免点到同名页标题或待办标记。
      for (int i = group.getChildCount() - 1; i >= 0; i--) {
        View found = find(group.getChildAt(i), type, label);
        if (found != null) return found;
      }
    }
    return null;
  }

  private View control(String label) {
    View v = find(board, View.class, label);
    assertNotNull(label, v);
    while (!v.hasOnClickListeners() && v.getParent() instanceof View) v = (View) v.getParent();
    assertTrue(label, v.isEnabled() && v.hasOnClickListeners());
    return v;
  }

  private void tap(String label) {
    assertTrue(label, control(label).performClick());
    settle();
  }

  private void expectRows(Chat... chats) {
    assertEquals(chats.length, rows.getCount() - rows.getHeaderViewsCount());
    for (int i = 0; i < chats.length; i++) {
      assertSame(chats[i], rows.getItemAtPosition(i + rows.getHeaderViewsCount()));
      assertNotNull(chats[i].title, find(rows, TextView.class, chats[i].title));
    }
  }

  private static AlertDialog dialog() {
    AlertDialog d = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(d);
    assertTrue(d.isShowing());
    return d;
  }

  private static void closed(AlertDialog d) {
    settle();
    assertFalse(d.isShowing());
    assertFalse(d.getWindow().getDecorView().isAttachedToWindow());
  }

  private static void choose(AlertDialog d, String label) {
    ListView list = d.getListView();
    for (int i = 0; i < list.getCount(); i++) {
      if (!label.equals(list.getItemAtPosition(i).toString())) continue;
      View row = list.getChildAt(i - list.getFirstVisiblePosition());
      assertNotNull(label, row);
      assertTrue(row.isShown());
      assertTrue(list.performItemClick(row, i, list.getItemIdAtPosition(i)));
      closed(d);
      return;
    }
    fail("菜单缺少 " + label);
  }

  @Test public void inboxFiltersAccountAndSearchShowOnlyMatchingChats() {
    mount(mention, reply, muted);
    tap("未读");
    expectRows(mention, reply);
    tap("提及我");
    expectRows(mention);
    tap("回复我");
    expectRows(reply);
    tap("静音");
    expectRows(muted);
    tap("全部");
    expectRows(mention, reply, muted);
    tap("筛选账号");
    choose(dialog(), "工作");
    expectRows(mention, muted);
    tap("搜索聊天");
    EditText input = (EditText) find(board, EditText.class, null);
    assertNotNull(input);
    input.setText(reply.title);
    settle();
    expectRows();
    assertNotNull(find(board, TextView.class, "没有匹配的聊天"));
    input.setText(mention.title);
    settle();
    expectRows(mention);
    tap("关闭搜索");
    assertFalse(input.isAttachedToWindow());
    expectRows(mention, muted);
    tap("筛选账号");
    choose(dialog(), "全部账号");
    expectRows(mention, reply, muted);
    assertEquals(0, opens);
  }

  @Test public void cancelledUnreadReviewLeavesTasksEmptyAndConfirmedReviewCanBeUndone() {
    mount(mention, muted);
    tap("权限");
    assertTrue(control("权限").isSelected());
    expectRows(mention, muted);
    tap("简报");
    assertNotNull(find(board, TextView.class, "当前概览"));
    for (boolean cancel : new boolean[] {true, false}) {
      tap("整理未读");
      AlertDialog d = dialog();
      ListView choices = d.getListView();
      assertEquals(1, choices.getCount());
      assertTrue(choices.getItemAtPosition(0).toString().startsWith(mention.title + "\n"));
      assertFalse(d.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
      assertNotNull(choices.getChildAt(0));
      assertTrue(choices.performItemClick(choices.getChildAt(0), 0, choices.getItemIdAtPosition(0)));
      settle();
      assertTrue(d.isShowing());
      assertTrue(choices.isItemChecked(0));
      assertTrue(d.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
      TextView button = d.getButton(cancel ? AlertDialog.BUTTON_NEGATIVE : AlertDialog.BUTTON_POSITIVE);
      assertEquals(cancel ? "取消" : "加入待办", button.getText().toString());
      assertTrue(button.performClick());
      closed(d);
      assertTrue(control("简报").isSelected());
      assertEquals(cancel ? 0 : 1, writes);
      tap("待办");
      if (cancel) {
        assertNotNull(find(rows, TextView.class, "暂时没有待办"));
        tap("简报");
      }
    }
    expectRows(mention);
    tap("撤销");
    expectRows();
    assertTrue(tasks.isEmpty());
    assertEquals(2, writes);
    assertNotNull(find(board, TextView.class, "已撤销 1 项"));
    tap("关闭");
    assertNull(find(board, TextView.class, "已撤销 1 项"));
    assertNotNull(find(rows, TextView.class, "暂时没有待办"));
    tap("收件箱");
    expectRows(mention, muted);
    assertEquals(0, opens);
  }

  private AlertDialog holdTask() {
    int position = rows.getHeaderViewsCount();
    View row = rows.getChildAt(position - rows.getFirstVisiblePosition());
    assertNotNull(row);
    long down = SystemClock.uptimeMillis();
    for (int action : new int[] {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
      MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
          rows.getWidth() / 2f, (row.getTop() + row.getBottom()) / 2f, 0);
      event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
      try {
        assertTrue(rows.dispatchTouchEvent(event));
      } finally {
        event.recycle();
      }
      if (action == MotionEvent.ACTION_DOWN)
        ShadowLooper.idleMainLooper(ViewConfiguration.getLongPressTimeout() + 150, TimeUnit.MILLISECONDS);
    }
    settle();
    return dialog();
  }

  @Test public void failedRowTapIsCancelledAndRecoveryRespectsAccountFilter() {
    tasks.add(mention.key());
    tasks.add(reply.key());
    mount(mention, reply);
    tap("筛选账号");
    choose(dialog(), "生活");
    tap("待办");
    expectRows(reply);
    int position = rows.getHeaderViewsCount();
    View row = rows.getChildAt(position - rows.getFirstVisiblePosition());
    assertNotNull(row);
    readsBeforeFailure = 0;
    assertTrue(rows.performItemClick(row, position, rows.getItemIdAtPosition(position)));
    settle();
    assertEquals(0, opens);
    readsBeforeFailure = -1;
    tap(RETRY);
    assertNull(find(board, TextView.class, RETRY));
    assertTrue(control("待办").isSelected());
    expectRows(reply);
    assertEquals(0, opens);
    assertEquals(0, writes);
  }

  @Test public void failedCompletionClosesMenuAndRetryNeverReplaysIt() {
    tasks.add(mention.key());
    mount(mention);
    tap("待办");
    expectRows(mention);
    AlertDialog menu = holdTask();
    // 菜单先核对行快照，随后真正切换待办时才发生读取故障。
    readsBeforeFailure = 1;
    choose(menu, "完成待办");
    tap(RETRY);
    assertNotNull(find(board, TextView.class, RETRY));
    assertNull(find(board, TextView.class, "暂时没有待办"));
    assertTrue(tasks.contains(mention.key()));
    assertEquals(0, writes);
    readsBeforeFailure = -1;
    tap(RETRY);
    assertNull(find(board, TextView.class, RETRY));
    expectRows(mention);
    assertEquals(0, writes);
    assertEquals(0, opens);
    choose(holdTask(), "完成待办");
    expectRows();
    assertNotNull(find(rows, TextView.class, "暂时没有待办"));
    assertEquals(1, writes);
    assertTrue(tasks.isEmpty());
  }

  @Test public void homeBindingKeepsNativeFolderIdsWhenQuickFiltersAreHiddenAndRestored() {
    for (boolean enabled : new boolean[] {true, false, true}) {
      List<Integer> ids = new ArrayList<>();
      List<String> labels = new ArrayList<>();
      HomeFilterTabs.bind(3, 1, true, enabled, true, (id, title, all) -> {
        assertEquals(id == 1, all);
        ids.add(id);
        labels.add(title);
      });
      assertEquals(enabled ? Arrays.asList(0, 1, HomeFilterTabs.UNREAD, HomeFilterTabs.MENTIONS,
          HomeFilterTabs.GROUPS, HomeFilterTabs.PRIVATE, HomeFilterTabs.UNMUTED, 2)
          : Arrays.asList(0, 1, 2), ids);
      assertEquals(enabled ? Arrays.asList(null, "全部", "未读", "提到我", "群组", "私聊", "未静音", null)
          : Arrays.asList(null, "全部", null), labels);
    }
  }
}
