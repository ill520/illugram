// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.fluxgram.ui.TodayView.Group;
import org.fluxgram.ui.TodayView.Row;
import org.junit.After;
import org.junit.Test;
import org.junit.experimental.runners.Enclosed;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(Enclosed.class)
public final class TodayViewTest {
  private static Row task(int message, long due, boolean done, boolean allowed) {
    TaskStore.Item item = new TaskStore.Item(1, 12, message, 0, due, done);
    return Row.task(new TaskListView.Row(item, "核对", "工作组", 0, true), allowed);
  }

  /** 纯 Java，可单独运行 TodayViewTest$Rules，无需启动 Android。 */
  public static final class Rules {
    private final long now = System.currentTimeMillis();
    private final TimeZone zone = TimeZone.getDefault();

    @Test public void repliesNeedLastIncomingPrivateMessageAndMentionsMustBeUnread() {
      assertEquals(Group.REPLY, TodayRules.message(true, true, false, false));
      assertEquals(Group.REPLY, TodayRules.message(true, true, false, true));
      assertEquals(Group.MENTION, TodayRules.message(false, false, false, true));
      assertNull(TodayRules.message(true, false, false, false));
      assertNull(TodayRules.message(true, true, true, false));
      assertNull(TodayRules.message(false, true, false, false));
      assertNull(TodayRules.message(false, false, true, true));
    }

    @Test public void sameMessageAppearsOnceAndDueTaskKeepsItsOwnAction() {
      Row reply = Row.message(1, 12, 8, "图", "甲", now, true, true, true, false, true);
      Row duplicate = Row.message(1, 12, 8, "图", "甲", now, true, false, false, false, true);
      Row mention = Row.message(1, -13, 8, "表", "乙", now, true, false, false, false, true);
      Row due = task(8, now, false, true);
      List<Row> input = Arrays.asList(duplicate, mention, reply, duplicate, due, due);
      assertEquals(Arrays.asList(reply, due, mention), TodayRules.select(1, input, now, zone));
    }

    @Test public void noPermissionUnknownAccountOrInvalidMessageNeverProducesARow() {
      Row denied = Row.message(1, 8, 1, "不显示", "甲", now, false, true, true, false, true);
      Row other = Row.message(2, 8, 1, "另一个账号", "乙", now, true, true, true, false, false);
      Row noId = Row.message(1, 8, 0, "无定位", "丙", now, true, true, true, false, false);
      assertTrue(denied.title.isEmpty() && denied.sender.isEmpty());
      List<Row> input = Arrays.asList(denied, other, noId, task(1, now, false, false));
      assertTrue(TodayRules.select(1, input, now, zone).isEmpty());
      assertTrue(TodayRules.select(0, input, now, zone).isEmpty());
      assertEquals(Collections.singletonList(other), TodayRules.select(2, input, now, zone));
    }

    @Test public void includeOverdueAndTodayExcludeCompletedUndatedAndTomorrow() {
      Calendar next = Calendar.getInstance(zone);
      next.setTimeInMillis(now);
      next.add(Calendar.DAY_OF_MONTH, 1);
      next.set(Calendar.HOUR_OF_DAY, 0);
      next.set(Calendar.MINUTE, 0);
      next.set(Calendar.SECOND, 0);
      next.set(Calendar.MILLISECOND, 0);
      long tomorrow = next.getTimeInMillis();
      Row overdue = task(0, now - 86400000L, false, true);
      Row tonight = task(7, tomorrow - 1, false, true);
      List<Row> input = Arrays.asList(task(2, 0, false, true), tonight, task(3, now, true, true),
          task(4, tomorrow, false, true), overdue);
      assertEquals(Arrays.asList(overdue, tonight), TodayRules.select(1, input, now, zone));
      assertEquals(0, overdue.sentAtMillis);
    }

    @Test public void nextLocalMidnightUsesTheActualLengthOfTheDay() {
      TimeZone ny = TimeZone.getTimeZone("America/New_York");
      Calendar start = Calendar.getInstance(ny);
      start.clear();
      start.set(Calendar.getInstance().get(Calendar.YEAR) + 1, Calendar.MARCH, 1);
      while (start.get(Calendar.DAY_OF_WEEK) != Calendar.SUNDAY) start.add(Calendar.DAY_OF_MONTH, 1);
      start.add(Calendar.DAY_OF_MONTH, 7);
      long morning = start.getTimeInMillis();
      long end = morning + 23L * 3600000;
      assertEquals(end, TodayRules.midnight(morning, ny, 1));
      Row close = task(1, end - 1, false, true);
      List<Row> rows = Arrays.asList(close, task(2, end, false, true));
      assertEquals(Collections.singletonList(close), TodayRules.select(1, rows, morning, ny));
      assertTrue(TodayRules.select(1, rows, morning, TimeZone.getTimeZone("Asia/Shanghai")).isEmpty());
    }

