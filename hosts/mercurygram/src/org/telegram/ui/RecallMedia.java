// SPDX-License-Identifier: GPL-2.0-or-later
// illgram integration for Mercurygram/Mercurygram de8f1c5249ce884b834ccd611c411c0e8afc3dbf.
// Reuse FileLoader's cache names and TLRPC.PhotoSize locations. Never follow message-supplied paths.
package org.telegram.ui;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.Toast;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.fluxgram.ui.RecallAttachment;
import org.fluxgram.ui.RecallVault.Row;
import org.fluxgram.ui.UiText;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.RecallSettings.State;

import static org.fluxgram.ui.RecallAttachment.PHOTO;
import static org.fluxgram.ui.RecallAttachment.FILE;
import static org.fluxgram.ui.RecallAttachment.MAX_BYTES;

/** Only a completed attachment in this app's cache can become an encrypted local copy. */
public final class RecallMedia {
  private RecallMedia() {}

  private static int since(State s, int kind) {
    return kind == PHOTO ? s.photos : kind == FILE ? s.filesSince : 0;
  }

  static String label(int kind) {
    if (kind == PHOTO) return UiText.pick("[照片] 点按查看本机副本", "[Photo] Tap to view local copy");
    if (kind == FILE) return UiText.pick("[文件] 点按查看本机副本", "[File] Tap to view local copy");
    throw new IllegalArgumentException();
  }

  private static boolean ordinary(TLRPC.MessageMedia media) {
    return (media.flags & 4) == 0 && !media.nopremium && !media.live_photo && !media.voice && !media.round
        && !media.video && media.video_cover == null && media.video_timestamp == 0 && media.stars_amount == 0
        && media.extended_media.isEmpty() && media.alt_documents.isEmpty()
        && (media.attachPath == null || media.attachPath.isEmpty());
  }

  static boolean captionPhoto(TLRPC.MessageMedia media) {
    if (media == null || media.getClass() != TLRPC.TL_messageMediaPhoto.class || !ordinary(media)) return false;
    TLRPC.Photo p = media.photo;
    return media.document == null && p != null && p.getClass() == TLRPC.TL_photo.class
        && p.id > 0 && p.dc_id > 0 && p.video_sizes.isEmpty();
  }

  // The surrounding deletion pipeline verifies the dialog, sender, storage record and update batch.
  static int kind(State s, long peer, TLRPC.Message m) {
    if (s == null || m == null || m.media == null) return 0;
    TLRPC.MessageMedia media = m.media;
    int k = media.getClass() == TLRPC.TL_messageMediaPhoto.class ? PHOTO
        : media.getClass() == TLRPC.TL_messageMediaDocument.class ? FILE : 0;
    if (k == 0 || !PrivateRecalls.safe(s.uid, peer, since(s, k), m) || !PrivateRecalls.visibleId(s, peer, m.id)
        || !ordinary(media)) return 0;
    if (k == PHOTO) {
      TLRPC.Photo p = media.photo;
      if (!captionPhoto(media)) return 0;
      if (!validSize(p, photoSize(p, true)) && !validSize(p, photoSize(p, false))) return 0;
    } else {
      TLRPC.Document d = media.document;
      if (media.photo != null || d == null || d.getClass() != TLRPC.TL_document.class
          || d.id <= 0 || d.dc_id <= 0 || d.key != null || d.iv != null || d.size <= 0
          || d.localPath != null && !d.localPath.isEmpty() || !d.video_thumbs.isEmpty()
          || d.mime_type == null || d.attributes == null) return 0;
      String mime = d.mime_type.toLowerCase(Locale.ROOT);
      if (!mime.startsWith("application/") && !mime.startsWith("text/")) return 0;
      for (TLRPC.DocumentAttribute attr : d.attributes)
        if (!(attr instanceof TLRPC.TL_documentAttributeFilename)) return 0;
    }
    return k;
  }

