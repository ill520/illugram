// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static android.content.DialogInterface.BUTTON_NEGATIVE;
import static android.content.DialogInterface.BUTTON_NEUTRAL;
import static android.content.DialogInterface.BUTTON_POSITIVE;
import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.core.DraftBook;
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
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class RecoveryDialogTest {
  private final Chat chat = new Chat(1, 0, 7, 0, "示例账号", "示例聊天", "", 0, 0, false, false, 1, true);
  private final Memory storage = new Memory();
  private ActivityController<Activity> controller;
  private Desk desk;
  private Board board;
  private AlertDialog form;
  private EditText editor;
  private long selected = chat.owner;
  private boolean recoverable = true, canIsolate = true;
  private int confirmations, deletions;
  private boolean deletable = true;
  private ApprovalStorage.Deletion outcome = new ApprovalStorage.Deletion(Collections.emptyList(), 0);

  // Simulate the write barrier only. The host owns the unreadable original, never this UI.
  private static final class Memory implements DraftBook.Storage {
    private boolean blocked = true;
    private int writes, removes;
    private byte[] saved;
    @Override public byte[] read(String key) { return saved; }
    @Override public void write(String key, byte[] bytes) throws IOException {
      writes++;
      if (blocked) throw new IOException();
      saved = bytes.clone();
    }
    @Override public void remove(String key) {
      removes++;
      saved = null;
    }
  }

  @Before
  public void compose() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    SharedPreferences prefs = activity.getSharedPreferences("recovery-ui", Activity.MODE_PRIVATE);
    prefs.edit().clear().commit();
    desk = new Desk(new Prefs(prefs, 2), new DraftBook(storage, () -> 1800000000000L));
    desk.replace(Collections.singletonList(chat), selected);
    assertEquals(Guard.Level.REVIEW, desk.level(chat));
    board = new Board(activity, desk, new Board.Host() {
      @Override public String source() { return "合成列表"; }
      @Override public void refresh() {}
      @Override public boolean nativeEditor() { return true; }
      @Override public boolean currentAccount(Chat c) { return c.owner == selected; }
      @Override public boolean open(Chat c, String draft) {
        throw new AssertionError("恢复流程不得打开聊天或交付草稿");
      }
      @Override public Board.Recovery draftRecovery(Chat c) {
        assertSame(chat, c);
        if (!recoverable || !storage.blocked) return null;
        return new Board.Recovery() {
          @Override public boolean confirm() {
            confirmations++;
            if (!canIsolate) return false;
            storage.blocked = false;
            return true;
          }
          @Override public boolean canDelete() { return deletable; }
          @Override public ApprovalStorage.Deletion delete() {
            deletions++;
            if (outcome != null) storage.blocked = false;
            return outcome;
          }
        };
      }
    }, false);
    activity.setContentView(board);
    controller.windowFocusChanged(true);
    settle();
    ListView list = findList(board);
    assertNotNull(list);
    int pos = list.getHeaderViewsCount();
    assertSame(chat, list.getItemAtPosition(pos));
    View row = list.getAdapter().getView(pos, null, list);
    assertTrue(list.getOnItemLongClickListener()
        .onItemLongClick(list, row, pos, list.getItemIdAtPosition(pos)));
    settle();
    AlertDialog menu = latest();
    ListView options = menu.getListView();
    int draft = -1;
    for (int i = 0; i < options.getCount(); i++) {
      if ("起草回复".equals(String.valueOf(options.getItemAtPosition(i)))) {
        draft = i;
        break;
      }
    }
    assertTrue("找不到起草回复入口", draft >= 0);
    View item = options.getAdapter().getView(draft, null, options);
    assertTrue(options.performItemClick(item, draft, options.getItemIdAtPosition(draft)));
    settle();
    assertFalse(menu.isShowing());
    form = latest();
    controller.windowFocusChanged(false);
    focus(form, true);
    editor = find(form.getWindow().getDecorView(), EditText.class, null);
    assertNotNull(editor);
    editor.setText("合成输入");
  }

  @After
  public void close() {
    if (board != null) board.dismissOverlay();
    if (controller != null) controller.close();
  }

  private static void settle() {
    ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS);
  }

  private static ListView findList(View view) {
    if (view == null || view.getVisibility() != View.VISIBLE) return null;
    if (view instanceof ListView) return (ListView) view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        ListView match = findList(group.getChildAt(i));
        if (match != null) return match;
      }
    }
    return null;
  }

  private static <T extends TextView> T find(View view, Class<T> type, String label) {
    if (view.getVisibility() != View.VISIBLE) return null;
    if (type.isInstance(view)
        && (label == null || type.cast(view).getText().toString().contains(label))) {
      return type.cast(view);
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        T match = find(group.getChildAt(i), type, label);
        if (match != null) return match;
      }
    }
    return null;
  }

  private static AlertDialog latest() {
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(dialog);
    assertTrue(dialog.isShowing());
    return dialog;
  }

  // API 34 keeps focus on each window's attached decor, independently of Activity focus.
  private static void focus(AlertDialog dialog, boolean focused) {
    View decor = dialog.getWindow().getDecorView();
    Object info = ReflectionHelpers.getField(decor, "mAttachInfo");
    assertNotNull(info);
    ReflectionHelpers.setField(info, "mHasWindowFocus", focused);
    decor.dispatchWindowFocusChanged(focused);
    assertEquals(focused, decor.hasWindowFocus());
  }

  private static void click(AlertDialog dialog, int button) {
    assertTrue(dialog.getButton(button).performClick());
    settle();
  }

  private void unchanged() {
    assertTrue(form.isShowing());
    assertSame(editor, find(form.getWindow().getDecorView(), EditText.class, null));
    assertEquals("合成输入", editor.getText().toString());
    assertEquals(1, storage.writes);
    assertEquals(0, storage.removes);
    assertNull(storage.saved);
    assertNull(desk.pending(chat));
  }

  private AlertDialog prompt() {
    click(form, BUTTON_POSITIVE);
    AlertDialog dialog = latest();
    assertNotSame(form, dialog);
    assertNotNull(find(dialog.getWindow().getDecorView(), TextView.class, "旧草稿无法读取"));
    assertTrue((dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
    focus(form, false);
    focus(dialog, true);
    assertEquals(0, confirmations);
    unchanged();
    return dialog;
  }

  @Test public void ordinaryWriteFailureKeepsEditorWithoutRecovery() {
    recoverable = false;
    click(form, BUTTON_POSITIVE);
    assertSame(form, latest());
    assertEquals(0, confirmations);
    unchanged();
  }

  @Test public void cancellingKeepsInputAndInvalidatesTheOldButton() {
    AlertDialog dialog = prompt();
    View oldButton = dialog.getButton(BUTTON_POSITIVE);
    click(dialog, BUTTON_NEGATIVE);
    assertFalse(dialog.isShowing());
    focus(form, true);
    oldButton.performClick();
    settle();
    assertEquals(0, confirmations);
    unchanged();
  }

  @Test public void confirmationIsSingleUseAndSavingRequiresAnotherExplicitTap() throws IOException {
    AlertDialog dialog = prompt();
    View button = dialog.getButton(BUTTON_POSITIVE);
    assertTrue(button.performClick());
    button.performClick();
    settle();
    assertFalse(dialog.isShowing());
    assertEquals(1, confirmations);
    unchanged();
    focus(form, true);
    editor.setText("重新编辑");
    click(form, BUTTON_POSITIVE);
    assertFalse(form.isShowing());
    assertEquals(2, storage.writes);
    assertEquals(0, storage.removes);
    assertNotNull(desk.pending(chat));
    assertEquals("重新编辑", desk.pending(chat).text);
    assertEquals("重新编辑", DraftBook.decode(storage.saved).text);
  }

  @Test public void unsuccessfulIsolationNeverRetriesOrDiscardsInput() {
    canIsolate = false;
    click(prompt(), BUTTON_POSITIVE);
    assertEquals(1, confirmations);
    unchanged();
  }

  private void reject(AlertDialog dialog) {
    click(dialog, BUTTON_POSITIVE);
    assertEquals(0, confirmations);
    assertEquals(1, storage.writes);
    assertNull(storage.saved);
    assertNull(desk.pending(chat));
  }

  @Test public void revokedGrantCannotConfirm() {
    AlertDialog dialog = prompt();
    desk.level(chat, Guard.Level.OFF);
    reject(dialog);
  }

  @Test public void restoringGrantDoesNotReviveConsent() {
    AlertDialog dialog = prompt();
    desk.level(chat, Guard.Level.OFF);
    desk.level(chat, Guard.Level.REVIEW);
    assertTrue(desk.writable(chat));
    reject(dialog);
  }

  @Test public void hostSwitchBeforeDeskRefreshInvalidatesConsent() {
    AlertDialog dialog = prompt();
    selected = 2;
    reject(dialog);
  }

  @Test public void deskSwitchBeforeHostRefreshInvalidatesConsent() {
    AlertDialog dialog = prompt();
    desk.replace(Collections.singletonList(chat), 2);
    reject(dialog);
  }

  @Test public void unfocusedPromptRejectsDelayedTap() {
    AlertDialog dialog = prompt();
    focus(dialog, false);
    reject(dialog);
  }

  @Test public void closingBoardDismissesBothWindowsAndInvalidatesDelayedTap() {
    AlertDialog dialog = prompt();
    View oldButton = dialog.getButton(BUTTON_POSITIVE);
    board.dismissOverlay();
    settle();
    assertFalse(form.isShowing());
    assertFalse(dialog.isShowing());
    oldButton.performClick();
    settle();
    assertEquals(0, confirmations);
    assertEquals(1, storage.writes);
    assertNull(storage.saved);
  }

  private AlertDialog deletePrompt() {
    AlertDialog first = prompt();
    assertEquals("删除旧草稿并重新开始", first.getButton(BUTTON_NEUTRAL).getText().toString());
    click(first, BUTTON_NEUTRAL);
    assertFalse(first.isShowing());
    AlertDialog second = latest();
    assertNotSame(first, second);
    assertNotSame(form, second);
    assertNotNull(find(second.getWindow().getDecorView(), TextView.class, "删除后无法找回"));
    assertTrue((second.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
    focus(second, true);
    assertEquals(0, deletions);
    unchanged();
    return second;
  }

  private void rejectDeletion(AlertDialog dialog) {
    click(dialog, BUTTON_POSITIVE);
    assertFalse(dialog.isShowing());
    assertEquals(0, deletions);
    assertEquals(0, confirmations);
  }

  @Test public void deletionIsHiddenUnlessOffered() {
    deletable = false;
    AlertDialog dialog = prompt();
    assertNotEquals(View.VISIBLE, dialog.getButton(BUTTON_NEUTRAL).getVisibility());
    assertNull(find(dialog.getWindow().getDecorView(), TextView.class, "删除旧草稿"));
  }

  @Test public void cancellingSecondStepDeletesNothingAndCannotBeRevived() {
    AlertDialog dialog = deletePrompt();
    View old = dialog.getButton(BUTTON_POSITIVE);
    click(dialog, BUTTON_NEGATIVE);
    focus(form, true);
    old.performClick();
    settle();
    assertEquals(0, deletions);
    assertEquals(0, confirmations);
    unchanged();
  }

  @Test public void deletionIsSingleUseAndKeepsInput() {
    AlertDialog dialog = deletePrompt();
    View old = dialog.getButton(BUTTON_POSITIVE);
    assertTrue(old.performClick());
    old.performClick();
    settle();
    assertEquals(1, deletions);
    assertEquals(0, confirmations);
    assertFalse(dialog.isShowing());
    unchanged();
    focus(form, true);
    click(form, BUTTON_POSITIVE);
    assertEquals("合成输入", desk.pending(chat).text);
  }

  @Test public void switchingAccountOrFocusInvalidatesDeletion() {
    AlertDialog dialog = deletePrompt();
    selected = 2;
    rejectDeletion(dialog);
  }

  @Test public void deskChangeInvalidatesDeletion() {
    AlertDialog dialog = deletePrompt();
    desk.replace(Collections.singletonList(chat), selected);
    rejectDeletion(dialog);
  }

  @Test public void closingBoardInvalidatesDeletion() {
    AlertDialog dialog = deletePrompt();
    View old = dialog.getButton(BUTTON_POSITIVE);
    board.dismissOverlay();
    settle();
    assertFalse(dialog.isShowing());
    old.performClick();
    settle();
    assertEquals(0, deletions);
  }

  @Test public void failedPreparationReportsThatNothingWasDeleted() {
    outcome = null;
    click(deletePrompt(), BUTTON_POSITIVE);
    assertEquals(1, deletions);
    assertTrue(ShadowToast.getTextOfLatestToast().contains("没有删除任何旧草稿"));
    unchanged();
  }

  @Test public void partialDeletionNamesTheRestAndCanRetry() {
    outcome = new ApprovalStorage.Deletion(Arrays.asList(7L, 99L), 3);
    click(deletePrompt(), BUTTON_POSITIVE);
    AlertDialog report = latest();
    View decor = report.getWindow().getDecorView();
    assertNotNull(find(decor, TextView.class, "部分旧草稿没有删掉"));
    assertNotNull(find(decor, TextView.class, "2 份"));
    assertNotNull(find(decor, TextView.class, "示例聊天"));
    assertNotNull(find(decor, TextView.class, "3 份"));
    assertTrue((report.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
    outcome = new ApprovalStorage.Deletion(Collections.emptyList(), 0);
    focus(report, true);
    // 期间收到新消息只会刷新列表，不影响继续删除同一账号的剩余旧稿。
    desk.replace(Collections.singletonList(chat), selected);
    click(report, BUTTON_POSITIVE);
    assertEquals(2, deletions);
    assertFalse(report.isShowing());
    assertTrue(form.isShowing());
    assertEquals("合成输入", editor.getText().toString());
  }

  @Test public void retryIsRejectedAfterSwitchingAccount() {
    outcome = new ApprovalStorage.Deletion(Arrays.asList(7L), 0);
    click(deletePrompt(), BUTTON_POSITIVE);
    AlertDialog report = latest();
    focus(report, true);
    selected = 2;
    click(report, BUTTON_POSITIVE);
    assertEquals(1, deletions);
    assertFalse(report.isShowing());
  }

  @Test public void keptFilesAreExplainedAfterFullDeletion() {
    outcome = new ApprovalStorage.Deletion(Collections.emptyList(), 2);
    click(deletePrompt(), BUTTON_POSITIVE);
    AlertDialog report = latest();
    assertNotNull(find(report.getWindow().getDecorView(), TextView.class, "无法核实归属"));
    assertNotEquals(View.VISIBLE, report.getButton(BUTTON_POSITIVE).getVisibility());
  }

  @Test public void temporaryFailureOnlySuggestsRetryingLater() {
    recoverable = false;
    click(form, BUTTON_POSITIVE);
    assertSame(form, latest());
    assertTrue(ShadowToast.getTextOfLatestToast().contains("稍后重试"));
    assertEquals(0, deletions);
    unchanged();
  }
}
