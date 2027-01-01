// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.upgrade;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.io.*;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Guard;
import org.fluxgram.preview.MainActivity;
import org.fluxgram.ui.Board;

/** Same-signer test only. Never packaged in the product. Use a clean AOSP test device. */
public final class UpgradeCheck extends Instrumentation {
  private static final String PACKAGE = "org.fluxgram.preview";
  private static final String TEXT = "样例，升级前保存的工作草稿 042 ✅";
  private static final String PERSONAL = "个人草稿 294 · 🌿";
  private static final String TEST_FILE = "upgrade-fixture.json";
  private String phase;
  private MainActivity app;
  private final StringBuilder passed = new StringBuilder();

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    phase = args.getString("phase");
    start();
  }

  private static void require(boolean good, String what) {
    if (!good) throw new AssertionError(what);
  }

  private void pass(String what) {
    passed.append("\nPASS ").append(what);
  }

  private static Object own(Object instance, String name) {
    try {
      Field field = instance.getClass().getDeclaredField(name);
      field.setAccessible(true);
      return field.get(instance);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }

  private Board board() {
    return (Board) own(app, "board");
  }

  private Desk desk() {
    return (Desk) own(app, "desk");
  }

  private AlertDialog dialog() {
    AlertDialog a = (AlertDialog) own(board(), "modal");
    require(a != null && a.isShowing(), "expected active board dialog");
    return a;
  }

  private Desk.Chat chat(long account, long id) {
    for (Desk.Chat c : desk().chats()) if (c.owner == account && c.dialog == id) return c;
    throw new AssertionError("wrong account or missing synthetic conversation");
  }

  // Propagate a failed UI assertion without killing the application process.
  private void ui(Runnable action) {
    AtomicReference<Throwable> thrown = new AtomicReference<>();
    runOnMainSync(
        () -> {
          try {
            action.run();
          } catch (Throwable t) {
            thrown.set(t);
          }
        });
    if (thrown.get() != null) throw new AssertionError(thrown.get());
    waitForIdleSync();
  }

  private static <T extends View> T find(View v, Class<T> cls, String text) {
    if (v.getVisibility() != View.VISIBLE) return null;
    if (cls.isInstance(v)
        && (text == null
            || (v instanceof TextView && text.contentEquals(((TextView) v).getText()))
            || text.equals(v.getContentDescription()))) return cls.cast(v);
    if (v instanceof ViewGroup) {
      ViewGroup root = (ViewGroup) v;
      for (int i = root.getChildCount() - 1; i >= 0; i--) {
        T match = find(root.getChildAt(i), cls, text);
        if (match != null) return match;
      }
    }
    return null;
  }

  private void tap(String text) {
    ui(
        () -> {
          View v = find(board(), View.class, text);
          require(v != null, "missing " + text);
          while (!v.hasOnClickListeners() && v.getParent() instanceof View)
            v = (View) v.getParent();
          require(v.performClick(), "tap " + text);
        });
  }

  private void row(long owner, long id, boolean hold) {
    ui(
        () -> {
          Desk.Chat target = chat(owner, id);
          ListView list = find(board(), ListView.class, null);
          for (int p = 0; p < list.getCount(); p++) {
            if (list.getItemAtPosition(p) != target) continue;
            View v = list.getAdapter().getView(p, null, list);
            long key = list.getItemIdAtPosition(p);
            if (hold)
              require(
                  list.getOnItemLongClickListener().onItemLongClick(list, v, p, key), "long tap");
            else require(list.performItemClick(v, p, key), "select chat");
            return;
          }
          throw new AssertionError("row outside selected account or tab");
        });
  }

  private void choose(String start) {
    ui(
        () -> {
          ListView v = dialog().getListView();
          for (int p = 0; p < v.getCount(); p++) {
            if (String.valueOf(v.getItemAtPosition(p)).startsWith(start)) {
              View option = v.getAdapter().getView(p, null, v);
              require(
                  v.performItemClick(option, p, v.getItemIdAtPosition(p)),
                  "dialog option " + start);
              return;
            }
          }
          throw new AssertionError("option absent " + start);
        });
  }

  private void compose(long account, long id, String text) {
    tap("收件箱");
    row(account, id, true);
    choose("起草回复");
    ui(
        () -> {
          AlertDialog a = dialog();
          EditText field = find(a.getWindow().getDecorView(), EditText.class, null);
          require(field != null, "no draft input");
          field.setText(text);
          require(a.getButton(DialogInterface.BUTTON_POSITIVE).performClick(), "submit for review");
        });
    ui(() -> verifyDraft(account, id, text));
  }

  private void verifyDraft(long account, long id, String text) {
    Desk.Chat c = chat(account, id);
    Desk.Draft d = desk().pending(c);
    require(
        d != null && d.target == c && text.equals(d.text), "draft or owner mismatch " + account);
  }

  private void review(long account, long id, String text, String accountLabel) {
    row(account, id, false);
    ui(
        () -> {
          AlertDialog a = dialog();
          TextView message = (TextView) a.findViewById(android.R.id.message);
          require(
              message != null
                  && message.getText().toString().contains(text)
                  && message.getText().toString().contains(accountLabel),
              "rendered review mismatched");
          require(a.getButton(DialogInterface.BUTTON_NEGATIVE).performClick(), "close review");
        });
  }

  private void seed() {
    ui(
        () -> {
          require(
              desk().pending(chat(1, -100)) == null && desk().pending(chat(2, -109)) == null,
              "already seeded");
          require(!desk().marked(chat(2, -105)), "not a clean device");
        });
    tap("权限");
    row(1, -101, false);
    choose("关闭");
    row(2, -109, false);
    choose("需审批");
    tap("收件箱");
    row(2, -105, true);
    choose("添加待办");
    compose(1, -100, TEXT);
    compose(2, -109, PERSONAL);
    pass("two synthetic drafts committed in the real compose dialogs and local keystore");
  }

  private void checkState() {
    ui(
        () -> {
          require(own(app, "archive") == null, "in-memory archive unexpectedly reopened");
          require(desk().persistent() && !desk().storageError(), "draft persistence failure");
          require(desk().level(chat(1, -101)) == Guard.Level.OFF, "work setting");
          require(desk().level(chat(2, -109)) == Guard.Level.REVIEW, "personal setting");
          require(
              desk().marked(chat(2, -105)) && !desk().marked(chat(1, -101)), "reminder ownership");
          verifyDraft(1, -100, TEXT);
          verifyDraft(2, -109, PERSONAL);
        });
    tap("待办");
    tap("筛选账号");
    choose("工作");
    ui(
        () -> {
          ListView v = find(board(), ListView.class, null);
          for (int i = v.getHeaderViewsCount(); i < v.getCount(); i++)
            require(
                ((Desk.Chat) v.getItemAtPosition(i)).owner == 1, "personal reminder in work list");
        });
    review(1, -100, TEXT, "工作");
    tap("筛选账号");
    choose("个人");
    ui(
        () -> {
          ListView v = find(board(), ListView.class, null);
          boolean marked = false;
          for (int i = v.getHeaderViewsCount(); i < v.getCount(); i++) {
            Desk.Chat c = (Desk.Chat) v.getItemAtPosition(i);
            require(c.owner == 2, "work reminder in personal list");
            marked |= c.dialog == -105;
          }
          require(marked, "missing personal to-do");
        });
    review(2, -109, PERSONAL, "个人");
    pass("two account filters, both review dialogs, reminder, and chat permission settings");
  }

  private static byte[] bytes(InputStream s) throws IOException {
    try (InputStream source = s;
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] block = new byte[4096];
      for (int n; (n = source.read(block)) >= 0; ) out.write(block, 0, n);
      return out.toByteArray();
    }
  }

  private void importSample(boolean seed) throws Exception {
    final File file = new File(getTargetContext().getFilesDir(), TEST_FILE);
    byte[] original = bytes(getContext().getAssets().open("sample.json"));
    if (seed) {
      require(file.createNewFile(), "test input already exists");
      try (FileOutputStream f = new FileOutputStream(file)) {
        f.write(original);
        f.getFD().sync();
      }
    }
    require(Arrays.equals(original, bytes(new FileInputStream(file))), "JSON input changed");
    IntentFilter filters = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
    filters.addCategory(Intent.CATEGORY_OPENABLE);
    filters.addDataType("*/*");
    require(
        Arrays.equals(
            original,
            bytes(getTargetContext().getContentResolver().openInputStream(FixtureProvider.SAMPLE))),
        "document fixture changed");
    Intent result = new Intent().setData(FixtureProvider.SAMPLE);
    ActivityMonitor picker =
        addMonitor(filters, new ActivityResult(Activity.RESULT_OK, result), true);
    try {
      ui(app::refresh);
      final long until = SystemClock.elapsedRealtime() + 60000;
      boolean[] open = {false};
      while (!open[0] && SystemClock.elapsedRealtime() < until) {
        ui(() -> open[0] = own(app, "archive") != null);
        if (!open[0]) SystemClock.sleep(110);
      }
      require(picker.getHits() == 1 && open[0], "document picker result not received");
    } finally {
      removeMonitor(picker);
    }
    ui(
        () -> {
          require(desk().chats().size() == 2, "import count");
          require(
              (app.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0,
              "privacy flag");
          for (Desk.Chat c : desk().chats()) {
            require(
                !desk().enabled(c) && !desk().marked(c),
                "local import carried permissions or marks");
          }
        });
    if (seed) {
      ui(
          () -> {
            Desk.Chat first = desk().chats().get(0);
            desk().level(first, Guard.Level.READ);
            desk().toggle(first);
            board().changed();
            require(desk().marked(first) && desk().enabled(first), "local reminder");
          });
    }
    pass(
        "original JSON unchanged, simulated file selection, real parser and two isolated local"
            + " chats");
    if (!seed)
      pass("prior import not auto-opened, temporary grants and imported marks absent on reimport");
  }

  private void rotateArchive() {
    final android.app.Activity target = app;
    final Board source = board();
    final Desk model = desk();
    ui(
        () -> {
          Desk.Chat first = model.chats().get(0);
          model.level(first, Guard.Level.READ);
          model.toggle(first);
          source.changed();
          if (android.os.Build.VERSION.SDK_INT < 26)
            require(
                app.getWindow().getNavigationBarColor() != android.graphics.Color.WHITE,
                "legacy navigation contrast");
        });
    int old = target.getResources().getConfiguration().orientation;
    boolean startPortrait = old == android.content.res.Configuration.ORIENTATION_PORTRAIT;
    for (boolean landscape : new boolean[] {startPortrait, !startPortrait}) {
      int wanted =
          landscape
              ? android.content.res.Configuration.ORIENTATION_LANDSCAPE
              : android.content.res.Configuration.ORIENTATION_PORTRAIT;
      ui(
          () ->
              target.setRequestedOrientation(
                  landscape
                      ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                      : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
      final long until = SystemClock.elapsedRealtime() + 90000;
      while (target.getResources().getConfiguration().orientation != wanted
          && !target.isDestroyed()
          && SystemClock.elapsedRealtime() < until) SystemClock.sleep(170);
      ui(
          () -> {
            require(
                !target.isDestroyed()
                    && target.getResources().getConfiguration().orientation == wanted,
                "could not rotate in place");
            require(
                board() == source && desk() == model && own(app, "archive") != null,
                "rotation lost import");
            Desk.Chat first = model.chats().get(0);
            require(
                model.marked(first) && model.enabled(first), "rotation lost temporary settings");
          });
    }
    pass(
        "rotated twice with the same archive, temporary permission, reminder and navigation"
            + " contrast");
  }

  // Exercise only our sample account, using visible controls and the same-signer test fixture.
  private android.app.Dialog panel() {
    Object kit = own(own(app,"assistant"),"ui");
    return (android.app.Dialog) own(kit,"dialog");
  }

  private void panelButton(String text) {
    ui(() -> {
      View v = find(panel().getWindow().getDecorView(), android.widget.Button.class, text);
      require(v != null && v.isEnabled() && v.performClick(),"panel click " + text);
    });
  }

  private void waitForPanelText(String text) {
    long until = SystemClock.elapsedRealtime() + 20000;
    do {
      AtomicReference<Boolean> seen = new AtomicReference<>();
      ui(() -> seen.set(find(panel().getWindow().getDecorView(), TextView.class, text) != null));
      if (seen.get()) return;
      SystemClock.sleep(200);
    } while (SystemClock.elapsedRealtime() < until);
    throw new AssertionError("missing expected panel status");
  }

  private void approvePanel() {
    ui(() -> {
      AlertDialog prompt = (AlertDialog) own(own(own(app,"assistant"),"ui"),"prompt");
      require(prompt.isShowing() && prompt.getButton(DialogInterface.BUTTON_POSITIVE).performClick(),
          "approve a single local note change");
    });
  }

  private void enterSelectedConsole() {
    tap("更多操作");
    choose("助手控制台");
    ui(() -> {
      AlertDialog selection = (AlertDialog) own(app,"demoDialog");
      ListView list = selection.getListView();
      require(list.getCount() == 1 && list.getItemAtPosition(0).toString().startsWith("个人"),
          "filter did not scope account selection");
      list.performItemClick(list.getAdapter().getView(0,null,list),0,list.getItemIdAtPosition(0));
    });
    ui(() -> require(panel().isShowing() && (panel().getWindow().getAttributes().flags &
        WindowManager.LayoutParams.FLAG_SECURE) != 0,"console is not secure and visible"));
  }

  private void checkConsole(boolean restart) {
    enterSelectedConsole();
    if (!restart) {
      panelButton("新建单项计划");
      panelButton("模拟修改个人简介");
      ui(() -> find(panel().getWindow().getDecorView(), EditText.class,null).setText("synthetic bio"));
      panelButton("预览计划");
      panelButton("仅授权这一次");
      panelButton("撤销授权");
      panelButton("查看本次操作记录");
      panelButton("回放最近计划");
      panelButton("下一步");
      panelButton("下一步");
      waitForPanelText("#1  ·  个人  ·  模拟修改个人简介  ·  已撤销");
      panelButton("结束回放");
      pass("visible console scoped to personal, one-shot plan revoked, terminal audit replayed");
    }
    final String note = "synthetic private note 05";
    panelButton("我的本地归档");
    if (!restart) {
      waitForPanelText("尚无笔记");
      ui(() -> find(panel().getWindow().getDecorView(),EditText.class,null).setText(note));
      panelButton("保存本人笔记");
      approvePanel();
    }
    waitForPanelText("本人输入  ·  本机加密\n"+note);
    if (restart) {
      panelButton("撤销并删除");
      approvePanel();
      waitForPanelText("尚无笔记");
      pass("account note decrypted after process restart and explicitly deleted");
    } else pass("confirmed personal note encrypted and reopened using emulator AndroidKeyStore");
    ui(() -> panel().cancel());
  }

  private EditText input(View root,String hint) {
    if (root instanceof EditText && String.valueOf(((EditText)root).getHint()).startsWith(hint))
      return (EditText)root;
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i=0;i<group.getChildCount();i++) {
        EditText answer = input(group.getChildAt(i),hint);
        if (answer != null) return answer;
      }
    }
    return null;
  }

  private void enterValue(String hint,String text) {
    ui(() -> {
      EditText e = input(panel().getWindow().getDecorView(),hint);
      require(e != null, "missing input " + hint);
      e.setText(text);
    });
  }

  private void waitForPrompt() {
    long until = SystemClock.elapsedRealtime() + 20000;
    do {
      AtomicReference<Boolean> ready = new AtomicReference<>();
      ui(() -> {
        AlertDialog d = (AlertDialog) own(own(own(app,"assistant"),"ui"),"prompt");
        ready.set(d != null && d.isShowing());
      });
      if (ready.get()) return;
      SystemClock.sleep(200);
    } while (SystemClock.elapsedRealtime() < until);
    throw new AssertionError("missing confirmation prompt");
  }

  private void checkSampleSettings() {
    // Only use a blank configuration on the same disposable test device after consolerestart.
    enterSelectedConsole();
    panelButton("代理配置");
    waitForPanelText("未绑定代理");
    enterValue("粘贴本地配置","socks5://proxy.example:1080\nsocks5://proxy.example:1080\nhttps://unsupported.example/list");
    panelButton("脱敏预览");
    waitForPanelText("可选 1 · 重复 1 · 无效 0 · 不支持 1");
    ui(() -> find(panel().getWindow().getDecorView(),android.widget.Spinner.class,null).setSelection(1));
    panelButton("确认所选配置");
    approvePanel();
    waitForPanelText("本地配置有效 · SOCKS5 p•••:1080");
    panelButton("解除绑定");
    waitForPrompt();
    approvePanel();
    waitForPanelText("未绑定代理");
    pass("local synthetic proxy list, duplicate and unsupported counters, manual binding and removal");
    panelButton("‹  助手控制台  ·  个人");
    panelButton("模型配置");
    panelButton("简报模型");
    waitForPanelText("本账号尚未配置简报模型。");
    enterValue("服务商名称","Sample");
    enterValue("HTTPS 地址","https://api.example.com/v1");
    enterValue("API 密钥","sample_value_123");
    enterValue("粘贴 JSON","{\"data\":[{\"id\":\"sample-model\"}]}");
    panelButton("解析粘贴列表");
    waitForPanelText("粘贴列表 · 1 个，请手动选择。");
    ui(() -> find(panel().getWindow().getDecorView(),android.widget.Spinner.class,null).setSelection(1));
    panelButton("保存配置");
    approvePanel();
    waitForPanelText("删除配置");
    panelButton("‹  助手控制台  ·  个人");
    panelButton("模型配置");
    panelButton("简报模型");
    waitForPanelText("删除配置");
    ui(() -> require(input(panel().getWindow().getDecorView(),"API 密钥").length()==0,"key field not empty"));
    panelButton("删除配置");
    approvePanel();
    waitForPanelText("本账号尚未配置简报模型。");
    pass("synthetic HTTPS profile, pasted JSON, manual model selection, encrypted reopen without key refill, removal");
    ui(() -> panel().cancel());
  }

  private void checkModules(boolean restart) {
    enterSelectedConsole();
    panelButton("查看本次操作记录");
    waitForPanelText("本次没有操作。");
    panelButton("‹  助手控制台  ·  个人");
    if (restart) {
      ui(() -> panel().cancel());
      pass("new console session shows no activity records after process restart");
      return;
    }
    panelButton("插件权限");
    ui(() -> find(panel().getWindow().getDecorView(),android.widget.Spinner.class,null).setSelection(2));
    panelButton("查看本次权限");
    panelButton("撤销请求");
    ui(() -> find(panel().getWindow().getDecorView(),android.widget.Spinner.class,null).setSelection(2));
    panelButton("查看本次权限");
    panelButton("仅允许并运行一次");
    waitForPanelText("隔离运行完成  ·  5 个 Unicode 码点\n本次授权已失效。");
    pass("plugin request canceled, new explicit one-shot operation returned a count from a different UID");
    panelButton("‹  助手控制台  ·  个人");
    panelButton("模型配置");
    panelButton("离线协议演练");
    for (String protocol : new String[]{"OpenAI 兼容","Anthropic"}) {
      panelButton(protocol);
      ui(() -> find(panel().getWindow().getDecorView(),android.widget.Spinner.class,null).setSelection(1));
      panelButton("测试所选模型");
      waitForPanelText("模拟回复 · " + (protocol.startsWith("O") ? "demo-chat" : "demo-messages")
          + "\n演练成功。未连接真实服务。");
      panelButton("切换协议");
    }
    pass("two distinct local provider fixtures listed, selected and checked");
    panelButton("‹  助手控制台  ·  个人");
    panelButton("代理配置");
    waitForPanelText("未绑定代理");
    panelButton("连接失败预案");
    waitForPanelText("若连接超时\n停止操作，向配置提供方核对地址和端口。不会回退直连，也不会自动切换代理。");
    pass("visible proxy failure instructions without connecting");
    panelButton("‹  助手控制台  ·  个人");
    panelButton("新建单项计划");
    panelButton("模拟修改个人简介");
    ui(() -> find(panel().getWindow().getDecorView(), EditText.class,null).setText("synthetic 06"));
    panelButton("预览计划");
    panelButton("仅授权这一次");
    waitForPanelText("确认模拟一次");
    pass("single-use authorization left unconfirmed before process stop");
  }

  @Override
  public void onStart() {
    Bundle result = new Bundle();
    int code = Activity.RESULT_CANCELED;
    try {
      boolean moduleSeed = "modseed".equals(phase);
      boolean module = "modverify".equals(phase) || "modrestart".equals(phase);
      boolean write = moduleSeed || "seed".equals(phase) || "consoleseed".equals(phase);
      boolean settings = "consolesettings".equals(phase) || "modsettings".equals(phase);
      boolean console = "consoleverify".equals(phase) || "consolerestart".equals(phase) || settings;
      boolean patch = "patch".equals(phase) || "patchrestart".equals(phase);
      require(
          write || patch || console || module || "verify".equals(phase) || "restart".equals(phase) || "rotate".equals(phase),
          "phase");
      Context target = getTargetContext();
      int version = target.getPackageManager().getPackageInfo(PACKAGE, 0).versionCode;
      require(
          PACKAGE.equals(target.getPackageName()) && version == (module || "modsettings".equals(phase) ? 8 : console || moduleSeed ? 7 : "consoleseed".equals(phase) ? 6 : write ? 4 : patch ? 6 : 5),
          "wrong installed version");
      app =
          (MainActivity)
              startActivitySync(
                  new Intent(Intent.ACTION_MAIN)
                      .setClassName(PACKAGE, PACKAGE + ".MainActivity")
                      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      waitForIdleSync();
      pass("installed application launched versionCode=" + version + " phase=" + phase);
      if (write) seed();
      checkState();
      if (module) checkModules("modrestart".equals(phase));
      else if (settings) checkSampleSettings();
      else if (console) checkConsole("consolerestart".equals(phase));
      if (!settings && (!module || "modrestart".equals(phase))) importSample(write);
      if ("rotate".equals(phase)) rotateArchive();
      code = Activity.RESULT_OK;
      pass("UPGRADE_" + phase);
    } catch (Throwable error) {
      StringWriter trace = new StringWriter();
      error.printStackTrace(new PrintWriter(trace));
      passed.append("\nFAIL ").append(trace.toString());
    }
    result.putString("stream", passed.toString() + "\n");
    finish(code, result);
  }
}
