package org.fluxgram.core;

/** 登录页面的纯判断。每次添加账号重新开始，代理标识和请求由各端保管。 */
public final class LoginPolicy {
  private LoginPolicy() {}

  public interface Occupied {
    boolean at(int slot);
  }

  public static final int INITIAL_SLOTS = 8;

  public static int slotAt(int position, boolean reverse) {
    return reverse && position < INITIAL_SLOTS ? INITIAL_SLOTS - 1 - position : position;
  }

  public static boolean available(boolean active, boolean loggingIn) {
    return !active && !loggingIn;
  }

  /** 只返回编号。由宿主在同一临界区内登记新槽位，不移动已有账号。 */
  public static int nextSlot(boolean reverse, Occupied active, Occupied loggingIn) {
    for (int i = 0; i < Integer.MAX_VALUE; i++) {
      int slot = slotAt(i, reverse);
      if (available(active.at(slot), loggingIn.at(slot))) return slot;
    }
    return -1;
  }

  public enum Choice { FOLLOW, DIRECT, PINNED }
  public enum Route { DIRECT, GLOBAL, PINNED, TOR, WAIT }

  public static Environment start() {
    return environment(false, Choice.FOLLOW, false);
  }

  public static Environment environment(boolean enabled, Choice choice, boolean random) {
    return new Environment(enabled, choice, random);
  }

  public static final class Environment {
    public final boolean enabled, random;
    public final Choice choice;

    private Environment(boolean enabled, Choice choice, boolean random) {
      this.enabled = enabled;
      this.random = enabled && random;
      this.choice = enabled && choice != null ? choice : Choice.FOLLOW;
    }

    /** TOR 表示完全交由 Tor 处理，未就绪时也不能借用其他线路。 */
    public Route route(boolean tor, boolean globalEnabled, boolean globalValid, boolean pinnedValid) {
      if (tor) return Route.TOR;
      if (choice == Choice.PINNED) return pinnedValid ? Route.PINNED : Route.WAIT;
      if (choice == Choice.DIRECT || !globalEnabled) return Route.DIRECT;
      return globalValid ? Route.GLOBAL : Route.WAIT;
    }
  }

  /** 未识别或缺少的方式映射为 NONE。扫码和改号是退出当前验证流程的入口。 */
  public enum Method { NONE, APP, SMS, CALL, FLASH_CALL, MISSED_CALL, EMAIL, FRAGMENT_SMS,
                       FIREBASE_SMS, SMS_WORD, SMS_PHRASE }

  public static Steps steps(Method current, Method next, int seconds, boolean limited, boolean email) {
    return new Steps(current, next, seconds, limited, email);
  }

  /** 只描述页面。倒计时结束后重新计算，只有用户点击才发起重发。 */
  public static final class Steps {
    public final boolean scan = true, changeNumber = true;
    public final boolean otherDevice, emailRequired, canResend, canResendEmail;
    public final int waitSeconds;
    public final Method next;

    private Steps(Method current, Method next, int seconds, boolean limited, boolean email) {
      boolean emailCode = current == Method.EMAIL;
      emailRequired = email || emailCode;
      otherDevice = !emailRequired && current == Method.APP;
      this.next = next == null || (email && !emailCode) ? Method.NONE : next;
      waitSeconds = limited || emailCode || this.next != Method.NONE ? Math.max(0, seconds) : 0;
      canResend = !limited && waitSeconds == 0 && this.next != Method.NONE;
      canResendEmail = emailCode && !limited && waitSeconds == 0;
    }
  }
}
