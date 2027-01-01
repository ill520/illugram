// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.mobile;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.fluxgram.core.Desk;
import org.fluxgram.mobile.Conversation.Row;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

/** No Telegram connection. All state changes are captured by a local fake. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w320dp-h590dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class ConversationTest {
  private final Desk.Chat chat =
      new Desk.Chat(123, 0, -504, 7, "工作", "设计协作组", "", 12, 0, false, false, 0L, true);
  private final ArrayList<Long> read = new ArrayList<>();
  private final ArrayList<String> sent = new ArrayList<>();
  private Consumer<String> callback;
  private int back, older;
  private ActivityController<Activity> controller;
  private Conversation page;
  private ListView list;
  private final Conversation.Actions actions =
      new Conversation.Actions() {
        public void back() {
          back++;
        }

        public void older() {
          older++;
        }

        public void submit(String text, Consumer<String> done) {
          sent.add(text);
          callback = done;
        }

        public void viewed(long[] ids) {
          for (long id : ids) read.add(id);
        }
      };

  private static void settle() {
    ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS);
  }

  private static <T extends View> T find(View v, Class<T> type, String value) {
    if (v.getVisibility() != View.VISIBLE) return null;
    if (type.isInstance(v)
        && (value == null
            || value.equals(v.getContentDescription())
            || (v instanceof TextView && value.equals(((TextView) v).getText().toString()))))
      return type.cast(v);
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        T result = find(g.getChildAt(i), type, value);
        if (result != null) return result;
      }
    }
    return null;
  }

  private void start(boolean dark, boolean write, String text) {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity a = controller.get();
    page = new Conversation(a, dark, chat, text, write, actions);
    a.setContentView(page);
    controller.windowFocusChanged(true);
    settle();
    list = find(page, ListView.class, null);
    assertNotNull(list);
  }

  @After
  public void teardown() {
    if (page != null) page.dispose();
    if (controller != null) controller.close();
  }

  private TextView label(String name) {
    TextView t = find(page, TextView.class, name);
    assertNotNull(name, t);
    return t;
  }

  private void click(String text) {
    assertTrue(label(text).performClick());
    settle();
  }

  private AlertDialog review() {
    click("发送");
    AlertDialog d = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(d.isShowing());
    return d;
  }

  private void confirm(AlertDialog d) {
    assertTrue(d.getButton(DialogInterface.BUTTON_POSITIVE).performClick());
    settle();
  }

  private static List<Row> rows(int first, int last) {
    List<Row> result = new ArrayList<>();
    for (int i = first; i <= last; i++) {
      result.add(new Row(i, 1700000000000L + i * 1000L, (i % 2) == 0, "小林", "第" + i + "条", null));
    }
    return result;
  }

  @Test
  public void draftNeedsConfirmationAndFailureKeepsExactText() {
    String value = "  方案已确认\n周五再对一遍。  ";
    start(false, true, value);
    EditText editor = find(page, EditText.class, null);
    assertNotNull(editor);
    assertFalse(editor.isSaveEnabled());
    assertEquals(value, editor.getText().toString());
    AlertDialog d = review();
    assertTrue(sent.isEmpty());
    assertTrue((d.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
    String info = ((TextView) d.findViewById(android.R.id.message)).getText().toString();
    for (String part : new String[] {"工作", "设计协作组", "123", "-504", value})
      assertTrue(info.contains(part));
    d.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
    settle();
    assertTrue(sent.isEmpty());
    confirm(review());
    assertEquals(Collections.singletonList(value), sent);
    assertFalse(editor.isEnabled());
    assertFalse(label("发送").isEnabled());
    Consumer<String> first = callback;
    first.accept("当前账号已切换");
    settle();
    assertTrue(editor.isEnabled());
    assertEquals(value, editor.getText().toString());
    label("当前账号已切换");
    assertEquals(1, sent.size());
    confirm(review());
    first.accept(null);
    settle();
    assertEquals(value, editor.getText().toString());
    callback.accept(null);
    settle();
    assertEquals(2, sent.size());
    assertEquals("", editor.getText().toString());
    label("已提交，送达状态请查看消息");
  }

  @Test
  public void staleOrEmptyDraftAndDisposedViewCannotSubmit() {
    start(false, true, "   ");
    click("发送");
    label("请输入消息");
    EditText editor = find(page, EditText.class, null);
    editor.setText("第一版");
    AlertDialog d = review();
    editor.setText("修订版");
    confirm(d);
    assertTrue(sent.isEmpty());
    label("内容已更改，请重新确认");
    confirm(review());
    assertEquals(Collections.singletonList("修订版"), sent);
    page.dispose();
    callback.accept(null);
    page.display(rows(1, 8), true, "");
    settle();
    assertEquals(0, page.getChildCount());
    assertTrue(read.isEmpty());
  }

  @Test
  public void readOnlyNightHandlesEmptyFailurePagingAndLiteralText() {
    start(true, false, "不能显示的草稿");
    assertNull(find(page, EditText.class, null));
    assertNull(find(page, TextView.class, "不能显示的草稿"));
    page.display(Collections.emptyList(), false, null);
    settle();
    label("暂无消息");
    page.display(Collections.emptyList(), true, "无法加载历史消息");
    settle();
    label("无法加载历史消息");
    click("加载更早的消息");
    assertEquals(1, older);
    assertFalse(label("正在加载…").isEnabled());
    String link = "https://example.invalid/file";
    page.display(
        Collections.singletonList(new Row(41, 1700000000000L, false, "小林", link, "")), false, null);
    settle();
    TextView t = label(link);
    assertEquals(0, t.getUrls().length);
    assertFalse(t.getLinksClickable());
    assertEquals(Collections.singletonList(41L), read);
    assertTrue(sent.isEmpty());
    click("返回");
    assertEquals(1, back);
  }

  @Test
  public void reportsVisibleInboundOnceAndKeepsAnchorDuringPrepend() {
    start(false, true, null);
    controller.windowFocusChanged(false);
    page.display(rows(31, 90), true, "");
    settle();
    assertTrue(read.isEmpty());
    controller.windowFocusChanged(true);
    settle();
    assertFalse(read.isEmpty());
    assertTrue(list.getFirstVisiblePosition() > 0);
    for (long id : read) {
      assertTrue(id % 2 == 1);
      assertTrue(
          id >= 31 + list.getFirstVisiblePosition() && id <= 31 + list.getLastVisiblePosition());
    }
    int initial = read.size();
    page.display(rows(31, 90), true, "");
    settle();
    assertEquals(initial, read.size());
    list.setSelectionFromTop(7, 0);
    settle();
    assertTrue(read.size() > initial);
    long anchor = list.getItemIdAtPosition(list.getFirstVisiblePosition());
    int offset = list.getChildAt(0).getTop();
    click("加载更早的消息");
    page.display(rows(1, 90), true, "");
    settle();
    assertEquals(anchor, list.getItemIdAtPosition(list.getFirstVisiblePosition()));
    assertEquals(offset, list.getChildAt(0).getTop());
    page.display(rows(1, 91), true, "");
    settle();
    assertFalse(read.contains(91L));
    click("查看新消息 ↓");
    assertTrue(read.contains(91L));
    assertEquals(new HashSet<>(read).size(), read.size());
  }
}
