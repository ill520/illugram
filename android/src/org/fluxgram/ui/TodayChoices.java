// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.HashSet;
import java.util.Set;

/** 「今天」的本机选择。只记位置和有效期，读写都在后台执行。 */
public final class TodayChoices extends SQLiteOpenHelper {
  // 消息队列和待办队列各自开库，实例锁无法协调这两个连接。
  private static final Object LOCK = new Object();

  public TodayChoices(Context context) {
    this(context, "illgram-today.db");
  }

  TodayChoices(Context context, String database) {
    super(context.getApplicationContext(), database, null, 1);
  }

  @Override public void onCreate(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE choices (owner INTEGER NOT NULL, target TEXT NOT NULL, "
        + "until_ms INTEGER NOT NULL, PRIMARY KEY(owner, target))");
  }

  @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
    throw new IllegalStateException("unsupported today choices version");
  }

  public static String messageTarget(long dialog, int message) {
    return dialog + "/" + message;
  }

  public static String target(TodayView.Row row) {
    // 同一条私聊若同时也是提及，应一起隐藏。独立待办改期或重建后重新显示。
    return row.item == null ? messageTarget(row.dialog, row.message) : taskTarget(row.item);
  }

  public static String taskTarget(TaskStore.Item item) {
    return messageTarget(item.dialog, item.message) + "/" + item.created + "/" + item.due;
  }

  public Set<String> hidden(long owner, long now) {
    Set<String> targets = new HashSet<>();
    synchronized (LOCK) {
      try (Cursor c = getReadableDatabase().query("choices", new String[] {"target"},
          "owner=? AND until_ms>?", new String[] {Long.toString(owner), Long.toString(now)},
          null, null, null)) {
        while (c.moveToNext()) targets.add(c.getString(0));
      }
    }
    return targets;
  }

  public boolean save(TodayView.Row row, boolean ignore, long now) {
    if (row == null || row.group == null || row.owner == 0 || row.dialog == 0
        || (row.item == null && row.message <= 0)) return false;
    ContentValues values = new ContentValues();
    values.put("owner", row.owner);
    values.put("target", target(row));
    values.put("until_ms", ignore ? Long.MAX_VALUE : now + 3_600_000L);
    try {
      synchronized (LOCK) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
          db.delete("choices", "owner=? AND until_ms<=?",
              new String[] {Long.toString(row.owner), Long.toString(now)});
          db.replaceOrThrow("choices", null, values);
          db.setTransactionSuccessful();
        } finally {
          db.endTransaction();
        }
      }
      return true;
    } catch (RuntimeException failure) {
      return false;
    }
  }

  @Override public void close() {
    synchronized (LOCK) {
      super.close();
    }
  }
}
