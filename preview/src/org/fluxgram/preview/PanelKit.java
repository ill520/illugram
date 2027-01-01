// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import android.app.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import org.fluxgram.ui.Board;

/** A dialog scoped to one sample account. No references to the active Telegram client. */
final class PanelKit {
  interface Value { void on(String value); }
  final Activity activity;
  final long owner;
  final String account;
  final Dialog dialog;
  final int theme;
  private final boolean dark;
  private final int ink, accent, tint;
  private final PrivateVault vault;
  private final ExecutorService worker;
  private final Runnable home, close;
  private LinearLayout body;
  private AlertDialog prompt;
  private int epoch;
  private Runnable releasePage;
  void releaseOnExit(Runnable action) { releasePage = action; }
  private void finishPage() {
    Runnable previous = releasePage;
    releasePage = null;
    if (previous != null) previous.run();
  }
  private boolean busy, disposed;

  PanelKit(Activity activity, long owner, String account, boolean dark, ExecutorService worker,
      PrivateVault vault, Runnable home, Runnable close) {
    this.activity = activity;
    this.owner = owner;
    this.account = account;
    this.worker = worker;
    this.vault = vault;
    this.home = home;
    this.close = close;
    this.dark = dark;
    ink = dark ? 0xffe9f2fb : 0xff192735;
    accent = dark ? 0xff88cdff : 0xff075e9e;
    tint = dark ? 0xff263c50 : 0xffe9f4ff;
    theme = dark ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert;
    dialog = new Dialog(activity, dark ? android.R.style.Theme_Material_Dialog_NoActionBar :
        android.R.style.Theme_Material_Light_Dialog_NoActionBar);
    dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    dialog.setOnDismissListener(d -> dispose());
    dialog.setOnCancelListener(d -> dispose());
    dialog.setCanceledOnTouchOutside(false);
  }
  private int dp(int n) { return Math.round(activity.getResources().getDisplayMetrics().density * n); }
  void dispose() {
    if (disposed) return;
    disposed = true;
    epoch++;
    finishPage();
    if (prompt != null) prompt.dismiss();
    if (body != null) body.removeAllViews();
    close.run();
  }
  void dismiss() { dispose(); dialog.dismiss(); }
  private boolean live(int token) { return !disposed && token == epoch && !activity.isFinishing() && dialog.isShowing(); }
  void page(String name) {
    if (disposed) return;
    epoch++;
    busy = false;
    finishPage();
    if (prompt != null) { prompt.dismiss(); prompt = null; }
    ScrollView page = new ScrollView(dialog.getContext());
    page.setBackgroundColor(dark ? 0xff182431 : Color.WHITE);
    body = new LinearLayout(dialog.getContext());
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(dp(18),dp(12),dp(18),dp(20));
    page.addView(body, -1, -2);
    dialog.setContentView(page);
    if (!dialog.isShowing()) dialog.show();
    Window w = dialog.getWindow();
    w.setLayout(-1,-2);
    w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    boolean root = name.equals("助手控制台");
    Button nav = button(root ? "关闭  ·  " + account + "（示例）" : "‹  助手控制台  ·  " + account, root ? this::dismiss : home);
    nav.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
    nav.setBackgroundColor(Color.TRANSPARENT);
    TextView heading = text(name);
    heading.setTextSize(23);
    heading.setTypeface(Typeface.DEFAULT_BOLD);
    if (Build.VERSION.SDK_INT >= 28) {
      heading.setAccessibilityHeading(true);
      page.setAccessibilityPaneTitle(name + " · " + account);
    }
    page.post(() -> page.scrollTo(0,0));
  }
  TextView text(String value) {
    TextView v = new TextView(dialog.getContext());
    v.setText(value);
    v.setTextColor(ink);
    v.setTextSize(15);
    v.setLineSpacing(dp(3),1);
    v.setPadding(dp(4),dp(7),dp(4),dp(7));
    body.addView(v,-1,-2);
    return v;
  }
  Button button(String name, Runnable click) {
    final int token = epoch;
    Button v = new Button(dialog.getContext());
    v.setText(name);
    v.setTextColor(accent);
    v.setAllCaps(false);
    v.setTextSize(16);
    v.setMinHeight(dp(49));
    v.setPadding(dp(13), dp(9), dp(13), dp(9));
    GradientDrawable bg = new GradientDrawable();
    bg.setCornerRadius(dp(13));
    bg.setColor(tint);
    v.setBackground(new android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x305da7e5), bg, null));
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,-2);
    params.topMargin = dp(7);
    body.addView(v, params);
    v.setEnabled(!busy);
    v.setOnClickListener(x -> { if (live(token) && !busy && (prompt == null || !prompt.isShowing())) click.run(); });
    return v;
  }
  EditText input(String hint, boolean secret, int maxChars) {
    EditText e = new EditText(dialog.getContext());
    e.setId(View.generateViewId());
    text(hint).setLabelFor(e.getId());
    e.setHint(hint);
    e.setTextColor(ink);
    e.setHintTextColor(dark ? 0xffb9c9da : 0xff526574);
    e.setTextSize(16);
    e.setMinHeight(dp(51));
    e.setMaxLines(5);
    e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS |
        InputType.TYPE_TEXT_FLAG_MULTI_LINE | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD : 0));
    // LengthFilter can back up one UTF-16 unit to avoid splitting a surrogate pair.
    // Keep at least one excess unit for the field validator to reject.
    e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxChars + 2)});
    if (secret) e.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
    Board.privateInput(e);
    body.addView(e,-1,-2);
    return e;
  }
  Spinner choose(String label, String[] choices) {
    TextView title = text(label);
    Spinner s = new Spinner(dialog.getContext(),Spinner.MODE_DIALOG);
    s.setId(View.generateViewId());
    title.setLabelFor(s.getId());
    s.setPrompt(label);
    s.setMinimumHeight(dp(51));
    ArrayAdapter<String> a = new ArrayAdapter<>(dialog.getContext(),android.R.layout.simple_spinner_item, choices);
    a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
    s.setAdapter(a);
    body.addView(s,-1,-2);
    return s;
  }
  void toast(String msg) { if (!disposed) Toast.makeText(activity,msg,Toast.LENGTH_LONG).show(); }
  void confirm(String title, String detail, Runnable action) {
    if (disposed || busy || (prompt != null && prompt.isShowing())) return;
    int token = epoch;
    prompt = new AlertDialog.Builder(activity,theme).setTitle(title)
      .setMessage("示例账号  " + account + "\n\n" + detail)
      .setNegativeButton("取消",null)
      .setPositiveButton("确认",(d,i) -> {
        if (!live(token) || prompt == null || prompt != d || !prompt.isShowing() || busy) return;
        prompt = null;
        action.run();
      }).create();
    prompt.setOnDismissListener(d -> { if (prompt == d) prompt = null; });
    prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    prompt.show();
  }
  private void setBusy(boolean value) {
    busy = value;
    for (int i=0; i<body.getChildCount(); i++)
      if (body.getChildAt(i) instanceof Button) body.getChildAt(i).setEnabled(!value);
  }
  private interface Task { String run() throws IOException; }
  private void io(String slot, Task task, Value done, Runnable failed) {
    final int token = epoch;
    if (!live(token) || busy) return;
    if (!slot.matches("(proxy|archive)-"+owner+"|model-"+owner+"-[01]"))
      throw new IllegalArgumentException("Wrong scope");
    setBusy(true);
    Runnable operation = () -> {
      try {
        String value = task.run();
        activity.runOnUiThread(() -> {
          if (live(token)) { setBusy(false); done.on(value); }
        });
      } catch (IOException | RuntimeException ex) {
        activity.runOnUiThread(() -> {
          if (live(token)) {
            setBusy(false);
            if (failed != null) failed.run();
            else toast("本机安全存储不可用或记录损坏。已停止操作。");
          }
        });
      }
    };
    try {
      worker.execute(operation);
    } catch (RejectedExecutionException unavailable) {
      if (!live(token)) return;
      setBusy(false);
      if (failed != null) failed.run();
      else toast("暂时无法执行操作，请重新打开助手控制台。");
    }
  }
  void read(String slot, Value done) { read(slot,done,null); }
  void read(String slot, Value done, Runnable failed) { io(slot, () -> vault.get(slot), done, failed); }
  void save(String slot, String value, Runnable done) {
    io(slot, () -> {vault.put(slot,value); return null;}, x -> done.run(), null);
  }
  void remove(String slot, Runnable done) {
    io(slot, () -> {vault.remove(slot); return null;}, x -> done.run(), null);
  }
}
