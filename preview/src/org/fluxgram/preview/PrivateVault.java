// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Small encrypted settings. The caller includes both purpose and account in each slot. */
public final class PrivateVault {
  private static final String NAMESPACE = "org.fluxgram.preview.private.v1";
  private static final int MAX_BYTES = 128 * 1024;
  private static final int IV_BYTES = 12, TAG_BYTES = 16;
  // All instances in this single-process app share the same key and staging directory.
  private static final Object LOCK = new Object();
  private final File root;
  private final boolean useKeystore;
  private final SecretKey supplied;

  public PrivateVault(Context context) {
    File base = context.getNoBackupFilesDir();
    root = base == null ? null : new File(base, "private-v1");
    useKeystore = true;
    supplied = null;
  }

  // Isolated JVM tests only. Even a missing test key must never access the device keystore.
  PrivateVault(File root, SecretKey supplied) {
    this.root = root;
    this.supplied = supplied;
    useKeystore = false;
  }

  private SecretKey key(boolean writing) throws GeneralSecurityException, IOException {
    if (!useKeystore) {
      if (supplied == null) throw new IOException("Missing vault key");
      return supplied;
    }
    KeyStore store = KeyStore.getInstance("AndroidKeyStore");
    store.load(null);
    Key key = store.getKey(NAMESPACE, null);
    if (key instanceof SecretKey) return (SecretKey) key;
    if (key != null || store.containsAlias(NAMESPACE)) throw new IOException("Invalid vault key");
    // A lost key must not be silently replaced while any encrypted settings remain.
    String[] files = root.list();
    if (!writing || files == null || files.length != 0) throw new IOException("Missing vault key");
    KeyGenerator generator =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
    generator.init(
        new KeyGenParameterSpec.Builder(
                NAMESPACE, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build());
    return generator.generateKey();
  }

  private File file(String slot) throws IOException {
    if (slot == null || !slot.matches("[a-z0-9-]+")) throw new IOException("Invalid vault slot");
    if (root == null || (!root.isDirectory() && !root.mkdirs()))
      throw new IOException("Vault directory unavailable");
    return new File(root, slot + ".vault");
  }

  private Cipher cipher(String slot, byte[] iv) throws GeneralSecurityException, IOException {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    if (iv == null) cipher.init(Cipher.ENCRYPT_MODE, key(true));
    else cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(TAG_BYTES * 8, iv));
    cipher.updateAAD((NAMESPACE + "\0" + slot).getBytes(StandardCharsets.UTF_8));
    return cipher;
  }

  public void put(String slot, String value) throws IOException {
    if (value == null || value.length() > MAX_BYTES) throw new IOException("Invalid vault value");
    byte[] plain = value.getBytes(StandardCharsets.UTF_8);
    try {
      if (plain.length > MAX_BYTES || !value.equals(new String(plain, StandardCharsets.UTF_8)))
        throw new IOException("Invalid vault value");
      synchronized (LOCK) {
        File target = file(slot);
        Cipher cipher = cipher(slot, null);
        byte[] encrypted = cipher.doFinal(plain);
        byte[] iv = cipher.getIV();
        if (iv == null || iv.length != IV_BYTES || encrypted.length != plain.length + TAG_BYTES)
          throw new IOException("Invalid vault encryption parameters");
        // Only ciphertext reaches disk. Android uses atomic rename within the same directory.
        File staged = new File(target + ".new");
        try {
          try (FileOutputStream out = new FileOutputStream(staged)) {
            out.write(1);
            out.write(iv);
            out.write(encrypted);
            out.getFD().sync();
          }
          if (!staged.renameTo(target)) throw new IOException("Vault replacement failed");
        } finally {
          if (staged.exists()) staged.delete();
        }
      }
    } catch (GeneralSecurityException | RuntimeException e) {
      throw new IOException("Cannot encrypt vault entry", e);
    } finally {
      Arrays.fill(plain, (byte) 0);
    }
  }

  public String get(String slot) throws IOException {
    synchronized (LOCK) {
      try {
        File target = file(slot);
        if (!target.exists()) return null;
        long size = target.length() - 1 - IV_BYTES;
        if (size < TAG_BYTES || size > MAX_BYTES + TAG_BYTES)
          throw new IOException("Invalid vault entry length");
        byte[] iv = new byte[IV_BYTES];
        byte[] encrypted = new byte[(int) size];
        try (DataInputStream in = new DataInputStream(new FileInputStream(target))) {
          if (in.readUnsignedByte() != 1) throw new IOException("Unknown vault version");
          in.readFully(iv);
          in.readFully(encrypted);
          if (in.read() != -1) throw new IOException("Invalid vault entry length");
        }
        byte[] plain = cipher(slot, iv).doFinal(encrypted);
        try {
          return new String(plain, StandardCharsets.UTF_8);
        } finally {
          Arrays.fill(plain, (byte) 0);
        }
      } catch (GeneralSecurityException | RuntimeException e) {
        throw new IOException("Cannot authenticate vault entry", e);
      }
    }
  }

  public void remove(String slot) throws IOException {
    synchronized (LOCK) {
      try {
        File target = file(slot);
        for (File path : new File[] {new File(target + ".new"), target}) {
          if (path.exists() && !path.delete()) throw new IOException("Vault deletion failed");
        }
      } catch (RuntimeException e) {
        throw new IOException("Cannot remove vault entry", e);
      }
    }
  }
}
