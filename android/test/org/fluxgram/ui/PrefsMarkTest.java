// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.fluxgram.core.BatchMarks;
import org.fluxgram.core.Desk;
import org.junit.Test;

public class PrefsMarkTest {
  private static final String KEY = "101/7";
  private static final String FLAG = "m:" + KEY;

  @Test public void failedCompletionStaysPendingAcrossRestartAndCanRetry() {
    Storage storage = new Storage();
    storage.disk.put(FLAG, true);
    storage.disk.put("m:202/7", true);
    storage.restart();
    Desk desk = new Desk(new Prefs(storage.values, 1));
    Desk.Chat chat = new Desk.Chat(101, 0, 7, 12, "账号", "标题", "内容", 4, 1, false, false, 1, true);
    desk.replace(Collections.singletonList(chat));
    BatchMarks batch = new BatchMarks(desk);
    assertTrue(batch.toggle(chat));
    storage.failures = 2; // 首次写入和补偿写入都遇到磁盘不可用。
    BatchMarks.Result failed = batch.apply(false);
    assertEquals(0, failed.changed);
    assertEquals(1, failed.failed);
    assertFalse(batch.canUndo());
    assertTrue(desk.marked(chat));
    storage.restart();
    assertTrue(desk.marked(chat));
    assertTrue(batch.toggle(chat));
    BatchMarks.Result retried = batch.apply(false);
    assertEquals(1, retried.changed);
    assertEquals(0, retried.failed);
    storage.restart();
    assertFalse(desk.marked(chat));
    assertTrue(storage.disk.get("m:202/7"));
    assertEquals(1, batch.undo().changed);
    storage.restart();
    assertTrue(desk.marked(chat));
  }

  @Test public void failedNewFlagRestoresMissingKeyAndCanRetry() {
    Storage storage = new Storage();
    Prefs prefs = new Prefs(storage.values, 1);
    storage.failures = 1;
    assertThrows(IllegalStateException.class, () -> prefs.mark(KEY, true));
    assertFalse(storage.memory.containsKey(FLAG));
    assertFalse(storage.disk.containsKey(FLAG));
    prefs.mark(KEY, true);
    storage.restart();
    assertTrue(prefs.marked(KEY));
  }

  @Test public void thrownWritePreservesExplicitFalse() {
    Storage storage = new Storage();
    storage.disk.put(FLAG, false);
    storage.restart();
    Prefs prefs = new Prefs(storage.values, 1);
    storage.throwOnce = true;
    assertThrows(IllegalStateException.class, () -> prefs.mark(KEY, true));
    assertEquals(Boolean.FALSE, storage.memory.get(FLAG));
    assertEquals(Boolean.FALSE, storage.disk.get(FLAG));
    prefs.mark(KEY, true);
    storage.restart();
    assertTrue(prefs.marked(KEY));
  }

  // 模拟 SharedPreferences 先改内存、再写盘，apply 无返回值，重启只从磁盘恢复。
  private static final class Storage {
    final Map<String, Boolean> memory = new HashMap<>(), disk = new HashMap<>();
    int failures;
    boolean throwOnce;
    final SharedPreferences values = (SharedPreferences) Proxy.newProxyInstance(
        SharedPreferences.class.getClassLoader(), new Class<?>[] {SharedPreferences.class},
        (obj, method, args) -> {
          switch (method.getName()) {
            case "getInt": return args[1];
            case "contains": return memory.containsKey(args[0]);
            case "getBoolean": return memory.getOrDefault(args[0], (Boolean) args[1]);
            case "edit": return editor();
            default: throw new AssertionError(method);
          }
        });

    void restart() {
      memory.clear();
      memory.putAll(disk);
    }

    SharedPreferences.Editor editor() {
      Map<String, Boolean> changes = new HashMap<>();
      return (SharedPreferences.Editor) Proxy.newProxyInstance(
          SharedPreferences.class.getClassLoader(), new Class<?>[] {SharedPreferences.Editor.class},
          (obj, method, args) -> {
            switch (method.getName()) {
              case "putBoolean": changes.put((String) args[0], (Boolean) args[1]); return obj;
              case "remove": changes.put((String) args[0], null); return obj;
              case "apply":
              case "commit":
                changes.forEach((key, value) -> {
                  if (value == null) memory.remove(key);
                  else memory.put(key, value);
                });
                if (throwOnce) {
                  throwOnce = false;
                  throw new IllegalStateException("模拟写入异常");
                }
                if (failures > 0) {
                  failures--;
                  return false;
                }
                disk.clear();
                disk.putAll(memory);
                return true;
              default: throw new AssertionError(method);
            }
          });
    }
  }
}
