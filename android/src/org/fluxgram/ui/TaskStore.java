// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 只保存位置、时间和状态。原文和姓名每次都从当前账号重新解析。 */
public final class TaskStore {
  /** 读取失败不能当作未标记，否则工作台会根据错误状态切换待办。 */
  public static final class ReadFailure extends IllegalStateException {
    ReadFailure(RuntimeException cause) { super("task storage unavailable", cause); }
  }

  public static final class Item {
    public final long owner, dialog, created, due;
    public final int message;
    public final boolean done, notified;

    /** message 为 0 时仅定位聊天，绝不能拿最新一条补齐。 */
    public Item(long owner, long dialog, int message, long created, long due, boolean done) {
      this(owner, dialog, message, created, due, done, false);
    }

    private Item(long owner, long dialog, int message, long created, long due, boolean done,
        boolean notified) {
      if (owner == 0 || dialog == 0 || message < 0 || due < 0 || created < 0)
        throw new IllegalArgumentException("invalid task reference");
      this.owner = owner;
      this.dialog = dialog;
      this.message = message;
      this.created = created;
      this.due = due;
      this.done = done;
      this.notified = notified;
    }

    public String key() { return owner + "/" + dialog + "/" + message; }

    private ContentValues values() {
      ContentValues v = new ContentValues();
      v.put("owner", owner);
      v.put("dialog", dialog);
      v.put("message", message);
      v.put("created", created);
      v.put("due", due);
      v.put("done", done ? 1 : 0);
      v.put("notified", notified ? 1 : 0);
      return v;
    }
  }

  private static final String ID = "owner=? AND dialog=? AND message=?";
  private static final String MATCH = ID + " AND created=? AND due=? AND done=?";
  private static final String[] FIELDS = {"owner","dialog","message","created","due","done","notified"};
  private static final Object LOCK = new Object();
  private static Database shared;
  private final Database database;
  private final SharedPreferences old;

  static final class Database extends SQLiteOpenHelper {
    boolean imported;
    Database(Context context, String name) { super(context, name, null, 1); }
    @Override public void onCreate(SQLiteDatabase db) {
      db.execSQL("CREATE TABLE tasks (owner INTEGER NOT NULL,dialog INTEGER NOT NULL,"
          + "message INTEGER NOT NULL,created INTEGER NOT NULL,due INTEGER NOT NULL,"
          + "done INTEGER NOT NULL,notified INTEGER NOT NULL,PRIMARY KEY(owner,dialog,message))");
      db.execSQL("CREATE TABLE imported (source TEXT PRIMARY KEY NOT NULL)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
      throw new IllegalStateException("unsupported task version");
    }
  }

  public TaskStore(Context context) {
    Context app = context.getApplicationContext();
    synchronized (LOCK) {
      if (shared == null) shared = new Database(app, "illgram-tasks.db");
      database = shared;
    }
    old = app.getSharedPreferences("fluxgram-v1", Context.MODE_PRIVATE);
  }

  TaskStore(Database database, SharedPreferences old) {
    this.database = database;
    this.old = old;
  }

  private static Item legacy(String key) {
    if (!key.matches("-?[1-9][0-9]*/-?[1-9][0-9]*"))
      throw new IllegalArgumentException("invalid chat key");
    int slash = key.indexOf('/');
    return new Item(Long.parseLong(key.substring(0, slash)),
        Long.parseLong(key.substring(slash + 1)), 0, 0, 0, false);
  }

  private static String[] id(Item i) {
    return new String[] {Long.toString(i.owner), Long.toString(i.dialog), Integer.toString(i.message)};
  }

  private static String[] match(Item i) {
    String[] keys = id(i);
    return new String[] {keys[0], keys[1], keys[2], Long.toString(i.created),
        Long.toString(i.due), i.done ? "1" : "0"};
  }

  private static Item read(Cursor c) {
    return new Item(c.getLong(0), c.getLong(1), c.getInt(2), c.getLong(3),
        c.getLong(4), c.getInt(5) != 0, c.getInt(6) != 0);
  }

  private static Item find(SQLiteDatabase db, Item target) {
    try (Cursor c = db.query("tasks", FIELDS, ID, id(target), null, null, null)) {
      return c.moveToFirst() ? read(c) : null;
    }
  }

