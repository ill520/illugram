// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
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
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class SearchScopeTest {
  private static final String TOKEN = "合成词甲";
  private final Chat a = chat(1, 7, TOKEN + "一");
  private final Chat b = chat(2, 7, TOKEN + "二");
  private final Chat other = chat(2, 8, "对照");
  private final Host host = new Host();
  private ActivityController<Activity> controller;
  private Desk desk;
  private Board board;
  private ListView rows;
  private EditText editor;

  private static final class Host implements Board.Host {
    int clears, crossed;
    boolean hit;
    public String source() { return "F10"; }
    public void refresh() {}
    public boolean open(Chat c, String draft) { throw new AssertionError("Unexpected open"); }
    public void clearHits() {
      clears++;
      hit = false;
    }
    public String hit(Chat c, String query) {
      if (c.owner == 2 && TOKEN.equals(query)) crossed++;
      if (c.owner != 1 || c.dialog != 7 || !TOKEN.equals(query)) return null;
      hit = true;
      return "合成摘要";
    }
  }

  private static Chat chat(int owner, int id, String title) {
    return new Chat(owner, owner - 1, id, id, owner == 1 ? "合成甲" : "合成乙",
        title, "", 0, 0, false, false, id, true);
  }

  private static void settle() {
    ShadowLooper.idleMainLooper(250, TimeUnit.MILLISECONDS);
  }

  private static <T extends View> T find(View v, Class<T> type, String description) {
    if (v.getVisibility() != View.VISIBLE) return null;
    if (type.isInstance(v) && (description == null || description.equals(v.getContentDescription())))
      return type.cast(v);
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) {
        T result = find(group.getChildAt(i), type, description);
        if (result != null) return result;
      }
    }
    return null;
  }

  @Before
  public void startScopedSearch() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    desk = new Desk(new Prefs(activity.getSharedPreferences("f10", 0), 1));
    desk.replace(Arrays.asList(a, b, other));
    board = new Board(activity, desk, host, false);
    activity.setContentView(board);
    settle();
    rows = find(board, ListView.class, null);
    assertEquals(0L, host.searchGeneration());
    assertTrue(find(board, View.class, "筛选账号").performClick());
    settle();
    AlertDialog picker = ShadowAlertDialog.getLatestAlertDialog();
    ListView options = picker.getListView();
    for (int i = 0; i < options.getCount(); i++) {
      if (!"合成甲".equals(options.getItemAtPosition(i).toString())) continue;
      View row = options.getAdapter().getView(i, null, options);
      assertTrue(options.performItemClick(row, i, options.getItemIdAtPosition(i)));
      break;
    }
    settle();
    assertFalse(picker.isShowing());
    assertEquals(1, rows.getCount() - rows.getHeaderViewsCount());
    assertSame(a, rows.getItemAtPosition(rows.getHeaderViewsCount()));
    assertTrue(find(board, View.class, "搜索聊天").performClick());
    settle();
    editor = find(board, EditText.class, null);
    editor.setText(TOKEN);
    assertNull(board.retainSearch());
  }

  @After
  public void stop() {
    if (controller != null) controller.close();
  }

  private void changeScope(String challenge) {
    board.openSection(NativeMenu.Target.ACCOUNTS);
    AlertDialog picker = ShadowAlertDialog.getLatestAlertDialog();
    ListView options = picker.getListView();
    for (int i = 0; i < options.getCount(); i++) {
      if (!challenge.equals(options.getItemAtPosition(i).toString())) continue;
      View row = options.getAdapter().getView(i, null, options);
      assertTrue(options.performItemClick(row, i, options.getItemIdAtPosition(i)));
      settle();
      assertFalse(picker.isShowing());
      return;
    }
    fail("Missing synthetic account");
  }

  private void verifyIsolatedSwitch() {
    changeScope("合成乙");
    assertEquals("Previous search must not be forwarded to the new scope", 0, host.crossed);
    assertFalse(host.hit);
    assertEquals("", editor.getText().toString());
    assertNull(find(board, EditText.class, null));
    assertEquals("合成乙", find(board, View.class, "筛选账号").getStateDescription());
    assertEquals(2, rows.getCount() - rows.getHeaderViewsCount());
    assertEquals(2L, ((Chat) rows.getItemAtPosition(rows.getHeaderViewsCount())).owner);
  }

  @Test public void explicitScopeSwitchCancelsPendingQuery() {
    assertFalse(host.hit);
    verifyIsolatedSwitch();
  }

  @Test public void explicitScopeSwitchForgetsHits() {
    settle();
    assertTrue(host.hit);
    verifyIsolatedSwitch();
  }

  @Test public void selectingSameScopeRetainsQuery() {
    changeScope("合成甲");
    assertSame(editor, find(board, EditText.class, null));
    assertEquals(TOKEN, editor.getText().toString());
    assertTrue(host.hit);
    assertEquals(0, host.crossed);
  }

  private void removeOwner() {
    desk.replace(Arrays.asList(b, other));
    board.changed();
    assertEquals(0, host.crossed);
    assertFalse(host.hit);
    assertEquals("", editor.getText().toString());
    assertNull(find(board, EditText.class, null));
    assertEquals("全部账号", find(board, View.class, "筛选账号").getStateDescription());
    assertEquals(2, rows.getCount() - rows.getHeaderViewsCount());
    int clears = host.clears;
    settle();
    assertEquals("No delayed filtering after scope loss", clears, host.clears);
    assertEquals(0, host.crossed);
    assertEquals(2, rows.getCount() - rows.getHeaderViewsCount());
  }

  @Test
  public void settledQueryAndHitsAreClearedBeforeFallback() {
    settle();
    assertTrue(host.hit);
    removeOwner();
  }

  @Test
  public void pendingQueryCannotReachSameDialogIdInAnotherAccount() {
    assertFalse(host.hit);
    removeOwner();
  }

  @Test
  public void explicitCloseBeforeReplacementCancelsPendingQuery() {
    assertTrue(find(board, View.class, "关闭搜索").performClick());
    assertEquals("", editor.getText().toString());
    removeOwner();
  }

  @Test
  public void refreshWithSameOwnerKeepsSearchAndRefiltersNewRows() {
    settle();
    desk.replace(Arrays.asList(a, chat(1, 9, "无关"), b, other));
    board.changed();
    settle();
    assertSame(editor, find(board, EditText.class, null));
    assertEquals(TOKEN, editor.getText().toString());
    assertTrue(host.hit);
    assertEquals(0, host.crossed);
    assertEquals(1, rows.getCount() - rows.getHeaderViewsCount());
    assertSame(a, rows.getItemAtPosition(rows.getHeaderViewsCount()));
    assertTrue(find(board, View.class, "关闭搜索").performClick());
    assertEquals(2, rows.getCount() - rows.getHeaderViewsCount());
  }
}
