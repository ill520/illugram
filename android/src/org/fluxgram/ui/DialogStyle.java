// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckedTextView;
import android.widget.ListView;

/** Palette for the Android dialogs used by the dashboard, independent of the host theme. */
final class DialogStyle {
  private DialogStyle() {}

  static void show(AlertDialog dialog, boolean dark) {
    // 弹窗有独立窗口，在显示标题前继承宿主保护，保留弹窗自身更严格的设置。
    Context context = dialog.getContext();
    while (context instanceof ContextWrapper && !(context instanceof Activity)) {
      Context base = ((ContextWrapper) context).getBaseContext();
      if (base == context) break;
      context = base;
    }
    int secure = WindowManager.LayoutParams.FLAG_SECURE;
    if (context instanceof Activity
        && (((Activity) context).getWindow().getAttributes().flags & secure) != 0) {
      dialog.getWindow().addFlags(secure);
    }
    float density = dialog.getContext().getResources().getDisplayMetrics().density;
    int blue = dark ? 0xff77c4ff : 0xff096fb5;
    int secondary = dark ? 0xffaabaca : 0xff586c7c;
    GradientDrawable surface = new GradientDrawable();
    surface.setColor(dark ? 0xff182431 : 0xffffffff);
    surface.setCornerRadius(Math.round(20 * density));
    dialog.getWindow().setBackgroundDrawable(new InsetDrawable(surface, Math.round(16 * density)));
    dialog.show();

    int[] actions = {
      DialogInterface.BUTTON_POSITIVE,
      DialogInterface.BUTTON_NEGATIVE,
      DialogInterface.BUTTON_NEUTRAL
    };
    ColorStateList actionColor =
        new ColorStateList(
            new int[][] {new int[] {-android.R.attr.state_enabled}, new int[] {}},
            new int[] {secondary, blue});
    for (int which : actions) {
      Button button = dialog.getButton(which);
      if (button == null) continue;
      button.setTextColor(actionColor);
      button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
      button.setMinHeight(Math.round(48 * density));
    }
    ListView list = dialog.getListView();
    if (list == null || list.getChoiceMode() == ListView.CHOICE_MODE_NONE) return;
    ColorStateList choices =
        new ColorStateList(
            new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
            new int[] {blue, secondary});
    // The real CheckedTextView still owns hit testing, focus and accessibility semantics.
    for (int i = 0; i < list.getChildCount(); i++) tint(list.getChildAt(i), choices);
    list.setOnHierarchyChangeListener(
        new ViewGroup.OnHierarchyChangeListener() {
          @Override
          public void onChildViewAdded(View parent, View child) {
            tint(child, choices);
          }

          @Override
          public void onChildViewRemoved(View parent, View child) {}
        });
  }

  private static void tint(View v, ColorStateList colors) {
    if (v instanceof CheckedTextView) ((CheckedTextView) v).setCheckMarkTintList(colors);
  }
}
