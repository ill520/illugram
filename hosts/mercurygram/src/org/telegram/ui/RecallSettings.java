// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import org.fluxgram.ui.UiText;

import android.content.SharedPreferences;
import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.widget.Toast;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.Set;
import java.util.HashSet;
import java.util.Collections;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import org.fluxgram.ui.RecallVault;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.AlertDialog;

/** 每次登录使用独立的本机副本。仅在账号已就绪、前台解锁时处理首次默认值。 */
public final class RecallSettings {
  static final Executor IO = Executors.newSingleThreadExecutor();
  private static final String KEY = "illgram_recall_v1";
  private static final String COPY = KEY + "_vault";
  private static final String EDIT_CYCLE = KEY + "_edit_cycle";
  private static final String SIGNUP = KEY + "_signup";
  private static final String NOTICE = KEY + "_notice";
  private static final String KEPT = "kept/";
  private static final int ALL = -1;
  private static final Set<String> changing = Collections.synchronizedSet(new HashSet<>());
  private static long nextHint;
  private static final boolean SUPPORTED = Build.VERSION.SDK_INT >= 23;

  // Each switch has its own opt-in time and in-flight revision.
  private static final int COUNT = 6;
  private static final int FULL = (1 << COUNT) - 1;

  // Only queued work needs these stamps. A restart has no surviving tasks.
  // Each publication is immutable, with one bounded slot per host account.
  private static final class Revision {
    final long[] stamps;
    final int pending;

    Revision(Revision old, int index) {
      stamps = old == null ? new long[COUNT] : old.stamps.clone();
      pending = index;
      if (index == -1) for (int i = 0; i < COUNT; i++) ++stamps[i];
      else if (index >= 0) ++stamps[index];
    }
  }
  private static final Revision stable = new Revision(null, -2);
  private static final java.util.concurrent.ConcurrentHashMap<Integer, Revision> revisions =
      new java.util.concurrent.ConcurrentHashMap<>();
  // 仅串行发布登录期结束和消费恢复选择。不能持锁等待偏好写盘。
  private static final Object choiceLock = new Object();

  static long editRevision(int slot) {
    return revisions.getOrDefault(slot, stable).stamps[3];
  }

  static final class State {
    final int slot;
    final long uid;
    final String owner, raw, epoch, account, editCycle;
    final int since, groups, channels, edits, photos, filesSince;
    final SharedPreferences preferences;
    private final Revision revision;

    long editRevision() { return revision.stamps[3]; }

    State(int slot) {
      this.slot = slot;
      revision = revisions.getOrDefault(slot, stable);
      UserConfig config = UserConfig.getInstance(slot);
      uid = config.getClientUserId();
      long signed = ConnectionsManager.getInstance(slot).isTestBackend() ? -uid : uid;
      // 退出会清除槽位偏好。决定只绑定后端与账号，绝不跨槽沿用副本或起始时间。
      account = UUID.nameUUIDFromBytes(("recall/" + signed).getBytes(StandardCharsets.UTF_8)).toString();
      // Mercurygram rewrites loginTime when reordering accounts. Use the login's random vault id.
      String identity = slot + "/" + signed;
      owner = UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
      preferences = config.getPreferences();
      editCycle = read(preferences, EDIT_CYCLE);
      raw = read(preferences, KEY);
      String[] parts = raw.split("/", -1);
      String vault = read(preferences, COPY);
      String candidate = vault.startsWith(owner + "/") ? vault.substring(owner.length() + 1) : "";
      boolean matched = uuid(candidate);
      // Legacy settings have only the private switch. Never copy its value into a new scope.
      boolean supported = parts.length == 4 || parts.length == COUNT + 3;
      epoch = matched ? candidate : supported && owner.equals(parts[0]) && uuid(parts[1])
          ? parts[1] : null;
      int[] starts = new int[COUNT];
      if (matched && supported && owner.equals(parts[0]) && parts[1].equals(epoch) && uuid(parts[3])) {
        try {
          starts[0] = Math.max(0, Integer.parseInt(parts[2]));
          for (int i = 4; i < parts.length; ++i)
            starts[i - 3] = Math.max(0, Integer.parseInt(parts[i]));
        } catch (NumberFormatException invalid) {
          java.util.Arrays.fill(starts, 0);
        }
      }
      if (revision.pending == -1) java.util.Arrays.fill(starts, 0);
      else if (revision.pending >= 0) starts[revision.pending] = 0;
      since = starts[0];
      groups = starts[1];
      channels = starts[2];
      edits = starts[3];
      photos = starts[4];
      filesSince = starts[5];
    }

