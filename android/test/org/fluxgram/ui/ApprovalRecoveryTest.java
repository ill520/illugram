// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.content.SharedPreferences;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.fluxgram.core.DraftBook;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public class ApprovalRecoveryTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  private static final String LEGACY = "org.fluxgram.approval.v1";
  private static final long OWNER = -7, OTHER = 7, DIALOG = -9;
  private static final String TEMPLATE = "reply-templates/v1/" + OWNER;
  private final Map<String, SecretKey> keys = new HashMap<>();
  private SharedPreferences grants;
  private DraftFiles original;
  private DraftBook.Record first;
  private int creations;
  private boolean unavailable, createFails, losesNewKeys;

  private DraftFiles.KeySource open(String alias) {
    return new DraftFiles.KeySource() {
      public SecretKey find() throws GeneralSecurityException {
        if (unavailable) throw new GeneralSecurityException("Synthetic lookup failure");
        return keys.get(alias);
      }

      public SecretKey create() throws GeneralSecurityException {
        if (createFails) throw new GeneralSecurityException("Synthetic creation failure");
        creations++;
        SecretKey key = KeyGenerator.getInstance("AES").generateKey();
        if (!losesNewKeys) keys.put(alias, key);
        return key;
      }
    };
  }

  private ApprovalStorage storage() {
    return new ApprovalStorage(tmp.getRoot(), grants, this::open);
  }

  private DraftBook book() {
    return new DraftBook(storage(), System::currentTimeMillis);
  }

  @Before
  public void setUp() {
    grants = RuntimeEnvironment.getApplication().getSharedPreferences("approval-recovery", 0);
    assertTrue(grants.edit().clear().putInt("p:-7/-9", 2).putInt("p:7/-9", 2).commit());
    original = new DraftFiles(open(LEGACY), new File(tmp.getRoot(), "flux-drafts-v1"));
  }

  private void seed() throws IOException {
    first =
        new DraftBook(original, System::currentTimeMillis).save(OWNER, DIALOG, 0, "原稿", null);
    assertNotNull(first);
    assertTrue(first.same(book().read(first.key())));
  }

  private static void snapshot(File dir, Map<File, byte[]> result) throws IOException {
    File[] files = dir.listFiles();
    assertNotNull(files);
    for (File file : files) {
      if (file.isDirectory()) {
        result.put(file, null);
        snapshot(file, result);
      } else {
        result.put(file, Files.readAllBytes(file.toPath()));
      }
    }
  }

  private Map<File, byte[]> snapshot() throws IOException {
    Map<File, byte[]> result = new HashMap<>();
    snapshot(tmp.getRoot(), result);
    return result;
  }

  private void assertPreserved(Map<File, byte[]> before) throws IOException {
    for (Map.Entry<File, byte[]> entry : before.entrySet()) {
      if (entry.getValue() == null) assertTrue(entry.getKey().isDirectory());
      else assertArrayEquals(entry.getValue(), Files.readAllBytes(entry.getKey().toPath()));
    }
  }

  @Test
  public void cannotPersistDraftBeforePermissionIndexIsDurable() throws Exception {
    SharedPreferences.Editor failed = (SharedPreferences.Editor) java.lang.reflect.Proxy.newProxyInstance(
        SharedPreferences.Editor.class.getClassLoader(), new Class<?>[] {SharedPreferences.Editor.class},
        (obj, method, params) -> {
          if ("commit".equals(method.getName())) return false;
          throw new AssertionError("Unexpected permission change");
        });
    SharedPreferences notDurable = (SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(
        SharedPreferences.class.getClassLoader(), new Class<?>[] {SharedPreferences.class},
        (obj, method, params) -> "edit".equals(method.getName()) ? failed : method.invoke(grants, params));
    ApprovalStorage window = new ApprovalStorage(tmp.getRoot(), notDurable, this::open);
    DraftBook local = new DraftBook(window, System::currentTimeMillis);
    assertThrows(IOException.class, () -> local.save(OWNER, DIALOG, 0, "模拟磁盘故障", null));
    assertEquals(0, creations);
    assertEquals(2, notDurable.getInt("p:-7/-9", 0));
    assertTrue(snapshot().isEmpty());
  }

  @Test
  public void confirmationDoesNotReopenAnOlderWindowOrApproveAReplacement() throws Exception {
    seed();
    ApprovalStorage old = storage();
    assertTrue(first.same(DraftBook.decode(old.read(first.key()))));
    keys.remove(LEGACY);
    assertThrows(IOException.class, () -> old.remove(first.key()));
    ApprovalStorage active = storage();
    assertTrue(active.recovery(OWNER).confirm());
    DraftBook.Record second = new DraftBook(active, System::currentTimeMillis)
        .save(OWNER, DIALOG, 0, "新库草稿", null);
    assertNotNull(second);
    assertThrows(IOException.class, () -> old.read(first.key()));
    assertThrows(IOException.class, () -> old.remove(first.key()));
    assertTrue(second.same(book().read(second.key())));
    active.clean(OWNER, System.currentTimeMillis());
    assertNull(book().read(first.key()));
    assertThrows(IOException.class, () -> original.read(first.key()));
  }

  @Test
  public void confirmationOnlySwitchesSignedOwnerAndKeepsOriginalVault() throws Exception {
    seed();
    DraftBook.Record other = book().save(OTHER, DIALOG, 0, "另一账号", null);
    assertNotNull(other);
    byte[] template = {1, 2, 3};
    original.write(TEMPLATE, template);
    Map<File, byte[]> before = snapshot();
    Map<String, ?> prefs = grants.getAll();
    SecretKey old = keys.remove(LEGACY);
    assertNotNull(old);
    assertThrows(IOException.class, () -> book().read(first.key()));
    ApprovalStorage.Recovery request = storage().recovery(OWNER);
    assertNotNull(request);
    assertThrows(IOException.class, () -> book().save(OWNER, DIALOG, 0, "未确认", null));
    assertEquals(1, creations);
    assertTrue(keys.isEmpty());
    assertEquals(prefs, grants.getAll());
    assertEquals(before.keySet(), snapshot().keySet());
    assertPreserved(before);

    assertTrue(request.confirm());
    assertNull(book().read(first.key()));
    DraftBook.Record replacement = book().save(OWNER, DIALOG, 0, "新稿", null);
    assertNotNull(replacement);
    assertTrue(replacement.same(book().read(first.key())));
    assertFalse(keys.containsKey(LEGACY));
    assertThrows(IOException.class, () -> book().read(other.key()));
    assertPreserved(before);

    keys.put(LEGACY, old);
    assertTrue(first.same(new DraftBook(original, System::currentTimeMillis).read(first.key())));
    assertArrayEquals(template, original.read(TEMPLATE));
    assertTrue(other.same(book().read(other.key())));
    assertTrue(replacement.same(book().read(first.key())));
    assertEquals(2, grants.getInt("p:7/-9", 0));
  }

  @Test
  public void restoredOriginalKeyInvalidatesPendingConfirmation() throws Exception {
    seed();
    SecretKey old = keys.remove(LEGACY);
    ApprovalStorage.Recovery request = storage().recovery(OWNER);
    assertNotNull(request);
    keys.put(LEGACY, old);
    assertFalse(request.confirm());
    assertNull(storage().recovery(OWNER));
    assertTrue(first.same(book().read(first.key())));
    assertEquals(1, creations);
  }

  @Test
  public void repeatedLossRequiresFreshConfirmationEvenAcrossOpenWindows() throws Exception {
    seed();
    keys.remove(LEGACY);
    ApprovalStorage.Recovery firstWindow = storage().recovery(OWNER);
    ApprovalStorage.Recovery secondWindow = storage().recovery(OWNER);
    assertNotNull(firstWindow);
    assertNotNull(secondWindow);
    assertTrue(firstWindow.confirm());
    DraftBook.Record next = book().save(OWNER, DIALOG, 0, "第二稿", null);
    assertNotNull(next);
    assertFalse(firstWindow.confirm());
    assertTrue(next.same(book().read(first.key())));
    assertNull(storage().recovery(OWNER));
    Map<File, byte[]> before = snapshot();
    // A generation pointer may legitimately change. Only the ciphertext must stay immutable.
    before.keySet().removeIf(file -> !file.getName().endsWith(".data"));
    assertTrue(before.size() >= 2);
    keys.clear();
    assertThrows(IOException.class, () -> book().read(first.key()));
    assertFalse(secondWindow.confirm());
    ApprovalStorage.Recovery fresh = storage().recovery(OWNER);
    assertNotNull(fresh);
    assertTrue(fresh.confirm());
    DraftBook.Record latest = book().save(OWNER, DIALOG, 0, "第三稿", null);
    assertNotNull(latest);
    assertTrue(latest.same(book().read(first.key())));
    assertPreserved(before);
  }

  @Test
  public void lookupFailureCannotStartOrCompleteRecovery() throws Exception {
    seed();
    SecretKey old = keys.remove(LEGACY);
    ApprovalStorage.Recovery request = storage().recovery(OWNER);
    assertNotNull(request);
    unavailable = true;
    assertThrows(IOException.class, () -> book().read(first.key()));
    assertNull(storage().recovery(OWNER));
    assertFalse(request.confirm());
    unavailable = false;
    keys.put(LEGACY, old);
    assertTrue(first.same(book().read(first.key())));
    assertEquals(1, creations);
  }

  @Test
  public void existingKeyWithUnreadableCiphertextNeverOffersRecovery() throws Exception {
    seed();
    SecretKey old = keys.put(LEGACY, KeyGenerator.getInstance("AES").generateKey());
    assertThrows(IOException.class, () -> book().read(first.key()));
    assertNull(storage().recovery(OWNER));
    keys.put(LEGACY, old);
    assertTrue(first.same(book().read(first.key())));
    assertEquals(1, creations);
  }

  @Test
  public void missingKeyAloneIsNotARecoveryCase() throws Exception {
    assertNull(storage().recovery(OWNER));
    assertNull(book().read(DraftBook.key(OWNER, DIALOG, 0)));
    assertEquals(0, creations);
    assertNotNull(book().save(OWNER, DIALOG, 0, "首稿", null));
    assertTrue(keys.containsKey(LEGACY));
    assertEquals(1, creations);
  }

  @Test
  public void confirmationRechecksThatTheVaultStillContainsCiphertext() throws Exception {
    seed();
    keys.remove(LEGACY);
    ApprovalStorage.Recovery request = storage().recovery(OWNER);
    assertNotNull(request);
    File vault = new File(tmp.getRoot(), "flux-drafts-v1");
    Files.move(vault.toPath(), new File(tmp.getRoot(), "offline").toPath());
    assertFalse(request.confirm());
    assertNull(storage().recovery(OWNER));
    assertTrue(vault.createNewFile());
    assertNull(storage().recovery(OWNER));
    assertEquals(1, creations);
  }

  private static final byte[] PAYLOAD = {1, 2, 3};

  private DraftBook.Record legacyDraft(long owner, long dialog) throws IOException {
    assertTrue(grants.edit().putInt("p:" + owner + "/" + dialog, 2).commit());
    DraftBook.Record saved =
        new DraftBook(original, System::currentTimeMillis).save(owner, dialog, 0, "旧稿", null);
    assertNotNull(saved);
    return saved;
  }

  private void assertUntouched(Map<File, byte[]> before) throws IOException {
    assertEquals(before.keySet(), snapshot().keySet());
    assertPreserved(before);
  }

  @Test
  public void deletionRemovesOnlyVerifiedDraftsOfThisAccount() throws Exception {
    seed();
    DraftBook.Record second = legacyDraft(OWNER, 12);
    DraftBook.Record other = legacyDraft(OTHER, DIALOG);
    DraftBook.Record topic =
        new DraftBook(original, System::currentTimeMillis).save(OWNER, DIALOG, 5, "话题稿", null);
    original.write(TEMPLATE, PAYLOAD);
    SecretKey old = keys.remove(LEGACY);
    Map<File, byte[]> before = snapshot();
    ApprovalStorage.Recovery request = storage().recovery(OWNER);
    assertTrue(request.canDelete());
    assertUntouched(before);

    ApprovalStorage.Deletion result = request.delete();
    assertNotNull(result);
    assertTrue(result.failed.isEmpty());
    assertEquals(3, result.kept);
    assertFalse(original.contains(first.key()));
    assertFalse(original.contains(second.key()));
    assertNull(request.delete());
    assertFalse(request.confirm());

    DraftBook.Record fresh = book().save(OWNER, DIALOG, 0, "新稿", null);
    assertTrue(fresh.same(book().read(first.key())));
    keys.put(LEGACY, old);
    assertTrue(other.same(book().read(other.key())));
    assertTrue(topic.same(DraftBook.decode(original.read(topic.key()))));
    assertArrayEquals(PAYLOAD, original.read(TEMPLATE));
    assertTrue(fresh.same(book().read(first.key())));
  }

  @Test
  public void deletionIsNotOfferedWithoutAVerifiedDraft() throws Exception {
    legacyDraft(OTHER, DIALOG);
    original.write(TEMPLATE, PAYLOAD);
    keys.remove(LEGACY);
    Map<File, byte[]> before = snapshot();
    ApprovalStorage.Recovery request = storage().recovery(OWNER);
    assertNotNull(request);
    assertFalse(request.canDelete());
    assertNull(request.delete());
    assertUntouched(before);
  }

  @Test
  public void unusableNewVaultLeavesEveryOldFileInPlace() throws Exception {
    seed();
    keys.remove(LEGACY);
    Map<File, byte[]> before = snapshot();
    createFails = true;
    ApprovalStorage.Recovery request = storage().recovery(OWNER);
    assertTrue(request.canDelete());
    assertNull(request.delete());
    assertUntouched(before);
    createFails = false;
    losesNewKeys = true;
    assertNull(storage().recovery(OWNER).delete());
    assertUntouched(before);
    losesNewKeys = false;
    // 换一次新确认即可重试。
    assertTrue(storage().recovery(OWNER).delete().failed.isEmpty());
    assertFalse(original.contains(first.key()));
  }

  @Test
  public void failedSwitchToNewVaultDeletesNothing() throws Exception {
    seed();
    keys.remove(LEGACY);
    ApprovalStorage window = storage();
    // 用同名目录占住新库指针，新库可读写但无法启用。
    File pointer = new File(tmp.getRoot(),
        window.exitMarker(OWNER).getName().replace("illgram-exit-", "illgram-vault-") + ".new");
    ApprovalStorage.Recovery request = window.recovery(OWNER);
    assertTrue(pointer.mkdir() && new File(pointer, "child").createNewFile());
    assertNull(request.delete());
    assertTrue(original.contains(first.key()));
    assertTrue(new File(pointer, "child").delete() && pointer.delete());
    assertTrue(storage().recovery(OWNER).delete().failed.isEmpty());
    assertNotNull(book().save(OWNER, DIALOG, 0, "新稿", null));
  }

  @Test
  public void logoutInvalidatesDeletionAndPendingRetry() throws Exception {
    seed();
    keys.remove(LEGACY);
    File vault = new File(tmp.getRoot(), "flux-drafts-v1");
    assertTrue(vault.setWritable(false));
    ApprovalStorage.Recovery retry = storage().recovery(OWNER);
    try {
      assertEquals(1, retry.delete().failed.size());
    } finally {
      assertTrue(vault.setWritable(true));
    }
    android.content.Context base = RuntimeEnvironment.getApplication();
    ApprovalStorage.logout(new android.content.ContextWrapper(base) {
      @Override public File getNoBackupFilesDir() { return tmp.getRoot(); }
      @Override public SharedPreferences getSharedPreferences(String name, int mode) { return grants; }
    }, OWNER);
    java.lang.reflect.Field field = ApprovalCleanup.class.getDeclaredField("worker");
    field.setAccessible(true);
    ((java.util.concurrent.ExecutorService) field.get(null)).submit(() -> {}).get();
    Map<File, byte[]> before = snapshot();
    assertNull(retry.delete());
    assertUntouched(before);
    assertTrue(original.contains(first.key()));
  }

  @Test
  public void changedKeyStateOrSessionInvalidatesDeletion() throws Exception {
    seed();
    SecretKey old = keys.remove(LEGACY);
    Map<File, byte[]> before = snapshot();
    ApprovalStorage.Recovery locked = storage().recovery(OWNER);
    unavailable = true;
    assertNull(storage().recovery(OWNER));
    assertNull(locked.delete());
    unavailable = false;
    assertNull("确认只能使用一次", locked.delete());
    ApprovalStorage.Recovery restored = storage().recovery(OWNER);
    keys.put(LEGACY, old);
    assertNull(restored.delete());
    assertTrue(first.same(book().read(first.key())));
    assertUntouched(before);
    keys.remove(LEGACY);
    ApprovalStorage.Recovery stale = storage().recovery(OWNER);
    assertTrue(storage().recovery(OWNER).confirm());
    assertNull(stale.delete());
    assertPreserved(before);
  }

  @Test
  public void partialDeletionReportsTheRestAndRetriesWithoutTouchingNewDraft() throws Exception {
    seed();
    DraftBook.Record second = legacyDraft(OWNER, 12);
    DraftBook.Record other = legacyDraft(OTHER, DIALOG);
    SecretKey old = keys.remove(LEGACY);
    // 用非空目录占住备份文件名，让第二份无法删净。
    File[] beforeFiles = new File(tmp.getRoot(), "flux-drafts-v1").listFiles();
    assertEquals(3, beforeFiles.length);
    String name = original.pendingExit(second.key()).getName().replace(".exit", ".bak");
    File blocker = new File(tmp.getRoot(), "flux-drafts-v1/" + name);
    File child = new File(blocker, "child");
    assertTrue(blocker.mkdir() && child.createNewFile());

    ApprovalStorage.Recovery request = storage().recovery(OWNER);
    ApprovalStorage.Deletion partial = request.delete();
    assertEquals(Collections.singletonList(12L), partial.failed);
    assertEquals(1, partial.kept);
    assertFalse(original.contains(first.key()));
    DraftBook.Record fresh = book().save(OWNER, 12, 0, "新稿", null);
    assertNotNull(fresh);

    unavailable = true;
    assertEquals(Collections.singletonList(12L), request.delete().failed);
    unavailable = false;
    assertTrue(child.delete());
    ApprovalStorage.Deletion done = request.delete();
    assertTrue(done.failed.isEmpty());
    assertFalse(original.contains(second.key()));
    assertNull(request.delete());
    assertTrue(fresh.same(book().read(second.key())));
    keys.put(LEGACY, old);
    assertTrue(other.same(book().read(other.key())));
  }

  @Test
  public void readOnlyVaultReportsEveryDraftAsNotDeleted() throws Exception {
    seed();
    legacyDraft(OWNER, 12);
    keys.remove(LEGACY);
    Map<File, byte[]> before = snapshot();
    File vault = new File(tmp.getRoot(), "flux-drafts-v1");
    assertTrue(vault.setWritable(false));
    ApprovalStorage.Recovery request = storage().recovery(OWNER);
    try {
      ApprovalStorage.Deletion result = request.delete();
      assertEquals(new java.util.HashSet<>(Arrays.asList(DIALOG, 12L)),
          new java.util.HashSet<>(result.failed));
      assertPreserved(before);
    } finally {
      assertTrue(vault.setWritable(true));
    }
    assertTrue(request.delete().failed.isEmpty());
    assertEquals(0, vault.list().length);
  }
}
