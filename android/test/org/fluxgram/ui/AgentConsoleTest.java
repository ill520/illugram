// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;

import android.app.Dialog;
import android.content.ContextWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import org.fluxgram.core.Desk;
import org.fluxgram.ui.Prefs;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
@LooperMode(LooperMode.Mode.PAUSED)
public final class AgentConsoleTest {
  private ActivityController<MainActivity> controller;
  private MainActivity activity;
  private Dialog dialog;
  private Desk desk;

  @Before
  public void open() {
    controller = Robolectric.buildActivity(MainActivity.class).setup();
    activity = controller.get();
    desk = ReflectionHelpers.getField(activity, "desk");
    // This plain JVM harness has no packaged APK. Supply the preview manifest's application ID.
    assertFalse(activity.hasConsole());
    ReflectionHelpers.setField(
        activity,
        "mBase",
        new ContextWrapper(activity.getBaseContext()) {
          @Override
          public String getPackageName() {
            return "org.fluxgram.preview";
          }
        });
    assertTrue(activity.hasConsole());
  }

  @After
  public void close() {
    controller.close();
    ShadowLooper.idleMainLooper();
  }

  private static <T extends View> T find(View v, Class<T> type, String label) {
    if (type.isInstance(v)
        && (label == null
            || label.equals(v.getContentDescription())
            || (v instanceof TextView && ((TextView) v).getText().toString().contains(label)))) {
      return type.cast(v);
    }
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) {
        T match = find(group.getChildAt(i), type, label);
        if (match != null) return match;
      }
    }
    return null;
  }

  private <T extends View> T get(Class<T> type, String label) {
    T hit = find(dialog.getWindow().getDecorView(), type, label);
    assertNotNull(label, hit);
    return hit;
  }

  private static void tap(View v) {
    assertNotNull(v);
    assertTrue(v.performClick());
    ShadowLooper.idleMainLooper();
  }

  private void click(String text) {
    tap(get(Button.class, text));
  }

  private static void choose(ListView list, String label) {
    for (int i = 0; i < list.getCount(); i++) {
      if (list.getItemAtPosition(i).toString().contains(label)) {
        list.performItemClick(list.getAdapter().getView(i, null, list), i, i);
        ShadowLooper.idleMainLooper();
        return;
      }
    }
    fail("Missing option " + label);
  }

  private void selectAccount(String account) {
    tap(find(activity.getWindow().getDecorView(), View.class, "更多操作"));
    choose(ShadowAlertDialog.getLatestAlertDialog().getListView(), "助手控制台");
    ListView accounts = ShadowAlertDialog.getLatestAlertDialog().getListView();
    assertEquals(2, accounts.getCount());
    choose(accounts, account);
    dialog = ShadowDialog.getLatestDialog();
    assertTrue(dialog.isShowing());
    get(Button.class, "关闭  ·  " + account);
  }

  @Test
  public void draftRejectsEmojiAfterLimitAndAcceptsExactLimit() {
    selectAccount("工作");
    click("新建单项计划");
    click("保存待审批草稿");
    EditText field = get(EditText.class, null);
    String full = new String(new char[512]).replace('\0', '甲');
    field.getText().replace(0, 0, full + "\uD83D\uDC4B");
    click("预览计划");
    assertNull(find(dialog.getWindow().getDecorView(), Button.class, "仅授权这一次"));
    assertEquals(View.VISIBLE, get(TextView.class, "请输入 1 至 512").getVisibility());
    field.setText(full);
    click("预览计划");
    get(TextView.class, full);
    assertTrue(get(Button.class, "仅授权这一次").isEnabled());
    assertFalse(desk.hasDrafts());
  }

  @Test
  public void workingAccountDraftRequiresSeparateOneTimeApproval() {
    // Use the real sample rows and permissions, but keep draft state in memory on this JVM.
    Desk inMemory = new Desk(new Prefs(activity.getSharedPreferences("samples", 0), 1));
    inMemory.replace(desk.chats());
    ReflectionHelpers.callInstanceMethod(
        activity, "mount", ReflectionHelpers.ClassParameter.from(Desk.class, inMemory));
    selectAccount("工作");
    click("新建单项计划");
    click("保存待审批草稿");
    Spinner targets = get(Spinner.class, null);
    assertEquals(1, targets.getCount());
    assertTrue(targets.getItemAtPosition(0).toString().contains("设计协作组"));
    get(EditText.class, null).setText("示例待核对内容");
    click("预览计划");
    get(TextView.class, "示例账号  工作");
    get(TextView.class, "示例待核对内容");
    click("仅授权这一次");
    assertFalse(inMemory.hasDrafts());
    Button confirm = get(Button.class, "确认执行一次");
    tap(confirm);
    get(TextView.class, "草稿已保存");
    int pending = 0;
    for (Desk.Chat chat : inMemory.chats()) {
      Desk.Draft draft = inMemory.pending(chat);
      if (draft == null) continue;
      pending++;
      assertEquals(1, chat.owner);
      assertEquals(-100, chat.dialog);
      assertEquals("示例待核对内容", draft.text);
      tap(confirm);
      assertSame(draft, inMemory.pending(chat));
    }
    assertEquals(1, pending);
    click("‹  助手控制台");
    click("查看本次操作记录");
    get(TextView.class, "本机完成");
    click("回放最近计划");
    get(TextView.class, "待核对");
    click("下一步");
    get(TextView.class, "仅授权本次");
    click("下一步");
    get(TextView.class, "本机完成");
    assertEquals("示例待核对内容",inMemory.pending(inMemory.chats().get(0)).text);
    assertNull(find(dialog.getWindow().getDecorView(), TextView.class, "示例待核对内容"));
    click("‹  助手控制台");
    click("关闭");
    assertFalse(dialog.isShowing());
  }

  @Test
  public void noteOnlySavedAfterConfirmationAndOnlyItsOwnerCanDeleteIt() throws Exception {
    java.io.File root = new java.io.File(activity.getNoBackupFilesDir(),"synthetic");
    PrivateVault v = new PrivateVault(root,javax.crypto.KeyGenerator.getInstance("AES").generateKey());
    v.put("archive-2","other");
    java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor();
    AgentConsole console = new AgentConsole(activity,desk,1,"工作",false,worker,() -> {},v);
    try {
      console.home();
      dialog=ShadowDialog.getLatestDialog();
      click("我的本地归档");
      drain(worker);
      get(EditText.class,null).setText("personal test note");
      click("保存本人笔记");
      assertNull(v.get("archive-1"));
      tap(ShadowAlertDialog.getLatestAlertDialog().getButton(-1));
      drain(worker);
      assertEquals("personal test note",v.get("archive-1"));
      get(TextView.class,"personal test note");
      click("撤销并删除");
      tap(ShadowAlertDialog.getLatestAlertDialog().getButton(-1));
      drain(worker);
      assertNull(v.get("archive-1"));
      assertEquals("other",v.get("archive-2"));
    } finally { console.dismiss(); worker.shutdownNow(); }
  }

  private static void drain(java.util.concurrent.ExecutorService worker) throws Exception {
    for(int i=0;i<2;i++) {
      worker.submit(() -> {}).get(5,java.util.concurrent.TimeUnit.SECONDS);
      ShadowLooper.idleMainLooper();
    }
  }

  @Test
  public void revocationAndDismissalDisableStaleControlsAndClearSessionLog() {
    selectAccount("个人");
    click("新建单项计划");
    click("模拟修改个人简介");
    get(EditText.class, null).setText("示例个人简介");
    click("预览计划");
    get(TextView.class, "示例账号  个人");
    click("仅授权这一次");
    Button obsolete = get(Button.class, "确认模拟一次");
    click("撤销授权");
    assertFalse(obsolete.isEnabled());
    ShadowLooper.idleMainLooper(120,java.util.concurrent.TimeUnit.SECONDS);
    tap(obsolete);
    click("查看本次操作记录");
    get(TextView.class, "已撤销");
    assertNull(find(dialog.getWindow().getDecorView(), TextView.class, "已过期"));
    assertNull(find(dialog.getWindow().getDecorView(), TextView.class, "仅模拟"));
    assertFalse(desk.hasDrafts());
    dialog.cancel();
    ShadowLooper.idleMainLooper();
    tap(obsolete);
    assertFalse(dialog.isShowing());
    selectAccount("个人");
    click("查看本次操作记录");
    get(TextView.class, "本次没有操作");
    click("‹  助手控制台");
    click("关闭");
    assertFalse(dialog.isShowing());
  }

  @Test
  public void readOpensOnlyItsSyntheticChatOnExplicitRequest() {
    selectAccount("工作");
    click("新建单项计划");
    click("读取一条预览");
    Spinner spinner = get(Spinner.class,null);
    assertTrue(spinner.getSelectedItem().toString().contains("设计协作组"));
    click("预览计划");
    get(TextView.class,"当前消息 1000");
    click("仅授权这一次");
    assertNull(find(dialog.getWindow().getDecorView(),Button.class,"打开示例聊天"));
    click("确认执行一次");
    get(TextView.class,"这版配色");
    click("打开示例聊天");
    assertFalse(dialog.isShowing());
    dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(dialog.isShowing());
    get(TextView.class,"示例消息");
    get(TextView.class,"这版配色");
    assertNull(find(dialog.getWindow().getDecorView(),EditText.class,null));
    click("关闭");
  }

  @Test
  public void simulatedReplyAndLocalDraftNeedTwoDistinctApprovals() {
    Desk memory = new Desk(new Prefs(activity.getSharedPreferences("samples", 0), 1));
    memory.replace(desk.chats());
    Desk.Chat direct = null;
    for (Desk.Chat c : memory.chats()) if (c.dialog == 103) direct = c;
    assertNotNull(direct);
    memory.level(direct,org.fluxgram.core.Guard.Level.REVIEW);
    ReflectionHelpers.callInstanceMethod(
        activity, "mount", ReflectionHelpers.ClassParameter.from(Desk.class, memory));
    selectAccount("工作");
    get(Button.class,"插件权限");
    click("新建单项计划");
    click("模拟回复私信");
    get(EditText.class,null).setText("模拟句子");
    click("预览计划");
    get(TextView.class,"回复消息 1002");
    click("仅授权这一次");
    click("确认模拟一次");
    get(TextView.class,"模拟完成");
    assertFalse(memory.hasDrafts());
    click("转为待审批草稿");
    get(TextView.class,"核对计划 #2");
    get(TextView.class,"保存待审批草稿");
    get(TextView.class,"模拟句子");
    click("仅授权这一次");
    assertFalse(memory.hasDrafts());
    Button confirm = get(Button.class,"确认执行一次");
    assertFalse(confirm.isEnabled());
    assertTrue(confirm.getText().toString().contains("还需"));
    assertTrue(get(Button.class,"撤销授权").isEnabled());
    confirm.performClick();
    assertFalse(memory.hasDrafts());
    get(TextView.class,"模拟句子");
    ShadowLooper.idleMainLooper(3,java.util.concurrent.TimeUnit.SECONDS);
    assertTrue(confirm.isEnabled());
    assertFalse(memory.hasDrafts());
    click("确认执行一次");
    get(TextView.class,"草稿已保存");
    assertEquals("模拟句子",memory.pending(direct).text);
    click("‹  助手控制台");
    click("查看本次操作记录");
    get(TextView.class,"仅模拟");
    get(TextView.class,"本机完成");
    assertNull(find(dialog.getWindow().getDecorView(),TextView.class,"模拟句子"));
    click("‹  助手控制台");
    click("关闭");
  }

  @Test
  public void pauseInvalidatesPendingConfirmationAndReopeningClearsHistory() {
    selectAccount("工作");
    click("新建单项计划");
    click("保存待审批草稿");
    get(EditText.class,null).setText("暂停前草稿");
    click("预览计划");
    click("仅授权这一次");
    Button stale = get(Button.class,"确认执行一次");
    controller.pause();
    assertFalse(dialog.isShowing());
    assertFalse(stale.isEnabled());
    controller.resume();
    tap(stale);
    assertFalse(desk.hasDrafts());
    selectAccount("工作");
    click("查看本次操作记录");
    get(TextView.class,"本次没有操作");
    click("‹  助手控制台");
    click("关闭");
  }

  @Test
  public void validationIsVisibleAndExpiryDeniesFollowUp() {
    selectAccount("工作");
    click("新建单项计划");
    click("模拟发送一条消息");
    click("预览计划");
    TextView error = get(TextView.class,"去掉隐藏控制符");
    assertEquals(View.VISIBLE,error.getVisibility());
    assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE,error.getAccessibilityLiveRegion());
    get(EditText.class,null).setText("示例");
    click("预览计划");
    ShadowLooper.idleMainLooper(119,java.util.concurrent.TimeUnit.SECONDS);
    click("仅授权这一次");
    Button confirm = get(Button.class,"确认模拟一次");
    assertTrue(confirm.isEnabled());
    ShadowLooper.idleMainLooper(1,java.util.concurrent.TimeUnit.SECONDS);
    assertFalse(confirm.isEnabled());
    assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE,confirm.getAccessibilityLiveRegion());
    assertSame(confirm,get(Button.class,"已过期，未执行"));
    assertFalse(confirm.performClick());
    assertNull(find(dialog.getWindow().getDecorView(),Button.class,"撤销授权"));
    assertNull(find(dialog.getWindow().getDecorView(),Button.class,"转为待审批草稿"));
    click("返回助手控制台");
    click("查看本次操作记录");
    get(TextView.class,"已过期");
    assertNull(find(dialog.getWindow().getDecorView(),TextView.class,"仅模拟"));
    assertNull(find(dialog.getWindow().getDecorView(),TextView.class,"已撤销"));
    click("‹  助手控制台");
    click("关闭");
  }

  @Test
  public void expiredReviewCannotGrantAndOldTimerCannotCancelNewPlan() {
    selectAccount("工作");
    click("新建单项计划");
    click("读取一条预览");
    click("预览计划");
    Button grant = get(Button.class,"仅授权这一次");
    ShadowLooper.idleMainLooper(120,java.util.concurrent.TimeUnit.SECONDS);
    assertFalse(grant.isEnabled());
    assertFalse(grant.performClick());
    assertSame(grant,get(Button.class,"已过期，未执行"));
    assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE,grant.getAccessibilityLiveRegion());
    assertNull(find(dialog.getWindow().getDecorView(),Button.class,"确认执行一次"));
    click("返回助手控制台");
    click("查看本次操作记录");
    get(TextView.class,"已过期");
    assertNull(find(dialog.getWindow().getDecorView(),TextView.class,"仅授权本次"));
    click("‹  助手控制台");
    click("新建单项计划");
    click("读取一条预览");
    click("预览计划");
    click("仅授权这一次");
    ShadowLooper.idleMainLooper(60,java.util.concurrent.TimeUnit.SECONDS);
    click("撤销授权");
    click("新建单项计划");
    click("读取一条预览");
    click("预览计划");
    click("仅授权这一次");
    ShadowLooper.idleMainLooper(60,java.util.concurrent.TimeUnit.SECONDS);
    click("确认执行一次");
    get(TextView.class,"这版配色");
    click("‹  助手控制台");
    click("关闭");
  }

  @Test
  public void revokedPermissionClosesApprovalEvenIfRestored() {
    selectAccount("工作");
    click("新建单项计划");
    click("保存待审批草稿");
    get(EditText.class,null).setText("不会保存的示例");
    click("预览计划");
    for (Desk.Chat c : desk.chats()) {
      if (c.owner == 1 && c.dialog == -100) {
        desk.level(c,org.fluxgram.core.Guard.Level.OFF);
        desk.level(c,org.fluxgram.core.Guard.Level.REVIEW);
      }
    }
    click("仅授权这一次");
    get(TextView.class,"计划已失效");
    assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE,
        get(TextView.class,"未执行，请重新核对").getAccessibilityLiveRegion());
    assertNull(find(dialog.getWindow().getDecorView(),Button.class,"确认执行一次"));
    assertFalse(desk.hasDrafts());
    click("再建一个计划");
    click("‹  助手控制台");
    click("关闭");
  }

  @Test
  public void emptyReadAndSearchOnlySuggestReadPermission() {
    for (Desk.Chat c : desk.chats()) desk.level(c,org.fluxgram.core.Guard.Level.OFF);
    selectAccount("工作");
    click("新建单项计划");
    for (String action : new String[]{"读取一条预览", "搜索当前预览"}) {
      click(action);
      get(TextView.class,"「只读」即可");
      assertNull(find(dialog.getWindow().getDecorView(),TextView.class,"需审批"));
      click("换一个操作");
    }
    click("‹  助手控制台");
    click("关闭");
  }
}
