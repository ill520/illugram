// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowSystemClock;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
@LooperMode(LooperMode.Mode.PAUSED)
public class CommandApprovalTest {
  private final ArrayDeque<Runnable> work = new ArrayDeque<>();
  private ActivityController<Activity> controller;
  private CommandTransportTest.Fake fake;
  private CommandPanel panel;
  private EditText token, instruction;
  private boolean active = true;
  private int opened;

  @Before public void send() throws Exception {
    controller = Robolectric.buildActivity(Activity.class).setup();
    fake = new CommandTransportTest.Fake();
    panel = new CommandPanel(controller.get(), false, new CommandPanel.Host() {
      public boolean active() { return active; }
      public String open(CommandRoute route) {
        assertSame(CommandRoute.SETTINGS, route);
        opened++;
        return null;
      }
    }, work::add, url -> { fake.opens++; return fake; });
    controller.get().setContentView(panel);
    idle();
    field("https://服务域名/v1").setText("https://gateway.example/v1");
    field("模型名称").setText("test-model");
    token = field("本次访问令牌");
    token.setText("synthetic-test-credential-07");
    instruction = field("例如，打开设置");
    instruction.setText("打开设置");
    button("检查指令").performClick();
    button("发送给模型").performClick();
    assertTrue("连续点击不能跳过发送确认", work.isEmpty());
    ShadowSystemClock.advanceBy(Duration.ofMillis(500));
    button("发送给模型").performClick();
    assertEquals(1, work.size());
    FutureTask<Void> io = new FutureTask<>(work.remove(), null);
    new Thread(io).start();
    io.get(5, TimeUnit.SECONDS);
    assertEquals(1, fake.opens);
    assertEquals(0, opened); // 主线程尚未消费回调。
  }
  @After public void close() { if (controller != null) controller.close(); }
  private void idle() { shadowOf(Looper.getMainLooper()).idle(); }
  private View find(View v, String label) {
    if (!v.isShown() || !v.isEnabled()) return null;
    if (v instanceof EditText && label.equals(String.valueOf(((EditText) v).getHint()))) return v;
    if (v instanceof Button && label.contentEquals(((Button) v).getText())) return v;
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = find(group.getChildAt(i), label);
        if (found != null) return found;
      }
    }
    return null;
  }
  private EditText field(String hint) { return (EditText) find(panel, hint); }
  private Button button(String label) {
    View v = find(panel, label);
    assertNotNull(label, v);
    return (Button) v;
  }
  private Button approval() {
    idle();
    ShadowSystemClock.advanceBy(Duration.ofMillis(500));
    assertEquals(0, opened);
    return button("确认打开");
  }
  private void blocked() {
    idle();
    assertNull(find(panel, "确认打开"));
    assertEquals(0, opened);
    assertEquals(1, fake.opens);
  }
  @Test public void approvalIsExplicitAndSingleUse() {
    Button old = approval();
    old.performClick();
    old.performClick();
    idle();
    assertEquals(1, opened);
    assertEquals(1, fake.opens);
  }
  @Test public void deadlineIsCheckedEvenBeforeTimerRuns() {
    Button old = approval();
    ShadowSystemClock.advanceBy(Duration.ofSeconds(60));
    old.performClick();
    blocked();
  }
  @Test public void accountLostBeforeConfirmation() {
    Button old = approval();
    active = false;
    old.performClick();
    blocked();
  }
  @Test public void accountLostBeforeDelivery() { active = false; blocked(); }
  @Test public void cancelBeforeDelivery() { button("取消").performClick(); blocked(); }
  @Test public void sessionClearedBeforeDelivery() {
    panel.clearSession();
    blocked();
    assertEquals(0, token.length());
    assertEquals(0, instruction.length());
  }
}
