// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;
import java.util.Collections;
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
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class ProfileActionTest {
  private static final String LOAD = "加载此人资料";
  private final Chat pending = chat(true, true);
  private ActivityController<Activity> controller;
  private Board board;
  private Desk desk;
  private long selected = 1;
  private int loads;
  private Chat loaded;

  // The host deliberately withholds both message ID and preview while details are pending.
  private static Chat chat(boolean available, boolean pending) {
    return new Chat(1, 0, 7, 0, "示例账号", available ? "示例联系人" : "尚未加载",
        "", 0, 0, false, false, 1, available, pending);
  }

  @Before
  public void attach() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    SharedPreferences prefs = activity.getSharedPreferences("profile-test", Activity.MODE_PRIVATE);
    prefs.edit().clear().commit();
    desk = new Desk(new Prefs(prefs, 1));
    desk.replace(Collections.singletonList(pending), selected);
    board = new Board(activity, desk, new Board.Host() {
      @Override public String source() { return "合成列表"; }
      @Override public void refresh() {}
      @Override public boolean nativeEditor() { return true; }
      @Override public boolean currentAccount(Chat c) { return selected == c.owner; }
      @Override public boolean open(Chat c, String draft) {
        throw new AssertionError("加载资料不得打开聊天或草稿");
      }
      @Override public void loadDetails(Chat c) {
        loads++;
        loaded = c;
      }
    }, false);
    activity.setContentView(board);
    controller.windowFocusChanged(true);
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

  private static ListView findList(View v) {
    if (v instanceof ListView) return (ListView) v;
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) {
        ListView found = findList(group.getChildAt(i));
        if (found != null) return found;
      }
    }
    return null;
  }

  // API 34 stores window focus on the attached decor. The Activity and Dialog have separate roots.
  private static void focus(AlertDialog dialog, boolean value) {
    View decor = dialog.getWindow().getDecorView();
    Object info = ReflectionHelpers.getField(decor, "mAttachInfo");
    assertNotNull(info);
    ReflectionHelpers.setField(info, "mHasWindowFocus", value);
    decor.dispatchWindowFocusChanged(value);
    assertEquals(value, dialog.getListView().hasWindowFocus());
  }

  private AlertDialog menu(Chat chat) {
    board.changed();
    settle();
    ListView list = findList(board);
    assertNotNull(list);
    int pos = list.getHeaderViewsCount();
    assertSame(chat, list.getItemAtPosition(pos));
    View row = list.getAdapter().getView(pos, null, list);
    assertEquals(0, loads);
    assertTrue(list.getOnItemLongClickListener()
        .onItemLongClick(list, row, pos, list.getItemIdAtPosition(pos)));
    settle();
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(dialog);
    assertTrue(dialog.isShowing());
    controller.windowFocusChanged(false);
    focus(dialog, true);
    assertEquals(0, loads);
    return dialog;
  }

  private static int index(AlertDialog dialog) {
    ListView options = dialog.getListView();
    int found = -1;
    for (int i = 0; i < options.getCount(); i++) {
      if (!LOAD.equals(String.valueOf(options.getItemAtPosition(i)))) continue;
      assertEquals("重复入口", -1, found);
      found = i;
    }
    return found;
  }

  private static Runnable click(AlertDialog dialog) {
    ListView options = dialog.getListView();
    int i = index(dialog);
    assertTrue(LOAD, i >= 0);
    View row = options.getAdapter().getView(i, null, options);
    long id = options.getItemIdAtPosition(i);
    return () -> {
      options.performItemClick(row, i, id);
      settle();
    };
  }

  @Test
  public void readGrantRequiresExplicitTapAndCannotReplayDismissedMenu() {
    assertEquals(Guard.Level.READ, desk.level(pending));
    AlertDialog dialog = menu(pending);
    Runnable tap = click(dialog);
    assertEquals(0, loads);
    tap.run();
    assertSame(pending, loaded);
    assertEquals(1, loads);
    assertFalse(dialog.isShowing());
    tap.run();
    assertEquals(1, loads);
  }

  @Test
  public void hostSwitchBeforeDeskRefreshInvalidatesMenu() {
    Runnable tap = click(menu(pending));
    selected = 2;
    tap.run();
    assertEquals(0, loads);
  }

  @Test
  public void revokedGrantInvalidatesMenu() {
    Runnable tap = click(menu(pending));
    desk.level(pending, Guard.Level.OFF);
    tap.run();
    assertEquals(0, loads);
  }

  @Test
  public void restoringPermissionCannotReviveOldMenu() {
    Runnable tap = click(menu(pending));
    desk.level(pending, Guard.Level.OFF);
    desk.level(pending, Guard.Level.READ);
    tap.run();
    assertEquals(0, loads);
  }

  @Test
  public void unfocusedDialogRejectsDelayedTap() {
    AlertDialog dialog = menu(pending);
    Runnable tap = click(dialog);
    focus(dialog, false);
    tap.run();
    assertEquals(0, loads);
  }

  @Test
  public void noPermissionHidesAction() {
    desk.level(pending, Guard.Level.OFF);
    assertEquals(-1, index(menu(pending)));
  }

  private static boolean shows(View v, String text) {
    if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return true;
    if (v instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++)
        if (shows(((ViewGroup) v).getChildAt(i), text)) return true;
    return false;
  }

  private void rowShows(String text) {
    board.changed();
    settle();
    ListView list = findList(board);
    assertTrue(text, shows(list.getAdapter().getView(list.getHeaderViewsCount(), null, list), text));
    assertEquals(0, loads);
  }

  private void replace(Chat chat) {
    desk.replace(Collections.singletonList(chat), selected);
  }

  private static Chat chat(String preview, boolean pending, boolean restricted) {
    return new Chat(1, 0, 7, 0, "示例账号", "示例联系人", preview, 0, 0, false, false, 1,
        true, pending, restricted);
  }

  @Test
  public void rowExplainsMissingPermissionWithoutGrantingIt() {
    desk.level(pending, Guard.Level.OFF);
    rowShows("未授权，长按选「聊天权限」开启");
    assertEquals(Guard.Level.OFF, desk.level(pending));
    desk.level(pending, Guard.Level.READ);
    rowShows("资料未加载，长按可加载或打开原聊天");
  }

  @Test
  public void rowOfOtherAccountPointsToSwitchFirst() {
    selected = 2;
    rowShows("资料未加载，请先切换到此账号");
    desk.level(pending, Guard.Level.OFF);
    rowShows("未授权，请先切换到此账号");
  }

  @Test
  public void restrictedChatIsNotBlamedOnPermissionOrLoading() {
    String denied = "此聊天不允许预览或起草，请打开原聊天";
    for (Guard.Level level : new Guard.Level[] {Guard.Level.OFF, Guard.Level.READ}) {
      for (boolean loading : new boolean[] {true, false}) {
        Chat c = chat("", loading, true);
        replace(c);
        desk.level(c, level);
        rowShows(denied);
      }
    }
  }

  @Test
  public void ordinaryRowsKeepTheirText() {
    Chat c = chat("普通文字", false, false);
    replace(c);
    desk.level(c, Guard.Level.OFF);
    rowShows("普通文字");
    replace(chat("", false, false));
    rowShows("打开查看消息");
    replace(chat(false, true));
    rowShows("暂未加载");
  }

  @Test
  public void alreadyLoadedProfileHidesAction() {
    Chat ready = chat(true, false);
    desk.replace(Collections.singletonList(ready), selected);
    assertEquals(-1, index(menu(ready)));
  }

  @Test
  public void unavailablePeerHidesActionEvenWithPendingFlag() {
    Chat unavailable = chat(false, true);
    desk.replace(Collections.singletonList(unavailable), selected);
    assertEquals(-1, index(menu(unavailable)));
  }

  @Test
  public void otherHostAccountHidesActionBeforeDeskRefresh() {
    selected = 2;
    assertEquals(-1, index(menu(pending)));
  }

  @Test
  public void otherDeskAccountHidesActionBeforeHostRefresh() {
    desk.replace(Collections.singletonList(pending), 2);
    assertEquals(-1, index(menu(pending)));
  }
}
