// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import org.fluxgram.ui.UiText;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** No model output is rendered or executed. A second, local decision opens a fixed destination. */
public final class CommandPanel extends ScrollView {
  public interface Host {
    boolean active();
    String open(CommandRoute route);
  }

  private enum Phase { EDIT, REVIEW, WAIT, CONFIRM }
  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  // Blocked tasks keep their slots until the connection actually finishes.
  private static final Executor WORKERS = new ThreadPoolExecutor(0, 2, 20, TimeUnit.SECONDS,
      new SynchronousQueue<>(), job -> new Thread(job, "illgram-command"));
  private static final int MATCH = -1, WRAP = -2;
  private final Host host;
  private final Executor executor;
  private final CommandTransport.Open open;
  private final boolean isolated;
  private final Switch localSwitch;
  private final TextView modeNote;
  private boolean localModel;
  private final HorizontalScrollView examples;
  private final boolean dark;
  private final int ink, muted, accent;
  private final LinearLayout body;
  private final EditText endpoint, model, token, command;
  private final TextView status;
  private final Button primary, edit, cancel;
  private final Runnable expiry = this::expire;
  private Phase phase = Phase.EDIT;
  private long deadline;
  private long readyAt;
  private CommandTransport running;
  private CommandRoute suggestion;

  public static boolean isolatedAvailable(Context context) {
    return IsolatedEndpoint.available(context);
  }

  public CommandPanel(Context context, boolean dark, Host host) {
    this(context, dark, host, WORKERS, new IsolatedEndpoint(context.getAssets()), true);
  }

  CommandPanel(Context context, boolean dark, Host host, Executor executor, CommandTransport.Open open) {
    this(context, dark, host, executor, open, false);
  }

