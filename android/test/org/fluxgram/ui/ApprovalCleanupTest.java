// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.content.SharedPreferences;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.fluxgram.core.Desk;
import org.fluxgram.core.DraftBook;
import org.fluxgram.core.Guard;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
public class ApprovalCleanupTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  private static final long NOW = 1_700_000_000_000L;
  private static final long DUE = NOW - DraftBook.TTL;
  private static final String ORIGINAL_ALIAS = "org.fluxgram.approval.v1";
  private final Map<String, SecretKey> secrets = new HashMap<>();
  private SharedPreferences grants;
  private Prefs prefs;
  private File directory;
  private DraftFiles legacy;
  private ApprovalStorage storage;

  private SecretKey syntheticKey(String alias) throws GeneralSecurityException {
    if (!secrets.containsKey(alias))
      secrets.put(alias, KeyGenerator.getInstance("AES").generateKey());
    return secrets.get(alias);
  }

  @Before
  public void setUp() throws Exception {
    grants = RuntimeEnvironment.getApplication().getSharedPreferences("approval-cleanup", 0);
    assertTrue(grants.edit().clear().commit());
    prefs = new Prefs(grants, 0);
    directory = tmp.newFolder("flux-drafts-v1");
    legacy = new DraftFiles(directory, syntheticKey(ORIGINAL_ALIAS));
    storage = new ApprovalStorage(tmp.getRoot(), grants, alias -> () -> syntheticKey(alias));
  }

  private DraftBook.Record save(DraftBook.Storage files, long owner, long dialog, long created)
      throws IOException {
    prefs.mode(owner + "/" + dialog, 2);
    DraftBook.Record record =
        new DraftBook(files, () -> created).save(owner, dialog, 0, "合成审批", null);
    assertNotNull(record);
    return record;
  }

  // DraftBook.read itself expires old records and hides future ones. Inspect storage directly.
  private static void retained(DraftBook.Storage files, DraftBook.Record expected)
      throws IOException {
    assertTrue(expected.same(DraftBook.decode(files.read(expected.key()))));
  }

  @Test
  public void startupUsesExactTtlAndPreservesFutureRecordsAcrossRepeatedSweeps() throws Exception {
    DraftBook.Record due = save(legacy, 7, -9, DUE);
    DraftBook.Record older = save(legacy, 8, 9, DUE - 1);
    DraftBook.Record live = save(legacy, 7, 10, DUE + 1);
    DraftBook.Record testDue = save(storage, -7, 10, DUE);
    retained(storage, testDue);
    DraftBook.Record future = save(legacy, 7, 11, NOW + 1);
    for (int i = 0; i < 2; i++) {
      storage.clean(0, NOW);
      assertNull(legacy.read(due.key()));
      assertNull(legacy.read(older.key()));
      assertNull(storage.read(testDue.key()));
      retained(legacy, live);
      retained(legacy, future);
    }
    storage.clean(0, NOW + 1);
    assertNull(legacy.read(live.key()));
    retained(legacy, future);
  }

  @Test
  public void logoutOnlyRemovesTheSignedOwnerEvenWhenAnotherAccountHasExpired() throws Exception {
    DraftBook.Record production = save(storage, 7, -9, NOW);
    DraftBook.Record secondDialog = save(storage, 7, 9, NOW);
    DraftBook.Record test = save(storage, -7, -9, NOW);
    DraftBook.Record other = save(storage, 70, -9, DUE);
    retained(legacy, production);
    storage.clean(-7, NOW);
    assertNull(storage.read(test.key()));
    retained(legacy, production);
    retained(legacy, secondDialog);
    retained(legacy, other);

    DraftBook.Record newTest = save(storage, -7, -9, NOW);
    for (int i = 0; i < 2; i++) {
      storage.clean(7, NOW);
      assertNull(legacy.read(production.key()));
      assertNull(legacy.read(secondDialog.key()));
      retained(storage, newTest);
      retained(legacy, other);
    }
  }

  @Test
  public void onlyCanonicalPermissionEntriesIndexTopicZeroApprovals() throws Exception {
    DraftBook.Record indexed = save(legacy, 7, -9, DUE);
    DraftBook book = new DraftBook(legacy, () -> DUE);
    DraftBook.Record topic = book.save(7, -9, 42, "合成话题", null);
    DraftBook.Record unindexed = book.save(7, 10, 0, "合成未索引", null);
    assertNotNull(topic);
    assertNotNull(unindexed);
    prefs.mark("7/10", true);
    prefs.mode("7/10/0", 2);
    prefs.mode("07/10", 2);
    prefs.mode("7/0", 2);
    prefs.mode("9223372036854775808/10", 2);
    String template = "reply-templates/v1/7";
    String unknown = "other/v1/7/-9";
    byte[] payload = {1, 2, 3};
    legacy.write(template, payload);
    legacy.write(unknown, payload);
    for (long owner : new long[] {0, 7}) {
      storage.clean(owner, NOW);
      assertNull(legacy.read(indexed.key()));
      retained(legacy, topic);
      retained(legacy, unindexed);
      assertArrayEquals(payload, legacy.read(template));
      assertArrayEquals(payload, legacy.read(unknown));
      assertTrue(prefs.marked("7/10"));
    }
  }

  @Test
  public void corruptCiphertextBadPayloadAndWrongScopeSurviveBothSweeps() throws Exception {
    DraftBook.Record damaged = save(legacy, 7, -9, DUE);
    File file = directory.listFiles()[0];
    byte[] bytes = Files.readAllBytes(file.toPath());
    bytes[bytes.length - 1] ^= 1;
    Files.write(file.toPath(), bytes);
    assertThrows(IOException.class, () -> legacy.read(damaged.key()));
    DraftBook.Record malformed = save(legacy, 7, 10, DUE);
    byte[] invalid = {1, 2};
    legacy.write(malformed.key(), invalid);
    DraftBook.Record mismatch = save(legacy, 7, 11, DUE);
    DraftBook.Record valid = save(legacy, 7, 12, DUE);
    byte[] wrongRecord = legacy.read(valid.key());
    legacy.write(mismatch.key(), wrongRecord);
    for (long owner : new long[] {0, 7}) {
      storage.clean(owner, NOW);
      assertNull(legacy.read(valid.key()));
      assertArrayEquals(bytes, Files.readAllBytes(file.toPath()));
      assertArrayEquals(invalid, legacy.read(malformed.key()));
      assertArrayEquals(wrongRecord, legacy.read(mismatch.key()));
    }
  }

  @Test
  public void missingKeyNeverDeletesOrReplacesCiphertext() throws Exception {
    DraftBook.Record record = save(legacy, 7, -9, DUE);
    File file = directory.listFiles()[0];
    byte[] before = Files.readAllBytes(file.toPath());
    ApprovalStorage unavailable =
        new ApprovalStorage(
            tmp.getRoot(),
            grants,
            alias ->
                new DraftFiles.KeySource() {
                  public SecretKey find() {
                    return null;
                  }

                  public SecretKey create() {
                    throw new AssertionError("Cleanup must not create keys");
                  }
                });
    for (long owner : new long[] {0, 7}) {
      unavailable.clean(owner, NOW);
      assertArrayEquals(before, Files.readAllBytes(file.toPath()));
      retained(legacy, record);
    }
  }

  @Test
  public void noGrantBeforeInterruptedExitDoesNotBlockFirstReview() throws Exception {
    assertTrue(storage.exitMarker(7).createNewFile());
    storage.clean(0, NOW);
    // Review permission is normally preceded by a revoke of any stale file.
    new DraftBook(storage, () -> NOW).revoke(DraftBook.key(7, 23, 0));
    retained(storage, save(storage, 7, 23, NOW));
  }

  @Test
  public void interruptedExitWithOneBadFileDoesNotBlockOtherChats() throws Exception {
    DraftBook.Record bad = save(legacy, 7, -9, NOW);
    byte[] malformed = {4, 9};
    legacy.write(bad.key(), malformed);
    DraftBook.Record good = save(legacy, 7, 11, NOW);
    assertTrue(storage.exitMarker(7).createNewFile());
    storage.clean(0, NOW);
    assertArrayEquals(malformed, legacy.read(bad.key()));
    assertNull(legacy.read(good.key()));
    assertThrows(IOException.class, () -> storage.read(bad.key()));
    DraftBook.Record fresh = save(storage, 7, 11, NOW);
    DraftBook.Record third = save(storage, 7, 12, NOW);
    storage.clean(0, NOW);
    retained(storage, fresh);
    retained(storage, third);
    assertArrayEquals(malformed, legacy.read(bad.key()));
  }

  @Test
  public void temporaryKeyFailureDuringExitCannotRestoreAnOldApproval() throws Exception {
    DraftBook.Record old = save(legacy, 7, -9, NOW);
    assertTrue(storage.exitMarker(7).createNewFile());
    ApprovalStorage failed = new ApprovalStorage(tmp.getRoot(), grants, alias ->
        () -> { throw new GeneralSecurityException("temporary"); });
    failed.clean(0, NOW);
    retained(legacy, old);
    assertThrows(IOException.class, () -> failed.read(old.key()));
    assertNull(failed.recovery(7));
    assertNull(storage.read(old.key()));
    assertNull(legacy.read(old.key()));
    DraftBook.Record fresh = save(storage, 7, -9, NOW);
    storage.clean(0, NOW);
    retained(storage, fresh);
  }

  @Test
  public void firstLookupFailureDoesNotAbortRemainingFilesInAnyOrder() throws Exception {
    DraftBook.Record first = save(legacy, 7, 10, DUE);
    DraftBook.Record second = save(legacy, 7, 11, DUE);
    int[] calls = {0};
    ApprovalStorage flaky =
        new ApprovalStorage(
            tmp.getRoot(),
            grants,
            alias ->
                () -> {
                  if (calls[0]++ == 0)
                    throw new GeneralSecurityException("Synthetic lookup failure");
                  return syntheticKey(alias);
                });
    flaky.clean(0, NOW);
    boolean firstKept = legacy.read(first.key()) != null;
    boolean secondKept = legacy.read(second.key()) != null;
    assertTrue(firstKept ^ secondKept);
    retained(legacy, firstKept ? first : second);
    flaky.clean(0, NOW);
    assertNull(legacy.read(first.key()));
    assertNull(legacy.read(second.key()));
  }

  @Test
  public void unavailableDirectoryCannotBringBackAPreviousReview() throws Exception {
    DraftBook.Record old = save(storage, 7, -9, NOW);
    DraftBook.Record other = save(storage, 70, -9, NOW);
    Desk.Chat chat = new Desk.Chat(7, 0, -9, 1, "甲", "讨论组", "", 0, 0, false, false, NOW, true);
    Desk desk = new Desk(prefs, new DraftBook(storage, () -> NOW));
    desk.replace(java.util.Collections.singletonList(chat), 7);
    assertNotNull(desk.pending(chat));

    // 用临时普通文件占住目录位置，模拟存储暂时不可用，保留两份原稿。
    File parked = new File(tmp.getRoot(), "parked");
    Files.move(directory.toPath(), parked.toPath());
    File busy = tmp.newFile(directory.getName());
    try {
      desk.level(chat, Guard.Level.OFF);
      assertEquals(Guard.Level.OFF, desk.level(chat));
      desk.level(chat, Guard.Level.REVIEW);
    } finally {
      Files.move(busy.toPath(), new File(tmp.getRoot(), "busy").toPath());
      Files.move(parked.toPath(), directory.toPath());
    }
    desk.replace(java.util.Collections.singletonList(chat), 7);
    assertNull("旧稿不能在重新打开后出现", desk.pending(chat));
    assertEquals(Guard.Level.OFF, desk.level(chat));
    retained(storage, old);
    desk.level(chat, Guard.Level.REVIEW);
    assertEquals(Guard.Level.REVIEW, desk.level(chat));
    assertNull(storage.read(old.key()));
    retained(storage, other);
  }

  @Test
  public void unreadableVaultDuringExitKeepsOldDraftBlockedUntilCleaned() throws Exception {
    DraftBook.Record old = save(storage, 7, -9, NOW);
    DraftBook.Record other = save(storage, 70, -9, NOW);
    assertTrue(storage.exitMarker(7).createNewFile());
    assertTrue(directory.setExecutable(false) && directory.setReadable(false));
    try {
      storage.clean(7, NOW);
    } finally {
      assertTrue(directory.setReadable(true) && directory.setExecutable(true));
    }
    assertNull("目录恢复后不得读回旧草稿", storage.read(old.key()));
    assertNull(legacy.read(old.key()));
    retained(storage, other);
    DraftBook.Record fresh = save(storage, 7, -9, NOW);
    storage.clean(0, NOW);
    retained(storage, fresh);
  }
}
