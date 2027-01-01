// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import org.fluxgram.ui.RecallAttachment;
import org.fluxgram.ui.UiText;
import org.telegram.messenger.AndroidUtilities;

/** 仅响应用户主动导出。保存结束后由调用方清空明文缓冲区。 */
final class RecallExport {
  private static final int BLOCK = 64 * 1024;

  private RecallExport() {}

  static String save(Context context, boolean photo, String fileName, byte[] bytes,
      Callable<Boolean> allowed) throws Exception {
    if (bytes == null || bytes.length == 0 || bytes.length > RecallAttachment.MAX_BYTES)
      throw new IOException(UiText.pick("附件大小无效", "Invalid attachment size"));
    String name = photo ? AndroidUtilities.generateFileName(0, "jpg") : safeName(fileName, bytes);
    String folder = photo ? Environment.DIRECTORY_PICTURES : Environment.DIRECTORY_DOWNLOADS;
    int dot = name.lastIndexOf('.');
    String mime = dot < 0 ? null : MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    if (mime == null) mime = "application/octet-stream";
    check(allowed);
    if (Build.VERSION.SDK_INT >= 29)
      return pending(context.getContentResolver(), photo, folder, name, mime, bytes, allowed);
    return legacy(context, folder, name, mime, bytes, allowed);
  }

  private static void check(Callable<Boolean> allowed) throws Exception {
    if (Thread.currentThread().isInterrupted() || !Boolean.TRUE.equals(allowed.call()))
      throw new InterruptedIOException(UiText.pick("保存已取消", "Save canceled"));
  }

