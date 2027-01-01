// SPDX-License-Identifier: GPL-2.0-or-later
// test_recall_export.py 嵌入正式导出类。新旧系统均在独立临时目录写入、同步和读回合成数据。
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

public class RecallExportProbe {
  // 正式代码
  static final class UiText { static String pick(String zh, String en) { return zh; } }

  static final class RecallAttachment { static final int MAX_BYTES = @LIMIT@; }
  static final class Build { static class VERSION { static int SDK_INT; } }
  static final class Environment {
    static final String DIRECTORY_DOWNLOADS = "Download", DIRECTORY_PICTURES = "Pictures";
    static File getExternalStoragePublicDirectory(String folder) {
      assert Build.VERSION.SDK_INT < 29;
      return root.resolve(folder).toFile();
    }
  }
  static final class AndroidUtilities {
    static String generateFileName(int type, String ext) {
      assert type == 0 && ext.equals("jpg");
      return "IMG_001.jpg";
    }
  }
  static final class MimeTypeMap {
    static MimeTypeMap getSingleton() { return new MimeTypeMap(); }
    String getMimeTypeFromExtension(String ext) {
      return switch (ext) {
        case "jpg" -> "image/jpeg";
        case "pdf" -> "application/pdf";
        case "zip" -> "application/zip";
        case "txt" -> "text/plain";
        default -> null;
      };
    }
  }

  static Path root;
  static final Context app = new Context();
  static String scenario, mime;
  static int account = 1, opened, published, deleted;
  static boolean injected;
  static long written;
  static Path result;

  // 两条路径共用真实文件流。仅在故障用例中模拟空间耗尽、中断、账号变更或落盘损坏。
  static final class FileOutputStream extends java.io.FileOutputStream {
    final File file;
    FileOutputStream(File file) throws IOException {
      super(file);
      this.file = file;
      opened++;
    }
    @Override public void write(byte[] bytes, int offset, int count) throws IOException {
      if (scenario.equals("full")) {
        super.write(bytes, offset, count / 2);
        injected = true;
        throw new IOException("存储空间不足");
      }
      super.write(bytes, offset, count);
      written += count;
      if (scenario.equals("interrupt")) {
        injected = true;
        Thread.currentThread().interrupt();
      } else if (scenario.equals("switched")) {
        injected = true;
        account = 2;
      }
    }
    @Override public void close() throws IOException {
      super.close();
      if (injected) return;
      switch (scenario) {
        case "revoked" -> account = 2;
        case "corrupt", "short", "extra" -> {
          try (RandomAccessFile data = new RandomAccessFile(file, "rw")) {
            if (scenario.equals("corrupt")) {
              data.seek(data.length() - 1);
              int last = data.read();
              data.seek(data.length() - 1);
              data.write(last ^ 1);
            } else {
              data.setLength(data.length() + (scenario.equals("short") ? -1 : 1));
            }
          }
        }
        default -> { return; }
      }
      injected = true;
    }
  }

  static final class MediaScannerConnection {
    interface OnScanCompletedListener {
      void onScanCompleted(String path, Uri uri);
    }
    static void scanFile(Context context, String[] paths, String[] types, OnScanCompletedListener callback) throws IOException {
      assert Build.VERSION.SDK_INT < 29 && context == app && paths.length == 1 && types.length == 1;
      Path target = Path.of(paths[0]);
      assert Files.isRegularFile(target) && account == 1;
      if (scenario.equals("scan") || scenario.equals("photoScanThrow")) {
        injected = true;
        throw new IOException("媒体扫描失败");
      }
      if (scenario.equals("photoScanTimeout")) {
        injected = true;
        return;
      }
      if (scenario.equals("photoScanInterrupt")) {
        injected = true;
        Thread.currentThread().interrupt();
        return;
      }
      if (types[0].equals("image/jpeg")) {
        // 请求返回后才收到相册收录结果。失败时系统返回空地址。
        new Thread(() -> {
          try {
            Thread.sleep(30);
          } catch (InterruptedException ex) {
            throw new AssertionError(ex);
          }
          if (scenario.equals("photoScanNull")) {
            injected = true;
            if (callback != null) callback.onScanCompleted(paths[0], null);
            return;
          }
          result = target;
          mime = types[0];
          published++;
          if (callback != null) callback.onScanCompleted(paths[0], Uri.ROW);
        }).start();
        return;
      }
      result = target;
      mime = types[0];
      published++;
    }
  }

