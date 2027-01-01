// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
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
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class BriefQueryTest {
  private final Chat project =
      new Chat(1, 0, 7, 1, "合成甲", "项目组", "开会", 9, 0, false, false, 1, true);
  private final Chat other =
      new Chat(2, 1, 7, 2, "合成乙", "读书会", "书单", 4, 2, false, true, 2, true);
  private ActivityController<Activity> controller;
  private Board board;
  private ListView list;
  private EditText search;

  private static <T extends View> T find(View view, Class<T> type, String fragment) {
    if (view.getVisibility() != View.VISIBLE) return null;
    if (type.isInstance(view)
        && (fragment == null || fragment.equals(view.getContentDescription())
            || (view instanceof TextView
                && ((TextView) view).getText().toString().contains(fragment)))) {
      return type.cast(view);
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = group.getChildCount() - 1; i >= 0; i--) {
        T child = find(group.getChildAt(i), type, fragment);
        if (child != null) return child;
      }
    }
    return null;
  }

  private static void settle() {
    ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS);
  }

  @Before
  public void openBriefSearch() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    Desk desk = new Desk(new Prefs(activity.getSharedPreferences("brief-query", 0), 1));
    desk.replace(Arrays.asList(project, other));
    Board.Host host = new Board.Host() {
      public String source() { return "合成列表"; }
      public void refresh() {}
      public boolean open(Chat chat, String draft) { throw new AssertionError("意外打开聊天"); }
    };
    board = new Board(activity, desk, host, false);
    activity.setContentView(board);
    settle();
    assertTrue(((View) find(board, TextView.class, "简报").getParent()).performClick());
    settle();
    list = find(board, ListView.class, null);
    assertOverview(2);
    assertTrue(find(board, View.class, "搜索聊天").performClick());
    settle();
    search = find(board, EditText.class, null);
    assertNotNull(search);
  }

  @After
  public void close() {
    if (controller != null) controller.close();
  }

  private void statistic(String label, String expected) {
    // Restrict the search to the header so a chat's "@ 提及我" badge cannot match.
    TextView name = find(list.getChildAt(0), TextView.class, label);
    assertNotNull(label, name);
    TextView value = find((View) name.getParent(), TextView.class, expected);
    assertNotNull(label, value);
    assertEquals(label, expected, value.getText().toString());
  }

  private void assertOverview(int visibleChats) {
    assertEquals(visibleChats, list.getCount() - list.getHeaderViewsCount());
    statistic("未读消息", "13");
    statistic("提及我", "2");
    statistic("静音聊天", "1");
  }

  @Test
  public void matchingQueryFiltersOnlyChatRows() {
    search.setText("项目组");
    settle();
    assertOverview(1);
    assertSame(project, list.getItemAtPosition(list.getHeaderViewsCount()));
    assertNotNull(find(board, TextView.class, "搜索只筛选"));
    assertNull(find(board, TextView.class, "没有匹配的聊天"));
  }

  @Test
  public void noMatchesKeepTotalsAndClearingQueryRestoresRows() {
    search.setText("合成丙");
    settle();
    assertOverview(0);
    assertNotNull(find(board, TextView.class, "没有匹配的聊天"));
    assertNotNull(find(board, TextView.class, "搜索只筛选"));
    search.setText("");
    settle();
    assertOverview(2);
    assertNull(find(board, TextView.class, "没有匹配的聊天"));
  }
}
