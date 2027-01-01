// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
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
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w320dp-h590dp-night-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class ArchiveSearchTest {
  private ExportReader.Result source;
  private ActivityController<Activity> activity;
  private LocalArchive archive;
  private Chat chat;

  @Before
  public void setUp() throws Exception {
    String data =
        "{'name':'仅标题','id':19,'messages':["
            + "{'id':19,'from':'Alice','text':'Plan 1','date_unixtime':'1600000000'},"
            + "{'id':20,'from':'Bob','text':'Context','date_unixtime':'1600000001'},"
            + "{'id':21,'from':'Bob','text':'plan 2','date_unixtime':'1600000002'},"
            + "{'id':22,'from':'Alice','text':'Later','date_unixtime':'1600000003'}]}";
    source =
        ExportReader.read(
            new ByteArrayInputStream(data.replace('\'', '"').getBytes(StandardCharsets.UTF_8)));
    activity = Robolectric.buildActivity(Activity.class).setup();
    archive = new LocalArchive(activity.get(), source, true, () -> {});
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

  private static <T extends View> T find(View v, Class<T> type, String name) {
    if (type.isInstance(v)
        && (name == null
            || name.equals(v.getContentDescription())
            || (v instanceof TextView && name.equals(((TextView) v).getText().toString()))))
      return type.cast(v);
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) {
        T item = find(group.getChildAt(i), type, name);
        if (item != null) return item;
      }
    }
    return null;
  }

  private static <T extends View> T get(Class<T> type, String name) {
    Dialog modal = ShadowDialog.getLatestDialog();
    assertTrue(modal.isShowing());
    T found = find(modal.getWindow().getDecorView(), type, name);
    assertNotNull(name, found);
    return found;
  }

  @Test
  public void bookmarkIndexesOnlyTheCurrentLocalRowAndReturnsToItsExactContext() {
    assertTrue(archive.open(chat, null));
    settle();
    ListView list = get(ListView.class, null);
    View message = list.getAdapter().getView(1, null, list);
    assertTrue(message.getContentDescription().toString().contains("管理稍后看"));
    assertTrue(list.performItemClick(message, 1, 1));
    android.app.AlertDialog prompt =
        (android.app.AlertDialog) ShadowDialog.getLatestDialog();
    assertTrue((prompt.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
    assertEquals(0xff77c4ff, prompt.getButton(AlertDialog.BUTTON_POSITIVE).getCurrentTextColor());
    assertEquals(0xff77c4ff, prompt.getButton(AlertDialog.BUTTON_NEGATIVE).getCurrentTextColor());
    prompt.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
    settle();
    View toggle = find(list.getRootView(), View.class, "查看稍后看");
    assertTrue(toggle.performClick());
    assertEquals(1, list.getCount());
    assertSame(source.chats.get(0).messages.get(1), list.getItemAtPosition(0));
    assertTrue(list.performItemClick(list.getAdapter().getView(0, null, list), 0, 1));
    assertEquals(4, list.getCount());
    assertNotNull(find(list.getRootView(), TextView.class, "2 / 4 条消息"));
    assertTrue(archive.open(chat, null));
    settle();
    list = get(ListView.class, null);
    assertTrue(get(View.class, "查看稍后看").performClick());
    assertEquals(1, list.getCount());
    assertFalse(list.getOnItemLongClickListener().onItemLongClick(list, null, 0, 1));
    View bound = list.getAdapter().getView(0, null, list);
    assertTrue(list.getOnItemLongClickListener().onItemLongClick(list, bound, 0, 1));
    prompt = (android.app.AlertDialog) ShadowDialog.getLatestDialog();
    prompt.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
    settle();
    assertEquals(0, list.getCount());
    assertFalse(archive.canDraft());
  }

  @Test
  public void cancelledOrDismissedPromptCannotBookmarkAndNewPromptStillWorks() {
    assertTrue(archive.open(chat, null));
    settle();
    ListView list = get(ListView.class, null);
    assertTrue(list.performItemClick(list.getAdapter().getView(0, null, list), 0, 0));
    AlertDialog cancelled = (AlertDialog) ShadowDialog.getLatestDialog();
    cancelled.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
    settle();
    assertFalse(cancelled.isShowing());
    cancelled.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    settle();
    assertTrue(find(list.getRootView(), View.class, "查看稍后看").performClick());
    assertEquals(0, list.getCount());
    assertTrue(find(list.getRootView(), View.class, "退出稍后看").performClick());

    assertTrue(list.performItemClick(list.getAdapter().getView(0, null, list), 0, 0));
    AlertDialog closed = (AlertDialog) ShadowDialog.getLatestDialog();
    closed.dismiss();
    assertFalse(closed.isShowing());
    // Open a different row before the previous dialog's dismissal callback is delivered.
    assertTrue(list.performItemClick(list.getAdapter().getView(1, null, list), 1, 1));
    AlertDialog current = (AlertDialog) ShadowDialog.getLatestDialog();
    assertNotSame(closed, current);
    closed.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    settle();
    assertTrue(current.isShowing());
    current.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    settle();
    assertTrue(find(list.getRootView(), View.class, "查看稍后看").performClick());
    assertEquals(1, list.getCount());
    assertSame(source.chats.get(0).messages.get(1), list.getItemAtPosition(0));
  }

  @Test
  public void removingMiddleBookmarkSelectsNextAndRevocationInvalidatesPendingPrompt() {
    ArchiveSearch index = new ArchiveSearch(source.chats.get(0).messages);
    java.util.BitSet saved = new java.util.BitSet();
    saved.set(0, 4);
    saved.clear(1);
    index.filter("", "", 1, saved);
    assertEquals(2, index.row(index.index()));
    assertTrue(archive.open(chat, null));
    settle();
    ListView list = get(ListView.class, null);
    assertTrue(list.performItemClick(list.getAdapter().getView(0, null, list), 0, 0));
    android.app.AlertDialog prompt = (android.app.AlertDialog) ShadowDialog.getLatestDialog();
    prompt.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick();
    settle();
    assertTrue(find(list.getRootView(), View.class, "查看稍后看").performClick());
    assertEquals(0, list.getCount());
    assertTrue(find(list.getRootView(), View.class, "退出稍后看").performClick());
    assertTrue(list.performItemClick(list.getAdapter().getView(0, null, list), 0, 0));
    prompt = (android.app.AlertDialog) ShadowDialog.getLatestDialog();
    archive.accessChanged(chat);
    prompt.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
    settle();
    assertTrue(archive.open(chat, null));
    settle();
    assertTrue(get(View.class, "查看稍后看").performClick());
    assertEquals(0, get(ListView.class, null).getCount());
  }

  @Test
  public void closedImportRejectsOldHandlesAndCannotCarryBookmarksIntoAnotherImport() {
    assertTrue(archive.open(chat, null));
    settle();
    ListView list = get(ListView.class, null);
    assertTrue(list.performItemClick(list.getAdapter().getView(0, null, list), 0, 0));
    android.app.AlertDialog prompt = (android.app.AlertDialog) ShadowDialog.getLatestDialog();
    archive.dismiss();
    prompt.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
    settle();
    assertFalse(archive.open(chat, null));
    assertFalse(archive.openEntry(chat, 0));
    archive = new LocalArchive(activity.get(), source, false, () -> {});
    assertTrue(archive.open(archive.model().chats().get(0), null));
    settle();
    assertTrue(get(View.class, "查看稍后看").performClick());
    assertEquals(0, get(ListView.class, null).getCount());
  }

  @Test
  public void combinedSenderAndKeywordUseRowPositionsWithNoWraparound() {
    ArchiveSearch index = new ArchiveSearch(source.chats.get(0).messages);
    index.filter(" PLAN ", "", -1);
    assertEquals(2, index.count());
    assertEquals(2, index.row(index.index()));
    assertFalse(index.move(1));
    assertTrue(index.move(-1));
    assertEquals(0, index.row(index.index()));
    assertFalse(index.move(-1));
    index.filter("plan", "ali", -1);
    assertEquals(1, index.count());
    assertEquals(0, index.row(0));
    index.filter("", "BOB", -1);
    assertEquals(2, index.count());
    index.filter("bob", "Alice", -1);
    assertEquals(0, index.count());
    assertEquals(-1, index.index());
    assertFalse(index.move(1));
    index.filter("", "", 1);
    assertEquals(4, index.count());
    assertEquals(1, index.index());
    assertFalse(index.filtered());
  }

  @Test
  public void searchOpensAllMatchesWithNavigationAndSenderNarrowing() {
    assertEquals("Bob  plan 2", archive.hit(chat, "plan"));
    assertTrue(archive.open(chat, null));
    settle();
    Dialog dialog = ShadowDialog.getLatestDialog();
    assertTrue(
        (dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
    ListView list = get(ListView.class, null);
    assertEquals(2, list.getCount());
    assertSame(source.chats.get(0).messages.get(2), list.getItemAtPosition(1));
    assertFalse(get(View.class, "下一个匹配").isEnabled());
    assertTrue(get(View.class, "上一个匹配").performClick());
    get(TextView.class, "1 / 2 条匹配");
    assertTrue(get(View.class, "下一个匹配").performClick());
    get(TextView.class, "2 / 2 条匹配");
    EditText author = get(EditText.class, "按发送人筛选");
    assertFalse(author.isSaveEnabled());
    author.setText("Alice");
    settle();
    assertEquals(1, list.getCount());
    assertSame(source.chats.get(0).messages.get(0), list.getItemAtPosition(0));
    assertTrue(list.performItemClick(list.getAdapter().getView(0, null, list), 0, 0));
    assertEquals(4, list.getCount());
    get(TextView.class, "1 / 4 条消息");
  }

  @Test
  public void directJumpBypassesSearchAndRejectsStaleHandlesAndOutOfBounds() {
    assertSame(source.chats, archive.threads());
    archive.hit(chat, "plan");
    assertFalse(archive.openEntry(chat, -1));
    assertFalse(archive.openEntry(chat, 4));
    assertFalse(archive.openEntry(null, 0));
    LocalArchive other = new LocalArchive(activity.get(), source, false, () -> {});
    assertFalse(archive.openEntry(other.model().chats().get(0), 0));
    assertTrue(archive.openEntry(chat, 1));
    settle();
    get(TextView.class, "2 / 4 条消息");
    assertEquals("", get(EditText.class, "搜索消息或发送人").getText().toString());
    assertTrue(archive.open(chat, null));
    settle();
    get(TextView.class, "2 / 2 条匹配");
  }

  @Test
  public void titleOnlyResultShowsNoFalseHitsAndInputsAreBounded() {
    assertNull(archive.hit(chat, "仅标题"));
    assertTrue(archive.open(chat, null));
    settle();
    get(TextView.class, "0 条匹配");
    assertEquals(0, get(ListView.class, null).getCount());
    assertFalse(get(View.class, "上一个匹配").isEnabled());
    assertFalse(get(View.class, "下一个匹配").isEnabled());
    String oversized = new String(new char[300]).replace((char) 0, 'x');
    EditText query = get(EditText.class, "搜索消息或发送人");
    query.setText(oversized);
    assertEquals(ArchiveSearch.LIMIT, query.length());
    assertTrue(get(View.class, "清除筛选并查看全部").performClick());
    settle();
    get(TextView.class, "4 / 4 条消息");
    assertNull(archive.hit(chat, oversized));
    assertTrue(archive.open(chat, null));
    settle();
    get(TextView.class, "未执行搜索");
  }
}
