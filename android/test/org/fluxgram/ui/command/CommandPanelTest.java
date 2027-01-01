// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.os.Looper;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w320dp-h360dp-mdpi")
public final class CommandPanelTest {
  private static final String TOKEN = "synthetic-only-07", NAV = "请打开设置页";
  private CommandPanel panel;
  private ActivityController<Activity> controller;
  private EditText address, model, token, command;
  private boolean active = true;
  private int scheduled;

  @Before public void setup() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity a = controller.get();
    panel = new CommandPanel(a, false, new CommandPanel.Host() {
      public boolean active() { return active; }
      public String open(CommandRoute route) { throw new AssertionError("不得导航"); }
    }, task -> scheduled++, url -> { throw new AssertionError("不得联网"); });
    a.setContentView(panel);
    address = (EditText) item("https://服务域名/v1");
    model = (EditText) item("模型名称");
    token = (EditText) item("本次访问令牌");
    command = (EditText) item("例如，打开设置");
    address.setText("https://api.example.org/v1");
    model.setText("demo-model");
    token.setText(TOKEN);
    command.setText(NAV);
    assertEquals(TOKEN, token.getText().toString());
  }

  private View find(View v, String label) {
    if (v instanceof TextView) {
      TextView t = (TextView) v;
      CharSequence s = t instanceof EditText ? t.getHint() : t.getText();
      if (s != null && label.contentEquals(s)) return t;
    }
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        View hit = find(g.getChildAt(i), label);
        if (hit != null) return hit;
      }
    }
    return null;
  }
  private View item(String label) {
    View v = find(panel, label);
    assertNotNull(label, v);
    return v;
  }
  private void click(String label) {
    View v = item(label);
    assertTrue(label, v.isShown() && v.isEnabled() && v.performClick());
    shadowOf(Looper.getMainLooper()).idle();
  }
  private boolean offered(String label) {
    View v = find(panel, label);
    return v != null && v.isShown() && v.isEnabled();
  }
  @After public void offline() {
    if (controller != null) controller.close();
    assertEquals(0, scheduled);
  }

  @Test public void shortScreenAndSensitiveInputs() {
    panel.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY));
    panel.layout(0, 0, 320, 300);
    assertTrue(panel.canScrollVertically(1));
    assertTrue(token.getTransformationMethod() instanceof PasswordTransformationMethod);
    assertFalse(token.isSaveEnabled());
    assertFalse(command.isSaveEnabled());
    assertFalse(offered("发送给模型"));
    click("检查指令");
    assertTrue(offered("发送给模型"));
    assertFalse(offered("确认打开"));
  }
  @Test public void changingEndpointForgetsToken() {
    address.setText("https://other.example.org/v1");
    assertEquals(0, token.length());
  }
  @Test public void cancelClearsReview() { click("检查指令"); click("取消"); cleared(); }
  @Test public void leavingClearsReview() { click("检查指令"); panel.clearSession(); cleared(); }
  private void cleared() {
    assertEquals(0, token.length());
    assertEquals(0, command.length());
    assertFalse(offered("发送给模型"));
    assertFalse(offered("确认打开"));
  }
  @Test public void staleApprovalCannotScheduleWork() {
    click("检查指令");
    active = false;
    click("发送给模型");
  }
}