  enum Uri { IMAGES, DOWNLOADS, ROW }
  static final class MediaStore {
    static final String VOLUME_EXTERNAL_PRIMARY = "external_primary";
    static class MediaColumns {
      static final String DISPLAY_NAME = "_display_name", MIME_TYPE = "mime_type",
          RELATIVE_PATH = "relative_path", IS_PENDING = "is_pending";
    }
    static class Images {
      static class Media {
        static Uri getContentUri(String volume) {
          assert VOLUME_EXTERNAL_PRIMARY.equals(volume);
          return Uri.IMAGES;
        }
      }
    }
    static class Downloads {
      static Uri getContentUri(String volume) {
        assert VOLUME_EXTERNAL_PRIMARY.equals(volume);
        return Uri.DOWNLOADS;
      }
    }
  }
  static class ContentValues extends HashMap<String, Object> {}
  static class Cursor implements AutoCloseable {
    boolean moveToFirst() { return true; }
    String getString(int i) { assert i == 0; return result.getFileName().toString(); }
    public void close() {}
  }
  static final class Context {
    final ContentResolver resolver = new ContentResolver();
    ContentResolver getContentResolver() {
      assert Build.VERSION.SDK_INT >= 29;
      return resolver;
    }
  }
  static final class ContentResolver extends MediaStore.MediaColumns {
    Path pending;
    String requested;
    Uri insert(Uri collection, ContentValues values) throws IOException {
      boolean photo = scenario.equals("photo");
      assert collection == (photo ? Uri.IMAGES : Uri.DOWNLOADS);
      assert pending == null && values.get(IS_PENDING).equals(1);
      String folder = (String) values.get(RELATIVE_PATH);
      assert folder.equals(photo ? "Pictures/Telegram/" : "Download/Telegram/");
      requested = (String) values.get(DISPLAY_NAME);
      assert Path.of(requested).getFileName().toString().equals(requested);
      mime = (String) values.get(MIME_TYPE);
      pending = Files.createTempFile(Files.createDirectories(root.resolve(folder)), ".pending-", ".tmp");
      return Uri.ROW;
    }
    OutputStream openOutputStream(Uri row) throws IOException {
      assert row == Uri.ROW && pending != null;
      return new FileOutputStream(pending.toFile());
    }
    InputStream openInputStream(Uri row) throws IOException {
      assert row == Uri.ROW && pending != null;
      return Files.newInputStream(pending);
    }
    int update(Uri row, ContentValues values, String filter, String[] args) throws IOException {
      assert row == Uri.ROW && values.equals(Map.of(IS_PENDING, 0)) && account == 1;
      if (scenario.equals("publish")) {
        injected = true;
        return 0;
      }
      // 模拟系统发布时才发现其他应用的同名文件，要求调用方读回系统实际分配的名称。
      Path target = pending.resolveSibling(requested);
      if (Files.exists(target)) {
        assert requested.equals("原件.zip");
        target = pending.resolveSibling("原件 (2).zip");
      }
      result = Files.move(pending, target);
      pending = null;
      published++;
      return 1;
    }
    int delete(Uri row, String filter, String[] args) throws IOException {
      assert row == Uri.ROW && pending != null;
      Files.delete(pending);
      pending = null;
      deleted++;
      return 1;
    }
    Cursor query(Uri row, String[] columns, String filter, String[] args, String sort) {
      assert row == Uri.ROW && pending == null && Arrays.equals(columns, new String[]{DISPLAY_NAME});
      if (scenario.equals("metadata")) {
        injected = true;
        throw new IllegalStateException("文件已发布，媒体信息暂不可读");
      }
      return new Cursor();
    }
  }

  static byte[] sample(int size) {
    byte[] bytes = new byte[size];
    new Random(17).nextBytes(bytes);
    return bytes;
  }
  static String save(boolean photo, String name, byte[] bytes) throws Exception {
    return RecallExport.save(app, photo, name, bytes, () -> account == 1);
  }
  static void success(boolean photo, String original, String expected, String type, byte[] bytes) throws Exception {
    byte[] before = bytes.clone();
    int previous = published;
    String actual = save(photo, original, bytes);
    assert expected.equals(actual) : actual;
    assert type.equals(mime) : mime;
    assert published == previous + 1 && deleted == 0 && app.resolver.pending == null;
    assert result.equals(root.resolve(photo ? "Pictures/Telegram" : "Download/Telegram").resolve(expected));
    assert Arrays.equals(before, Files.readAllBytes(result)) && Arrays.equals(before, bytes);
  }
  static void failure(byte[] bytes) throws Exception {
    failure(false, bytes);
  }
  static void failure(boolean photo, byte[] bytes) throws Exception {
    try {
      save(photo, "原件.zip", bytes);
      throw new AssertionError("意外导出成功 " + scenario);
    } catch (IOException expected) {
      if (Set.of("interrupt", "denied", "switched", "revoked").contains(scenario))
        assert expected instanceof InterruptedIOException : expected;
      if (scenario.equals("photoScanInterrupt"))
        assert expected instanceof InterruptedIOException && Thread.currentThread().isInterrupted() : expected;
    } finally {
      Thread.interrupted();
    }
    assert published == 0 && app.resolver.pending == null;
    assert deleted == (Build.VERSION.SDK_INT >= 29 ? opened : 0);
  }
  static void checkFiles(String... expected) throws IOException {
    try (var files = Files.walk(root)) {
      var actual = files.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
          .map(p -> root.relativize(p).toString()).sorted().toList();
      assert actual.equals(Arrays.stream(expected).sorted().toList()) : actual;
    }
  }