    @Test public void midnightAfterFallBackIncludesTheExtraHour() {
      TimeZone zone = TimeZone.getTimeZone("America/New_York");
      Calendar start = Calendar.getInstance(zone);
      start.clear();
      start.set(2024, Calendar.NOVEMBER, 3);
      long now = start.getTimeInMillis(), end = now + TimeUnit.HOURS.toMillis(25);
      assertEquals(end, TodayRules.midnight(now, zone, 1));
      Row last = task(20, end - 1, false, true);
      assertEquals(Collections.singletonList(last),
          TodayRules.select(1, Arrays.asList(last, task(21, end, false, true)), now, zone));
    }
  }

  @RunWith(RobolectricTestRunner.class)
  @Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @LooperMode(LooperMode.Mode.PAUSED)
  public static final class Screen implements TodayView.Actions {
    private ActivityController<Activity> controller;
    private TodayView view;
    private TimeZone originalZone;
    private long wallOffset;
    private int reads;
    private final Runnable reload = new Runnable() {
      @Override public void run() {
        reads++;
        view.watchClock(this, true);
      }
    };
    private Row opened, deferred, dismissed;
    public void open(Row row) { opened = row; }
    public void later(Row row) { deferred = row; }
    public void ignore(Row row) { dismissed = row; }

    private void mount(List<Row> rows, boolean dark) {
      close();
      controller = Robolectric.buildActivity(Activity.class).setup();
      view = new TodayView(controller.get(), dark, this);
      controller.get().setContentView(view);
      view.submit(1, rows);
      ShadowLooper.idleMainLooper();
      view.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
      view.layout(0, 0, 360, 800);
    }

    @After public void close() {
      try {
        if (controller != null) controller.close();
      } finally {
        controller = null;
        if (originalZone != null) TimeZone.setDefault(originalZone);
        originalZone = null;
      }
    }

    private void mountClock() {
      originalZone = TimeZone.getDefault();
      TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
      controller = Robolectric.buildActivity(Activity.class).setup();
      view = new TodayView(controller.get(), false, this, () -> wallOffset + SystemClock.uptimeMillis());
      controller.get().setContentView(view);
      ShadowLooper.idleMainLooper();
      assertTrue(view.isShown());
    }

    private void wall(long millis) {
      wallOffset = millis - SystemClock.uptimeMillis();
    }

    private void broadcast(String action) {
      controller.get().sendBroadcast(new Intent(action));
      ShadowLooper.idleMainLooper();
    }

    @Test public void midnightReloadsVisibleRowsBeforeTheNextMinute() {
      mountClock();
      long midnight = 10 * TimeUnit.DAYS.toMillis(1);
      wall(midnight - 500);
      Row due = task(12, midnight, false, true);
      List<Row> rows = Arrays.asList(due, task(13, midnight + TimeUnit.DAYS.toMillis(1), false, true));
      view.submit(1, rows);
      assertNull(view.findTarget(TodayChoices.target(due)));
      ShadowLooper.idleMainLooper();
      org.robolectric.shadows.ShadowChoreographer.setPaused(true);
      wall(midnight - 500);
      long started = SystemClock.uptimeMillis();
      view.watchClock(() -> { reads++; view.submit(1, rows); }, false);
      ShadowLooper.idleMainLooper(499, TimeUnit.MILLISECONDS);
      assertEquals(499, SystemClock.uptimeMillis() - started);
      assertEquals(0, reads);
      ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS);
      assertEquals(1, reads);
      assertSame(due, view.findTarget(TodayChoices.target(due)));
      assertNull(view.findTarget(TodayChoices.target(rows.get(1))));
    }

