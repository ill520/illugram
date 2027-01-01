// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.*;

/** Encrypted rows and edit history. Called on a single worker. The draft format is reused, never the draft key. */
public final class RecallVault {
  private static final String DOMAIN = "illgram.local-recalls.v1.";
  private final File root;
  private final String scope;
  private final DraftFiles.KeySource keys;
  private final RecallAttachment attachments;

  public static final class Row {
    public final int id, date, kind;
    public final long peer, received, sender;
    public final String text, fileName;

    public Row(long peer, int id, int date, long received, String text) {
      this(peer, id, date, received, text, peer);
    }

    public Row(long peer, int id, int date, long received, String text, long sender) {
      this(peer, id, date, received, text, sender, 0);
    }

    public Row(long peer, int id, int date, long received, String text, long sender, int kind) {
      this(peer, id, date, received, text, sender, kind, "");
    }

    public Row(long peer, int id, int date, long received, String text, long sender, int kind, String fileName) {
      if (kind < 0 || kind > 2 || !validPeer(peer) || (sender <= 0 && sender != peer) || (peer > 0 && peer != sender) || id <= 0 || date <= 0 || received <= 0 || text == null
          || text.isEmpty() || text.length() > (kind == RecallAttachment.PHOTO ? 4096 + 128 : 4096)) throw new IllegalArgumentException();
      this.kind = kind;
      this.peer = peer;
      this.sender = sender;
      this.id = id;
      this.date = date;
      this.received = received;
      this.text = text;
      this.fileName = kind == RecallAttachment.FILE ? safeName(fileName) : "";
    }

    // Only an export suggestion, never a path for locating a cached attachment.
    private static String safeName(String raw) {
      if (raw == null || raw.isEmpty()) return "";
      String name = raw.substring(1 + Math.max(raw.lastIndexOf('/'), raw.lastIndexOf('\\')))
          .replaceAll("[\\p{Cc}\\p{Cs}\\u061c\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069:*?\"<>|]", "_").trim();
      // Leave room for a collision suffix on filesystems with a 255-byte limit.
      if (name.getBytes(StandardCharsets.UTF_8).length > 220) name = clipName(name, 220).trim();
      return name.equals(".") || name.equals("..") ? "" : name;
    }

    private static String clipName(String name, int budget) {
      int dot = name.lastIndexOf('.');
      String extension = dot > 0 ? name.substring(dot) : "";
      int bytes = extension.getBytes(StandardCharsets.UTF_8).length;
      if (bytes <= budget - 4) budget -= bytes;
      else extension = "";
      int end = 0;
      while (end < name.length()) {
        int cp = name.codePointAt(end);
        budget -= cp < 128 ? 1 : cp < 2048 ? 2 : cp < 65536 ? 3 : 4;
        if (budget < 0) break;
        end += Character.charCount(cp);
      }
      return name.substring(0, end) + extension;
    }
  }

  public RecallVault(Context context, String epoch, String owner) {
    this(new File(context.getNoBackupFilesDir(), "illgram-recalls-v1"), epoch, owner,
        new DraftFiles.AndroidKeys(DOMAIN + epoch));
  }

  RecallVault(File parent, String epoch, String owner, DraftFiles.KeySource keys) {
    if (!UUID.fromString(epoch).toString().equals(epoch) || owner.isEmpty())
      throw new IllegalArgumentException();
    root = new File(parent, epoch);
    scope = DOMAIN + epoch + "/" + owner + "/";
    this.keys = keys;
    attachments = new RecallAttachment(parent, epoch, owner, keys);
  }

  public void prepare(boolean firstUse) throws IOException, GeneralSecurityException {
    if (keys.find() != null) return;
    if (!firstUse || root.exists()) throw new IOException(UiText.pick("缺少本机密钥", "Device key missing"));
    keys.create();
  }

  private static boolean validPeer(long peer) {
    return peer != 0 && peer > -(1L << 61) && peer < (1L << 61);
  }

  private File folder(long peer) {
    if (!validPeer(peer)) throw new IllegalArgumentException();
    String name = UUID.nameUUIDFromBytes((scope + peer).getBytes(StandardCharsets.UTF_8)).toString();
    return new File(root, name);
  }

