// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** 旧宿主保留原菜单接口，精简宿主从设置首页进入。 */
public final class NativeMenu {
  public enum Area {
    EXTRAS("增强功能", "Extras"), AI("AI", "AI");
    public final String title;
    private final String english;
    Area(String title, String english) { this.title = title; this.english = english; }
    public String displayTitle() { return UiText.pick(title, english); }
  }
  public enum Target {
    INBOX(SettingsRegistry.INBOX), SEARCH(SettingsRegistry.SEARCH), REPORT(SettingsRegistry.REPORT), TODO(SettingsRegistry.TODO),
    ARCHIVE(SettingsRegistry.ARCHIVE), ACCOUNTS(SettingsRegistry.ACCOUNTS), PERMISSIONS(SettingsRegistry.PERMISSIONS),
    REVIEW(SettingsRegistry.DRAFTS), COMMAND("模型与指令", "Model and commands"), BACKGROUND(SettingsRegistry.BACKGROUND);
    final String label;
    private final String english;
    Target(String label, String english) { this.label = label; this.english = english; }
    Target(SettingsRegistry entry) { this(entry.title(true), entry.title(false)); }
    public String displayLabel() { return UiText.pick(label, english); }
  }
  public interface Open<T> { void show(T item); }

  private static final String CONSOLE = "console", HIDE = SettingsRegistry.HIDE_PREVIEWS.key;
  private static final int MATCH = -1, WRAP = -2;
  private NativeMenu() {}

  private static SharedPreferences prefs(Context context) {
    return context.getSharedPreferences("illgram-menu", Context.MODE_PRIVATE);
  }

  public static boolean hidePreviews(Context context) {
    return enabled(context, SettingsRegistry.HIDE_PREVIEWS);
  }

  /** 只有消费端也接入此键后才在设置中发布开关。未接入时保持旧行为。 */
  public static boolean integrated(SettingsRegistry item) {
    return item == SettingsRegistry.HIDE_PREVIEWS;
  }

  public static boolean enabled(Context context, SettingsRegistry item) {
    if (item.scope != SettingsRegistry.Scope.MODULE && item != SettingsRegistry.HIDE_PREVIEWS)
      throw new IllegalArgumentException(UiText.pick("此设置由原宿主管理", "Managed by the host app"));
    return !integrated(item) ? item.defaultOn : prefs(context).getBoolean(item.key, item.defaultOn);
  }

  public static void toggle(Context context, SettingsRegistry item) {
    if (!integrated(item)) return;
    prefs(context).edit().putBoolean(item.key, !enabled(context, item)).apply();
  }

  public static boolean consoleEnabled(Context context) {
    return prefs(context).getBoolean(CONSOLE, false);
  }

  public static Runnable watchConsole(Context c, Runnable revoked) {
    SharedPreferences settings = prefs(c);
    SharedPreferences.OnSharedPreferenceChangeListener observer = (s, key) -> {
      if (key == null || CONSOLE.equals(key)) revoked.run();
    };
    settings.registerOnSharedPreferenceChangeListener(observer);
    return () -> settings.unregisterOnSharedPreferenceChangeListener(observer);
  }

  private static int dp(Context context, int n) {
    return Math.round(context.getResources().getDisplayMetrics().density * n);
  }

  private static LinearLayout column(Context context) {
    LinearLayout box = new LinearLayout(context);
    box.setOrientation(LinearLayout.VERTICAL);
    return box;
  }

  private static Button action(Context c, String title, boolean dark, Runnable click) {
    Button row = new Button(c, null, android.R.attr.borderlessButtonStyle);
    row.setText(title);
    row.setAllCaps(false);
    row.setTextSize(16);
    row.setTextColor(dark ? Color.WHITE : 0xff1b2431);
    row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    row.setMinimumHeight(dp(c, 50));
    row.setPaddingRelative(dp(c, 16), dp(c, 9), dp(c, 16), dp(c, 9));
    row.setOnClickListener(v -> {
      if (v.isAttachedToWindow() && v.isShown() && v.isEnabled()) click.run();
    });
    return row;
  }

  public static View entries(Context c, boolean dark, Open<Area> open) {
    LinearLayout box = column(c);
    box.setPadding(dp(c, 7), dp(c, 6), dp(c, 7), dp(c, 6));
    for (Area area : Area.values()) {
      Button button = action(c, area.displayTitle(), dark, () -> open.show(area));
      button.setTypeface(Typeface.DEFAULT_BOLD);
      button.setGravity(Gravity.CENTER);
      button.setMinWidth(dp(c, 136));
      android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
      for (int state : new int[]{android.R.attr.state_pressed, android.R.attr.state_focused, 0}) {
        GradientDrawable frame = new GradientDrawable();
        frame.setCornerRadius(dp(c, 11));
        frame.setStroke(dp(c, 3), Color.BLACK);
        frame.setColor(state != 0 ? (dark ? 0xff315d83 : 0xffc9e6ff)
                                   : (dark ? 0xff485362 : Color.WHITE));
        states.addState(state == 0 ? new int[0] : new int[]{state}, frame);
      }
      button.setBackground(states);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
      if (box.getChildCount() != 0) lp.topMargin = dp(c, 6);
      box.addView(button, lp);
    }
    return box;
  }