  CommandPanel(Context context, boolean dark, Host host, Executor executor, CommandTransport.Open open, boolean isolated) {
    super(context);
    this.isolated = isolated;
    this.host = host;
    this.executor = executor;
    this.open = open;
    this.dark = dark;
    ink = dark ? 0xfff4f7fa : 0xff162638;
    muted = dark ? 0xffb1c1d1 : 0xff53677b;
    accent = dark ? 0xff84c7ff : 0xff12639e;
    setBackgroundColor(dark ? 0xff131e28 : 0xfff0f3f6);
    setFillViewport(true);
    setSaveEnabled(false);
    setSaveFromParentEnabled(false);
    if (Build.VERSION.SDK_INT >= 26) setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    body = new LinearLayout(context);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(dp(16), dp(16), dp(16), dp(40));
    addView(body, MATCH, WRAP);

    LinearLayout connection = card();
    if (isolated) {
      endpoint = model = token = null;
      label(connection, UiText.pick("隔离测试", "Isolated test"), 17, accent, true);
      localSwitch = new Switch(context);
      localSwitch.setText(UiText.pick("使用 Mac 本地模型", "Use local model on Mac"));
      localSwitch.setTextSize(16);
      localSwitch.setTextColor(ink);
      localSwitch.setSingleLine(false);
      localSwitch.setSwitchPadding(dp(12));
      localSwitch.setMinHeight(dp(48));
      localSwitch.setSaveEnabled(false);
      localSwitch.setSaveFromParentEnabled(false);
      localSwitch.setFilterTouchesWhenObscured(true);
      localSwitch.setChecked(false);
      connection.addView(localSwitch, MATCH, WRAP);
      modeNote = label(connection, "", 14, muted, false);
      localSwitch.setOnCheckedChangeListener((button, checked) -> {
        if (checked == localModel) return;
        if (phase != Phase.EDIT) { button.setChecked(localModel); return; }
        if (!host.active()) { invalidateAccess(); return; }
        localModel = checked;
        reset("");
      });
    } else {
      localSwitch = null;
      modeNote = null;
      label(connection, UiText.pick("模型连接", "Model connection"), 17, accent, true);
      endpoint = field(connection, UiText.pick("接口地址", "Service URL"), UiText.pick("https://服务域名/v1", "https://example.com/v1"), InputType.TYPE_TEXT_VARIATION_URI);
      model = field(connection, UiText.pick("模型", "Model"), UiText.pick("模型名称", "Model name"), InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
      token = field(connection, UiText.pick("访问令牌", "Access token"), UiText.pick("本次访问令牌", "Token for this session"), InputType.TYPE_TEXT_VARIATION_PASSWORD);
      label(connection, UiText.pick("使用兼容对话补全的 HTTPS 服务和短期令牌。只在本页使用，切换应用或离开即清除。", "Use an HTTPS chat completions service and a temporary token. It’s cleared when you switch apps or leave this page."), 14, muted, false);
    }

    LinearLayout action = card();
    label(action, UiText.pick("想打开哪个页面？", "Which page do you want to open?"), 17, accent, true);
    command = field(action, UiText.pick("导航指令", "Navigation command"), UiText.pick("例如，打开设置", "For example, open Settings"), InputType.TYPE_TEXT_VARIATION_NORMAL);
    command.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    if (isolated) {
      label(action, UiText.pick("仅限示例指令，左右滑动可查看更多。", "Examples only. Swipe for more."), 14, muted, false);
      examples = new HorizontalScrollView(context);
      LinearLayout samples = new LinearLayout(context);
      samples.setOrientation(LinearLayout.HORIZONTAL);
      for (String example : IsolatedEndpoint.examples()) {
        Button choice = button(samples, false);
        choice.setText(UiText.exampleLabel(example));
        choice.setSingleLine();
        choice.setLayoutParams(new LinearLayout.LayoutParams(WRAP, WRAP));
        choice.setOnClickListener(v -> {
          if (phase == Phase.EDIT && host.active()) {
            command.setText(UiText.exampleLabel(example));
            command.setSelection(command.length());
          }
        });
      }
      examples.addView(samples, WRAP, WRAP);
      action.addView(examples, MATCH, WRAP);
    } else {
      examples = null;
      label(action, UiText.pick("可以打开搜索、设置、建群、建频道和账号选择等页面。不会代你发送消息或切换账号。", "Open search, settings, group or channel creation, or account selection. You send messages and switch accounts yourself."), 14, muted, false);
    }
    status = label(action, "", 15, ink, false);
    status.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    primary = button(action, true);
    edit = button(action, false);
    edit.setText(UiText.pick("返回修改", "Go back and edit"));
    edit.setOnClickListener(v -> { if (phase == Phase.REVIEW) reset(""); });
    cancel = button(action, false);
    cancel.setText(UiText.pick("取消", "Cancel"));
    primary.setOnClickListener(v -> advance());
    cancel.setOnClickListener(v -> {
      reset("");
      if (token != null) token.setText("");
      command.setText("");
      status.setText(UiText.pick("已取消。", "Canceled."));
    });
    for (EditText field : fields()) field.addTextChangedListener(new TextWatcher() {
      public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
      public void onTextChanged(CharSequence s, int start, int before, int count) {}
      public void afterTextChanged(Editable text) {
        if (phase != Phase.EDIT) reset("");
        else status.setText("");
        if (field == endpoint && token.length() != 0) {
          token.setText("");
          status.setText(UiText.pick("接口地址已改变，请重新填写令牌。", "Service URL changed. Enter the token again."));
        }
      }
    });
    reset("");
  }

  private int dp(int n) { return Math.round(getResources().getDisplayMetrics().density * n); }

  private GradientDrawable fill(int color) {
    GradientDrawable shape = new GradientDrawable();
    shape.setCornerRadius(dp(13));
    shape.setColor(color);
    return shape;
  }

  private LinearLayout card() {
    LinearLayout box = new LinearLayout(getContext());
    box.setOrientation(LinearLayout.VERTICAL);
    box.setBackground(fill(dark ? 0xff1e2c3a : Color.WHITE));
    box.setPadding(dp(16), dp(12), dp(16), dp(16));
    LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(MATCH, WRAP);
    size.bottomMargin = dp(14);
    body.addView(box, size);
    return box;
  }

  private TextView label(LinearLayout box, String value, int size, int color, boolean bold) {
    TextView label = new TextView(getContext());
    label.setText(value);
    label.setTextSize(size);
    label.setTextColor(color);
    label.setPadding(0, dp(6), 0, dp(4));
    if (bold) label.setTypeface(Typeface.DEFAULT_BOLD);
    box.addView(label, MATCH, WRAP);
    return label;
  }

  private EditText field(LinearLayout box, String name, String hint, int type) {
    TextView label = label(box, name, 14, muted, false);
    EditText edit = new EditText(getContext());
    edit.setId(View.generateViewId());
    label.setLabelFor(edit.getId());
    edit.setHint(hint);
    edit.setMinHeight(dp(48));
    edit.setSingleLine(true);
    edit.setTextSize(16);
    edit.setTextColor(ink);
    edit.setHintTextColor(muted);
    edit.setInputType(InputType.TYPE_CLASS_TEXT | type | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    edit.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    edit.setSaveEnabled(false);
    edit.setSaveFromParentEnabled(false);
    edit.setFilterTouchesWhenObscured(true);
    box.addView(edit, MATCH, WRAP);
    return edit;
  }

  private Button button(LinearLayout box, boolean filled) {
    Button button = new Button(getContext(), null, android.R.attr.borderlessButtonStyle);
    button.setMinHeight(dp(48));
    button.setAllCaps(false);
    button.setGravity(Gravity.CENTER);
    button.setTextSize(16);
    button.setTypeface(Typeface.DEFAULT_BOLD);
    button.setFilterTouchesWhenObscured(true);
    if (filled) button.setBackground(new android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x40ffffff), fill(0xff146da8), null));
    button.setTextColor(filled ? Color.WHITE : accent);
    LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(MATCH, WRAP);
    size.topMargin = dp(8);
    box.addView(button, size);
    return button;
  }

