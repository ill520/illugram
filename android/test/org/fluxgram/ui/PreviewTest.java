// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import org.fluxgram.preview.MainActivity;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public final class PreviewTest {
  private Board start() {
    MainActivity app = Robolectric.buildActivity(MainActivity.class).setup().get();
    FrameLayout root = app.findViewById(android.R.id.content);
    assertEquals(1, root.getChildCount());
    return (Board) root.getChildAt(0);
  }

  private void draw(Board v, String file) throws IOException {
    org.robolectric.shadows.ShadowLooper.idleMainLooper(
        220, java.util.concurrent.TimeUnit.MILLISECONDS);
    boolean narrow = file.startsWith("small") || file.startsWith("large");
    int w = narrow ? 640 : 780, h = narrow ? 1180 : 1688;
    v.measure(
        View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
    v.layout(0, 0, w, h);
    org.robolectric.shadows.ShadowLooper.idleMainLooper(
        60, java.util.concurrent.TimeUnit.MILLISECONDS);
    v.measure(
        View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
    v.layout(0, 0, w, h);
    Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    v.draw(new Canvas(bitmap));
    File dir = new File("build/previews");
    dir.mkdirs();
    try (FileOutputStream stream = new FileOutputStream(new File(dir, file + ".png"))) {
      assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream));
    }
    bitmap.recycle();
  }

  @Test
  public void documentPickerImportsSampleAndReturnsToDemo() throws Exception {
    org.robolectric.android.controller.ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity app = controller.get();
    try {
      FrameLayout root = app.findViewById(android.R.id.content);
      View original = root.getChildAt(0);
      app.refresh();
      org.robolectric.shadows.ShadowActivity shadow = Shadows.shadowOf(app);
      android.content.Intent picker = shadow.getNextStartedActivityForResult().intent;
      assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, picker.getAction());
      assertTrue(picker.hasCategory(android.content.Intent.CATEGORY_OPENABLE));
      android.net.Uri uri = android.net.Uri.parse("content://org.fluxgram.test/sample.json");
      byte[] sample = java.nio.file.Files.readAllBytes(new File("examples/sample.json").toPath());
      Shadows.shadowOf(app.getContentResolver())
          .registerInputStream(uri, new ByteArrayInputStream(sample));
      shadow.receiveResult(
          picker, android.app.Activity.RESULT_OK, new android.content.Intent().setData(uri));
      long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
      while (root.getChildAt(0) == original && System.nanoTime() < deadline) {
        Thread.sleep(10);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
      }
      assertNotSame(original, root.getChildAt(0));
      assertTrue(
          (app.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
      Board board = (Board) root.getChildAt(0);
      ListView list = list(board);
      assertEquals(3, list.getAdapter().getCount());
      draw(board, "import");
      app.onBackPressed();
      assertNotSame(board, root.getChildAt(0));
      assertEquals(
          0, app.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
    } finally {
      controller.pause().stop().destroy();
    }
  }

  @Test
  public void readingAnArchiveCannotLeaveAnUnsubmittedEditorBehind() throws Exception {
    try (org.robolectric.android.controller.ActivityController<MainActivity> handle =
        Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity app = handle.get();
      Board board = (Board) ((FrameLayout) app.findViewById(android.R.id.content)).getChildAt(0);
      ListView chats = list(board);
      org.fluxgram.core.Desk.Chat first = (org.fluxgram.core.Desk.Chat) chats.getItemAtPosition(1);
      assertTrue(app.acceptsDraft(first));
      java.lang.reflect.Field busy = MainActivity.class.getDeclaredField("busy");
      busy.setAccessible(true);
      busy.setBoolean(app, true);
      board.changed();
      org.robolectric.shadows.ShadowLooper.idleMainLooper();
      assertFalse(app.canDraft());
      assertFalse(app.acceptsDraft(first));
      assertTrue(
          chats.getOnItemLongClickListener().onItemLongClick(chats, chats.getChildAt(1), 1, 0));
      org.robolectric.shadows.ShadowLooper.idleMainLooper();
      android.app.AlertDialog dialog =
          org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      ListView items = dialog.getListView();
      for (int i = 0; i < items.getCount(); i++)
        assertNotEquals("起草回复", items.getItemAtPosition(i));
      dialog.dismiss();
      busy.setBoolean(app, false);
      board.changed();
      assertTrue(app.acceptsDraft(first));
    }
  }

  @Test
  public void resettingDemoExplainsTemplateRetentionAndRequiresConfirmation() {
    try (org.robolectric.android.controller.ActivityController<MainActivity> handle =
        Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity app = handle.get();
      FrameLayout root = app.findViewById(android.R.id.content);
      View before = root.getChildAt(0);
      app.extra();
      android.app.AlertDialog prompt =
          org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      assertTrue(prompt.isShowing());
      TextView v = prompt.findViewById(android.R.id.message);
      assertTrue(v.getText().toString().contains("模板会保留"));
      prompt.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick();
      org.robolectric.shadows.ShadowLooper.idleMainLooper();
      assertSame(before, root.getChildAt(0));
      app.extra();
      prompt = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      prompt.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
      org.robolectric.shadows.ShadowLooper.idleMainLooper();
      assertNotSame(before, root.getChildAt(0));
    }
  }

  @Test
  public void exampleDialogDoesNotOpenFilePickerAndCannotOutliveActivity() {
    org.robolectric.android.controller.ActivityController<MainActivity> handle =
        Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity app = handle.get();
    FrameLayout root = app.findViewById(android.R.id.content);
    Board board = (Board) root.getChildAt(0);
    ListView list = list(board);
    org.fluxgram.core.Desk.Chat first = (org.fluxgram.core.Desk.Chat) list.getItemAtPosition(1);
    assertTrue(app.open(first, null));
    android.app.AlertDialog chat = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(chat.isShowing());
    app.refresh();
    assertNull(Shadows.shadowOf(app).getNextStartedActivityForResult());
    handle.pause().stop().destroy();
    org.robolectric.shadows.ShadowLooper.idleMainLooper();
    assertFalse(chat.isShowing());
  }

  @Test
  public void renderLocalBriefAndBatchSelection() throws IOException {
    android.app.Activity host = Robolectric.buildActivity(android.app.Activity.class).setup().get();
    byte[] sample = java.nio.file.Files.readAllBytes(new File("examples/sample.json").toPath());
    LocalArchive local =
        new LocalArchive(
            host, ExportReader.read(new ByteArrayInputStream(sample)), false, () -> {});
    org.fluxgram.core.Desk desk = local.model();
    for (org.fluxgram.core.Desk.Chat c : desk.chats())
      desk.level(c, org.fluxgram.core.Guard.Level.READ);
    desk.toggle(desk.chats().get(1));
    Board board = new Board(host, desk, local, false);
    host.setContentView(board);
    LinearLayout nav = (LinearLayout) board.getChildAt(board.getChildCount() - 1);
    nav.getChildAt(1).performClick();
    draw(board, "daily");
    checkLabels(board, "文字消息", "当日聊天", "待办聊天");
    nav.getChildAt(0).performClick();
    draw(board, "import-marked");
    ListView list = list(board);
    list.getOnItemLongClickListener().onItemLongClick(list, list.getChildAt(1), 1, 1);
    org.robolectric.shadows.ShadowLooper.idleMainLooper();
    ListView options =
        org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getListView();
    int multi = options.getCount() - 1;
    assertEquals("多选整理待办", options.getItemAtPosition(multi));
    options.performItemClick(options.getAdapter().getView(multi, null, options), multi, multi);
    org.robolectric.shadows.ShadowLooper.idleMainLooper();
    list.performItemClick(list.getAdapter().getView(2, null, list), 2, 2);
    draw(board, "batch");
    checkLabels(board, "已选 2", "添加待办", "完成待办");
    local.dismiss();
    board.dismissOverlay();
  }

  @Test
  public void rendersDashboardAndOpensReport() throws IOException {
    Board board = start();
    draw(board, "inbox");
    ListView list = list(board);
    assertEquals(11, list.getAdapter().getCount());
    LinearLayout nav = (LinearLayout) board.getChildAt(board.getChildCount() - 1);
    nav.getChildAt(1).performClick();
    draw(board, "report");
    assertEquals(10, list.getAdapter().getCount());
    nav.getChildAt(3).performClick();
    draw(board, "permissions");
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

  private static ListView list(Board board) {
    ListView found = findList(board);
    assertNotNull("Missing chat list", found);
    return found;
  }

  @Test
  @Config(qualifiers = "zh-rCN-w320dp-h590dp-xhdpi")
  public void rendersSmall() throws IOException {
    Board board = start();
    draw(board, "small");
    LinearLayout nav = (LinearLayout) board.getChildAt(board.getChildCount() - 1);
    nav.getChildAt(1).performClick();
    draw(board, "small-report");
  }

  @Test
  @Config(qualifiers = "+night")
  public void rendersDark() throws IOException {
    draw(start(), "night");
  }

  private static TextView label(View view, String text) {
    if (view.getVisibility() != View.VISIBLE) return null;
    if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) {
      return (TextView) view;
    }
    if (view instanceof ViewGroup) {
      ViewGroup parent = (ViewGroup) view;
      for (int i = 0; i < parent.getChildCount(); i++) {
        TextView child = label(parent.getChildAt(i), text);
        if (child != null) return child;
      }
    }
    return null;
  }

  private static void checkLabels(ViewGroup root, String... texts) {
    for (String text : texts) {
      TextView item = label(root, text);
      assertNotNull("Missing " + text, item);
      // The preview is drawn directly into a board-sized bitmap, independent of the
      // parent activity's status and navigation insets. Check that exact viewport.
      Rect visible = new Rect(0, 0, item.getWidth(), item.getHeight());
      root.offsetDescendantRectToMyCoords(item, visible);
      assertTrue(
          text + " outside preview " + visible,
          new Rect(0, 0, root.getWidth(), root.getHeight()).contains(visible));
      assertNotNull(text, item.getLayout());
      assertTrue(text + " vertical clipping", visible.height() >= item.getLayout().getHeight());
      for (int i = 0; i < item.getLineCount(); i++) {
        assertEquals(text + " ellipsis", 0, item.getLayout().getEllipsisCount(i));
        assertTrue(
            text + " horizontal clipping", visible.width() + 1 >= item.getLayout().getLineWidth(i));
      }
    }
  }

  private void largeText(String file, float scale) throws IOException {
    float previous = RuntimeEnvironment.getFontScale();
    try {
      RuntimeEnvironment.setFontScale(scale);
      Board board = start();
      assertEquals(scale, board.getResources().getConfiguration().fontScale, 0.01f);
      draw(board, file);
      LinearLayout nav = (LinearLayout) board.getChildAt(board.getChildCount() - 1);
      checkLabels(nav, "收件箱", "简报", "待办", "权限");
      checkLabels(board, "收件箱", "全部账号", "全部", "未读", "提及我", "回复我", "静音", "设计协作组", "8", "@ 提及我");
      nav.getChildAt(1).performClick();
      draw(board, file + "-report");
      checkLabels(board, "当前概览", "整理未读", "64", "2", "未读消息", "提及我", "静音聊天");
    } finally {
      RuntimeEnvironment.setFontScale(previous);
    }
  }

  @Test
  @Config(qualifiers = "zh-rCN-w320dp-h590dp-xhdpi")
  public void rendersLargeLight() throws IOException {
    largeText("large", 1.5f);
  }

  @Test
  @Config(qualifiers = "zh-rCN-w320dp-h590dp-night-xhdpi")
  public void rendersLargeNight() throws IOException {
    largeText("large-night", 2f);
  }
}
