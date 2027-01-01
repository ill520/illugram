// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** 每次登录单独封存。只允许在完整认证、校验和比对原值后替换旧文件。 */
final class IllgramNoteStore {
  static final int MAX_LENGTH = 500, MAX_COUNT = 500;
  static final int MAX_BYTES = 1 + 12 + 16 + 4 + MAX_COUNT * (8 + 2 + 3 * MAX_LENGTH);

  interface Backend {
    byte[] read() throws Exception;
    SecretKey key(boolean create) throws Exception;
    void replace(byte[] bytes) throws Exception;
    void erase() throws Exception;
  }

  interface Transaction {
    void stage() throws Exception;
    void publish() throws Exception;
    void bind() throws Exception;
    void discardTemp() throws Exception;
    void discardNew() throws Exception;
  }

  /** 已绑定的库失败时只能丢弃临时文件。只有本次新建、尚未绑定的库可以回收。 */
  static void commit(Transaction tx, boolean fresh, BooleanSupplier allowed) throws Exception {
    try {
      tx.stage();
      if (!allowed.getAsBoolean()) throw new Stale();
      tx.publish();
      if (fresh) tx.bind();
    } catch (Exception failure) {
      try {
        tx.discardTemp();
      } finally {
        if (fresh) tx.discardNew();
      }
      throw failure;
    }
  }

  static String prefix(int slot, long owner, boolean test) {
    String login = slot + "/" + (test ? -owner : owner);
    return UUID.nameUUIDFromBytes(login.getBytes(StandardCharsets.UTF_8)) + "/";
  }

  static boolean owns(String binding, int slot, long owner, boolean test) {
    if (slot < 0 || owner <= 0 || binding == null || binding.length() != 73
        || !binding.startsWith(prefix(slot, owner, test))) return false;
    String id = binding.substring(37);
    try {
      return UUID.fromString(id).toString().equals(id);
    } catch (IllegalArgumentException invalid) {
      return false;
    }
  }

  static String vaultId(String binding) {
    return UUID.nameUUIDFromBytes(("local-notes/" + binding).getBytes(StandardCharsets.UTF_8)).toString();
  }

  static final class Full extends IOException {}
  static final class Stale extends IOException {}

  static boolean eligible(long peer, boolean contact, boolean officialNote) {
    return peer != 0 && !contact && !officialNote;
  }

  static boolean active(int slot, int selected, long owner, long current, boolean unlocked, boolean enabled) {
    return slot >= 0 && slot == selected && owner > 0 && owner == current && unlocked && enabled;
  }

  private final byte[] identity;
  private final Backend backend;

  IllgramNoteStore(String owner, Backend backend) {
    if (owner == null || owner.isEmpty()) throw new IllegalArgumentException();
    this.identity = ("illgram/notes/v1/" + owner).getBytes(StandardCharsets.UTF_8);
    this.backend = backend;
  }

  private static void check(long peer, BooleanSupplier allowed) throws IOException {
    if (peer == 0 || !allowed.getAsBoolean()) throw new Stale();
  }

  private static void validate(String text) throws IOException {
    if (text == null || text.length() > MAX_LENGTH || !StandardCharsets.UTF_8.newEncoder().canEncode(text)) {
      throw new IOException();
    }
  }

  private Map<Long, String> load(byte[] bytes) throws Exception {
    Map<Long, String> rows = new LinkedHashMap<>();
    if (bytes == null) return rows;
    if (bytes.length < 33 || bytes.length > MAX_BYTES || bytes[0] != 1) throw new IOException();
    SecretKey key = backend.key(false);
    if (key == null) throw new IOException();
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, bytes, 1, 12));
    cipher.updateAAD(identity);
    byte[] plain = cipher.doFinal(bytes, 13, bytes.length - 13);
    try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(plain))) {
      int count = in.readInt();
      if (count < 0 || count > MAX_COUNT) throw new IOException();
      for (int i = 0; i < count; ++i) {
        long peer = in.readLong();
        String text = in.readUTF();
        validate(text);
        if (peer == 0 || text.isEmpty() || rows.put(peer, text) != null) throw new IOException();
      }
      if (in.read() != -1) throw new IOException();
      return rows;
    } finally {
      Arrays.fill(plain, (byte) 0);
    }
  }

  String read(long peer, BooleanSupplier allowed) throws Exception {
    check(peer, allowed);
    String value = load(backend.read()).get(peer);
    check(peer, allowed);
    return value == null ? "" : value;
  }

  void save(long peer, String expected, String value, BooleanSupplier allowed) throws Exception {
    check(peer, allowed);
    validate(value);
    byte[] previous = backend.read();
    Map<Long, String> rows = load(previous);
    check(peer, allowed);
    if (!rows.getOrDefault(peer, "").equals(expected)) throw new Stale();
    if (value.equals(expected)) return;
    if (value.isEmpty()) rows.remove(peer);
    else rows.put(peer, value);
    if (rows.size() > MAX_COUNT) throw new Full();
    ByteArrayOutputStream plain = new ByteArrayOutputStream();
    try (DataOutputStream out = new DataOutputStream(plain)) {
      out.writeInt(rows.size());
      for (Map.Entry<Long, String> row : rows.entrySet()) {
        out.writeLong(row.getKey());
        out.writeUTF(row.getValue());
      }
    }
    SecretKey key = backend.key(previous == null);
    if (key == null) throw new IOException();
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, key);
    cipher.updateAAD(identity);
    byte[] iv = cipher.getIV();
    if (iv.length != 12) throw new IOException();
    byte[] result = new byte[13 + cipher.getOutputSize(plain.size())];
    result[0] = 1;
    System.arraycopy(iv, 0, result, 1, iv.length);
    byte[] buffer = plain.toByteArray();
    try {
      if (cipher.doFinal(buffer, 0, buffer.length, result, 13) != result.length - 13) throw new IOException();
    } finally {
      Arrays.fill(buffer, (byte) 0);
    }
    check(peer, allowed);
    backend.replace(result);
  }

  void erase() throws Exception {
    backend.erase();
  }
}