  private static boolean imported(SQLiteDatabase db, String key) {
    try (Cursor c = db.rawQuery("SELECT 1 FROM imported WHERE source=?", new String[] {key})) {
      return c.moveToFirst();
    }
  }

  /** 原键始终保留，导入凭据与目标行同事务写入。删除已迁移项也不会复活。 */
  private SQLiteDatabase open() {
    SQLiteDatabase db = database.getWritableDatabase();
    if (database.imported) return db;
    for (Map.Entry<String, ?> e : old.getAll().entrySet()) {
      String key = e.getKey();
      if (key == null || !key.startsWith("m:") || !Boolean.TRUE.equals(e.getValue())) continue;
      Item item;
      try {
        item = legacy(key.substring(2));
      } catch (IllegalArgumentException malformed) {
        // 格式或数值范围不合法。保留原值，不为它写入迁移记录。
        continue;
      }
      if (imported(db, key)) continue;
      db.beginTransaction();
      try {
        if (find(db, item) == null) db.insertOrThrow("tasks", null, item.values());
        if (find(db, item) == null) throw new IllegalStateException("task import failed");
        db.execSQL("INSERT INTO imported(source) VALUES (?)", new Object[] {key});
        if (!imported(db, key)) throw new IllegalStateException("task import receipt missing");
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
      if (find(db, item) == null) throw new IllegalStateException("task read-back failed");
    }
    database.imported = true;
    return db;
  }

  public List<Item> all() {
    synchronized (LOCK) {
      List<Item> result = new ArrayList<>();
      try (Cursor c = open().query("tasks", FIELDS, null, null, null, null,
          "done, due=0, due, created DESC, owner, dialog, message")) {
        while (c.moveToNext()) result.add(read(c));
        return result;
      } catch (RuntimeException e) {
        throw new ReadFailure(e);
      }
    }
  }

  /** 只有 SQLite 完成提交才返回成功，不以偏好内存值作为落盘依据。 */
  private interface Edit { boolean run(SQLiteDatabase db); }
  private boolean write(Edit edit) {
    synchronized (LOCK) {
      try {
        SQLiteDatabase db = open();
        db.beginTransaction();
        try {
          if (!edit.run(db)) return false;
          db.setTransactionSuccessful();
        } finally {
          db.endTransaction();
        }
        return true;
      } catch (RuntimeException failed) {
        return false;
      }
    }
  }

  public boolean add(Item item) {
    return write(db -> {
      Item prior = find(db, item);
      if (prior == null) db.insertOrThrow("tasks", null, item.values());
      else if (prior.done) return change(db, prior, false, prior.message == 0 ? restoredDue(prior) : 0);
      return true;
    });
  }

  private static boolean change(SQLiteDatabase db, Item row, boolean done, long due) {
    ContentValues v = new ContentValues();
    v.put("done", done ? 1 : 0);
    v.put("due", due);
    v.put("notified", 0);
    return db.update("tasks", v, MATCH, match(row)) == 1;
  }

  private static long restoredDue(Item row) {
    return row.due > System.currentTimeMillis() ? row.due : 0;
  }

  public boolean toggle(Item row) {
    return write(db -> change(db, row, !row.done, row.done ? restoredDue(row) : row.due));
  }

  public boolean due(Item row, long when) {
    return when >= 0 && write(db -> change(db, row, false, when));
  }

  public boolean remove(Item row) {
    return write(db -> db.delete("tasks", MATCH, match(row)) == 1);
  }

  public boolean notified(Item row) {
    return !row.done && row.due > 0 && write(db -> {
      ContentValues v = new ContentValues();
      v.put("notified", 1);
      return db.update("tasks", v, MATCH + " AND notified=0", match(row)) == 1;
    });
  }

  public boolean currentReminder(Item requested) {
    synchronized (LOCK) {
      Item now = find(open(), requested);
      return now != null && now.notified && !now.done && now.created == requested.created
          && now.due > 0 && now.due == requested.due;
    }
  }

  public boolean legacyMarked(String key) {
    Item target = legacy(key);
    synchronized (LOCK) {
      try {
        Item value = find(open(), target);
        return value != null && !value.done;
      } catch (RuntimeException e) {
        throw new ReadFailure(e);
      }
    }
  }

  public boolean legacyMark(String key, boolean value) {
    Item target = legacy(key);
    if (value) return add(target);
    return write(db -> {
      Item before = find(db, target);
      return before == null || before.done || change(db, before, true, before.due);
    });
  }
}
