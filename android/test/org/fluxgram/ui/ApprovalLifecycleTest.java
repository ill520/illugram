// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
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
public class ApprovalLifecycleTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  private static final long OWNER = -301, OTHER = 301, DIALOG = -19;
  private static final String KEY = DraftBook.key(OWNER, DIALOG, 0);
  private Context app;
  private SharedPreferences grants;
  private SecretKey synthetic;

  @Before
  public void setUp() throws Exception {
    Context base = RuntimeEnvironment.getApplication();
    grants = base.getSharedPreferences("approval-lifecycle", Context.MODE_PRIVATE);
    assertTrue(grants.edit().clear().putInt("p:" + OTHER + "/" + DIALOG, 2).commit());
    synthetic = KeyGenerator.getInstance("AES").generateKey();
    app = new ContextWrapper(base) {
      @Override public Context getApplicationContext() { return this; }
      @Override public File getNoBackupFilesDir() { return tmp.getRoot(); }
      @Override public SharedPreferences getSharedPreferences(String name, int mode) {
        assertEquals("fluxgram-v1", name);
        return grants;
      }
    };
  }

  private ApprovalStorage window() {
    return new ApprovalStorage(app.getNoBackupFilesDir(), grants, alias -> () -> synthetic);
  }

  private void grantOwner() {
    assertTrue(grants.edit().putInt("p:" + OWNER + "/" + DIALOG, 2).commit());
  }

  // 单线程队列的尾任务完成时，前面的清理和 finally 都已结束。只在书锁外等候。
  @After
  public void awaitWorker() throws Exception {
    Field field = ApprovalCleanup.class.getDeclaredField("worker");
    field.setAccessible(true);
    ExecutorService worker = (ExecutorService) field.get(null);
    worker.submit(() -> {}).get(10, TimeUnit.SECONDS);
  }

  @Test
  public void startupRetriesInterruptedExitAndClearsOnlyResolvedFailure() throws Exception {
    grantOwner();
    ApprovalStorage storage = window();
    File marker = storage.exitMarker(OWNER);
    File pending = storage.forCleanup(OWNER).pendingExit(KEY);
    assertTrue(marker.createNewFile());
    // 用同名目录模拟无法清除的标记，不创建任何需要 AndroidKeyStore 的密文。
    assertTrue(pending.mkdirs());
    synchronized (DraftBook.class) {
      ApprovalStorage.startup(app);
      assertTrue(marker.isFile());
    }
    awaitWorker();
    assertTrue(ApprovalStorage.incomplete(OWNER));
    assertFalse(ApprovalStorage.incomplete(OTHER));
    assertTrue(marker.isFile());
    assertThrows(IOException.class, () -> storage.read(KEY));

    assertTrue(pending.delete());
    assertTrue(pending.createNewFile());
    ApprovalStorage.startup(app);
    awaitWorker();
    assertFalse(pending.exists());
    assertFalse(marker.exists());
    assertFalse(ApprovalStorage.incomplete(OWNER));
    assertNull(storage.read(KEY));
  }

  @Test
  public void rapidReentryWaitsForLogoutWhileOppositeSignedAccountRemainsUsable() throws Exception {
    ApprovalStorage old = window();
    assertNull(old.read(KEY));
    DraftBook other = new DraftBook(old, System::currentTimeMillis);
    DraftBook.Record first = other.save(OTHER, DIALOG, 0, "另一账号", null);
    assertNotNull(first);
    ApprovalStorage reopened;
    DraftBook.Record updated;
    synchronized (DraftBook.class) {
      ApprovalStorage.logout(app, OWNER);
      reopened = window();
      // 该账号尚无权限索引，若未正确占用，读取会直接移除退出标记。
      assertThrows(IOException.class, () -> reopened.read(KEY));
      assertTrue(old.exitMarker(OWNER).isFile());
      assertTrue(first.same(other.read(first.key())));
      updated = other.save(OTHER, DIALOG, 0, "切号后更新", first);
      assertNotNull(updated);
    }
    awaitWorker();
    assertFalse(old.exitMarker(OWNER).exists());
    assertFalse(ApprovalStorage.incomplete(OWNER));
    assertFalse(ApprovalStorage.incomplete(OTHER));
    assertNull(reopened.read(KEY));
    grantOwner();
    DraftBook.Record saved =
        new DraftBook(reopened, System::currentTimeMillis).save(OWNER, DIALOG, 0, "重进新稿", null);
    assertNotNull(saved);
    byte[] bytes = reopened.read(KEY);
    assertThrows(IOException.class, () -> old.read(KEY));
    assertThrows(IOException.class, () -> old.write(KEY, bytes));
    assertThrows(IOException.class, () -> old.remove(KEY));
    assertTrue(saved.same(DraftBook.decode(reopened.read(KEY))));
    assertTrue(updated.same(other.read(updated.key())));
  }

  @Test
  public void repeatedLogoutInvalidatesIntermediateWindowEvenWhenCleanupIsCoalesced()
      throws Exception {
    grantOwner();
    ApprovalStorage between;
    ApprovalStorage latest;
    synchronized (DraftBook.class) {
      ApprovalStorage.logout(app, OWNER);
      between = window();
      ApprovalStorage.logout(app, OWNER);
      latest = window();
      assertThrows(IOException.class, () -> latest.read(KEY));
      assertTrue(latest.exitMarker(OWNER).isFile());
    }
    awaitWorker();
    assertFalse(latest.exitMarker(OWNER).exists());
    assertThrows(IOException.class, () -> between.read(KEY));
    assertNull(latest.read(KEY));
    assertNotNull(new DraftBook(latest, System::currentTimeMillis)
        .save(OWNER, DIALOG, 0, "最后一次退出后", null));
  }

  private DraftBook.Record save(ApprovalStorage storage, long owner, String text) throws IOException {
    DraftBook.Record saved =
        new DraftBook(storage, System::currentTimeMillis).save(owner, DIALOG, 0, text, null);
    assertNotNull(saved);
    return saved;
  }

  // 整个存储目录暂时消失期间退出账号，等后台清理跑完后目录再恢复。
  private void logoutWhileUnavailable() throws Exception {
    File aside = new File(tmp.getRoot().getParentFile(), tmp.getRoot().getName() + "-aside");
    Files.move(tmp.getRoot().toPath(), aside.toPath());
    try {
      ApprovalStorage.logout(app, OWNER);
      awaitWorker();
    } finally {
      Files.move(aside.toPath(), tmp.getRoot().toPath());
    }
  }

  // 模拟进程重启，只留下磁盘上的内容。
  private static void forgetMemory() throws Exception {
    for (Field field : ApprovalCleanup.class.getDeclaredFields()) {
      if (!Set.class.isAssignableFrom(field.getType())) continue;
      field.setAccessible(true);
      ((Set<?>) field.get(null)).clear();
    }
  }

  private void assertOldDraftGoneAndNewDraftSafe(DraftBook.Record other) throws Exception {
    ApprovalStorage reopened = window();
    assertNull("退出前的旧草稿不得读回", reopened.read(KEY));
    assertTrue(other.same(DraftBook.decode(reopened.read(other.key()))));
    DraftBook.Record fresh = save(reopened, OWNER, "重新登录后的新稿");
    ApprovalStorage.startup(app);
    awaitWorker();
    forgetMemory();
    window().clean(0, System.currentTimeMillis());
    assertTrue(fresh.same(DraftBook.decode(window().read(KEY))));
    assertTrue(other.same(DraftBook.decode(window().read(other.key()))));
  }

  @Test
  public void unavailableDirectoryDuringLogoutCannotRestoreOldDraft() throws Exception {
    grantOwner();
    save(window(), OWNER, "退出前旧稿");
    DraftBook.Record other = save(window(), OTHER, "另一账号");
    logoutWhileUnavailable();
    assertTrue(ApprovalStorage.incomplete(OWNER));
    assertOldDraftGoneAndNewDraftSafe(other);
    assertFalse(ApprovalStorage.incomplete(OWNER));
  }

  @Test
  public void unavailableDirectoryDuringLogoutIsRememberedAcrossRestart() throws Exception {
    grantOwner();
    save(window(), OWNER, "退出前旧稿");
    DraftBook.Record other = save(window(), OTHER, "另一账号");
    logoutWhileUnavailable();
    forgetMemory();
    assertOldDraftGoneAndNewDraftSafe(other);
  }

  @Test
  public void startupSweepRetriesRememberedLogout() throws Exception {
    grantOwner();
    save(window(), OWNER, "退出前旧稿");
    DraftBook.Record other = save(window(), OTHER, "另一账号");
    logoutWhileUnavailable();
    forgetMemory();
    window().clean(0, System.currentTimeMillis());
    assertFalse(window().forCleanup(OWNER).contains(KEY));
    assertOldDraftGoneAndNewDraftSafe(other);
  }

  // 提交返回失败且不改动任何内容，相当于两种标记都写不进去。
  private static SharedPreferences frozen(SharedPreferences real) {
    Object[] editor = new Object[1];
    editor[0] = Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
        new Class<?>[] {SharedPreferences.Editor.class}, (obj, method, params) ->
            "commit".equals(method.getName()) ? (Object) false
                : "apply".equals(method.getName()) ? null : editor[0]);
    return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
        new Class<?>[] {SharedPreferences.class}, (obj, method, params) ->
            "edit".equals(method.getName()) ? editor[0] : method.invoke(real, params));
  }

  @Test
  public void logoutDoesNotLockOtherAccountsOrLoadGrantsOnCallerWhenMarkerSucceeds()
      throws Exception {
    Thread caller = Thread.currentThread();
    class MonitoredContext extends ContextWrapper {
      boolean locked;
      Thread reader;

      MonitoredContext() { super(app); }

      @Override public File getNoBackupFilesDir() {
        locked |= Thread.holdsLock(DraftBook.class);
        return super.getNoBackupFilesDir();
      }

      @Override public SharedPreferences getSharedPreferences(String name, int mode) {
        if (reader == null) reader = Thread.currentThread();
        return super.getSharedPreferences(name, mode);
      }
    }
    MonitoredContext monitored = new MonitoredContext();
    ApprovalStorage.logout(monitored, OWNER);
    awaitWorker();
    assertFalse("退出时访问目录不应占用所有账号共用的锁", monitored.locked);
    assertNotNull(monitored.reader);
    assertNotSame("文件标记成功后应在后台加载权限设置", caller, monitored.reader);
  }

  @Test
  public void directoryLookupFailureStillRecordsLogoutBeforeRestart() throws Exception {
    grantOwner();
    save(window(), OWNER, "退出前旧稿");
    DraftBook.Record other = save(window(), OTHER, "另一账号");
    Context unavailable = new ContextWrapper(app) {
      @Override public File getNoBackupFilesDir() { throw new IllegalStateException(); }
    };
    ApprovalStorage.logout(unavailable, OWNER);
    assertTrue(grants.contains("x:" + OWNER));
    awaitWorker();
    assertTrue(ApprovalStorage.incomplete(OWNER));
    assertThrows(IOException.class, () -> new ApprovalStorage(unavailable).read(KEY));
    assertTrue(grants.contains("x:" + OWNER));
    forgetMemory();
    assertOldDraftGoneAndNewDraftSafe(other);
  }

  @Test
  public void preferencesLookupFailureCannotPreventFileMarker() throws Exception {
    grantOwner();
    save(window(), OWNER, "退出前旧稿");
    DraftBook.Record other = save(window(), OTHER, "另一账号");
    ApprovalStorage.logout(new ContextWrapper(app) {
      @Override public SharedPreferences getSharedPreferences(String name, int mode) {
        throw new IllegalStateException();
      }
    }, OWNER);
    assertTrue(window().exitMarker(OWNER).isFile());
    awaitWorker();
    assertTrue(ApprovalStorage.incomplete(OWNER));
    forgetMemory();
    assertOldDraftGoneAndNewDraftSafe(other);
  }

  @Test
  public void failureToRecordAnyMarkerStillHidesOldDraft() throws Exception {
    grantOwner();
    save(window(), OWNER, "退出前旧稿");
    DraftBook.Record other = save(window(), OTHER, "另一账号");
    SharedPreferences real = grants;
    grants = frozen(real);
    try {
      logoutWhileUnavailable();
    } finally {
      grants = real;
    }
    assertOldDraftGoneAndNewDraftSafe(other);
  }
}
