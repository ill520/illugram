// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import org.fluxgram.core.DraftBook;

/** Maintenance for indexed approvals. No network reads and no general-purpose file sweeping. */
final class ApprovalCleanup {
  private static final ThreadPoolExecutor worker =
      new ThreadPoolExecutor(0, 1, 15L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
          task -> new Thread(task, "illgram-approvals"));
  private static final Set<Long> closing = new HashSet<>();
  // 本进程内已退出但尚未清理完的账号。标记写不进磁盘时，仍靠它拦住旧草稿。由书锁保护。
  private static final Set<Long> unfinished = new HashSet<>();
  private static final Set<Long> failures = Collections.synchronizedSet(new HashSet<>());

  private ApprovalCleanup() {}

  static boolean busy(long owner) { return closing.contains(owner); }

  static boolean incomplete(long owner) { return failures.contains(owner); }

  static void resolved(long owner) { failures.remove(owner); }

  static boolean unfinished(long owner) { return unfinished.contains(owner); }

  static void finished(long owner) { unfinished.remove(owner); }

  // 在书锁内与旧窗口失效一起完成。释放锁后，标记写入期间也禁止该账号重用旧库。
  static boolean beginExit(long owner) {
    unfinished.add(owner);
    return closing.add(owner);
  }

  static void schedule(Context context, long owner) {
    try {
      if (owner != 0 && !ApprovalStorage.markExit(context, owner)) failures.add(owner);
      worker.execute(() -> {
        try {
          new ApprovalStorage(context).clean(owner, System.currentTimeMillis());
        } catch (RuntimeException failure) {
          failures.add(owner);
        } finally {
          synchronized (DraftBook.class) { closing.remove(owner); }
        }
      });
    } catch (RuntimeException failure) {
      // Optional local maintenance must not interrupt app startup or logout.
      failures.add(owner);
      synchronized (DraftBook.class) { closing.remove(owner); }
    }
  }

  // Existing grants are the index for topic-zero native approvals, including legacy v1.
  // Other files in the same directory can belong to reply templates or other clients.
  private static Map<Long, List<String>> index(ApprovalStorage storage, long exiting) {
    Map<Long, List<String>> result = new LinkedHashMap<>();
    if (exiting != 0) result.put(exiting, new ArrayList<>());
    for (Map.Entry<String, ?> entry : storage.grants.getAll().entrySet()) {
      String name = entry.getKey();
      if (name == null || !name.startsWith("p:") || !(entry.getValue() instanceof Integer)) continue;
      int slash = name.indexOf('/');
      if (slash < 3 || name.length() > 43) continue;
      try {
        long owner = Long.parseLong(name.substring(2, slash));
        if (exiting != 0 && owner != exiting) continue;
        long dialog = Long.parseLong(name.substring(slash + 1));
        if (owner == 0 || dialog == 0 || !name.equals("p:" + owner + "/" + dialog)) continue;
        List<String> keys = result.get(owner);
        if (keys == null) result.put(owner, keys = new ArrayList<>());
        keys.add(DraftBook.key(owner, dialog, 0));
      } catch (NumberFormatException ignored) {
        // Unknown preference namespaces are outside this cleanup.
      }
    }
    return result;
  }

  /** 按权限索引推算出的当前账号草稿键。文件名由键生成，因此密钥丢失后仍能核实归属。 */
  static List<String> keysOf(ApprovalStorage storage, long owner) {
    return index(storage, owner).get(owner);
  }

  // A process can die between a sign-out and the worker starting, including when there
  // was never a permission entry. No approval can be written before its grant is indexed.
  // 标记仍在时先补做清理。清理成功前读写都会失败，所以不会误删重新登录后的新草稿。
  static void checkExit(ApprovalStorage storage, long owner) throws IOException {
    if (!storage.exitPending(owner)) return;
    // 目录不可写时清理必然失败，先用标记文件探测，避免逐条重试。
    if (storage.markExitFile(owner)) run(storage, owner, 0);
    if (storage.exitPending(owner)) throw new IOException("Pending approval cleanup");
  }

  static void cleanOne(DraftFiles files, String key, boolean logout, long now) throws IOException {
    // 目录不可用时文件看起来也像不存在，不能当作已清理。
    files.requireAvailable();
    File pending = files.pendingExit(key);
    if (files.contains(key)) {
      byte[] raw = files.read(key);
      if (raw == null) throw new IOException("Unfinished approval");
      DraftBook.Record record = DraftBook.decode(raw);
      if (!key.equals(record.key())) throw new IOException("Wrong approval");
      if (logout || pending.isFile() || DraftBook.expired(record, now)) files.remove(key);
    }
    if (pending.exists() && (!pending.isFile() || !pending.delete()))
      throw new IOException("Pending draft removal");
  }

  private static boolean rememberFailure(DraftFiles files, String key) {
    if (files == null) return false;
    try {
      File pending = files.pendingExit(key);
      return pending.isFile() || pending.createNewFile();
    } catch (IOException | SecurityException failure) {
      return false;
    }
  }

  static void run(ApprovalStorage storage, long exiting, long now) {
    for (Map.Entry<Long, List<String>> account : index(storage, exiting).entrySet()) {
      long owner = account.getKey();
      boolean logout;
      synchronized (DraftBook.class) {
        if (exiting == 0 && busy(owner)) continue;
        logout = exiting != 0 || storage.exitPending(owner);
        if (logout && exiting == 0) closing.add(owner);
      }
      boolean complete = true, tracked = true;
      try {
        for (String key : account.getValue()) {
          // Let unrelated foreground work run between records. Reopen the current route
          // under the same lock as a save, so a replacement cannot be deleted by a stale read.
          synchronized (DraftBook.class) {
            DraftFiles files = null;
            try {
              files = storage.forCleanup(owner);
              cleanOne(files, key, logout, now);
            } catch (IOException | RuntimeException failure) {
              complete = false;
              if (logout && !rememberFailure(files, key)) tracked = false;
            }
          }
        }
        // If a file is unreadable, keep it and retry it alone. Never let a new draft take
        // its place while the old exit is pending. Other chats can resume normally.
        if (logout && tracked && !storage.finishExit(owner)) complete = false;
        if (complete) resolved(owner);
        else failures.add(owner);
      } finally {
        if (logout && exiting == 0) {
          synchronized (DraftBook.class) { closing.remove(owner); }
        }
      }
    }
  }
}