  private static void note(LinearLayout box, String text, boolean dark) {
    Context c = box.getContext();
    TextView label = new TextView(c);
    label.setText(text);
    label.setTextColor(dark ? 0xffc1cddb : 0xff536579);
    label.setTextSize(14);
    label.setPadding(dp(c,16), dp(c,10), dp(c,16), dp(c,12));
    box.addView(label, MATCH, WRAP);
  }

  public static View panel(Context c, Area area, boolean dark, Open<Target> open) {
    return panel(c, area, dark, false, open);
  }

  public static View panel(Context c, Area area, boolean dark, boolean isolated, Open<Target> open) {
    return panel(c, area, dark, isolated, open, null);
  }

  public static View panel(Context c, Area area, boolean dark, boolean isolated, Open<Target> open,
      Runnable localCopies) {
    ScrollView page = new ScrollView(c);
    page.setBackgroundColor(dark ? 0xff18222d : Color.WHITE);
    LinearLayout box = column(c);
    box.setPadding(0, dp(c, 8), 0, dp(c, 24));
    page.addView(box, MATCH, WRAP);
    boolean ai = area == Area.AI;
    String option = ai ? CONSOLE : HIDE;
    SharedPreferences settings = prefs(c);
    Switch toggle = new Switch(c);
    boolean zh = "zh".equals(UiText.locale().getLanguage());
    toggle.setText(ai ? UiText.pick("AI 控制台", "AI console") : SettingsRegistry.HIDE_PREVIEWS.title(zh));
    toggle.setTextSize(17);
    toggle.setTextColor(dark ? Color.WHITE : 0xff1b2431);
    toggle.setSwitchPadding(dp(c,12));
    toggle.setPadding(dp(c,16), dp(c,14), dp(c,16), dp(c,14));
    toggle.setMinimumHeight(dp(c,56));
    box.addView(toggle, MATCH, WRAP);
    String aiNote = isolated ? UiText.pick("当前仅开放隔离测试。指令和打开页面都由你确认。关闭后仍可正常聊天。", "Isolated test only. You confirm each command and page. Chat still works with this off.")
                             : UiText.pick("开启后可筛选账号、管理聊天授权和审批草稿。关闭后仍可正常聊天。", "Filter accounts, manage chat permissions and review drafts. Chat still works with this off.");
    note(box, ai ? aiNote
                 : SettingsRegistry.HIDE_PREVIEWS.summary(zh), dark);
    LinearLayout links = column(c);
    box.addView(links, MATCH, WRAP);
    if (!ai && localCopies != null)
      links.addView(action(c, SettingsRegistry.RECALL.title(zh), dark, localCopies), MATCH, WRAP);
    Target[] targets = ai ? new Target[]{Target.COMMAND, Target.ACCOUNTS, Target.PERMISSIONS, Target.REVIEW}
        : new Target[]{Target.INBOX, Target.SEARCH, Target.REPORT, Target.TODO, Target.ARCHIVE,
                       Target.BACKGROUND};
    for (Target target : targets) {
      if (target == Target.COMMAND && !isolated) continue;
      links.addView(action(c, target.displayLabel(), dark, () -> {
        if (!page.isAttachedToWindow()) return;
        if (ai && (!toggle.isChecked() || !settings.getBoolean(CONSOLE, false))) return;
        open.show(target);
      }), MATCH, WRAP);
    }
    // Keep a strong reference while attached. SharedPreferences holds its listeners weakly.
    class Binding implements View.OnAttachStateChangeListener,
        SharedPreferences.OnSharedPreferenceChangeListener {
      boolean refreshing;

      void refresh() {
        boolean enabled = settings.getBoolean(option, false);
        refreshing = true;
        try {
          toggle.setChecked(enabled);
          if (ai) links.setVisibility(enabled ? View.VISIBLE : View.GONE);
        } finally {
          refreshing = false;
        }
      }

      @Override public void onViewAttachedToWindow(View view) {
        settings.registerOnSharedPreferenceChangeListener(this);
        refresh();
      }

      @Override public void onViewDetachedFromWindow(View view) {
        settings.unregisterOnSharedPreferenceChangeListener(this);
      }

      @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (page.isAttachedToWindow() && (key == null || option.equals(key))) refresh();
      }
    }
    Binding binding = new Binding();
    page.addOnAttachStateChangeListener(binding);
    toggle.setOnCheckedChangeListener((button, checked) -> {
      if (binding.refreshing) return;
      if (page.isAttachedToWindow() && button.isAttachedToWindow() && button.isShown()
          && button.isEnabled() && settings.getBoolean(option, false) != checked) {
        settings.edit().putBoolean(option, checked).apply();
      }
      binding.refresh();
    });
    binding.refresh();
    return page;
  }
}
