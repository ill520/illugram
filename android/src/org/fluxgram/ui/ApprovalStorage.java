// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.fluxgram.core.DraftBook;

/** Native client approvals only. Templates and other clients keep their original vault. */
public final class ApprovalStorage implements DraftBook.Storage {
  interface Keys {
    DraftFiles.KeySource open(String alias);
  }

  public interface Recovery {
    boolean confirm();

    /** 仅当旧密钥确实不存在，且有能核实归属的旧草稿时为真。 */
    default boolean canDelete() { return false; }

    /** 启用新库后删除旧草稿。返回空表示什么都没删。仍有未删掉的旧稿时可再次调用重试。 */
    default Deletion delete() { return null; }
  }

  /** 删除结果。failed 是没删掉的聊天编号，kept 是无法核实归属而保留的文件数。 */
  public static final class Deletion {
    final List<Long> failed;
    final int kept;

    Deletion(List<Long> failed, int kept) {
      this.failed = failed;
      this.kept = kept;
    }
  }

  private static final String LEGACY = "";
  private static final String EXIT = "x:";
  private static final Map<Long, Long> exits = new HashMap<>();
  private static long epoch;
  private final long opened;
  final File base;
  final SharedPreferences grants;
  private final Keys keys;
  private final Map<Long, String> seen = new HashMap<>();

  public ApprovalStorage(Context context) {
    this(directory(context), preferences(context), DraftFiles.AndroidKeys::new);
  }

  private static File directory(Context context) {
    try {
      return context.getNoBackupFilesDir();
    } catch (RuntimeException unavailable) {
      // 仍可记录退出。目录恢复前禁止读写草稿，也不能把相对路径当成空库。
      return null;
    }
  }

  private static SharedPreferences preferences(Context context) {
    return context.getSharedPreferences("fluxgram-v1", Context.MODE_PRIVATE);
  }

  ApprovalStorage(File base, SharedPreferences grants, Keys keys) {
    this.base = base;
    this.grants = grants;
    this.keys = keys;
    synchronized (DraftBook.class) {
      opened = epoch;
    }
  }

  public static void startup(Context context) {
    ApprovalCleanup.schedule(context, 0);
  }

  public static boolean incomplete(long owner) {
    return ApprovalCleanup.incomplete(owner);
  }

  public static void logout(Context context, long owner) {
    if (owner == 0) return;
    synchronized (DraftBook.class) {
      exits.put(owner, ++epoch);
      if (!ApprovalCleanup.beginExit(owner)) return;
    }
    ApprovalCleanup.schedule(context, owner);
  }

  void clean(long owner, long now) {
    if (base == null) throw new IllegalStateException("Draft directory unavailable");
    ApprovalCleanup.run(this, owner, now);
  }

  private static String scope(long owner) {
    return UUID.nameUUIDFromBytes(("approval/" + owner).getBytes(StandardCharsets.UTF_8)).toString();
  }

  File exitMarker(long owner) {
    return exitMarker(base, owner);
  }

  private static File exitMarker(File base, long owner) {
    return new File(base, "illgram-exit-" + scope(owner));
  }

  boolean markExitFile(long owner) {
    return markExitFile(exitMarker(owner));
  }

  private static boolean markExitFile(File marker) {
    try {
      return marker.createNewFile() || marker.isFile();
    } catch (IOException | SecurityException failure) {
      return false;
    }
  }

  // 必须在退出返回前留痕。即使系统无法提供草稿目录，仍可独立写入权限设置。
  static boolean markExit(Context context, long owner) {
    File dir = directory(context);
    return (dir != null && markExitFile(exitMarker(dir, owner)))
        || preferences(context).edit().putBoolean(EXIT + owner, true).commit();
  }

  boolean exitPending(long owner) {
    return ApprovalCleanup.unfinished(owner) || grants.contains(EXIT + owner)
        || exitMarker(owner).exists();
  }

  boolean finishExit(long owner) {
    synchronized (DraftBook.class) {
      File marker = exitMarker(owner);
      if (marker.exists() && (!marker.isFile() || !marker.delete())) return false;
      String flag = EXIT + owner;
      if (grants.contains(flag) && !grants.edit().remove(flag).commit()) {
        // 磁盘上可能还留着标记。恢复拦截，以免重启后误删新草稿。
        grants.edit().putBoolean(flag, true).commit();
        return false;
      }
      ApprovalCleanup.finished(owner);
      return true;
    }
  }

