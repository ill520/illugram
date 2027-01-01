// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static android.content.DialogInterface.BUTTON_NEGATIVE;
import static android.content.DialogInterface.BUTTON_POSITIVE;
import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ListView;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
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
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class StorageActionTest {
  private static final String CHECK = "检查草稿存储";
  private final Chat chat = new Chat(1, 0, 7, 0, "示例甲", "合成聊天", "", 0, 0, false, false, 2, true);
  private final Chat other = new Chat(2, 1, 7, 0, "示例乙", "合成聊天", "", 0, 0, false, false, 1, true);
  private final List<Chat> chats = Arrays.asList(chat, other);
  private ActivityController<Activity> controller;
  private Desk desk;
  private Board board;
  private long selected = chat.owner;
  private boolean unreadable = true;
  private int requests, confirmations, refreshes;

  @Before public void attach() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    SharedPreferences prefs = activity.getSharedPreferences("storage-action", Activity.MODE_PRIVATE);
    prefs.edit().clear().commit();
    DraftBook.Storage storage = new DraftBook.Storage() {
      @Override public byte[] read(String key) throws IOException {
        if (unreadable && key.equals(DraftBook.key(chat.owner, chat.dialog, 0)))
          throw new IOException("合成读取失败");
        return null;
      }
      @Override public void write(String key, byte[] bytes) { fail("检查存储不得写入草稿"); }
      @Override public void remove(String key) { fail("检查存储不得删除草稿"); }
    };
    desk = new Desk(new Prefs(prefs, 2), new DraftBook(storage, () -> 1800000000000L));
    desk.replace(chats, selected);
    assertTrue(desk.storageError());
    board = new Board(activity, desk, new Board.Host() {
      @Override public String source() { return "合成列表"; }
      @Override public boolean nativeEditor() { return true; }
      @Override public boolean currentAccount(Chat c) { return c.owner == selected; }
      @Override public boolean open(Chat c, String draft) {
        throw new AssertionError("检查存储不得打开聊天或交付草稿");
      }
      @Override public Board.Recovery draftRecovery(Chat c) {
        assertSame(chat, c);
        requests++;
        return () -> {
          confirmations++;
          unreadable = false;
          return true;
        };
      }
      @Override public void refresh() {
        refreshes++;
        desk.replace(chats, selected);
        board.changed();
      }
    }, false);
    activity.setContentView(board);
    controller.windowFocusChanged(true);
    settle();
  }

  @After public void close() {
    if (board != null) board.dismissOverlay();
    if (controller != null) controller.close();
  }

  private static void settle() {
    ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS);
  }

  private static ListView findList(View view) {
    if (view instanceof ListView) return (ListView) view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        ListView list = findList(group.getChildAt(i));
        if (list != null) return list;
      }
    }
    return null;
  }

  private static AlertDialog focusedDialog() {
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(dialog);
    assertTrue(dialog.isShowing());
    View decor = dialog.getWindow().getDecorView();
    Object info = ReflectionHelpers.getField(decor, "mAttachInfo");
    assertNotNull(info);
    ReflectionHelpers.setField(info, "mHasWindowFocus", true);
    decor.dispatchWindowFocusChanged(true);
    assertTrue(decor.hasWindowFocus());
    return dialog;
  }

  private AlertDialog menu(Chat target) {
    controller.windowFocusChanged(true);
    settle();
    ListView list = findList(board);
    assertNotNull(list);
    int pos = list.getHeaderViewsCount();
    while (pos < list.getCount() && list.getItemAtPosition(pos) != target) pos++;
    assertTrue("找不到目标账号的聊天", pos < list.getCount());
    View row = list.getAdapter().getView(pos, null, list);
    assertTrue(list.getOnItemLongClickListener()
        .onItemLongClick(list, row, pos, list.getItemIdAtPosition(pos)));
    settle();
    controller.windowFocusChanged(false);
    return focusedDialog();
  }

  private static int index(AlertDialog menu) {
    ListView options = menu.getListView();
    int found = -1;
    for (int i = 0; i < options.getCount(); i++) {
      if (!CHECK.equals(String.valueOf(options.getItemAtPosition(i)))) continue;
      assertEquals("重复入口", -1, found);
      found = i;
    }
    return found;
  }

  private AlertDialog prompt() {
    AlertDialog menu = menu(chat);
    int i = index(menu);
    assertTrue(CHECK, i >= 0);
    assertEquals(0, requests);
    ListView options = menu.getListView();
    View row = options.getAdapter().getView(i, null, options);
    assertTrue(options.performItemClick(row, i, options.getItemIdAtPosition(i)));
    settle();
    // The list menu dismisses itself. Its onDismiss must not dismiss the new confirmation.
    assertFalse(menu.isShowing());
    AlertDialog dialog = focusedDialog();
    assertNotSame(menu, dialog);
    assertEquals("保留原件并启用新库", dialog.getButton(BUTTON_POSITIVE).getText().toString());
    assertTrue((dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
    assertEquals(1, requests);
    unchanged();
    return dialog;
  }

  private void unchanged() {
    assertTrue(unreadable);
    assertEquals(0, confirmations);
    assertEquals(0, refreshes);
  }

  @Test public void healthyStorageHidesAction() {
    unreadable = false;
    desk.replace(chats, selected);
    board.changed();
    assertFalse(desk.storageError());
    assertEquals(-1, index(menu(chat)));
    assertEquals(0, requests);
  }

  @Test public void otherAccountWithSameDialogIdHidesAction() {
    assertEquals(-1, index(menu(other)));
    assertEquals(0, requests);
  }

  @Test public void hostSwitchBeforeDeskRefreshHidesAction() {
    selected = other.owner;
    board.changed();
    assertTrue(desk.storageError());
    assertEquals(-1, index(menu(chat)));
    assertEquals(0, requests);
  }

  @Test public void cancellationInvalidatesDelayedConfirmation() {
    AlertDialog dialog = prompt();
    View confirm = dialog.getButton(BUTTON_POSITIVE);
    assertTrue(dialog.getButton(BUTTON_NEGATIVE).performClick());
    settle();
    assertFalse(dialog.isShowing());
    confirm.performClick();
    settle();
    unchanged();
    assertTrue(desk.storageError());
  }

  private void reject(AlertDialog dialog) {
    assertTrue(dialog.getButton(BUTTON_POSITIVE).performClick());
    settle();
    assertFalse(dialog.isShowing());
    unchanged();
  }

  @Test public void hostSwitchAfterMenuDismissalInvalidatesConfirmation() {
    AlertDialog dialog = prompt();
    selected = other.owner;
    reject(dialog);
  }

  @Test public void deskSwitchAfterMenuDismissalInvalidatesConfirmation() {
    AlertDialog dialog = prompt();
    desk.replace(chats, other.owner);
    reject(dialog);
  }

  @Test public void confirmationAfterMenuDismissalRefreshesExactlyOnce() {
    AlertDialog dialog = prompt();
    View confirm = dialog.getButton(BUTTON_POSITIVE);
    assertTrue(confirm.performClick());
    confirm.performClick();
    settle();
    assertFalse(dialog.isShowing());
    assertFalse(unreadable);
    assertFalse(desk.storageError());
    assertEquals(-1, index(menu(chat)));
    assertEquals(1, requests);
    assertEquals(1, confirmations);
    assertEquals(1, refreshes);
  }
}
