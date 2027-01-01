// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.*;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.*;
import java.util.*;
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
import org.robolectric.shadows.ShadowToast;

/** 合成原生宿主，独立确认各设置入口不会暴露原工作台或其他页面内容。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public final class BoardNativeSectionsTest implements Board.Host {
  private ActivityController<Activity> controller;
  private Board board;
  private Desk desk;
  private Chat draft, ordinary;
  private int requests;
  private Chat located;
  private boolean active = true;

  public String source() { return "示例数据 · Demo"; }
  public boolean nativeEditor() { return true; }
  public boolean hasNativeChatList() { return true; }
  public boolean currentAccount(Chat chat) { return active; }
  public boolean openOriginal(Chat chat) { located = chat; return true; }
  public void refresh() {}
  public void extra() { requests++; }
  public boolean open(Chat chat, String proposal) {
    throw new AssertionError("未经点选就打开了聊天");
  }

  private void mount(boolean dark) {
    close();
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    String account = UiText.pick("个人", "Personal");
    long now = System.currentTimeMillis();
    draft = new Chat(1, 0, 7, 11, account, UiText.pick("小林", "Lin"), UiText.pick("确认报价", "Check the quote"),
        0, 0, false, false, now, true);
    ordinary = new Chat(1, 0, 8, 12, account, UiText.pick("项目群", "Project"), UiText.pick("检查海报", "Check poster"),
        0, 0, false, false, now, true);
    desk = new Desk(new Prefs(activity.getSharedPreferences("native-sections", Activity.MODE_PRIVATE), 1));
    desk.replace(Arrays.asList(draft, ordinary), draft.owner);
    desk.level(draft, Guard.Level.REVIEW);
    assertTrue(desk.propose(draft, "Synthetic draft"));
    if (!desk.marked(ordinary)) desk.toggle(ordinary);
    board = new Board(activity, desk, this, dark);
    activity.setContentView(board);
    settle();
  }

  @After public void close() {
    if (controller != null) controller.close();
    controller = null;
  }

  private static void settle() { ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS); }

  private static View find(View v, Object key) {
    if (v.getVisibility() != View.VISIBLE) return null;
    if (key instanceof Class && ((Class<?>) key).isInstance(v)) return v;
    if (v instanceof TextView && ((TextView) v).getText().toString().equals(key)) return v;
    if (v instanceof ViewGroup) {
      ViewGroup parent = (ViewGroup) v;
      for (int i = 0; i < parent.getChildCount(); i++) {
        View found = find(parent.getChildAt(i), key);
        if (found != null) return found;
      }
    }
    return null;
  }

  private void noDashboard() {
    assertNull(find(board, source()));
    for (String title : new String[]{"收件箱", "简报", "待办", "权限", "Inbox", "Briefing", "Tasks", "Permissions"})
      assertNull(title, find(board, title));
  }

  private AlertDialog holdOrdinary() {
    ListView list = (ListView) find(board, ListView.class);
    for (int i = 0; i < list.getCount(); i++) {
      if (list.getItemAtPosition(i) != ordinary) continue;
      View row = list.getAdapter().getView(i, null, list);
      assertTrue(list.getOnItemLongClickListener().onItemLongClick(list, row, i, list.getItemIdAtPosition(i)));
      settle();
      AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
      assertTrue(menu.isShowing());
      return menu;
    }
    throw new AssertionError("聊天行不存在");
  }

  private static boolean choose(AlertDialog menu, String label) {
    ListView list = menu.getListView();
    for (int i = 0; i < list.getCount(); i++) {
      if (!label.equals(list.getItemAtPosition(i))) continue;
      View option = list.getAdapter().getView(i, null, list);
      assertTrue(list.performItemClick(option, i, list.getItemIdAtPosition(i)));
      settle();
      return true;
    }
    return false;
  }

  private AlertDialog openTaskActions() {
    AlertDialog first = holdOrdinary();
    assertFalse(choose(first, UiText.pick("多选整理待办", "Select multiple chats for tasks")));
    assertTrue(choose(first, UiText.pick("待办与稍后看", "Tasks and read later")));
    AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
    assertNotSame(first, menu);
    assertFalse(first.isShowing());
    assertTrue(menu.isShowing());
    return menu;
  }

  @Test public void groupedTaskCanBeCompletedAndReopened() {
    mount(false);
    board.openSection(Target.PERMISSIONS);
    settle();
    assertTrue(choose(openTaskActions(), "完成待办"));
    assertFalse(desk.marked(ordinary));
    assertTrue(choose(openTaskActions(), "添加待办"));
    assertTrue(desk.marked(ordinary));
    assertTrue(choose(openTaskActions(), "多选整理待办"));
    assertNotNull(find(board, "已选 1"));
  }

  @Test public void temporaryOriginalCanBeLocatedOnlyWhileValid() {
    mount(false);
    board.openSection(Target.PERMISSIONS);
    settle();
    assertTrue(choose(openTaskActions(), "末条消息稍后看（仅本次）"));
    assertTrue(desk.savedForLater(ordinary));
    assertTrue(ShadowToast.getTextOfLatestToast().contains("仅本次可用"));
    assertTrue(ShadowToast.getTextOfLatestToast().contains("当前页长按"));
    assertNull(located);
    assertTrue(choose(openTaskActions(), "定位原文"));
    assertSame(ordinary, located);
    located = null;
    AlertDialog stale = openTaskActions();
    active = false;
    assertTrue(choose(stale, "定位原文"));
    assertNull(located);
    active = true;
    desk.level(ordinary, Guard.Level.OFF);
    board.changed();
    settle();
    assertFalse(desk.savedForLater(ordinary));
    AlertDialog restricted = holdOrdinary();
    assertFalse(choose(restricted, "待办与稍后看"));
    assertFalse(choose(restricted, "末条消息稍后看（仅本次）"));
    assertFalse(choose(restricted, "移出稍后看"));
    assertFalse(choose(restricted, "定位原文"));
    assertTrue(choose(restricted, "整理待办"));
    assertFalse(restricted.isShowing());
    AlertDialog disabled = ShadowAlertDialog.getLatestAlertDialog();
    assertNotSame(restricted, disabled);
    assertTrue(disabled.isShowing());
    assertEquals(2, disabled.getListView().getCount());
    assertEquals("完成待办", disabled.getListView().getItemAtPosition(0));
    assertEquals("多选整理待办", disabled.getListView().getItemAtPosition(1));
    assertFalse(choose(disabled, "末条消息稍后看（仅本次）"));
    assertFalse(choose(disabled, "移出稍后看"));
    assertFalse(choose(disabled, "定位原文"));
    assertTrue(desk.marked(ordinary));
    disabled.dismiss();
  }

  @Test public void nativePageStartsBlankAndBackDoesNotRevealTheInbox() {
    mount(false);
    assertNull(find(board, ordinary.title));
    noDashboard();
    board.openSection(Target.PERMISSIONS);
    settle();
    assertNotNull(find(board, ordinary.title));
    assertNull(find(board, ordinary.preview));
    assertNull(find(board, draft.preview));
    assertNotNull(find(board, "只读"));
    assertNotNull(find(board, "需审批"));
    noDashboard();
    assertFalse(board.back(false));
    assertFalse(board.back(true));
    assertEquals(0, requests);
  }

  @Test public void reviewShowsPendingDraftsOnlyIncludingAfterTheLastDiscard() {
    mount(true);
    board.openSection(Target.REVIEW);
    settle();
    assertNotNull(find(board, draft.title));
    assertNotNull(find(board, "审核"));
    assertNull(find(board, draft.preview));
    assertNull(find(board, ordinary.title));
    noDashboard();
    desk.discard(desk.pending(draft));
    board.changed();
    settle();
    assertNotNull(find(board, "暂时没有待审批草稿"));
    assertTrue(desk.marked(ordinary));
    assertNull(find(board, ordinary.title));
    assertFalse(board.back(true));
  }

  @Test public void recreatedArchiveWaitsForUserBeforeOpeningPicker() {
    mount(false);
    board.restoreSection(Target.ARCHIVE);
    settle();
    assertEquals(0, requests);
    assertNull(find(board, ordinary.title));
    assertTrue(find(board, "打开导出的聊天").performClick());
    assertEquals(1, requests);
  }

  @Test public void cancelledExportCanBeRetriedWithoutLeakingChatsOrReopeningOnRefresh() {
    mount(false);
    board.openSection(Target.ARCHIVE);
    board.changed();
    settle();
    assertEquals(1, requests);
    noDashboard();
    assertNull(find(board, ordinary.title));
    View retry = find(board, "打开导出的聊天");
    assertNotNull(retry);
    assertTrue(retry.performClick());
    assertEquals(2, requests);
    assertFalse(board.back(true));
  }

  private void preview(boolean zh) throws IOException {
    assertEquals(zh, UiText.locale().getLanguage().equals("zh"));
    float original = RuntimeEnvironment.getFontScale();
    try {
      for (boolean large : new boolean[]{false, true}) {
        RuntimeEnvironment.setFontScale(large ? 1.45f : 1f);
        for (boolean dark : new boolean[]{false, true}) {
          mount(dark);
          for (Target target : new Target[]{Target.SEARCH, Target.PERMISSIONS, Target.REVIEW, Target.ARCHIVE}) {
            board.openSection(target);
            settle();
            noDashboard();
            if (target == Target.SEARCH) {
              EditText query = (EditText) find(board, EditText.class);
              assertNotNull(query);
              query.setText(ordinary.title);
              settle();
              assertNotNull(find(board, ordinary.title));
              assertNull(find(board, draft.title));
            }
            if (target == Target.REVIEW || target == Target.PERMISSIONS) assertNotNull(find(board, draft.title));
            if (target == Target.ARCHIVE) assertNull(find(board, draft.title));
            board.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
            board.layout(0, 0, 360, 800);
            assertEquals(800, board.getHeight());
            String dir = System.getenv("ILL_ART");
            if (dir == null || dir.isEmpty()) continue;
            File folder = new File(dir);
            assertTrue(folder.isDirectory() || folder.mkdirs());
            String name = "B6-" + target + (zh ? "-zh" : "-en") + (dark ? "-dark" : "-light")
                + (large ? "-360-large" : "-360") + "-synthetic.png";
            Bitmap bitmap = Bitmap.createBitmap(360, 800, Bitmap.Config.ARGB_8888);
            try (FileOutputStream out = new FileOutputStream(new File(folder, name))) {
              Canvas canvas = new Canvas(bitmap);
              board.draw(canvas);
              Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
              mark.setTextSize(13);
              mark.setColor(dark ? 0xffaabaca : 0xff586c7c);
              canvas.drawText(zh ? "合成测试" : "Synthetic test", 18, 776, mark);
              assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
            } finally {
              bitmap.recycle();
            }
            if (target == Target.PERMISSIONS) captureLaterMenu(folder, zh, dark, large);
          }
        }
      }
    } finally {
      RuntimeEnvironment.setFontScale(original);
    }
  }

  @Test public void chineseScreens() throws IOException { preview(true); }
  @Test @Config(qualifiers = "en-rUS-w360dp-h800dp-mdpi")
  public void englishScreens() throws IOException { preview(false); }

  // Record the dialog's own laid-out pixels without resizing, overlays or a reconstructed backdrop.
  private void captureLaterMenu(File folder, boolean zh, boolean dark, boolean large) throws IOException {
    AlertDialog menu = openTaskActions();
    try {
      String label = zh ? "末条消息稍后看（仅本次）" : "Read latest later (this visit only)";
      View decor = menu.getWindow().getDecorView();
      assertTrue(decor.getWidth() > 0 && decor.getWidth() <= 360);
      assertTrue(decor.getHeight() > 0 && decor.getHeight() <= 800);
      String name = "B6-LATER-MENU" + (zh ? "-zh" : "-en") + (dark ? "-dark" : "-light")
          + (large ? "-360-large" : "-360") + "-synthetic.png";
      Bitmap bitmap = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
      try (FileOutputStream out = new FileOutputStream(new File(folder, name))) {
        decor.draw(new Canvas(bitmap));
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
      } finally {
        bitmap.recycle();
      }
      assertNotNull(name + " missing option: " + label, find(menu.getListView(), label));
    } finally {
      menu.dismiss();
      settle();
    }
  }
}
