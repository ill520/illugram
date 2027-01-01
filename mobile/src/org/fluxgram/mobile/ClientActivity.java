// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.mobile;

import static org.fluxgram.mobile.Wire.*;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.*;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.Consumer;
import org.drinkless.tdlib.JsonClient;
import org.fluxgram.core.Desk;
import org.fluxgram.ui.*;
import org.json.*;

/**
 * A deliberately limited integration proof. No Telegram connection is created at launch. There is
 * no message submission endpoint. Reading a visible message uses TDLib's normal read receipt.
 */
public final class ClientActivity extends Activity implements Board.Host, Reader.Sink {
  private boolean dark, started, ready, queued, resumed;
  private int bg, ink, blue, sub, wash;
  private boolean loggingOut, logoutAccepted;
  private boolean showingUnknownExit;
  private static final String EXIT_NOTICE = "illgram.exitUnconfirmed";
  private static final String UNKNOWN_EXIT = "无法确认退出，请在 Telegram 的设备列表中核对会话";
  private final Runnable logoutTimeout =
      () -> {
        if (loggingOut) problem(UNKNOWN_EXIT);
      };
  private final Handler ui = new Handler(Looper.getMainLooper());
  private TdBus.Channel channel;
  private TdAuth auth;
  private Reader reader;
  private Desk desk;
  private Board board;
  private Conversation thread;
  private long owner, epoch;
  private JSONObject parameters;
  private String state = "", status = "";
  private AlertDialog confirm;
  private int step;
  private static final int W = -2, F = -1;
  private static final int API_ID_DIGITS = 10;
  private final Runnable reload =
      () -> {
        queued = false;
        if (reader != null && resumed) reader.load(false);
      };

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    dark =
        (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
    bg = dark ? 0xff182431 : Color.WHITE;
    ink = dark ? 0xffeef5fb : 0xff16212c;
    sub = dark ? 0xffaabaca : 0xff526877;
    wash = dark ? 0xff24394e : 0xfff0f5f8;
    blue = dark ? 0xff65bafa : 0xff086ead;
    getWindow().setStatusBarColor(bg);
    getWindow()
        .setNavigationBarColor(
            org.fluxgram.preview.MainActivity.navigationColor(dark, Build.VERSION.SDK_INT));
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    if (!dark)
      getWindow()
          .getDecorView()
          .setSystemUiVisibility(
              View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                  | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
    welcome(saved != null && saved.getBoolean(EXIT_NOTICE) ? UNKNOWN_EXIT : "");
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    // The old channel detaches on destruction. Restore only the notice, never the request.
    out.putBoolean(EXIT_NOTICE, loggingOut || showingUnknownExit);
  }

  private int dp(int n) {
    return Math.round(getResources().getDisplayMetrics().density * n);
  }

  private TextView text(String s, int size, int color) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setPadding(0, dp(6), 0, dp(6));
    t.setGravity(Gravity.CENTER);
    t.setLineSpacing(dp(2), 1f);
    return t;
  }

  private LinearLayout page(String title, String body) {
    ScrollView frame = new ScrollView(this);
    frame.setFillViewport(true);
    frame.setBackgroundColor(bg);
    LinearLayout content = new LinearLayout(this);
    content.setOrientation(LinearLayout.VERTICAL);
    content.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
    content.setPadding(dp(24), dp(24), dp(24), dp(24));
    frame.addView(content, F, W);
    if ("illugram".equals(title)) {
      LinearLayout.LayoutParams hero = new LinearLayout.LayoutParams(dp(184), dp(120));
      hero.bottomMargin = dp(12);
      content.addView(new WelcomeMark(this, dark), hero);
    }
    TextView h = text(title, 26, ink);
    h.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    content.addView(h, F, W);
    TextView intro = text(body, 15, sub);
    intro.setPadding(0, dp(8), 0, dp(18));
    content.addView(intro, F, W);
    setContentView(frame);
    return content;
  }

