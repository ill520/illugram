// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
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
public final class SearchOwnerReturnTest {
  private static final Chat A = new Chat(1, 0, 7, 1, "演示甲", "甲组", "", 1, 0, false, false, 1, true);
  private static final Chat B = new Chat(2, 1, 7, 1, "演示乙", "乙组", "", 1, 0, false, false, 1, true);

  private static <T extends View> T find(View view, Class<T> type, String label) {
    if (view.getVisibility() != View.VISIBLE) return null;
    if (type.isInstance(view) && (label == null || label.equals(view.getContentDescription())))
      return type.cast(view);
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        T found = find(group.getChildAt(i), type, label);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static void settle() {
    ShadowLooper.idleMainLooper(250, TimeUnit.MILLISECONDS);
  }

  private void exercise(boolean settled) {
    try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
      Activity activity = controller.get();
      Desk desk = new Desk(new Prefs(activity.getSharedPreferences("return-search", 0), 1));
      desk.replace(Arrays.asList(A, B));
      class Host implements Board.Host {
        int searches;
        public String source() { return "合成测试"; }
        public void refresh() {}
        public boolean open(Chat c, String draft) { throw new AssertionError("意外打开"); }
        public String hit(Chat c, String query) {
          assertEquals(A.owner, c.owner);
          assertEquals("原查询", query);
          searches++;
          return "合成结果";
        }
      }
      Host host = new Host();
      Board board = new Board(activity, desk, host, false);
      activity.setContentView(board);
      settle();
      assertTrue(find(board, View.class, "筛选账号").performClick());
      settle();
      ListView choices = ShadowAlertDialog.getLatestAlertDialog().getListView();
      for (int i = 0; i < choices.getCount(); i++) {
        if (A.account.equals(choices.getItemAtPosition(i).toString())) {
          View row = choices.getAdapter().getView(i, null, choices);
          assertTrue(choices.performItemClick(row, i, choices.getItemIdAtPosition(i)));
          break;
        }
      }
      settle();
      assertEquals(A.account, find(board, View.class, "筛选账号").getStateDescription());
      assertTrue(find(board, View.class, "搜索聊天").performClick());
      settle();
      EditText old = find(board, EditText.class, null);
      old.setText("原查询");
      if (settled) settle();
      int previous = host.searches;
      assertEquals(settled, previous > 0);
      desk.replace(Collections.emptyList());
      board.changed();
      assertEquals("", old.getText().toString());
      // 账号在原延迟回调到达之前重新出现，旧编辑器也可能收到迟到输入。
      desk.replace(Arrays.asList(B, A));
      board.changed();
      old.setText("迟到输入");
      settle();
      assertEquals(previous, host.searches);
      assertNull(find(board, EditText.class, null));
      assertEquals("全部账号", find(board, View.class, "筛选账号").getStateDescription());
      ListView rows = find(board, ListView.class, null);
      assertEquals(2, rows.getCount() - rows.getHeaderViewsCount());
      assertTrue(find(board, View.class, "搜索聊天").performClick());
      assertEquals("", find(board, EditText.class, null).getText().toString());
    }
  }

  @Test public void pendingQueryStaysClearedAfterAccountReturns() { exercise(false); }

  @Test public void settledQueryStaysClearedAfterAccountReturns() { exercise(true); }
}
