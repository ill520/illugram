// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** 与 RecallVault 共用单一文件队列和已有密钥。只接受已筛选的内存内容，绝不接收媒体路径。 */
public final class RecallAttachment {
  public static final int PHOTO = 1, FILE = 2, MAX_BYTES = 8 * 1024 * 1024;
  private static final int VERSION = 1, IV_BYTES = 12, TAG_BYTES = 16;
  private static final String DOMAIN = "illgram.local-recalls.v1.";
  private final File parent;
  private final String epoch, scope;
  private final DraftFiles.KeySource keys;

  public RecallAttachment(Context context, String epoch, String owner) {
    this(new File(context.getNoBackupFilesDir(), "illgram-recalls-v1"), epoch, owner,
        new DraftFiles.AndroidKeys(DOMAIN + epoch));
  }

  RecallAttachment(File parent, String epoch, String owner, DraftFiles.KeySource keys) {
    if (epoch == null || !UUID.fromString(epoch).toString().equals(epoch)
        || owner == null || owner.isEmpty() || owner.contains("/")) throw new IllegalArgumentException();
    this.parent = parent;
    this.epoch = epoch;
    this.scope = DOMAIN + epoch + "/" + owner + "/";
    this.keys = keys;
  }

  private static File checked(File file, boolean directory) throws IOException {
    File dir = file.getAbsoluteFile().getParentFile();
    if (!file.getCanonicalFile().equals(new File(dir.getCanonicalFile(), file.getName()))
        || file.exists() && !(directory ? file.isDirectory() : file.isFile()))
      throw new IOException(UiText.pick("本机附件目录异常", "Local attachment folder unavailable"));
    // 部分系统不会为悬空链接解析出目标路径，不能让新写入跟随它。
    if (!file.exists() && dir.isDirectory()) {
      String[] matches = dir.list((base, name) -> name.equals(file.getName()));
      if (matches == null || matches.length != 0) throw new IOException(UiText.pick("本机附件路径不可用", "Local attachment path unavailable"));
    }
    return file;
  }

  private File path(long peer, int id) throws IOException {
    if (peer == 0 || peer <= -(1L << 61) || peer >= (1L << 61) || id <= 0)
      throw new IllegalArgumentException();
    String name = UUID.nameUUIDFromBytes((scope + peer).getBytes(StandardCharsets.UTF_8)).toString();
    File root = checked(new File(checked(parent, true), epoch), true);
    File dialog = checked(new File(root, name), true);
    File message = checked(new File(dialog, Integer.toString(id)), true);
    File file = checked(new File(message, "attachment.v1"), false);
    checked(new File(file + ".bak"), false);
    checked(new File(file + ".new"), false);
    return file;
  }

  private byte[] label(long peer, int id, int kind) {
    if (kind != PHOTO && kind != FILE) throw new IllegalArgumentException();
    return (scope + peer + "/" + id + "/attachment/" + VERSION + "/" + kind)
        .getBytes(StandardCharsets.UTF_8);
  }

  private SecretKey key() throws IOException, GeneralSecurityException {
    SecretKey existing = keys.find();
    if (existing == null) throw new IOException(UiText.pick("缺少本机附件密钥", "Device key for attachments missing"));
    return existing;
  }

