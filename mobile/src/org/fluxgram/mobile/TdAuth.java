// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.mobile;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fluxgram.ui.Board;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Existing-account sign-in only. The activity owns FLAG_SECURE, transport and client lifetime. */
public final class TdAuth {
  public interface Send {
    void request(JSONObject request, Consumer<JSONObject> reply);
  }

  private static final int F = ViewGroup.LayoutParams.MATCH_PARENT;
  private static final int W = ViewGroup.LayoutParams.WRAP_CONTENT;
  private static final Pattern E164 = Pattern.compile("\\+[1-9][0-9]{3,14}");
  private static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[^\\s@]+");
  private static final Pattern WAIT =
      Pattern.compile(
          "(?:FLOOD_(?:PREMIUM_)?WAIT_|retry after\\s+)([0-9]{1,10})(?![0-9])",
          Pattern.CASE_INSENSITIVE);

  private enum Step {
    PHONE,
    DIGITS,
    WORDS,
    EMAIL,
    MAIL_CODE,
    PASSWORD,
    STOP
  }

  /**
   * Only UI instructions survive parsing. Never retain the phone number, hint, link or raw update.
   */
  private static final class Screen {
    final Step step;
    final String title, detail, hint, button;
    final int length, resendSeconds;

    Screen(
        Step step,
        String title,
        String detail,
        String hint,
        String button,
        int length,
        int resendSeconds) {
      this.step = step;
      this.title = title;
      this.detail = detail;
      this.hint = hint;
      this.button = button;
      this.length = length;
      this.resendSeconds = resendSeconds;
    }

    static Screen stop(String title, String text) {
      return new Screen(Step.STOP, title, text, "", "", 0, -1);
    }

    static Screen parse(JSONObject s) {
      if (s == null) return unsupported();
      JSONObject info = s.optJSONObject("code_info");
      switch (s.optString("@type")) {
        case "authorizationStateWaitPhoneNumber":
          return new Screen(
              Step.PHONE,
              "登录 Telegram",
              "仅支持已有账号。输入含国家或地区代码的完整手机号。点按下方按钮后才会向 Telegram 请求验证码。",
              "手机号，例如 +86…",
              "获取验证码",
              0,
              -1);
        case "authorizationStateWaitPassword":
          return new Screen(
              Step.PASSWORD, "两步验证", "请输入你为 Telegram 账号设置的两步验证密码。", "两步验证密码", "验证密码", 0, -1);
        case "authorizationStateWaitEmailAddress":
          return new Screen(
              Step.EMAIL,
              "登录邮箱",
              "Telegram 要求提供登录邮箱。继续后将向 Telegram 提交此地址，并向该邮箱发送验证码。",
              "电子邮箱",
              "获取邮件验证码",
              0,
              -1);
        case "authorizationStateWaitEmailCode":
          if (info == null) return unsupported();
          return code(
              Step.MAIL_CODE, "检查邮箱", "请输入 Telegram 发来的邮件验证码。请同时检查垃圾邮件。", info.optInt("length"), 0);
        case "authorizationStateWaitCode":
          return phoneCode(info);
        case "authorizationStateWaitOtherDeviceConfirmation":
          return stop("等待其他设备确认", "此步骤需要另一台已登录设备扫描二维码。本版不展示登录链接或二维码，可返回后使用手机号登录。");
        case "authorizationStateWaitRegistration":
          return stop("需要注册账号", "此号码需要注册。illugram 只支持登录已有账号，已停止操作。");
        case "authorizationStateWaitPremiumPurchase":
          return stop("Telegram 要求购买 Premium", "本版不处理购买。请在 Telegram 官方客户端查看账号要求。");
        case "authorizationStateWaitTdlibParameters":
          return stop("正在初始化", "正在等待客户端准备本地会话。");
        case "authorizationStateReady":
          return stop("已通过验证", "正在等待客户端打开会话。");
        case "authorizationStateClosing":
        case "authorizationStateLoggingOut":
        case "authorizationStateClosed":
          return stop("登录已结束", "会话正在退出或已关闭。");
        default:
          return unsupported();
      }
    }

    static Screen unsupported() {
      return stop("无法继续登录", "当前 Telegram 验证方式尚未支持，已停止操作。可返回并在官方客户端检查账号。");
    }