    int[] starts() {
      return new int[]{since, groups, channels, edits, photos, filesSince};
    }

    boolean enabled() {
      return uid > 0 && epoch != null && (since > 0 || groups > 0 || channels > 0
          || edits > 0 || photos > 0 || filesSince > 0)
          && !cleanup().contains(epoch);
    }

    boolean sameVault(State now) {
      return now != null && epoch != null && epoch.equals(now.epoch) && owner.equals(now.owner);
    }

    State live() {
      State now = active(slot);
      return sameVault(now) ? now : null;
    }

    boolean permits(State now, int scope) {
      if (now == null || revision.stamps[scope] != now.revision.stamps[scope]) return false;
      int start = starts()[scope];
      return start > 0 && now.starts()[scope] == start;
    }

    boolean current() {
      State now = status(slot);
      return now != null && owner.equals(now.owner) && raw.equals(now.raw)
          && java.util.Objects.equals(epoch, now.epoch);
    }

    // Per-login policy metadata only. The opaque preference name never includes the chat id.
    private String floorKey(long peer) {
      return KEY + "_min_" + epoch + "_" + UUID.nameUUIDFromBytes(
          (owner + "/" + epoch + "/" + peer).getBytes(StandardCharsets.UTF_8));
    }

    int floor(long peer) {
      try {
        int value = Integer.parseInt(preferences.getString(floorKey(peer), "0"));
        return value >= 0 ? value : Integer.MAX_VALUE;
      } catch (RuntimeException unavailable) {
        return Integer.MAX_VALUE;
      }
    }

    boolean raiseFloor(long peer, int id) {
      if (id <= 0 || peer >= 0 || epoch == null) return false;
      synchronized (RecallSettings.class) {
        if (!read(preferences, COPY).equals(owner + "/" + epoch) || floor(peer) >= id) return false;
        preferences.edit().putString(floorKey(peer), Integer.toString(id)).apply();
        return true;
      }
    }

    void clearFloors(SharedPreferences.Editor editor) {
      for (String key : preferences.getAll().keySet())
        if (key.startsWith(KEY + "_min_" + epoch + "_")) editor.remove(key);
    }

    RecallVault files() {
      return new RecallVault(ApplicationLoader.applicationContext, epoch, owner);
    }

    private boolean stillSameOwner() {
      if (!UserConfig.isValidAccount(slot)) return false;
      UserConfig config = UserConfig.getInstance(slot);
      long currentUid = config.getClientUserId();
      if (currentUid != uid) return false;
      long signed = ConnectionsManager.getInstance(slot).isTestBackend() ? -currentUid : currentUid;
      String identity = slot + "/" + signed;
      return owner.equals(UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString());
    }

    private java.util.Map<String, String> snapshotFloors() {
      java.util.Map<String, String> saved = new java.util.HashMap<>();
      if (epoch == null) return saved;
      String prefix = KEY + "_min_" + epoch + "_";
      synchronized (RecallSettings.class) {
        for (String k : preferences.getAll().keySet()) {
          if (k.startsWith(prefix)) {
            String v = read(preferences, k);
            if (!v.isEmpty()) saved.put(k, v);
          }
        }
      }
      return saved;
    }

    private static int parseFloor(String rawFloor) {
      try {
        int value = Integer.parseInt(rawFloor);
        return value > 0 ? value : 0;
      } catch (RuntimeException invalid) {
        return 0;
      }
    }