  /** 重复投递只能复用相同内容，不能覆盖原记录或损坏的副本。 */
  public void put(long peer, int id, int kind, byte[] data) throws IOException {
    if (data == null || data.length == 0 || data.length > MAX_BYTES)
      throw new IllegalArgumentException(UiText.pick("附件为空或超过 8 MiB", "Attachment empty or larger than 8 MiB"));
    byte[] previous = get(peer, id, kind);
    if (previous != null) {
      if (!Arrays.equals(previous, data)) throw new IOException(UiText.pick("已有附件与本次内容不符", "Saved attachment differs from this copy"));
      return;
    }
    File file = path(peer, id);
    try {
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key());
      cipher.updateAAD(label(peer, id, kind));
      byte[] iv = cipher.getIV();
      if (iv == null || iv.length != IV_BYTES) throw new IOException(UiText.pick("设备不支持附件加密", "This device cannot encrypt attachments"));
      byte[] encrypted = cipher.doFinal(data);
      File dir = file.getParentFile();
      if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())
        throw new IOException(UiText.pick("无法创建本机附件目录", "Cannot create the local attachment folder"));
      AtomicFile entry = new AtomicFile(file);
      FileOutputStream out = entry.startWrite();
      try {
        out.write(VERSION);
        out.write(iv);
        out.write(encrypted);
        out.getFD().sync();
        entry.finishWrite(out);
      } catch (IOException | RuntimeException failure) {
        entry.failWrite(out);
        throw failure;
      }
      // 部分 Android 版本提交失败只写系统日志。回读密文，避免额外解密整份附件。
      try (DataInputStream in = new DataInputStream(entry.openRead())) {
        if (in.readUnsignedByte() != VERSION) throw new IOException(UiText.pick("本机附件写入失败", "Cannot write the local attachment"));
        verify(in, iv);
        verify(in, encrypted);
        if (in.read() != -1) throw new IOException(UiText.pick("本机附件长度异常", "Invalid local attachment size"));
      }
    } catch (GeneralSecurityException | RuntimeException e) {
      throw new IOException(UiText.pick("无法加密保存本机附件", "Cannot save the encrypted attachment"), e);
    }
  }

  private static void verify(DataInputStream in, byte[] expected) throws IOException {
    byte[] buffer = new byte[Math.min(8192, expected.length)];
    for (int off = 0; off < expected.length; off += buffer.length) {
      int n = Math.min(buffer.length, expected.length - off);
      in.readFully(buffer, 0, n);
      for (int i = 0; i < n; i++) {
        if (buffer[i] != expected[off + i]) throw new IOException(UiText.pick("本机附件写入失败", "Cannot write the local attachment"));
      }
    }
  }

  /** 缺失返回 null。只有完整通过认证后才返回明文。 */
  public byte[] get(long peer, int id, int kind) throws IOException {
    byte[] aad = label(peer, id, kind);
    File file = path(peer, id);
    if (!file.exists() && !new File(file + ".bak").exists()) return null;
    try {
      SecretKey existing = key();
      try (FileInputStream stream = new AtomicFile(file).openRead();
           DataInputStream in = new DataInputStream(stream)) {
        long length = stream.getChannel().size() - 1 - IV_BYTES;
        if (length <= TAG_BYTES || length > MAX_BYTES + TAG_BYTES || in.readUnsignedByte() != VERSION)
          throw new IOException(UiText.pick("本机附件版本或长度异常", "Invalid attachment version or size"));
        byte[] iv = new byte[IV_BYTES], encrypted = new byte[(int) length];
        in.readFully(iv);
        in.readFully(encrypted);
        if (in.read() != -1) throw new IOException(UiText.pick("本机附件长度异常", "Invalid local attachment size"));
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, existing, new GCMParameterSpec(128, iv));
        cipher.updateAAD(aad);
        return cipher.doFinal(encrypted);
      }
    } catch (GeneralSecurityException | RuntimeException e) {
      throw new IOException(UiText.pick("无法验证本机附件", "Cannot verify the local attachment"), e);
    }
  }

  /** 由 RecallVault.remove 在删除消息目录之前调用，丢失密钥也能清理。 */
  public boolean contains(long peer, int id) throws IOException {
    File file = path(peer, id);
    return file.isFile() || new File(file + ".bak").isFile();
  }

  public void remove(long peer, int id) throws IOException {
    File file = path(peer, id);
    for (String suffix : new String[] {"", ".new", ".bak"}) {
      File part = new File(file + suffix);
      if (part.exists() && !part.delete()) throw new IOException(UiText.pick("未能清除本机附件", "Cannot delete the local attachment"));
    }
  }
}
