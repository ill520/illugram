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
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk.Chat;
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
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
@LooperMode(LooperMode.Mode.PAUSED)
public final class ArchiveHitBoundaryTest {
  private static final String PREFIX = new String(new char[255]).replace('\0', 'a');
  private static final String TERM = PREFIX + "\u0130";
  private ActivityController<Activity> activity;
  private LocalArchive archive;
  private Chat chat;

  @Before
  public void setUp() throws Exception {
    // A truncated lowercase query would incorrectly include the second row.
    String data =
        "{'name':'合成归档','id':1,'messages':["
            + "{'id':1,'from':'甲','text':'" + PREFIX + "i\u0307','date_unixtime':'1600000000'},"
            + "{'id':2,'from':'乙','text':'" + PREFIX + "i','date_unixtime':'1600000001'},"
            + "{'id':3,'from':'丙','text':'末条','date_unixtime':'1600000002'}]}";
    ExportReader.Result source = ExportReader.readAndClose(
        new ByteArrayInputStream(data.replace('\'', '"').getBytes(StandardCharsets.UTF_8)));
    activity = Robolectric.buildActivity(Activity.class).setup();
    archive = new LocalArchive(activity.get(), source, false, () -> {});
    chat = archive.model().chats().get(0);
  }

  @After
  public void close() {
    archive.dismiss();
    activity.close();
  }

  private static void settle() {
    ShadowLooper.idleMainLooper(240, TimeUnit.MILLISECONDS);
  }

