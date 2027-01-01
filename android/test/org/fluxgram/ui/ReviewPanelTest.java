// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;

import android.app.Activity;
import android.widget.Button;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
@LooperMode(LooperMode.Mode.PAUSED)
public class ReviewPanelTest {
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private ActivityController<Activity> activity;
  private PanelKit kit;

  @Before public void setup() {
    activity = Robolectric.buildActivity(Activity.class).setup();
    PrivateVault vault = new PrivateVault(activity.get().getCacheDir(), null);
    kit = new PanelKit(activity.get(), 7, "工作", false, worker, vault, () -> {}, () -> {});
    kit.page("助手控制台");
  }

  @After public void close() {
    kit.dismiss();
    worker.shutdownNow();
    activity.close();
  }

  @Test public void rejectedReadRestoresControlsAndReportsFailure() {
    Button retry = kit.button("重试", () -> {});
    worker.shutdown();
    int[] failures = {0};
    kit.read("proxy-7", value -> fail(), () -> failures[0]++);
    assertTrue(retry.isEnabled());
    assertEquals(1, failures[0]);
  }

  @Test public void oldPageResultDoesNotLockNewPage() throws Exception {
    Button old = kit.button("读取", () -> {});
    kit.read("proxy-7", value -> fail(), () -> fail("过期页面不该收到失败通知"));
    assertFalse(old.isEnabled());
    kit.page("代理设置");
    Button next = kit.button("返回", () -> {});
    worker.submit(() -> {}).get(5, java.util.concurrent.TimeUnit.SECONDS);
    ShadowLooper.idleMainLooper();
    assertTrue(next.isEnabled());
  }
}
