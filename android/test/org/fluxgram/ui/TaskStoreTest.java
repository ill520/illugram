// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import java.util.Collections;
import org.fluxgram.core.BatchMarks;
import org.fluxgram.core.Desk;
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
public class TaskStoreTest {
  private final TaskStore.Item task = new TaskStore.Item(101, 7, 11, 230, 900, false);
  private Context context;
  private SharedPreferences old;
  private TaskStore.Database helper;
  private TaskStore store;
  private String database;

  private void reopen() {
    if (helper != null) helper.close();
    helper = new TaskStore.Database(context, database);
    store = new TaskStore(helper, old);
  }

  @Before public void prepare() {
    context = RuntimeEnvironment.getApplication();
    database = "test-tasks-" + System.nanoTime() + ".db";
    old = context.getSharedPreferences(database, Context.MODE_PRIVATE);
    reopen();
  }

  @After public void close() { helper.close(); }

  @Test public void malformedLegacyKeysSurviveWithoutBlockingOtherTasks() {
    String[] malformed = {"m:", "m:1", "m:5/null", "m:0/2", "m:01/2", "m:5/-0",
        "m:1/7/9", "m:9223372036854775808/1", "m:1/-9223372036854775809"};
    SharedPreferences.Editor edits = old.edit().putBoolean("m:101/7", true)
        .putBoolean("m:-101/-7", true).putString("m:102/2", "true");
    for (String key : malformed) edits.putBoolean(key, true);
    assertTrue(edits.commit());
    assertEquals(2, store.all().size());
    assertTrue(store.legacyMarked("101/7"));
    assertTrue(store.legacyMarked("-101/-7"));
    assertTrue(store.add(task));
    reopen();
    assertEquals(3, store.all().size());
    for (String key : malformed) assertTrue(key, old.getBoolean(key, false));
    assertEquals("true", old.getString("m:102/2", null));
    assertEquals(2, android.database.DatabaseUtils.queryNumEntries(
        helper.getReadableDatabase(), "imported"));
  }

  @Test public void legacyMarkIsNeverAttachedToLatestMessage() {
    assertTrue(old.edit().putBoolean("m:101/7", true).putBoolean("m:101/8", false)
        .putInt("p:101/7", 1).commit());
    TaskStore.Item chat = store.all().get(0);
    assertEquals("101/7/0", chat.key());
    assertEquals(0, chat.created);
    assertTrue(store.add(task));
    assertTrue(store.due(chat, 123));
    assertFalse(store.remove(chat));
    reopen();
    assertEquals(2, store.all().size());
    assertTrue(store.legacyMark("101/7", false));
    assertFalse(store.legacyMarked("101/7"));
    assertTrue(store.remove(store.all().get(1)));
    reopen();
    assertEquals(1, store.all().size());
    assertEquals(11, store.all().get(0).message);
    assertTrue(old.getBoolean("m:101/7", false));
    assertEquals(1, old.getInt("p:101/7", 0));
  }

  @Test public void migratedChatKeepsFutureDeadlineAcrossBatchUndoAndReopen() {
    assertTrue(old.edit().putBoolean("m:101/7", true).commit());
    long due = System.currentTimeMillis() + 3_600_000L;
    assertTrue(store.due(store.all().get(0), due));
    Desk desk = new Desk(new Prefs(old, 0, store));
    Desk.Chat chat = new Desk.Chat(101, 0, 7, 11, "A", "B", "", 0, 0, false, false, 4, true);
    desk.replace(Collections.singletonList(chat));
    BatchMarks marks = new BatchMarks(desk);
    assertTrue(marks.toggle(chat));
    assertEquals(1, marks.apply(false).changed);
    assertFalse(desk.marked(chat));
    assertEquals(1, marks.undo().changed);
    reopen();
    TaskStore.Item restored = store.all().get(0);
    assertEquals("101/7/0", restored.key());
    assertFalse(restored.done);
    assertFalse(restored.notified);
    assertEquals(due, restored.due);
  }

  @Test public void singleLegacyRestoreKeepsOnlyFutureDeadlines() {
    assertTrue(store.legacyMark("101/7", true));
    long due = System.currentTimeMillis() + 3_600_000L;
    assertTrue(store.due(store.all().get(0), due));
    assertTrue(store.legacyMark("101/7", false));
    reopen();
    assertTrue(store.legacyMark("101/7", true));
    assertEquals(due, store.all().get(0).due);
    assertTrue(store.due(store.all().get(0), 1));
    assertTrue(store.legacyMark("101/7", false));
    assertTrue(store.legacyMark("101/7", true));
    assertEquals(0, store.all().get(0).due);
    assertFalse(store.all().get(0).done);
  }