  private void button(LinearLayout body, String title, boolean primary, Runnable click) {
    Button t = new Button(this);
    t.setText(title);
    t.setAllCaps(false);
    t.setTextSize(16);
    t.setTextColor(primary ? Color.WHITE : blue);
    t.setGravity(Gravity.CENTER);
    t.setMinWidth(0);
    t.setStateListAnimator(null);
    t.setElevation(0);
    t.setPadding(dp(12), dp(10), dp(12), dp(10));
    t.setMinHeight(dp(52));
    t.setClickable(true);
    t.setFocusable(true);
    GradientDrawable fill = new GradientDrawable();
    fill.setCornerRadius(dp(14));
    fill.setColor(primary ? 0xff0874bf : wash);
    t.setBackground(
        new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(primary ? 0x3dffffff : 0x241484ce),
            fill,
            null));
    t.setOnClickListener(v -> click.run());
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(F, W);
    p.topMargin = dp(10);
    body.addView(t, p);
  }

  private void welcome(String problem) {
    step = 0;
    showingUnknownExit = UNKNOWN_EXIT.equals(problem);
    LinearLayout body = page("illugram", "非官方 Telegram 客户端 · TDLib 验证版\n免费开源，启动时不联网");
    if (!problem.isEmpty()) body.addView(text(problem, 14, ink), F, W);
    button(
        body,
        "打开示例和本地归档",
        true,
        () -> startActivity(new Intent(this, org.fluxgram.preview.MainActivity.class)));
    button(
        body,
        "检查本机 TDLib",
        false,
        () -> {
          try {
            System.loadLibrary("tdjsonjava");
            String response = JsonClient.execute(obj("getOption", "name", "version").toString());
            JSONObject data = response == null ? null : new JSONObject(response);
            String version =
                "optionValueString".equals(type(data)) ? data.optString("value", "") : "";
            welcome(
                version.matches("[0-9.]{3,32}")
                    ? "本机 TDLib " + version + " · 已加载，未建立会话"
                    : "未能核对 TDLib 版本");
          } catch (JSONException | RuntimeException | LinkageError e) {
            welcome("未找到兼容的 ARM64 原生库");
          }
        });
    button(body, "连接我的 Telegram 账号", false, this::setup);
    TextView note = text("无需登录即可查看示例和本地归档。\n连接后仅支持一个账号，文字会话只读。", 13, sub);
    note.setPadding(0, dp(24), 0, 0);
    body.addView(note, F, W);
  }

  private EditText field(LinearLayout body, String hint, int input, int max) {
    EditText e = new EditText(this);
    e.setSingleLine(true);
    e.setHint(hint);
    e.setTextColor(ink);
    e.setHintTextColor(sub);
    e.setInputType(input);
    e.setTextSize(16);
    e.setMinHeight(dp(54));
    // Keep an extra code point so a paste cannot silently become a valid prefix.
    // LengthFilter counts UTF-16 units and drops an incomplete surrogate pair.
    e.setFilters(new InputFilter[] {new InputFilter.LengthFilter(max + 2)});
    Board.privateInput(e);
    body.addView(e, F, W);
    return e;
  }

  static boolean valid(int id, String hash) {
    return id > 0 && hash != null && hash.matches("[a-fA-F0-9]{32}") && !hash.matches("0+");
  }

  private void setup() {
    step = 1;
    showingUnknownExit = false;
    LinearLayout body = page("应用配置", "请填写自己在 my.telegram.org 注册的应用信息。\n凭据只用于本次连接，会话在本机加密保存。");
    EditText id = field(body, "API ID", InputType.TYPE_CLASS_NUMBER, API_ID_DIGITS);
    EditText hash =
        field(
            body,
            "API Hash",
            InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            32);
    TextView hint = text("仅显示主列表中的部分聊天。打开聊天会同步已读进度，较早的消息即使被过滤或尚未滚动查看，也可能被标为已读。", 14, sub);
    body.addView(hint, F, W);
    button(
        body,
        "继续连接",
        true,
        () -> {
          if (started) return;
          int n;
          try {
            n = Integer.parseInt(id.getText().toString());
          } catch (NumberFormatException bad) {
            n = 0;
          }
          String key = hash.getText().toString();
          if (id.length() > API_ID_DIGITS || !valid(n, key)) {
            hint.setText("请检查 API ID 和 32 位 API Hash");
            return;
          }
          id.setText("");
          hash.setText("");
          startConnection(n, key);
        });
    button(
        body,
        "返回",
        false,
        () -> {
          id.setText("");
          hash.setText("");
          welcome("");
        });
  }

  static JSONObject params(File root, int id, String hash, byte[] key, String system) {
    if (!valid(id, hash) || key.length != 32)
      throw new IllegalArgumentException("Invalid connection settings");
    return obj(
        "setTdlibParameters",
        "api_id",
        id,
        "api_hash",
        hash,
        "use_test_dc",
        false,
        "database_directory",
        new File(root, "td-data").getAbsolutePath(),
        "files_directory",
        new File(root, "td-files").getAbsolutePath(),
        "database_encryption_key",
        Base64.encodeToString(key, Base64.NO_WRAP),
        "use_file_database",
        false,
        "use_chat_info_database",
        true,
        "use_message_database",
        true,
        "use_secret_chats",
        false,
        "system_language_code",
        "zh",
        "device_model",
        "Android",
        "system_version",
        system,
        "application_version",
        "illugram 0.4.1");
  }

  private void startConnection(int id, String hash) {
    try {
      File root = getNoBackupFilesDir();
      DraftFiles vault = new DraftFiles(this);
      String ref = "tdlib/database/v1";
      byte[] bytes = vault.read(ref);
      if (bytes == null) {
        if (new File(root, "td-data").exists()) throw new IOException("Missing database key");
        bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        vault.write(ref, bytes);
      }
      try {
        parameters = params(root, id, hash, bytes, Build.VERSION.RELEASE);
      } finally {
        Arrays.fill(bytes, (byte) 0);
      }
      long ticket = ++epoch;
      channel =
          ((ClientApp) getApplication())
              .bus()
              .create(
                  parameters.optString("database_directory"),
                  update -> {
                    if (ticket == epoch) event(update);
                  });
      started = true;
      step = 2;
      progress("连接中…");
      channel.send(
          obj("getAuthorizationState"),
          r -> {
            if (!started || !state.isEmpty()) return;
            if ("error".equals(type(r))) problem("未能读取登录状态");
            else authorize(r);
          });
    } catch (TdBus.Unavailable unavailable) {
      stopLocal();
      welcome(unavailable.busy ? "上次连接尚未关闭，请稍后再试。" : "本机连接已中断，请重启应用后再试。");
    } catch (IOException | RuntimeException | LinkageError unavailable) {
      stopLocal();
      welcome("无法启动，请检查 Android 密钥库、存储及 ARM64 支持。");
    }
  }

  private void progress(String s) {
    LinearLayout body = page("illugram", s);
    if (!loggingOut) button(body, "断开连接", false, () -> disconnect(false));
  }

  private void event(JSONObject update) {
    if (!started || isDestroyed()) return;
    if (TdBus.TRANSPORT_FAILED.equals(type(update))) {
      channel = null;
      problem(loggingOut ? UNKNOWN_EXIT : "本机连接中断，无法确认关闭状态。请重启应用后再试。");
      return;
    }
    if ("updateAuthorizationState".equals(type(update))) {
      authorize(update.optJSONObject("authorization_state"));
      return;
    }
    if (reader != null && reader.update(update) && !queued) {
      queued = true;
      ui.postDelayed(reload, 650);
    }
  }

  private void authorize(JSONObject newState) {
    String key = type(newState);
    if (key.isEmpty()) {
      problem("无法识别登录状态");
      return;
    }
    if (loggingOut
        && !key.equals("authorizationStateLoggingOut")
        && !key.equals("authorizationStateClosing")
        && !key.equals("authorizationStateClosed")) return;
    if (key.equals(state) && !key.startsWith("authorizationStateWait")) return;
    state = key;
    switch (key) {
      case "authorizationStateWaitTdlibParameters":
        if (parameters == null) return;
        JSONObject request = parameters;
        parameters = null;
        channel.send(
            request,
            r -> {
              if (started && "error".equals(type(r))) problem("无法打开本机数据库或应用配置无效");
            });
        break;
      case "authorizationStateReady":
        if (auth != null) auth.dispose();
        auth = null;
        progress("加载账号…");
        channel.send(
            obj("getMe"),
            me -> {
              if (!started || !"authorizationStateReady".equals(state)) return;
              if (!"user".equals(type(me)) || me.optLong("id", 0) <= 0) {
                problem("账号资料暂不可用");
                return;
              }
              owner = me.optLong("id");
              reader = new Reader(channel, this, owner, TdContent.name(me));
              desk = new Desk(new Prefs(getSharedPreferences("td-local", MODE_PRIVATE), 0));
              board = new Board(this, desk, this, dark);
              ready = true;
              step = 3;
              setContentView(board);
              reader.load(true);
            });
        break;
      case "authorizationStateLoggingOut":
        beginLogout();
        break;
      case "authorizationStateClosing":
        clearViews();
        progress(loggingOut ? "正在退出账号…" : "正在关闭连接…");
        break;
      case "authorizationStateClosed":
        String message = !loggingOut ? "连接已关闭" : logoutAccepted ? "已收到退出确认，本机连接已关闭" : UNKNOWN_EXIT;
        channel = null;
        stopLocal();
        welcome(message);
        break;
      default:
        if (ready) clearViews();
        if (auth == null) {
          auth =
              new TdAuth(
                  this,
                  dark,
                  (r, callback) -> {
                    if (started && channel != null && !ready) channel.send(r, callback);
                  },
                  () -> disconnect(false));
          setContentView(auth.view());
        }
        auth.state(newState);
    }
  }

  private void problem(String s) {
    stopLocal();
    welcome(s);
  }

  @Override
  public void chats(List<Desk.Chat> list, String message) {
    if (!ready || desk == null) return;
    status = message;
    desk.update(list, owner);
    if (thread == null) board.changed();
  }

  @Override
  public void history(List<Conversation.Row> rows, String note) {
    if (ready && thread != null) thread.display(rows, false, note);
  }

  @Override
  public void invalidated() {
    if (thread != null) leaveChat();
  }

  @Override
  public boolean canDraft() {
    return false;
  }

  @Override
  public boolean currentAccount(Desk.Chat c) {
    return ready && c != null && owner == c.owner && c.slot == 0;
  }

  @Override
  public String source() {
    return status + " · 主列表前 40 项 · 刷新";
  }

  @Override
  public void refresh() {
    if (ready && reader != null) reader.load(true);
  }

  @Override
  public String extraLabel() {
    return "断开或退出账号";
  }

  @Override
  public void extra() {
    if (!started || !ready || !resumed || loggingOut || (confirm != null && confirm.isShowing())) return;
    long ticket = epoch, account = owner;
    confirm =
        new AlertDialog.Builder(
                this,
                dark
                    ? android.R.style.Theme_Material_Dialog_Alert
                    : android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("管理连接")
            .setMessage("断开会保留本机登录。退出账号将结束这个设备的 Telegram 会话。")
            .setNegativeButton("取消", null)
            .setNeutralButton("断开", (d, i) -> connectionAction(d, ticket, account, false))
            .setPositiveButton("退出账号", (d, i) -> connectionAction(d, ticket, account, true))
            .create();
    confirm.setOnDismissListener(d -> {
      if (d == confirm) confirm = null;
    });
    confirm.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    confirm.show();
  }

  private void connectionAction(DialogInterface dialog, long ticket, long account, boolean logout) {
    if (dialog != confirm || confirm == null || !confirm.isShowing()) return;
    dismissConnectionDialog();
    if (ticket == epoch && account == owner && started && ready && resumed && !loggingOut) {
      disconnect(logout);
    }
  }

  private void dismissConnectionDialog() {
    AlertDialog old = confirm;
    confirm = null;
    if (old != null) old.dismiss();
  }

  @Override
  public boolean open(Desk.Chat target, String draft) {
    if (!ready
        || draft != null
        || reader == null
        || !currentAccount(target)
        || thread != null
        || !reader.accepts(target)) return false;
    Conversation.Actions actions =
        new Conversation.Actions() {
          public void back() {
            leaveChat();
          }

          public void older() {}

          public void submit(String message, Consumer<String> done) {
            done.accept("验证版只供阅读");
          }

          public void viewed(long[] ids) {
            if (resumed && thread != null && reader != null && reader.accepts(target))
              reader.viewed(ids);
          }
        };
    thread = new Conversation(this, dark, target, null, false, actions);
    setContentView(thread);
    if (!reader.open(target)) {
      leaveChat();
      return false;
    }
    return true;
  }

  private void leaveChat() {
    if (thread == null) return;
    thread.dispose();
    thread = null;
    if (reader != null) reader.leave();
    if (board != null) {
      setContentView(board);
      board.changed();
    }
  }

  private void beginLogout() {
    if (loggingOut) return;
    loggingOut = true;
    logoutAccepted = false;
    clearViews();
    progress("正在退出账号…");
    ui.postDelayed(logoutTimeout, 65000);
  }

  private void disconnect(boolean logout) {
    if (loggingOut) return;
    if (logout && channel != null && ready) {
      beginLogout();
      channel.send(
          obj("logOut"),
          result -> {
            if (!started || !loggingOut) return;
            logoutAccepted = "ok".equals(type(result));
            if (!logoutAccepted) problem(UNKNOWN_EXIT);
          });
    } else {
      boolean requested = stopLocal();
      welcome(requested ? "已请求断开。已登录的会话保留在本机。" : "关闭请求失败，无法确认连接状态。请重启应用后再试。");
    }
  }

  private void clearViews() {
    ui.removeCallbacks(reload);
    queued = false;
    dismissConnectionDialog();
    if (thread != null) thread.dispose();
    thread = null;
    if (reader != null) reader.dispose();
    reader = null;
    if (board != null) board.dismissOverlay();
    board = null;
    if (desk != null) desk.release();
    desk = null;
    if (auth != null) auth.dispose();
    auth = null;
    ready = false;
    owner = 0;
  }

  private boolean stopLocal() {
    epoch++;
    ui.removeCallbacks(logoutTimeout);
    loggingOut = logoutAccepted = false;
    started = false;
    parameters = null;
    clearViews();
    boolean requested = channel != null && channel.closeAndDetach();
    channel = null;
    state = "";
    status = "";
    return requested;
  }

  @Override
  protected void onResume() {
    super.onResume();
    resumed = true;
    if (reader != null && ready) {
      reader.load(false);
      if (thread != null) reader.latest();
    }
  }

  @Override
  protected void onPause() {
    resumed = false;
    dismissConnectionDialog();
    if (board != null) board.dismissOverlay();
    super.onPause();
  }

  @Override
  public void onBackPressed() {
    if (loggingOut) {
      // Keep receiving the logout acknowledgement even when the user backgrounds the UI.
      moveTaskToBack(true);
      return;
    }
    if (thread != null) leaveChat();
    else if (board != null && board.back(true)) return;
    else if (started) disconnect(false);
    else if (step != 0) welcome("");
    else super.onBackPressed();
  }

  @Override
  protected void onDestroy() {
    stopLocal();
    super.onDestroy();
  }
}
