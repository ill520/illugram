import java.io.*;
import java.util.*;
import org.fluxgram.core.*;

public final class DraftBookTest {
  private static int cases;

  private static void check(boolean ok) {
    if (!ok) throw new AssertionError("case " + cases);
    cases++;
  }

  static class Local implements Desk.Settings, DraftBook.Storage {
    final Map<String, byte[]> files = new HashMap<>();
    final Map<String, Integer> grants = new HashMap<>();
    boolean broken;

    public int mode(String k) {
      return grants.getOrDefault(k, 0);
    }

    public void mode(String k, int v) {
      grants.put(k, v);
    }

    public boolean marked(String k) {
      return false;
    }

    public void mark(String k, boolean v) {}

    public void remove(String k) throws IOException {
      if (broken) throw new IOException();
      files.remove(k);
    }

    public byte[] read(String k) throws IOException {
      if (broken) throw new IOException();
      return files.get(k);
    }

    public void write(String k, byte[] b) throws IOException {
      if (broken) throw new IOException();
      files.put(k, b);
    }
  }

  static long now = 1800000000000L;
  static Local local = new Local();

  static Desk start(long owner, Desk.Chat... rows) {
    Desk d = new Desk(local, new DraftBook(local, () -> now));
    d.replace(Arrays.asList(rows), owner);
    return d;
  }

  private static void checkDraftStorageLock() throws IOException {
    Local shared =
        new Local() {
          @Override
          public byte[] read(String key) throws IOException {
            check(Thread.holdsLock(DraftBook.class));
            return super.read(key);
          }

          @Override
          public void remove(String key) throws IOException {
            check(Thread.holdsLock(DraftBook.class));
            super.remove(key);
          }

          @Override
          public void write(String key, byte[] bytes) throws IOException {
            check(Thread.holdsLock(DraftBook.class));
            super.write(key, bytes);
          }
        };
    DraftBook writer = new DraftBook(shared, () -> now);
    DraftBook reader = new DraftBook(shared, () -> now + DraftBook.TTL);
    DraftBook.Record old = writer.save(9, -7, 44, "过期", null);
    check(reader.read(old.key()) == null && shared.files.isEmpty());
    DraftBook.Record next = reader.save(9, -7, 44, "新版", null);
    check(next.same(reader.read(old.key())));
  }

  private static void checkRollback() throws IOException {
    Local shared = new Local();
    DraftBook writer = new DraftBook(shared, () -> now);
    DraftBook behind = new DraftBook(shared, () -> now - 1);
    DraftBook.Record saved = writer.save(9, -7, 44, "保留原稿", null);
    byte[] original = shared.read(saved.key()).clone();
    check(behind.read(saved.key()) == null);
    check(Arrays.equals(original, shared.read(saved.key())));
    check(!behind.consume(saved));
    check(behind.save(9, -7, 44, "新建", null) == null);
    check(behind.save(9, -7, 44, "覆盖", saved) == null);
    check(Arrays.equals(original, shared.read(saved.key())));
    check(saved.same(writer.read(saved.key())));
  }

  private interface Action {
    void run() throws IOException;
  }

  private static void expectInvalid(Action action) {
    try {
      action.run();
      throw new AssertionError("Expected IOException");
    } catch (IOException expected) {
      cases++;
    }
  }