  private static void write(OutputStream out, byte[] bytes, Callable<Boolean> allowed) throws Exception {
    if (out == null) throw new IOException(UiText.pick("无法写入文件", "Cannot write the file"));
    for (int pos = 0; pos < bytes.length; pos += BLOCK) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
      if (pos > 0 && pos % (1024 * 1024) == 0) check(allowed);
      out.write(bytes, pos, Math.min(BLOCK, bytes.length - pos));
    }
    out.flush();
  }

  private static void verify(InputStream in, byte[] bytes) throws Exception {
    if (in == null) throw new IOException(UiText.pick("无法读取已写入的文件", "Cannot read the saved file"));
    byte[] block = new byte[Math.min(bytes.length, BLOCK)];
    try {
      int pos = 0;
      while (pos < bytes.length) {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        int n = in.read(block, 0, Math.min(block.length, bytes.length - pos));
        if (n <= 0) throw new IOException(UiText.pick("文件写入不完整", "Incomplete file"));
        for (int i = 0; i < n; i++)
          if (block[i] != bytes[pos++]) throw new IOException(UiText.pick("文件内容不一致", "File contents do not match"));
      }
      if (in.read() != -1) throw new IOException(UiText.pick("文件长度不一致", "File size does not match"));
    } finally {
      Arrays.fill(block, (byte) 0);
    }
  }

  private static String pending(ContentResolver resolver, boolean photo, String folder, String name,
      String mime, byte[] bytes, Callable<Boolean> allowed) throws Exception {
    Uri collection = photo ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        : MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    ContentValues values = new ContentValues();
    values.put(MediaStore.MediaColumns.RELATIVE_PATH, folder + "/Telegram/");
    values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
    values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
    values.put(MediaStore.MediaColumns.IS_PENDING, 1);
    // 由系统处理重名，包括其他应用保存的同名文件。
    Uri uri = resolver.insert(collection, values);
    if (uri == null) throw new IOException(UiText.pick("无法创建文件", "Cannot create the file"));
    boolean published = false;
    try {
      try (OutputStream out = resolver.openOutputStream(uri)) {
        write(out, bytes, allowed);
      }
      try (InputStream in = resolver.openInputStream(uri)) {
        verify(in, bytes);
      }
      values.clear();
      values.put(MediaStore.MediaColumns.IS_PENDING, 0);
      check(allowed);
      if (resolver.update(uri, values, null, null) != 1) throw new IOException(UiText.pick("无法发布文件", "Cannot publish the file"));
      published = true;
    } finally {
      if (!published && resolver.delete(uri, null, null) != 1) throw new IOException(UiText.pick("未能清理暂存文件", "Cannot remove the temporary file"));
    }
    // 发布时系统可能追加序号，读取最终名称失败不影响已完成的导出。
    try (Cursor cursor = resolver.query(uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME},
        null, null, null)) {
      if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null) return cursor.getString(0);
    } catch (RuntimeException unavailable) {
      return name;
    }
    return name;
  }

  private static String legacy(Context context, String folder, String name, String mime,
      byte[] bytes, Callable<Boolean> allowed) throws Exception {
    File root = Environment.getExternalStoragePublicDirectory(folder);
    if (root == null) throw new IOException(UiText.pick("存储空间不可用", "Storage unavailable"));
    File dir = new File(root, "Telegram");
    if (!dir.equals(dir.getCanonicalFile()) || (!dir.mkdirs() && !dir.isDirectory()))
      throw new IOException(UiText.pick("无法创建保存目录", "Cannot create the destination folder"));
    File temp = File.createTempFile(".illgram-", ".tmp", dir);
    try {
      try (FileOutputStream out = new FileOutputStream(temp)) {
        write(out, bytes, allowed);
        out.getFD().sync();
      }
      try (FileInputStream in = new FileInputStream(temp)) {
        verify(in, bytes);
      }
      int dot = name.lastIndexOf('.');
      if (dot < 0) dot = name.length();
      for (int n = 0; n <= 9999; n++) {
        String candidate = n == 0 ? name : name.substring(0, dot) + " (" + n + ")" + name.substring(dot);
        File target = new File(dir, candidate);
        // 原子创建占位文件，避免仅检查文件是否存在造成重名覆盖。
        if (!target.createNewFile()) continue;
        boolean published = false;
        try {
          check(allowed);
          if (!temp.renameTo(target)) throw new IOException(UiText.pick("无法发布文件", "Cannot publish the file"));
          scan(context, target.getPath(), mime, Environment.DIRECTORY_PICTURES.equals(folder));
          published = true;
          return candidate;
        } finally {
          if (!published && !target.delete()) throw new IOException(UiText.pick("未能清理保存文件", "Cannot remove the saved file"));
        }
      }
      throw new IOException(UiText.pick("同名文件过多", "Too many files with this name"));
    } finally {
      if (temp.exists() && !temp.delete()) throw new IOException(UiText.pick("未能清理暂存文件", "Cannot remove the temporary file"));
    }
  }

  private static void scan(Context context, String path, String mime, boolean photo) throws IOException {
    // 下载文件落盘即可。照片需在后台等系统确认已收录到相册。
    if (!photo) {
      MediaScannerConnection.scanFile(context, new String[]{path}, new String[]{mime}, null);
      return;
    }
    ArrayBlockingQueue<Boolean> result = new ArrayBlockingQueue<>(1);
    MediaScannerConnection.scanFile(context, new String[]{path}, new String[]{mime},
        (scanned, uri) -> result.offer(path.equals(scanned) && uri != null));
    try {
      Boolean added = result.poll(10, TimeUnit.SECONDS);
      if (added == null) throw new IOException(UiText.pick("等待相册收录超时", "Gallery scan timed out"));
      if (!added) throw new IOException(UiText.pick("相册收录失败", "Gallery scan failed"));
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new InterruptedIOException(UiText.pick("保存已取消", "Save canceled"));
    }
  }

  private static String safeName(String original, byte[] bytes) {
    String name = original == null ? "" : original;
    name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1)
        .replaceAll("[\\p{Cc}\\p{Cf}\\p{Cs}\\p{Zl}\\p{Zp}<>:\"|?*]", "_")
        .replaceFirst("^[.\\s]+", "").replaceFirst("[.\\s]+$", "");
    if (name.isEmpty()) return UiText.pick("附件.", "Attachment.") + guessExtension(bytes);
    // 为暂存前缀和重名序号留出空间，保留完整字符。
    int dot = name.lastIndexOf('.');
    String suffix = dot > 0 && name.length() - dot <= 20 ? name.substring(dot) : "";
    int budget = 200 - suffix.getBytes(StandardCharsets.UTF_8).length;
    int i = 0;
    while (i < name.length() - suffix.length()) {
      int cp = name.codePointAt(i);
      budget -= cp <= 0x7f ? 1 : cp <= 0x7ff ? 2 : cp <= 0xffff ? 3 : 4;
      if (budget < 0) break;
      i += Character.charCount(cp);
    }
    return name.substring(0, i) + suffix;
  }

  private static String guessExtension(byte[] bytes) {
    if (starts(bytes, "%PDF-")) return "pdf";
    if (starts(bytes, "PK\003\004") || starts(bytes, "PK\005\006") || starts(bytes, "PK\007\010")) return "zip";
    if (starts(bytes, "Rar!\032\007")) return "rar";
    if (starts(bytes, "7z\274\257\047\034")) return "7z";
    if (starts(bytes, "\037\213")) return "gz";
    if (starts(bytes, "\377\330\377")) return "jpg";
    if (starts(bytes, "\211PNG\r\n\032\n")) return "png";
    int n = Math.min(4096, bytes.length);
    for (int i = 0; i < n; i++)
      if (bytes[i] >= 0 && bytes[i] < 32 && bytes[i] != '\t' && bytes[i] != '\n' && bytes[i] != '\r') return "bin";
    char[] text = new char[n];
    try {
      return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, n),
          CharBuffer.wrap(text), n == bytes.length).isError() ? "bin" : "txt";
    } finally {
      Arrays.fill(text, '\0');
    }
  }

  private static boolean starts(byte[] bytes, String signature) {
    if (bytes.length < signature.length()) return false;
    for (int i = 0; i < signature.length(); i++)
      if ((bytes[i] & 255) != signature.charAt(i)) return false;
    return true;
  }
}
