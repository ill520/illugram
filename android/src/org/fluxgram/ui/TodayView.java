// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.LongSupplier;

/** 「今天」仅呈现已授权的消息和待办。稍后、不用管、定位原文均由宿主决定。 */
public final class TodayView extends FrameLayout {
  public enum Group { REPLY, DUE, MENTION }

  public interface Actions {
    void open(Row row);
    void later(Row row);
    void ignore(Row row);
  }

  public static final class Row {
    public final long owner, dialog, sentAtMillis;
    public final int message;
    public final String title, sender;
    public final TaskStore.Item item;
    public final Group group;

    private Row(long owner, long dialog, int message, String title, String sender, long sentAtMillis,
        TaskStore.Item item, Group group) {
      this.owner = owner;
      this.dialog = dialog;
      this.message = message;
      this.item = item;
      this.group = group;
      this.title = group == null || title == null ? "" : title.trim();
      this.sender = group == null || sender == null ? "" : sender.trim();
      this.sentAtMillis = group == null || message == 0 ? 0 : sentAtMillis;
    }

    public static Row message(long owner, long dialog, int message, String title, String sender,
        long sentAtMillis, boolean allowed, boolean privateChat, boolean latest, boolean outgoing,
        boolean unreadMention) {
      Group group = allowed ? TodayRules.message(privateChat, latest, outgoing, unreadMention) : null;
      return new Row(owner, dialog, message, title, sender, sentAtMillis, null, group);
    }

    public static Row task(TaskListView.Row row, boolean allowed) {
      TaskStore.Item item = row.item;
      return new Row(item.owner, item.dialog, item.message, row.title, row.sender, row.sentAtMillis,
          item, allowed && row.available ? Group.DUE : null);
    }
  }

  private final Actions actions;
  private final LongSupplier wallTime;
  private Runnable refresh;
  private boolean loading, watching, refreshOnShow;
  private final Runnable clockTick = () -> {
    if (watching && clockVisible()) refresh.run();
  };
  private final BroadcastReceiver clockChanges = new BroadcastReceiver() {
    @Override public void onReceive(Context context, Intent intent) {
      if (Intent.ACTION_TIME_CHANGED.equals(intent.getAction())
          || Intent.ACTION_TIMEZONE_CHANGED.equals(intent.getAction())) clockTick.run();
    }
  };
  private final boolean dark;
  private final int surface, secondary, accent;
  private final Rows adapter = new Rows();
  private final ListView list;
  private long owner, revision, today, tomorrow;
  private AlertDialog menu;

  public TodayView(Context context, boolean dark, Actions actions) {
    this(context, dark, actions, () -> System.currentTimeMillis());
  }

  TodayView(Context context, boolean dark, Actions actions, LongSupplier wallTime) {
    super(context);
    this.wallTime = wallTime;
    this.actions = actions;
    this.dark = dark;
    surface = dark ? 0xff182533 : Color.WHITE;
    secondary = dark ? 0xffa5bacd : 0xff63778b;
    accent = dark ? 0xff58b9fa : 0xff087ac1;
    setBackgroundColor(surface);
    list = new ListView(context);
    list.setDivider(null);
    list.setItemsCanFocus(true);
    list.setSelector(new ColorDrawable(Color.TRANSPARENT));
    list.setAdapter(adapter);
    addView(list, -1, -1);
    TextView empty = label(16, secondary, false);
    empty.setGravity(Gravity.CENTER);
    empty.setText(UiText.pick("今天没有要处理的", "Nothing to handle today"));
    addView(empty, -1, -1);
    list.setEmptyView(empty);
  }

  public void submit(long owner, List<Row> rows) {
    closeMenu();
    revision++;
    if (this.owner != 0 && this.owner != owner) stopClock();
    long now = wallTime.getAsLong();
    TimeZone zone = TimeZone.getDefault();
    today = TodayRules.midnight(now, zone, 0);
    tomorrow = TodayRules.midnight(now, zone, 1);
    adapter.entries.clear();
    Group last = null;
    for (Row row : TodayRules.select(owner, rows, now, zone)) {
      if (row.group != last) adapter.entries.add(row.group);
      adapter.entries.add(row);
      last = row.group;
    }
    if (this.owner != owner) list.setAdapter(adapter);
    this.owner = owner;
    adapter.notifyDataSetChanged();
  }

