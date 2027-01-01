// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;

import android.app.Dialog;
import android.content.ContextWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
@LooperMode(LooperMode.Mode.PAUSED)
public final class ConsolePauseTest {
  private ActivityController<MainActivity> controller;
  private Dialog panel;
  private Button oldConfirm;
  private AgentSession oldSession;

  @Before
  public void authorizeSampleRead() {
    controller = Robolectric.buildActivity(MainActivity.class).setup();
    openWorkConsole();
    AgentConsole console = ReflectionHelpers.getField(controller.get(), "assistant");
    oldSession = ReflectionHelpers.getField(console, "session");
    reviewRead();
    tap("仅授权这一次");
    oldConfirm = button("确认执行一次");
    assertTrue(oldConfirm.isEnabled());
    assertTrue(oldSession.audit().contains("仅授权本次"));
  }

  @After
  public void close() {
    controller.close();
    ShadowLooper.idleMainLooper();
  }

  @Test
  public void pauseClearsReadGrantBeforeResume() {
    controller.pause();
    assertFalse(panel.isShowing());
    assertFalse(oldConfirm.isEnabled());
    assertTrue(oldSession.replay().isEmpty());
    controller.resume();
    checkFreshApprovalRequired();
  }

  @Test
  public void recreationDoesNotRestoreReadGrantOrAcceptOldConfirmation() {
    MainActivity previous = controller.get();
    controller.recreate();
    assertNotSame(previous, controller.get());
    checkFreshApprovalRequired();
  }

  private void checkFreshApprovalRequired() {
    assertFalse(panel.isShowing());
    assertFalse(oldConfirm.isEnabled());
    assertTrue(oldSession.replay().isEmpty());
    oldConfirm.performClick();
    ShadowLooper.idleMainLooper();
    assertFalse(panel.isShowing());
    assertEquals(0L, oldSession.cooldownRemaining(android.os.SystemClock.elapsedRealtime()));
    openWorkConsole();
    tap("查看本次操作记录");
    assertNotNull(find("本次没有操作"));
    tap("‹  助手控制台");
    reviewRead();
    Button grant = button("仅授权这一次");
    // Deliver a queued click even though the original view is now detached and disabled.
    oldConfirm.performClick();
    ShadowLooper.idleMainLooper();
    assertTrue(panel.isShowing());
    assertSame(grant, button("仅授权这一次"));
    assertTrue(grant.isEnabled());
    assertNull(find("确认执行一次"));
    assertNull(find("打开示例聊天"));
    assertNull(find("这版配色"));
    assertEquals(0L, oldSession.cooldownRemaining(android.os.SystemClock.elapsedRealtime()));
  }

  private void openWorkConsole() {
    MainActivity activity = controller.get();
    // This JVM suite has no packaged preview manifest.
    if (!activity.hasConsole()) {
      ReflectionHelpers.setField(activity, "mBase", new ContextWrapper(activity.getBaseContext()) {
        @Override public String getPackageName() { return "org.fluxgram.preview"; }
      });
    }
    assertTrue(activity.hasConsole());
    activity.console(1L);
    ListView choices = ShadowAlertDialog.getLatestAlertDialog().getListView();
    assertEquals(1, choices.getCount());
    assertTrue(choices.getItemAtPosition(0).toString().contains("工作"));
    choices.performItemClick(choices.getAdapter().getView(0, null, choices), 0, 0);
    ShadowLooper.idleMainLooper();
    panel = ShadowDialog.getLatestDialog();
    assertTrue(panel.isShowing());
  }

  private void reviewRead() {
    tap("新建单项计划");
    tap("读取一条预览");
    tap("预览计划");
    assertNotNull(find("当前消息 1000"));
  }

  private TextView find(String text) {
    return find(panel.getWindow().getDecorView(), text);
  }

  private static TextView find(View view, String text) {
    if (view instanceof TextView && ((TextView) view).getText().toString().contains(text))
      return (TextView) view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        TextView hit = find(group.getChildAt(i), text);
        if (hit != null) return hit;
      }
    }
    return null;
  }

  private Button button(String text) {
    TextView hit = find(text);
    assertTrue(text, hit instanceof Button);
    return (Button) hit;
  }

  private void tap(String text) {
    Button target = button(text);
    assertTrue(text, target.isEnabled());
    assertTrue(text, target.performClick());
    ShadowLooper.idleMainLooper();
  }
}
