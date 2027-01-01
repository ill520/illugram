// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.IntPredicate;
import java.util.function.LongSupplier;

/** 消息级清单。数据、通知和打开原文由宿主处理，列表只显示当前快照。 */
public final class TaskListView extends FrameLayout {
  public interface Actions {
    void open(Row row);
    void done(Row row);
    void remove(Row row);
    void due(Row row, long dueMillis);
  }

  public static final class Row {
    public final TaskStore.Item item;
    public final String title, sender;
    public final long sentAtMillis;
    public final boolean available;
    public final boolean missingProfile;

    public static Row missingProfile(TaskStore.Item item) {
      return new Row(item, "", "", 0, false, true);
    }

    public static Row legacy(TaskStore.Item item, String chat) {
      if (item.message != 0) throw new IllegalArgumentException("Expected a chat-level task");
      return new Row(item, UiText.pick("旧版标记，没有记录具体消息", "Older task without a specific message"), chat, 0, true);
    }

    public Row(TaskStore.Item item, String title, String sender, long sentAtMillis, boolean available) {
      this(item, title, sender, sentAtMillis, available, false);
    }

    private Row(TaskStore.Item item, String title, String sender, long sentAtMillis,
        boolean available, boolean missingProfile) {
      this.item = item;
      this.available = available;
      this.missingProfile = missingProfile;
      this.title = missingProfile
          ? UiText.pick("聊天资料暂不可用，请先打开原聊天再重试", "Chat details unavailable. Open the chat and try again.")
          : available ? title : UiText.pick("原消息已删除或无权查看", "Message deleted or inaccessible");
      this.sender = available && sender != null ? sender.trim() : "";
      this.sentAtMillis = available ? sentAtMillis : 0;
    }
  }

  private enum Group { OVERDUE, TODAY, LATER, UNDATED, DONE }
  private final boolean dark;
  private final Actions actions;
  private final int ink, secondary, accent, green, red, surface, divider;
  private final Rows adapter = new Rows();
  private final ListView list;
  private final int dialogTheme;
  private final LongSupplier clock;
  private final Runnable tick = this::refreshTime;
  private long now, yesterday, today, tomorrow;
  private int revision;
  private AlertDialog modal;
  private DueEdit editing;
  private Selection paused;

  // 暂停时只在本视图内存保留定位、原期限和选择值，不保留消息、姓名或弹窗。
  private static final class Selection {
    final TaskStore.Item old;
    int year, month, day, hour, minute;
    boolean pickingTime;

    Selection(TaskStore.Item item) {
      old = item;
      Calendar base = Calendar.getInstance();
      if (item.due > base.getTimeInMillis()) base.setTimeInMillis(item.due);
      else base.add(Calendar.HOUR_OF_DAY, 1);
      year = base.get(Calendar.YEAR);
      month = base.get(Calendar.MONTH);
      day = base.get(Calendar.DAY_OF_MONTH);
      hour = base.get(Calendar.HOUR_OF_DAY);
      minute = base.get(Calendar.MINUTE);
    }

    Row resolve(List<Row> rows) {
      for (Row candidate : rows) {
        TaskStore.Item item = candidate.item;
        if (item.owner != old.owner || item.dialog != old.dialog || item.message != old.message) continue;
        if (!candidate.available || item.done || item.created != old.created || item.due != old.due)
          return null;
        return candidate;
      }
      return null;
    }
  }

  // 每次恢复都换一个回调身份，防止旧窗口的确认事件提交新选择。
  private static final class DueEdit {
    Row row;
    final Selection selection;
    DueEdit(Row row, Selection selection) {
      this.row = row;
      this.selection = selection;
    }
  }

  public TaskListView(Context context, boolean dark, Actions actions) {
    this(context, dark, actions, System::currentTimeMillis);
  }

