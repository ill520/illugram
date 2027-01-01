package org.fluxgram.core;

import java.util.ArrayList;
import java.util.Properties;
import java.util.Random;

/** 每个平台只传固定通用值及预置表，不接收本机信息。表下标持久化后只可追加机型。 */
public final class DevicePolicy {
  public static final class Profile {
    public final String model, system;

    private Profile(String model, String system) {
      this.model = model;
      this.system = system;
    }
  }

  /** 将传入构造器的同一份键值原子保存并读回核对，成功后才能联网。 */
  public interface Save {
    boolean verified();
  }

  private final Properties keys;
  private final Random random;
  private final Save save;
  private final Profile generic;
  private final Profile[] profiles;
  private boolean pendingClear;

  /** 首次使用传空表，读取失败传 null。每个机型依次配完所有系统版本。 */
  public DevicePolicy(Properties keys, String[] models, String[] systems, String genericModel,
                      String genericSystem, Random random, Save save) {
    this.keys = keys;
    this.random = random;
    this.save = save;
    generic = new Profile(genericModel, genericSystem);
    profiles = new Profile[models.length * systems.length];
    int i = 0;
    for (String model : models) {
      for (String system : systems) profiles[i++] = new Profile(model, system);
    }
  }

  private int index(String key) {
    if (keys == null) return -1;
    try {
      int id = Integer.parseInt(keys.getProperty(key, "-1"));
      return id >= 0 && id < profiles.length ? id : -1;
    } catch (NumberFormatException invalid) {
      return -1;
    }
  }

  public synchronized Profile get(int slot) {
    int id = slot < 0 ? -1 : index(Integer.toString(slot));
    return id < 0 ? generic : profiles[id];
  }

  public synchronized boolean enabled(int slot) {
    return get(slot) != generic;
  }

  /** 供两端导出有限判断表。先取未使用的组合，用尽后仍避开上次机型。 */
  public enum Candidate { SKIP, FIRST, FALLBACK }
  public enum Action { KEEP, DRAW, CLEAR, REMEMBER_AND_CLEAR }

  /** 退出和取消均清除当前值，只有真正退出才记录上次机型。 */
  public static Action action(boolean enabled, boolean randomize, boolean logout) {
    if (logout && enabled) return Action.REMEMBER_AND_CLEAR;
    if (logout || !randomize) return Action.CLEAR;
    return enabled ? Action.KEEP : Action.DRAW;
  }

  public static Candidate candidate(boolean previousModel, boolean used) {
    if (previousModel) return Candidate.SKIP;
    return used ? Candidate.FALLBACK : Candidate.FIRST;
  }

  private int draw(int last) {
    boolean[] used = new boolean[profiles.length];
    for (String key : keys.stringPropertyNames()) {
      if (key.startsWith("last.")) continue;
      int id = index(key);
      if (id >= 0) used[id] = true;
    }
    ArrayList<Integer> first = new ArrayList<>(), fallback = new ArrayList<>();
    for (int i = 0; i < profiles.length; i++) {
      Candidate rank = candidate(last >= 0 && profiles[i].model.equals(profiles[last].model), used[i]);
      if (rank == Candidate.FIRST) first.add(i);
      if (rank == Candidate.FALLBACK) fallback.add(i);
    }
    ArrayList<Integer> pool = first.isEmpty() ? fallback : first;
    return pool.isEmpty() ? -1 : pool.get(random.nextInt(pool.size()));
  }

  private boolean persist() {
    try {
      return save.verified();
    } catch (RuntimeException unavailable) {
      return false;
    }
  }

  /** 仅用于尚未登录的槽位，失败时宿主须停止此次登录。 */
  public synchronized boolean choose(int slot, boolean randomize) {
    if (slot < 0 || keys == null) return false;
    Action change = action(enabled(slot), randomize, false);
    if (change == Action.CLEAR) return clear(slot, false);
    if (change == Action.KEEP) return true;
    String key = Integer.toString(slot);
    int id;
    try {
      id = draw(index("last." + slot));
    } catch (RuntimeException unavailable) {
      return false;
    }
    if (id < 0) return false;
    String old = keys.getProperty(key);
    keys.setProperty(key, Integer.toString(id));
    if (persist()) return true;
    if (old == null) keys.remove(key);
    else keys.setProperty(key, old);
    return false;
  }

  /** 真正退出才更新历史。取消登录只清除候选，写失败下次仍需重试。 */
  public synchronized boolean clear(int slot, boolean logout) {
    if (slot < 0 || keys == null) return false;
    String key = Integer.toString(slot);
    int id = index(key);
    if (keys.remove(key) == null && !pendingClear) return true;
    if (action(id >= 0, false, logout) == Action.REMEMBER_AND_CLEAR) {
      keys.setProperty("last." + slot, Integer.toString(id));
    }
    pendingClear = !persist();
    return !pendingClear;
  }
}