    private void restorePreferences(boolean hadKey, String prevKey, boolean hadCopy, String prevCopy,
        java.util.Map<String, String> prevFloors) {
      if (!stillSameOwner()) return;
      SharedPreferences.Editor rollback = preferences.edit();
      if (hadKey) rollback.putString(KEY, prevKey);
      else rollback.remove(KEY);
      if (hadCopy) rollback.putString(COPY, prevCopy);
      else rollback.remove(COPY);
      if (editCycle.isEmpty()) rollback.remove(EDIT_CYCLE);
      else rollback.putString(EDIT_CYCLE, editCycle);
      if (prevFloors != null && !prevFloors.isEmpty()) {
        synchronized (RecallSettings.class) {
          for (java.util.Map.Entry<String, String> entry : prevFloors.entrySet()) {
            int savedFloor = parseFloor(entry.getValue());
            int currentFloor = parseFloor(read(preferences, entry.getKey()));
            if (savedFloor > currentFloor) rollback.putString(entry.getKey(), entry.getValue());
          }
        }
      }
      rollback.commit();
    }

    private void rollbackClear(boolean hadKey, String prevKey, boolean hadCopy, String prevCopy,
        java.util.Map<String, String> prevFloors, boolean hadCleanup) {
      if (!stillSameOwner() || hadCleanup) return;
      if (cleanup().edit().remove(epoch).commit()) {
        restorePreferences(hadKey, prevKey, hadCopy, prevCopy, prevFloors);
      } else {
        // Reverting cleanup failed to persist, so the on-disk journal may still trigger
        // resumeCleanup() on restart. Keep the in-memory cleanup marker aligned (fail-closed)
        // and avoid issuing a destructive remove(KEY).
        cleanup().edit().putString(epoch, owner).apply();
      }
    }

    // Only called on the main thread. A fresh revision invalidates work queued before a toggle.
    void set(String key, int index, int start, String success) {
      set(key, index, start, success, FULL, false, null);
    }

    void set(String key, int index, int start, String success, int scopes, boolean automatic, Runnable refreshed) {
      if (key == null ? epoch == null : !uuid(key) || index < ALL || index >= COUNT || start < 0) return;
      if (!current() || !changing.add(owner)) {
        if (key != null && epoch == null) IO.execute(() -> discardQuietly(key, owner));
        return;
      }
      Revision change = new Revision(revisions.getOrDefault(slot, stable), key == null ? -1 : index);
      revisions.put(slot, change);
      PrivateRecalls.invalidate(slot, 0);
      IO.execute(() -> {
        boolean ok = false;
        boolean hadKey = false, hadCopy = false, hadCleanup = false, cleanupMarked = false, attemptedWrite = false;
        String prevKey = null, prevCopy = null;
        java.util.Map<String, String> prevFloors = null;
        try {
          if (!current() || start > 0 && !foregroundOwner(this) || automatic && wanted(this) != scopes) return;
          hadKey = preferences.contains(KEY);
          prevKey = hadKey ? read(preferences, KEY) : null;
          hadCopy = preferences.contains(COPY);
          prevCopy = hadCopy ? read(preferences, COPY) : null;
          if (key == null) {
            // 先持久记录关闭，再删除两键；在两次写入之间退出也不能恢复默认值。
            if (!choices().edit().putString(account, "chosen").remove(KEPT + account).commit()) return;
            prevFloors = snapshotFloors();
            hadCleanup = cleanup().contains(epoch);
            if (!cleanup().edit().putString(epoch, owner).commit()) {
              if (!hadCleanup && stillSameOwner()) cleanup().edit().remove(epoch).commit();
              return;
            }
            cleanupMarked = true;
          }
          SharedPreferences.Editor editor = preferences.edit();
          if (key == null) {
            clearFloors(editor);
            editor.remove(KEY).remove(COPY).remove(EDIT_CYCLE);
          } else {
            int[] starts = starts();
            if (index == ALL) {
              for (int i = 0; i < COUNT; ++i) if ((scopes & 1 << i) != 0) starts[i] = start;
            } else starts[index] = start;
            // 同秒关闭又开启时起始时间可能不变。只让编辑开关使旧回填标记失效。
            if (start == 0 && (index == 3 || index == ALL && (scopes & 1 << 3) != 0))
              editor.putString(EDIT_CYCLE, UUID.randomUUID().toString());
            StringBuilder revision = new StringBuilder(owner + "/" + key + "/" + starts[0] + "/" + UUID.randomUUID());
            for (int i = 1; i < COUNT; ++i) revision.append('/').append(starts[i]);
            editor.putString(COPY, owner + "/" + key).putString(KEY, revision.toString());
          }
          if (automatic && introduces(this)) editor.putString(NOTICE, key);
          else editor.remove(NOTICE);
          if (start > 0 && !foregroundOwner(this) || automatic && wanted(this) != scopes) return;
          attemptedWrite = true;
          ok = editor.commit();
          if (!ok) {
            if (key == null) {
              rollbackClear(hadKey, prevKey, hadCopy, prevCopy, prevFloors, hadCleanup);
            } else if (start > 0) {
              restorePreferences(hadKey, prevKey, hadCopy, prevCopy, null);
            }
            // When disabling a single switch (key != null && start == 0) fails to persist,
            // keep the in-memory disabled state for this switch (fail-closed) without touching
            // other enabled switches or destroying persisted KEY with remove(KEY).
          } else {
            synchronized (choiceLock) {
              // commit 等待写盘时可能已经退出。旧任务不得消费此次退出刚写下的恢复选择。
              if (revisions.get(slot) == change) {
                if (!automatic && key != null) remember(this, "chosen");
                if (choices().contains(KEPT + account)) choices().edit().remove(KEPT + account).apply();
              }
            }
            if (key == null) erasePending(epoch, owner, success);
          }
        } catch (RuntimeException unavailable) {
          ok = false;
          try {
            if (key == null && cleanupMarked) {
              rollbackClear(hadKey, prevKey, hadCopy, prevCopy, prevFloors, hadCleanup);
            } else if (attemptedWrite && key != null && start > 0) {
              restorePreferences(hadKey, prevKey, hadCopy, prevCopy, null);
            }
          } catch (RuntimeException ignored) {
          }
        } finally {
          if (!ok && key != null && epoch == null) discardQuietly(key, owner);
          final boolean saved = ok;
          AndroidUtilities.runOnUIThread(() -> {
            revisions.replace(slot, change, new Revision(change, -2));
            changing.remove(owner);
            State latest = status(slot);
            if (latest == null || !owner.equals(latest.owner)) return;
            if (!saved) {
              hint(UiText.pick("设置未能保存，请检查可用空间后重试。", "Couldn’t save settings. Check available storage and try again."));
            } else {
              if (success != null && key != null && slot == UserConfig.selectedAccount) hint(success);
              if (automatic) PrivateRecalls.invalidate(slot, 0);
              if (refreshed != null && foregroundOwner(latest)) refreshed.run();
            }
          });
        }
      });
    }
  }