  private static <T extends View> T find(View view, Class<T> type, String label) {
    if (type.isInstance(view)
        && (label == null || label.equals(view.getContentDescription())
            || (view instanceof TextView && label.equals(((TextView) view).getText().toString()))))
      return type.cast(view);
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        T match = find(group.getChildAt(i), type, label);
        if (match != null) return match;
      }
    }
    return null;
  }

  private static View pane() {
    settle();
    assertTrue(ShadowDialog.getLatestDialog().isShowing());
    return ShadowDialog.getLatestDialog().getWindow().getDecorView();
  }

  @Test
  public void boardSearchAndOpenedThreadKeepTheFullInputAtTheLimit() {
    Board board = new Board(activity.get(), archive.model(), archive, false);
    activity.get().setContentView(board);
    settle();
    assertTrue(find(board, View.class, "搜索聊天").performClick());
    settle();
    find(board, EditText.class, null).setText(TERM);
    settle();
    ListView chats = find(board, ListView.class, null);
    int pos = chats.getHeaderViewsCount();
    assertEquals(pos + 1, chats.getCount());
    assertSame(chat, chats.getItemAtPosition(pos));
    View row = chats.getAdapter().getView(pos, null, chats);
    assertTrue(chats.performItemClick(row, pos, chats.getItemIdAtPosition(pos)));
    View root = pane();
    assertEquals(TERM, find(root, EditText.class, "搜索消息或发送人").getText().toString());
    ListView entries = find(root, ListView.class, null);
    assertEquals(1, entries.getCount());
    assertEquals(0, entries.getItemIdAtPosition(0));
  }

  @Test
  public void delayedRowTapsCannotChooseAnotherMessageAfterRefiltering() {
    assertTrue(archive.open(chat, null));
    View root = pane();
    ListView entries = find(root, ListView.class, null);
    EditText query = find(root, EditText.class, "搜索消息或发送人");
    query.setText("甲");
    settle();
    assertEquals(1, entries.getCount());
    long oldId = entries.getItemIdAtPosition(0);
    View old = entries.getAdapter().getView(0, null, entries);
    query.setText("乙");
    settle();
    assertEquals(1, entries.getCount());
    long newId = entries.getItemIdAtPosition(0);
    assertNotEquals(oldId, newId);
    assertTrue(entries.performItemClick(old, 0, oldId));
    assertEquals("乙", query.getText().toString());
    assertEquals(1, entries.getCount());
    assertFalse(entries.getOnItemLongClickListener().onItemLongClick(entries, old, 0, oldId));
    assertFalse(entries.getOnItemLongClickListener().onItemLongClick(entries, old, 0, newId));
    // Force the adapter's recycle path. The old view ID can still be cached by TalkBack.
    View fresh = entries.getAdapter().getView(0, old, entries);
    assertNotSame(old, fresh);
    assertSame(fresh, entries.getAdapter().getView(0, fresh, entries));
    assertTrue(entries.performItemClick(old, 0, newId));
    assertFalse(entries.getOnItemLongClickListener().onItemLongClick(entries, old, 0, newId));
    assertEquals("乙", query.getText().toString());
    assertTrue(entries.performItemClick(fresh, 0, newId));
    assertEquals(3, entries.getCount());
  }

  @Test
  public void aViewFromThePreviousWindowCannotActOnTheSameLocalIndex() {
    assertTrue(archive.open(chat, null));
    ListView before = find(pane(), ListView.class, null);
    View old = before.getAdapter().getView(0, null, before);
    assertTrue(archive.open(chat, null));
    View root = pane();
    ListView current = find(root, ListView.class, null);
    assertTrue(current.performItemClick(old, 0, 0));
    assertSame(root, pane());
    View fresh = current.getAdapter().getView(0, old, current);
    assertNotSame(old, fresh);
    assertTrue(current.performItemClick(fresh, 0, 0));
    assertTrue(ShadowDialog.getLatestDialog() instanceof AlertDialog);
  }

  private static void touch(ListView list, int action, long down, int x, int y) {
    MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
    event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
    try {
      boolean handled = list.dispatchTouchEvent(event);
      if (action == MotionEvent.ACTION_DOWN) assertTrue(handled);
    } finally {
      event.recycle();
    }
  }

  @Test
  @Config(qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  public void cancellingDuringPressedFeedbackDoesNotOpenBookmarkPrompt() {
    assertTrue(archive.open(chat, null));
    View root = pane();
    ListView list = find(root, ListView.class, null);
    View row = list.getChildAt(0);
    int x = list.getWidth() / 2;
    int y = (row.getTop() + Math.min(list.getHeight(), row.getBottom())) / 2;
    long down = SystemClock.uptimeMillis();
    touch(list, MotionEvent.ACTION_DOWN, down, x, y);
    ShadowLooper.idleMainLooper(8, TimeUnit.MILLISECONDS);
    touch(list, MotionEvent.ACTION_UP, down, x, y);
    touch(list, MotionEvent.ACTION_CANCEL, down, x, y);
    assertSame(root, pane());
    down = SystemClock.uptimeMillis();
    touch(list, MotionEvent.ACTION_DOWN, down, x, y);
    ShadowLooper.idleMainLooper(8, TimeUnit.MILLISECONDS);
    touch(list, MotionEvent.ACTION_UP, down, x, y);
    settle();
    assertTrue(ShadowDialog.getLatestDialog() instanceof AlertDialog);
  }

  private void replaceDuringTap(boolean afterUp) {
    assertTrue(archive.open(chat, null));
    View root = pane();
    ListView list = find(root, ListView.class, null);
    EditText query = find(root, EditText.class, "搜索消息或发送人");
    query.setText("甲");
    settle();
    View old = list.getChildAt(0);
    assertNotNull(old);
    int x = list.getWidth() / 2;
    int y = (old.getTop() + Math.min(list.getHeight(), old.getBottom())) / 2;
    assertEquals(0, list.pointToPosition(x, y));
    long down = SystemClock.uptimeMillis();
    touch(list, MotionEvent.ACTION_DOWN, down, x, y);
    ShadowLooper.idleMainLooper(8, TimeUnit.MILLISECONDS);
    long released = SystemClock.uptimeMillis();
    if (afterUp) touch(list, MotionEvent.ACTION_UP, down, x, y);
    query.setText("乙");
    query.onEditorAction(EditorInfo.IME_ACTION_SEARCH); // Apply before the posted click runs.
    ShadowLooper.idleMainLooper(48, TimeUnit.MILLISECONDS);
    assertEquals(1, list.getCount());
    assertEquals(1, list.getItemIdAtPosition(0));
    assertEquals(0, list.pointToPosition(x, y));
    if (afterUp) {
      assertTrue(SystemClock.uptimeMillis() - released < ViewConfiguration.getPressedStateDuration());
    } else {
      touch(list, MotionEvent.ACTION_UP, down, x, y);
    }
    settle();
    assertNotSame(old, list.getChildAt(0));
    assertFalse(old.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
    assertFalse(old.performAccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, null));
    assertSame(root, pane());
    assertEquals("乙", query.getText().toString());
    down = SystemClock.uptimeMillis();
    touch(list, MotionEvent.ACTION_DOWN, down, x, y);
    ShadowLooper.idleMainLooper(8, TimeUnit.MILLISECONDS);
    touch(list, MotionEvent.ACTION_UP, down, x, y);
    settle();
    assertEquals("", query.getText().toString());
    assertEquals(3, list.getCount());
    assertNotNull(find(root, TextView.class, "2 / 3 条消息"));
  }

  @Test
  @Config(qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  public void replacingThePressedMessageBeforeUpRequiresAFreshTap() {
    replaceDuringTap(false);
  }

  @Test
  @Config(qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  public void replacingTheMessageBeforeThePostedClickRequiresAFreshTap() {
    replaceDuringTap(true);
  }

  @Test
  public void delayedLongPressCannotBookmarkAnUnrelatedLaterMatch() {
    assertTrue(archive.open(chat, null));
    View root = pane();
    ListView entries = find(root, ListView.class, null);
    View old = entries.getAdapter().getView(0, null, entries);
    long oldId = entries.getItemIdAtPosition(0);
    EditText query = find(root, EditText.class, "搜索消息或发送人");
    query.setText("末条");
    settle();
    assertEquals(1, entries.getCount());
    assertFalse(entries.getOnItemLongClickListener().onItemLongClick(entries, old, 0, oldId));
    assertSame(root, pane());
    long current = entries.getItemIdAtPosition(0);
    assertFalse(entries.getOnItemLongClickListener().onItemLongClick(entries, old, 0, current));
    View fresh = entries.getAdapter().getView(0, null, entries);
    assertTrue(entries.getOnItemLongClickListener().onItemLongClick(entries, fresh, 0, current));
    assertTrue(ShadowDialog.getLatestDialog() instanceof AlertDialog);
  }

  @Test
  public void directHitChecksTheOriginalLengthAndRejectsAnOversizedMiss() {
    assertEquals("甲  " + PREFIX + "i\u0307", archive.hit(chat, TERM));
    assertNull(archive.hit(chat, TERM + " "));
    assertTrue(archive.open(chat, null));
    assertNotNull(find(pane(), TextView.class, "未执行搜索"));
  }

  @Test
  public void emptyBookmarksExplainLongPressWhileTheSearchIsStillActive() {
    assertEquals("丙  末条", archive.hit(chat, "末条"));
    assertTrue(archive.open(chat, null));
    View root = pane();
    ListView entries = find(root, ListView.class, null);
    assertTrue(find(root, View.class, "查看稍后看").performClick());
    assertEquals(0, entries.getCount());
    assertTrue(find(entries.getEmptyView(), TextView.class, null).getText().toString()
        .contains("长按"));
    assertTrue(find(root, View.class, "退出稍后看").performClick());
    assertEquals(1, entries.getCount());
    assertEquals(2, entries.getItemIdAtPosition(0));
    View row = entries.getAdapter().getView(0, null, entries);
    assertTrue(entries.getOnItemLongClickListener().onItemLongClick(entries, row, 0, 2));
    AlertDialog prompt = (AlertDialog) ShadowDialog.getLatestDialog();
    assertNotNull(find(prompt.getWindow().getDecorView(), TextView.class,
        "关闭本地导出后清空稍后看，不影响已读状态。"));
    assertEquals(0xff096fb5, prompt.getButton(AlertDialog.BUTTON_POSITIVE).getCurrentTextColor());
    assertEquals(0xff096fb5, prompt.getButton(AlertDialog.BUTTON_NEGATIVE).getCurrentTextColor());
    assertTrue(prompt.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
    settle();
    assertTrue(find(root, View.class, "查看稍后看").performClick());
    assertEquals(1, entries.getCount());
    assertEquals(2, entries.getItemIdAtPosition(0));
  }
}