    static Screen code(Step kind, String title, String detail, int length, int retry) {
      if (length < 0 || length > 128) return unsupported();
      return new Screen(
          kind, title, detail, length > 0 ? length + " 位验证码" : "验证码", "验证", length, retry);
    }

    static Screen phoneCode(JSONObject info) {
      if (info == null) return unsupported();
      JSONObject via = info.optJSONObject("type");
      if (via == null) return unsupported();
      int delay = info.optJSONObject("next_type") == null ? -1 : info.optInt("timeout", -1);
      String text;
      switch (via.optString("@type")) {
        case "authenticationCodeTypeTelegramMessage":
          text = "请在其他已登录设备的 Telegram 消息中查看验证码。";
          break;
        case "authenticationCodeTypeSms":
          text = "请手动输入短信中的验证码。";
          break;
        case "authenticationCodeTypeCall":
          text = "请接听 Telegram 语音来电，输入听到的验证码。";
          break;
        case "authenticationCodeTypeMissedCall":
          text = "请输入未接来电号码末尾的数字。";
          break;
        case "authenticationCodeTypeFragment":
          text = "请在 Fragment 的账号页面查看验证码。";
          break;
        case "authenticationCodeTypeSmsWord":
        case "authenticationCodeTypeSmsPhrase":
          return new Screen(
              Step.WORDS, "检查短信", "请按原文输入短信中的验证单词或短语，保留单词之间的空格。", "单词或短语", "验证", 0, delay);
        case "authenticationCodeTypeFirebaseAndroid":
        case "authenticationCodeTypeFirebaseIos":
        case "authenticationCodeTypeFlashCall":
          return stop("需要官方验证方式", "本版不接入 Firebase，也不自动读取来电。请使用 Telegram 官方客户端完成验证。");
        default:
          return unsupported();
      }
      return code(Step.DIGITS, "输入验证码", text, via.optInt("length"), delay);
    }
  }

  private final Activity activity;
  private final Send transport;
  private final Runnable cancel;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ScrollView root;
  private final int primary, secondary, accent, danger, border, surface;

  private final Runnable tick = this::updateButtons;
  private Screen current;
  private EditText input;
  private TextView submit, resend, status;
  private boolean disposed, busy, resending;
  private long generation, nextResend, limitedUntil, lastResendLimit;

  public TdAuth(Activity activity, boolean dark, Send send, Runnable cancel) {
    this.activity = activity;

    this.transport = send;
    this.cancel = cancel;
    primary = dark ? 0xffeef5fb : 0xff16212c;
    secondary = dark ? 0xffaabaca : 0xff516577;
    accent = dark ? 0xff65bafa : 0xff096fb5;
    danger = dark ? 0xffffa19a : 0xffb12525;
    border = dark ? 0xff4a6275 : 0xffb9c9d6;
    surface = dark ? 0xff182431 : 0xffffffff;
    root = new ScrollView(activity);
    root.setBackgroundColor(surface);
    root.setFillViewport(true);
    root.setSaveFromParentEnabled(false);
    root.setSaveEnabled(false);
    if (android.os.Build.VERSION.SDK_INT >= 26)
      root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    if (android.os.Build.VERSION.SDK_INT >= 29)
      root.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
    show(Screen.stop("准备登录", "正在等待 Telegram 客户端。"));
  }

  public View view() {
    return root;
  }

  /** Accept a bare authorizationState object, never an update envelope. */
  public void state(JSONObject authorizationState) {
    Screen screen = Screen.parse(authorizationState);
    onMain(
        () -> {
          if (inactive()) return;
          // Repeated screens must not discard a pending check or resend callback.
          if (current != null
              && current.step != Step.STOP
              && screen.step == current.step
              && screen.detail.equals(current.detail)
              && screen.length == current.length) {
            if (screen.resendSeconds >= 0 && current.resendSeconds >= 0) {
              nextResend =
                  Math.max(
                      lastResendLimit,
                      SystemClock.elapsedRealtime() + screen.resendSeconds * 1000L);
              updateButtons();
            }
            if ((screen.resendSeconds >= 0) == (current.resendSeconds >= 0)) return;
          }
          show(screen);
        });
  }

  private boolean inactive() {
    return disposed || activity.isFinishing() || activity.isDestroyed();
  }

  public void dispose() {
    onMain(
        () -> {
          if (disposed) return;
          disposed = true;
          reset();
          current = null;
        });
  }