  private static String read(SharedPreferences prefs, String key) {
    try {
      return prefs.getString(key, "");
    } catch (ClassCastException invalid) {
      return "";
    }
  }

  private static boolean uuid(String value) {
    try {
      return value.length() == 36 && UUID.fromString(value).toString().equals(value);
    } catch (IllegalArgumentException badId) {
      return false;
    }
  }

  static State status(int slot) {
    try {
      if (!SUPPORTED || !UserConfig.isValidAccount(slot) || !FluxHost.account(slot)) return null;
      State s = new State(slot);
      return s.uid > 0 ? s : null;
    } catch (RuntimeException badState) {
      return null;
    }
  }

  // A disabled or hidden login may still have older copies. Remember restrictions without
  // re-enabling capture or exposing its contents to the foreground account.
  static State forRestriction(int slot) {
    try {
      if (!SUPPORTED || !UserConfig.isValidAccount(slot)
          || !UserConfig.getInstance(slot).getPreferences().contains(COPY)) return null;
      State s = new State(slot);
      return s.uid > 0 && s.epoch != null ? s : null;
    } catch (RuntimeException unavailable) {
      return null;
    }
  }

  static State active(int slot) {
    // Never interrupt the host's normal delete or chat-open path if local preferences fail.
    try {
      if (!SUPPORTED || !UserConfig.isValidAccount(slot) || !unlocked(slot)
          || !UserConfig.getInstance(slot).getPreferences().contains(KEY)) return null;
      State s = status(slot);
      return s != null && s.enabled() && unlocked(slot) ? s : null;
    } catch (RuntimeException unavailable) {
      return null;
    }
  }

