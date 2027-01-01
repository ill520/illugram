// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.SharedPreferences;
import org.fluxgram.core.Desk;

/** Only permission levels and reminder flags. Never store message text, titles or drafts. */
public final class Prefs implements Desk.Settings {
  private final SharedPreferences values;
  private final int initialMode;
  private final TaskStore store;

  public Prefs(SharedPreferences values, int initialMode) {
    this(values, initialMode, null);
  }

  public Prefs(SharedPreferences values, int initialMode, TaskStore store) {
    this.values = values;
    this.initialMode = initialMode;
    this.store = store;
  }

  public int mode(String key) {
    return values.getInt("p:" + key, initialMode);
  }

  public void mode(String key, int value) {
    values.edit().putInt("p:" + key, value).apply();
  }

  public boolean marked(String key) {
    if (store != null) return store.legacyMarked(key);
    return values.getBoolean("m:" + key, false);
  }

  public void mark(String key, boolean value) {
    if (store != null) {
      if (!store.legacyMark(key, value)) throw new IllegalStateException("task_store_failed");
      return;
    }
    String flag = "m:" + key;
    boolean existed = values.contains(flag);
    boolean previous = values.getBoolean(flag, false);
    try {
      if (!values.edit().putBoolean(flag, value).commit()) {
        throw new IllegalStateException("task_commit_failed");
      }
    } catch (RuntimeException failure) {
      // commit 失败时内存可能已改。还原缺失键与显式 false 的区别，再交给批量操作计为失败。
      try {
        SharedPreferences.Editor restore = values.edit();
        if (existed) restore.putBoolean(flag, previous);
        else restore.remove(flag);
        if (!restore.commit()) failure.addSuppressed(new IllegalStateException("task_restore_failed"));
      } catch (RuntimeException rollback) {
        if (rollback != failure) failure.addSuppressed(rollback);
      }
      throw failure;
    }
  }
}
