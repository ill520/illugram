// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Parcel;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.preview.MainActivity;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w320dp-h590dp-port-night-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class RotationTest {
  private ActivityController<MainActivity> controller;
  private MainActivity app;
  private Board board;
  private ListView chats;

  @Before
  public void start() throws PackageManager.NameNotFoundException {
    controller = Robolectric.buildActivity(MainActivity.class).setup();
    app = controller.get();
    // The JVM harness has no merged manifest. Mirror preview/AndroidManifest.xml here.
    PackageManager pm = app.getPackageManager();
    ActivityInfo info = pm.getActivityInfo(app.getComponentName(), 0);
    info.configChanges = ActivityInfo.CONFIG_ORIENTATION | ActivityInfo.CONFIG_SCREEN_SIZE
        | ActivityInfo.CONFIG_KEYBOARD_HIDDEN;
    Shadows.shadowOf(pm).addOrUpdateActivity(info);
    bindBoard();
  }

  private void bindBoard() {
    app = controller.get();
    ViewGroup root = app.findViewById(android.R.id.content);
    board = (Board) root.getChildAt(0);
    chats = find(board, ListView.class, null);
    assertNotNull(chats);
  }

  @After
  public void stop() {
    if (controller != null) controller.close();
  }

  private static <T extends View> T find(View view, Class<T> type, String description) {
    if (view.getVisibility() != View.VISIBLE) return null;
    if (type.isInstance(view)
        && (description == null || description.equals(view.getContentDescription())))
      return type.cast(view);
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        T child = find(group.getChildAt(i), type, description);
        if (child != null) return child;
      }
    }
    return null;
  }

  private static void tap(View root, String description) {
    View button = find(root, View.class, description);
    assertNotNull(description, button);
    assertTrue(button.isEnabled());
    assertTrue(button.performClick());
  }

  private void rotate(boolean landscape, Dialog... windows) {
    Configuration next = new Configuration(app.getResources().getConfiguration());
    next.orientation =
        landscape ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
    next.screenWidthDp = landscape ? 590 : 320;
    next.screenHeightDp = landscape ? 320 : 590;
    controller.configurationChange(next);
    assertSame(app, controller.get());
    assertEquals(next.orientation, app.getResources().getConfiguration().orientation);
    // Dialog decor lives in separate windows. Model the reduced usable height without a real IME.
    for (Dialog window : windows)
      window.getWindow().getDecorView().dispatchConfigurationChanged(next);
    ShadowLooper.idleMainLooper(240, TimeUnit.MILLISECONDS);
    int height = landscape ? 240 : 590;
    layout(board, next.screenWidthDp, height);
    for (Dialog window : windows) {
      assertTrue(window.isShowing());
      if (!(window instanceof AlertDialog)) {
        ViewGroup root = window.findViewById(android.R.id.content);
        layout(root.getChildAt(0), next.screenWidthDp, height);
      }
    }
  }

  private static void layout(View view, int width, int height) {
    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
    view.layout(0, 0, width, height);
  }

  private EditText search(String text) {
    tap(board, "搜索聊天");
    EditText input = find(board, EditText.class, null);
    assertNotNull(input);
    assertFalse(input.isSaveEnabled());
    input.setText(text);
    return input;
  }

  private void chooseAccount(String label) {
    tap(board, "筛选账号");
    ListView options = ((AlertDialog) ShadowDialog.getLatestDialog()).getListView();
    for (int i = 0; i < options.getCount(); i++) {
      if (label.equals(options.getItemAtPosition(i))) {
        View option = options.getAdapter().getView(i, null, options);
        assertTrue(options.performItemClick(option, i, options.getItemIdAtPosition(i)));
        ShadowLooper.idleMainLooper();
        return;
      }
    }
    fail(label);
  }

  private void recreate() {
    MainActivity before = app;
    controller.recreate();
    bindBoard();
    assertNotSame(before, app);
    ShadowLooper.idleMainLooper(240, TimeUnit.MILLISECONDS);
  }

  @Test
  public void configurationRebuildKeepsPendingSearchAndOriginalAccountOnly() {
    chooseAccount("个人");
    EditText old = search("  个人  ");
    // Force the rebuild path with a second, unhandled change. The device's exact trigger varies.
    Configuration next = new Configuration(app.getResources().getConfiguration());
    next.orientation = Configuration.ORIENTATION_LANDSCAPE;
    next.screenWidthDp = 590;
    next.screenHeightDp = 320;
    next.uiMode = (next.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_NO;
    controller.configurationChange(next);
    assertNotSame(app, controller.get());
    bindBoard();
    ShadowLooper.idleMainLooper(240, TimeUnit.MILLISECONDS);
    assertEquals("", old.getText().toString());
    EditText restored = find(board, EditText.class, null);
    assertNotNull(restored);
    assertEquals("  个人  ", restored.getText().toString());
    assertFalse(restored.isSaveEnabled());
    assertEquals("搜索当前列表", restored.getHint().toString());
    assertTrue(restored.hasFocus());
    assertTrue((restored.getImeOptions()
        & android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0);
    assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS,
        restored.getImportantForAutofill());
    assertEquals(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS,
        restored.getImportantForContentCapture());
    assertEquals(restored.length(), restored.getSelectionStart());
    assertEquals(restored.length(), restored.getSelectionEnd());
    restored.setText("");
    ShadowLooper.idleMainLooper(240, TimeUnit.MILLISECONDS);
    int start = chats.getHeaderViewsCount();
    assertEquals(4, chats.getCount() - start);
    for (int i = start; i < chats.getCount(); i++)
      assertEquals(2L, ((Chat) chats.getItemAtPosition(i)).owner);
    restored.setText("旅行计划");
    recreate();
    assertEquals("旅行计划", find(board, EditText.class, null).getText().toString());
    assertEquals(1, chats.getCount() - chats.getHeaderViewsCount());
    tap(board, "关闭搜索");
    chooseAccount("工作");
    recreate();
    assertNull(find(board, EditText.class, null));
  }

  @Test
  public void revokingThenRegrantingInvalidatesTheQueryEvenWhenTheFinalModeMatches() {
    EditText old = search("设计协作组");
    android.content.SharedPreferences prefs = app.getSharedPreferences("samples", 0);
    String key = "p:1/-100";
    int previous = prefs.getInt(key, -1);
    assertEquals(2, previous);
    prefs.edit().putInt(key, 0).apply();
    prefs.edit().putInt(key, previous).apply();
    ShadowLooper.idleMainLooper();
    assertNull(board.retainSearch());
    recreate();
    assertEquals("", old.getText().toString());
    assertNull(find(board, EditText.class, null));
  }

  @Test
  public void switchingAccountsOrClosingSearchBeforeRecreationDropsTheQuery() {
    chooseAccount("工作");
    EditText old = search("设计协作组");
    board.reset();
    chooseAccount("个人");
    recreate();
    assertEquals("", old.getText().toString());
    assertNull(find(board, EditText.class, null));
    search("只在这里查找");
    app.onBackPressed();
    recreate();
    assertNull(find(board, EditText.class, null));
  }

  @Test
  public void savedBundleAloneCannotRestoreAnEditorAfterProcessLoss() {
    String marker = "SyntheticQueryMustStayInMemory731";
    EditText original = search(marker);
    Bundle saved = new Bundle();
    controller.pause().saveInstanceState(saved).stop().destroy();
    assertEquals("", original.getText().toString());
    Parcel parcel = Parcel.obtain();
    try {
      parcel.writeBundle(saved);
      // Detect the ASCII marker in both byte strings and zero-padded UTF-16.
      String bytes = new String(parcel.marshall(), StandardCharsets.ISO_8859_1);
      assertFalse(bytes.replace("\0", "").contains(marker));
    } finally {
      parcel.recycle();
    }
    // Process-loss model: a new activity receives the Bundle, with no in-memory handoff.
    controller = Robolectric.buildActivity(MainActivity.class).setup(saved);
    bindBoard();
    ShadowLooper.idleMainLooper();
    assertNull(app.getLastNonConfigurationInstance());
    assertNull(find(board, EditText.class, null));
    tap(board, "搜索聊天");
    assertEquals("", find(board, EditText.class, null).getText().toString());
  }

  @Test
  public void importedArchiveAndItsSearchNeverEnterTheSampleHandoff() throws Exception {
    EditText sample = search("原有示例词");
    String data = "{'name':'本地合成','id':19,'messages':[{'id':1,'text':'合成行'}]}";
    ExportReader.Result source = ExportReader.read(new ByteArrayInputStream(
        data.replace('\'', '"').getBytes(StandardCharsets.UTF_8)));
    ReflectionHelpers.callInstanceMethod(app, "imported",
        ReflectionHelpers.ClassParameter.from(ExportReader.Result.class, source));
    bindBoard();
    assertEquals("", sample.getText().toString());
    EditText imported = search("合成行");
    assertNull(board.retainSearch());
    recreate();
    assertEquals("", imported.getText().toString());
    assertNull(find(board, EditText.class, null));
    assertTrue(app.canDraft());
  }

  @Test
  public void rotatingDuringSearchThenBackingOutCancelsThePendingReplacementQuery() {
    int all = chats.getCount();
    tap(board, "搜索聊天");
    EditText query = find(board, EditText.class, null);
    assertNotNull(query);
    query.setText("设计协作组");
    rotate(true);
    assertSame(query, find(board, EditText.class, null));
    assertEquals("设计协作组", query.getText().toString());
    int position = chats.getHeaderViewsCount();
    assertEquals(position + 1, chats.getCount());
    assertEquals("设计协作组", ((Chat) chats.getItemAtPosition(position)).title);
    assertTrue(chats.getHeight() >= 96);
    query.setText("无此合成聊天");
    app.onBackPressed();
    rotate(false);
    assertFalse(app.isFinishing());
    assertNull(find(board, EditText.class, null));
    assertEquals(all, chats.getCount());
    tap(board, "搜索聊天");
    assertEquals("", find(board, EditText.class, null).getText().toString());
  }

  @Test
  public void originalMessageSearchSurvivesRotationAndCancelledBookmarkStaysAbsent() {
    Chat sample = null;
    for (int i = chats.getHeaderViewsCount(); i < chats.getCount(); i++) {
      Chat row = (Chat) chats.getItemAtPosition(i);
      if ("设计协作组".equals(row.title)) sample = row;
    }
    assertNotNull(sample);
    assertTrue(app.open(sample, null));
    AlertDialog preview = (AlertDialog) ShadowDialog.getLatestDialog();
    assertTrue(preview.getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
    ShadowLooper.idleMainLooper();
    Dialog reader = ShadowDialog.getLatestDialog();
    assertNotSame(preview, reader);
    View root = reader.getWindow().getDecorView();
    EditText term = find(root, EditText.class, "搜索消息或发送人");
    EditText sender = find(root, EditText.class, "按发送人筛选");
    ListView messages = find(root, ListView.class, null);
    assertEquals(2, messages.getCount());
    Object original = messages.getItemAtPosition(1);
    term.setText("配色");
    sender.setText("示例原文");
    assertFalse(messages.isEnabled());
    rotate(true, reader);
    assertTrue(messages.isEnabled());
    assertTrue(messages.getHeight() >= 48);
    assertTrue(term.getWidth() > 0 && sender.getWidth() > 0);
    assertEquals(1, messages.getCount());
    assertSame(original, messages.getItemAtPosition(0));
    assertTrue(messages.getOnItemLongClickListener().onItemLongClick(
        messages, messages.getChildAt(0), 0, messages.getItemIdAtPosition(0)));
    AlertDialog prompt = (AlertDialog) ShadowDialog.getLatestDialog();
    rotate(false, reader, prompt);
    assertSame(prompt, ShadowDialog.getLatestDialog());
    assertTrue(prompt.getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
    rotate(true, reader);
    assertFalse(prompt.isShowing());
    assertEquals("配色", term.getText().toString());
    assertEquals("示例原文", sender.getText().toString());
    assertSame(original, messages.getItemAtPosition(0));
    tap(root, "清除筛选并查看全部");
    assertEquals(2, messages.getCount());
    tap(root, "查看稍后看");
    assertEquals(0, messages.getCount());
    tap(root, "关闭归档聊天");
    rotate(false);
    assertFalse(reader.isShowing());
    assertFalse(prompt.isShowing());
  }
}