  // 锁定只是暂时不可读。不能把它当成会话已禁止保存。
  static boolean locked(int slot) {
    return !unlocked(slot);
  }

  private static boolean unlocked(int slot) {
    return UserConfig.getInstance(slot).isConfigLoaded()
        && !SharedConfig.appLocked && !SharedConfig.isWaitingForPasscodeEnter;
  }

  private static boolean foregroundOwner(State s) {
    return s != null && s.slot == UserConfig.selectedAccount && !ApplicationLoader.mainInterfacePaused
        && unlocked(s.slot) && s.current();
  }

  private static SharedPreferences choices() {
    return ApplicationLoader.applicationContext.getSharedPreferences(KEY + "_choices", Context.MODE_PRIVATE);
  }

  private static void remember(State s, String decision) {
    choices().edit().putString(s.account, decision).apply();
  }

  private static boolean blank(State s) {
    return !s.preferences.contains(KEY) && !s.preferences.contains(COPY);
  }

  // 旧版清空也会删除两键。只有可证明的新安装或本次注册才能把无记录当作首次使用。
  private static boolean eligible(State s) {
    if (!foregroundOwner(s) || !blank(s)) return false;
    SharedPreferences prefs = choices();
    if (prefs.contains(s.account) && !"seen".equals(read(prefs, s.account))) return false;
    return s.owner.equals(read(s.preferences, SIGNUP)) || RecallInstall.fresh();
  }

  private static boolean introduces(State s) {
    return eligible(s) && !"seen".equals(read(choices(), s.account));
  }

  // 退出时仍开着的项目，按位记录。只有开关意愿，不含副本、起始时间或会话信息。
  private static int kept(State s) {
    try {
      int scopes = Integer.parseInt(read(choices(), KEPT + s.account));
      return scopes > 0 && scopes <= FULL ? scopes : 0;
    } catch (NumberFormatException missing) {
      return 0;
    }
  }

  // 本次登录应自动打开的项目。重登按退出前的选择，确认首次使用为六项，其余一律不动。
  private static int wanted(State s) {
    if (!foregroundOwner(s) || !blank(s)) return 0;
    int scopes = kept(s);
    return scopes != 0 ? scopes : eligible(s) ? FULL : 0;
  }

  /** 只由注册成功路径调用。普通登录也会清空槽位偏好，不能据此登记首次使用。 */
  public static void newLogin(int slot) {
    State s = status(slot);
    if (s == null || !UserConfig.getInstance(slot).isConfigLoaded()) return;
    try {
      if (blank(s) && !choices().contains(s.account))
        s.preferences.edit().putString(SIGNUP, s.owner).apply();
    } catch (RuntimeException unavailable) {
      failure(s);
    }
  }

  /** 登录完成、恢复前台、解锁及切换账号后，在主线程调用。 */
  public static void foreground(int slot) {
    State s = status(slot);
    if (s == null || changing.contains(s.owner)) return;
    try {
      if (wanted(s) != 0) prepareAll(s, true, () -> true, null);
      PrivateRecalls.resumeAll();
    } catch (RuntimeException unavailable) {
      failure(s);
    }
  }

  static State notice(int slot) {
    State s = status(slot);
    if (s == null || s.slot != UserConfig.selectedAccount || !unlocked(slot) || changing.contains(s.owner))
      return null;
    try {
      if (autoEnabled(s)) return "seen".equals(read(choices(), s.account)) ? null : s;
      return blank(s) && kept(s) == 0 && !choices().contains(s.account) && !s.owner.equals(read(s.preferences, SIGNUP))
          && !RecallInstall.fresh() ? s : null;
    } catch (RuntimeException unavailable) {
      return null;
    }
  }

  static boolean autoEnabled(State s) {
    return s != null && s.enabled() && s.epoch.equals(read(s.preferences, NOTICE));
  }

  // 列表是否已展示与旧账号是否作出选择各自记录。挂载前的查询不消费提示。
  static boolean listPending(State s) {
    try {
      return foregroundOwner(s) && notice(s.slot) != null && !choices().contains("list/" + s.account);
    } catch (RuntimeException unavailable) {
      return false;
    }
  }