  private EditText[] fields() {
    return isolated ? new EditText[]{command} : new EditText[]{endpoint, model, token, command};
  }
  private String value(EditText field) { return field.getText().toString(); }

  private void advance() {
    if (!host.active()) { invalidateAccess(); return; }
    if (phase != Phase.EDIT && SystemClock.elapsedRealtime() >= deadline) { expire(); return; }
    if (phase == Phase.WAIT || SystemClock.elapsedRealtime() < readyAt) return;
    if (phase == Phase.CONFIRM) {
      CommandRoute route = suggestion;
      clearSession();
      if (route == null || !host.active()) { invalidateAccess(); return; }
      String reason = host.open(route);
      if (reason != null) reset(reason);
      return;
    }
    final String url, modelName, authorization, instruction;
    try {
      url = isolated ? IsolatedEndpoint.LOGICAL : CommandInput.endpoint(value(endpoint));
      modelName = isolated ? (localModel ? IsolatedEndpoint.LOCAL_MODEL : IsolatedEndpoint.MODEL) : value(model);
      authorization = isolated ? UUID.randomUUID().toString() : value(token);
      instruction = isolated ? IsolatedEndpoint.sample(UiText.exampleSource(value(command), IsolatedEndpoint.examples())) : value(command);
      CommandInput.check(modelName, authorization, instruction);
    } catch (IllegalArgumentException error) {
      reset(error.getMessage());
      return;
    }
    if (phase == Phase.EDIT) {
      InputMethodManager ime = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
      if (ime != null) ime.hideSoftInputFromWindow(getWindowToken(), 0);
      display(Phase.REVIEW, localModel
          ? UiText.pick("发送前确认\n「", "Confirm before sending\n“") + UiText.exampleLabel(instruction) + UiText.pick("」\nMac 本地模型 Qwen3-0.6B 只接收固定示例和导航清单，不含账号、聊天或通讯录。打开页面前还需你确认。", "”\nThe local Qwen3-0.6B model on your Mac receives only fixed examples and a list of pages. No accounts, chats or contacts. You’ll confirm before opening a page.")
          : isolated
          ? UiText.pick("发送前确认\n「", "Confirm before sending\n“") + UiText.exampleLabel(instruction) + UiText.pick("」\n测试电脑只会收到示例和固定的导航请求，不含账号、聊天或通讯录。", "”\nThe test computer receives only examples and fixed navigation requests. No accounts, chats or contacts.")
          : UiText.pick("发送前确认\n", "Confirm before sending\n") + url + UiText.pick("\n模型　", "\nModel: ") + modelName
          + UiText.pick("\n指令　", "\nCommand: ") + instruction + UiText.pick("\n\n服务将收到本次指令、页面清单与认证令牌，可能按量计费。不会附带账号、聊天或通讯录。", "\n\nThe service receives your command, the page list and the token. Usage charges may apply. No accounts, chats or contacts are included."), 60000);
    } else {
      running = new CommandTransport(open);
      display(Phase.WAIT, localModel ? UiText.pick("正在等待 Mac 本地模型离线识别…", "Waiting for the offline model on your Mac…")
          : isolated ? UiText.pick("正在等待测试服务回复…", "Waiting for the test service…") : UiText.pick("正在等待模型建议…", "Waiting for a suggestion…"), 25000);
      try {
        executor.execute(new Call(this, running, url, modelName, authorization, instruction));
      } catch (RejectedExecutionException busy) {
        reset(UiText.pick("先前的请求还在结束，请稍后再试。", "The previous request is still closing. Try again shortly."));
      }
    }
  }

  private static final class Call implements Runnable {
    final WeakReference<CommandPanel> client;
    final CommandTransport job;
    final String url, model, token, instruction;
    Call(CommandPanel view, CommandTransport job, String url, String model, String token, String instruction) {
      this.client = new WeakReference<>(view);
      this.job = job;
      this.url = url;
      this.model = model;
      this.token = token;
      this.instruction = instruction;
    }
    public void run() {
      try {
        deliver(job.run(url, model, token, instruction), null);
      } catch (CommandTransport.Failure failure) {
        deliver(null, failure.getMessage());
      } catch (IOException | RuntimeException invalid) {
        deliver(null, UiText.pick("请求未完成，请检查服务配置。", "Request incomplete. Check service settings."));
      }
    }
    private void deliver(CommandRoute route, String error) {
      WeakReference<CommandPanel> recipient = client;
      CommandTransport request = job;
      MAIN.post(() -> {
        CommandPanel view = recipient.get();
        if (view != null) view.received(request, route, error);
      });
    }
  }