  @Test public void failedChatReadIsNotAnUnmarkedChatAndCanRetry() {
    assertTrue(old.edit().putBoolean("m:101/7", true).commit());
    Prefs prefs = new Prefs(old, 0, store);
    assertTrue(prefs.marked("101/7"));
    SQLiteDatabase db = helper.getWritableDatabase();
    db.execSQL("ALTER TABLE tasks RENAME TO unavailable");
    try {
      prefs.marked("101/7");
      fail("读取失败不能被当成未标记");
    } catch (IllegalStateException failure) {
      assertTrue(failure.getCause() instanceof SQLiteException);
    }
    db.execSQL("ALTER TABLE unavailable RENAME TO tasks");
    assertTrue(prefs.marked("101/7"));
    assertFalse(prefs.marked("102/7"));
    assertEquals(1, store.all().size());
  }

  @Test public void missingImportReceiptDoesNotResurrectDeletedChat() {
    assertTrue(old.edit().putBoolean("m:101/7", true).commit());
    SQLiteDatabase db = helper.getWritableDatabase();
    db.execSQL("CREATE TRIGGER skip_marker BEFORE INSERT ON imported BEGIN SELECT RAISE(IGNORE); END");
    try {
      store.all();
      fail("迁移未写入凭据时必须回滚");
    } catch (IllegalStateException failure) {
      assertNotNull(failure.getCause());
    }
    assertTrue(old.getBoolean("m:101/7", false));
    assertEquals(0, android.database.DatabaseUtils.queryNumEntries(db, "tasks"));
    db.execSQL("DROP TRIGGER skip_marker");
    assertTrue(store.remove(store.all().get(0)));
    reopen();
    assertTrue(store.all().isEmpty());
    assertTrue(old.getBoolean("m:101/7", false));
  }

  @Test public void importFailureRollsBackThenRetriesOnce() {
    assertTrue(old.edit().putBoolean("m:-101/-7", true).commit());
    SQLiteDatabase db = helper.getWritableDatabase();
    db.execSQL("CREATE TRIGGER fail_marker BEFORE INSERT ON imported BEGIN SELECT RAISE(ABORT,'full'); END");
    try { store.all(); fail("必须提示迁移失败"); } catch (IllegalStateException expected) {
      assertNotNull(expected.getCause());
    }
    assertTrue(old.getBoolean("m:-101/-7", false));
    assertEquals(0, android.database.DatabaseUtils.queryNumEntries(db, "tasks"));
    db.execSQL("DROP TRIGGER fail_marker");
    reopen();
    assertEquals(1, store.all().size());
    assertEquals("-101/-7/0", store.all().get(0).key());
    assertFalse(store.legacyMarked("101/-7"));
  }

  @Test public void failWritesThenReopenFromDiskAndRetry() {
    assertTrue(store.add(task));
    SQLiteDatabase db = helper.getWritableDatabase();
    db.execSQL("PRAGMA query_only=ON");
    assertFalse(store.toggle(task));
    assertFalse(store.due(task, 1200));
    assertFalse(store.notified(task));
    assertFalse(store.remove(task));
    assertFalse(store.add(new TaskStore.Item(101, 7, 12, 240, 0, false)));
    db.execSQL("PRAGMA query_only=OFF");
    reopen();
    assertEquals(1, store.all().size());
    TaskStore.Item saved = store.all().get(0);
    assertFalse(saved.done);
    assertFalse(saved.notified);
    assertEquals(900, saved.due);
    assertTrue(store.toggle(saved));
    reopen();
    assertTrue(store.all().get(0).done);
  }

  @Test public void duplicateAndDelayedActionsCannotOverwriteNewDeadline() {
    assertTrue(store.add(task));
    assertTrue(store.add(task));
    assertTrue(store.add(new TaskStore.Item(-101, 7, 11, 230, 0, false)));
    assertTrue(store.add(new TaskStore.Item(101, 7, 12, 240, 0, false)));
    assertEquals(3, store.all().size());
    assertTrue(store.notified(task));
    assertTrue(store.currentReminder(task));
    assertFalse(store.notified(task));
    assertTrue(store.due(task, 2000));
    assertFalse(store.currentReminder(task));
    assertFalse(store.notified(task));
    assertFalse(store.toggle(task));
    reopen();
    assertEquals(2000, store.all().get(0).due);
    assertFalse(store.all().get(0).notified);
  }
}