  /** 仅由前台列表确认提示已显示后调用，显示失败或与其他窗口冲突时留待下次。 */
  static boolean markListShown(State s) {
    if (!listPending(s)) return false;
    try {
      boolean automatic = autoEnabled(s);
      SharedPreferences prefs = choices();
      SharedPreferences.Editor editor = prefs.edit().putString("list/" + s.account, "shown");
      if (automatic && !prefs.contains(s.account)) editor.putString(s.account, "seen");
      editor.apply();
      if (automatic) s.preferences.edit().remove(NOTICE).apply();
      return true;
    } catch (RuntimeException unavailable) {
      failure(s);
      return false;
    }
  }

  static boolean dismissNotice(State s) {
    if (!foregroundOwner(s)) return false;
    if (changing.contains(s.owner)) {
      hint(UiText.pick("正在保存，请稍后再试。", "Saving. Try again shortly."));
      return false;
    }
    if (notice(s.slot) == null) return false;
    try {
      boolean automatic = autoEnabled(s);
      remember(s, automatic ? "seen" : "chosen");
      if (automatic) s.preferences.edit().remove(NOTICE).apply();
      return true;
    } catch (RuntimeException unavailable) {
      failure(s);
      return false;
    }
  }

  static void enableAll(State s, java.util.function.BooleanSupplier visible, Runnable refreshed) {
    if (foregroundOwner(s) && visible.getAsBoolean() && !s.enabled() && notice(s.slot) != null)
      prepareAll(s, false, visible, refreshed);
  }

  private static void prepareAll(State s, boolean automatic, java.util.function.BooleanSupplier visible,
      Runnable refreshed) {
    // 先读完设置再占用，读取失败时不会一直停在“正在保存”。
    int scopes = automatic ? wanted(s) : FULL;
    String done = !automatic ? UiText.pick("已全部开启。", "All enabled.")
        : introduces(s) ? null : UiText.pick("已恢复退出前的防撤回设置。", "Deleted message settings restored.");
    if (!changing.add(s.owner)) {
      if (!automatic) hint(UiText.pick("正在保存，请稍后再试。", "Saving. Try again shortly."));
      return;
    }
    String key = s.epoch == null ? UUID.randomUUID().toString() : s.epoch;
    IO.execute(() -> {
      try {
        if (!foregroundOwner(s)) {
          changing.remove(s.owner);
          return;
        }
        RecallVault vault = new RecallVault(ApplicationLoader.applicationContext, key, s.owner);
        vault.prepare(s.epoch == null);
      } catch (Exception unavailable) {
        changing.remove(s.owner);
        if (s.epoch == null) discardQuietly(key, s.owner);
        failure(s);
        return;
      }
      AndroidUtilities.runOnUIThread(() -> {
        changing.remove(s.owner);
        int now = ConnectionsManager.getInstance(s.slot).getCurrentTime();
        if (!foregroundOwner(s) || !visible.getAsBoolean() || now <= 0) {
          if (s.epoch == null) IO.execute(() -> discardQuietly(key, s.owner));
          if (now <= 0 && foregroundOwner(s)) failure(s);
          return;
        }
        s.set(key, ALL, now, done, scopes, automatic, refreshed);
      });
    });
  }

  static void disableAll(State s) { disableAll(s, null); }

  private static void disableAll(State s, Runnable refreshed) {
    if (foregroundOwner(s) && s.enabled())
      s.set(s.epoch, ALL, 0, UiText.pick("已全部关闭，已有副本已隐藏。", "All off. Existing copies are hidden."), FULL, false, refreshed);
  }

