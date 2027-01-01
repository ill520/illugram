// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;
import static org.fluxgram.ui.TaskListView.deadline;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.*;
import org.fluxgram.ui.TaskListView.Row;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

/** 合成消息和本地时间，不访问账号、聊天或通知服务。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public final class TaskListViewTest implements TaskListView.Actions {
  private final long now = deadline(2026, 11, 30, 9, 41);
  private long displayTime = now;
  private ActivityController<Activity> controller;
  private TaskListView view;
  private Row opened, toggled, removed, rescheduled;
  private long selected = -1;

  public void open(Row row) { opened = row; }
  public void done(Row row) { toggled = row; }
  public void remove(Row row) { removed = row; }
  public void due(Row row, long time) { rescheduled = row; selected = time; }

  private static Row task(int id, String title, String sender, long sent, long due, boolean done) {
    return new Row(new TaskStore.Item(1, id + 10, id, sent, due, done), title, sender, sent, true);
  }

  private void mount(boolean dark, List<Row> rows) {
    close();
    controller = Robolectric.buildActivity(Activity.class).setup();
    view = new TaskListView(controller.get(), dark, this, () -> displayTime);
    controller.get().setContentView(view);
    view.submit(rows, now);
    layout();
  }

  private void layout() {
    ShadowLooper.idleMainLooper();
    view.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
    view.layout(0, 0, 360, 800);
  }

  @After public void close() {
    if (controller != null) controller.close();
    controller = null;
  }

  private static View find(View node, Object key) {
    if (key instanceof Class && ((Class<?>) key).isInstance(node)) return node;
    if (node instanceof TextView && ((TextView) node).getText().toString().equals(key)) return node;
    if (node.getContentDescription() != null && node.getContentDescription().toString().equals(key)) return node;
    if (node instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) node;
      for (int i = 0; i < group.getChildCount(); i++) {
        View result = find(group.getChildAt(i), key);
        if (result != null) return result;
      }
    }
    return null;
  }

  private View get(String text) {
    View result = find(view, text);
    assertNotNull(text, result);
    assertTrue(text, result.isShown());
    return result;
  }

  private static AlertDialog dialog() {
    ShadowLooper.idleMainLooper();
    AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
    assertTrue(dialog.isShowing());
    return dialog;
  }

  private static void select(String choice) {
    ListView menu = dialog().getListView();
    for (int i = 0; i < menu.getCount(); i++) {
      if (menu.getItemAtPosition(i).equals(choice)) {
        assertTrue(menu.performItemClick(menu.getChildAt(i), i, menu.getItemIdAtPosition(i)));
        return;
      }
    }
    fail(choice);
  }

  @Test public void taskMenuAndConfirmationFollowWindowSecurity() {
    int flag = android.view.WindowManager.LayoutParams.FLAG_SECURE;
    mount(false, Collections.singletonList(task(1, "核对", "小夏", now, 0, false)));
    for (boolean secure : new boolean[]{false, true}) {
      if (secure) controller.get().getWindow().addFlags(flag);
      get("更多操作 · 核对").performClick();
      assertEquals(secure, (dialog().getWindow().getAttributes().flags & flag) != 0);
      select("删除待办");
      assertEquals(secure, (dialog().getWindow().getAttributes().flags & flag) != 0);
      dialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
      ShadowLooper.idleMainLooper();
    }
  }

  @Test public void sortedGroupsAndExactMessageActions() {
    Row today = task(1, "发图", "小林", now, now + 60000, false);
    Row done = task(2, "核对", "小夏", now, 0, true);
    Row later = task(3, "明天", "设计", now, deadline(2026, 11, 31, 0, 0), false);
    Row late = task(4, "昨天", "设计", now, now - 1, false);
    Row anytime = task(5, "收尾", "小林", now, 0, false);
    mount(false, Arrays.asList(done, later, anytime, today, late));
    ListView list = (ListView) find(view, ListView.class);
    List<Row> order = Arrays.asList(late, today, later, anytime, done);
    String[] headers = {"已逾期", "今天", "以后", "没有期限", "已完成"};
    assertEquals(10, list.getCount());
    for (int i = 0; i < order.size(); i++) {
      assertNotNull(get(headers[i]));
      assertSame(order.get(i), list.getItemAtPosition(i * 2 + 1));
    }
    assertTrue(get("发图 · 小林 · 09:41   09:42 提醒").performClick());
    assertSame(today, opened);
    View check = get("完成待办 · 发图");
    assertTrue(check.getWidth() >= 48 && check.getHeight() >= 48);
    AccessibilityNodeInfo node = check.createAccessibilityNodeInfo();
    assertTrue(node.isCheckable());
    assertFalse(node.isChecked());
    check.performClick();
    assertSame(today, toggled);
    View reopen = get("重新打开 · 核对");
    assertTrue(reopen.createAccessibilityNodeInfo().isChecked());
    assertTrue((((TextView) get("核对")).getPaintFlags() & Paint.STRIKE_THRU_TEXT_FLAG) != 0);
    reopen.performClick();
    assertSame(done, toggled);
  }

  @Test public void missingMessageIsRedactedAndDeleteRequiresConfirmation() {
    Row missing = new Row(new TaskStore.Item(1, 7, 10, now, 0, false), "旧原文", "旧姓名", now, false);
    mount(true, Collections.singletonList(missing));
    assertNull(find(view, "旧原文"));
    assertNull(find(view, "旧姓名"));
    assertTrue(missing.sender.isEmpty());
    assertFalse(get("原消息已删除或无权查看").isClickable());
    assertNull(opened);
    String more = "更多操作 · 原消息已删除或无权查看";
    get(more).performClick();
    assertEquals(1, dialog().getListView().getCount());
    select("删除待办");
    assertNull(removed);
    dialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
    ShadowLooper.idleMainLooper();
    assertNull(removed);
    get(more).performClick();
    select("删除待办");
    dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    ShadowLooper.idleMainLooper();
    assertSame(missing, removed);
  }

  @Test public void legacyHasNoInventedTimeAndRefreshInvalidatesOldActions() {
    Row legacy = task(0, "旧版标记，没有记录具体消息", "项目组", 0, 0, false);
    mount(false, Collections.singletonList(legacy));
    get(legacy.title + " · 项目组").performClick();
    assertSame(legacy, opened);
    get("更多操作 · " + legacy.title).performClick();
    select("删除待办");
    AlertDialog stale = dialog();
    View check = get("完成待办 · " + legacy.title);
    view.submit(Collections.emptyList());
    check.performClick();
    stale.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    layout();
    assertFalse(stale.isShowing());
    assertNull(removed);
    assertNull(toggled);
    assertNotNull(get("暂时没有待办"));
  }

  @Test public void refreshKeepsBothPickersForTheSameTaskVersion() {
    Row first = task(1, "发图", "小林", now, now + 60000, false);
    mount(false, Collections.singletonList(first));
    get("更多操作 · 发图").performClick();
    select("改期");
    Calendar future = Calendar.getInstance();
    future.add(Calendar.DAY_OF_MONTH, 2);
    DatePickerDialog date = (DatePickerDialog) dialog();
    date.updateDate(future.get(Calendar.YEAR), future.get(Calendar.MONTH), future.get(Calendar.DAY_OF_MONTH));
    Row other = task(2, "回电", "同事", now, 0, false);
    view.submit(Arrays.asList(other, task(1, "发图", "小林", now, first.item.due, false)));
    layout();
    assertTrue("相同待办刷新关闭了日期框", date.isShowing());
    date.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    TimePickerDialog clock = (TimePickerDialog) dialog();
    TimePicker time = (TimePicker) find(clock.getWindow().getDecorView(), TimePicker.class);
    time.setHour(15);
    time.setMinute(5);
    Row latest = task(1, "发图", "小林", now, first.item.due, false);
    view.submit(Collections.singletonList(latest));
    layout();
    assertTrue("相同待办刷新关闭了时间框", clock.isShowing());
    clock.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    ShadowLooper.idleMainLooper();
    assertSame(latest, rescheduled);
    assertEquals(deadline(future.get(Calendar.YEAR), future.get(Calendar.MONTH),
        future.get(Calendar.DAY_OF_MONTH), 15, 5), selected);
  }

  @Test public void pauseRestoresDateAndTimeOnlyAfterFreshRows() {
    Row first = task(1, "改期", "小林", now, now + 60000, false);
    mount(false, Collections.singletonList(first));
    get("更多操作 · 改期").performClick();
    select("改期");
    Calendar future = Calendar.getInstance();
    future.add(Calendar.DAY_OF_MONTH, 2);
    DatePickerDialog date = (DatePickerDialog) dialog();
    date.updateDate(future.get(Calendar.YEAR), future.get(Calendar.MONTH), future.get(Calendar.DAY_OF_MONTH));
    controller.pause();
    view.pauseReschedule();
    layout();
    assertFalse(date.isShowing());
    assertNotNull(get("暂时没有待办"));
    controller.resume();
    assertFalse(ShadowDialog.getLatestDialog().isShowing());
    view.submit(Collections.singletonList(first));
    DatePickerDialog restored = (DatePickerDialog) dialog();
    assertNotSame(date, restored);
    assertEquals(future.get(Calendar.DAY_OF_MONTH), restored.getDatePicker().getDayOfMonth());
    restored.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    TimePickerDialog clock = (TimePickerDialog) dialog();
    TimePicker time = (TimePicker) find(clock.getWindow().getDecorView(), TimePicker.class);
    time.setHour(15);
    time.setMinute(7);
    controller.pause();
    view.pauseReschedule();
    controller.resume();
    Row latest = task(1, "新标题", "小林", now, first.item.due, false);
    view.submit(Collections.singletonList(latest));
    TimePickerDialog next = (TimePickerDialog) dialog();
    assertNotSame(clock, next);
    clock.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    ShadowLooper.idleMainLooper();
    assertNull(rescheduled);
    next.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    ShadowLooper.idleMainLooper();
    assertSame(latest, rescheduled);
    assertEquals(deadline(future.get(Calendar.YEAR), future.get(Calendar.MONTH),
        future.get(Calendar.DAY_OF_MONTH), 15, 7), selected);
  }

  @Test public void onlyUnrelatedMessageChangesKeepThePicker() {
    Row row = task(1, "改期", "小林", now, now + 60000, false);
    mount(true, Collections.singletonList(row));
    get("更多操作 · 改期").performClick();
    select("改期");
    AlertDialog date = dialog();
    view.invalidateMessages(22, id -> true);
    layout();
    assertNotNull(get("暂时没有待办"));
    assertTrue(date.isShowing());
    view.submit(Collections.singletonList(row));
    date.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    AlertDialog time = dialog();
    view.invalidateMessages(row.item.dialog, id -> id == 2);
    assertTrue(time.isShowing());
    view.invalidateMessages(row.item.dialog, id -> id == 1);
    view.submit(Collections.singletonList(row));
    time.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    layout();
    assertFalse(ShadowDialog.getLatestDialog().isShowing());
    assertNull(rescheduled);
  }

  @Test public void pausedPickerIsDiscardedOnInvalidationChangeCancelOrDetach() {
    Row row = task(1, "改期", "小林", now, now + 60000, false);
    for (String scenario : Arrays.asList("未知范围", "改期", "失权", "删除", "换号", "取消", "离页")) {
      mount(false, Collections.singletonList(row));
      get("更多操作 · 改期").performClick();
      select("改期");
      AlertDialog date = dialog();
      if (scenario.equals("取消")) date.cancel();
      view.pauseReschedule();
      switch (scenario) {
        case "未知范围": view.invalidateMessages(0, id -> true); break;
        case "改期": view.submit(Collections.singletonList(task(1, "改期", "小林", now, now + 120000, false))); break;
        case "失权": view.submit(Collections.singletonList(Row.missingProfile(row.item))); break;
        case "删除": view.submit(Collections.emptyList()); break;
        case "换号": view.submit(Collections.singletonList(new Row(
            new TaskStore.Item(2, 11, 1, now, row.item.due, false), "标题", "小林", now, true))); break;
        case "离页":
          controller.get().setContentView(new FrameLayout(controller.get()));
          controller.get().setContentView(view);
          break;
      }
      view.submit(Collections.singletonList(row));
      layout();
      assertFalse(scenario, ShadowDialog.getLatestDialog().isShowing());
      assertNull(rescheduled);
    }
  }

  private int reminderColor() {
    Spanned detail = (Spanned) ((TextView) get("小林 · 09:41   09:42 提醒")).getText();
    return detail.getSpans(0, detail.length(), ForegroundColorSpan.class)[0].getForegroundColor();
  }

  @Test public void passingDeadlineRegroupsWithoutClosingPicker() {
    Row pending = task(1, "发图", "小林", now, now + 60000, false);
    mount(false, Collections.singletonList(pending));
    assertNotNull(get("今天"));
    int initialColor = reminderColor();
    get("更多操作 · 发图").performClick();
    select("改期");
    AlertDialog date = dialog();
    displayTime = now + 61000;
    ShadowLooper.idleMainLooper(61000, java.util.concurrent.TimeUnit.MILLISECONDS);
    layout();
    assertNotNull("静置跨过期限仍未重排", find(view, "已逾期"));
    assertNull(find(view, "今天"));
    assertNotEquals(initialColor, reminderColor());
    assertTrue(date.isShowing());
    assertNull(rescheduled);
  }

  @Test public void midnightRegroupsAndClearingCancelsTheNextTick() {
    long midnight = deadline(2026, 11, 31, 0, 0);
    Row next = task(2, "回电", "同事", now, midnight + 60000, false);
    mount(false, Collections.singletonList(next));
    displayTime = midnight - 1000;
    view.submit(Collections.singletonList(next));
    layout();
    assertNotNull(get("以后"));
    displayTime = midnight + 1000;
    ShadowLooper.idleMainLooper(2000, java.util.concurrent.TimeUnit.MILLISECONDS);
    layout();
    assertNotNull("跨过午夜后没有切换到今天", find(view, "今天"));
    assertNull(find(view, "以后"));
    view.submit(Collections.emptyList());
    displayTime += 61000;
    ShadowLooper.idleMainLooper(61000, java.util.concurrent.TimeUnit.MILLISECONDS);
    layout();
    assertNotNull(get("暂时没有待办"));
    assertNull(find(view, "已逾期"));
  }

  @Test public void detachedListCatchesUpOnlyWhenReattached() {
    mount(false, Collections.singletonList(task(1, "发图", "小林", now, now + 60000, false)));
    controller.get().setContentView(new FrameLayout(controller.get()));
    displayTime = now + 61000;
    ShadowLooper.idleMainLooper(61000, java.util.concurrent.TimeUnit.MILLISECONDS);
    assertNull(find(view, "已逾期"));
    controller.get().setContentView(view);
    layout();
    assertNotNull(get("已逾期"));
  }

  @Test public void changedOrInaccessibleTaskCancelsReschedule() {
    Row task = task(1, "发图", "小林", now, now + 60000, false);
    for (Row replacement : Arrays.asList(
        task(1, "发图", "小林", now, now + 90000, false),
        task(1, "发图", "小林", now, task.item.due, true),
        task(1, "发图", "小林", now + 1, task.item.due, false),
        new Row(task.item, "", "", 0, false),
        new Row(new TaskStore.Item(2, 11, 1, now, task.item.due, false), "发图", "小林", now, true))) {
      mount(false, Collections.singletonList(task));
      get("更多操作 · 发图").performClick();
      select("改期");
      AlertDialog picker = dialog();
      view.submit(Collections.singletonList(replacement));
      layout();
      assertFalse(picker.isShowing());
      picker.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      ShadowLooper.idleMainLooper();
      assertFalse(ShadowDialog.getLatestDialog().isShowing());
      assertNull(rescheduled);
    }
  }

  private static void chooseTime(Calendar date, int hour, int minute) {
    DatePickerDialog picker = (DatePickerDialog) dialog();
    picker.updateDate(date.get(Calendar.YEAR), date.get(Calendar.MONTH), date.get(Calendar.DAY_OF_MONTH));
    picker.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    TimePickerDialog clock = (TimePickerDialog) dialog();
    TimePicker time = (TimePicker) find(clock.getWindow().getDecorView(), TimePicker.class);
    time.setHour(hour);
    time.setMinute(minute);
    clock.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    ShadowLooper.idleMainLooper();
  }

  @Test public void canChangeAndClearDueDateButNeverScheduleInPast() {
    Row task = task(1, "发图", "小林", now, now + 60000, false);
    mount(false, Collections.singletonList(task));
    get("更多操作 · 发图").performClick();
    select("取消期限");
    assertSame(task, rescheduled);
    assertEquals(0, selected);
    rescheduled = null;
    get("更多操作 · 发图").performClick();
    select("改期");
    Calendar date = Calendar.getInstance();
    chooseTime(date, 0, 0);
    assertNull(rescheduled);
    assertEquals("请选择以后的有效时间", ShadowToast.getTextOfLatestToast());
    date.add(Calendar.DAY_OF_MONTH, 2);
    chooseTime(date, 15, 5);
    assertSame(task, rescheduled);
    assertEquals(deadline(date.get(Calendar.YEAR), date.get(Calendar.MONTH),
        date.get(Calendar.DAY_OF_MONTH), 15, 5), selected);
    assertEquals(-1, deadline(2026, Calendar.FEBRUARY, 30, 12, 0));
  }

  private static void checkText(View child) {
    if (child.getVisibility() != View.VISIBLE) return;
    if (child instanceof TextView) {
      TextView text = (TextView) child;
      assertNotNull(text.getText().toString(), text.getLayout());
      assertTrue(text.getText().toString(), text.getHeight() >= text.getLayout().getHeight());
      for (int line = 0; line < text.getLineCount(); line++) {
        assertEquals(text.getText().toString(), 0, text.getLayout().getEllipsisCount(line));
        assertTrue(text.getText().toString(), text.getLayout().getLineWidth(line) <= text.getWidth() + 1);
      }
    }
    if (child instanceof ViewGroup) {
      ViewGroup parent = (ViewGroup) child;
      for (int i = 0; i < parent.getChildCount(); i++) checkText(parent.getChildAt(i));
    }
  }

  private void render(boolean zh) throws IOException {
    assertEquals(zh, UiText.locale().getLanguage().equals("zh"));
    List<Row> rows = Arrays.asList(
        task(2, zh ? "把新版报价发给小林" : "Send Lin the quote", zh ? "小林" : "Lin",
            deadline(2026, 11, 30, 9, 36), deadline(2026, 11, 30, 15, 0), false),
        task(1, zh ? "11:00 前交展位图" : "Send plan by 11:00", zh ? "周远" : "Zhou",
            deadline(2026, 11, 30, 9, 15), deadline(2026, 11, 30, 10, 45), false),
        task(3, zh ? "确认海报的最终版本" : "Check final poster", zh ? "插画工作室" : "Art Studio",
            deadline(2026, 11, 29, 10, 0), 0, false),
        task(4, zh ? "发出打样尺寸" : "Send sample sizes", zh ? "项目群" : "Project",
            deadline(2026, 11, 29, 11, 0), 0, true));
    float original = RuntimeEnvironment.getFontScale();
    try {
      for (boolean large : new boolean[] {false, true}) {
        float scale = large ? 1.45f : 1f;
        RuntimeEnvironment.setFontScale(scale);
        for (boolean dark : new boolean[] {false, true}) {
          mount(dark, rows);
          assertEquals(scale, view.getResources().getConfiguration().fontScale, .01f);
          assertEquals(360, view.getWidth());
          assertNotNull(get(zh ? "今天" : "Today"));
          assertNotNull(get(zh ? "已完成" : "Completed"));
          for (Row row : rows) assertNotNull(get(row.title));
          checkText(view);
          snapshot("B4-", zh, dark, large);
        }
      }
    } finally {
      RuntimeEnvironment.setFontScale(original);
    }
  }

  private void snapshot(String prefix, boolean zh, boolean dark, boolean large) throws IOException {
    String dir = System.getenv("ILL_ART");
    if (dir == null || dir.isEmpty()) return;
    File folder = new File(dir);
    assertTrue(folder.isDirectory() || folder.mkdirs());
    String name = prefix + (zh ? "zh" : "en") + (dark ? "-dark" : "-light")
        + (large ? "-360-large" : "-360") + "-synthetic.png";
    Bitmap bitmap = Bitmap.createBitmap(360, 800, Bitmap.Config.ARGB_8888);
    try (FileOutputStream out = new FileOutputStream(new File(folder, name))) {
      Canvas canvas = new Canvas(bitmap);
      view.draw(canvas);
      Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
      mark.setTextSize(13);
      mark.setColor(dark ? 0xffa5bacd : 0xff63778b);
      canvas.drawText(zh ? "合成测试 · 待办" : "Synthetic test · Tasks", 18, 776, mark);
      assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
    } finally {
      bitmap.recycle();
    }
  }

  private void migratedPreviews(boolean zh) throws IOException {
    Context app = RuntimeEnvironment.getApplication();
    String name = "legacy-preview-" + System.nanoTime();
    SharedPreferences old = app.getSharedPreferences(name, Context.MODE_PRIVATE);
    assertTrue(old.edit().putBoolean("m:101/-7", true).commit());
    Row row;
    try (TaskStore.Database db = new TaskStore.Database(app, name + ".db")) {
      List<TaskStore.Item> items = new TaskStore(db, old).all();
      assertEquals(1, items.size());
      assertEquals("101/-7/0", items.get(0).key());
      assertTrue(old.getBoolean("m:101/-7", false));
      row = Row.legacy(items.get(0), zh ? "项目组" : "Project");
    }
    String expected = zh ? "旧版标记，没有记录具体消息" : "Older task without a specific message";
    assertEquals(0, row.sentAtMillis);
    float original = RuntimeEnvironment.getFontScale();
    try {
      for (boolean large : new boolean[] {false, true}) {
        float scale = large ? 1.45f : 1f;
        RuntimeEnvironment.setFontScale(scale);
        for (boolean dark : new boolean[] {false, true}) {
          mount(dark, Collections.singletonList(row));
          assertEquals(360, view.getWidth());
          assertEquals(scale, view.getResources().getConfiguration().fontScale, .01f);
          assertEquals(expected, ((TextView) get(expected)).getText().toString());
          assertNotNull(get(zh ? "没有期限" : "No due date"));
          assertNotNull(get(expected + " · " + row.sender));
          checkText(view);
          snapshot("B4-legacy-", zh, dark, large);
        }
      }
    } finally {
      RuntimeEnvironment.setFontScale(original);
    }
  }

  @Test @SQLiteMode(SQLiteMode.Mode.NATIVE)
  public void chineseMigratedPreviews() throws IOException { migratedPreviews(true); }

  @Test @SQLiteMode(SQLiteMode.Mode.NATIVE) @Config(qualifiers = "en-rUS-w360dp-h800dp-mdpi")
  public void englishMigratedPreviews() throws IOException { migratedPreviews(false); }

  @Test public void chinesePreviews() throws IOException { render(true); }

  @Test @Config(qualifiers = "en-rUS-w360dp-h800dp-mdpi")
  public void englishPreviews() throws IOException { render(false); }
}
