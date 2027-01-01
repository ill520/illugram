// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.core.Guard;
import org.fluxgram.ui.NativeMenu.Target;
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

/** 直接从原生设置进入各功能。只约束业务行为，不依赖旧底栏、标签顺序或页面标题。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public final class BoardSectionsTest implements Board.Host {
  private final Chat work = new Chat(1, 0, 7, 11, "工作", "设计", "核对尺寸", 1, 0, false, false, 1, true);
  private final Chat other = new Chat(2, 1, 7, 12, "个人", "设计", "核对日期", 1, 0, false, false, 2, true);
  private ActivityController<Activity> controller;
  private Board board;
  private Desk desk;
  private int fileRequests, chatRequests, changedAccounts;
  private long owner = work.owner;
  private Chat edited, permissionTarget;
  private String inserted;

  public String source() { return ""; }
  public void refresh() {}
  public boolean hasNativeChatList() { return true; }
  public boolean nativeEditor() { return true; }
  public boolean currentAccount(Chat c) { return c.owner == owner; }
  public void accountFilterChanged() { changedAccounts++; }
  public void accessChanged(Chat c) { permissionTarget = c; }
  public void extra() { fileRequests++; }
  public boolean open(Chat c, String draft) {
    chatRequests++;
    edited = c;
    inserted = draft;
    return true;
  }

  @Before public void mount() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    desk = new Desk(new Prefs(activity.getSharedPreferences("board-sections", Activity.MODE_PRIVATE), 0));
    desk.replace(Arrays.asList(work, other), work.owner);
    board = new Board(activity, desk, this, false);
    activity.setContentView(board);
    settle();
  }

  @After public void close() {
    board.dismissOverlay();
    controller.close();
  }

  private static void settle() { ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS); }

  private void section(Target target) {
    board.openSection(target);
    settle();
  }

  private static <T extends View> T find(View view, Class<T> type) {
    if (view.getVisibility() != View.VISIBLE) return null;
    if (type.isInstance(view)) return type.cast(view);
    if (view instanceof ViewGroup) {
      ViewGroup parent = (ViewGroup) view;
      for (int i = 0; i < parent.getChildCount(); i++) {
        T child = find(parent.getChildAt(i), type);
        if (child != null) return child;
      }
    }
    return null;
  }

  private void select(Chat chat, boolean hold) {
    ListView list = find(board, ListView.class);
    assertNotNull(list);
    for (int i = 0; i < list.getCount(); i++) {
      if (list.getItemAtPosition(i) != chat) continue;
      View row = list.getAdapter().getView(i, null, list);
      long id = list.getItemIdAtPosition(i);
      if (hold) assertTrue(list.getOnItemLongClickListener().onItemLongClick(list, row, i, id));
      else assertTrue(list.performItemClick(row, i, id));
      settle();
      return;
    }
    fail("未找到对应账号的聊天 " + chat.key());
  }

  private static AlertDialog dialog() {
    AlertDialog modal = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(modal);
    assertTrue(modal.isShowing());
    return modal;
  }

  private static void choose(String prefix) {
    ListView list = dialog().getListView();
    for (int i = 0; i < list.getCount(); i++) {
      if (!list.getItemAtPosition(i).toString().startsWith(prefix)) continue;
      View option = list.getAdapter().getView(i, null, list);
      assertTrue(list.performItemClick(option, i, list.getItemIdAtPosition(i)));
      settle();
      return;
    }
    fail(prefix);
  }

  private static void button(int which) {
    assertTrue(dialog().getButton(which).performClick());
    settle();
  }

  @Test public void onlyExplicitArchiveActionRequestsAFile() {
    for (Target target : new Target[]{Target.PERMISSIONS, Target.REVIEW, Target.SEARCH}) {
      section(target);
      board.changed();
      settle();
      assertEquals(0, fileRequests);
      assertEquals(0, chatRequests);
    }
    section(Target.ARCHIVE);
    board.changed();
    settle();
    assertEquals(1, fileRequests);
    assertEquals(0, chatRequests);
  }

  @Test public void accountFilterCannotCarryPrivateSearchIntoAnotherAccount() {
    section(Target.SEARCH);
    EditText search = find(board, EditText.class);
    assertNotNull(search);
    assertFalse(search.isSaveEnabled());
    search.setText(work.preview);
    section(Target.ACCOUNTS);
    choose(other.account);
    assertEquals(1, changedAccounts);
    assertNull(find(board, EditText.class));
    section(Target.SEARCH);
    assertEquals("", find(board, EditText.class).getText().toString());
    assertEquals(work.owner, owner);
    assertEquals(0, chatRequests);
  }

  @Test public void revokingApprovalFromPermissionsRequiresSameActiveAccount() {
    section(Target.PERMISSIONS);
    select(work, false);
    choose("需审批");
    assertSame(work, permissionTarget);
    assertEquals(Guard.Level.REVIEW, desk.level(work));
    assertEquals(Guard.Level.OFF, desk.level(other));
    assertTrue(desk.propose(work, "待确认"));
    Desk.Draft original = desk.pending(work);
    board.changed();
    settle();
    permissionTarget = null;
    select(work, false);
    choose("关闭");
    owner = other.owner;
    button(AlertDialog.BUTTON_POSITIVE);
    assertNull(permissionTarget);
    assertSame(original, desk.pending(work));
    owner = work.owner;
    select(work, false);
    choose("关闭");
    button(AlertDialog.BUTTON_POSITIVE);
    assertSame(work, permissionTarget);
    assertNull(desk.pending(work));
    assertEquals(Guard.Level.OFF, desk.level(work));
    assertEquals(0, chatRequests);
  }

  @Test public void templatePickerCannotSubmitOrSurviveClosingTheNativeComposer() {
    desk.level(work, Guard.Level.REVIEW);
    section(Target.PERMISSIONS);
    select(work, true);
    choose("起草回复");
    AlertDialog form = dialog();
    EditText input = find(form.getWindow().getDecorView(), EditText.class);
    assertNotNull(input);
    assertFalse(input.isSaveEnabled());
    input.setText("合成草稿");
    button(AlertDialog.BUTTON_NEUTRAL);
    AlertDialog picker = dialog();
    assertNotSame(form, picker);
    assertTrue(form.isShowing());
    assertEquals("合成草稿", input.getText().toString());
    board.dismissOverlay();
    settle();
    assertFalse(form.isShowing());
    assertFalse(picker.isShowing());
    assertNull(desk.pending(work));
    assertEquals(0, chatRequests);
  }

  @Test @Config(qualifiers = "en-rUS-w360dp-h800dp-mdpi")
  public void nativeReviewNamesTheAccountAndRequiresSeparateEditorConfirmation() {
    desk.level(work, Guard.Level.REVIEW);
    assertTrue(desk.propose(work, "Synthetic text"));
    section(Target.REVIEW);
    select(work, false);
    TextView content = dialog().findViewById(android.R.id.message);
    String text = content.getText().toString();
    assertTrue(text.contains(work.account));
    assertTrue(text.contains(work.title));
    assertTrue(text.contains("Synthetic text"));
    assertFalse(text.contains(other.account));
    assertEquals("Approve", dialog().getButton(AlertDialog.BUTTON_POSITIVE).getText().toString());
    button(AlertDialog.BUTTON_POSITIVE);
    assertEquals(0, chatRequests);
    assertNotNull(desk.pending(work));
    assertEquals("Insert in editor", dialog().getButton(AlertDialog.BUTTON_POSITIVE).getText().toString());
    button(AlertDialog.BUTTON_POSITIVE);
    assertEquals(1, chatRequests);
    assertSame(work, edited);
    assertEquals("Synthetic text", inserted);
    assertNull(desk.pending(work));
  }
}
