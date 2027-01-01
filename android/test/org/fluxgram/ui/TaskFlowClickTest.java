// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static android.content.DialogInterface.BUTTON_NEGATIVE;
import static android.content.DialogInterface.BUTTON_POSITIVE;
import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.DatePicker;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.TimePicker;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

/** 合成目标，实际点击列表和系统弹窗。宿主跳转只核对所收到的目标。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public final class TaskFlowClickTest implements TaskListView.Actions, TodayView.Actions {
  private ActivityController<Activity> controller;
  private Activity activity;
  private TaskStore.Database database;
  private TaskStore store;
  private TodayChoices choices;
  private TaskListView tasks;
  private TodayView today;
  private List<TodayView.Row> candidates;
  private TaskStore.Item opened;
  private TodayView.Row todayOpened;
  private long now;
  private int writes;

  @Before public void start() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    activity = controller.get();
    now = System.currentTimeMillis();
    database = new TaskStore.Database(activity, "task-flow-" + System.nanoTime() + ".db");
    store = new TaskStore(database, activity.getSharedPreferences("task-flow", 0));
    choices = new TodayChoices(activity, "today-flow-" + System.nanoTime() + ".db");
  }

  @After public void stop() {
    controller.close();
    choices.close();
    database.close();
  }

  @Override public void open(TaskListView.Row row) { opened = row.item; }
  @Override public void done(TaskListView.Row row) { writes++; assertTrue(store.toggle(row.item)); }
  @Override public void due(TaskListView.Row row, long when) { writes++; assertTrue(store.due(row.item, when)); }
  @Override public void remove(TaskListView.Row row) { writes++; assertTrue(store.remove(row.item)); }
  @Override public void open(TodayView.Row row) { todayOpened = row; }
  @Override public void later(TodayView.Row row) { writes++; assertTrue(choices.save(row, false, now)); }
  @Override public void ignore(TodayView.Row row) { writes++; assertTrue(choices.save(row, true, now)); }

  private static void layout(View view) {
    ShadowLooper.idleMainLooper();
    view.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
    view.layout(0, 0, 360, 800);
  }

  private static View find(View view, Object key) {
    if (!view.isShown()) return null;
    if (key instanceof Class && ((Class<?>) key).isInstance(view)) return view;
    if (key.equals(view.getContentDescription()) ||
        view instanceof TextView && key.equals(((TextView) view).getText().toString())) return view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        View hit = find(group.getChildAt(i), key);
        if (hit != null) return hit;
      }
    }
    return null;
  }

  private View screen() { return tasks != null ? tasks : today; }

  private View visible(String label) {
    View hit = find(screen(), label);
    assertNotNull(label, hit);
    return hit;
  }

  private void tap(String label) {
    View hit = visible(label);
    assertTrue(label, hit.isEnabled() && hit.isClickable() && hit.performClick());
    ShadowLooper.idleMainLooper();
  }

  private static AlertDialog dialog() {
    AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
    assertNotNull(dialog);
    assertTrue(dialog.isShowing());
    assertTrue(dialog.getWindow().getDecorView().isAttachedToWindow());
    return dialog;
  }

  // 在旧窗口脱离的瞬间检查新窗口，避免仅在消息队列清空后检查而漏掉重叠。
  private static void act(AlertDialog before, Runnable click) {
    View decor = before.getWindow().getDecorView();
    boolean[] detached = {false};
    decor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
      @Override public void onViewAttachedToWindow(View view) {}
      @Override public void onViewDetachedFromWindow(View view) {
        Dialog latest = ShadowDialog.getLatestDialog();
        assertTrue("旧弹窗尚未关闭就已打开新弹窗", latest == before || latest == null || !latest.isShowing());
        detached[0] = true;
      }
    });
    click.run();
    ShadowLooper.idleMainLooper();
    assertTrue("旧弹窗未脱离窗口", detached[0]);
    assertFalse(before.isShowing());
    assertFalse(decor.isAttachedToWindow());
  }

  private static void button(int which) {
    AlertDialog before = dialog();
    View button = before.getButton(which);
    assertTrue(button.isShown() && button.isEnabled());
    act(before, () -> assertTrue(button.performClick()));
  }

  private static void noDialog() {
    Dialog latest = ShadowDialog.getLatestDialog();
    assertTrue(latest == null || !latest.isShowing());
  }

  private void menu(String title, String... items) {
    noDialog();
    tap("更多操作 · " + title);
    ListView list = dialog().getListView();
    assertEquals(items.length, list.getCount());
    for (int i = 0; i < items.length; i++) assertEquals(items[i], list.getItemAtPosition(i));
  }

  private static void select(int index) {
    AlertDialog before = dialog();
    ListView list = before.getListView();
    View item = list.getChildAt(index - list.getFirstVisiblePosition());
    assertNotNull(item);
    assertTrue(item.isShown() && item.isEnabled());
    act(before, () -> assertTrue(list.performItemClick(item, index, list.getItemIdAtPosition(index))));
  }

  private void showTasks() {
    assertTrue(store.add(new TaskStore.Item(1, 12, 7, now, 0, false)));
    tasks = new TaskListView(activity, false, this);
    activity.setContentView(tasks);
    reloadTasks();
  }

  private void reloadTasks() {
    noDialog();
    List<TaskListView.Row> rows = new ArrayList<>();
    for (TaskStore.Item item : store.all()) {
      rows.add(item.message == 0 ? TaskListView.Row.legacy(item, "项目组")
          : new TaskListView.Row(item, "交图", "小林", 0, true));
    }
    tasks.submit(rows);
    layout(tasks);
  }

  private void checkTask(int changes, long due, boolean done, String heading) {
    assertEquals(changes, writes);
    database.close();
    List<TaskStore.Item> rows = store.all();
    assertEquals(1, rows.size());
    assertEquals("1/12/7", rows.get(0).key());
    assertEquals(due, rows.get(0).due);
    assertEquals(done, rows.get(0).done);
    reloadTasks();
    visible(heading);
    visible((done ? "重新打开" : "完成待办") + " · 交图");
  }

  @Test public void normalAndMigratedTasksSendDistinctNavigationTargets() {
    assertTrue(store.legacyMark("1/-21", true));
    showTasks();
    tap("交图 · 小林");
    assertEquals("1/12/7", opened.key());
    tap("旧版标记，没有记录具体消息 · 项目组");
    assertEquals("1/-21/0", opened.key());
    assertEquals(0, writes);
  }

  @Test public void completeReopenCancelAndConfirmRemoval() {
    showTasks();
    menu("交图", "设置期限", "删除待办");
    button(BUTTON_NEGATIVE);
    checkTask(0, 0, false, "没有期限");
    tap("完成待办 · 交图");
    checkTask(1, 0, true, "已完成");
    menu("交图", "删除待办");
    button(BUTTON_NEGATIVE);
    tap("重新打开 · 交图");
    checkTask(2, 0, false, "没有期限");
    for (int which : new int[]{BUTTON_NEGATIVE, BUTTON_POSITIVE}) {
      menu("交图", "设置期限", "删除待办");
      select(1);
      View decor = dialog().getWindow().getDecorView();
      assertNotNull(find(decor, "删除这条待办？"));
      assertNotNull(find(decor, "交图"));
      assertEquals("删除", dialog().getButton(BUTTON_POSITIVE).getText().toString());
      assertEquals(2, writes);
      button(which);
      if (which == BUTTON_NEGATIVE) checkTask(2, 0, false, "没有期限");
    }
    assertEquals(3, writes);
    database.close();
    assertTrue(store.all().isEmpty());
    reloadTasks();
    visible("暂时没有待办");
    assertNull(find(tasks, "交图"));
  }

  private static TimePicker date(Calendar day) {
    DatePickerDialog picker = (DatePickerDialog) dialog();
    picker.updateDate(day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH));
    button(BUTTON_POSITIVE);
    TimePickerDialog time = (TimePickerDialog) dialog();
    TimePicker clock = (TimePicker) find(time.getWindow().getDecorView(), TimePicker.class);
    assertNotNull(clock);
    return clock;
  }

  private static void saveTime(TimePicker clock, int hour, int minute) {
    clock.setHour(hour);
    clock.setMinute(minute);
    button(BUTTON_POSITIVE);
  }

  @Test public void cancelBothPickersRejectPastThenSaveRescheduleAndClear() {
    showTasks();
    menu("交图", "设置期限", "删除待办");
    select(0);
    assertTrue(dialog() instanceof DatePickerDialog);
    button(BUTTON_NEGATIVE);
    checkTask(0, 0, false, "没有期限");
    menu("交图", "设置期限", "删除待办");
    select(0);
    saveTime(date(Calendar.getInstance()), 0, 0);
    assertEquals("请选择以后的有效时间", ShadowToast.getTextOfLatestToast());
    assertEquals(0, writes);
    Calendar day = Calendar.getInstance();
    day.add(Calendar.DAY_OF_MONTH, 2);
    saveTime(date(day), 15, 5);
    day.set(Calendar.HOUR_OF_DAY, 15);
    day.set(Calendar.MINUTE, 5);
    day.set(Calendar.SECOND, 0);
    day.set(Calendar.MILLISECOND, 0);
    checkTask(1, day.getTimeInMillis(), false, "以后");
    menu("交图", "改期", "取消期限", "删除待办");
    select(0);
    DatePicker picker = ((DatePickerDialog) dialog()).getDatePicker();
    assertEquals(day.get(Calendar.YEAR), picker.getYear());
    assertEquals(day.get(Calendar.MONTH), picker.getMonth());
    assertEquals(day.get(Calendar.DAY_OF_MONTH), picker.getDayOfMonth());
    TimePicker clock = date(day);
    assertEquals(15, clock.getHour());
    assertEquals(5, clock.getMinute());
    button(BUTTON_NEGATIVE);
    checkTask(1, day.getTimeInMillis(), false, "以后");
    menu("交图", "改期", "取消期限", "删除待办");
    select(0);
    day.add(Calendar.DAY_OF_MONTH, 1);
    saveTime(date(day), 16, 5);
    day.set(Calendar.HOUR_OF_DAY, 16);
    checkTask(2, day.getTimeInMillis(), false, "以后");
    menu("交图", "改期", "取消期限", "删除待办");
    select(1);
    checkTask(3, 0, false, "没有期限");
  }

  private void showToday() {
    today = new TodayView(activity, false, this);
    activity.setContentView(today);
    TaskStore.Item item = new TaskStore.Item(1, 12, 7, now - 1000, now, false);
    assertTrue(store.add(item));
    candidates = Arrays.asList(
        TodayView.Row.message(1, 12, 7, "报价", "小林", 0, true, true, true, false, false),
        TodayView.Row.message(1, -13, 7, "校稿", "项目组", 0, true, false, false, false, true),
        TodayView.Row.task(new TaskListView.Row(item, "交图", "小林", 0, true), true));
    reloadToday(now);
  }

  private void reloadToday(long at) {
    noDialog();
    choices.close();
    Set<String> hidden = choices.hidden(1, at);
    List<TodayView.Row> rows = new ArrayList<>();
    for (TodayView.Row row : candidates) if (!hidden.contains(TodayChoices.target(row))) rows.add(row);
    today.submit(1, rows);
    layout(today);
  }

  @Test public void todayBodiesSelectTheRightMessageOrTask() {
    showToday();
    visible("等我回复");
    tap("报价 · 小林   查看原消息");
    assertSame(candidates.get(0), todayOpened);
    visible("提到我");
    tap("校稿 · 项目组   查看原消息");
    assertSame(candidates.get(1), todayOpened);
    visible("快到期");
    View body = visible("交图");
    while (!body.isClickable()) body = (View) body.getParent();
    assertTrue(body.getContentDescription().toString().endsWith("到期 · 查看原消息"));
    assertTrue(body.performClick());
    assertSame(candidates.get(2), todayOpened);
    assertEquals(0, writes);
  }

  @Test public void todayCancelDeferAndIgnoreSurviveReloadAndRespectTargetAndExpiry() {
    showToday();
    menu("报价", "稍后", "不用管");
    button(BUTTON_NEGATIVE);
    assertEquals(0, writes);
    reloadToday(now);
    visible("报价");
    menu("报价", "稍后", "不用管");
    select(0);
    assertEquals(1, writes);
    reloadToday(now);
    assertNull(find(today, "报价"));
    visible("交图");
    visible("校稿");
    menu("校稿", "稍后", "不用管");
    select(1);
    assertEquals(2, writes);
    reloadToday(now + 3_599_999);
    assertNull(find(today, "报价"));
    assertNull(find(today, "校稿"));
    visible("交图");
    reloadToday(now + 3_600_000);
    visible("报价");
    assertNull(find(today, "校稿"));
    menu("交图", "稍后", "不用管");
    select(1);
    assertEquals(3, writes);
    reloadToday(now + 30L * 86_400_000);
    visible("报价");
    assertNull(find(today, "校稿"));
    assertNull(find(today, "交图"));
    assertNull(todayOpened);
    assertTrue(choices.hidden(2, now).isEmpty());
    assertEquals("1/12/7", store.all().get(0).key());
    assertFalse(store.all().get(0).done);
  }
}