  // 附件落盘后仍待复核的凭据。目录名不透明，内容与正式记录用同一密钥、不同用途标签加密。
  public static final class Pending {
    public final Row row;
    public final long started;
    public final int since;
    public final boolean existed;

    Pending(Row row, long started, int since, boolean existed) {
      this.row = row;
      this.started = started;
      this.since = since;
      this.existed = existed;
    }
  }

  private File waiting(long peer, int id) {
    if (!validPeer(peer) || id <= 0) throw new IllegalArgumentException();
    return new File(new File(root, "pending"), UUID.nameUUIDFromBytes(
        (scope + "pending/" + peer + "/" + id).getBytes(StandardCharsets.UTF_8)).toString());
  }

  private String waitingLabel(File dir) {
    return scope + "pending/" + dir.getName();
  }

  /** 有凭据即隐藏正式记录。凭据暂时无法解密时同样隐藏。 */
  public boolean isPending(long peer, int id) {
    File dir = waiting(peer, id);
    return dir.exists() && new DraftFiles(keys::find, dir).contains(waitingLabel(dir));
  }

  public Pending pending(long peer, int id) throws IOException {
    Pending found = readPending(waiting(peer, id));
    if (found != null && (found.row.peer != peer || found.row.id != id))
      throw new IOException(UiText.pick("无效的本机记录", "Invalid local record"));
    return found;
  }

  public Pending pending(String name) throws IOException {
    if (!UUID.fromString(name).toString().equals(name)) throw new IllegalArgumentException();
    File dir = new File(new File(root, "pending"), name);
    Pending found = readPending(dir);
    if (found == null) {
      // 建目录后、写入前退出只会留下空目录。
      if (dir.isDirectory() && DraftFiles.listAvailable(dir).length == 0) dir.delete();
    } else if (!waiting(found.row.peer, found.row.id).equals(dir)) {
      throw new IOException(UiText.pick("无效的本机记录", "Invalid local record"));
    }
    return found;
  }

  public List<String> pendingNames() throws IOException {
    List<String> names = new ArrayList<>();
    for (String name : DraftFiles.listAvailable(new File(root, "pending")))
      if (name.matches("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")) names.add(name);
    return names;
  }

  private Pending readPending(File dir) throws IOException {
    byte[] bytes = new DraftFiles(keys::find, dir).read(waitingLabel(dir));
    if (bytes == null) return null;
    try (DataInputStream data = new DataInputStream(new ByteArrayInputStream(bytes))) {
      if (data.readUnsignedByte() != 1) throw new IOException(UiText.pick("版本不符", "Version mismatch"));
      long started = data.readLong();
      int since = data.readInt();
      boolean existed = data.readBoolean();
      long peer = data.readLong();
      int id = data.readInt();
      byte[] row = new byte[data.readInt()];
      data.readFully(row);
      if (data.read() != -1) throw new IOException(UiText.pick("内容不完整", "Incomplete data"));
      return new Pending(decode(peer, id, row), started, since, existed);
    } catch (RuntimeException e) {
      throw new IOException(UiText.pick("无效的本机记录", "Invalid local record"), e);
    }
  }

  /** 写附件之前调用。写入后已自行回读核对。 */
  public void begin(Row row, long started, int since, boolean existed) throws IOException {
    if (row.kind == 0 || isPending(row.peer, row.id)) throw new IllegalArgumentException();
    byte[] content = encode(row);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (DataOutputStream data = new DataOutputStream(bytes)) {
      data.writeByte(1);
      data.writeLong(started);
      data.writeInt(since);
      data.writeBoolean(existed);
      data.writeLong(row.peer);
      data.writeInt(row.id);
      data.writeInt(content.length);
      data.write(content);
    }
    File dir = waiting(row.peer, row.id);
    new DraftFiles(keys::find, dir).write(waitingLabel(dir), bytes.toByteArray());
  }

  /** 只清凭据。凭据本身无法解密时也能清除。 */
  public void settle(long peer, int id) throws IOException {
    eraseTree(waiting(peer, id), 1);
  }

  /** 正式记录已完整落盘且与本次内容一致，不受待复核凭据影响。 */
  public boolean holds(Row row) throws IOException {
    byte[] bytes = record(row.peer, row.id).read(label(row.peer, row.id));
    return bytes != null && Arrays.equals(bytes, encode(row));
  }

