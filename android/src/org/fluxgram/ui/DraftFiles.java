// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.Context;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.fluxgram.core.DraftBook;

/** API 23+. Atomic encrypted local files under noBackupFilesDir. No plaintext fallback. */
public final class DraftFiles implements DraftBook.Storage {
  static final String ALIAS = "org.fluxgram.approval.v1";
  private final File root;
  private final KeySource keys;

  interface KeySource {
    SecretKey find() throws GeneralSecurityException, IOException;

    default SecretKey create() throws GeneralSecurityException, IOException {
      throw new IOException("Missing local draft key");
    }
  }

  public DraftFiles(Context ctx) {
    this(new AndroidKeys(ALIAS), new File(ctx.getNoBackupFilesDir(), "flux-drafts-v1"));
  }

  // A test key is supplied by the isolated Android test harness only.
  DraftFiles(File root, SecretKey supplied) {
    this(() -> supplied, root);
  }

  DraftFiles(KeySource keys, File root) {
    this.root = root;
    this.keys = keys;
  }

  static final class AndroidKeys implements KeySource {
    private final String alias;

    AndroidKeys(String alias) { this.alias = alias; }

    public SecretKey find() throws GeneralSecurityException, IOException {
      if (Build.VERSION.SDK_INT < 23) throw new IOException("Android 6 required");
      KeyStore store = KeyStore.getInstance("AndroidKeyStore");
      store.load(null);
      Key existing = store.getKey(alias, null);
      if (existing instanceof SecretKey) return (SecretKey) existing;
      if (existing != null || store.containsAlias(alias))
        throw new IOException("Local draft key unavailable");
      return null;
    }

    public SecretKey create() throws GeneralSecurityException {
      KeyGenerator generator =
          KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
      generator.init(
          new KeyGenParameterSpec.Builder(
                  alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
              .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
              .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
              .setKeySize(256)
              .build());
      return generator.generateKey();
    }
  }

  private SecretKey key(boolean create) throws GeneralSecurityException, IOException {
    // The original alias is shared. Only a verified empty vault can bootstrap any alias.
    synchronized (DraftFiles.class) {
      SecretKey existing = keys.find();
      if (existing != null) return existing;
      if (!create) throw new IOException("Missing local draft key");
      String[] entries = root.list();
      if (entries == null || entries.length != 0)
        throw new IOException("Cannot initialize local draft key");
      return keys.create();
    }
  }