  /** 重试时只匹配本轮筛选后仍在列表里的位置。 */
  public Row findTarget(String target) {
    for (Object entry : adapter.entries) {
      if (!(entry instanceof Row)) continue;
      Row row = (Row) entry;
      if (row.owner == owner && TodayChoices.target(row).equals(target)) return row;
    }
    return null;
  }

  private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

  private TextView label(int size, int color, boolean medium) {
    TextView label = new TextView(getContext());
    label.setTextColor(color);
    label.setTextSize(size);
    if (medium) label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    return label;
  }

  private String heading(Group group) {
    switch (group) {
      case REPLY: return UiText.pick("等我回复", "Awaiting my reply");
      case DUE: return UiText.pick("快到期", "Due soon");
      default: return UiText.pick("提到我", "Mentions");
    }
  }

  private final class Rows extends BaseAdapter {
    final ArrayList<Object> entries = new ArrayList<>();
    public int getCount() { return entries.size(); }
    public Object getItem(int i) { return entries.get(i); }
    public long getItemId(int i) { return i; }
    public int getViewTypeCount() { return 2; }
    public int getItemViewType(int i) { return getItem(i) instanceof Group ? 0 : 1; }
    public boolean areAllItemsEnabled() { return false; }
    public boolean isEnabled(int i) { return getItem(i) instanceof Row; }

    public View getView(int i, View convert, ViewGroup parent) {
      Object entry = getItem(i);
      if (entry instanceof Group) {
        FrameLayout band = (FrameLayout) convert;
        if (band == null) {
          band = new FrameLayout(getContext());
          band.setBackgroundColor(dark ? 0xff223240 : 0xfff1f4f7);
          TextView heading = label(14, accent, true);
          if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
          heading.setBackgroundColor(surface);
          heading.setPadding(dp(18), dp(15), dp(18), dp(7));
          band.addView(heading, -1, -2);
        }
        band.setPadding(0, i == 0 ? 0 : dp(9), 0, 0);
        ((TextView) band.getChildAt(0)).setText(heading((Group) entry));
        return band;
      }
      Cell cell = convert == null ? new Cell() : (Cell) convert;
      cell.bind((Row) entry, getItem(i - 1) instanceof Row);
      return cell;
    }
  }

  private String stamp(long time) {
    if (time <= 0) return "";
    String pattern = time >= today && time < tomorrow ? "HH:mm" : UiText.pick("M月d日", "MMM d");
    return new SimpleDateFormat(pattern, UiText.locale()).format(new Date(time));
  }

  private final class Cell extends LinearLayout {
    final LinearLayout body = new LinearLayout(getContext());
    final TextView avatar = label(18, Color.WHITE, true);
    final TextView title = label(16, dark ? 0xfff2f6fa : 0xff17212b, true);
    final TextView info = label(13, secondary, false);
    final Glyph more = new Glyph(getContext(), Glyph.MORE, secondary, 20);
    final View divider = new View(getContext());

