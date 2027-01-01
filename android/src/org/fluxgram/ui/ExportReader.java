package org.fluxgram.ui;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.PriorityQueue;
import java.util.TreeSet;

/** Streams a Telegram Desktop JSON export. No attachments are opened and no state is persisted. */
public final class ExportReader {
  private static final int MAX_BYTES = 64 * 1024 * 1024;
  private static final int MAX_TOKEN_BYTES = 256 * 1024;
  private static final int MAX_DEPTH = 48;
  static final int MAX_CHATS = 300;
  static final int MAX_ENTRIES = 10000;
  static final int MAX_CHARS = 2000000;
  static final int MAX_TEXT = 16384;
  private static final int MAX_LABEL = 256;
  static final long MAX_DATE = 253402300799999L; // Last millisecond of year 9999.

  public static final class Result {
    public final List<Thread> chats;
    public final boolean truncated;

    private Result(List<Thread> chats, boolean truncated) {
      this.chats = Collections.unmodifiableList(chats);
      this.truncated = truncated;
    }
  }

  public static final class Thread {
    /** Bare ID in the export. Never use this as a live Telegram destination. */
    public final long id;

    public final String name;
    public final List<Entry> messages;
    public final boolean truncated;
    public final long firstTime, lastTime;
    public final int undated;

    private final int[] originals;

    /** Original unfiltered one-based position of the first matching record, or zero. */
    int firstMatch(int zeroBasedRow) {
      return originals[zeroBasedRow];
    }

    private Thread(Window window) {
      id = window.id;
      name = window.name;
      truncated = window.truncated;
      List<Entry> rows = new ArrayList<>(window.rows);
      Collections.sort(rows, CHRONOLOGICAL);
      int unknown = 0;
      while (unknown < rows.size() && rows.get(unknown).time <= 0) unknown++;
      undated = unknown;
      firstTime = unknown == rows.size() ? 0 : rows.get(unknown).time;
      lastTime = Math.max(0, rows.get(rows.size() - 1).time);
      originals = window.repeats.finish(rows);
      messages = Collections.unmodifiableList(rows);
    }
  }

  public static final class Entry {
    public final int id;
    public final String text;
    public final String sender;

    /** Epoch milliseconds, or zero if the export has no usable timestamp. */
    public final long time;

    private final int order;

    private Entry(int id, String text, String sender, long time, int order) {
      this.order = order;
      this.id = id;
      this.text = text;
      this.sender = sender;
      this.time = time;
    }
  }

  private static final Comparator<Entry> CHRONOLOGICAL = (a, b) -> {
    int c = Long.compare(a.time, b.time);
    if (c == 0) c = Integer.compare(a.id, b.id);
    return c != 0 ? c : Integer.compare(a.order, b.order);
  };

  // A late protection flag can disqualify the entire object. Until then its rows may only
  // compete with one another, never evict a message from an already validated dialog.
  private static final class Window {
    final int order;
    final PriorityQueue<Entry> rows = new PriorityQueue<>(11, CHRONOLOGICAL);
    final ArchiveRepeats repeats = new ArchiveRepeats();
    long id;
    Entry newest;
    String name;
    int chars;
    boolean truncated;

    Window(int order) {
      this.order = order;
    }

    void add(Entry entry, boolean clipped) {
      truncated |= clipped;
      rows.add(entry);
      if (newest == null || CHRONOLOGICAL.compare(entry, newest) > 0) newest = entry;
      chars += entry.text.length();
      while (rows.size() > MAX_ENTRIES || chars > MAX_CHARS) dropOldest();
    }

    int dropOldest() {
      Entry removed = rows.remove();
      repeats.forget(removed);
      truncated = true;
      chars -= removed.text.length();
      return removed.text.length();
    }
  }

