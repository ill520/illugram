// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.core;

import java.io.*;
import java.util.Arrays;
import java.util.UUID;

/**
 * Scoped draft records. A single UI process owns the book. Cross-screen updates use id + revision.
 */
public final class DraftBook {
  public interface Storage {
    byte[] read(String key) throws IOException;

    void write(String key, byte[] plain) throws IOException;

    void remove(String key) throws IOException;
  }

  public interface Clock {
    long now();
  }

  public static final long TTL = 24L * 60 * 60 * 1000;
  private final Storage storage;
  private final Clock clock;

  public static final class Record {
    public final long account, dialog, topic, revision, createdAt;
    public final String id, text;

    private Record(
        long account,
        long dialog,
        long topic,
        String id,
        long revision,
        long createdAt,
        String text) {
      this.account = account;
      this.dialog = dialog;
      this.topic = topic;
      this.id = id;
      this.revision = revision;
      this.createdAt = createdAt;
      this.text = text;
    }

    public String key() {
      return DraftBook.key(account, dialog, topic);
    }

    public boolean same(Record other) {
      return other != null
          && key().equals(other.key())
          && id.equals(other.id)
          && revision == other.revision
          && createdAt == other.createdAt
          && text.equals(other.text);
    }
  }

  public DraftBook(Storage storage, Clock clock) {
    this.storage = storage;
    this.clock = clock;
  }

  public static String key(long account, long dialog, long topic) {
    if (account == 0 || dialog == 0 || topic < 0)
      throw new IllegalArgumentException("Invalid draft key");
    return "v1/" + account + "/" + dialog + "/" + topic;
  }

  private static boolean validId(String id) {
    if (id == null || id.length() != 36) return false;
    try {
      return UUID.fromString(id).toString().equals(id);
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static boolean wellFormed(Record r) {
    return r != null
        && r.account != 0
        && r.dialog != 0
        && r.topic >= 0
        && r.createdAt > 0
        && r.revision > 0
        && validId(r.id)
        && r.text != null
        && r.text.length() <= 4096
        && !r.text.trim().isEmpty();
  }

  public static boolean expired(Record r, long now) {
    return wellFormed(r) && now >= r.createdAt && now - r.createdAt >= TTL;
  }

  boolean valid(Record r) {
    long now = clock.now();
    return wellFormed(r) && now >= r.createdAt && now - r.createdAt < TTL;
  }

  public Record read(String key) throws IOException {
    synchronized (DraftBook.class) {
      return readLocked(key);
    }
  }

  public static Record decode(byte[] raw) throws IOException {
    // Five longs, two UTF lengths, canonical UUID, at most three bytes per UTF-16 unit.
    if (raw == null || raw.length > 5 * 8 + 2 * 2 + 36 + 4096 * 3)
      throw new IOException("Invalid record size");
    try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw))) {
      Record r =
          new Record(
              in.readLong(),
              in.readLong(),
              in.readLong(),
              in.readUTF(),
              in.readLong(),
              in.readLong(),
              in.readUTF());
      // readUTF can accept noncanonical byte sequences that writeUTF would never emit.
      if (in.available() != 0 || !wellFormed(r) || !Arrays.equals(raw, encode(r)))
        throw new IOException("Invalid record");
      return r;
    }
  }

  private static byte[] encode(Record r) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (DataOutputStream out = new DataOutputStream(bytes)) {
      out.writeLong(r.account);
      out.writeLong(r.dialog);
      out.writeLong(r.topic);
      out.writeUTF(r.id);
      out.writeLong(r.revision);
      out.writeLong(r.createdAt);
      out.writeUTF(r.text);
    }
    return bytes.toByteArray();
  }

  private Record loadLocked(String key) throws IOException {
    byte[] raw = storage.read(key);
    if (raw == null) return null;
    Record r = decode(raw);
    if (!r.key().equals(key)) throw new IOException("Wrong record");
    return r;
  }

  // A future record stays occupied for saves, even though reads must hide it.
  private Record removeExpiredLocked(Record r, long now) throws IOException {
    if (!expired(r, now)) return r;
    storage.remove(r.key());
    return null;
  }

  private Record readLocked(String key) throws IOException {
    Record r = loadLocked(key);
    long now = clock.now();
    if (r == null || now < r.createdAt) return null;
    return removeExpiredLocked(r, now);
  }

  public Record save(long account, long dialog, long topic, String text, Record previous)
      throws IOException {
    synchronized (DraftBook.class) {
      String key = key(account, dialog, topic);
      Record current = loadLocked(key);
      long now = clock.now();
      if (current != null && now < current.createdAt) return null;
      current = removeExpiredLocked(current, now);
      if (current == null ? previous != null : !current.same(previous)) return null;
      if (current != null && current.text.equals(text)) return current;
      Record r =
          new Record(
              account,
              dialog,
              topic,
              current == null ? UUID.randomUUID().toString() : current.id,
              current == null ? 1 : current.revision + 1,
              now,
              text);
      if (!wellFormed(r)) return null;
      storage.write(key, encode(r));
      return r;
    }
  }

  public boolean consume(Record expected) throws IOException {
    synchronized (DraftBook.class) {
      if (expected == null || !expected.same(readLocked(expected.key()))) return false;
      storage.remove(expected.key());
      return true;
    }
  }

  public void revoke(String key) throws IOException {
    synchronized (DraftBook.class) {
      storage.remove(key);
    }
  }
}