  private File pointer(long owner) {
    return new File(base, "illgram-vault-" + scope(owner));
  }

  // A route is an opaque generation ID. Never store dialog IDs, text or keys in the selector.
  private String generation(long owner) throws IOException {
    if (base == null || !base.isDirectory() || !base.canExecute())
      throw new IOException("Draft directory unavailable");
    File file = pointer(owner);
    if (!file.exists() && !new File(file + ".bak").exists()) return LEGACY;
    try (DataInputStream in = new DataInputStream(new AtomicFile(file).openRead())) {
      String id = in.readUTF();
      if (id.length() != 36 || !UUID.fromString(id).toString().equals(id) || in.read() != -1)
        throw new IOException("Invalid approval vault");
      return id;
    } catch (IllegalArgumentException e) {
      throw new IOException("Invalid approval vault", e);
    }
  }

  private DraftFiles files(long owner, String generation) {
    if (generation.isEmpty())
      return new DraftFiles(keys.open(DraftFiles.ALIAS), new File(base, "flux-drafts-v1"));
    String name = scope(owner) + "." + generation;
    return new DraftFiles(keys.open("org.fluxgram.approval.v2." + name),
        new File(base, "illgram-approvals-" + name));
  }

  DraftFiles forCleanup(long owner) throws IOException {
    return files(owner, generation(owner));
  }

  private String current(long owner) throws IOException {
    Long exit = exits.get(owner);
    if (owner == 0 || (exit != null && exit > opened) || ApprovalCleanup.busy(owner))
      throw new IOException("Inactive draft session");
    String id = generation(owner);
    if (seen.containsKey(owner) && !seen.get(owner).equals(id))
      throw new IOException("Draft vault changed");
    seen.put(owner, id);
    return id;
  }

  private static long ownerOf(String key) throws IOException {
    try {
      String[] parts = key.split("/", -1);
      if (parts.length == 4) {
        long owner = Long.parseLong(parts[1]);
        if (DraftBook.key(owner, Long.parseLong(parts[2]), 0).equals(key)) return owner;
      }
    } catch (IllegalArgumentException ignored) {
      // Report a fixed error without including identifiers.
    }
    throw new IOException("Invalid approval key");
  }

  private DraftFiles active(String key) throws IOException {
    long owner = ownerOf(key);
    DraftFiles files = files(owner, current(owner));
    // 不可访问时退出标记也会看似不存在，读写和删除必须一并拦截。
    files.requireAvailable();
    ApprovalCleanup.checkExit(this, owner);
    if (files.pendingExit(key).exists()) ApprovalCleanup.cleanOne(files, key, true, 0);
    return files;
  }

  @Override public byte[] read(String key) throws IOException {
    synchronized (DraftBook.class) {
      return active(key).read(key);
    }
  }

  @Override public void write(String key, byte[] bytes) throws IOException {
    synchronized (DraftBook.class) {
      DraftBook.Record record = DraftBook.decode(bytes);
      String grant = "p:" + record.account + "/" + record.dialog;
      // Flush the existing async permission change before persisting a first draft.
      // A failed commit can still leave the in-memory value visible.
      if (!record.key().equals(key) || !Integer.valueOf(2).equals(grants.getAll().get(grant))
          || !grants.edit().commit() || !Integer.valueOf(2).equals(grants.getAll().get(grant)))
        throw new IOException("Approval permission changed");
      active(key).write(key, bytes);
    }
  }

  @Override public void remove(String key) throws IOException {
    synchronized (DraftBook.class) {
      DraftFiles vault = active(key);
      if (!vault.contains(key)) return;
      // Revocation of access must not discard unreadable originals.
      byte[] raw = vault.read(key);
      if (raw == null || !DraftBook.decode(raw).key().equals(key))
        throw new IOException("Cannot verify approval");
      vault.remove(key);
    }
  }