  private void onMain(Runnable action) {
    if (Looper.myLooper() == Looper.getMainLooper()) action.run();
    else main.post(action);
  }

  private void reset() {
    generation++;
    main.removeCallbacks(tick);
    if (input != null) {
      if (input.hasFocus()) {
        InputMethodManager ime =
            (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (ime != null) ime.hideSoftInputFromWindow(input.getWindowToken(), 0);
      }
      input.getText().clear();
      input.clearFocus();
      input = null;
    }
    root.removeAllViews();
    submit = resend = status = null;
    busy = resending = false;
  }

  private int dp(int size) {
    return Math.round(size * activity.getResources().getDisplayMetrics().density);
  }

  private GradientDrawable rounded(int fill, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(fill);
    d.setCornerRadius(dp(radius));
    return d;
  }

  private TextView label(String text, int size, int color, boolean bold) {
    TextView t = new TextView(activity);
    t.setText(text);
    t.setGravity(Gravity.CENTER);
    t.setTextColor(color);
    t.setTextSize(size);
    if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    return t;
  }

  private TextView action(String text, boolean filled) {
    TextView b = label(text, 16, filled ? surface : accent, true);
    b.setPadding(dp(10), dp(10), dp(10), dp(10));
    b.setMinHeight(dp(50));
    b.setFocusable(true);
    b.setBackground(
        new RippleDrawable(
            ColorStateList.valueOf(0x338dc9fc), rounded(filled ? accent : 0, 14), null));
    b.setAccessibilityDelegate(
        new View.AccessibilityDelegate() {
          @Override
          public void onInitializeAccessibilityNodeInfo(
              View v, android.view.accessibility.AccessibilityNodeInfo n) {
            super.onInitializeAccessibilityNodeInfo(v, n);
            n.setClassName("android.widget.Button");
          }
        });
    return b;
  }

  private void show(Screen screen) {
    reset();
    current = screen;

    LinearLayout body = new LinearLayout(activity);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setGravity(Gravity.CENTER);
    body.setPadding(dp(24), dp(24), dp(24), dp(18));
    body.setFocusableInTouchMode(true);
    int width = activity.getResources().getDisplayMetrics().widthPixels;
    root.addView(
        body,
        new FrameLayout.LayoutParams(width > dp(464) ? dp(464) : F, W, Gravity.CENTER_HORIZONTAL));
    View badge =
        new View(activity) {
          @Override
          protected void onDraw(Canvas canvas) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(surface);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(dp(3));
            canvas.drawRoundRect(dp(21), dp(13), dp(43), dp(51), dp(5), dp(5), p);
            canvas.drawLine(dp(30), dp(45), dp(34), dp(45), p);
          }
        };
    badge.setBackground(rounded(accent, 32));
    body.addView(badge, dp(64), dp(64));
    TextView title = label(screen.title, 24, primary, true);
    title.setPadding(0, dp(18), 0, dp(8));
    body.addView(title, F, W);
    TextView detail = label(screen.detail, 15, secondary, false);
    detail.setPadding(0, 0, 0, dp(18));
    body.addView(detail, F, W);
    if (screen.step != Step.STOP) {
      TextView caption = label(screen.hint, 14, secondary, true);
      caption.setGravity(Gravity.START);
      caption.setPadding(dp(3), 0, 0, dp(5));
      body.addView(caption, F, W);
      input = new EditText(activity);
      input.setId(View.generateViewId());
      caption.setLabelFor(input.getId());
      input.setSingleLine();
      input.setTextColor(primary);
      input.setTextSize(18);
      input.setMinHeight(dp(54));
      input.setPadding(dp(14), dp(9), dp(14), dp(9));
      GradientDrawable box = rounded(surface, 13);
      box.setStroke(Math.max(1, dp(1)), border);
      input.setBackground(box);
      int kind = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
      if (screen.step == Step.PHONE) kind = InputType.TYPE_CLASS_PHONE;
      if (screen.step == Step.DIGITS)
        kind = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD;
      if (screen.step == Step.EMAIL) kind |= InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;
      if (screen.step == Step.PASSWORD
          || screen.step == Step.MAIL_CODE
          || screen.step == Step.WORDS) kind |= InputType.TYPE_TEXT_VARIATION_PASSWORD;
      input.setInputType(kind);
      input.setImeOptions(EditorInfo.IME_ACTION_DONE);
      Board.privateInput(input);
      input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(1025)});
      input.setLongClickable(false);
      body.addView(input, F, W);
      status = label("", 14, secondary, false);
      status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
      status.setPadding(0, dp(7), 0, dp(7));
      body.addView(status, F, W);
      submit = action(screen.button, true);
      submit.setOnClickListener(
          v -> {
            if (v == submit) submit(false);
          });
      body.addView(submit, F, W);
      if (screen.resendSeconds >= 0) {
        nextResend =
            Math.max(lastResendLimit, SystemClock.elapsedRealtime() + screen.resendSeconds * 1000L);
        resend = action("重新获取验证码", false);
        resend.setOnClickListener(
            v -> {
              if (v == resend) submit(true);
            });
        body.addView(resend, F, W);
      }
    }
    TextView exit = action("返回", false);
    exit.setOnClickListener(
        v -> {
          if (disposed || v.getParent() != body || body.getParent() != root) return;
          dispose();
          cancel.run();
        });
    body.addView(exit, F, W);
    body.requestFocus();
    root.scrollTo(0, 0);
    updateButtons();
  }

  private void message(String text, boolean error) {
    status.setTextColor(error ? danger : secondary);
    status.setText(text);
  }

  private static long remaining(long end) {
    return Math.max(0, (end - SystemClock.elapsedRealtime() + 999) / 1000);
  }

  private void updateButtons() {
    main.removeCallbacks(tick);
    if (inactive() || submit == null) return;
    long blocked = remaining(limitedUntil);
    boolean allowed = !busy && blocked == 0;
    input.setEnabled(!busy);
    submit.setEnabled(allowed);
    submit.setAlpha(allowed ? 1f : 0.55f);
    submit.setText(blocked > 0 ? "请等待 " + blocked + " 秒" : current.button);
    long left = 0;
    if (resend != null) {
      left = remaining(nextResend);
      resend.setEnabled(allowed && left == 0);
      resend.setAlpha(resend.isEnabled() ? 1f : 0.6f);
      resend.setText(left > 0 ? "重新获取（" + left + " 秒）" : "重新获取验证码");
    }
    if (!busy && (blocked > 0 || left > 0)) main.postDelayed(tick, 1000);
  }

  private static JSONObject obj(String type) throws JSONException {
    return new JSONObject().put("@type", type);
  }

  private void submit(boolean retry) {
    if (inactive() || busy || submit == null || !submit.isEnabled() || remaining(limitedUntil) > 0)
      return;
    if (retry && (resend == null || !resend.isEnabled() || remaining(nextResend) > 0)) return;
    try {
      JSONObject request;
      if (retry) {
        request = obj("resendAuthenticationCode").put("reason", obj("resendCodeReasonUserRequest"));
      } else {
        String value = input.getText().toString();
        if (value.length() > 1024) {
          message("输入内容过长，请检查。", true);
          return;
        }
        if (current.step != Step.PASSWORD) value = value.trim();
        if (value.isEmpty()) {
          message("请先填写上方内容。", true);
          return;
        }
        switch (current.step) {
          case PHONE:
            value = value.replaceAll("[()\\s-]", "");
            if (!E164.matcher(value).matches()) {
              message("请以 + 开头，包含国家或地区代码和手机号码。", true);
              return;
            }
            JSONObject settings =
                obj("phoneNumberAuthenticationSettings")
                    .put("allow_flash_call", false)
                    .put("allow_missed_call", false)
                    .put("is_current_phone_number", false)
                    .put("has_unknown_phone_number", false)
                    .put("allow_sms_retriever_api", false)
                    .put("firebase_authentication_settings", JSONObject.NULL)
                    .put("authentication_tokens", new JSONArray());
            request =
                obj("setAuthenticationPhoneNumber")
                    .put("phone_number", value)
                    .put("settings", settings);
            break;
          case EMAIL:
            if (value.length() > 254 || !EMAIL.matcher(value).matches()) {
              message("请检查邮箱地址。", true);
              return;
            }
            request = obj("setAuthenticationEmailAddress").put("email_address", value);
            break;
          case DIGITS:
          case WORDS:
          case MAIL_CODE:
            if ((current.length > 0 && value.length() != current.length)
                || (current.step == Step.DIGITS && !value.matches("[0-9]+"))) {
              message("请检查验证码的格式和长度。", true);
              return;
            }
            request =
                current.step == Step.MAIL_CODE
                    ? obj("checkAuthenticationEmailCode")
                        .put("code", obj("emailAddressAuthenticationCode").put("code", value))
                    : obj("checkAuthenticationCode").put("code", value);
            break;
          case PASSWORD:
            request = obj("checkAuthenticationPassword").put("password", value);
            break;
          default:
            return;
        }
      }
      busy = true;
      resending = retry;
      if (retry) {
        // The local cooldown also applies if the request fails without a state update.
        lastResendLimit = SystemClock.elapsedRealtime() + 60000;
        nextResend = Math.max(nextResend, lastResendLimit);
      }
      long id = ++generation;
      input.getText().clear();
      message(retry ? "正在请求新验证码…" : "正在等待 Telegram 确认…", false);
      updateButtons();
      try {
        transport.request(
            request,
            reply -> {
              Result result = Result.parse(reply);
              onMain(() -> finish(id, result));
            });
      } catch (RuntimeException unavailable) {
        finish(id, Result.failure("未能提交请求，请检查连接后重试。"));
      }
    } catch (JSONException malformed) {
      message("未能准备登录请求，请返回后重试。", true);
    }
  }

  /** Keep untrusted server text and transport exceptions out of the UI and logs. */
  private static final class Result {
    final String error;
    final long seconds;

    Result(String error, long seconds) {
      this.error = error;
      this.seconds = seconds;
    }

    static Result failure(String text) {
      return new Result(text, 0);
    }

    static Result parse(JSONObject reply) {
      if (reply == null) return failure("未收到有效响应，请检查连接。");
      String type = reply.optString("@type");
      if ("ok".equals(type)) return new Result(null, 0);
      if (!"error".equals(type)) return failure("登录响应异常，请返回后重试。");
      String error = reply.optString("message");
      Matcher wait = WAIT.matcher(error);
      if (wait.find()) {
        return new Result("Telegram 暂时限制了请求，请稍后再试。", Math.max(1, Long.parseLong(wait.group(1))));
      }
      if (reply.optInt("code") == 429
          || (error.contains("FLOOD") && !"API_ID_PUBLISHED_FLOOD".equals(error))
          || error.contains("TOO_MANY")) {
        return new Result("请求过多。先等待一分钟，实际限制时间以 Telegram 为准。", 60);
      }
      switch (error) {
        case "PHONE_NUMBER_INVALID":
          return failure("手机号无效，请检查国家或地区代码。");
        case "PHONE_NUMBER_BANNED":
          return failure("此号码已被 Telegram 限制，请在官方客户端核实。");
        case "PHONE_NUMBER_UNOCCUPIED":
          return failure("该号码尚未注册，请使用已有账号。");
        case "EMAIL_INVALID":
        case "EMAIL_NOT_ALLOWED":
          return failure("该邮箱不可用，请核对地址。");
        case "PASSWORD_HASH_INVALID":
          return failure("两步验证密码不正确，请重新输入。");
        case "PHONE_CODE_INVALID":
        case "PHONE_CODE_EMPTY":
        case "EMAIL_CODE_INVALID":
        case "CODE_INVALID":
          return failure("验证码不正确，请重新输入。");
        case "PHONE_CODE_EXPIRED":
        case "EMAIL_CODE_EXPIRED":
        case "CODE_EXPIRED":
          return failure("验证码已过期，请重新获取或返回后再试。");
        case "API_ID_INVALID":
        case "API_ID_PUBLISHED_FLOOD":
          return failure("应用身份配置不可用，请检查本机配置。");
        default:
          return failure(reply.optInt("code") >= 500 ? "服务暂时不可用，请稍后再试。" : "本次验证未成功，请核对输入或返回后重试。");
      }
    }
  }

  private void finish(long id, Result result) {
    if (inactive() || id != generation || !busy) return;
    generation++; // A transport completion is accepted at most once.
    boolean retry = resending;
    resending = false;
    if (result.error != null) {
      busy = false;
      if (result.seconds > 0) limitedUntil = SystemClock.elapsedRealtime() + result.seconds * 1000L;
      message(result.error, true);
    } else if (retry) {
      busy = false;
      message("已请求新验证码，请查看最新消息。", false);
    } else {
      // OK acknowledges this request. Only an authorizationState transition advances the flow.
      message("已提交，正在等待下一步验证…", false);
    }
    updateButtons();
  }
}
