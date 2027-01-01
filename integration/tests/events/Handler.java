// SPDX-License-Identifier: GPL-2.0-or-later
package android.os;

public class Handler {
  private static Runnable posted;
  public static int posts;
  public static long delay;

  public Handler(Looper main) {}

  public void removeCallbacks(Runnable callback) {
    if (posted == callback) posted = null;
  }

  public boolean postDelayed(Runnable callback, long wait) {
    if (posted != null) throw new AssertionError("duplicate dispatch");
    posts++;
    delay = wait;
    posted = callback;
    return true;
  }

  public static boolean drain() {
    if (posted == null) return false;
    Runnable next = posted;
    posted = null;
    next.run();
    return true;
  }
}