  TaskListView(Context context, boolean dark, Actions actions, LongSupplier clock) {
    super(context);
    this.clock = clock;
    this.dark = dark;
    this.actions = actions;
    dialogTheme = dark ? android.R.style.Theme_Material_Dialog_Alert
        : android.R.style.Theme_Material_Light_Dialog_Alert;
    ink = dark ? 0xfff2f6fa : 0xff17212b;
    secondary = dark ? 0xffa5bacd : 0xff63778b;
    accent = dark ? 0xff58b9fa : 0xff087ac1;
    green = dark ? 0xff70dfaa : 0xff188557;
    red = dark ? 0xffff938c : 0xffbf3535;
    surface = dark ? 0xff182533 : Color.WHITE;
    divider = dark ? 0xff2c3c4a : 0xffe3e9ee;
    setBackgroundColor(surface);
    list = new ListView(context);
    list.setDivider(null);
    list.setItemsCanFocus(true);
    list.setSelector(new ColorDrawable(Color.TRANSPARENT));
    list.setAdapter(adapter);
    addView(list, -1, -1);
    TextView empty = label(16, secondary, false);
    empty.setGravity(Gravity.CENTER);
    empty.setText(UiText.pick("暂时没有待办", "No tasks yet"));
    addView(empty, -1, -1);
    list.setEmptyView(empty);
  }

  public void submit(List<Row> rows) {
    submit(rows, clock.getAsLong());
  }

  void submit(List<Row> rows, long nowMillis) {
    revision++;
    Selection restore = paused;
    paused = null;
    if (editing != null) editing.row = editing.selection.resolve(rows);
    if (editing == null || editing.row == null) dismiss();
    render(rows, nowMillis);
    if (restore != null && isAttachedToWindow()) {
      Row row = restore.resolve(rows);
      if (row != null) pick(new DueEdit(row, restore));
    }
  }

  public void pauseReschedule() {
    Selection pending = paused;
    if (editing != null && modal != null && modal.isShowing()) {
      pending = editing.selection;
      if (modal instanceof DatePickerDialog) {
        DatePicker date = ((DatePickerDialog) modal).getDatePicker();
        pending.year = date.getYear();
        pending.month = date.getMonth();
        pending.day = date.getDayOfMonth();
      }
    }
    submit(Collections.emptyList());
    paused = pending;
  }

  // 宿主会随后重读原文。仅明确无关的消息变化可保留选择器，未知范围仍全部作废。
  public void invalidateMessages(long dialog, IntPredicate affected) {
    Selection target = editing == null ? paused : editing.selection;
    if (target == null || dialog == 0
        || (target.old.dialog == dialog && affected.test(target.old.message))) {
      submit(Collections.emptyList());
      return;
    }
    revision++;
    render(Collections.emptyList(), clock.getAsLong());
  }

  // 时间变化只重排当前快照，不重读消息、不淘汰正在使用的菜单和改期框。
  private void refreshTime() {
    if (!isAttachedToWindow() || adapter.entries.isEmpty()) return;
    List<Row> rows = new ArrayList<>();
    for (Object entry : adapter.entries) if (entry instanceof Row) rows.add((Row) entry);
    render(rows, clock.getAsLong());
  }

  private void render(List<Row> rows, long nowMillis) {
    removeCallbacks(tick);
    now = nowMillis;
    Calendar day = Calendar.getInstance();
    day.setTimeInMillis(now);
    day.set(Calendar.HOUR_OF_DAY, 0);
    day.set(Calendar.MINUTE, 0);
    day.set(Calendar.SECOND, 0);
    day.set(Calendar.MILLISECOND, 0);
    today = day.getTimeInMillis();
    day.add(Calendar.DAY_OF_MONTH, -1);
    yesterday = day.getTimeInMillis();
    day.add(Calendar.DAY_OF_MONTH, 2);
    tomorrow = day.getTimeInMillis();
    long next = tomorrow;
    EnumMap<Group, List<Row>> grouped = new EnumMap<>(Group.class);
    for (Group group : Group.values()) grouped.put(group, new ArrayList<>());
    for (Row row : rows) {
      long due = row.item.due;
      if (!row.item.done && due > now) next = Math.min(next, due);
      Group group = row.item.done ? Group.DONE : due <= 0 ? Group.UNDATED
          : due <= now ? Group.OVERDUE : due < tomorrow ? Group.TODAY : Group.LATER;
      grouped.get(group).add(row);
    }
    adapter.entries.clear();
    for (Group group : Group.values()) {
      List<Row> bucket = grouped.get(group);
      if (bucket.isEmpty()) continue;
      Collections.sort(bucket, (a, b) -> {
        int order = Long.compare(a.item.due, b.item.due);
        return group == Group.DONE || order == 0 ? Long.compare(b.item.created, a.item.created) : order;
      });
      adapter.entries.add(group);
      adapter.entries.addAll(bucket);
    }
    adapter.notifyDataSetChanged();
    if (!rows.isEmpty() && isAttachedToWindow()) postDelayed(tick, Math.max(1, next - now));
  }

