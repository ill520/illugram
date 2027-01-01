// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.mobile;

import static org.junit.Assert.*;

import android.app.Activity;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ScrollView;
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

/** All data is fictional. The transport collects request objects and never opens TDLib. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w320dp-h590dp-night-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class TdAuthTest {
  private final List<JSONObject> requests = new ArrayList<>();
  private final List<Consumer<JSONObject>> replies = new ArrayList<>();
  private ActivityController<Activity> activity;
  private TdAuth auth;
  private int cancelled;

  @Before
  public void start() {
    activity = Robolectric.buildActivity(Activity.class).setup();
    auth =
        new TdAuth(
            activity.get(),
            true,
            (request, reply) -> {
              requests.add(request);
              replies.add(reply);
            },
            () -> cancelled++);
    activity.get().setContentView(auth.view());
  }

  @After
  public void close() {
    auth.dispose();
    activity.close();
  }

  private static JSONObject object(String type) throws Exception {
    return new JSONObject().put("@type", type);
  }

  private static JSONObject step(String state) throws Exception {
    return object("authorizationStateWait" + state);
  }

  private static JSONObject code(String via, int length, int timeout) throws Exception {
    JSONObject info =
        object("authenticationCodeInfo")
            .put("type", object("authenticationCodeType" + via).put("length", length))
            .put("phone_number", "never-echo-this-number");
    if (timeout >= 0)
      info.put("next_type", object("authenticationCodeTypeSms")).put("timeout", timeout);
    return step("Code").put("code_info", info);
  }

  private static JSONObject error(int status, String reason) throws Exception {
    return object("error").put("code", status).put("message", reason);
  }

  private static <T extends View> T find(View view, Class<T> type, String partial) {
    if (type.isInstance(view)
        && (partial == null
            || (view instanceof TextView
                && ((TextView) view).getText().toString().contains(partial))))
      return type.cast(view);
    if (view instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) view;
      for (int i = 0; i < g.getChildCount(); i++) {
        T child = find(g.getChildAt(i), type, partial);
        if (child != null) return child;
      }
    }
    return null;
  }

  private EditText edit() {
    EditText input = find(auth.view(), EditText.class, null);
    assertNotNull(input);
    return input;
  }

  private TextView label(String part) {
    TextView v = find(auth.view(), TextView.class, part);
    assertNotNull(part, v);
    return v;
  }

  private TextView control(String name) {
    TextView widget = button(auth.view(), name);
    assertNotNull(name, widget);
    return widget;
  }

  private static TextView button(View v, String name) {
    if (v instanceof TextView
        && name.equals(((TextView) v).getText().toString())
        && v.hasOnClickListeners()) return (TextView) v;
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        TextView t = button(g.getChildAt(i), name);
        if (t != null) return t;
      }
    }
    return null;
  }

  private void tap(String text) {
    TextView target = control(text);
    assertTrue(target.isEnabled());
    assertTrue(target.performClick());
  }

  private void expect(int i, String type) {
    assertEquals(i + 1, requests.size());
    assertEquals(type, requests.get(i).optString("@type"));
  }

  @Test
  public void numberNeedsExplicitTapAndNeverRequestsAutomaticCapture() throws Exception {
    assertTrue(auth.view() instanceof ScrollView);
    auth.state(step("PhoneNumber"));
    assertFalse(auth.view().isSaveEnabled());
    EditText field = edit();
    assertFalse(field.isSaveEnabled());
    assertFalse(field.isLongClickable());
    assertTrue((field.getImeOptions() & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0);
    assertEquals(
        View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, field.getImportantForAutofill());
    assertEquals(
        View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS,
        field.getImportantForContentCapture());
    field.setText("123");
    tap("获取验证码");
    assertTrue(requests.isEmpty());
    field.setText("+1 202 555 0156");
    field.onEditorAction(EditorInfo.IME_ACTION_DONE);
    assertTrue(requests.isEmpty());
    tap("获取验证码");
    expect(0, "setAuthenticationPhoneNumber");
    assertEquals("+12025550156", requests.get(0).getString("phone_number"));
    JSONObject settings = requests.get(0).getJSONObject("settings");
    assertEquals("phoneNumberAuthenticationSettings", settings.getString("@type"));
    for (String k :
        new String[] {
          "allow_flash_call",
          "allow_missed_call",
          "allow_sms_retriever_api",
          "is_current_phone_number",
          "has_unknown_phone_number"
        }) assertFalse(settings.getBoolean(k));
    assertTrue(settings.isNull("firebase_authentication_settings"));
    assertEquals(0, settings.getJSONArray("authentication_tokens").length());
    assertEquals(0, field.length());
    assertFalse(control("获取验证码").isEnabled());
    control("获取验证码").performClick();
    assertEquals(1, requests.size());
    replies.get(0).accept(object("ok"));
    auth.state(step("PhoneNumber"));
    assertFalse(control("获取验证码").isEnabled());
    auth.state(code("TelegramMessage", 5, -1));
    label("其他已登录设备");
    assertNull(find(auth.view(), TextView.class, "never-echo"));
    assertNull(find(auth.view(), TextView.class, "重新获取验证码"));
    assertEquals(1, requests.size());
  }

  @Test
  public void digitCodeLengthErrorsAndLeadingZeros() throws Exception {
    auth.state(code("Sms", 5, -1));
    edit().setText("123");
    tap("验证");
    assertTrue(requests.isEmpty());
    edit().setText("00421");
    tap("验证");
    expect(0, "checkAuthenticationCode");
    assertEquals("00421", requests.get(0).getString("code"));
    replies.get(0).accept(error(400, "PHONE_CODE_INVALID"));
    label("验证码不正确");
    assertEquals(0, edit().length());
    assertTrue(control("验证").isEnabled());
    replies.get(0).accept(object("ok"));
    assertTrue(control("验证").isEnabled());
  }

  @Test
  public void emailAddressAndNestedEmailCodeUseDifferentRequests() throws Exception {
    auth.state(step("EmailAddress"));
    edit().setText("invalid");
    tap("获取邮件验证码");
    assertTrue(requests.isEmpty());
    edit().setText("person@example.invalid");
    tap("获取邮件验证码");
    expect(0, "setAuthenticationEmailAddress");
    assertEquals("person@example.invalid", requests.get(0).getString("email_address"));
    auth.state(
        step("EmailCode")
            .put(
                "code_info",
                object("emailAddressAuthenticationCodeInfo")
                    .put("length", 5)
                    .put("email_address_pattern", "internal-mask")));
    assertNull(find(auth.view(), TextView.class, "internal-mask"));
    replies.get(0).accept(error(400, "EMAIL_INVALID"));
    assertNull(find(auth.view(), TextView.class, "邮箱不可用"));
    edit().setText("42");
    tap("验证");
    assertEquals(1, requests.size());
    edit().setText("A0207");
    tap("验证");
    expect(1, "checkAuthenticationEmailCode");
    JSONObject nested = requests.get(1).getJSONObject("code");
    assertEquals("emailAddressAuthenticationCode", nested.getString("@type"));
    assertEquals("A0207", nested.getString("code"));
  }

  @Test
  public void twoStepPasswordIsMaskedAndPreservedExactly() throws Exception {
    auth.state(step("Password").put("password_hint", "secret-hint"));
    assertNull(find(auth.view(), TextView.class, "secret-hint"));
    assertEquals(
        InputType.TYPE_TEXT_VARIATION_PASSWORD,
        edit().getInputType() & InputType.TYPE_MASK_VARIATION);
    edit().setText("  with spaces  ");
    tap("验证密码");
    expect(0, "checkAuthenticationPassword");
    assertEquals("  with spaces  ", requests.get(0).getString("password"));
    assertEquals(0, edit().length());
    replies.get(0).accept(error(400, "PASSWORD_HASH_INVALID"));
    label("密码不正确");
  }

  @Test
  public void smsPhrasesAndCallCodesKeepCorrectInputMode() throws Exception {
    auth.state(code("SmsPhrase", 0, -1));
    edit().setText("red leaf");
    tap("验证");
    assertEquals("red leaf", requests.get(0).getString("code"));
    auth.state(code("MissedCall", 4, -1));
    label("未接来电");
    assertEquals(InputType.TYPE_CLASS_NUMBER, edit().getInputType() & InputType.TYPE_MASK_CLASS);
    edit().setText("1234");
    tap("验证");
    expect(1, "checkAuthenticationCode");
  }

  @Test
  public void manualResendHonorsWaitAndNeverFiresFromTimer() throws Exception {
    auth.state(code("TelegramMessage", 4, 2));
    assertFalse(label("重新获取").isEnabled());
    label("重新获取").performClick();
    ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS);
    assertTrue(requests.isEmpty());
    tap("重新获取验证码");
    expect(0, "resendAuthenticationCode");
    assertEquals(
        "resendCodeReasonUserRequest", requests.get(0).getJSONObject("reason").getString("@type"));
    replies.get(0).accept(object("ok"));
    assertTrue(control("验证").isEnabled());
    assertFalse(label("重新获取").isEnabled());
    ShadowLooper.idleMainLooper(65, TimeUnit.SECONDS);
    assertEquals(1, requests.size());
  }

  @Test
  public void rateLimitAppliesToBothButtonsEvenWhenServerTextContainsPrivateData()
      throws Exception {
    auth.state(code("Sms", 4, 0));
    edit().setText("0001");
    tap("验证");
    replies.get(0).accept(error(429, "Too Many Requests: retry after 3 sensitive-value"));
    assertFalse(label("请等待").isEnabled());
    assertFalse(control("重新获取验证码").isEnabled());
    assertNull(find(auth.view(), TextView.class, "sensitive-value"));
    ShadowLooper.idleMainLooper(4, TimeUnit.SECONDS);
    assertTrue(control("验证").isEnabled());
    assertTrue(control("重新获取验证码").isEnabled());
    assertEquals(1, requests.size());
    edit().setText("0002");
    tap("验证");
    replies.get(1).accept(error(400, "FLOOD_WAIT_9"));
    assertFalse(label("请等待").isEnabled());
  }

  @Test
  public void unsupportedMethodsAndUnknownStatesStayPassive() throws Exception {
    for (String name :
        new String[] {
          "Registration",
          "PremiumPurchase",
          "OtherDeviceConfirmation",
          "Unexpected",
          "TdlibParameters",
          "Code"
        }) {
      auth.state(step(name).put("link", "secret-link"));
      assertNull(find(auth.view(), EditText.class, null));
      assertNull(find(auth.view(), TextView.class, "secret-link"));
    }
    for (String name : new String[] {"FlashCall", "FirebaseAndroid", "FirebaseIos", "Unknown"}) {
      auth.state(code(name, 4, 0));
      assertNull(find(auth.view(), EditText.class, null));
      assertNull(find(auth.view(), TextView.class, "重新获取"));
    }
    auth.state(null);
    label("无法继续登录");
    assertTrue(requests.isEmpty());
  }

  @Test
  public void cancelAndLateCallbacksCannotReuseOldControls() throws Exception {
    auth.state(step("Password"));
    EditText original = edit();
    original.setText("local input");
    TextView old = control("验证密码");
    auth.state(step("EmailAddress"));
    assertEquals(0, original.length());
    old.performClick();
    assertTrue(requests.isEmpty());
    edit().setText("user@example.invalid");
    tap("获取邮件验证码");
    TextView back = control("返回");
    back.performClick();
    back.performClick();
    assertEquals(1, cancelled);
    replies.get(0).accept(error(500, "sensitive-error"));
    auth.state(step("Password"));
    assertEquals(0, ((ScrollView) auth.view()).getChildCount());
    assertEquals(1, requests.size());
  }

  @Test
  public void untrustedTransportFailuresAreNotRendered() throws Exception {
    auth.dispose();
    auth =
        new TdAuth(
            activity.get(),
            false,
            (r, reply) -> {
              throw new IllegalStateException("private details");
            },
            () -> {});
    activity.get().setContentView(auth.view());
    auth.state(step("Password"));
    edit().setText("synthetic");
    tap("验证密码");
    assertNull(find(auth.view(), TextView.class, "private details"));
    assertTrue(control("验证密码").isEnabled());
    assertEquals(0, edit().length());
  }
}
