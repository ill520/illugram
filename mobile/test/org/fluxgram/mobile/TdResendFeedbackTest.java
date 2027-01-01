// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.mobile;

import static org.junit.Assert.*;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;

/** Synthetic screen events only. No input values, transport or TDLib client. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w320dp-h590dp-night-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class TdResendFeedbackTest {
  private final List<Consumer<JSONObject>> replies = new ArrayList<>();
  private ActivityController<Activity> activity;
  private TdAuth auth;

  @Before
  public void start() throws Exception {
    activity = Robolectric.buildActivity(Activity.class).setup();
    auth = new TdAuth(activity.get(), true, (request, reply) -> replies.add(reply), () -> {});
    activity.get().setContentView(auth.view());
    auth.state(waiting(0));
    assertTrue(label("重新获取验证码").performClick());
    assertEquals(1, replies.size());
  }

  @After
  public void close() {
    auth.dispose();
    activity.close();
  }

  private static JSONObject object(String type) throws Exception {
    return new JSONObject().put("@type", type);
  }

  private static JSONObject waiting(int seconds) throws Exception {
    JSONObject info =
        object("authenticationCodeInfo")
            .put("type", object("authenticationCodeTypeTelegramMessage").put("length", 4))
            .put("next_type", object("authenticationCodeTypeSms"))
            .put("timeout", seconds);
    return object("authorizationStateWaitCode").put("code_info", info);
  }

  private static TextView find(View view, String prefix) {
    if (view instanceof TextView && ((TextView) view).getText().toString().startsWith(prefix))
      return (TextView) view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        TextView match = find(group.getChildAt(i), prefix);
        if (match != null) return match;
      }
    }
    return null;
  }

  private TextView label(String prefix) {
    TextView view = find(auth.view(), prefix);
    assertNotNull(prefix, view);
    return view;
  }

  @Test
  public void repeatedScreenKeepsPendingFeedbackAndAcceptsErrorOnce() throws Exception {
    auth.state(waiting(0));
    label("正在请求新验证码");
    assertFalse(label("验证").isEnabled());
    assertFalse(label("重新获取").isEnabled());
    replies.get(0).accept(object("error").put("code", 500));
    replies.get(0).accept(object("ok"));
    label("服务暂时不可用");
    assertTrue(label("验证").isEnabled());
    assertFalse(label("重新获取").isEnabled());
    assertEquals(1, replies.size());
  }

  @Test
  public void failedResendWithoutStateUpdateKeepsLocalCooldown() throws Exception {
    replies.get(0).accept(object("error").put("code", 500));
    label("服务暂时不可用");
    assertTrue(label("验证").isEnabled());
    assertFalse(label("重新获取").isEnabled());
    label("重新获取").performClick();
    ShadowLooper.idleMainLooper(59, TimeUnit.SECONDS);
    assertFalse(label("重新获取").isEnabled());
    ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS);
    assertTrue(label("重新获取").isEnabled());
    assertEquals(1, replies.size());
  }

  @Test
  public void failedResendHonorsLongerServerWait() throws Exception {
    replies.get(0).accept(object("error").put("code", 429).put("message", "retry after 120"));
    ShadowLooper.idleMainLooper(65, TimeUnit.SECONDS);
    assertFalse(label("请等待").isEnabled());
    assertFalse(label("重新获取").isEnabled());
    ShadowLooper.idleMainLooper(56, TimeUnit.SECONDS);
    assertTrue(label("验证").isEnabled());
    assertTrue(label("重新获取").isEnabled());
    assertEquals(1, replies.size());
  }

  @Test
  public void acknowledgementPreservesUpdatedCountdown() throws Exception {
    auth.state(waiting(120));
    replies.get(0).accept(object("ok"));
    label("已请求新验证码");
    ShadowLooper.idleMainLooper(65, TimeUnit.SECONDS);
    assertFalse(label("重新获取").isEnabled());
    assertEquals(1, replies.size());
  }

  @Test
  public void changedScreenStillRejectsLateError() throws Exception {
    auth.state(object("authorizationStateWaitPassword"));
    replies.get(0).accept(object("error").put("code", 500));
    label("两步验证");
    assertNull(find(auth.view(), "服务暂时不可用"));
    assertEquals(1, replies.size());
  }
}
