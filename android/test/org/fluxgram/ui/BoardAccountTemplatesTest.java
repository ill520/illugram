// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.core.Guard;
import org.fluxgram.ui.NativeMenu.Target;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

/** 合成双账号。真实 Board、编辑器和模板控件，模板文件读写使用内存替身。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w360dp-h800dp-mdpi",
    shadows = BoardAccountTemplatesTest.MemoryTemplates.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public final class BoardAccountTemplatesTest implements Board.Host {
  // 测试进程没有设备密钥库。仅替换模板存储，弹窗仍由真实起草框的按钮创建。
  @Implements(value = TemplateFiles.class, isInAndroidSdk = false)
  public static class MemoryTemplates {
    private static byte[] bytes;
    @Resetter public static void reset() { bytes = null; }
    @Implementation public byte[] read(String key) {
      assertEquals(ReplyTemplates.key(1), key);
      return bytes;
    }
    @Implementation public void write(String key, byte[] value) {
      assertEquals(ReplyTemplates.key(1), key);
      bytes = value;
    }
    @Implementation public void remove(String key) { fail("不应删除模板"); }
  }

  private ActivityController<Activity> controller;
  private Board board;
  private Desk desk;
  private Chat work, other;
  private boolean zh, dark, large;
  private int changes;

  public String source() { return "示例数据 · Demo"; }
  public boolean nativeEditor() { return true; }
  public boolean hasNativeChatList() { return true; }
  public boolean currentAccount(Chat c) { return c.owner == work.owner; }
  public void accountFilterChanged() { changes++; }
  public void refresh() {}
  public void extra() { fail("筛选账号不应打开文件"); }
  public boolean open(Chat chat, String draft) { throw new AssertionError("未确认就跳转到聊天"); }

  private String label(String cn, String en) { return zh ? cn : en; }
  private static void settle() { ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS); }

  private void mount() {
    close();
    MemoryTemplates.reset();
    changes = 0;
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    long now = System.currentTimeMillis();
    work = new Chat(1, 0, 7, 11, label("工作", "Work"), label("设计组", "Design"),
        label("确认海报尺寸", "Check poster size"), 1, 0, false, false, now, true);
    other = new Chat(2, 1, 7, 12, label("个人", "Personal"), label("小林", "Lin"),
        label("周末见", "See you this weekend"), 0, 0, false, false, now, true);
    desk = new Desk(new Prefs(activity.getSharedPreferences("synthetic-accounts", 0), 0));
    desk.replace(Arrays.asList(work, other), work.owner);
    desk.level(work, Guard.Level.REVIEW);
    board = new Board(activity, desk, this, dark);
    activity.setContentView(board);
    settle();
  }

  @After public void close() {
    if (board != null) board.dismissOverlay();
    if (controller != null) controller.close();
    controller = null;
    board = null;
  }

  private static View find(View view, Object key) {
    if (view.getVisibility() != View.VISIBLE) return null;
    if (key instanceof Class && ((Class<?>) key).isInstance(view)) return view;
    if (view instanceof TextView && ((TextView) view).getText().toString().equals(key)) return view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = find(group.getChildAt(i), key);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static AlertDialog modal() {
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(dialog);
    assertTrue(dialog.isShowing());
    assertNotEquals(0, dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
    return dialog;
  }

  private static void choose(String label) {
    ListView options = modal().getListView();
    for (int i = 0; i < options.getCount(); i++) {
      if (!label.equals(options.getItemAtPosition(i))) continue;
      View row = options.getAdapter().getView(i, null, options);
      assertTrue(options.performItemClick(row, i, options.getItemIdAtPosition(i)));
      settle();
      return;
    }
    fail(label);
  }

  private void filter() throws IOException {
    board.openSection(Target.ACCOUNTS);
    settle();
    assertNull(find(board, source()));
    assertNull(find(board, label("收件箱", "Inbox")));
    assertNotNull(find(board, label("跨账号筛选聊天", "Multi-account filter")));
    AlertDialog picker = modal();
    assertEquals(3, picker.getListView().getCount());
    assertEquals(0, picker.getListView().getCheckedItemPosition());
    picture("ACCOUNT_PICKER", picker);
    choose(other.account);
    assertFalse(picker.isShowing());
    assertEquals(1, changes);
    assertTrue(currentAccount(work));
    assertNull(find(board, work.title));
    assertNotNull(find(board, other.title));
    picture("ACCOUNTS");
    board.openSection(Target.ACCOUNTS);
    settle();
    ListView options = modal().getListView();
    assertEquals(other.account, options.getItemAtPosition(options.getCheckedItemPosition()));
    choose(work.account);
    assertEquals(2, changes);
    assertNotNull(find(board, work.title));
    assertNull(find(board, other.title));
    assertFalse(board.back(false));
  }

  private void templates() throws IOException {
    ListView list = (ListView) find(board, ListView.class);
    int pos = list.getHeaderViewsCount();
    assertSame(work, list.getItemAtPosition(pos));
    View row = list.getAdapter().getView(pos, null, list);
    assertTrue(list.getOnItemLongClickListener().onItemLongClick(list, row, pos, list.getItemIdAtPosition(pos)));
    settle();
    choose(label("起草回复", "Draft reply"));
    AlertDialog form = modal();
    TextView warning = form.findViewById(android.R.id.message);
    assertNotNull(warning);
    assertTrue(warning.isShown());
    assertTrue(warning.getText().toString().contains(label(
        "离开页面或切到后台会丢失未提交的文字", "Leaving this page or switching apps discards unsubmitted text")));
    EditText editor = (EditText) find(form.getWindow().getDecorView(), EditText.class);
    assertFalse(editor.isSaveEnabled());
    assertEquals("", editor.getText().toString());
    String reply = label("收到，我核对后回复。", "Thanks, I’ll check and reply.");
    editor.setText(reply);
    assertNull(desk.pending(work));
    assertTrue(form.getButton(AlertDialog.BUTTON_NEUTRAL).performClick());
    settle();
    AlertDialog empty = modal();
    assertNotSame(form, empty);
    assertTrue(form.isShowing());
    String save = label("保存当前输入为模板", "Save current text as template");
    assertNotNull(find(empty.getWindow().getDecorView(), save));
    picture("TEMPLATES_EMPTY", form, empty);
    assertTrue(empty.getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
    settle();
    assertFalse(empty.isShowing());
    assertEquals(reply, editor.getText().toString());
    assertNull(desk.pending(work));

    assertTrue(form.getButton(AlertDialog.BUTTON_NEUTRAL).performClick());
    settle();
    AlertDialog saved = modal();
    assertTrue(find(saved.getWindow().getDecorView(), save).performClick());
    settle();
    assertTrue(saved.getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
    settle();
    editor.setText("[]");
    editor.setSelection(1);
    assertTrue(form.getButton(AlertDialog.BUTTON_NEUTRAL).performClick());
    settle();
    AlertDialog templates = modal();
    View insert = find(templates.getWindow().getDecorView(), reply);
    assertNotNull(insert);
    picture("TEMPLATES", form, templates);
    assertTrue(insert.performClick());
    settle();
    assertFalse(templates.isShowing());
    assertTrue(form.isShowing());
    assertEquals("[" + reply + "]", editor.getText().toString());
    assertNull(desk.pending(work));
    assertTrue(form.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
    settle();
    assertEquals("[" + reply + "]", desk.pending(work).text);
    assertNull(desk.pending(other));
    assertNotNull(find(board, label("待我审核的回复", "Replies to approve")));
  }

  // 分层绘制实际控件。弹窗居中和背景遮罩按窗口参数重建，无系统栏和输入法。
  private void picture(String page, AlertDialog... dialogs) throws IOException {
    board.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
    board.layout(0, 0, 360, 800);
    assertEquals(360, board.getWidth());
    assertEquals(800, board.getHeight());
    String dir = System.getenv("ILL_ART");
    if (dir == null || dir.isEmpty()) return;
    File folder = new File(dir);
    assertTrue(folder.isDirectory() || folder.mkdirs());
    String name = "B6-" + page + label("-zh", "-en") + (dark ? "-dark" : "-light")
        + (large ? "-360-large" : "-360") + "-synthetic.png";
    Bitmap bitmap = Bitmap.createBitmap(360, 800, Bitmap.Config.ARGB_8888);
    try (FileOutputStream out = new FileOutputStream(new File(folder, name))) {
      Canvas canvas = new Canvas(bitmap);
      board.draw(canvas);
      for (AlertDialog dialog : dialogs) {
        Window window = dialog.getWindow();
        View view = window.getDecorView();
        assertTrue(view.getWidth() > 0 && view.getWidth() <= 360);
        assertTrue(view.getHeight() > 0 && view.getHeight() <= 800);
        canvas.drawColor(Color.argb(Math.round(255 * window.getAttributes().dimAmount), 0, 0, 0));
        canvas.save();
        canvas.translate((360 - view.getWidth()) / 2f, (800 - view.getHeight()) / 2f);
        view.draw(canvas);
        canvas.restore();
      }
      Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
      mark.setTextSize(13);
      mark.setColor(dark || dialogs.length > 0 ? 0xffeef5fb : 0xff586c7c);
      canvas.drawText(label("合成测试", "Synthetic test"), 18, 776, mark);
      assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
    } finally {
      bitmap.recycle();
    }
  }

  private void runExamples(boolean chinese) throws IOException {
    zh = chinese;
    assertEquals(zh, UiText.locale().getLanguage().equals("zh"));
    float original = RuntimeEnvironment.getFontScale();
    try {
      for (boolean enlarged : new boolean[]{false, true}) {
        large = enlarged;
        RuntimeEnvironment.setFontScale(large ? 1.45f : 1f);
        for (boolean night : new boolean[]{false, true}) {
          dark = night;
          mount();
          filter();
          templates();
        }
      }
    } finally {
      RuntimeEnvironment.setFontScale(original);
    }
  }

  @Test public void chinese() throws IOException { runExamples(true); }
  @Test @Config(qualifiers = "en-rUS-w360dp-h800dp-mdpi")
  public void english() throws IOException { runExamples(false); }
}