  private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

  private TextView label(int size, int color, boolean bold) {
    TextView t = new TextView(getContext());
    t.setTextSize(size);
    t.setTextColor(color);
    if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    return t;
  }

  private void touch(View v) {
    v.setFocusable(true);
    v.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x26ffffff : 0x15000000),
        null, new ColorDrawable(Color.WHITE)));
  }

  private String heading(Group group) {
    switch (group) {
      case OVERDUE: return UiText.pick("已逾期", "Overdue");
      case TODAY: return UiText.pick("今天", "Today");
      case LATER: return UiText.pick("以后", "Upcoming");
      case UNDATED: return UiText.pick("没有期限", "No due date");
      default: return UiText.pick("已完成", "Completed");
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
        LinearLayout header = (LinearLayout) convert;
        if (header == null) {
          header = new LinearLayout(getContext());
          header.setOrientation(LinearLayout.VERTICAL);
          header.setBackgroundColor(dark ? 0xff223240 : 0xfff1f4f7);
          TextView title = label(14, accent, true);
          if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
          title.setBackgroundColor(surface);
          title.setPadding(dp(18), dp(14), dp(18), dp(6));
          header.addView(title, -1, -2);
        }
        header.setPadding(0, i == 0 ? 0 : dp(9), 0, 0);
        TextView title = (TextView) header.getChildAt(0);
        title.setText(heading((Group) entry));
        title.setTextColor(entry == Group.OVERDUE ? red : accent);
        return header;
      }
      Cell cell = convert == null ? new Cell() : (Cell) convert;
      cell.bind((Row) entry, getItem(i - 1) instanceof Row);
      return cell;
    }
  }

  private String stamp(long time, boolean due) {
    if (time >= today && time < tomorrow) return new SimpleDateFormat("HH:mm", UiText.locale()).format(new Date(time));
    if (!due && time >= yesterday && time < today) return UiText.pick("昨天", "Yesterday");
    String pattern = UiText.pick("M月d日", "MMM d");
    Calendar date = Calendar.getInstance();
    date.setTimeInMillis(now);
    int year = date.get(Calendar.YEAR);
    date.setTimeInMillis(time);
    if (date.get(Calendar.YEAR) != year) pattern = UiText.pick("yyyy年M月d日", "MMM d, yyyy");
    return new SimpleDateFormat(pattern + (due ? " HH:mm" : ""), UiText.locale()).format(new Date(time));
  }

  private CharSequence details(Row row) {
    SpannableStringBuilder text = new SpannableStringBuilder(row.sender);
    if (row.sentAtMillis > 0) {
      if (text.length() > 0) text.append(" · ");
      text.append(stamp(row.sentAtMillis, false));
    }
    if (!row.item.done && row.item.due > 0) {
      if (text.length() > 0)
        text.append(getResources().getConfiguration().fontScale > 1.25f ? "\n" : "   ");
      int start = text.length();
      text.append(String.format(UiText.locale(), UiText.pick("%s 提醒", "Due %s"), stamp(row.item.due, true)));
      text.setSpan(new ForegroundColorSpan(row.item.due <= now ? red : accent),
          start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    return text;
  }

  private final class Cell extends LinearLayout {
    final Tick tick = new Tick();
    final TextView avatar = label(18, Color.WHITE, true);
    final TextView title = label(16, ink, true);
    final TextView info = label(13, secondary, false);
    final LinearLayout body = new LinearLayout(getContext());
    final Glyph more = new Glyph(getContext(), Glyph.MORE, secondary, 20);
    final Paint line = new Paint();
    boolean separated;

    Cell() {
      super(TaskListView.this.getContext());
      setGravity(Gravity.CENTER_VERTICAL);
      setMinimumHeight(dp(73));
      setWillNotDraw(false);
      line.setColor(divider);
      touch(tick);
      touch(body);
      touch(more);
      more.setRotation(90);
      addView(tick, dp(52), dp(52));
      addView(body, new LinearLayout.LayoutParams(0, -2, 1));
      addView(more, dp(48), dp(48));
      body.setGravity(Gravity.CENTER_VERTICAL);
      body.setMinimumHeight(dp(73));
      body.setPadding(0, dp(10), 0, dp(10));
      avatar.setGravity(Gravity.CENTER);
      avatar.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
      body.addView(avatar, dp(42), dp(42));
      LinearLayout words = new LinearLayout(getContext());
      words.setOrientation(VERTICAL);
      words.setPadding(dp(14), 0, 0, 0);
      words.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
      body.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
      title.setEllipsize(TextUtils.TruncateAt.END);
      words.addView(title, -1, -2);
      info.setPadding(0, dp(3), 0, 0);
      words.addView(info, -1, -2);
    }

    @Override protected void onDraw(Canvas canvas) {
      super.onDraw(canvas);
      if (separated) canvas.drawLine(0, 0, getWidth(), 0, line);
    }

    void bind(Row row, boolean separate) {
      separated = separate;
      final int current = revision;
      tick.done = row.item.done;
      tick.invalidate();
      String task = row.title;
      String toggle = row.item.done ? UiText.pick("重新打开", "Reopen") : UiText.pick("完成待办", "Complete task");
      tick.setContentDescription(toggle + " · " + task);
      tick.setOnClickListener(v -> { if (revision == current) actions.done(row); });
      // 旧标记的说明必须完整，普通消息摘要仍只显示两行。回收行时一并复原。
      boolean legacy = row.available && row.item.message == 0;
      title.setMaxLines(legacy ? Integer.MAX_VALUE : 2);
      if (Build.VERSION.SDK_INT >= 23) {
        title.setBreakStrategy(legacy ? android.text.Layout.BREAK_STRATEGY_BALANCED
            : android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY);
      }
      title.setText(task);
      title.setTextColor(row.item.done || !row.available ? secondary : ink);
      title.getPaint().setStrikeThruText(row.item.done);
      CharSequence detail = details(row);
      info.setText(detail);
      info.setVisibility(detail.length() == 0 ? GONE : VISIBLE);
      String name = row.sender;
      avatar.setText(name.isEmpty() ? "?" : name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT));
      GradientDrawable color = new GradientDrawable();
      color.setShape(GradientDrawable.OVAL);
      int[] colors = {0xff477cb0, 0xffce604c, 0xff388865, 0xff8667c1, 0xffc4792c};
      color.setColor(colors[(int) ((row.item.dialog & Long.MAX_VALUE) % colors.length)]);
      avatar.setBackground(color);
      body.setContentDescription(task + (detail.length() == 0 ? "" : " · " + detail));
      body.setOnClickListener(v -> { if (revision == current && row.available) actions.open(row); });
      body.setClickable(row.available);
      more.setContentDescription(UiText.pick("更多操作", "More actions") + " · " + task);
      more.setOnClickListener(v -> { if (revision == current) options(row, current); });
      invalidate();
    }
  }

  private final class Tick extends View {
    final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    boolean done;
    Tick() { super(TaskListView.this.getContext()); }

    @Override protected void onDraw(Canvas canvas) {
      super.onDraw(canvas);
      canvas.translate(getWidth() / 2f, getHeight() / 2f);
      pen.setColor(done ? green : accent);
      pen.setStyle(Paint.Style.STROKE);
      pen.setStrokeCap(Paint.Cap.ROUND);
      pen.setStrokeWidth(dp(2));
      canvas.drawCircle(0, 0, dp(9), pen);
      if (done) {
        canvas.drawLine(-dp(4), 0, -dp(1), dp(3), pen);
        canvas.drawLine(-dp(1), dp(3), dp(4), -dp(3), pen);
      }
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
      super.onInitializeAccessibilityNodeInfo(info);
      info.setClassName(CheckBox.class.getName());
      info.setCheckable(true);
      info.setChecked(done);
    }
  }

  private void options(Row row, int current) {
    List<String> choices = new ArrayList<>();
    if (row.available && !row.item.done) {
      choices.add(row.item.due > 0 ? UiText.pick("改期", "Reschedule") : UiText.pick("设置期限", "Set due date"));
      if (row.item.due > 0) choices.add(UiText.pick("取消期限", "Remove due date"));
    }
    choices.add(UiText.pick("删除待办", "Delete task"));
    show(new AlertDialog.Builder(getContext(), dialogTheme).setTitle(row.title)
        .setItems(choices.toArray(new String[0]), (dialog, index) -> {
          if (current != revision) return;
          if (index == choices.size() - 1) confirmDelete(row, current);
          else if (index == 0) pickDate(row);
          else actions.due(row, 0);
        }).setNegativeButton(android.R.string.cancel, null).create());
  }

  private void confirmDelete(Row row, int current) {
    show(new AlertDialog.Builder(getContext(), dialogTheme)
        .setTitle(UiText.pick("删除这条待办？", "Delete this task?")).setMessage(row.title)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.pick("删除", "Delete"), (dialog, which) -> {
          if (current == revision) actions.remove(row);
        }).create());
  }

  private void pickDate(Row row) {
    pick(new DueEdit(row, new Selection(row.item)));
  }

  private void pick(DueEdit edit) {
    Selection value = edit.selection;
    if (value.pickingTime) {
      pickTime(edit);
      return;
    }
    DatePickerDialog date = new DatePickerDialog(getContext(), dialogTheme, (picker, year, month, day) -> {
      if (editing != edit) return;
      value.year = year;
      value.month = month;
      value.day = day;
      value.pickingTime = true;
      pickTime(edit);
    }, value.year, value.month, value.day);
    date.getDatePicker().setMinDate(System.currentTimeMillis());
    show(date, edit);
  }

  private void pickTime(DueEdit edit) {
    Selection value = edit.selection;
    show(new TimePickerDialog(getContext(), dialogTheme, (clock, hour, minute) -> {
      if (editing != edit) return;
      long selected = deadline(value.year, value.month, value.day, hour, minute);
      if (selected <= System.currentTimeMillis()) {
        Toast.makeText(getContext(), UiText.pick("请选择以后的有效时间", "Choose a valid future time"), Toast.LENGTH_SHORT).show();
        pickDate(edit.row);
        return;
      }
      editing = null;
      actions.due(edit.row, selected);
      String warning = reminderWarning();
      if (warning != null) Toast.makeText(getContext(), warning, Toast.LENGTH_LONG).show();
    }, value.hour, value.minute, true) {
      @Override public void onTimeChanged(TimePicker picker, int hour, int minute) {
        super.onTimeChanged(picker, hour, minute);
        if (editing == edit) {
          value.hour = hour;
          value.minute = minute;
        }
      }
    }, edit);
  }

  private String reminderWarning() {
    if (Build.VERSION.SDK_INT < 24) return null;
    String unavailable = UiText.pick("暂时无法检查通知，请在系统设置中确认待办提醒", "Can’t check notifications right now. Check task reminders in system settings.");
    try {
      NotificationManager manager = getContext().getSystemService(NotificationManager.class);
      if (manager == null) return unavailable;
      if (!manager.areNotificationsEnabled())
        return UiText.pick("系统通知已关闭，收不到待办提醒", "App notifications are off. You won’t get task reminders.");
      if (Build.VERSION.SDK_INT >= 26) {
        // 与 IllgramTaskReceiver 共用渠道。首次提醒前渠道可能还未创建。
        NotificationChannel channel = manager.getNotificationChannel("illgram.tasks");
        if (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE)
          return UiText.pick("待办提醒通知已关闭，收不到提醒", "Task notifications are off. You won’t get reminders.");
      }
      return null;
    } catch (RuntimeException failure) {
      return unavailable;
    }
  }

  static long deadline(int year, int month, int day, int hour, int minute) {
    Calendar date = Calendar.getInstance();
    date.setLenient(false);
    date.clear();
    date.set(year, month, day, hour, minute);
    try {
      return date.getTimeInMillis();
    } catch (IllegalArgumentException invalidLocalTime) {
      return -1; // 夏令时跳过的本地时间。
    }
  }

  private void show(AlertDialog dialog) {
    show(dialog, null);
  }

  private void show(AlertDialog dialog, DueEdit edit) {
    dismiss();
    modal = dialog;
    editing = edit;
    dialog.setOnDismissListener(d -> {
      if (modal == d) {
        modal = null;
        editing = null;
      }
    });
    DialogStyle.show(dialog, dark);
  }

  private void dismiss() {
    editing = null;
    if (modal != null) modal.dismiss();
    modal = null;
  }

  @Override protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    refreshTime();
  }

  @Override protected void onDetachedFromWindow() {
    removeCallbacks(tick);
    paused = null;
    dismiss();
    super.onDetachedFromWindow();
  }
}
