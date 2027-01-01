// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.TextView;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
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
public class IsolatedPanelTest implements CommandPanel.Host {
  private final ArrayDeque<Runnable> work = new ArrayDeque<>();
  private final List<CommandRoute> opened = new ArrayList<>();
  private final List<TextView> texts = new ArrayList<>();
  private ActivityController<Activity> controller;
  private CommandTransportTest.Fake fake;
  private CommandPanel panel;
  private EditText input;
  private Switch local;

  public boolean active() { return true; }
  public String open(CommandRoute route) { opened.add(route); return null; }
  @Before public void setup() throws Exception {
    controller = Robolectric.buildActivity(Activity.class).setup();
    fake = new CommandTransportTest.Fake();
  }
  @After public void close() { controller.close(); }
  private void collect(View v) {
    if (v instanceof TextView) texts.add((TextView) v);
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i));
    }
  }
  private void mount(boolean publicEntry) {
    Activity a = controller.get();
    panel = publicEntry ? new CommandPanel(a, false, this)
        : new CommandPanel(a, true, this, work::add, url -> {
          assertEquals(IsolatedEndpoint.LOGICAL, url.toExternalForm());
          fake.opens++;
          return fake;
        }, true);
    a.setContentView(panel);
    idle();
    collect(panel);
    for (TextView t : texts) if (t instanceof EditText) {
      assertNull("隔离页只能有一个输入框", input);
      input = (EditText) t;
    }
    assertNotNull(input);
    assertEquals("例如，打开设置", input.getHint().toString());
    local = (Switch) texts.stream().filter(t -> t instanceof Switch
        && "使用 Mac 本地模型".contentEquals(t.getText())).findFirst().get();
    assertTrue(local.isShown() && local.isEnabled());
    assertFalse(local.isChecked());
  }
  private void idle() { shadowOf(Looper.getMainLooper()).idle(); }
  private void waitForTap() { ShadowSystemClock.advanceBy(Duration.ofMillis(500)); }
  private boolean shows(String part) {
    return texts.stream().anyMatch(t -> t.isShown() && t.getText().toString().contains(part));
  }
  private void tap(String label) {
    for (TextView v : texts) if (v instanceof Button && v.isShown() && v.isEnabled()
        && label.contentEquals(v.getText())) { v.performClick(); return; }
    fail("缺少可用按钮 " + label);
  }
  private void assertModeLocked(boolean selected) {
    assertFalse(local.isEnabled());
    assertEquals(selected, local.isChecked());
    local.setChecked(!selected);
    assertEquals("已审核的模式不能被改写", selected, local.isChecked());
  }
  private void send(String example) {
    boolean selected = local.isChecked();
    tap(example);
    assertEquals(example, input.getText().toString());
    tap("检查指令");
    assertTrue(shows("「" + example + "」"));
    assertModeLocked(selected);
    if (selected) assertTrue(shows("Qwen3-0.6B"));
    assertTrue(work.isEmpty());
    waitForTap();
    tap("发送测试指令");
    assertEquals(1, work.size());
    assertModeLocked(selected);
    work.remove().run(); // 仅注入的 Fake，主线程回调留到 idle 后消费。
  }

  @Test public void publicEntryOnlyExposesSampleInput() {
    mount(true);
    assertTrue(shows("隔离测试"));
    assertFalse(shows("接口地址") || shows("访问令牌") || shows("模型连接"));
  }

  @Test public void nonSamplesAndUnconfirmedExamplesNeverQueue() {
    mount(false);
    for (String value : new String[]{"打开设置 ", "打开设置并发送", "自定义输入"}) {
      input.setText(value);
      tap("检查指令");
      assertTrue(shows("只接收示例指令"));
      assertFalse(shows("发送测试指令"));
    }
    for (String sample : IsolatedEndpoint.examples()) {
      tap(sample);
      assertEquals(sample, input.getText().toString());
    }
    tap("检查指令");
    tap("取消");
    assertEquals(0, input.length());
    assertTrue(work.isEmpty());
    assertEquals(0, fake.opens);
    assertTrue(opened.isEmpty());
  }

  @Test public void fixedPayloadAndSecondDecisionForNativeSuggestion() throws Exception {
    mount(false);
    checkPayloadAndDecisions("illgram-isolated");
  }

  @Test public void localModelOnlyAcceptsSamplesAndRequiresBothDecisions() throws Exception {
    mount(false);
    tap("使用 Mac 本地模型");
    assertTrue(local.isChecked());
    assertEquals(23, IsolatedEndpoint.examples().length);
    for (String value : new String[]{"打开设置 ", "打开设置并发送", "自定义输入"}) {
      input.setText(value);
      tap("检查指令");
      assertTrue(shows("只接收示例指令"));
      assertFalse(shows("发送测试指令"));
      assertTrue(work.isEmpty() && opened.isEmpty());
      assertEquals(0, fake.opens);
    }
    assertTrue(local.isChecked());
    checkPayloadAndDecisions("illgram-local-qwen3-0.6b");
  }

  private void localReply() throws Exception {
    fake.response = new JSONObject(new String(fake.response, UTF_8))
        .put("model", IsolatedEndpoint.LOCAL_MODEL).toString().getBytes(UTF_8);
  }

  private void checkPayloadAndDecisions(String model) throws Exception {
    input.setText("不应出现在请求中的文字");
    if (IsolatedEndpoint.LOCAL_MODEL.equals(model)) localReply();
    send("请打开设置页");
    assertEquals(1, fake.opens);
    JSONObject body = new JSONObject(new String(fake.body.toByteArray(), UTF_8));
    assertEquals(5, body.length());
    assertEquals(model, body.getString("model"));
    assertFalse(body.getBoolean("store"));
    assertFalse(body.getBoolean("stream"));
    assertEquals(128, body.getInt("max_completion_tokens"));
    JSONArray messages = body.getJSONArray("messages");
    assertEquals(2, messages.length());
    JSONObject system = messages.getJSONObject(0), user = messages.getJSONObject(1);
    assertEquals(2, system.length());
    assertEquals("system", system.getString("role"));
    assertEquals(CommandRoute.instructions(), system.getString("content"));
    assertEquals(2, user.length());
    assertEquals("user", user.getString("role"));
    assertEquals("请打开设置页", user.getString("content"));
    idle();
    assertTrue(shows("建议打开「设置」"));
    assertModeLocked(!"illgram-isolated".equals(model));
    tap("确认打开");
    assertTrue(opened.isEmpty());
    waitForTap();
    tap("确认打开");
    assertEquals(Collections.singletonList(CommandRoute.SETTINGS), opened);
    assertEquals(0, input.length());
    assertFalse(shows("确认打开"));
    assertTrue(local.isEnabled());
    assertFalse(local.isChecked());
  }

  @Test public void ruleReplyCannotBeDisplayedAsLocalPrediction() {
    mount(false);
    tap("使用 Mac 本地模型");
    send("打开设置");
    idle();
    assertTrue(shows("Mac 本地模型未给出建议"));
    assertFalse(shows("确认打开"));
    assertTrue(local.isEnabled() && local.isChecked());
    assertEquals(1, fake.opens);
    assertTrue(work.isEmpty() && opened.isEmpty());
  }

  @Test public void missingLocalWorkerExplainsHowToRecoverWithoutFallingBack() {
    mount(false);
    tap("使用 Mac 本地模型");
    fake.status = 503;
    send("打开设置");
    idle();
    assertTrue(shows("在 Mac 上启动配套的本地模型服务"));
    assertFalse(shows("确认打开"));
    assertTrue(local.isEnabled() && local.isChecked());
    assertTrue(input.isEnabled());
    assertEquals("打开设置", input.getText().toString());
    assertEquals(1, fake.opens);
    assertTrue(work.isEmpty() && opened.isEmpty());
  }

  @Test public void focusLossDropsPendingLocalReplyAndRestoresDefault() throws Exception {
    mount(false);
    tap("使用 Mac 本地模型");
    localReply();
    send("打开设置");
    panel.onWindowFocusChanged(false);
    panel.onWindowFocusChanged(true);
    idle();
    assertTrue(local.isEnabled());
    assertFalse(local.isChecked());
    assertEquals(0, input.length());
    assertFalse(shows("确认打开"));
    assertTrue(work.isEmpty() && opened.isEmpty());
  }

  @Test public void reopeningPanelDropsDetachedLocalReply() throws Exception {
    mount(false);
    tap("使用 Mac 本地模型");
    localReply();
    send("打开设置");
    CommandPanel oldPanel = panel;
    EditText oldInput = input;
    Switch oldSwitch = local;
    TextView oldAction = texts.stream().filter(t -> "发送测试指令".contentEquals(t.getText()))
        .findFirst().get();

    // 在旧回复送达前替换整个面板。
    texts.clear();
    input = null;
    mount(false);
    assertFalse(oldPanel.isAttachedToWindow());
    assertEquals(0, oldInput.length());
    assertFalse(oldSwitch.isChecked());
    assertEquals("检查指令", oldAction.getText().toString());
    assertEquals(0, input.length());
    assertTrue(shows("回复由规则模拟"));
    assertFalse(shows("确认打开"));
    waitForTap();
    oldAction.performClick();
    assertTrue(work.isEmpty() && opened.isEmpty());
    assertEquals(1, fake.opens);
  }

  @Test public void clearingLocalSuggestionInvalidatesOldConfirmation() throws Exception {
    mount(false);
    tap("使用 Mac 本地模型");
    localReply();
    send("打开设置");
    idle();
    TextView confirm = texts.stream().filter(t -> t.isShown()
        && "确认打开".contentEquals(t.getText())).findFirst().get();
    waitForTap();
    panel.clearSession();
    assertTrue(local.isEnabled());
    assertFalse(local.isChecked());
    assertEquals(0, input.length());
    assertFalse(shows("确认打开"));
    confirm.performClick();
    assertTrue(work.isEmpty() && opened.isEmpty());
    assertEquals(1, fake.opens);
    tap("打开搜索");
    tap("检查指令");
    assertTrue(shows("发送测试指令"));
    assertFalse(shows("确认打开"));
  }

  @Test public void cancelDiscardsLateReplyAndAllowsFreshChoice() {
    mount(false);
    send("打开设置");
    tap("取消");
    tap("打开搜索");
    idle();
    assertEquals("打开搜索", input.getText().toString());
    assertFalse(shows("确认打开"));
    assertTrue(opened.isEmpty());
    assertEquals(1, fake.opens);
  }

  @Test public void unsupportedReplyCannotBecomeNavigation() {
    mount(false);
    fake.response = new String(fake.response, UTF_8).replace("SETTINGS", "NONE").getBytes(UTF_8);
    send("打开搜索和设置");
    idle();
    assertFalse(shows("确认打开"));
    assertTrue(opened.isEmpty());
    tap("打开设置");
    assertEquals("打开设置", input.getText().toString());
  }

  private void assertPromptVisible(String prefix) {
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    TextView prompt = texts.stream().filter(t -> t.isShown() && t.getText().toString().startsWith(prefix))
        .findFirst().get();
    Rect bounds = new Rect();
    prompt.getDrawingRect(bounds);
    panel.offsetDescendantRectToMyCoords(prompt, bounds);
    assertTrue("确认内容应有高度", bounds.height() > 0);
    assertTrue("确认开头应可见", bounds.top >= panel.getScrollY());
    assertTrue("确认末尾应可见", bounds.bottom <= panel.getScrollY() + panel.getHeight());
  }

  @Test @Config(qualifiers = "zh-rCN-w320dp-h480dp-mdpi")
  public void localReviewAndSuggestionFitShortScreen() throws Exception {
    checkShortScreen(true);
  }

  @Test @Config(qualifiers = "zh-rCN-w320dp-h480dp-mdpi")
  public void ruleReviewAndSuggestionFitShortScreen() throws Exception {
    checkShortScreen(false);
  }

  private void checkShortScreen(boolean useLocalModel) throws Exception {
    mount(false);
    ViewGroup.LayoutParams size = panel.getLayoutParams();
    size.width = 320;
    size.height = 240;
    panel.setLayoutParams(size);
    panel.setSmoothScrollingEnabled(false);
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    assertEquals(240, panel.getHeight());
    if (useLocalModel) {
      tap("使用 Mac 本地模型");
      localReply();
    }
    tap("打开设置");
    tap("检查指令");
    assertPromptVisible("发送前确认\n「打开设置」");
    assertTrue(work.isEmpty());
    tap("发送测试指令");
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    work.remove().run();
    assertPromptVisible((useLocalModel ? "Mac 本地模型" : "") + "建议打开「设置」");
    assertTrue(shows("确认打开"));
    assertTrue(opened.isEmpty());
  }

  @Test @Config(qualifiers = "zh-rCN-w320dp-h480dp-mdpi")
  public void expiredConfirmationRevealsReasonOnShortScreen() {
    mount(false);
    ViewGroup.LayoutParams size = panel.getLayoutParams();
    size.width = 320;
    size.height = 240;
    panel.setLayoutParams(size);
    panel.setSmoothScrollingEnabled(false);
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500));
    assertEquals(240, panel.getHeight());

    send("打开设置");
    // Drain review, wait and suggestion scrolls before the user returns to the top.
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
    assertTrue(shows("确认打开"));
    panel.setFocusableInTouchMode(true);
    panel.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
    assertTrue(panel.requestFocus());
    panel.scrollTo(0, 0);
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(58));
    assertTrue(panel.isFocused());
    assertEquals(0, panel.getScrollY());
    assertTrue(shows("确认打开"));

    // Let the timer expire with no tap or focus movement onto the action buttons.
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
    assertTrue(opened.isEmpty());
    assertTrue(shows("确认已过期"));
    assertEquals(240, panel.getHeight());
    TextView reason = texts.stream().filter(t -> t.getText().toString().contains("确认已过期"))
        .findFirst().get();
    Rect bounds = new Rect();
    reason.getDrawingRect(bounds);
    panel.offsetDescendantRectToMyCoords(reason, bounds);
    assertTrue("短屏初始位置应遮挡提示", bounds.bottom > panel.getHeight());
    assertTrue("过期提示上缘应在视口内", bounds.top >= panel.getScrollY());
    assertTrue("过期提示下缘应在视口内", bounds.bottom <= panel.getScrollY() + panel.getHeight());
  }

  @Test public void cancellingVisibleSuggestionRequiresNewReview() {
    mount(false);
    send("打开设置");
    idle();
    assertTrue(shows("确认打开"));
    tap("取消");
    assertEquals(0, input.length());
    tap("打开搜索");
    tap("检查指令");
    assertTrue(shows("发送测试指令"));
    assertFalse(shows("确认打开"));
    assertTrue(work.isEmpty() && opened.isEmpty());
    assertEquals(1, fake.opens);
  }
}