  private DraftFiles record(long peer, int id) {
    if (id <= 0) throw new IllegalArgumentException();
    // The read-only key adapter cannot recreate a lost key for an empty message directory.
    return new DraftFiles(keys::find, new File(folder(peer), Integer.toString(id)));
  }

  private String label(long peer, int id) {
    return scope + peer + "/" + id;
  }

  public void put(Row row) throws IOException {
    DraftFiles file = record(row.peer, row.id);
    String label = label(row.peer, row.id);
    if (file.read(label) != null) return; // Redelivery must not move the displayed time.
    write(file, label, row);
  }

  private void write(DraftFiles file, String label, Row row) throws IOException {
    file.write(label, encode(row));
  }

  private static byte[] encode(Row row) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (DataOutputStream data = new DataOutputStream(bytes)) {
      data.writeByte(row.fileName.isEmpty() ? 2 : 3);
      data.writeByte(row.kind);
      data.writeLong(row.sender);
      data.writeInt(row.date);
      data.writeLong(row.received);
      data.writeUTF(row.text);
      if (!row.fileName.isEmpty()) data.writeUTF(row.fileName);
    }
    return bytes.toByteArray();
  }

  public Row get(long peer, int id) throws IOException {
    if (isPending(peer, id)) return null;
    byte[] bytes = record(peer, id).read(label(peer, id));
    return decode(peer, id, bytes);
  }

  private Row decode(long peer, int id, byte[] bytes) throws IOException {
    if (bytes == null) return null;
    try (DataInputStream data = new DataInputStream(new ByteArrayInputStream(bytes))) {
      int version = data.readUnsignedByte();
      if (version != 2 && version != 3 && (version != 1 || peer < 0))
        throw new IOException(UiText.pick("版本不符", "Version mismatch"));
      int kind = version == 1 ? 0 : data.readUnsignedByte();
      long sender = version == 1 ? peer : data.readLong();
      int date = data.readInt();
      long time = data.readLong();
      String text = data.readUTF();
      String fileName = version == 3 ? data.readUTF() : "";
      if (data.read() != -1) throw new IOException(UiText.pick("内容不完整", "Incomplete data"));
      return new Row(peer, id, date, time, text, sender, kind, fileName);
    } catch (IllegalArgumentException e) {
      throw new IOException(UiText.pick("无效的本机记录", "Invalid local record"), e);
    }
  }

  public List<Integer> ids(long peer) throws IOException {
    return numbers(folder(peer));
  }

  private static List<Integer> numbers(File dir) throws IOException {
    String[] names = DraftFiles.listAvailable(dir);
    List<Integer> result = new ArrayList<>();
    for (String name : names) {
      try {
        int id = Integer.parseInt(name);
        if (id > 0 && Integer.toString(id).equals(name)) result.add(id);
      } catch (NumberFormatException unrelated) {
        // Ignore unrelated files, never interpret a path as a message id.
      }
    }
    result.sort(Collections.reverseOrder());
    return result;
  }

  // Each previous version has its own authenticated record. Never rewrite a live message.
  private File directory(long peer, int id) {
    if (id <= 0) throw new IllegalArgumentException();
    return new File(folder(peer), Integer.toString(id));
  }

  private DraftFiles revision(long peer, int id, int n) {
    return new DraftFiles(keys::find, new File(directory(peer, id), Integer.toString(n)));
  }

  private Row readEdit(long peer, int id, int n) throws IOException {
    return decode(peer, id, revision(peer, id, n).read(label(peer, id) + "/edit/" + n));
  }

  // A new vault is used for each queued operation. Report a gap once per read or write batch.
  private boolean unreadableEdits;

  public boolean hasUnreadableEdits() {
    return unreadableEdits;
  }

  private Row readableEdit(long peer, int id, int n) {
    try {
      Row row = readEdit(peer, id, n);
      if (row != null) return row;
    } catch (IOException unreadable) {
      // Preserve the original bytes and version number, even when the key is temporarily unavailable.
    }
    unreadableEdits = true;
    return null;
  }

  public void appendEdit(Row row) throws IOException {
    appendEdit(row, false);
  }

  public void appendEdit(Row row, boolean afterEmptyCaption) throws IOException {
    appendEdit(row, afterEmptyCaption, 0, 0, null);
  }

  // 回填标记随旧版一同删除。独立的加密文件不改变历史正文格式，旧版也能继续读写。
  private String restoreLabel(Row row, int version) {
    return label(row.peer, row.id) + "/edit/" + version + "/caption";
  }

  // 仅保存服务器给出的前后编辑秒数，内容直接核对同版正文。旧版没有这份附记。
  private int[] captionTimes(Row row, int version) throws IOException {
    byte[] bytes = revision(row.peer, row.id, version).read(restoreLabel(row, version) + "/times");
    if (bytes == null) return null;
    if (bytes.length != 8) throw new IOException(UiText.pick("编辑时间无效", "Invalid edit time"));
    java.nio.ByteBuffer data = java.nio.ByteBuffer.wrap(bytes);
    return new int[]{data.getInt(), data.getInt()};
  }

  // 每个写入批次独立建库对象。开始写新版本后按宿主已核对的顺序处理，不能误删同秒改回的旧文。
  private final Set<String> newCaptions = new HashSet<>();

  private boolean replayedCaption(Row row, List<Integer> versions, Row latest, int previous, int date) throws IOException {
    if (newCaptions.contains(label(row.peer, row.id))) return false;
    for (int version : versions) {
      int[] times = captionTimes(row, version);
      if (times == null || date > times[1] || date == times[1] && previous > times[0]) break;
      if (date < times[1] || previous < times[0]) return true;
      // 同一秒可能对应多次不同的编辑，旧回调也可能只重发其中一条。
      Row saved = version == versions.get(0) ? latest : readableEdit(row.peer, row.id, version);
      if (saved != null && saved.text.equals(row.text)) return true;
    }
    return false;
  }

  private boolean restored(Row row, int version, int date, String cycle) {
    if (date <= 0 || cycle == null) return false;
    try {
      DraftFiles file = revision(row.peer, row.id, version);
      String label = restoreLabel(row, version);
      byte[] bytes = file.read(label);
      if (bytes == null) return false;
      try (DataInputStream data = new DataInputStream(new ByteArrayInputStream(bytes))) {
        int saved = data.readInt();
        String generation = data.readUTF();
        if (data.read() != -1) throw new IOException();
        // 已见到更新的同文版本，旧事件再投递时也不得激活此前的回填标记。
        if (date > saved || !generation.equals(cycle)) file.remove(label);
        return date == saved && generation.equals(cycle);
      }
    } catch (IOException unreadable) {
      unreadableEdits = true;
      return false;
    }
  }

  /** 只为与最近旧版相同的回填保存时间。仅改格式时，沿用已核对的回填事件。 */
  public void restoreCaption(Row row, int previous, int date, String cycle) throws IOException {
    List<Integer> versions = numbers(directory(row.peer, row.id));
    if (versions.isEmpty()) return;
    int last = versions.get(0);
    if (previous > 0 && !restored(row, last, previous, cycle)) return;
    Row prior = readableEdit(row.peer, row.id, last);
    if (prior == null || prior.date != row.date || prior.sender != row.sender || !prior.text.equals(row.text)) return;
    int[] times = captionTimes(row, last);
    if (times != null && date < times[1]) return;
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (DataOutputStream data = new DataOutputStream(bytes)) {
      data.writeInt(date);
      data.writeUTF(cycle);
    }
    revision(row.peer, row.id, last).write(restoreLabel(row, last), bytes.toByteArray());
  }

  /** 写入下一版后标记自然失效，重投相同的旧版不会再次命中。 */
  public void appendEdit(Row row, boolean afterEmptyCaption, int captionDate, int nextDate, String cycle) throws IOException {
    List<Integer> versions = numbers(directory(row.peer, row.id));
    int last = versions.isEmpty() ? 0 : versions.get(0);
    for (int version : versions) {
      Row prior = readableEdit(row.peer, row.id, version);
      if (prior == null) continue;
      // 宿主库可能尚未回写。重放旧批次时，仅凭同文或本机接收时间无法判定是否已经入账。
      if (version == last && cycle != null && replayedCaption(row, versions, prior, captionDate, nextDate)) return;
      if (!afterEmptyCaption && version == last && prior.text.equals(row.text)
          && (prior.date != row.date || prior.sender != row.sender || !restored(row, last, captionDate, cycle))) return;
      // 同批更新可能共用接收时间，跨批入队也可能只隔一毫秒。
      long step = (long) last - version + 1;
      if (prior.received > Long.MAX_VALUE - step) throw new IOException(UiText.pick("编辑时间无效", "Invalid edit time"));
      if (prior.received + step > row.received) {
        row = new Row(row.peer, row.id, row.date, prior.received + step, row.text, row.sender, row.kind);
      }
      break;
    }
    if (last == Integer.MAX_VALUE) throw new IOException(UiText.pick("编辑记录过多", "Too many saved edits"));
    int n = last + 1;
    DraftFiles file = revision(row.peer, row.id, n);
    // 先写时间，再由原正文提交这一版。写入中断时不把孤立时间当成已存正文。
    if (cycle != null) file.write(restoreLabel(row, n) + "/times",
        java.nio.ByteBuffer.allocate(8).putInt(captionDate).putInt(nextDate).array());
    write(file, label(row.peer, row.id) + "/edit/" + n, row);
    if (cycle != null) newCaptions.add(label(row.peer, row.id));
  }

  public List<Row> edits(long peer, int id) throws IOException {
    List<Row> result = new ArrayList<>();
    for (int n : numbers(directory(peer, id))) {
      Row row = readableEdit(peer, id, n);
      if (row != null) result.add(row);
    }
    return result;
  }

  public Row forDate(long peer, int id) throws IOException {
    Pending waiting = pending(peer, id);
    if (waiting != null) return waiting.row;
    Row row = get(peer, id);
    if (row != null) return row;
    File dir = directory(peer, id);
    if (!dir.exists()) return null;
    // A partial write can leave an empty newest directory. Only a verified row can supply a date.
    for (int n : numbers(dir)) {
      row = readableEdit(peer, id, n);
      if (row != null) return row;
    }
    // The range-removal caller preserves unknown dates and reports the failure once per operation.
    throw new IOException(UiText.pick("无法确认本机副本的原始日期", "Cannot determine the original date of this copy"));
  }

  // 仅供串行写入方回滚本次新标记。保留先前的附件和同一消息的编辑历史。
  public void rollbackMedia(Row row, boolean newAttachment) throws IOException {
    if (row.kind == 0) throw new IllegalArgumentException();
    try {
      record(row.peer, row.id).remove(label(row.peer, row.id));
    } finally {
      if (newAttachment) attachments.remove(row.peer, row.id);
    }
    // ids() 按子目录枚举消息，回滚后不能留下空编号。
    File dir = directory(row.peer, row.id);
    if (dir.isDirectory() && DraftFiles.listAvailable(dir).length == 0 && !dir.delete())
      throw new IOException(UiText.pick("未能清除本机副本", "Couldn’t clear local copy"));
  }

  public void remove(long peer, int id) throws IOException {
    attachments.remove(peer, id);
    record(peer, id).remove(label(peer, id));
    File dir = directory(peer, id);
    for (int n : numbers(dir)) eraseTree(new File(dir, Integer.toString(n)), 1);
    if (dir.exists() && !dir.delete()) throw new IOException(UiText.pick("未能清除本机副本", "Couldn’t clear local copy"));
    // 最后清凭据，中途失败时剩余内容仍不会显示。
    settle(peer, id);
  }

  public void clearDialog(long peer) throws IOException {
    for (int id : ids(peer)) remove(peer, id);
  }

  public void erase() throws IOException, GeneralSecurityException {
    KeyStore store = KeyStore.getInstance("AndroidKeyStore");
    store.load(null);
    String alias = DOMAIN + root.getName();
    if (store.containsAlias(alias)) store.deleteEntry(alias);
    eraseTree(root, 4);
  }

  private static void eraseTree(File file, int depth) throws IOException {
    if (!file.exists()) return;
    if (depth < 0 || !file.getCanonicalFile().equals(new File(file.getParentFile().getCanonicalFile(), file.getName())))
      throw new IOException(UiText.pick("本机目录异常", "Local folder unavailable"));
    if (file.isDirectory()) {
      File[] children = file.listFiles();
      if (children == null) throw new IOException(UiText.pick("无法读取本机目录", "Can’t read local folder"));
      for (File child : children) eraseTree(child, depth - 1);
    }
    if (!file.delete()) throw new IOException(UiText.pick("未能清除本机副本", "Couldn’t clear local copy"));
  }
}