  private static void hint(String text) {
    Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_SHORT).show();
  }

  static void failure(State state) {
    warn(state, UiText.pick("本机撤回副本不可用，请检查可用空间和设备锁，或在增强功能中清除副本。", "Local copies unavailable. Check storage and device lock, or clear copies in Extras."));
  }

  static void mediaMiss(State state) {
    warn(state, UiText.pick("未能保留部分附件。撤回前需完整下载到应用缓存，单件不超过 8 MiB。", "Some attachments couldn’t be kept. Download them fully to the app cache before deletion. Limit 8 MiB each."));
  }

  private static void warn(State state, String message) {
    AndroidUtilities.runOnUIThread(() -> {
      long tick = SystemClock.elapsedRealtime();
      if (tick >= nextHint && state.slot == UserConfig.selectedAccount && state.current()) {
        nextHint = tick + 30000;
        hint(message);
      }
    });
  }

  public static void show(IllgramMenuActivity page) {
    if (!page.allowPrivateCopies()) return;
    State s = status(page.getCurrentAccount());
    if (s == null) {
      hint(SUPPORTED ? UiText.pick("账号状态不可用，请重新打开增强功能。", "Account unavailable. Reopen Extras.") : UiText.pick("此功能需要安卓 6 或更高版本。", "Requires Android 6 or later."));
      return;
    }
    if (!page.presentFragment(new RecallPage(page)))
      hint(UiText.pick("无法打开防撤回设置，请稍后重试。", "Can’t open deleted message settings. Try again."));
  }

  // 开关只在原账号的前台页面上生效。正在保存时不排队，避免结果与点击顺序不符。
  private static State ready(IllgramMenuActivity page) {
    if (!page.canFinishEnabling()) return null;
    State s = status(page.getCurrentAccount());
    if (s == null || !s.current()) return null;
    if (changing.contains(s.owner)) {
      hint(UiText.pick("正在保存，请稍后再试。", "Saving. Try again shortly."));
      return null;
    }
    return s;
  }

  static void toggleAll(IllgramMenuActivity page, Runnable refreshed) {
    State s = ready(page);
    if (s == null) return;
    if (s.enabled()) disableAll(s, refreshed);
    else prepareAll(s, false, page::canFinishEnabling, refreshed);
  }

  static void toggle(IllgramMenuActivity page, int index, Runnable refreshed) {
    State s = ready(page);
    if (s == null || index < 0 || index >= COUNT) return;
    if (s.starts()[index] > 0)
      s.set(s.epoch, index, 0, UiText.pick("已关闭，已有副本已隐藏。", "Off. Existing copies are hidden."), FULL, false, refreshed);
    else enable(page, s, index, refreshed);
  }

  private static void openFailed(IllgramMenuActivity page, AlertDialog prompt) {
    if (page.getVisibleDialog() == prompt) page.setVisibleDialog(null);
    if (prompt.isShowing()) prompt.dismiss();
    if (page.canFinishEnabling()) {
      hint(UiText.pick("无法打开防撤回设置，请稍后重试。", "Can’t open deleted message settings. Try again."));
    }
  }

  private static void enable(IllgramMenuActivity page, State s, int index, Runnable refreshed) {
    final String key = s.epoch == null ? UUID.randomUUID().toString() : s.epoch;
    IO.execute(() -> {
      RecallVault vault = new RecallVault(ApplicationLoader.applicationContext, key, s.owner);
      try {
        vault.prepare(s.epoch == null);
      } catch (Exception unavailable) {
        failure(s);
        return;
      }
      AndroidUtilities.runOnUIThread(() -> {
        int now = ConnectionsManager.getInstance(s.slot).getCurrentTime();
        if (!s.current() || !page.canFinishEnabling() || now <= 0) {
          if (s.epoch == null) IO.execute(() -> discard(vault));
          if (now <= 0 && s.current() && page.canFinishEnabling()) {
            hint(UiText.pick("设置未能保存，请检查可用空间后重试。", "Couldn’t save settings. Check available storage and try again."));
          }
          return;
        }
        s.set(key, index, now, UiText.pick("已开启，仅保存之后收到的内容。", "On. Only new messages are kept."), FULL, false, refreshed);
      });
    });
  }

  static void confirmErase(IllgramMenuActivity page, Runnable refreshed) {
    State s = ready(page);
    if (s == null || s.epoch == null) return;
    AlertDialog confirm = new AlertDialog(page.getParentActivity(), AlertDialog.ALERT_TYPE_MESSAGE);
    confirm.setTitle(UiText.pick("关闭并清除当前账号的副本？", "Turn off and clear copies for this account?"));
    confirm.setMessage(UiText.pick("本机保存的撤回副本和编辑记录将无法恢复。不会删除 Telegram 消息或其他账号的副本。", "Local copies and edit history will be permanently deleted. Telegram messages and copies for other accounts won’t change."));
    confirm.setNegativeButton(UiText.pick("取消", "Cancel"), null);
    confirm.setPositiveButton(UiText.pick("确认清除", "Clear"), (d, which) -> {
      if (!page.ownsPrivateDialog(d) || !s.current()) return;
      s.set(null, 0, 0, UiText.pick("已清除当前账号的本机副本。", "Local copies cleared for this account."), FULL, false, refreshed);
    });
    if (page.showDialog(confirm) == null || page.getVisibleDialog() != confirm) openFailed(page, confirm);
  }

  private static void discard(RecallVault files) {
    try {
      files.erase();
    } catch (Exception unavailable) {
      AndroidUtilities.runOnUIThread(() -> hint(UiText.pick("部分本机副本未能清理，请检查设备存储。", "Some copies couldn’t be cleared. Check device storage.")));
    }
  }

  private static void discardQuietly(String key, String owner) {
    try {
      new RecallVault(ApplicationLoader.applicationContext, key, owner).erase();
    } catch (Exception ignored) {
      // Nothing was stored in this uncommitted vault; avoid masking the save error toast.
    }
  }

  private static SharedPreferences cleanup() {
    return ApplicationLoader.applicationContext.getSharedPreferences(KEY + "_cleanup", Context.MODE_PRIVATE);
  }

  private static void erasePending(String epoch, String owner, String success) {
    try {
      new RecallVault(ApplicationLoader.applicationContext, epoch, owner).erase();
      cleanup().edit().remove(epoch).apply();
      if (success != null) AndroidUtilities.runOnUIThread(() -> hint(success));
    } catch (Exception unavailable) {
      AndroidUtilities.runOnUIThread(() -> hint(UiText.pick("本机副本未能全部清理，下次启动时会重试。", "Some local copies remain. We’ll try again at next startup.")));
    }
  }

  public static void resumeCleanup() {
    if (!SUPPORTED) return;
    IO.execute(() -> {
      for (String key : cleanup().getAll().keySet()) {
        String owner = read(cleanup(), key);
        if (uuid(key) && uuid(owner)) erasePending(key, owner, null);
      }
      PrivateRecalls.resumeAll();
    });
  }

  /** Called before the host drops the user identity. Hidden accounts also require cleanup. */
  public static void logout(int slot) {
    if (!SUPPORTED) return;
    try {
      SharedPreferences prefs = UserConfig.getInstance(slot).getPreferences();
      if (!prefs.contains(COPY) && !prefs.contains(KEY)) return;
      State s = new State(slot);
      // 普通退出时槽位偏好即将清空，旧格式、部分关闭或损坏的记录都不能被当成新账号。
      // 仍开着的项目另行记下，供同一账号重登时恢复。正在关闭或已关闭的项目不计入。
      int[] starts = s.starts();
      int scopes = 0;
      for (int i = 0; i < COUNT; ++i) if (starts[i] > 0) scopes |= 1 << i;
      SharedPreferences.Editor choice = choices().edit();
      if (scopes != FULL) choice.putString(s.account, "chosen");
      if (scopes != 0 && s.enabled()) choice.putString(KEPT + s.account, Integer.toString(scopes));
      else choice.remove(KEPT + s.account);
      synchronized (choiceLock) {
        revisions.put(slot, new Revision(new Revision(s.revision, ALL), -2));
        choice.apply();
      }
      if (s.epoch == null) return;
      cleanup().edit().putString(s.epoch, s.owner).apply();
      SharedPreferences.Editor editor = s.preferences.edit();
      s.clearFloors(editor);
      editor.remove(KEY).remove(COPY).remove(EDIT_CYCLE).apply();
      AndroidUtilities.runOnUIThread(() -> PrivateRecalls.invalidate(slot, 0));
      IO.execute(() -> erasePending(s.epoch, s.owner, null));
    } catch (RuntimeException invalid) {
      AndroidUtilities.runOnUIThread(() -> hint(UiText.pick("无法核对本机撤回副本，账号已停用。", "Can’t verify local copies. Disabled for this account.")));
    }
  }

  private RecallSettings() {}
}
