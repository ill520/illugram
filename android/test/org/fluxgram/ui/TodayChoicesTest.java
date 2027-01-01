// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.fluxgram.ui.TodayView.Row;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class TodayChoicesTest {
  private final Context context = RuntimeEnvironment.getApplication();
  private final String database = "today-test-" + System.nanoTime() + ".db";
  private TodayChoices choices;

  @Before public void open() { choices = new TodayChoices(context, database); }
  @After public void close() { choices.close(); }

  private Row message(int id, boolean reply) {
    return Row.message(42, 15, id, "不可保存的正文", "不可保存的姓名", 2000,
        true, reply, reply, false, !reply);
  }

  private Row task(int id, long due) {
    TaskStore.Item item = new TaskStore.Item(42, 15, id, 500, due, false);
    return Row.task(new TaskListView.Row(item, "标题", "发送人", 2000, true), true);
  }

  @Test public void oneHourSurvivesRestartWithoutHidingOtherMessagesOrAccounts() {
    Row reply = message(71, true);
    assertTrue(choices.save(reply, false, 1000));
    close();
    open();
    String key = TodayChoices.target(message(71, false));
    assertEquals(Collections.singleton(key), choices.hidden(42, 3_600_999));
    assertTrue(choices.hidden(-42, 1001).isEmpty());
    assertTrue(choices.hidden(43, 1001).isEmpty());
    assertFalse(choices.hidden(42, 1001).contains(TodayChoices.target(message(72, true))));
    assertFalse(choices.hidden(42, 1001).contains(TodayChoices.target(task(71, 2000))));
    assertTrue(choices.hidden(42, 3_601_000).isEmpty());
  }

  @Test public void ignoreOnlyThisOccurrenceAndNeverStoreText() {
    assertTrue(choices.save(task(0, 2000), true, 1000));
    assertTrue(choices.save(message(71, false), true, 1000));
    close();
    open();
    assertTrue(choices.hidden(42, 9_000_000).contains(TodayChoices.target(task(0, 2000))));
    assertFalse(choices.hidden(42, 9_000_000).contains(TodayChoices.target(task(0, 3000))));
    try (Cursor c = choices.getReadableDatabase().rawQuery("SELECT * FROM choices", null)) {
      assertArrayEquals(new String[]{"owner", "target", "until_ms"}, c.getColumnNames());
      assertEquals(2, c.getCount());
      while (c.moveToNext()) {
        assertTrue(c.getString(1).matches("15/(71|0/500/2000)"));
        assertEquals(Long.MAX_VALUE, c.getLong(2));
      }
    }
  }

  @Test public void failedWriteDoesNotOverridePriorChoice() {
    Row row = message(71, true);
    assertTrue(choices.save(row, false, 1000));
    SQLiteDatabase db = choices.getWritableDatabase();
    db.execSQL("CREATE TRIGGER no_space BEFORE INSERT ON choices BEGIN SELECT RAISE(ABORT,'full'); END");
    assertFalse(choices.save(row, true, 1300));
    assertTrue(choices.hidden(42, 1500).contains(TodayChoices.target(row)));
    assertTrue(choices.hidden(42, 3_601_000).isEmpty());
    db.execSQL("DROP TRIGGER no_space");
    assertTrue(choices.save(row, true, 1400));
    assertFalse(choices.hidden(42, 3_601_000).isEmpty());
  }

  @Test public void failedReplacementAlsoRollsBackExpiryCleanup() {
    Row original = message(71, true);
    assertTrue(choices.save(original, false, 1000));
    choices.getWritableDatabase().execSQL(
        "CREATE TRIGGER full BEFORE INSERT ON choices BEGIN SELECT RAISE(ABORT,'full'); END");
    assertFalse(choices.save(message(72, true), true, 3_601_000));
    // 同一事务写入失败时，早先记录也必须可按原时间点读回。
    try (TodayChoices reader = new TodayChoices(context, database)) {
      assertEquals(Collections.singleton(TodayChoices.target(original)), reader.hidden(42, 1001));
    }
  }

  @Test public void independentHelpersReadAndWriteFromSeparateQueues() throws Exception {
    ExecutorService queues = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      Future<?> writer = queues.submit(() -> {
        start.await();
        for (int i = 1; i <= 20; ++i) {
          try (TodayChoices other = new TodayChoices(context, database)) {
            assertTrue(other.save(message(i, true), true, 1000));
          }
        }
        return null;
      });
      Future<?> reader = queues.submit(() -> {
        start.await();
        int previous = 0;
        for (int i = 1; i <= 20; ++i) {
          try (TodayChoices other = new TodayChoices(context, database)) {
            int count = other.hidden(42, 1001).size();
            assertTrue(count >= previous);
            previous = count;
          }
        }
        return null;
      });
      start.countDown();
      writer.get(30, TimeUnit.SECONDS);
      reader.get(30, TimeUnit.SECONDS);
      assertEquals(20, choices.hidden(42, 1001).size());
    } finally {
      queues.shutdownNow();
    }
  }
}