  /** Invoked by the native UI only after a storage failure. No file changes on inspection. */
  public Recovery recovery(long owner) {
    synchronized (DraftBook.class) {
      try {
        String expected = current(owner);
        if (!files(owner, expected).missingWithRecords()) return null;
        List<String> owned = owned(owner, expected);
        return new Recovery() {
          private boolean used;
          private String replacement;
          private List<String> rest;
          @Override public boolean confirm() {
            synchronized (DraftBook.class) {
              if (used) return false;
              used = true;
              try {
                if (!expected.equals(current(owner))
                    || !files(owner, expected).missingWithRecords()) return false;
                chooseNewVault(owner, UUID.randomUUID().toString());
                return true;
              } catch (IOException | RuntimeException unavailable) {
                return false;
              }
            }
          }
          @Override public boolean canDelete() { return !owned.isEmpty(); }
          @Override public Deletion delete() {
            synchronized (DraftBook.class) {
              if (used || owned.isEmpty()) return null;
              used = true;
              try {
                DraftFiles old = files(owner, expected);
                if (replacement == null) {
                  if (!expected.equals(current(owner)) || !old.missingWithRecords()) return null;
                  String id = createVault(owner);
                  // 新库能写能读说明密钥库正常，此时旧密钥仍不存在才算永久丢失。
                  if (!old.missingWithRecords()) return null;
                  rest = owned(owner, expected);
                  chooseNewVault(owner, id);
                  replacement = id;
                } else if (!replacement.equals(current(owner))) return null;
                rest = removeOrphans(old, rest);
                // 没删净时允许再点一次重试，但只针对剩下的旧文件。
                used = rest.isEmpty();
                return new Deletion(dialogs(rest), kept(old, rest));
              } catch (IOException | RuntimeException unavailable) {
                return null;
              }
            }
          }
        };
      } catch (IOException | RuntimeException unavailable) {
        return null;
      }
    }
  }

  private List<String> owned(long owner, String generation) {
    DraftFiles vault = files(owner, generation);
    List<String> result = new ArrayList<>();
    for (String key : ApprovalCleanup.keysOf(this, owner)) if (vault.contains(key)) result.add(key);
    return result;
  }

  private static List<String> removeOrphans(DraftFiles old, List<String> keys) {
    List<String> failed = new ArrayList<>();
    for (String key : keys) {
      try {
        old.removeOrphan(key);
      } catch (IOException | RuntimeException failure) {
        failed.add(key);
      }
    }
    return failed;
  }

  private static List<Long> dialogs(List<String> keys) {
    List<Long> result = new ArrayList<>();
    for (String key : keys) result.add(Long.parseLong(key.split("/", -1)[2]));
    return result;
  }

  private static int kept(DraftFiles old, List<String> failed) {
    try {
      return old.othersThan(failed);
    } catch (IOException | RuntimeException unavailable) {
      return 0;
    }
  }

  // 只清掉刚建的探测记录和空目录，目录非空时系统会拒绝删除。
  private void discardVault(long owner, String id, String probe) {
    try {
      files(owner, id).remove(probe);
    } catch (IOException ignored) {
      // 探测记录不含草稿内容，留下也不影响旧库。
    }
    new File(base, "illgram-approvals-" + scope(owner) + "." + id).delete();
  }

  // 先在新库实际写入并读回一条探测记录，再切换过去。失败时不影响旧库。
  private String createVault(long owner) throws IOException {
    String id = UUID.randomUUID().toString();
    DraftFiles vault = files(owner, id);
    String probe = "probe/v1";
    try {
      vault.write(probe, new byte[] {1});
      vault.remove(probe);
    } catch (IOException | RuntimeException failure) {
      discardVault(owner, id, probe);
      throw failure;
    }
    return id;
  }

  // A new account-specific pointer leaves the shared alias and every old byte in place.
  // When originals are kept, key creation is deferred until the user submits another draft.
  private void chooseNewVault(long owner, String id) throws IOException {
    AtomicFile target = new AtomicFile(pointer(owner));
    FileOutputStream stream = target.startWrite();
    try {
      DataOutputStream out = new DataOutputStream(stream);
      out.writeUTF(id);
      out.flush();
      stream.getFD().sync();
      target.finishWrite(stream);
    } catch (IOException | RuntimeException failure) {
      target.failWrite(stream);
      throw failure;
    }
    if (!id.equals(generation(owner))) throw new IOException("Approval vault unavailable");
    seen.put(owner, id);
    if (!finishExit(owner)) throw new IOException("Pending approval cleanup");
    ApprovalCleanup.resolved(owner);
  }
}