  private void received(CommandTransport job, CommandRoute route, String error) {
    if (phase != Phase.WAIT || running != job) return;
    running = null;
    if (!host.active()) { invalidateAccess(); return; }
    if (SystemClock.elapsedRealtime() >= deadline) { expire(); return; }
    if (route == null) { reset(localModel ? UiText.pick("Mac 本地模型未给出建议。\n", "No suggestion from the local Mac model.\n") + error : error); return; }
    suggestion = route;
    display(Phase.CONFIRM, (localModel ? UiText.pick("Mac 本地模型", "Local Mac model") : "")
        + UiText.pick("建议打开「", "Suggested page: “") + UiText.exampleLabel(route.title) + UiText.pick("」\n只打开页面，后续由你操作。", "”\nOnly the page will open. You control what happens next."), 60000);
  }

  private void display(Phase next, String message, long lifetime) {
    MAIN.removeCallbacks(expiry);
    phase = next;
    deadline = SystemClock.elapsedRealtime() + lifetime;
    readyAt = SystemClock.elapsedRealtime() + (next == Phase.REVIEW || next == Phase.CONFIRM ? 450 : 0);
    if (next != Phase.EDIT) MAIN.postDelayed(expiry, lifetime);
    for (EditText field : fields()) field.setEnabled(next == Phase.EDIT);
    if (localSwitch != null) {
      localSwitch.setEnabled(next == Phase.EDIT);
      modeNote.setText(localModel
          ? UiText.pick("通过数据线只传固定示例和导航清单。Qwen3-0.6B 在电脑上离线识别，无需付费，失败时不会改用规则查表。", "Only fixed examples and the page list go over the cable. Qwen3-0.6B runs offline for free. There’s no rule-based fallback.")
          : UiText.pick("通过数据线连接这台电脑的测试服务。回复由规则模拟，不连接外部模型，无需密钥。", "Connect to the test service on this computer by cable. Replies are simulated by rules. No external model or key required."));
    }
    if (examples != null) examples.setVisibility(next == Phase.EDIT ? VISIBLE : GONE);
    status.setText(message);
    primary.setText(next == Phase.EDIT ? UiText.pick("检查指令", "Check command") : next == Phase.CONFIRM ? UiText.pick("确认打开", "Confirm and open")
        : isolated ? UiText.pick("发送测试指令", "Send test command") : UiText.pick("发送给模型", "Send to model"));
    primary.setVisibility(next == Phase.WAIT ? GONE : VISIBLE);
    edit.setVisibility(next == Phase.REVIEW ? VISIBLE : GONE);
    cancel.setVisibility(next == Phase.EDIT ? GONE : VISIBLE);
    if (next != Phase.EDIT || (message != null && !message.isEmpty())) reveal();
  }

  private void reveal() {
    post(() -> {
      if (phase == Phase.REVIEW || phase == Phase.CONFIRM) {
        // 短屏先展示确认内容，避免直接滚到底部只看见按钮。
        Rect bounds = new Rect();
        status.getDrawingRect(bounds);
        offsetDescendantRectToMyCoords(status, bounds);
        scrollTo(0, bounds.top);
      } else {
        fullScroll(FOCUS_DOWN);
      }
    });
  }

  private void reset(String reason) {
    if (running != null) running.cancel();
    running = null;
    suggestion = null;
    display(Phase.EDIT, reason, 0);
  }

  private void expire() {
    reset(phase == Phase.WAIT ? (localModel ? UiText.pick("Mac 本地模型", "Local Mac model") : "") + UiText.pick("请求已超时，没有自动重试。", "Request timed out. No automatic retry.")
        : UiText.pick("确认已过期，请重新检查指令。", "Confirmation expired. Check the command again."));
  }

  private void invalidateAccess() {
    clearSession();
    status.setText(UiText.pick("页面、账号或权限已改变，请重新打开 AI 控制台。", "Page, account or permissions changed. Reopen the AI console."));
  }

  public void clearSession() {
    localModel = false;
    if (localSwitch != null) localSwitch.setChecked(false);
    reset("");
    for (EditText field : fields()) field.setText("");
  }

  @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
    super.onWindowFocusChanged(hasWindowFocus);
    if (!hasWindowFocus) clearSession();
  }

  @Override protected void onDetachedFromWindow() {
    clearSession();
    super.onDetachedFromWindow();
  }
}
