// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.armjourney;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/** Dedicated, offline AVD only. Exercise production views with the bundled sample data. */
public final class OfflineJourney extends Instrumentation {
  private static final String PACKAGE = "org.fluxgram.mobile";
  private static final String CLIENT = PACKAGE + ".ClientActivity";
  private static final String MAIN = "org.fluxgram.preview.MainActivity";
  private static final String CHECK = "检查本机 TDLib";
  private static final String OPEN = "打开示例和本地归档";
  private static final String VERSION = "本机 TDLib 1.8.66 · 已加载，未建立会话";
  private static final String SAMPLE = "示例数据   ·   导入 Telegram Desktop 的 JSON 文件";
  private static final String COVERAGE = "已纳入 9 个聊天";
  private static final long TIMEOUT = 240_000L;
  private Activity resumed;
  private String step;

  @Override public void onCreate(Bundle args) {
    super.onCreate(args);
    start();
  }

  @Override public void callActivityOnResume(Activity a) {
    super.callActivityOnResume(a);
    resumed = a;
  }

  @Override public void callActivityOnPause(Activity a) {
    if (resumed == a) resumed = null;
    super.callActivityOnPause(a);
  }

  private static void require(boolean ok, String what) {
    if (!ok) throw new AssertionError(what);
  }

  // FutureTask propagates assertions to the test thread instead of crashing the main looper.
  private <T> T ui(Callable<T> task) throws Throwable {
    FutureTask<T> future = new FutureTask<>(task);
    runOnMainSync(future);
    try {
      return future.get();
    } catch (ExecutionException e) {
      throw e.getCause();
    }
  }

  private void passed(String label) {
    Bundle report = new Bundle();
    report.putString("checkpoint", "PASS " + label);
    sendStatus(1, report);
  }

  private Activity launch(String expected, Callable<Void> action) throws Throwable {
    ActivityMonitor monitor = addMonitor(expected, null, false);
    try {
      ui(action);
      Activity a = monitor.waitForActivityWithTimeout(TIMEOUT);
      require(a != null && expected.equals(a.getClass().getName()), "activity timeout");
      return a;
    } finally {
      removeMonitor(monitor);
    }
  }

  // Exact labels for every action. A tab has two copies of its label when selected,
  // so require the clickable parent in the navigation bar and ignore the toolbar title.
  private static View find(View view, String label, boolean tab) {
    if (view.getVisibility() != View.VISIBLE) return null;
    if (view instanceof TextView) {
      String text = ((TextView) view).getText().toString();
      if (COVERAGE.equals(label) ? text.startsWith(label) : label.equals(text)) {
        if (!tab) return view;
        if (view.getParent() instanceof View && ((View) view.getParent()).isClickable()) {
          return (View) view.getParent();
        }
      }
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); ++i) {
        View found = find(group.getChildAt(i), label, tab);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static View visible(Activity a, String label, boolean tab) {
    View v = find(a.getWindow().getDecorView(), label, tab);
    return v != null && v.isShown() && v.getWidth() > 0 && v.getHeight() > 0 ? v : null;
  }

  private void await(Activity a, String tab, String... labels) throws Throwable {
    long end = SystemClock.uptimeMillis() + TIMEOUT;
    do {
      waitForIdleSync();
      if (ui(() -> {
        if (resumed != a || a.isFinishing() || a.isDestroyed()) return false;
        if (tab != null) {
          View item = visible(a, tab, true);
          if (item == null || !item.isSelected()) return false;
        }
        for (String s : labels) if (visible(a, s, false) == null) return false;
        return true;
      })) return;
      SystemClock.sleep(250);
    } while (SystemClock.uptimeMillis() < end);
    throw new AssertionError("view timeout");
  }

  private void tap(Activity a, String label) {
    boolean report = "简报".equals(label);
    require(report ? MAIN.equals(a.getClass().getName())
        : CLIENT.equals(a.getClass().getName()) && (OPEN.equals(label) || CHECK.equals(label)),
        "unexpected action");
    View view = visible(a, label, report);
    require(resumed == a && view != null && view.isEnabled() && view.isClickable()
        && (report ? !view.isSelected() : view instanceof Button), "control not ready");
    require(view.performClick(), "click not handled");
  }

  private void journey() throws Throwable {
    step = "launcher";
    Context context = getTargetContext();
    require(PACKAGE.equals(context.getPackageName()), "target");
    Intent intent = context.getPackageManager().getLaunchIntentForPackage(PACKAGE);
    require(intent != null && Intent.ACTION_MAIN.equals(intent.getAction())
        && intent.hasCategory(Intent.CATEGORY_LAUNCHER) && intent.getComponent() != null
        && CLIENT.equals(intent.getComponent().getClassName())
        && PACKAGE.equals(intent.getComponent().getPackageName()), "launcher intent");
    Activity client = launch(CLIENT, () -> { context.startActivity(intent); return null; });
    await(client, null, "illugram", CHECK, OPEN);
    passed("MAIN/LAUNCHER " + CLIENT);

    step = "local TDLib";
    ui(() -> { tap(client, CHECK); return null; });
    await(client, null, VERSION, OPEN);
    passed(VERSION);

    step = "sample inbox";
    Activity main = launch(MAIN, () -> { tap(client, OPEN); return null; });
    await(main, "收件箱", SAMPLE, "未读", "设计协作组");
    passed(MAIN + " 收件箱 · 示例数据");

    step = "brief";
    ui(() -> { tap(main, "简报"); return null; });
    await(main, "简报", SAMPLE, COVERAGE);
    passed("简报 · " + COVERAGE);

    step = "back to inbox";
    ui(() -> { main.onBackPressed(); return null; });
    await(main, "收件箱", SAMPLE, "未读", "设计协作组");
    passed("返回收件箱");

    step = "back to welcome";
    ui(() -> { main.onBackPressed(); return null; });
    await(client, null, "illugram", CHECK, OPEN, VERSION);
    passed("返回原欢迎页 · " + VERSION);
  }

  @Override public void onStart() {
    Bundle result = new Bundle();
    try {
      journey();
      result.putString("status", "PASS ARM_OFFLINE_JOURNEY");
    } catch (Throwable ex) {
      result.putString("status", "FAIL " + step + " " + ex.getClass().getSimpleName()
          + (ex instanceof AssertionError ? " " + ex.getMessage() : ""));
      finish(Activity.RESULT_CANCELED, result);
      return;
    }
    finish(Activity.RESULT_OK, result);
  }
}
