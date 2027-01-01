// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import org.fluxgram.core.*;
import org.fluxgram.ui.*;

/** A no-permissions Android harness for the exact same dashboard used in the upstream overlay. */
public final class MainActivity extends Activity implements Board.Host {
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private LocalArchive archive;
  private final Map<Desk.Chat, LocalArchive> sampleReaders = new IdentityHashMap<>();
  private Board board;
  private Desk desk;
  private boolean busy, night;
  private AlertDialog demoDialog;
  private AgentConsole assistant;
  private static final int PICK = 823;
  // Desk.accessRevision() is local to one model and starts over on recreation.
  // Keep only a process-local counter across sample models, never a query or an Activity.
  private static long sampleGeneration = 1;
  private static final SharedPreferences.OnSharedPreferenceChangeListener SAMPLE_CHANGES =
      (prefs, key) -> {
        if (key == null || key.equals("init") || key.startsWith("p:")) sampleGeneration++;
      };

  private int px(int dp) {
    return Math.round(getResources().getDisplayMetrics().density * dp);
  }

  @Override
  protected void onCreate(Bundle b) {
    super.onCreate(b);
    getSharedPreferences("samples", MODE_PRIVATE)
        .registerOnSharedPreferenceChangeListener(SAMPLE_CHANGES);
    night =
        (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
    getWindow().setStatusBarColor(night ? 0xff182431 : Color.WHITE);
    getWindow().setNavigationBarColor(navigationColor(night, android.os.Build.VERSION.SDK_INT));
    if (!night)
      getWindow()
          .getDecorView()
          .setSystemUiVisibility(
              View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                  | (android.os.Build.VERSION.SDK_INT >= 26
                      ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                      : 0));
    demo();
    Object previous = getLastNonConfigurationInstance();
    if (previous instanceof Board.SearchState) board.restoreSearch((Board.SearchState) previous);
  }

  @Override
  public long searchGeneration() {
    return busy || archive != null ? 0 : sampleGeneration;
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    if (!isChangingConfigurations() || isFinishing() || busy || archive != null) return null;
    return board.retainSearch();
  }

  // API 23–25 only draw white navigation icons, even in a light theme.
  public static int navigationColor(boolean night, int sdk) {
    return night || sdk < 26 ? 0xff182431 : Color.WHITE;
  }

  private void mount(Desk next) {
    if (desk != null) desk.release();
    if (board != null) {
      board.discardSearch();
      board.dismissOverlay();
    }
    desk = next;
    board = new Board(this, desk, this, night);
    setContentView(board);
  }

  private void demo() {
    closeSampleReaders();
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    if (archive != null) archive.dismiss();
    archive = null;
    Desk model =
        new Desk(
            new Prefs(getSharedPreferences("samples", MODE_PRIVATE), 1),
            new DraftBook(new DraftFiles(this), System::currentTimeMillis));
    long now = System.currentTimeMillis();
    String[][] examples = {
      {"设计协作组", "小林：@我 这版配色，下午可以定下来吗？"},
      {"开源周刊", "陈默：@我 更新了本周选题，麻烦看一下"},
      {"许言", "方案已经收到，周四上午十点方便吗？"},
      {"产品研发", "周宁：修复完成，可以更新测试包了"},
      {"城市骑行", "集合地点改到了南门，周六早上见！"},
      {"读书小组", "这周我们读到第三章，笔记已发到群里"},
      {"林晓舟", "照片已经整理好，挑了几张发给你"},
      {"旅行计划", "民宿已经订好，明早去车站碰头"},
      {"独立开发者", "轻量版今天开放测试，欢迎大家试用"},
      {"移动端设计", "导航栏动效已经上传到共享文件夹"}
    };
    int[] unread = {8, 3, 1, 32, 14, 6, 0, 0, 0, 0};
    int[] ids = {-100, -101, 103, -102, -109, -105, 108, -107, -108, -112};
    ArrayList<Desk.Chat> chats = new ArrayList<>();
    for (int i = 0; i < examples.length; i++) {
      boolean home = i == 4 || i == 5 || i == 6 || i == 7;
      chats.add(
          new Desk.Chat(
              home ? 2 : 1,
              home ? 1 : 0,
              ids[i],
              1000 + i,
              home ? "个人" : "工作",
              examples[i][0],
              examples[i][1],
              unread[i],
              i < 2 ? 1 : 0,
              i == 2,
              i == 4 || i == 5,
              now - (i + i * i + 1) * 60000L,
              true));
    }
    model.replace(chats);
    if (!getSharedPreferences("samples", MODE_PRIVATE).contains("init")) {
      model.level(chats.get(0), Guard.Level.REVIEW);
      model.toggle(chats.get(2));
      model.level(chats.get(9), Guard.Level.OFF);
      getSharedPreferences("samples", MODE_PRIVATE).edit().putBoolean("init", true).apply();
    }
    mount(model);
  }

  // An import replaces the dashboard. Do not offer an editor that would disappear on completion.
  @Override
  public boolean canDraft() {
    return !busy && archive == null;
  }

  @Override
  public String source() {
    if (busy) return "正在本机读取文件…";
    return "示例数据   ·   导入 Telegram Desktop 的 JSON 文件";
  }

  @Override
  public boolean hasConsole() {
    return canDraft() && "org.fluxgram.preview".equals(getPackageName());
  }

  @Override
  public void console(long filter) {
    if (!hasConsole() || (demoDialog != null && demoDialog.isShowing())) return;
    final Desk current = desk;
    LinkedHashMap<Long,String> accounts = new LinkedHashMap<>();
    for (Desk.Chat c : desk.chats()) {
      if (c.available && (filter == 0 || c.owner == filter)) accounts.put(c.owner,c.account);
    }
    if (accounts.isEmpty()) return;
    ArrayList<Long> owners = new ArrayList<>(accounts.keySet());
    String[] names = new String[owners.size()];
    for (int i=0; i<owners.size(); i++)
      names[i] = accounts.get(owners.get(i)) + "  ·  示例账号 " + owners.get(i);
    showDemoDialog(new AlertDialog.Builder(this,dialogTheme()).setTitle("选择演练账号")
        .setItems(names,(d,i) -> {
          if (!hasConsole() || desk != current || demoDialog != d || isFinishing()) return;
          if (assistant != null) assistant.dismiss();
          long owner = owners.get(i);
          assistant = new AgentConsole(this,desk,owner,accounts.get(owner),night,worker,board::changed);
          assistant.home();
        }).setNegativeButton("取消",null).create());
  }

  @Override
  public String extraLabel() {
    return "重置示例数据";
  }

  @Override
  public void extra() {
    if (busy || archive != null || (demoDialog != null && demoDialog.isShowing())) return;
    final Desk current = desk;
    showDemoDialog(
        new AlertDialog.Builder(this, dialogTheme())
            .setTitle("重置示例数据？")
            .setMessage("两个示例账号的待审批草稿将被清空，聊天权限和待办将恢复初始状态。已保存的回复模板会保留。")
            .setNegativeButton("取消", null)
            .setPositiveButton(
                "重置",
                (dialog, which) -> {
                  if (busy || desk != current || archive != null) return;
                  current.clearDrafts();
                  if (current.storageError() || current.hasDrafts()) {
                    board.changed();
                    say("草稿未能全部清空，示例权限和待办已保留。");
                    return;
                  }
                  getSharedPreferences("samples", MODE_PRIVATE).edit().clear().apply();
                  demo();
                })
            .create());
  }

  private int dialogTheme() {
    return night
        ? android.R.style.Theme_Material_Dialog_Alert
        : android.R.style.Theme_Material_Light_Dialog_Alert;
  }

  private void showDemoDialog(AlertDialog dialog) {
    closeDemoDialog();
    demoDialog = dialog;
    dialog.setOnDismissListener(
        d -> {
          if (demoDialog == d) demoDialog = null;
        });
    dialog.show();
  }

  private void closeDemoDialog() {
    if (demoDialog != null) demoDialog.dismiss();
    demoDialog = null;
  }

  @Override
  public void refresh() {
    if (busy || archive != null || (demoDialog != null && demoDialog.isShowing())) return;
    Intent i =
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*");
    try {
      startActivityForResult(i, PICK);
    } catch (ActivityNotFoundException ex) {
      say("此设备没有文件选择器");
    }
  }

  @Override
  protected void onActivityResult(int code, int status, Intent intent) {
    super.onActivityResult(code, status, intent);
    if (code != PICK || status != RESULT_OK || intent == null || intent.getData() == null || busy)
      return;
    final Uri uri = intent.getData();
    if (!"content".equals(uri.getScheme())) {
      say("请选择文档提供方的文件");
      return;
    }
    busy = true;
    board.changed();
    worker.execute(
        () -> {
          try {
            final ExportReader.Result result =
                ExportReader.readAndClose(getContentResolver().openInputStream(uri));
            runOnUiThread(
                () -> {
                  if (!isDestroyed() && !isFinishing()) imported(result);
                });
          } catch (Exception ex) {
            runOnUiThread(
                () -> {
                  if (isDestroyed() || isFinishing()) return;
                  busy = false;
                  board.changed();
                  say("无法读取，请检查导出格式及大小（最大 64 MiB）。原数据已保留。");
                });
          }
        });
  }

  private void imported(ExportReader.Result result) {
    busy = false;
    closeSampleReaders();
    closeDemoDialog();
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    archive = new LocalArchive(this, result, night, this::demo);
    desk.release();
    board.discardSearch();
    board.dismissOverlay();
    desk = archive.model();
    board = new Board(this, desk, archive, night);
    setContentView(board);
    say("已在内存中打开 " + result.chats.size() + " 个聊天。导出不含未读状态。" + (result.truncated ? "部分记录已截断。" : ""));
  }

  private void say(String text) {
    Toast.makeText(this, text, Toast.LENGTH_LONG).show();
  }

  @Override
  public boolean open(Desk.Chat c, String draft) {
    if (busy || archive != null || !desk.current(c)) return false;
    final Desk current = desk;
    AlertDialog.Builder b = new AlertDialog.Builder(this, dialogTheme()).setTitle(c.title);
    if (draft != null) {
      EditText edit = new EditText(this);
      edit.setText(draft);
      edit.setTextColor(night ? Color.WHITE : Color.BLACK);
      Board.privateInput(edit);
      edit.setPadding(px(24), px(12), px(24), px(20));
      edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
      AlertDialog editor =
          b.setMessage("离线编辑器 · 无发送功能").setView(edit).setPositiveButton("关闭", null).create();
      editor.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
      showDemoDialog(editor);
    } else {
      showDemoDialog(
          b.setMessage(c.account + "  ·  示例消息\n\n" + c.preview)
              .setNegativeButton("定位原文", (d, i) -> {
                if (d == demoDialog && !busy && archive == null && desk == current
                    && current.current(c) && !isFinishing()) showSample(c);
              })
              .setPositiveButton("关闭", null)
              .setNeutralButton(
                  desk.marked(c) ? "完成待办" : "添加待办",
                  (d, i) -> {
                    if (busy || desk != current || !current.current(c)) return;
                    current.toggle(c);
                    board.changed();
                  })
              .create());
    }
    return true;
  }

  /** Use the same in-memory reader as an import, without opening a file or any live chat. */
  private void showSample(Desk.Chat chat) {
    LocalArchive reader = sampleReaders.get(chat);
    if (reader == null) {
      long seconds = chat.time / 1000;
      String json = "{\"id\":1,\"name\":" + org.json.JSONObject.quote(chat.title + " · 示例")
          + ",\"messages\":[{\"id\":1,\"from\":\"使用提示\",\"text\":"
          + "\"点按消息加入稍后看，点顶部书签查看。只在本次示例中保留。\","
          + "\"date_unixtime\":" + (seconds - 60) + "},"
          + "{\"id\":2,\"from\":\"示例原文\",\"date_unixtime\":" + seconds
          + ",\"text\":" + org.json.JSONObject.quote(chat.preview) + "}]}";
      try {
        ExportReader.Result sample = ExportReader.readAndClose(
            new java.io.ByteArrayInputStream(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        reader = new LocalArchive(this, sample, night, () -> {});
        sampleReaders.put(chat, reader);
      } catch (java.io.IOException ex) {
        say("示例原文不可用，请返回收件箱重新打开。");
        return;
      }
    }
    if (!reader.openEntry(reader.model().chats().get(0), 1)) say("示例原文已失效，请重新打开。");
  }

  private void closeSampleReaders() {
    for (LocalArchive reader : sampleReaders.values()) reader.dismiss();
    sampleReaders.clear();
  }

  @Override
  public void accessChanged(Desk.Chat chat) {
    LocalArchive reader = sampleReaders.remove(chat);
    if (reader != null) reader.dismiss();
  }

  @Override
  public void onBackPressed() {
    if (!board.back(true)) {
      if (archive != null) demo();
      else super.onBackPressed();
    }
  }

  @Override
  protected void onPause() {
    if (assistant != null) { assistant.dismiss(); assistant = null; }
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    board.discardSearch();
    closeSampleReaders();
    if (assistant != null) assistant.dismiss();
    worker.shutdownNow();
    closeDemoDialog();
    if (archive != null) archive.dismiss();
    desk.release();
    super.onDestroy();
  }
}
