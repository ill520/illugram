// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static android.content.DialogInterface.*;
import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.core.DraftBook;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

/** QA4 第 16 至 19 项。真实工作台和导入器，合成宿主仅记录回调，不接入账号。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
@LooperMode(LooperMode.Mode.PAUSED)
public final class QaRouteDetailTest {
  private static final String ZH = "zh-rCN-w411dp-h891dp-mdpi";
  private static final String EN = "en-rUS-w411dp-h891dp-mdpi";
  private final ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup();
  private final Activity activity = controller.get();
  private final String text = "合成草稿 / Draft 19";
  private Board board;
  private Desk desk;
  private Chat chat;
  private LocalArchive archive;
  private boolean chinese, sameAccount = true, occupied;
  private int loads, kept, deleted, refreshed, opened;

  @After public void close() {
    if (archive != null) archive.dismiss();
    if (board != null) board.dismissOverlay();
    controller.close();
  }

  private String label(String zh, String en) { return chinese ? zh : en; }
  private void settle() { ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS); }

  private void mount(Board.Host host) {
    board = new Board(activity, desk, host, false);
    activity.setContentView(board);
    controller.windowFocusChanged(true);
    settle();
  }

  private void start(boolean zh, int route) {
    chinese = zh;
    chat = new Chat(1, 0, 7, route == 19 ? 11 : 0, "QA", "Sample", "", 0, 0,
        false, false, 1, true, route == 16);
    DraftBook.Storage unreadable = new DraftBook.Storage() {
      public byte[] read(String key) throws IOException { throw new IOException("合成读取失败"); }
      public void write(String key, byte[] bytes) { fail("不应写入旧库"); }
      public void remove(String key) { fail("不应直接删除旧库记录"); }
    };
    Prefs prefs = new Prefs(activity.getSharedPreferences("qa-detail", 0), route == 16 ? 1 : 2);
    desk = route == 18 ? new Desk(prefs, new DraftBook(unreadable, () -> 1800000000000L))
        : new Desk(prefs);
    desk.replace(Collections.singletonList(chat), 1);
    if (route == 19) assertTrue(desk.propose(chat, text));
    mount(new Board.Host() {
      public String source() { return "QA"; }
      public boolean nativeEditor() { return true; }
      public boolean currentAccount(Chat c) { return sameAccount && c == chat; }
      public void refresh() { refreshed++; }
      public void loadDetails(Chat c) { assertSame(chat, c); loads++; }
      public boolean existingDraft(Chat c) { assertSame(chat, c); return occupied; }
      public boolean open(Chat c, String draft) {
        assertEquals(19, route);
        assertSame(chat, c);
        assertEquals(text, draft);
        opened++;
        return true;
      }
      public Board.Recovery draftRecovery(Chat c) {
        assertSame(chat, c);
        return new Board.Recovery() {
          public boolean canDelete() { return true; }
          public boolean confirm() { kept++; return true; }
          public ApprovalStorage.Deletion delete() {
            deleted++;
            return new ApprovalStorage.Deletion(Collections.emptyList(), 0);
          }
        };
      }
    });
  }

  private static ListView list(View view) {
    if (view instanceof ListView) return (ListView) view;
    if (view instanceof ViewGroup) {
      ViewGroup parent = (ViewGroup) view;
      for (int i = 0; i < parent.getChildCount(); i++) {
        ListView found = list(parent.getChildAt(i));
        if (found != null) return found;
      }
    }
    return null;
  }

  private static boolean shows(View v, String text) {
    if (v.getVisibility() != View.VISIBLE) return false;
    if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return true;
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++)
        if (shows(group.getChildAt(i), text)) return true;
    }
    return false;
  }

  private AlertDialog dialog() {
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(dialog.isShowing());
    // Robolectric 中弹窗与 Activity 各有一个窗口，分别下发焦点。
    View decor = dialog.getWindow().getDecorView();
    Object info = ReflectionHelpers.getField(decor, "mAttachInfo");
    ReflectionHelpers.setField(info, "mHasWindowFocus", true);
    decor.dispatchWindowFocusChanged(true);
    return dialog;
  }

  private void button(int which, String expected) {
    TextView control = dialog().getButton(which);
    assertEquals(expected, control.getText().toString());
    assertTrue(control.performClick());
    settle();
  }

  private void select(boolean hold) {
    controller.windowFocusChanged(true);
    settle();
    ListView rows = list(board);
    int i = rows.getHeaderViewsCount();
    assertSame(chat, rows.getItemAtPosition(i));
    View row = rows.getAdapter().getView(i, null, rows);
    long id = rows.getItemIdAtPosition(i);
    assertTrue(hold ? rows.getOnItemLongClickListener().onItemLongClick(rows, row, i, id)
        : rows.performItemClick(row, i, id));
    settle();
    controller.windowFocusChanged(false);
  }

  private Runnable menu(String title) {
    select(true);
    ListView options = dialog().getListView();
    int found = -1;
    for (int i = 0; i < options.getCount(); i++) {
      if (title.equals(options.getItemAtPosition(i).toString())) {
        assertEquals("重复入口", -1, found);
        found = i;
      }
    }
    assertTrue(title, found >= 0);
    final int index = found;
    View v = options.getAdapter().getView(index, null, options);
    return () -> {
      assertTrue(options.performItemClick(v, index, options.getItemIdAtPosition(index)));
      settle();
    };
  }

  private void profile(boolean zh) {
    start(zh, 16);
    String load = label("加载此人资料", "Load profile");
    Runnable stale = menu(load);
    assertEquals(0, loads);
    sameAccount = false;
    stale.run();
    assertEquals(0, loads);
    sameAccount = true;
    Runnable tap = menu(load);
    assertEquals(0, loads);
    tap.run();
    assertEquals(1, loads);
    tap.run();
    assertEquals(1, loads);
  }

  private static ExportReader.Result read(StringBuilder data) throws IOException {
    String json = "{'chats':{'list':[" + data + "]}}";
    return ExportReader.readAndClose(new ByteArrayInputStream(
        json.replace('\'', '"').getBytes(StandardCharsets.UTF_8)));
  }

  private void imported(boolean zh) throws IOException {
    chinese = zh;
    StringBuilder data = new StringBuilder();
    for (int i = 1; i <= ExportReader.MAX_CHATS + 1; i++) {
      if (i > 1) data.append(',');
      data.append("{'id':").append(i).append(",'messages':[{'id':1,'text':'test','date_unixtime':")
          .append(i).append("}]}");
    }
    ExportReader.Result recent = read(data);
    assertTrue(recent.truncated);
    assertEquals(ExportReader.MAX_CHATS, recent.chats.size());
    assertEquals(2, recent.chats.get(0).id);
    assertEquals(ExportReader.MAX_CHATS + 1, recent.chats.get(recent.chats.size() - 1).id);

    // 两个聊天合计超出记录上限一条，较大的聊天应只丢第一条。
    data = new StringBuilder("{'id':1,'name':'Large','messages':[");
    for (int i = 1; i <= ExportReader.MAX_ENTRIES; i++) {
      if (i > 1) data.append(',');
      data.append("{'id':").append(i).append(",'date_unixtime':").append(i)
          .append(",'text':'item").append(i).append("'}");
    }
    data.append("]},{'id':2,'name':'Small','messages':[{'id':1,'text':'small'}]}");
    ExportReader.Result result = read(data);
    assertEquals(2, result.chats.size());
    assertEquals(ExportReader.MAX_ENTRIES - 1, result.chats.get(0).messages.size());
    assertEquals("item2", result.chats.get(0).messages.get(0).text);
    archive = new LocalArchive(activity, result, false, () -> {});
    desk = archive.model();
    mount(archive);
    ListView rows = list(board);
    int checked = 0;
    for (int i = rows.getHeaderViewsCount(); i < rows.getCount(); i++) {
      Object item = rows.getItemAtPosition(i);
      if (!(item instanceof Chat)) continue;
      Chat c = (Chat) item;
      View row = rows.getAdapter().getView(i, null, rows);
      assertEquals(c.title.equals("Large"), shows(row, label("已截断", "Truncated")));
      if (c.title.equals("Large")) {
        assertNotNull(archive.hit(c, "item" + ExportReader.MAX_ENTRIES));
        assertTrue(archive.open(c, null));
        settle();
        assertTrue(shows(ShadowDialog.getLatestDialog().getWindow().getDecorView(),
            label("本聊天已截断 · 1 / 1 条匹配", "Chat truncated · 1 / 1 match")));
      }
      checked++;
    }
    assertEquals(2, checked);
  }

  private void storage(boolean zh) {
    start(zh, 18);
    assertTrue(desk.storageError());
    String check = label("检查草稿存储", "Check draft storage");
    String remove = label("删除旧草稿并重新开始", "Delete older drafts and start over");
    menu(check).run();
    button(BUTTON_NEUTRAL, remove);
    assertTrue(shows(dialog().getWindow().getDecorView(), label("确认删除旧草稿？", "Delete older drafts?")));
    button(BUTTON_NEGATIVE, label("取消", "Cancel"));
    assertEquals(0, kept + deleted + refreshed);
    menu(check).run();
    button(BUTTON_POSITIVE, label("保留原件并启用新库", "Keep originals and start new storage"));
    assertEquals(1, kept);
    assertEquals(1, refreshed);
    menu(check).run();
    button(BUTTON_NEUTRAL, remove);
    assertEquals(0, deleted);
    button(BUTTON_POSITIVE, label("确认删除", "Delete"));
    assertEquals(1, deleted);
    assertEquals(2, refreshed);
  }

  private void review() {
    select(false);
    button(BUTTON_POSITIVE, label("审核通过", "Approve"));
    assertTrue(shows(dialog().getWindow().getDecorView(), label("填入 Telegram 输入框？", "Insert into Telegram?")));
    assertEquals(0, opened);
  }

  private void confirm(boolean zh) {
    start(zh, 19);
    board.openSection(NativeMenu.Target.REVIEW);
    review();
    button(BUTTON_NEGATIVE, label("暂不填入", "Not now"));
    assertNotNull(desk.pending(chat));
    review();
    occupied = true;
    button(BUTTON_POSITIVE, label("填入编辑器", "Insert in editor"));
    assertEquals(0, opened);
    assertNotNull(desk.pending(chat));
    occupied = false;
    review();
    button(BUTTON_POSITIVE, label("填入编辑器", "Insert in editor"));
    assertEquals(1, opened);
    assertNull(desk.pending(chat));
  }

  @Test @Config(qualifiers = ZH) public void qa16Zh() { profile(true); }
  @Test @Config(qualifiers = EN) public void qa16En() { profile(false); }
  @Test @Config(qualifiers = ZH) public void qa17Zh() throws IOException { imported(true); }
  @Test @Config(qualifiers = EN) public void qa17En() throws IOException { imported(false); }
  @Test @Config(qualifiers = ZH) public void qa18Zh() { storage(true); }
  @Test @Config(qualifiers = EN) public void qa18En() { storage(false); }
  @Test @Config(qualifiers = ZH) public void qa19Zh() { confirm(true); }
  @Test @Config(qualifiers = EN) public void qa19En() { confirm(false); }
}
