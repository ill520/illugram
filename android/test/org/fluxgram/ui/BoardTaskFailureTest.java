// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.ui.NativeMenu.Target;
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

/** 合成的待办读取故障。重试仅重新加载状态，不重放点击或长按操作。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class BoardTaskFailureTest implements Board.Host, Desk.Settings {
  private final Chat chat = new Chat(1, 0, 7, 11, "工作", "设计", "确认", 1, 0, false, false, 1, true);
  private ActivityController<Activity> controller;
  private Board board;
  private boolean broken, nativePage;
  private int opened, writes;

  public String source() { return ""; }
  public void refresh() {}
  public boolean hasNativeChatList() { return nativePage; }
  public boolean open(Chat target, String draft) { opened++; return true; }
  public int mode(String key) { return 1; }
  public void mode(String key, int mode) { writes++; }
  public boolean marked(String key) {
    if (broken) throw new IllegalStateException("synthetic read failure");
    return true;
  }
  public void mark(String key, boolean value) { writes++; }

  private void mount(Target page) {
    nativePage = page == Target.PERMISSIONS;
    controller = Robolectric.buildActivity(Activity.class).setup();
    Desk desk = new Desk(this);
    desk.replace(Collections.singletonList(chat), chat.owner);
    board = new Board(controller.get(), desk, this, false);
    controller.get().setContentView(board);
    board.openSection(page);
    settle();
  }

  @After public void close() { if (controller != null) controller.close(); }
  private static void settle() { ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS); }

  private View find(View v, String text) {
    if (v.getVisibility() != View.VISIBLE) return null;
    if (text == null && v instanceof ListView) return v;
    if (v instanceof TextView && ((TextView) v).getText().toString().equals(text)) return v;
    if (v instanceof ViewGroup) {
      ViewGroup parent = (ViewGroup) v;
      for (int i = 0; i < parent.getChildCount(); i++) {
        View found = find(parent.getChildAt(i), text);
        if (found != null) return found;
      }
    }
    return null;
  }

  private void retry() {
    String label = "待办读取失败，点此重试";
    View retry = find(board, label);
    assertNotNull(retry);
    assertTrue(retry.performClick());
    settle();
    assertNotNull(find(board, label));
    broken = false;
    assertTrue(find(board, label).performClick());
    settle();
    assertNull(find(board, label));
    assertNotNull(find(board, chat.title));
    assertEquals(0, writes);
    assertEquals(0, opened);
  }

  private void select(boolean hold, boolean failAfterBinding) {
    ListView list = (ListView) find(board, null);
    int position = list.getHeaderViewsCount();
    assertSame(chat, list.getItemAtPosition(position));
    View row = list.getAdapter().getView(position, null, list);
    long id = list.getItemIdAtPosition(position);
    broken = failAfterBinding;
    if (hold) assertTrue(list.getOnItemLongClickListener().onItemLongClick(list, row, position, id));
    else assertTrue(list.performItemClick(row, position, id));
    settle();
  }

  @Test public void unavailableTasksDoNotLookLikeAnEmptyList() {
    broken = true;
    mount(Target.TODO);
    assertNull(find(board, "暂时没有待办"));
    retry();
    select(false, false);
    assertEquals(1, opened);
  }

  @Test public void nativePermissionRowCannotActOnUnknownState() {
    broken = true;
    mount(Target.PERMISSIONS);
    select(false, true);
    assertNull(ShadowAlertDialog.getLatestAlertDialog());
    retry();
    select(false, false);
    assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing());
  }

  @Test public void failureAfterBindingCancelsThePendingClick() {
    mount(Target.TODO);
    select(false, true);
    retry();
  }

  @Test public void failureAfterOpeningTheMenuDoesNotCompleteATask() {
    mount(Target.TODO);
    select(true, false);
    AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(menu.isShowing());
    ListView options = menu.getListView();
    assertEquals("完成待办", options.getItemAtPosition(0));
    broken = true;
    assertTrue(options.performItemClick(options.getAdapter().getView(0, null, options), 0, 0));
    settle();
    retry();
  }
}
