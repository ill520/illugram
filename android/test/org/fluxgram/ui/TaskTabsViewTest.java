// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public final class TaskTabsViewTest {
  @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-mdpi")
  public void chineseLight() { exercise(false, "今天", "待办"); }

  @Test @Config(qualifiers = "en-rUS-w320dp-h640dp-night-mdpi")
  public void englishDark() { exercise(true, "Today", "Tasks"); }

  private void exercise(boolean dark, String first, String second) {
    try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
      Activity activity = controller.get();
      TaskTabsView tabs = new TaskTabsView(activity, dark);
      activity.setContentView(tabs);
      TextView daily = new TextView(activity), tasks = new TextView(activity);
      int[] changed = {0};
      tabs.setOnSelect(today -> {
        changed[0]++;
        tabs.display(today, today ? daily : tasks);
      });
      tabs.display(true, daily);
      ViewGroup bar = (ViewGroup) tabs.getChildAt(0);
      TextView a = (TextView) bar.getChildAt(0), b = (TextView) bar.getChildAt(1);
      a.setTextSize(28);
      b.setTextSize(28);
      tabs.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY));
      tabs.layout(0, 0, 320, 640);
      assertEquals(first, a.getText().toString());
      assertEquals(second, b.getText().toString());
      for (TextView label : new TextView[]{a, b}) {
        assertTrue(label.getHeight() >= 48);
        assertEquals(0, label.getLayout().getEllipsisCount(0));
        assertTrue(label.getBottom() <= daily.getTop());
      }
      assertTrue(a.isSelected());
      assertFalse(b.isSelected());
      a.performClick();
      assertEquals(0, changed[0]);
      b.performClick();
      assertEquals(1, changed[0]);
      assertSame(tasks, tabs.getChildAt(1));
      assertNull(daily.getParent());
      assertTrue(b.isSelected());
      a.performClick();
      assertEquals(2, changed[0]);
      assertSame(daily, tabs.getChildAt(1));
      assertNull(tasks.getParent());
    }
  }
}
