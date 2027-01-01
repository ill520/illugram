// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Consumer;

/** 仅展示当前分支；切换、权限复核及淘汰旧回调均由宿主页负责。 */
public final class TaskTabsView extends LinearLayout {
  private final TextView today, tasks;
  private final int active, normal;
  private Consumer<Boolean> select;

  public TaskTabsView(Context context, boolean dark) {
    super(context);
    setOrientation(VERTICAL);
    setBackgroundColor(dark ? 0xff17212b : 0xffffffff);
    active = dark ? 0xff85caff : 0xff075eab;
    normal = dark ? 0xffd2d9e2 : 0xff44546a;
    LinearLayout bar = new LinearLayout(context);
    addView(bar, new LayoutParams(-1, -2));
    today = button(bar, UiText.pick("今天", "Today"), true);
    tasks = button(bar, UiText.pick("待办", "Tasks"), false);
  }

  public void setOnSelect(Consumer<Boolean> action) { select = action; }

  private TextView button(LinearLayout bar, String label, boolean daily) {
    TextView button = new TextView(getContext());
    int inset = Math.round(8 * getResources().getDisplayMetrics().density);
    button.setText(label);
    button.setTextSize(16);
    button.setPadding(inset, inset, inset, inset);
    button.setMinHeight(6 * inset);
    button.setGravity(Gravity.CENTER);
    button.setOnClickListener(v -> { if (!v.isSelected() && select != null) select.accept(daily); });
    bar.addView(button, new LayoutParams(0, -2, 1));
    return button;
  }

  public void display(boolean daily, View body) {
    if (getChildCount() > 1) removeViewAt(1);
    for (TextView tab : new TextView[]{today, tasks}) {
      boolean selected = daily == (tab == today);
      tab.setSelected(selected);
      tab.setTextColor(selected ? active : normal);
      tab.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
    }
    addView(body, new LayoutParams(-1, 0, 1));
  }
}