    @Test public void loadingKeepsMidnightAndSuccessfulReloadKeepsOnlyOneMinuteTimer() {
      mountClock();
      wall(TimeUnit.DAYS.toMillis(10) - 70_000);
      view.watchClock(reload, false);
      view.watchClock(reload, true);
      view.watchClock(reload, true);
      ShadowLooper.idleMainLooper(69_999, TimeUnit.MILLISECONDS);
      assertEquals(0, reads);
      ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS);
      assertEquals(1, reads);
      view.watchClock(reload, false);
      view.watchClock(reload, false);
      ShadowLooper.idleMainLooper(59_999, TimeUnit.MILLISECONDS);
      assertEquals(1, reads);
      ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS);
      assertEquals(2, reads);
      ShadowLooper.idleMainLooper(60_001, TimeUnit.MILLISECONDS);
      assertEquals(2, reads);
    }

    @Test public void systemClockAndZoneChangesRecomputeMidnightDuringLoading() {
      mountClock();
      wall(TimeUnit.DAYS.toMillis(10) - 500);
      view.watchClock(reload, true);
      wall(TimeUnit.DAYS.toMillis(10) - TimeUnit.HOURS.toMillis(1) - 1000);
      broadcast(Intent.ACTION_TIME_CHANGED);
      assertEquals(1, reads);
      ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS);
      assertEquals(1, reads);
      TimeZone.setDefault(TimeZone.getTimeZone("GMT+01:00"));
      broadcast(Intent.ACTION_TIMEZONE_CHANGED);
      assertEquals(2, reads);
      ShadowLooper.idleMainLooper(499, TimeUnit.MILLISECONDS);
      assertEquals(2, reads);
      ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS);
      assertEquals(3, reads);
    }

    @Test public void hiddenStoppedSwitchedAndDetachedViewsCancelTimersAndReceivers() {
      mountClock();
      wall(TimeUnit.DAYS.toMillis(10) - 300);
      view.submit(1, Collections.emptyList());
      view.watchClock(reload, false);
      view.setVisibility(View.GONE);
      broadcast(Intent.ACTION_TIME_CHANGED);
      ShadowLooper.idleMainLooper(1000, TimeUnit.MILLISECONDS);
      assertEquals(0, reads);
      view.setVisibility(View.VISIBLE);
      ShadowLooper.idleMainLooper();
      assertEquals(1, reads);
      view.stopClock();
      view.stopClock();
      broadcast(Intent.ACTION_TIMEZONE_CHANGED);
      assertEquals(1, reads);
      view.watchClock(reload, false);
      view.submit(2, Collections.emptyList());
      broadcast(Intent.ACTION_TIME_CHANGED);
      ShadowLooper.idleMainLooper(60_001, TimeUnit.MILLISECONDS);
      assertEquals(1, reads);
      view.watchClock(reload, false);
      controller.get().setContentView(new FrameLayout(controller.get()));
      assertFalse(view.isAttachedToWindow());
      broadcast(Intent.ACTION_TIME_CHANGED);
      ShadowLooper.idleMainLooper(60_001, TimeUnit.MILLISECONDS);
      assertEquals(1, reads);
    }

    private static View find(View v, String text) {
      if (v.getVisibility() != View.VISIBLE) return null;
      if (text.equals(v.getContentDescription()) ||
          v instanceof TextView && text.contentEquals(((TextView) v).getText())) return v;
      if (v instanceof ViewGroup) {
        ViewGroup group = (ViewGroup) v;
        for (int i = 0; i < group.getChildCount(); i++) {
          View found = find(group.getChildAt(i), text);
          if (found != null) return found;
        }
      }
      return null;
    }

    private View get(String text) {
      View v = find(view, text);
      assertNotNull(text, v);
      return v;
    }

    private static void choose(int index, String text) {
      ShadowLooper.idleMainLooper();
      ListView options = ShadowAlertDialog.getLatestAlertDialog().getListView();
      assertEquals(text, options.getItemAtPosition(index));
      assertTrue(options.performItemClick(options.getChildAt(index), index, options.getItemIdAtPosition(index)));
      ShadowLooper.idleMainLooper();
    }

    @Test public void todayMenuFollowsWindowSecurity() {
      int flag = android.view.WindowManager.LayoutParams.FLAG_SECURE;
      Row row = Row.message(1, 7, 4, "确认报价", "小林", 0, true, true, true, false, false);
      mount(Collections.singletonList(row), true);
      for (boolean secure : new boolean[]{false, true}) {
        if (secure) controller.get().getWindow().addFlags(flag);
        get("更多操作 · 确认报价").performClick();
        ShadowLooper.idleMainLooper();
        AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
        assertTrue(menu.isShowing());
        assertEquals(secure, (menu.getWindow().getAttributes().flags & flag) != 0);
        menu.dismiss();
        ShadowLooper.idleMainLooper();
      }
    }

    @Test public void rowOpensExactMessageAndMenuActionsStaySeparate() {
      Row row = Row.message(1, 7, 4, "确认报价", "小林", 0, true, true, true, false, false);
      mount(Collections.singletonList(row), false);
      assertTrue(get("确认报价 · 小林   查看原消息").performClick());
      assertSame(row, opened);
      View more = get("更多操作 · 确认报价");
      assertTrue(more.getWidth() >= 48 && more.getHeight() >= 48);
      more.performClick();
      choose(0, "稍后");
      assertSame(row, deferred);
      assertNull(dismissed);
      more.performClick();
      choose(1, "不用管");
      assertSame(row, dismissed);
    }

    @Test public void accountChangeClosesMenuAndInvalidatesPreviousTargets() {
      Row row = Row.message(1, -4, 8, "海报", "设计组", 0, true, false, false, false, true);
      mount(Collections.singletonList(row), true);
      View body = get("海报 · 设计组   查看原消息");
      get("更多操作 · 海报").performClick();
      ShadowLooper.idleMainLooper();
      AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
      assertTrue(menu.isShowing());
      ListView old = menu.getListView();
      view.submit(2, Collections.singletonList(row));
      body.performClick();
      old.performItemClick(old.getChildAt(1), 1, 1);
      ShadowLooper.idleMainLooper();
      assertFalse(menu.isShowing());
      assertNull(opened);
      assertNull(dismissed);
      assertNull(find(view, row.title));
      assertNotNull(get("今天没有要处理的"));
    }

    @Test public void emptyAndUnavailableShowOnlyTheEmptyMessage() {
      TaskStore.Item item = new TaskStore.Item(1, 4, 7, 1, System.currentTimeMillis(), false);
      Row missing = Row.task(new TaskListView.Row(item, "旧内容", "旧姓名", 1, false), true);
      mount(Collections.singletonList(missing), false);
      assertNotNull(get("今天没有要处理的"));
      assertNull(find(view, "旧内容"));
      for (String heading : new String[]{"等我回复", "快到期", "提到我"}) assertNull(find(view, heading));
      view.submit(1, Collections.emptyList());
      assertNotNull(get("今天没有要处理的"));
    }

    private static long time(int hour, int minute) {
      Calendar t = Calendar.getInstance();
      t.set(Calendar.HOUR_OF_DAY, hour);
      t.set(Calendar.MINUTE, minute);
      return t.getTimeInMillis();
    }

    private void previews(boolean zh) throws IOException {
      assertEquals(zh, UiText.locale().getLanguage().equals("zh"));
      List<Row> rows = Arrays.asList(
          Row.message(1, 11, 74, zh ? "新版报价发我一份？" : "Send the quote?", zh ? "小林" : "Lin",
              time(9, 36), true, true, true, false, false),
          Row.task(new TaskListView.Row(new TaskStore.Item(1, 10, 63, time(9, 15), time(11, 0), false),
              zh ? "11:00 前交展位图" : "Plan by 11:00", zh ? "周远" : "Zhou", time(9, 15), true), true),
          Row.message(1, -13, 92, zh ? "沈禾等你定打样颜色" : "Pick a color", zh ? "项目群" : "Project",
              time(9, 39), true, false, false, false, true));
      float initial = RuntimeEnvironment.getFontScale();
      try {
        for (boolean large : new boolean[]{false, true}) {
          float scale = large ? 1.45f : 1f;
          RuntimeEnvironment.setFontScale(scale);
          for (boolean dark : new boolean[]{false, true}) {
            mount(rows, dark);
            assertEquals(360, view.getWidth());
            assertEquals(scale, view.getResources().getConfiguration().fontScale, .01f);
            assertNotNull(get(zh ? "等我回复" : "Awaiting my reply"));
            assertNotNull(get(zh ? "快到期" : "Due soon"));
            assertNotNull(get(zh ? "提到我" : "Mentions"));
            for (Row row : rows) {
              TextView label = (TextView) get(row.title);
              assertEquals(1, label.getLineCount());
              assertEquals(row.title, 0, label.getLayout().getEllipsisCount(0));
              assertTrue(label.getHeight() >= label.getLayout().getHeight());
            }
            String dir = System.getenv("ILL_ART");
            if (dir == null || dir.isEmpty()) continue;
            File folder = new File(dir);
            assertTrue(folder.isDirectory() || folder.mkdirs());
            String name = "B5-" + (zh ? "zh" : "en") + (dark ? "-dark" : "-light")
                + (large ? "-360-large" : "-360") + "-synthetic.png";
            Bitmap bitmap = Bitmap.createBitmap(360, 800, Bitmap.Config.ARGB_8888);
            try (FileOutputStream out = new FileOutputStream(new File(folder, name))) {
              Canvas canvas = new Canvas(bitmap);
              view.draw(canvas);
              Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
              mark.setTextSize(13);
              mark.setColor(dark ? 0xffa5bacd : 0xff63778b);
              canvas.drawText(zh ? "合成测试 · 今天" : "Synthetic test · Today", 18, 776, mark);
              assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
            } finally {
              bitmap.recycle();
            }
          }
        }
      } finally {
        RuntimeEnvironment.setFontScale(initial);
      }
    }

    @Test public void chinesePreviews() throws IOException { previews(true); }
    @Test @Config(qualifiers = "en-rUS-w360dp-h800dp-mdpi")
    public void englishPreviews() throws IOException { previews(false); }
  }
}