    Cell() {
      super(TodayView.this.getContext());
      setOrientation(VERTICAL);
      divider.setBackgroundColor(dark ? 0xff2c3c4a : 0xffe3e9ee);
      addView(divider, -1, 1);
      LinearLayout line = new LinearLayout(getContext());
      line.setGravity(Gravity.CENTER_VERTICAL);
      addView(line, -1, -2);
      body.setGravity(Gravity.CENTER_VERTICAL);
      body.setMinimumHeight(dp(73));
      body.setPadding(dp(18), dp(10), 0, dp(10));
      line.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
      more.setRotation(90);
      line.addView(more, dp(48), dp(48));
      for (View button : new View[]{body, more}) {
        button.setFocusable(true);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x26ffffff : 0x15000000),
            null, new ColorDrawable(Color.WHITE)));
      }
      avatar.setGravity(Gravity.CENTER);
      avatar.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
      body.addView(avatar, dp(42), dp(42));
      LinearLayout words = new LinearLayout(getContext());
      words.setOrientation(VERTICAL);
      words.setPadding(dp(14), 0, 0, 0);
      words.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
      body.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
      title.setSingleLine();
      title.setEllipsize(TextUtils.TruncateAt.END);
      words.addView(title, -1, -2);
      info.setPadding(0, dp(3), 0, 0);
      words.addView(info, -1, -2);
    }

    void bind(Row row, boolean separate) {
      final long current = revision;
      divider.setVisibility(separate ? VISIBLE : GONE);
      String sender = row.sender;
      String open = row.message == 0 ? UiText.pick("查看聊天", "Open chat") : UiText.pick("查看原消息", "View message");
      String summary = row.title.isEmpty() ? open : row.title;
      title.setText(summary);
      avatar.setText(sender.isEmpty() ? "?" : sender.substring(0, sender.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT));
      GradientDrawable circle = new GradientDrawable();
      circle.setShape(GradientDrawable.OVAL);
      int[] colors = {0xff477cb0, 0xffce604c, 0xff388865, 0xff8667c1, 0xffc4792c};
      circle.setColor(colors[(int) ((row.dialog & Long.MAX_VALUE) % colors.length)]);
      avatar.setBackground(circle);
      String detail = sender;
      if (row.sentAtMillis > 0) detail += (detail.isEmpty() ? "" : " · ") + stamp(row.sentAtMillis);
      if (!detail.isEmpty())
        detail += getResources().getConfiguration().fontScale > 1.25f ? "\n" : "   ";
      detail += row.item == null ? open
          : String.format(UiText.locale(), UiText.pick("%s 到期", "Due %s"), stamp(row.item.due));
      info.setText(detail);
      body.setContentDescription(summary + " · " + detail + (row.item == null ? "" : " · " + open));
      body.setOnClickListener(v -> { if (active(current)) actions.open(row); });
      more.setContentDescription(UiText.pick("更多操作", "More actions") + " · " + summary);
      more.setOnClickListener(v -> { if (active(current)) options(row, current); });
    }
  }

  private boolean active(long current) { return isAttachedToWindow() && current == revision; }

  private void options(Row row, long current) {
    closeMenu();
    int theme = dark ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert;
    String[] labels = {UiText.pick("稍后", "Later"), UiText.pick("不用管", "Dismiss")};
    TextView help = label(14, secondary, false);
    help.setPadding(dp(24), dp(8), dp(24), dp(8));
    help.setText(UiText.pick("稍后隐藏一小时，不用管只忽略这一条", "Later hides this item for an hour. Dismiss skips only this occurrence."));
    menu = new AlertDialog.Builder(getContext(), theme).setTitle(row.title).setView(help)
        .setItems(labels, (dialog, index) -> {
          if (dialog != menu || !active(current)) return;
          if (index == 0) actions.later(row);
          else actions.ignore(row);
        }).setNegativeButton(android.R.string.cancel, null).create();
    menu.setOnDismissListener(dialog -> { if (dialog == menu) menu = null; });
    DialogStyle.show(menu, dark);
  }

  private void closeMenu() {
    if (menu != null) menu.dismiss();
    menu = null;
  }

  /** 加载时仍守住本地零点。成功后恢复每分钟刷新，二者共用一个回调。 */
  public void watchClock(Runnable reload, boolean loading) {
    this.refresh = reload;
    this.loading = loading;
    syncClock(true);
  }

  public void stopClock() {
    refresh = null;
    suspendClock();
    refreshOnShow = false;
  }

  private boolean clockVisible() {
    return refresh != null && isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE;
  }

  private void suspendClock() {
    removeCallbacks(clockTick);
    if (!watching) return;
    watching = false;
    refreshOnShow = true;
    getContext().unregisterReceiver(clockChanges);
  }

  private void syncClock(boolean reset) {
    if (!clockVisible()) {
      suspendClock();
      return;
    }
    if (!watching) {
      IntentFilter filter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
      filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
      if (Build.VERSION.SDK_INT >= 33)
        getContext().registerReceiver(clockChanges, filter, Context.RECEIVER_NOT_EXPORTED);
      else getContext().registerReceiver(clockChanges, filter);
      watching = true;
      if (refreshOnShow) {
        refreshOnShow = false;
        clockTick.run();
        return;
      }
    } else if (!reset) return;
    removeCallbacks(clockTick);
    long now = wallTime.getAsLong();
    long delay = Math.max(1L, TodayRules.midnight(now, TimeZone.getDefault(), 1) - now);
    postDelayed(clockTick, loading ? delay : Math.min(delay, 60_000L));
  }

  @Override protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    syncClock(false);
  }

  @Override protected void onVisibilityChanged(View changedView, int visibility) {
    super.onVisibilityChanged(changedView, visibility);
    if (refresh != null) syncClock(false);
  }

  @Override protected void onWindowVisibilityChanged(int visibility) {
    super.onWindowVisibilityChanged(visibility);
    if (refresh != null) syncClock(false);
  }

  @Override protected void onDetachedFromWindow() {
    suspendClock();
    closeMenu();
    super.onDetachedFromWindow();
  }
}