  public static void main(String[] args) throws Exception {
    Build.VERSION.SDK_INT = Integer.parseInt(args[0]);
    scenario = args[1];
    root = Path.of("").toRealPath();
    String dir = "Download/Telegram/";
    switch (scenario) {
      case "photo" -> {
        success(true, "忽略.zip", "IMG_001.jpg", "image/jpeg", new byte[]{-1, -40, -1, 1, -1, -39});
        checkFiles("Pictures/Telegram/IMG_001.jpg");
      }
      case "photoScanThrow", "photoScanNull", "photoScanTimeout", "photoScanInterrupt" -> {
        Path original = Files.createDirectories(root.resolve("Pictures/Telegram")).resolve("IMG_001.jpg");
        Files.writeString(original, "原图");
        failure(true, new byte[]{-1, -40, -1, 1, -1, -39});
        assert injected && opened == 1 : scenario;
        checkFiles("Pictures/Telegram/IMG_001.jpg");
        assert Files.readString(original).equals("原图");
      }
      case "file" -> {
        success(false, "报告 第二版.PDF", "报告 第二版.PDF", "application/pdf", sample(RecallAttachment.MAX_BYTES));
        checkFiles(dir + "报告 第二版.PDF");
      }
      case "old" -> {
        success(false, null, "附件.pdf", "application/pdf", "%PDF-1.7".getBytes(StandardCharsets.US_ASCII));
        success(false, "", "附件.zip", "application/zip", new byte[]{80, 75, 3, 4});
        success(false, "..", "附件.txt", "text/plain", "合成说明".getBytes(StandardCharsets.UTF_8));
        success(false, null, "附件.bin", "application/octet-stream", new byte[]{0, 1, 2});
        checkFiles(dir + "附件.pdf", dir + "附件.zip", dir + "附件.txt", dir + "附件.bin");
      }
      case "names" -> {
        success(false, "../路径/..\\..合成\u202e:\n?.zip ", "合成____.zip", "application/zip", sample(32));
        String longName = "📎".repeat(90) + ".zip", shortName = "📎".repeat(49) + ".zip";
        success(false, longName, shortName, "application/zip", sample(33));
        checkFiles(dir + "合成____.zip", dir + shortName);
      }
      case "limits" -> {
        failure(null);
        failure(new byte[0]);
        failure(new byte[RecallAttachment.MAX_BYTES + 1]);
        assert opened == 0 && !Files.exists(root.resolve("Download"));
        checkFiles();
      }
      case "link" -> {
        Path outside = Files.createDirectory(root.resolve("outside"));
        Files.createDirectory(root.resolve("Download"));
        Files.createSymbolicLink(root.resolve(dir), outside);
        failure(sample(11));
        assert opened == 0;
        checkFiles();
      }
      case "metadata" -> {
        success(false, "原件.zip", "原件.zip", "application/zip", sample(65537));
        assert injected;
        checkFiles(dir + "原件.zip");
      }
      default -> {
        Files.createDirectories(root.resolve(dir));
        Path first = Files.writeString(root.resolve(dir + "原件.zip"), "原件一");
        Path second = Files.writeString(root.resolve(dir + "原件 (1).zip"), "原件二");
        byte[] bytes = sample(2 * 1024 * 1024 + 7);
        if (scenario.equals("collision")) {
          success(false, "原件.zip", "原件 (2).zip", "application/zip", bytes);
          checkFiles(dir + "原件.zip", dir + "原件 (1).zip", dir + "原件 (2).zip");
        } else {
          if (scenario.equals("denied")) account = 2;
          failure(bytes);
          if (scenario.equals("denied")) assert opened == 0;
          else assert injected && opened == 1 : scenario;
          if (scenario.equals("switched") || scenario.equals("interrupt"))
            assert written > 0 && written < bytes.length : written;
          checkFiles(dir + "原件.zip", dir + "原件 (1).zip");
        }
        assert Files.readString(first).equals("原件一") && Files.readString(second).equals("原件二");
      }
    }
  }
}
