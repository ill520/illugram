// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.core.DraftBook;
import org.fluxgram.preview.MainActivity;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

/** 合成聊天，实际触摸列表、点击弹窗与菜单。只替换文件存储和原生宿主边界。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w390dp-h844dp-mdpi",
    shadows = BoardDraftClickTest.Templates.class)
@LooperMode(LooperMode.Mode.PAUSED)
public final class BoardDraftClickTest implements Board.Host {
  private static final String TEXT = "收到，明天核对。";
  private static final String SAVE = "保存当前输入为模板";
  private static final String CLEAR = "清空本账号模板";
  private static final String RESET = "删除旧模板并重新开始";

  @Implements(value = TemplateFiles.class, isInAndroidSdk = false)
  public static class Templates {
    static byte[] data;
    static boolean unavailable, lost;
    @Resetter public static void reset() { data = null; unavailable = lost = false; }
    @Implementation public byte[] read(String key) throws IOException {
      assertEquals(ReplyTemplates.key(1), key);
      if (unavailable || lost) throw new IOException();
      return data;
    }
    @Implementation public boolean lost(String key) { return lost; }
    @Implementation public void restart(String key) {
      assertTrue(lost);
      remove(key);
      lost = false;
    }
    @Implementation public void write(String key, byte[] value) {
      assertEquals(ReplyTemplates.key(1), key);
      data = value.clone();
    }
    @Implementation public void remove(String key) {
      assertEquals(ReplyTemplates.key(1), key);
      data = null;
    }
  }

  @Implements(value = DraftFiles.class, isInAndroidSdk = false)
  public static class DemoFiles {
    private final Map<String, byte[]> files = new HashMap<>();
    @Implementation public byte[] read(String key) { return files.get(key); }
    @Implementation public void write(String key, byte[] value) { files.put(key, value.clone()); }
    @Implementation public void remove(String key) { files.remove(key); }
  }

  private final Chat work = new Chat(1, 0, 7, 11, "工作", "设计组", "核对样稿",
      1, 0, false, false, 1234, true);
  private final Chat other = new Chat(2, 1, 7, 12, "个人", "读书组", "周末见",
      0, 0, false, false, 1233, true);
  private final Map<String, byte[]> files = new HashMap<>();
  private ActivityController<? extends Activity> controller;
  private Board board;
  private Desk desk;
  private boolean blocked, recoverable, restricted, existing;
  private int refreshes, deletions, confirmations, openRequests;
  private String inserted;

  public String source() { return "合成聊天"; }
  public boolean nativeEditor() { return true; }
  public boolean hasNativeChatList() { return true; }
  public boolean currentAccount(Chat chat) { return chat.owner == work.owner; }
  public boolean acceptsDraft(Chat chat) { return currentAccount(chat) && !restricted; }
  public boolean existingDraft(Chat chat) { return existing; }
  @Override public boolean openOriginal(Chat chat) {
    assertSame(work, chat);
    openRequests++;
    return true;
  }
  public boolean open(Chat chat, String draft) {
    openRequests++;
    assertSame(work, chat);
    assertFalse(existing);
    assertNull(inserted);
    assertEquals(TEXT, draft);
    inserted = draft;
    return true;
  }
  public void refresh() {
    refreshes++;
    desk.replace(Arrays.asList(work, other));
    board.changed();
  }
  public Board.Recovery draftRecovery(Chat chat) {
    assertSame(work, chat);
    if (!blocked || !recoverable) return null;
    return new Board.Recovery() {
      public boolean confirm() { confirmations++; blocked = false; return true; }
      public boolean canDelete() { return true; }
      public ApprovalStorage.Deletion delete() {
        blocked = false;
        deletions++;
        return new ApprovalStorage.Deletion(deletions == 1
            ? Collections.singletonList(work.dialog) : Collections.emptyList(), 0);
      }
    };
  }

  private void mount() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    DraftBook.Storage storage = new DraftBook.Storage() {
      public byte[] read(String key) { return files.get(key); }
      public void write(String key, byte[] value) throws IOException {
        if (blocked) throw new IOException();
        files.put(key, value.clone());
      }
      public void remove(String key) { files.remove(key); }
    };
    desk = new Desk(new Prefs(activity.getSharedPreferences("draft-click", 0), 2),
        new DraftBook(storage, System::currentTimeMillis));
    desk.replace(Arrays.asList(work, other));
    board = new Board(activity, desk, this, false);
    activity.setContentView(board);
    board.openSection(NativeMenu.Target.PERMISSIONS);
    controller.windowFocusChanged(true);
    settle();
  }

  @After public void close() {
    if (board != null) board.dismissOverlay();
    if (controller != null) controller.close();
  }

  private static void settle() { ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS); }

  private static View find(View root, Object key) {
    if (root.getVisibility() != View.VISIBLE) return null;
    if (key instanceof Class && ((Class<?>) key).isInstance(root)) return root;
    if (key.equals(root.getContentDescription())) return root;
    if (root instanceof TextView && key.equals(((TextView) root).getText().toString())) return root;
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        View hit = find(group.getChildAt(i), key);
        if (hit != null) return hit;
      }
    }
    return null;
  }

  private static View shown(View root, Object key) {
    View hit = find(root, key);
    assertNotNull(key.toString(), hit);
    assertTrue(key.toString(), hit.isShown());
    return hit;
  }

  private static View root(AlertDialog window) { return window.getWindow().getDecorView(); }
  private static EditText editor(AlertDialog window) {
    return (EditText) shown(root(window), EditText.class);
  }
  private static AlertDialog dialog(String title) {
    AlertDialog window = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(title, window);
    assertTrue(title, window.isShowing());
    assertNotEquals(0, window.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
    shown(root(window), title);
    return window;
  }
  private static void click(View root, String label) {
    View button = shown(root, label);
    assertTrue(label, button.isEnabled());
    assertTrue(label, button.performClick());
    settle();
  }
  private static void closed(AlertDialog window) {
    assertFalse(window.isShowing());
    assertFalse(root(window).isAttachedToWindow());
  }
  private static void finish(AlertDialog window, String label) {
    click(root(window), label);
    closed(window);
  }

  // 在旧窗脱离时取证，等点击流程结束后再断言，避免断言异常打断系统关闭过程。
  private void requireCloseFirst(AlertDialog old, String action, Runnable click) {
    View decor = root(old);
    assertTrue(decor.isAttachedToWindow());
    assertSame(old, ShadowAlertDialog.getLatestAlertDialog());
    assertEquals(0, openRequests);
    class Transition implements View.OnAttachStateChangeListener {
      boolean detached, nextShowing;
      int requestsAtDetach;
      @Override public void onViewAttachedToWindow(View view) {}
      @Override public void onViewDetachedFromWindow(View view) {
        detached = true;
        AlertDialog latest = ShadowAlertDialog.getLatestAlertDialog();
        nextShowing = latest != null && latest != old && latest.isShowing();
        requestsAtDetach = openRequests;
        view.removeOnAttachStateChangeListener(this);
      }
    }
    Transition transition = new Transition();
    decor.addOnAttachStateChangeListener(transition);
    click.run();
    assertTrue(action + "未观察到旧窗口脱离", transition.detached);
    assertFalse(action + "在旧窗口脱离前已显示下一弹窗", transition.nextShowing);
    assertEquals(action + "在旧窗口脱离前已请求宿主打开聊天", 0, transition.requestsAtDetach);
  }

  private static void choose(AlertDialog menu, String label) {
    ListView list = menu.getListView();
    for (int pos = 0; pos < list.getCount(); pos++) {
      if (!label.equals(list.getItemAtPosition(pos))) continue;
      View row = list.getChildAt(pos - list.getFirstVisiblePosition());
      assertNotNull(label, row);
      assertTrue(list.performItemClick(row, pos, list.getItemIdAtPosition(pos)));
      settle();
      closed(menu);
      return;
    }
    fail(label);
  }

  private void touch(Chat chat, boolean hold) {
    ListView list = (ListView) shown(board, ListView.class);
    int pos = list.getHeaderViewsCount();
    while (pos < list.getCount() && list.getItemAtPosition(pos) != chat) pos++;
    assertTrue(chat.title, pos < list.getCount());
    View row = list.getChildAt(pos - list.getFirstVisiblePosition());
    assertNotNull(chat.title, row);
    int x = list.getWidth() / 2, y = (row.getTop() + row.getBottom()) / 2;
    assertEquals(pos, list.pointToPosition(x, y));
    long down = SystemClock.uptimeMillis();
    for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
      MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
      event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
      try {
        boolean handled = list.dispatchTouchEvent(event);
        if (action == MotionEvent.ACTION_DOWN) assertTrue(handled);
      } finally {
        event.recycle();
      }
      if (action == MotionEvent.ACTION_DOWN)
        ShadowLooper.idleMainLooper(hold ? ViewConfiguration.getTapTimeout()
            + ViewConfiguration.getLongPressTimeout() + 100 : 8, TimeUnit.MILLISECONDS);
    }
    settle();
  }

  private AlertDialog hold(Chat chat) {
    touch(chat, true);
    return dialog(chat.title);
  }
  private AlertDialog compose(Chat chat) {
    choose(hold(chat), "起草回复");
    AlertDialog form = dialog("起草给 " + chat.title + " 的回复");
    assertFalse(editor(form).isSaveEnabled());
    assertEquals("", editor(form).getText().toString());
    return form;
  }
  private void submit() {
    AlertDialog form = compose(work);
    editor(form).setText(TEXT);
    finish(form, "提交审核");
    assertEquals("草稿等待审批", ShadowToast.getTextOfLatestToast());
    assertEquals(TEXT, desk.pending(work).text);
    assertNull(desk.pending(other));
    shown(board, "待我审核的回复");
    shown(board, work.title);
    shown(board, "审核");
    assertNull(find(board, other.title));
    assertNull(find(board, TEXT));
  }
  private AlertDialog review() {
    touch(work, false);
    AlertDialog review = dialog("审核回复");
    TextView message = review.findViewById(android.R.id.message);
    assertTrue(message.getText().toString().contains("账号  工作\n聊天  设计组\n\n" + TEXT));
    return review;
  }
  private void empty() {
    assertFalse(board.hasActiveDialog());
    assertNull(desk.pending(work));
    assertNull(find(board, work.title));
    shown(board, "暂时没有待审批草稿");
  }

  @Test public void unavailableTargetsAndCancelledInputNeverCreateDrafts() {
    mount();
    choose(hold(other), "切换到此账号后可起草");
    assertEquals("请先在客户端切换到目标账号", ShadowToast.getTextOfLatestToast());
    assertFalse(board.hasActiveDialog());
    restricted = true;
    choose(hold(work), "请在原聊天或话题中回复");
    assertEquals("请进入聊天检查话题及发言权限", ShadowToast.getTextOfLatestToast());
    assertFalse(board.hasActiveDialog());
    restricted = false;
    AlertDialog form = compose(work);
    editor(form).setText("  ");
    click(root(form), "提交审核");
    assertEquals("请先输入回复内容", ShadowToast.getTextOfLatestToast());
    assertEquals("  ", editor(form).getText().toString());
    editor(form).setText(TEXT);
    blocked = true;
    click(root(form), "提交审核");
    assertEquals("未保存，草稿存储暂时不可用，请稍后重试", ShadowToast.getTextOfLatestToast());
    assertSame(form, ShadowAlertDialog.getLatestAlertDialog());
    assertEquals(TEXT, editor(form).getText().toString());
    finish(form, "取消");
    shown(board, "逐个授权聊天");
    assertFalse(desk.hasDrafts());
    assertTrue(files.isEmpty());
  }

  @Test public void reviewCancelAndDiscardUpdateTheVisibleListAndStorage() {
    mount();
    submit();
    Desk.Draft saved = desk.pending(work);
    choose(hold(work), "审核草稿");
    finish(dialog("审核回复"), "取消");
    assertSame(saved, desk.pending(work));
    assertEquals(1, files.size());
    finish(review(), "丢弃");
    empty();
    assertTrue(files.isEmpty());
    assertNull(inserted);
  }

  private AlertDialog approve() {
    finish(review(), "审核通过");
    AlertDialog confirm = dialog("填入 Telegram 输入框？");
    TextView message = confirm.findViewById(android.R.id.message);
    assertTrue(message.getText().toString().contains("工作 / 设计组"));
    assertTrue(message.getText().toString().contains("消息仍需手动发送"));
    assertNull(inserted);
    return confirm;
  }

  @Test public void approvalRequiresConfirmationAndNeverOverwritesAnExistingDraft() {
    mount();
    submit();
    Desk.Draft saved = desk.pending(work);
    finish(approve(), "暂不填入");
    assertSame(saved, desk.pending(work));
    existing = true;
    finish(approve(), "填入编辑器");
    assertEquals("原聊天已有草稿，请先处理原草稿", ShadowToast.getTextOfLatestToast());
    assertSame(saved, desk.pending(work));
    existing = false;
    AlertDialog confirm = approve();
    requireCloseFirst(confirm, "填入 Telegram", () -> finish(confirm, "填入编辑器"));
    assertEquals(1, openRequests);
    assertEquals(TEXT, inserted);
    empty();
    assertTrue(files.isEmpty());
  }

  @Test @Config(shadows = DemoFiles.class)
  public void demoOpensItsRealOfflineEditorWithTheApprovedText() {
    controller = Robolectric.buildActivity(MainActivity.class).setup();
    board = (Board) shown(controller.get().findViewById(android.R.id.content), Board.class);
    controller.windowFocusChanged(true);
    settle();
    ListView list = (ListView) shown(board, ListView.class);
    Chat chat = (Chat) list.getItemAtPosition(list.getHeaderViewsCount());
    assertEquals("设计协作组", chat.title);
    AlertDialog form = compose(chat);
    editor(form).setText(TEXT);
    finish(form, "提交审核");
    touch(chat, false);
    AlertDialog review = dialog("审核回复");
    requireCloseFirst(review, "填入离线编辑器", () -> finish(review, "填入编辑器"));
    AlertDialog demo = dialog(chat.title);
    shown(root(demo), "离线编辑器 · 无发送功能");
    assertEquals(TEXT, editor(demo).getText().toString());
    finish(demo, "关闭");
    assertNull(find(board, chat.title));
  }

  private AlertDialog templates(AlertDialog form) {
    click(root(form), "模板");
    AlertDialog list = dialog("快速回复");
    assertTrue(board.activeDialog(form));
    assertNull(desk.pending(work));
    return list;
  }

  private void saveTemplate(AlertDialog form, String text) {
    editor(form).setText(text);
    AlertDialog list = templates(form);
    click(root(list), SAVE);
    shown(root(list), "已保存到本机");
    shown(root(list), text);
    finish(list, "关闭");
    assertEquals(text, editor(form).getText().toString());
  }

  @Test public void templatesKeepSelectionAndRequireExplicitSubmission() {
    mount();
    AlertDialog form = compose(work);
    AlertDialog list = templates(form);
    click(root(list), SAVE);
    shown(root(list), "请先输入回复内容");
    finish(list, "关闭");
    saveTemplate(form, TEXT);
    list = templates(form);
    click(root(list), SAVE);
    shown(root(list), "这条模板已经保存过了");
    finish(list, "关闭");
    editor(form).setText("【原文】");
    editor(form).setSelection(1, 3);
    finish(templates(form), TEXT);
    String expected = "【原文" + TEXT + "】";
    assertEquals(expected, editor(form).getText().toString());
    assertFalse(desk.hasDrafts());
    finish(form, "提交审核");
    assertEquals(expected, desk.pending(work).text);
    shown(board, "待我审核的回复");
    touch(work, false);
    AlertDialog review = dialog("审核回复");
    TextView message = review.findViewById(android.R.id.message);
    assertTrue(message.getText().toString().contains(expected));
    finish(review, "丢弃");
    empty();
  }

  @Test public void templateDeletionAndClearingRequireSeparateConfirmations() {
    mount();
    AlertDialog form = compose(work);
    saveTemplate(form, TEXT);
    saveTemplate(form, "第二条");
    saveTemplate(form, "第三条");
    AlertDialog list = templates(form);
    View page = root(list);
    click(page, "管理模板");
    click(page, "删除第 2 条");
    shown(page, "删除这条模板？");
    shown(page, "第二条");
    click(page, "取消");
    shown(page, "第二条");
    click(page, "管理模板");
    click(page, "删除第 2 条");
    click(page, "确认删除");
    shown(page, "已删除");
    finish(list, "关闭");
    list = templates(form);
    page = root(list);
    assertNull(find(page, "第二条"));
    shown(page, TEXT);
    shown(page, "第三条");
    click(page, "管理模板");
    click(page, CLEAR);
    shown(page, "清空本账号全部 2 条模板？");
    click(page, "取消");
    shown(page, TEXT);
    shown(page, "第三条");
    click(page, "管理模板");
    click(page, CLEAR);
    click(page, "确认清空");
    assertNull(Templates.data);
    shown(page, "先在起草框输入文字，再点上方按钮保存。");
    finish(list, "关闭");
    assertEquals("第三条", editor(form).getText().toString());
    finish(form, "取消");
    assertFalse(desk.hasDrafts());
  }

  @Test public void retryTemplateReadThenCancelAndConfirmLostTemplateReset() {
    mount();
    AlertDialog form = compose(work);
    saveTemplate(form, TEXT);
    Templates.unavailable = true;
    AlertDialog list = templates(form);
    shown(root(list), "无法读取本机模板，请检查设备存储或密钥");
    assertNull(find(root(list), RESET));
    Templates.unavailable = false;
    click(root(list), "重试");
    shown(root(list), TEXT);
    finish(list, "关闭");
    Templates.lost = true;
    list = templates(form);
    click(root(list), RESET);
    shown(root(list), "删除本账号无法读取的旧模板？删除后不能恢复，其他账号不受影响。");
    click(root(list), "取消");
    assertNotNull(Templates.data);
    click(root(list), RESET);
    click(root(list), "确认删除");
    assertNull(Templates.data);
    shown(root(list), "已删除旧模板，可以重新保存");
    finish(list, "关闭");
    assertEquals(TEXT, editor(form).getText().toString());
    finish(form, "取消");
  }

  private void more(String label) {
    click(board, "更多操作");
    AlertDialog menu = dialog("待我审核的回复");
    assertEquals(2, menu.getListView().getCount());
    choose(menu, label);
  }

  @Test public void reviewMenuRefreshCancelAndClearAreScopedToTheCurrentAccount() {
    mount();
    assertTrue(desk.propose(work, TEXT));
    assertTrue(desk.propose(other, "保留另一账号的草稿"));
    Activity activity = controller.get();
    View settings = NativeMenu.panel(activity, NativeMenu.Area.AI, false, target -> {
      assertEquals(NativeMenu.Target.REVIEW, target);
      activity.setContentView(board);
      board.openSection(target);
    });
    activity.setContentView(settings);
    settle();
    // 开关使用选中状态监听。经设置页派发触摸，核对开关、本地设置和入口的实际变化。
    Switch console = (Switch) shown(settings, "AI 控制台");
    assertTrue(console.isEnabled() && console.isClickable());
    assertFalse(console.isChecked());
    assertFalse(NativeMenu.consoleEnabled(activity));
    assertNull(find(settings, "待我审核的回复"));
    Rect bounds = new Rect();
    console.getDrawingRect(bounds);
    ((ViewGroup) settings).offsetDescendantRectToMyCoords(console, bounds);
    assertTrue(bounds.intersect(0, 0, settings.getWidth(), settings.getHeight()));
    long down = SystemClock.uptimeMillis();
    for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
      MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
          bounds.centerX(), bounds.centerY(), 0);
      event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
      try {
        assertTrue("AI 控制台触摸事件未处理", settings.dispatchTouchEvent(event));
      } finally {
        event.recycle();
      }
      if (action == MotionEvent.ACTION_DOWN) ShadowLooper.idleMainLooper(8, TimeUnit.MILLISECONDS);
    }
    settle();
    assertTrue(console.isChecked());
    assertTrue(NativeMenu.consoleEnabled(activity));
    click(settings, "待我审核的回复");
    shown(board, work.title);
    more("刷新");
    assertEquals(1, refreshes);
    shown(board, work.title);
    more("清空待审批草稿");
    AlertDialog confirm = dialog("清空已加载的 1 条草稿？");
    shown(root(confirm), work.account);
    finish(confirm, "取消");
    assertEquals(2, files.size());
    shown(board, work.title);
    more("清空待审批草稿");
    finish(dialog("清空已加载的 1 条草稿？"), "清空");
    assertNull(desk.pending(work));
    assertNull(find(board, work.title));
    assertEquals("保留另一账号的草稿", desk.pending(other).text);
    assertEquals(1, files.size());
    more("清空待审批草稿");
    assertEquals("所选账号没有已加载的草稿", ShadowToast.getTextOfLatestToast());
    assertFalse(board.hasActiveDialog());
  }

  @Test public void staleClearConfirmationLeavesTheReplacementDraftUntouched() {
    mount();
    submit();
    more("清空待审批草稿");
    AlertDialog confirm = dialog("清空已加载的 1 条草稿？");
    assertTrue(desk.propose(work, "确认期间更新"));
    finish(confirm, "清空");
    assertEquals("账号或草稿已变化，未执行清空，请重新核对", ShadowToast.getTextOfLatestToast());
    assertEquals("确认期间更新", desk.pending(work).text);
    shown(board, work.title);
  }

  // 与 RecoveryDialogTest 一致，API 34 下独立窗口需单独派发焦点，保留真实关闭流程。
  private static AlertDialog focused(AlertDialog window) {
    View decor = root(window);
    assertTrue(decor.isAttachedToWindow());
    Object info = ReflectionHelpers.getField(decor, "mAttachInfo");
    ReflectionHelpers.setField(info, "mHasWindowFocus", true);
    decor.dispatchWindowFocusChanged(true);
    assertTrue(decor.hasWindowFocus());
    return window;
  }

  private AlertDialog blockedForm() {
    mount();
    blocked = recoverable = true;
    AlertDialog form = compose(work);
    editor(form).setText(TEXT);
    return form;
  }
  private AlertDialog recovery(AlertDialog form) {
    click(root(form), "提交审核");
    assertTrue(board.activeDialog(form));
    assertNull(desk.pending(work));
    return focused(dialog("旧草稿无法读取"));
  }
  private AlertDialog deletePrompt(AlertDialog form) {
    finish(recovery(form), "删除旧草稿并重新开始");
    assertEquals(0, deletions);
    return focused(dialog("确认删除旧草稿？"));
  }
  private void resubmit(AlertDialog form) {
    assertEquals(TEXT, editor(form).getText().toString());
    assertFalse(desk.hasDrafts());
    assertTrue(files.isEmpty());
    finish(form, "提交审核");
    assertEquals(TEXT, desk.pending(work).text);
    shown(board, "待我审核的回复");
    shown(board, work.title);
  }

  @Test public void originalRequestAfterMenuDetach() {
    mount();
    desk.replace(Arrays.asList(work, other), work.owner);
    board.changed();
    settle();
    assertTrue(desk.canSaveForLater(work));
    AlertDialog parent = hold(work);
    assertEquals(3, parent.getListView().getCount());
    requireCloseFirst(parent, "待办与稍后看", () -> choose(parent, "待办与稍后看"));
    choose(dialog("待办与稍后看"), "末条消息稍后看（仅本次）");
    assertTrue(desk.savedForLater(work));
    choose(hold(work), "待办与稍后看");
    AlertDialog menu = dialog("待办与稍后看");
    requireCloseFirst(menu, "定位原文", () -> choose(menu, "定位原文"));
    assertEquals(1, openRequests);
  }

  @Test public void cancelledRecoveryCanBeReopenedFromStorageMenu() {
    AlertDialog form = blockedForm();
    finish(recovery(form), "取消");
    assertEquals(TEXT, editor(form).getText().toString());
    assertEquals(0, confirmations);
    finish(form, "取消");
    AlertDialog menu = focused(hold(work));
    requireCloseFirst(menu, "检查草稿存储", () -> choose(menu, "检查草稿存储"));
    assertFalse(board.hasActiveDialog());
    finish(focused(dialog("旧草稿无法读取")), "保留原件并启用新库");
    assertEquals("已启用新草稿库，旧文件已保留", ShadowToast.getTextOfLatestToast());
    assertEquals(1, confirmations);
    assertEquals(0, deletions);
    assertFalse(desk.hasDrafts());
    shown(board, work.title);
  }

  @Test public void recoveryKeepsTheEditorAndWaitsForExplicitResubmission() {
    AlertDialog form = blockedForm();
    finish(recovery(form), "保留原件并启用新库");
    assertEquals("已保留旧文件，请核对输入后重新提交", ShadowToast.getTextOfLatestToast());
    assertEquals(1, confirmations);
    assertEquals(0, deletions);
    resubmit(form);
  }

  private AlertDialog partialDeletion(AlertDialog form) {
    finish(deletePrompt(form), "确认删除");
    assertEquals(1, deletions);
    AlertDialog report = dialog("部分旧草稿没有删掉");
    TextView message = report.findViewById(android.R.id.message);
    assertTrue(message.getText().toString().contains(work.title));
    assertEquals(TEXT, editor(form).getText().toString());
    return report;
  }

  @Test public void cancelledDeletionAndClosedReportDoNotRetry() {
    AlertDialog form = blockedForm();
    finish(deletePrompt(form), "取消");
    assertEquals(0, deletions);
    assertEquals(TEXT, editor(form).getText().toString());
    finish(partialDeletion(form), "关闭");
    assertEquals(1, deletions);
    resubmit(form);
  }

  @Test public void retryDeletionStillNeedsExplicitResubmission() {
    AlertDialog form = blockedForm();
    finish(focused(partialDeletion(form)), "重试删除");
    assertEquals("旧草稿已删除，请核对输入后重新提交", ShadowToast.getTextOfLatestToast());
    assertEquals(2, deletions);
    resubmit(form);
  }
}