  private File path(String id) {
    return new File(root, UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)) + ".data");
  }

  // Absence is different from a locked, temporarily unavailable, or malformed key.
  boolean missingWithRecords() throws IOException {
    synchronized (DraftFiles.class) {
      try {
        return keys.find() == null && root.exists() && !records().isEmpty();
      } catch (GeneralSecurityException | RuntimeException e) {
        throw failure(e);
      }
    }
  }

  // 同一份记录的正式、备份和临时文件只算一份。
  private Set<String> records() throws IOException {
    File[] entries = root.listFiles();
    if (entries == null) throw new IOException("Draft directory unavailable");
    Set<String> found = new HashSet<>();
    for (File entry : entries) {
      if (entry.isFile() && entry.getName().matches(
          "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\\.data(?:\\.bak|\\.new)?"))
        found.add(entry.getName().substring(0, 36));
    }
    return found;
  }

  /** 除指定记录外还留在库里的份数。 */
  int othersThan(Collection<String> ids) throws IOException {
    Set<String> found = records();
    for (String id : ids) found.remove(path(id).getName().substring(0, 36));
    return found.size();
  }

  /** 只在密钥确实不存在时删除已无法解密的记录。每次都重新核对密钥。 */
  void removeOrphan(String id) throws IOException {
    synchronized (DraftFiles.class) {
      try {
        if (keys.find() != null) throw new IOException("Local draft key returned");
      } catch (GeneralSecurityException | RuntimeException e) {
        throw failure(e);
      }
      requireAvailable();
      remove(id);
      requireAvailable();
      File pending = pendingExit(id);
      if (pending.exists() && !pending.delete()) throw new IOException("Draft deletion failed");
    }
  }

  void requireAvailable() throws IOException {
    requireAvailable(1);
  }

  // 首次使用时允许尚未创建的子目录，但不能跳过已存在却无法访问的目录。
  void requireAvailable(int missingLevels) throws IOException {
    listAvailable(root, missingLevels);
  }

  // 撤回副本和模板首次读取时可能缺少多层目录。向上查到能证实子目录不存在的那一级。
  static String[] listAvailable(File dir) throws IOException {
    return listAvailable(dir.getAbsoluteFile(), Integer.MAX_VALUE);
  }

  private static String[] listAvailable(File dir, int missingLevels) throws IOException {
    File missing = null;
    while (dir != null && !dir.exists() && missingLevels-- > 0) {
      missing = dir;
      dir = dir.getParentFile();
    }
    String[] entries = dir != null && dir.canExecute() ? dir.list() : null;
    if (entries == null) throw new IOException("Draft directory unavailable");
    if (missing == null) return entries;
    for (String entry : entries)
      if (entry.equals(missing.getName())) throw new IOException("Draft directory unavailable");
    return new String[0];
  }

  boolean contains(String id) {
    File base = path(id);
    return base.exists() || new File(base + ".bak").exists() || new File(base + ".new").exists();
  }

  File pendingExit(String id) {
    return new File(path(id) + ".exit");
  }

  private AtomicFile file(String id) {
    return new AtomicFile(path(id));
  }

  private static IOException failure(Exception e) {
    return new IOException("Draft storage unavailable", e);
  }

  public byte[] read(String id) throws IOException {
    try {
      File base = path(id);
      if (!base.exists() && !new File(base + ".bak").exists()) {
        listAvailable(root);
        return null;
      }
      // openRead can restore a backup or discard a pending write. Check the key first.
      SecretKey existing = key(false);
      AtomicFile entry = new AtomicFile(base);
      try (DataInputStream in = new DataInputStream(entry.openRead())) {
        if (in.readUnsignedByte() != 1) throw new IOException("Unknown draft version");
        byte[] iv = new byte[12];
        in.readFully(iv);
        int size = in.readInt();
        if (size < 16 || size > 16384) throw new IOException("Invalid draft size");
        byte[] bytes = new byte[size];
        in.readFully(bytes);
        if (in.read() != -1) throw new IOException("Invalid draft length");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, existing, new GCMParameterSpec(128, iv));
        cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(bytes);
      } catch (FileNotFoundException missing) {
        if (base.exists() || new File(base + ".bak").exists()) throw missing;
        listAvailable(root);
        return null;
      }
    } catch (GeneralSecurityException | RuntimeException e) {
      throw failure(e);
    }
  }

  public void write(String id, byte[] plain) throws IOException {
    try {
      if (!root.isDirectory() && !root.mkdirs() && !root.isDirectory())
        throw new IOException("No draft directory");
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key(true));
      cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
      byte[] iv = cipher.getIV(), encrypted = cipher.doFinal(plain);
      if (iv.length != 12 || encrypted.length > 16384)
        throw new IOException("Invalid encrypted record");
      AtomicFile entry = file(id);
      FileOutputStream stream = entry.startWrite();
      try {
        DataOutputStream out = new DataOutputStream(stream);
        out.writeByte(1);
        out.write(iv);
        out.writeInt(encrypted.length);
        out.write(encrypted);
        out.flush();
        stream.getFD().sync();
        entry.finishWrite(stream);
      } catch (IOException | RuntimeException e) {
        entry.failWrite(stream);
        throw e;
      }
      if (!java.util.Arrays.equals(plain, read(id))) throw new IOException("Draft did not persist");
    } catch (GeneralSecurityException | RuntimeException e) {
      throw failure(e);
    }
  }

  public void remove(String id) throws IOException {
    try {
      file(id).delete();
      if (contains(id))
        throw new IOException("Draft deletion failed");
    } catch (RuntimeException e) {
      throw failure(e);
    }
  }
}
