// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import java.util.Arrays;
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
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class PermissionReentryTest {
  private final Chat target = chat(7, "合成甲");
  private final Chat other = chat(8, "合成乙");
  private ActivityController<Activity> controller;
  private Desk desk;
  private Board board;
  private ListView rows;

  private static Chat chat(long dialog, String name) {
    return new Chat(101, 0, dialog, 11, "示例", name, "合成消息", 1, 0, false, false, 9, true);
  }

  private static void settle() {
    ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS);
  }

  private static ListView findList(View view) {
    if (view instanceof ListView) return (ListView) view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        ListView result = findList(group.getChildAt(i));
        if (result != null) return result;
      }
    }
    return null;
  }

  private void longPress(Chat chat) {
    for (int i = rows.getHeaderViewsCount(); i < rows.getCount(); i++) {
      if (rows.getItemAtPosition(i) != chat) continue;
      View row = rows.getAdapter().getView(i, null, rows);
      assertTrue(rows.getOnItemLongClickListener()
          .onItemLongClick(rows, row, i, rows.getItemIdAtPosition(i)));
      settle();
      return;
    }
    fail("Missing chat " + chat.title);
  }

  private static void choose(String prefix) {
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(dialog);
    assertTrue(dialog.isShowing());
    ListView options = dialog.getListView();
    for (int i = 0; i < options.getCount(); i++) {
      if (!String.valueOf(options.getItemAtPosition(i)).startsWith(prefix)) continue;
      View option = options.getChildAt(i - options.getFirstVisiblePosition());
      if (option == null) option = options.getAdapter().getView(i, null, options);
      assertTrue(options.performItemClick(option, i, options.getItemIdAtPosition(i)));
      settle();
      return;
    }
    fail("Missing action " + prefix);
  }

  @Before
  public void openPermissionsWithTwoBookmarks() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    desk = new Desk(new Prefs(activity.getSharedPreferences("permission-reentry", 0), 1));
    desk.replace(Arrays.asList(target, other), target.owner);
    Board.Host host = new Board.Host() {
      public String source() { return "合成列表"; }
      public void refresh() {}
      public boolean open(Chat c, String draft) { throw new AssertionError("Unexpected open"); }
      public boolean nativeEditor() { return true; }
      public boolean currentAccount(Chat c) { return c.owner == target.owner; }
    };
    board = new Board(activity, desk, host, false);
    activity.setContentView(board);
    settle();
    rows = findList(board);
    assertNotNull(rows);
    for (Chat chat : Arrays.asList(target, other)) {
      longPress(chat);
      choose("末条消息稍后看（仅本次）");
      assertTrue(desk.savedForLater(chat));
    }
    longPress(target);
    choose("聊天权限");
    assertEquals(Guard.Level.READ, desk.level(target));
    ListView choices = ShadowAlertDialog.getLatestAlertDialog().getListView();
    assertEquals(Guard.Level.READ.ordinal(), choices.getCheckedItemPosition());
  }

  @After
  public void close() {
    if (board != null) board.dismissOverlay();
    if (controller != null) controller.close();
  }

  @Test
  public void reselectingReadKeepsBothBookmarks() {
    choose("只读");
    assertEquals(Guard.Level.READ, desk.level(target));
    assertTrue(desk.savedForLater(target));
    assertTrue(desk.savedForLater(other));
  }

  @Test
  public void changingToReviewClearsOnlyTargetEvenThoughItRemainsReadable() {
    choose("需审批");
    assertEquals(Guard.Level.REVIEW, desk.level(target));
    assertTrue(desk.canSaveForLater(target));
    assertFalse(desk.savedForLater(target));
    assertTrue(desk.savedForLater(other));
  }

  @Test
  public void revokingReadClearsOnlyTarget() {
    choose("关闭");
    assertEquals(Guard.Level.OFF, desk.level(target));
    assertFalse(desk.savedForLater(target));
    assertTrue(desk.savedForLater(other));
  }
}