  private static TLRPC.PhotoSize photoSize(TLRPC.Photo photo, boolean high) {
    return FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize(high), false, null, true);
  }

  private static boolean validSize(TLRPC.Photo p, TLRPC.PhotoSize size) {
    return size != null && (size.getClass() == TLRPC.TL_photoSize.class
        || size.getClass() == TLRPC.TL_photoSizeProgressive.class) && size.size > 0
        && size.w > 0 && size.h > 0 && size.type != null && size.type.matches("[mxyw]")
        && size.location instanceof TLRPC.TL_fileLocationToBeDeprecated
        && size.location.volume_id == -p.id && size.location.local_id == size.type.charAt(0)
        && size.location.key == null && size.location.iv == null;
  }

  // Do not call getPathToAttach: it accepts localPath and the selected account's path database.
  private static boolean trusted(Context c, File dir, int type) throws IOException {
    if (dir == null || !dir.isAbsolute() || !dir.equals(dir.getCanonicalFile())) return false;
    if (type == FileLoader.MEDIA_DIR_CACHE) {
      if (dir.equals(c.getCacheDir())) return true;
      for (File root : c.getExternalCacheDirs()) if (dir.equals(root)) return true;
    } else {
      String suffix = type == FileLoader.MEDIA_DIR_IMAGE ? "Telegram/Telegram Images"
          : type == FileLoader.MEDIA_DIR_FILES ? "Telegram/Telegram Files" : "Telegram/Telegram Documents";
      for (File root : c.getExternalFilesDirs(null))
        if (root != null && dir.equals(new File(root, suffix))) return true;
    }
    return false;
  }

  private static boolean matches(StructStat expected, StructStat actual, int length) {
    return OsConstants.S_ISREG(actual.st_mode) && actual.st_size == length
        && actual.st_dev == expected.st_dev && actual.st_ino == expected.st_ino
        && actual.st_mtime == expected.st_mtime
        && (actual.st_nlink == 0 || actual.st_nlink == 1 && actual.st_ctime == expected.st_ctime);
  }

  // The storage queue runs before the host enqueues unlink. Hold only a descriptor, never the
  // payload, until the live UI policy is checked. Bound outstanding handles across all accounts.
  static final int BATCH_SIZE = 32;
  private static final java.util.concurrent.Semaphore slots = new java.util.concurrent.Semaphore(BATCH_SIZE);

  static final class Pending implements AutoCloseable {
    final TLRPC.Message message;
    final TLRPC.PhotoSize size;
    final String key;
    final File file;
    final StructStat before;
    private FileDescriptor fd;

    Pending(TLRPC.Message message, TLRPC.PhotoSize size, String key, File file, StructStat before) {
      this.message = message;
      this.size = size;
      this.key = key;
      this.file = file;
      this.before = before;
    }

    boolean deferred() { return fd == null; }

    boolean originalFile() {
      try {
        StructStat current = Os.lstat(file.getPath());
        return current.st_nlink == 1 && matches(before, current, (int) before.st_size)
            && file.equals(file.getCanonicalFile());
      } catch (IOException | ErrnoException | RuntimeException missing) {
        return false;
      }
    }

    // 串行文件队列保留一个名额，避免其他账号的预取占满后在存储队列互等。
    // 预取满额只留原文件身份；分批打开时再次核对，绝不读取同路径的新文件。
    boolean prepare(boolean prefetch) {
      if (fd != null) return true;
      synchronized (slots) {
        if (prefetch && slots.availablePermits() <= 1) return true;
        if (!slots.tryAcquire()) return false;
      }
      boolean opened = false;
      try {
        opened = (prefetch || originalFile()) && openFile();
        return opened;
      } catch (IOException | ErrnoException | RuntimeException unavailable) {
        return false;
      } finally {
        if (!opened) {
          if (fd == null) slots.release();
          else close();
        }
      }
    }

    private boolean openFile() throws IOException, ErrnoException {
      fd = Os.open(file.getPath(), OsConstants.O_RDONLY | OsConstants.O_CLOEXEC
          | OsConstants.O_NOFOLLOW | OsConstants.O_NONBLOCK, 0);
      StructStat actual = Os.fstat(fd);
      return actual.st_nlink == 1 && matches(before, actual, (int) before.st_size)
          && file.equals(file.getCanonicalFile());
    }

    boolean intact(int length) throws ErrnoException, IOException {
      StructStat now = Os.fstat(fd);
      if (!matches(before, now, length)) return false;
      // Only the original, verified inode may outlive its last directory entry.
      if (now.st_nlink == 0) return !file.exists();
      try {
        return matches(before, Os.lstat(file.getPath()), length) && file.equals(file.getCanonicalFile());
      } catch (ErrnoException error) {
        if (error.errno != OsConstants.ENOENT) throw error;
        now = Os.fstat(fd);
        return now.st_nlink == 0 && matches(before, now, length) && !file.exists();
      }
    }

    @Override public void close() {
      if (fd == null) return;
      try {
        Os.close(fd);
      } catch (ErrnoException ignored) {
        // Never retry close: the OS may already have reassigned the descriptor.
      } finally {
        fd = null;
        slots.release();
      }
    }
  }

  private static Pending open(TLRPC.Message m, TLRPC.PhotoSize size, String key,
      int type, String name, int length) throws IOException, ErrnoException {
    File dir = FileLoader.checkDirectory(type);
    if (!trusted(ApplicationLoader.applicationContext, dir, type)) return null;
    File file = new File(dir, name);
    if (!file.isFile() || !file.equals(file.getCanonicalFile())) return null;
    StructStat before = Os.lstat(file.getPath());
    if (before.st_nlink != 1 || !matches(before, before, length)) return null;
    Pending result = new Pending(m, size, key, file, before);
    return result.prepare(true) ? result : null;
  }

  // FileLoader may rename a document to e.g. "notes (1).txt". Require both account-local
  // database bindings and the exact app directory. Never try a sender-supplied filename.
  private static String registeredName(FileLoader loader, Row row, TLRPC.Document doc, long deadline) {
    if (deadline - System.nanoTime() <= 0) return null;
    FilePathDatabase db = loader.getFileDatabase();
    java.util.concurrent.FutureTask<String> lookup = new java.util.concurrent.FutureTask<>(() -> {
      db.ensureDatabaseCreated();
      String path = db.getPath(doc.id, doc.dc_id, FileLoader.MEDIA_DIR_DOCUMENT, false);
      if (path == null) return null;
      File file = new File(path);
      File dir = FileLoader.checkDirectory(FileLoader.MEDIA_DIR_FILES);
      if (dir == null || !dir.equals(file.getParentFile()) || !file.equals(file.getCanonicalFile())) return null;
      String name = file.getName();
      String lower = name.toLowerCase(Locale.ROOT);
      if (name.startsWith(".") || lower.endsWith(".temp") || lower.endsWith(".enc")) return null;
      FilePathDatabase.FileMeta meta = db.getFileDialogId(file, new FilePathDatabase.FileMeta());
      return meta != null && meta.dialogId == row.peer && meta.messageId == row.id
          && meta.messageType == MessageObject.TYPE_FILE ? name : null;
    });
    if (!db.getQueue().postRunnable(lookup)) return null;
    try {
      return lookup.get(deadline - System.nanoTime(), java.util.concurrent.TimeUnit.NANOSECONDS);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return null;
    } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException unavailable) {
      return null;
    } finally {
      lookup.cancel(false);
    }
  }

  private static Pending find(FileLoader loader, Row row, TLRPC.Message m, TLRPC.PhotoSize size, long deadline)
      throws IOException, ErrnoException {
    String key;
    int type, length;
    if (row.kind == PHOTO) {
      if (!validSize(m.media.photo, size) || size.size > MAX_BYTES) return null;
      key = FileLoader.getAttachFileName(size);
      if (!("-" + m.media.photo.id + "_" + size.location.local_id + ".jpg").equals(key)) return null;
      length = size.size;
      type = FileLoader.MEDIA_DIR_IMAGE;
    } else {
      TLRPC.Document doc = m.media.document;
      if (doc.size > MAX_BYTES) return null;
      key = FileLoader.getAttachFileName(doc);
      if (key == null || key.toLowerCase(Locale.ROOT).endsWith(".temp")
          || !key.matches(doc.dc_id + "_" + doc.id + "(?:\\.[a-zA-Z0-9]{1,16})?")) return null;
      length = (int) doc.size;
      type = FileLoader.MEDIA_DIR_DOCUMENT;
    }
    if (loader.isLoadingFile(key)) return null;
    Pending hit = open(m, size, key, type, key, length);
    if (hit == null) hit = open(m, size, key, FileLoader.MEDIA_DIR_CACHE, key, length);
    if (hit == null && row.kind == FILE) {
      String name = registeredName(loader, row, m.media.document, deadline);
      if (name != null) hit = open(m, null, key, FileLoader.MEDIA_DIR_FILES, name, length);
    }
    return hit;
  }

  static Pending pin(State s, Row row, TLRPC.Message m, long deadline) {
    if (s == null || !s.enabled() || !s.current() || row == null || row.kind == 0
        || kind(s, row.peer, m) != row.kind || row.id != m.id || row.date != m.date
        || row.sender != PrivateRecalls.sender(row.peer, m)) return null;
    Pending hit = null;
    try {
      FileLoader loader = FileLoader.getInstance(s.slot);
      TLRPC.PhotoSize full = row.kind == PHOTO ? photoSize(m.media.photo, true) : null;
      hit = find(loader, row, m, full, deadline);
      if (hit == null && row.kind == PHOTO) {
        TLRPC.PhotoSize normal = photoSize(m.media.photo, false);
        if (normal != full) hit = find(loader, row, m, normal, deadline);
      }
      return hit;
    } catch (IOException | ErrnoException | RuntimeException unavailable) {
      return null;
    }
  }

  private static RecallAttachment attachments(State s) {
    return new RecallAttachment(ApplicationLoader.applicationContext, s.epoch, s.owner);
  }

  /** Read and encrypt only on RecallSettings.IO after eligible() and allowedNow(). */
  static boolean save(State s, Row row, Pending source) throws IOException {
    TLRPC.Message m = source.message;
    if (!s.enabled() || !s.current() || kind(s, row.peer, m) != row.kind
        || row.id != m.id || row.date != m.date || row.sender != PrivateRecalls.sender(row.peer, m)) return false;
    FileLoader loader = FileLoader.getInstance(s.slot);
    if (loader.isLoadingFile(source.key) || !source.prepare(false)) return false;
    int length = (int) source.before.st_size;
    byte[] bytes = new byte[length];
    try {
      if (!source.intact(length)) return false;
      for (int at = 0; at < length;) {
        int count = Os.read(source.fd, bytes, at, length - at);
        if (count <= 0) return false;
        at += count;
      }
      if (!source.intact(length)) return false;
      if (row.kind == PHOTO) {
        BitmapFactory.Options bounds = photoBounds(bytes);
        TLRPC.PhotoSize size = source.size;
        if (bounds == null || bounds.outWidth != size.w || bounds.outHeight != size.h) return false;
      }
      if (loader.isLoadingFile(source.key) || !s.enabled() || !s.current() || kind(s, row.peer, m) != row.kind) return false;
      attachments(s).put(row.peer, row.id, row.kind, bytes);
      return true;
    } catch (ErrnoException unavailable) {
      throw new IOException(UiText.pick("无法读取本机缓存", "Cannot read the local cache"));
    } finally {
      Arrays.fill(bytes, (byte) 0);
    }
  }

  private static BitmapFactory.Options photoBounds(byte[] bytes) {
    int n = bytes.length;
    if (n < 4 || bytes[0] != -1 || bytes[1] != -40 || bytes[n-2] != -1 || bytes[n-1] != -39) return null;
    BitmapFactory.Options bounds = new BitmapFactory.Options();
    bounds.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(bytes, 0, n, bounds);
    if (!"image/jpeg".equals(bounds.outMimeType) || bounds.outWidth <= 0 || bounds.outHeight <= 0
        || bounds.outWidth > 8192 || bounds.outHeight > 8192
        || (long) bounds.outWidth * bounds.outHeight > 25000000L) return null;
    return bounds;
  }

  private static Bitmap decode(byte[] bytes) {
    BitmapFactory.Options bounds = photoBounds(bytes);
    if (bounds == null) return null;
    bounds.inJustDecodeBounds = false;
    bounds.inSampleSize = 1;
    while (Math.max(bounds.outWidth, bounds.outHeight) / bounds.inSampleSize > 1280)
      bounds.inSampleSize *= 2;
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
  }

  // No WebView, third-party viewers, content URIs or plaintext temporary files.
  private static String filePreview(byte[] bytes) {
    String size = bytes.length + UiText.pick(" 字节", " bytes");
    String details = size + UiText.pick("（仅文件信息）\n\n仅支持预览 ", " (details only)\n\nPreview only supports ")
        + "UTF-8" + UiText.pick(" 纯文本。这类文件请保存到手机后打开。", " plain text. Save this file to your device to open it.");
    if (bytes.length >= 5 && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D'
        && bytes[3] == 'F' && bytes[4] == '-') return "PDF · " + details;
    if (bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K' && ((bytes[2] == 3 && bytes[3] == 4)
        || (bytes[2] == 5 && bytes[3] == 6) || (bytes[2] == 7 && bytes[3] == 8))) return "ZIP · " + details;
    int length = Math.min(bytes.length, 16384);
    try {
      CharBuffer chars = CharBuffer.allocate(length);
      java.nio.charset.CoderResult result = StandardCharsets.UTF_8.newDecoder().decode(
          ByteBuffer.wrap(bytes, 0, length), chars, length == bytes.length);
      if (result.isError()) result.throwException();
      chars.flip();
      for (int i = 0; i < chars.length(); i++) {
        char c = chars.charAt(i);
        if (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')
          return UiText.pick("二进制文件 · ", "Binary file · ") + details;
      }
      return size + (bytes.length > length ? UiText.pick("（仅显示开头）", " (start only)") : "") + "\n\n" + chars;
    } catch (CharacterCodingException binary) {
      return UiText.pick("二进制文件 · ", "Binary file · ") + details;
    }
  }

  // Only the originating foreground chat may receive feedback. Never include message data in a toast.
  private static void hint(ChatActivity host, int slot, long peer, String message) {
    if (slot != UserConfig.selectedAccount || slot != host.getCurrentAccount() || peer != host.getDialogId()
        || host.isPaused() || host.getParentActivity() == null || host.getParentActivity().isFinishing()
        || host.getParentActivity().isDestroyed()) return;
    Toast.makeText(host.getParentActivity(), message, Toast.LENGTH_SHORT).show();
  }

  private static String saveError() {
    return UiText.pick("未能保存到手机，请检查可用空间、聊天权限及本机副本后重试。", "Couldn’t save to device. Check free space, chat permissions and the local copy, then try again.");
  }

  public static void saveFailed(ChatActivity host, int slot, long peer) {
    hint(host, slot, peer, saveError());
  }

  public static void openFailed(ChatActivity host, int slot, long peer, boolean media) {
    hint(host, slot, peer, media
        ? UiText.pick("无法预览这份本机副本，请检查副本是否仍可用后重试。", "Preview unavailable. Check that the local copy is still available and try again.")
        : UiText.pick("无法打开编辑记录，请检查编辑记录开关和聊天权限后重试。", "Can’t open edit history. Check the edit history setting and chat permissions, then try again."));
  }

  public static void preview(ChatActivity host, MessageObject item) {
    start(host, item, false);
  }

  public static void confirmSave(ChatActivity host, MessageObject item) {
    start(host, item, true);
  }

  // 仅在主线程使用。读取期间的连点沿用第一次请求，不能把它当成预览失败。
  private static java.lang.ref.WeakReference<Preview> opening = new java.lang.ref.WeakReference<>(null);

  private static void start(ChatActivity host, MessageObject item, boolean save) {
    Preview last = opening.get();
    if (!save && last != null && !last.cancelled && !last.saving && last.host == host && last.item == item) return;
    State s = RecallSettings.active(host.getCurrentAccount());
    if (s == null || item == null || item.messageOwner == null || item.messageOwner.from_id == null) {
      if (save) saveFailed(host, host.getCurrentAccount(), host.getDialogId());
      else openFailed(host, host.getCurrentAccount(), host.getDialogId(), true);
      return;
    }
    Preview view = new Preview(host, item, s);
    if (save) view.confirm();
    else if (view.visible()) {
      opening = new java.lang.ref.WeakReference<>(view);
      view.verify(false);
    }
    else view.fail();
  }

  private static final class Preview implements PrivateRecalls.Listener {
    final ChatActivity host;
    final MessageObject item;
    final State state;
    final int id, kind, date;
    final long peer, received, sender;
    Bitmap image;
    String text;
    AlertDialog dialog;
    boolean saving;
    boolean proceed;
    // 用户点过“确认保存”。此后离开聊天页不影响导出，撤权、清除和换号仍会中止。
    volatile boolean confirmed;
    volatile Context destination;
    volatile boolean cancelled;

    Preview(ChatActivity host, MessageObject item, State state) {
      this.host = host;
      this.item = item;
      this.state = state;
      peer = host.getDialogId();
      id = item.getId();
      kind = item.illgramRecallKind;
      date = item.messageOwner.date;
      received = item.illgramRecallTime;
      sender = MessageObject.getPeerId(item.messageOwner.from_id);
    }

    boolean active() {
      return !cancelled && state.slot == UserConfig.selectedAccount
          && since(state, kind) > 0 && state.current() && state.enabled()
          && PrivateRecalls.visibleId(state, peer, id);
    }

    boolean onPage() {
      return host.getCurrentAccount() == state.slot && host.getDialogId() == peer
          && !host.isPaused() && host.getParentActivity() != null
          && !host.getParentActivity().isFinishing() && !host.getParentActivity().isDestroyed();
    }

    boolean visible() {
      return active() && onPage()
          && host.getChatMode() == ChatActivity.MODE_DEFAULT && !host.isThreadChat() && !host.isTopic
          && !host.isInPreviewMode() && host.getVisibleDialog() == null && sameItem()
          && PrivateRecalls.allowedNow(state, peer);
    }

    // 确认后只核对账号和副本权限。原聊天仍在眼前时，消息被替换也要中止。
    boolean permitted() {
      if (!confirmed) return visible();
      return active() && (!onPage() || sameItem()) && PrivateRecalls.allowedNow(state, peer);
    }

    boolean sameItem() {
      return host.mgAdapterUsable() && host.mgMessagesDict0().get(id) == item
          && item.currentAccount == state.slot && item.mgDeletedGhost && !item.scheduled
          && !item.isRestrictedMessage && item.mgVaultText == null
          && item.illgramRecallKind == kind && item.illgramRecallTime == received
          && item.getId() == id && item.getDialogId() == peer && item.messageOwner != null
          && item.messageOwner.date == date && item.messageOwner.from_id != null
          && MessageObject.getPeerId(item.messageOwner.from_id) == sender;
    }

    // The storage and UI queues can have different protection snapshots. Check both before and after IO.
    void verify(boolean ready) {
      if (!ready) PrivateRecalls.observe(this);
      try {
        MessagesStorage db = MessagesStorage.getInstance(state.slot);
        if (!db.getStorageQueue().postRunnable(() -> checkStorage(db, ready))) unavailable();
      } catch (RuntimeException failure) {
        unavailable();
      }
    }

    void checkStorage(MessagesStorage db, boolean ready) {
      try {
        boolean ok = active() && PrivateRecalls.eligible(state, peer, db);
        AndroidUtilities.runOnUIThread(() -> {
          try {
            if (!ok || !permitted()) { fail(); return; }
            if (ready) show();
            else RecallSettings.IO.execute(this::read);
          } catch (RuntimeException failure) {
            fail();
          }
        });
      } catch (RuntimeException failure) {
        unavailable();
      }
    }

    void read() {
      byte[] bytes = null;
      try {
        // 串行读写队列可能排队很久。解密之前重新核实数据库和当前页面的保护状态。
        if (!canReadOrPublish()) { unavailable(); return; }
        Row row = state.files().get(peer, id);
        if (row == null || row.peer != peer || row.id != id || row.kind != kind || row.sender != sender
            || row.received != received || row.date != date || !active()) { unavailable(); return; }
        bytes = attachments(state).get(peer, id, kind);
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) { unavailable(); return; }
        if (saving) {
          // 回读原始字节。创建文件与发布前均须通过当前策略检查。
          String saved = RecallExport.save(destination, kind == PHOTO, row.fileName, bytes, this::canReadOrPublish);
          if (saved == null || saved.isEmpty()) { unavailable(); return; }
          AndroidUtilities.runOnUIThread(() -> {
            if (!cancelled) tell(kind == PHOTO
                ? UiText.pick("已保存到系统相册。", "Saved to your gallery.")
                : UiText.pick("已保存到下载目录。", "Saved to Downloads."));
            close();
          });
          return;
        }
        if (kind == PHOTO) {
          image = decode(bytes);
          if (image == null) { unavailable(); return; }
        } else {
          text = filePreview(bytes);
        }
        verify(true);
      } catch (Exception error) {
        unavailable();
      } finally {
        if (bytes != null) Arrays.fill(bytes, (byte) 0);
      }
    }

    // 已确认的导出可能在离页后结束，用应用上下文告知结果。换号后不提示，也不带消息内容。
    void tell(String message) {
      if (state.slot == UserConfig.selectedAccount) Toast.makeText(destination, message, Toast.LENGTH_SHORT).show();
    }

    void unavailable() {
      AndroidUtilities.runOnUIThread(this::fail);
    }

    void fail() {
      if (!cancelled) {
        if (confirmed) tell(saveError());
        else if (saving) saveFailed(host, state.slot, peer);
        else openFailed(host, state.slot, peer, true);
      }
      close();
    }

    // 只让后台读写线程限时等待，数据库和界面线程互不等待。
    boolean canReadOrPublish() throws Exception {
      if (!active()) return false;
      MessagesStorage db = MessagesStorage.getInstance(state.slot);
      FutureTask<Boolean> storage = new FutureTask<>(() -> active() && PrivateRecalls.eligible(state, peer, db));
      FutureTask<Boolean> page = new FutureTask<>(() -> permitted() && (!saving || hasWritePermission()));
      try {
        if (!db.getStorageQueue().postRunnable(storage) || !storage.get(3, TimeUnit.SECONDS)) return false;
        AndroidUtilities.runOnUIThread(page);
        return page.get(3, TimeUnit.SECONDS) && active();
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        return false;
      } finally {
        storage.cancel(false);
        page.cancel(false);
      }
    }

    boolean hasWritePermission() {
      return Build.VERSION.SDK_INT < 23 || Build.VERSION.SDK_INT >= 29
          || destination.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
              == PackageManager.PERMISSION_GRANTED;
    }

    void confirm() {
      saving = true;
      if (!visible()) { fail(); return; }
      PrivateRecalls.observe(this);
      AlertDialog warning = new AlertDialog(host.getParentActivity(), AlertDialog.ALERT_TYPE_MESSAGE);
      warning.setTitle(UiText.pick("保存到手机", "Save to device"));
      warning.setMessage(UiText.pick("导出后是普通文件，不再加密，其他应用可能读到。", "The exported file will be unencrypted. Other apps may be able to read it.")
          + "\n\n" + (kind == PHOTO ? UiText.pick("保存位置：系统相册", "Destination: Gallery")
              : UiText.pick("保存位置：下载目录", "Destination: Downloads")));
      warning.setNegativeButton(UiText.pick("取消", "Cancel"), null);
      warning.setPositiveButton(UiText.pick("确认保存", "Confirm save"), this::requestSave);
      present(warning);
    }

    void requestSave(AlertDialog source, int which) {
      if (cancelled || dialog != source || host.getVisibleDialog() != source || !source.isShowing()) return;
      proceed = true;
      if (saving) {
        destination = host.getParentActivity().getApplicationContext();
        confirmed = true;
      }
      source.dismiss();
    }

    void present(AlertDialog next) {
      dialog = next;
      // 跟随「禁截页面照样截」。密码锁禁止截屏时，仍然保护这个独立窗口。
      boolean locked = SharedConfig.passcodeHash.length() > 0 && !SharedConfig.allowScreenCapture;
      if (next.getWindow() != null && (locked || !IllgramFeatures.on("screenshots")))
        next.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
      if (host.showDialog(next, ignored -> {
        if (cancelled || !proceed) { close(); return; }
        proceed = false;
        dialog = null;
        image = null;
        text = null;
        AndroidUtilities.runOnUIThread(() -> {
          try {
            if (!permitted()) { fail(); return; }
            if (!saving) { confirm(); return; }
            if (!hasWritePermission()) {
              if (!onPage()) { fail(); return; }
              host.getParentActivity().requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 4);
              hint(host, state.slot, peer, UiText.pick("保存需要存储权限。授权后请再次点“保存到手机”。", "Storage permission is required. Grant access, then tap Save to device again."));
              close();
              return;
            }
            verify(false);
          } catch (RuntimeException failure) {
            fail();
          }
        });
      }) == null) fail();
    }

    void show() {
      AlertDialog.Builder builder = new AlertDialog.Builder(host.getParentActivity());
      builder.setTitle(kind == PHOTO ? UiText.pick("照片 · 本机副本", "Photo · Local copy")
          : UiText.pick("文件 · 本机副本", "File · Local copy"));
      if (image != null) {
        ImageView photo = new ImageView(host.getParentActivity());
        photo.setAdjustViewBounds(true);
        photo.setMaxHeight(AndroidUtilities.dp(360));
        photo.setContentDescription(UiText.pick("本机照片副本", "Local photo copy"));
        photo.setImageBitmap(image);
        builder.setView(photo);
      } else {
        builder.setMessageTextViewClickable(false);
        builder.setMessage(text);
      }
      builder.setNegativeButton(UiText.pick("关闭", "Close"), null);
      builder.setNeutralButton(UiText.pick("保存到手机", "Save to device"), this::requestSave);
      present(builder.create());
    }

    @Override public void reset(int slot, long dialogPeer, java.util.Set<Integer> ids) {
      if (slot == state.slot && (dialogPeer == 0 || dialogPeer == peer) && (ids == null || ids.contains(id))) {
        if (dialog == null) fail();
        else close();
      }
    }

    void close() {
      cancelled = true;
      PrivateRecalls.detach(this);
      if (dialog != null && dialog.isShowing()) dialog.dismiss();
      dialog = null;
      image = null;
      text = null;
    }
  }
}