  private static byte[] raw(
      long account, long dialog, long topic, String id, long revision, long createdAt, String text)
      throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (DataOutputStream out = new DataOutputStream(bytes)) {
      out.writeLong(account);
      out.writeLong(dialog);
      out.writeLong(topic);
      out.writeUTF(id);
      out.writeLong(revision);
      out.writeLong(createdAt);
      out.writeUTF(text);
    }
    return bytes.toByteArray();
  }

  private static void checkDecodeAndExpiry() throws IOException {
    Local shared = new Local();
    DraftBook writer = new DraftBook(shared, () -> now);
    DraftBook.Record saved = writer.save(9, -7, 44, "原稿", null);
    String key = saved.key(), id = saved.id;
    byte[] original = shared.read(key);
    check(saved.same(DraftBook.decode(original)));
    check(!DraftBook.expired(null, Long.MAX_VALUE));
    check(!DraftBook.expired(saved, Long.MIN_VALUE));
    check(!DraftBook.expired(saved, now - 1));
    check(!DraftBook.expired(saved, now + DraftBook.TTL - 1));
    check(DraftBook.expired(saved, now + DraftBook.TTL));
    check(DraftBook.expired(saved, Long.MAX_VALUE));
    DraftBook before = new DraftBook(shared, () -> now + DraftBook.TTL - 1);
    DraftBook due = new DraftBook(shared, () -> now + DraftBook.TTL);
    check(saved.same(before.read(key)));
    expectInvalid(() -> DraftBook.decode(null));
    String limit = String.join("", Collections.nCopies(4096, "稿"));
    check(DraftBook.decode(raw(9, -7, 44, id, 1, now, limit)).text.equals(limit));
    byte[] noncanonical = raw(9, -7, 44, id, 1, now, "x\0");
    noncanonical[noncanonical.length - 1] = (byte) 0x81; // Overlong encoding of U+0001.
    for (byte[] bad : new byte[][] {
      new byte[0],
      Arrays.copyOf(original, original.length - 1),
      Arrays.copyOf(original, original.length + 1),
      raw(0, -7, 44, id, 1, now, "x"),
      raw(9, 0, 44, id, 1, now, "x"),
      raw(9, -7, -1, id, 1, now, "x"),
      raw(9, -7, 44, "", 1, now, "x"),
      raw(9, -7, 44, "z" + id.substring(1), 1, now, "x"),
      raw(9, -7, 44, id, 0, now, "x"),
      raw(9, -7, 44, id, 1, 0, "x"),
      raw(9, -7, 44, id, 1, now, "  "),
      raw(9, -7, 44, id, 1, now, limit + "x"),
      noncanonical
    }) {
      expectInvalid(() -> DraftBook.decode(bad));
      shared.write(key, bad.clone());
      expectInvalid(() -> due.read(key));
      expectInvalid(() -> due.consume(saved));
      expectInvalid(() -> due.save(9, -7, 44, "覆盖", null));
      check(Arrays.equals(bad, shared.read(key)));
    }
    byte[] wrongScope = raw(10, -7, 44, id, 1, now, "另一账号");
    shared.write(key, wrongScope.clone());
    expectInvalid(() -> due.read(key));
    check(Arrays.equals(wrongScope, shared.read(key)));
    shared.write(key, original);
    check(due.read(key) == null && shared.files.isEmpty());
    shared.write(key, original);
    DraftBook.Record replacement = due.save(9, -7, 44, "到期后新建", null);
    check(!replacement.id.equals(saved.id) && replacement.same(due.read(key)));
  }

  public static void main(String[] args) throws Exception {
    checkRollback();
    checkDecodeAndExpiry();
    checkDraftStorageLock();
    Desk.Chat a = DeskTest.chat(9, 0, 3, true), b = DeskTest.chat(10, 1, 1, true);
    Desk d = start(9, a, b);
    d.level(a, Guard.Level.REVIEW);
    d.level(b, Guard.Level.REVIEW);
    check(d.level(b) == Guard.Level.OFF);
    check(d.propose(a, "仅工作账号"));
    d.release();
    check(!d.hasDrafts() && local.files.size() == 1);
    Desk other = start(10, a, b);
    check(other.pending(a) == null && !other.hasDrafts());
    other.level(b, Guard.Level.REVIEW);
    other.level(a, Guard.Level.OFF);
    check(other.level(a) == Guard.Level.REVIEW);
    check(!other.propose(a, "跨账号覆盖"));
    check(other.propose(b, "个人"));
    Desk.Draft copy = other.pending(b);
    DraftBook inspect = new DraftBook(local, () -> now);
    DraftBook.Record prior = inspect.read(DraftBook.key(b.owner, b.dialog, 0));
    now += 1000;
    check(
        other.handoff(
                copy,
                (chat, text) -> {
                  check(other.take(copy) == null);
                  return false;
                })
            == Desk.Result.FAILED);
    check(copy == other.pending(b) && prior.same(inspect.read(prior.key())));
    Desk.Chat moved = DeskTest.chat(9, 3, 2, true);
    Desk reopened = start(9, moved, b);
    check(reopened.pending(b) == null);
    check(reopened.pending(moved).text.equals("仅工作账号"));
    Desk stale = start(9, moved, b);
    check(reopened.propose(moved, "第二版"));
    check(stale.take(stale.pending(moved)) == null);
    check(!stale.propose(moved, "不允许覆盖"));
    Desk reloaded = start(9, moved, b);
    Desk.Draft live = reloaded.pending(moved);
    check(live.text.equals("第二版"));
    check(reloaded.take(live) == moved);
    check(reloaded.take(live) == null && reopened.take(reopened.pending(moved)) == null);
    check(!start(9, moved, b).hasDrafts());
    check(start(10, moved, b).pending(b).text.equals("个人"));
    other.level(b, Guard.Level.OFF);
    other.level(b, Guard.Level.REVIEW);
    check(!start(10, moved, b).hasDrafts());
    check(other.propose(b, "撤权"));
    Desk second = start(10, b);
    Desk third = start(10, b);
    Desk.Draft beforeRevoke = second.pending(b);
    other.level(b, Guard.Level.READ);
    check(second.pending(b) == null && !second.hasDrafts());
    check(!third.hasDrafts() && third.pending(b) == null);
    check(second.take(beforeRevoke) == null);
    check(!second.propose(b, "禁止"));
    check(local.files.isEmpty());
    other.level(b, Guard.Level.REVIEW);
    check(other.propose(b, "新版"));
    second.discard(beforeRevoke);
    check(second.take(beforeRevoke) == null && second.pending(b) == null);
    check(start(10, b).pending(b).text.equals("新版"));
    other.discard(other.pending(b));
    other.release();
    check(!other.propose(b, "已释放") && local.files.isEmpty());
    check(reloaded.propose(moved, "临时"));
    now += DraftBook.TTL;
    check(reloaded.pending(moved) == null && local.files.isEmpty());
    check(reloaded.propose(moved, "临时2"));
    now += DraftBook.TTL;
    check(!start(9, moved).hasDrafts());
    DraftBook q = new DraftBook(local, () -> now);
    check(q.save(9, -7, 44, null, null) == null && local.files.isEmpty());
    DraftBook.Record x = q.save(9, -7, 44, "话题1", null);
    check(q.save(9, -7, 44, null, x) == null && x.same(q.read(x.key())));
    check(q.save(9, -7, 44, "   ", x) == null && x.same(q.read(x.key())));
    DraftBook.Record z = q.save(9, -7, 72, "话题2", null);
    check(!x.key().equals(z.key()) && !x.id.equals(z.id));
    check(q.read(DraftBook.key(9, -7, 0)) == null);
    check(q.save(9, -7, 44, "话题1", x).same(x));
    DraftBook.Record y = q.save(9, -7, 44, "第三版", x);
    check(y.id.equals(x.id) && y.revision == 2);
    check(!q.consume(x) && q.consume(y) && !q.consume(y));
    now -= 5000L;
    check(!q.consume(z));
    local.broken = true;
    Desk off = start(9, moved);
    check(off.storageError() && !off.propose(moved, "不能回退明文") && !off.hasDrafts());
    System.out.println("DraftBookTest passed " + cases + " checks");
  }
}