  // Dialog IDs need not be unique across export sections. Preserve file order for display.
  private static final Comparator<Window> OLDEST = (a, b) -> {
    int c = Long.compare(a.newest.time, b.newest.time);
    return c != 0 ? c : Integer.compare(b.order, a.order);
  };
  private final TreeSet<Window> recent = new TreeSet<>(OLDEST);
  private final TreeSet<Window> byCount = new TreeSet<>((a, b) -> {
    int c = Integer.compare(b.rows.size(), a.rows.size());
    return c != 0 ? c : OLDEST.compare(a, b);
  });
  private final TreeSet<Window> byChars = new TreeSet<>((a, b) -> {
    int c = Integer.compare(b.chars, a.chars);
    return c != 0 ? c : OLDEST.compare(a, b);
  });
  private final JsonReader json;
  private final SimpleDateFormat local = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
  private final SimpleDateFormat zoned = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US);
  private int entries;
  private int chars, reservedChars;
  private int nextChat, nextEntry;
  private boolean truncated, spoiler, clipped, visibleTail, ambiguous;

  private ExportReader(InputStream stream) {
    json =
        new JsonReader(
            new InputStreamReader(new BoundedInput(stream), StandardCharsets.UTF_8.newDecoder()));
    json.setLenient(false);
    local.setLenient(false);
    zoned.setLenient(false);
  }

  /**
   * Call off the UI thread. The caller owns the stream. Publish only a successfully returned
   * result.
   */
  public static Result read(InputStream stream) throws IOException {
    if (stream == null) throw new IOException(UiText.pick("无法打开导出文件", "Can’t open export"));
    ExportReader parser = new ExportReader(stream);
    try {
      parser.readObject(true);
      if (parser.json.peek() != JsonToken.END_DOCUMENT) throw invalid();
      if (parser.recent.isEmpty()) throw new IOException(UiText.pick("文件中没有可导入的普通文字消息", "No regular text messages to import"));
      List<Window> selected = new ArrayList<>(parser.recent);
      Collections.sort(selected, (a, b) -> Integer.compare(a.order, b.order));
      List<Thread> chats = new ArrayList<>();
      for (Window window : selected) chats.add(new Thread(window));
      return new Result(chats, parser.truncated);
    } catch (IllegalStateException | NumberFormatException e) {
      throw new IOException(UiText.pick("Telegram 导出文件格式不正确", "Invalid Telegram export format"), e);
    }
  }

  public static Result readAndClose(InputStream stream) throws IOException {
    try (InputStream input = stream) {
      return read(input);
    }
  }

  private static IOException invalid() {
    return new IOException(UiText.pick("请选择 Telegram Desktop 导出的 JSON 文件", "Choose a JSON export from Telegram Desktop"));
  }

  /** A single-dialog export is the dialog object itself. Fields can appear in any order. */
  private void readObject(boolean root) throws IOException {
    json.beginObject();
    long id = 0;
    String name = "", type = "";
    Window messages = null;
    boolean hasCollection = false;
    boolean restricted = false;
    boolean nameClipped = false;
    while (json.hasNext()) {
      String key = json.nextName();
      switch (key) {
        case "chats":
        case "left_chats":
          if (!root) {
            json.skipValue();
            break;
          }
          if (messages != null) throw invalid();
          hasCollection = true;
          readCollection();
          break;
        case "messages":
          if (hasCollection || messages != null) throw invalid();
          if (json.peek() != JsonToken.BEGIN_ARRAY) {
            json.skipValue();
            break;
          }
          messages = readMessages();
          break;
        case "id":
          id = number(value(), 0);
          break;
        case "name":
          clipped = false;
          name = label(value());
          nameClipped = clipped;
          break;
        case "type":
          type = value();
          restricted |= "secret_chat".equals(type) || "encrypted_chat".equals(type);
          break;
        default:
          restricted |= skipMetadata(key);
      }
    }
    json.endObject();
    if (hasCollection) {
      if (restricted) throw invalid();
      return;
    }
    if (id == 0 || restricted || messages == null) return;
    if (messages.rows.isEmpty()) {
      truncated |= messages.truncated;
      return;
    }
    if (name.isEmpty()) {
      if ("saved_messages".equals(type)) name = UiText.pick("收藏夹", "Saved Messages");
      else if ("replies".equals(type)) name = UiText.pick("回复", "Replies");
      else name = UiText.pick("会话 ", "Chat ") + id;
    }
    messages.name = name;
    messages.id = id;
    messages.truncated |= nameClipped;
    truncated |= messages.truncated;
    include(messages);
  }

  private void removeWindow(Window w) {
    recent.remove(w);
    byCount.remove(w);
    byChars.remove(w);
    entries -= w.rows.size();
    chars -= w.chars;
    reservedChars -= w.newest.text.length();
    truncated = true;
  }

  // Keep one row per dialog while possible. Balance the binding budget among larger
  // dialogs first, dropping their oldest rows. Never leave empty chats on screen.
  private void include(Window w) {
    recent.add(w);
    entries += w.rows.size();
    chars += w.chars;
    reservedChars += w.newest.text.length();
    if (w.rows.size() > 1) {
      byCount.add(w);
      byChars.add(w);
    }
    // Decide which windows fit before discarding any extra rows from them. A rejected
    // late, old chat must not consume a newer window's remaining character budget.
    while (recent.size() > MAX_CHATS || reservedChars > MAX_CHARS) removeWindow(recent.first());
    while (entries > MAX_ENTRIES || chars > MAX_CHARS) {
      Window largest = entries > MAX_ENTRIES ? byCount.first() : byChars.first();
      // Both indices depend on the current sizes.
      byCount.remove(largest);
      byChars.remove(largest);
      chars -= largest.dropOldest();
      entries--;
      truncated = true;
      if (largest.rows.size() > 1) {
        byCount.add(largest);
        byChars.add(largest);
      }
    }
  }

  private void readCollection() throws IOException {
    json.beginObject();
    while (json.hasNext()) {
      if (!"list".equals(json.nextName())) {
        json.skipValue();
        continue;
      }
      json.beginArray();
      while (json.hasNext()) {
        if (json.peek() == JsonToken.BEGIN_OBJECT) {
          readObject(false);
        } else {
          json.skipValue();
        }
      }
      json.endArray();
    }
    json.endObject();
  }

  private Window readMessages() throws IOException {
    Window messages = new Window(nextChat++);
    json.beginArray();
    while (json.hasNext()) {
      if (json.peek() == JsonToken.BEGIN_OBJECT) {
        Entry message = readEntry(messages);
        if (message != null) messages.add(message, clipped);
      } else {
        json.skipValue();
      }
    }
    json.endArray();
    return messages;
  }

  private Entry readEntry(Window messages) throws IOException {
    spoiler = false;
    clipped = false;
    visibleTail = false;
    String senderId = null;
    ambiguous = false;
    boolean restricted = false;
    int seenFields = 0;
    long id = 0, seconds = -1;
    String sender = "", author = "", date = "", type = "message";
    String text = "", entities = "";
    json.beginObject();
    while (json.hasNext()) {
      String key = json.nextName();
      switch (key) {
        case "id":
          if ((seenFields & 1) != 0) ambiguous = true;
          seenFields |= 1;
          id = number(value(), 0);
          break;
        case "type":
          if ((seenFields & 128) != 0) ambiguous = true;
          seenFields |= 128;
          type = value();
          restricted |= !"message".equals(type);
          break;
        case "date_unixtime":
          if ((seenFields & 8) != 0) ambiguous = true;
          seenFields |= 8;
          seconds = number(value(), -1);
          break;
        case "date":
          date = value();
          break;
        case "from_id":
          if ((seenFields & 4) != 0) ambiguous = true;
          seenFields |= 4;
          senderId = value();
          break;
        case "from":
          if ((seenFields & 2) != 0) ambiguous = true;
          seenFields |= 2;
          String rawSender = value();
          sender = label(rawSender);
          if (!rawSender.equals(sender)) ambiguous = true;
          break;
        case "author":
          if ((seenFields & 64) != 0) ambiguous = true;
          seenFields |= 64;
          String rawAuthor = value();
          author = label(rawAuthor);
          if (!rawAuthor.equals(author)) ambiguous = true;
          break;
        case "text":
          if ((seenFields & 16) != 0) ambiguous = true;
          seenFields |= 16;
          text = readText();
          break;
        case "text_entities":
          if ((seenFields & 32) != 0) ambiguous = true;
          seenFields |= 32;
          entities = readText();
          break;
        default:
          restricted |= skipMetadata(key);
      }
    }
    json.endObject();
    if (restricted || id <= 0 || id > Integer.MAX_VALUE) return null;
    if (spoiler) text = UiText.pick("[已隐藏剧透]", "[Spoiler hidden]");
    if (text.trim().isEmpty()) text = entities;
    if (text.trim().isEmpty()) {
      // 截断后只剩空白时，仅对符合导入条件的消息提示正文缺失。
      messages.truncated |= visibleTail;
      return null;
    }
    if (sender.isEmpty()) sender = author;
    boolean validEpoch = seconds > 0 && seconds <= MAX_DATE / 1000;
    long time = validEpoch ? seconds * 1000 : parseDate(date);
    Entry entry = new Entry((int) id, text, sender, time, nextEntry++);
    if (!spoiler
        && !clipped
        && !ambiguous
        && validEpoch
        && (author.isEmpty() || author.equals(sender))) {
      messages.repeats.remember(entry, senderId);
    }
    return entry;
  }

  // A local export cannot prove the current state of a live message. Discard explicit
  // restrictions even if the field follows the text or a duplicate later says "false".
  private boolean skipMetadata(String key) throws IOException {
    switch (key) {
      case "has_protected_content":
      case "is_protected":
      case "noforwards":
      case "is_deleted":
      case "deleted":
      case "is_expired":
      case "view_once":
      case "is_view_once":
      case "ttl":
      case "ttl_seconds":
      case "ttl_period":
      case "self_destruct_type":
      case "self_destruct_period_seconds":
      case "self_destruct_in":
        if (json.peek() == JsonToken.BOOLEAN) return json.nextBoolean();
        String flag = value();
        return !"false".equalsIgnoreCase(flag) && !flag.matches("0(?:\\.0+)?");
      default:
        json.skipValue();
        return false;
    }
  }

  // 与 String.trim() 的空白判断一致，不复制或保存截掉的内容。
  private void checkTail(String segment, int remaining) {
    if (visibleTail) return;
    for (int i = Math.max(0, remaining); i < segment.length(); i++) {
      if (segment.charAt(i) > ' ') {
        visibleTail = true;
        return;
      }
    }
  }

  /** Ignore entity metadata such as href and filenames. Preserve only the displayed text. */
  private String readText() throws IOException {
    if (json.peek() == JsonToken.STRING) {
      String raw = json.nextString();
      checkTail(raw, MAX_TEXT);
      return clip(raw, MAX_TEXT);
    }
    if (json.peek() != JsonToken.BEGIN_ARRAY) {
      json.skipValue();
      return "";
    }
    StringBuilder result = new StringBuilder();
    json.beginArray();
    while (json.hasNext()) {
      String segment = "";
      if (json.peek() == JsonToken.STRING) {
        segment = json.nextString();
      } else if (json.peek() == JsonToken.BEGIN_OBJECT) {
        json.beginObject();
        boolean sawType = false, sawText = false;
        while (json.hasNext()) {
          String field = json.nextName();
          // Keep the visible text, but never confirm a duplicate from an ambiguous segment.
          if ("type".equals(field)) {
            ambiguous |= sawType;
            sawType = true;
            if (json.peek() == JsonToken.STRING) spoiler |= "spoiler".equals(json.nextString());
            else json.skipValue();
          } else if ("text".equals(field)) {
            ambiguous |= sawText;
            sawText = true;
            if (json.peek() == JsonToken.STRING) segment = json.nextString();
            else json.skipValue();
          } else {
            json.skipValue();
          }
        }
        json.endObject();
      } else {
        json.skipValue();
      }
      checkTail(segment, MAX_TEXT - result.length());
      if (result.length() <= MAX_TEXT) {
        result.append(segment, 0, Math.min(segment.length(), MAX_TEXT + 1 - result.length()));
      }
    }
    json.endArray();
    return clip(result.toString(), MAX_TEXT);
  }

  private String label(String raw) {
    return clip(raw.trim(), MAX_LABEL);
  }

  private String clip(String raw, int limit) {
    if (raw.length() <= limit) return raw;
    clipped = true;
    if (Character.isHighSurrogate(raw.charAt(limit - 1))) limit--;
    return raw.substring(0, limit);
  }

  private String value() throws IOException {
    JsonToken token = json.peek();
    if (token == JsonToken.STRING || token == JsonToken.NUMBER) return json.nextString();
    json.skipValue();
    return "";
  }

  private static long number(String value, long fallback) {
    if (value.isEmpty() || value.length() > 20) return fallback;
    try {
      return Long.parseLong(value);
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  private long parseDate(String date) {
    if (date.length() < 19 || date.length() > 25) return 0;
    if (date.endsWith("Z")) date = date.substring(0, date.length() - 1) + "+0000";
    if (date.length() == 25 && date.charAt(22) == ':') {
      date = date.substring(0, 22) + date.substring(23);
    }
    SimpleDateFormat fmt = date.length() == 19 ? local : zoned;
    ParsePosition position = new ParsePosition(0);
    Date parsed = fmt.parse(date, position);
    if (parsed == null || position.getIndex() != date.length()) return 0;
    long millis = parsed.getTime();
    return millis > 0 && millis <= MAX_DATE ? millis : 0;
  }

  /**
   * InputStream.available() is unreliable for content providers. Bound actual bytes, nesting and
   * individual tokens before JsonReader can allocate an oversized string or stack. JSON delimiters
   * are single ASCII bytes and cannot occur inside a UTF-8 continuation byte.
   */
  private static final class BoundedInput extends FilterInputStream {
    private int bytes, depth, token;
    private boolean quoted, escaped;

    BoundedInput(InputStream stream) {
      super(stream);
    }

    @Override
    public int read() throws IOException {
      int b = in.read();
      if (b != -1) check(b);
      return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      if (java.lang.Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
      int n = in.read(buffer, offset, length);
      for (int i = 0; i < n; i++) check(buffer[offset + i] & 0xff);
      return n;
    }

    private void check(int c) throws IOException {
      if (++bytes > MAX_BYTES) throw new IOException(UiText.pick("文件超过 64 MiB，请缩小导出范围", "File exceeds 64 MiB. Export a smaller selection."));
      if (quoted) {
        if (escaped) escaped = false;
        else if (c == '\\') escaped = true;
        else if (c == '"') {
          quoted = false;
          token = 0;
          return;
        }
      } else if (c == '"') {
        token = 0;
        quoted = true;
        return;
      } else if (c == '{' || c == '[') {
        if (++depth > MAX_DEPTH) throw new IOException(UiText.pick("JSON 嵌套过深", "JSON is nested too deeply"));
        token = 0;
        return;
      } else if (c == '}' || c == ']') {
        depth--;
        token = 0;
        return;
      } else if (c <= 32 || c == ',' || c == ':') {
        token = 0;
        return;
      }
      if (++token > MAX_TOKEN_BYTES) throw new IOException(UiText.pick("JSON 单项过长", "JSON entry too long"));
    }
  }
}
