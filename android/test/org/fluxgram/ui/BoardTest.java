// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.core.Guard;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

/**
 * Exercise the actual Board, row adapter, dialogs and preferences with an in-memory editor host.
 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public final class BoardTest {
  private final Chat mention =
      new Chat(1, 0, 7, 1, "工作", "项目组", "确认报价", 9, 2, false, true, 1, true);
  private final Chat reply =
      new Chat(2, 1, 7, 2, "个人", "朋友", "Lunch plans", 4, 0, true, false, 4, true);
  private final Chat read = new Chat(1, 0, 8, 3, "工作", "设计", "已完成", 0, 0, false, false, 9, true);
  private final Chat missing = new Chat(1, 0, 9, 0, "工作", "资料", "", 0, 0, false, false, 0, false);
  private final Host host = new Host();
  private ActivityController<Activity> controller;
  private SharedPreferences prefs;
  private Desk desk;
  private Board board;
  private ListView list;

  private static final class Host implements Board.Host {
    int opened;
    int originals;
    Chat target;
    String draft;
    boolean accept = true;
    boolean nativeMode, conflict, hidden;
    public boolean hideListPreviews() { return hidden; }

    public boolean nativeEditor() {
      return nativeMode;
    }

    public boolean openOriginal(Chat chat) {
      originals++;
      target = chat;
      return accept;
    }

    public boolean existingDraft(Chat c) {
      return conflict;
    }

    long selected;
    int refreshes;

    public boolean currentAccount(Chat c) {
      return selected == 0 || selected == c.owner;
    }

    public String source() {
      return "本地列表";
    }

    public void refresh() {
      refreshes++;
    }

    public boolean open(Chat chat, String proposedText) {
      opened++;
      target = chat;
      draft = proposedText;
      return accept;
    }

    public String hit(Chat chat, String query) {
      return chat.dialog == 8 && "archive".equals(query) ? "Archive 历史命中" : null;
    }
  }

  @Before
  public void attach() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = controller.get();
    prefs = activity.getSharedPreferences("board-test", Activity.MODE_PRIVATE);
    prefs.edit().clear().commit();
    desk = new Desk(new Prefs(prefs, 1));
    desk.replace(Arrays.asList(read, reply, missing, mention));
    board = new Board(activity, desk, host, false);
    activity.setContentView(board);
    settle();
    list = find(board, ListView.class, null);
    assertNotNull(list);
  }

  @After
  public void close() {
    if (board != null) board.dismissOverlay();
    if (controller != null) controller.close();
  }

  private static void settle() {
    ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS);
  }

  // Prefer bottom navigation over an identical title or badge.
  private static <T extends View> T find(View root, Class<T> type, String label) {
    if (root.getVisibility() != View.VISIBLE) return null;
    if (type.isInstance(root)
        && (label == null
            || label.equals(root.getContentDescription())
            || (root instanceof TextView
                && label.equals(((TextView) root).getText().toString())))) {
      return type.cast(root);
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = group.getChildCount() - 1; i >= 0; i--) {
        T match = find(group.getChildAt(i), type, label);
        if (match != null) return match;
      }
    }
    return null;
  }

  private void tap(String label) {
    View view = find(board, View.class, label);
    assertNotNull(label, view);
    while (!view.hasOnClickListeners() && view.getParent() instanceof View) {
      view = (View) view.getParent();
    }
    assertTrue(label, view.performClick());
    settle();
  }

  @Test
  public void archiveViewerBackClosesSearchAndFiltersBeforeClosingFile() throws Exception {
    boolean[] closed = {false};
    ExportReader.Result imported;
    try (java.io.InputStream input = new java.io.FileInputStream("examples/sample.json")) {
      imported = ExportReader.read(input);
    }
    android.app.Dialog dialog =
        LocalArchive.viewer(controller.get(), imported, false, d -> closed[0] = true);
    dialog.show();
    settle();
    assertTrue(
        (dialog.getWindow().getAttributes().flags
                & android.view.WindowManager.LayoutParams.FLAG_SECURE)
            != 0);
    Board local = find(dialog.getWindow().getDecorView(), Board.class, null);
    assertNotNull(local);
    View nav = find(local, View.class, "简报");
    while (!nav.hasOnClickListeners() && nav.getParent() instanceof View)
      nav = (View) nav.getParent();
    assertTrue(nav.performClick());
    settle();
    assertTrue(find(local, View.class, "搜索聊天").performClick());
    settle();
    assertTrue(local.back(false));
    assertNotNull(find(local, EditText.class, null));
    dialog.onBackPressed();
    settle();
    assertTrue(dialog.isShowing());
    assertFalse(closed[0]);
    assertNull(find(local, EditText.class, null));
    assertTrue(local.back(false));
    dialog.onBackPressed();
    settle();
    assertTrue(dialog.isShowing());
    assertFalse(local.back(false));
    dialog.onBackPressed();
    settle();
    assertFalse(dialog.isShowing());
    assertTrue(closed[0]);
  }

  @Test
  public void standaloneDialogCombinesBarsNotchAndKeyboardWithoutAccumulatingPadding() {
    android.app.Dialog window = new android.app.Dialog(controller.get());
    View inner = new View(controller.get());
    inner.setPadding(2, 5, 8, 11);
    window.setContentView(inner);
    LocalArchive.fitWindow(window.getWindow(), inner, false);
    android.view.WindowInsets.Builder builder =
        new android.view.WindowInsets.Builder()
            .setInsets(
                android.view.WindowInsets.Type.systemBars(),
                android.graphics.Insets.of(0, 40, 0, 24))
            .setInsets(
                android.view.WindowInsets.Type.displayCutout(),
                android.graphics.Insets.of(18, 61, 0, 0))
            .setInsets(
                android.view.WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, 304));
    inner.dispatchApplyWindowInsets(builder.build());
    inner.dispatchApplyWindowInsets(builder.build());
    assertEquals(20, inner.getPaddingLeft());
    assertEquals(66, inner.getPaddingTop());
    assertEquals(8, inner.getPaddingRight());
    assertEquals(315, inner.getPaddingBottom());
    inner.dispatchApplyWindowInsets(
        builder
            .setInsets(android.view.WindowInsets.Type.ime(), android.graphics.Insets.NONE)
            .build());
    assertEquals(35, inner.getPaddingBottom());
    window.dismiss();
  }

  @Test
  public void landscapeSearchLeavesRoomForResultsAndRestoresNavigation() {
    tap("搜索聊天");
    int widthSpec = View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY);
    int shortSpec = View.MeasureSpec.makeMeasureSpec(178, View.MeasureSpec.EXACTLY);
    board.measure(widthSpec, shortSpec);
    board.layout(0, 0, 640, 178);
    assertNull(find(board, View.class, "权限"));
    assertNull(find(board, View.class, "静音"));
    assertTrue(list.getHeight() > 80);
    assertNotNull(find(board, View.class, "关闭搜索"));
    int normalSpec = View.MeasureSpec.makeMeasureSpec(390, View.MeasureSpec.EXACTLY);
    board.measure(widthSpec, normalSpec);
    board.layout(0, 0, 640, 390);
    assertNotNull(find(board, View.class, "权限"));
    assertNotNull(find(board, View.class, "静音"));
    assertTrue(board.back(true));
  }

  @Test
  public void landscapeArchiveKeepsBothSearchFieldsAndResultsWithKeyboardOpen() throws Exception {
    ExportReader.Result imported;
    try (java.io.InputStream input = new java.io.FileInputStream("examples/sample.json")) {
      imported = ExportReader.read(input);
    }
    LocalArchive local = new LocalArchive(controller.get(), imported, false, () -> {});
    assertTrue(local.open(local.model().chats().get(0), null));
    settle();
    android.app.Dialog window = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    try {
      ViewGroup root = window.findViewById(android.R.id.content);
      View content = root.getChildAt(0);
      int width = View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY);
      content.setPadding(0, 0, 0, 0);
      content.measure(width, View.MeasureSpec.makeMeasureSpec(178, View.MeasureSpec.EXACTLY));
      content.layout(0, 0, 640, 178);
      EditText query = find(content, EditText.class, "搜索消息或发送人");
      EditText sender = find(content, EditText.class, "按发送人筛选");
      assertNotNull(query);
      assertNotNull(sender);
      assertTrue(find(content, ListView.class, null).getHeight() >= 72);
      assertTrue(query.getWidth() >= 230);
      assertTrue(sender.getWidth() >= 230);
      assertNotNull(find(content, View.class, "关闭归档聊天"));
      query.setText("银杏桥");
      sender.setText("林晓");
      content.measure(width, View.MeasureSpec.makeMeasureSpec(512, View.MeasureSpec.EXACTLY));
      content.layout(0, 0, 640, 512);
      assertTrue(query.getWidth() > 500);
      assertEquals("银杏桥", query.getText().toString());
      assertEquals("林晓", sender.getText().toString());
    } finally {
      local.dismiss();
    }
  }

  private void rows(Chat... chats) {
    int first = list.getHeaderViewsCount();
    assertEquals("list rows", chats.length, list.getCount() - first);
    for (int i = 0; i < chats.length; i++) assertSame(chats[i], list.getItemAtPosition(first + i));
  }

  private void statistic(String name, int value) {
    TextView label = find(board, TextView.class, name);
    assertNotNull("Missing statistic " + name, label);
    // Limit number lookup to its own column. A badge in the chat list may show the same count.
    TextView number = find((ViewGroup) label.getParent(), TextView.class, String.valueOf(value));
    assertNotNull(name + " should show " + value, number);
    for (TextView item : new TextView[] {label, number}) {
      String details =
          name + " (" + item.getText() + ") " + item.getWidth() + "x" + item.getHeight();
      assertTrue(details, item.getWidth() > 0 && item.getHeight() > 0 && item.isShown());
      android.graphics.Rect visible = new android.graphics.Rect();
      assertTrue(details, item.getGlobalVisibleRect(visible));
      assertTrue(
          details, visible.width() >= item.getPaint().measureText(item.getText().toString()));
      assertNotNull(details, item.getLayout());
      assertEquals(details, 0, item.getLayout().getEllipsisCount(0));
    }
  }

  private void select(Chat chat, boolean longPress) {
    for (int pos = list.getHeaderViewsCount(); pos < list.getCount(); pos++) {
      if (list.getItemAtPosition(pos) != chat) continue;
      View row = list.getAdapter().getView(pos, null, list);
      assertNotNull(find(row, TextView.class, chat.title));
      long id = list.getItemIdAtPosition(pos);
      if (longPress)
        assertTrue(list.getOnItemLongClickListener().onItemLongClick(list, row, pos, id));
      else assertTrue(list.performItemClick(row, pos, id));
      settle();
      return;
    }
    fail("Missing dialog " + chat.key());
  }

  private static AlertDialog modal() {
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(dialog);
    assertTrue(dialog.isShowing());
    return dialog;
  }

  private static void choose(String prefix) {
    ListView options = modal().getListView();
    for (int i = 0; i < options.getCount(); i++) {
      if (String.valueOf(options.getItemAtPosition(i)).startsWith(prefix)) {
        View option = options.getChildAt(i - options.getFirstVisiblePosition());
        if (option == null) option = options.getAdapter().getView(i, null, options);
        assertTrue(options.performItemClick(option, i, options.getItemIdAtPosition(i)));
        settle();
        return;
      }
    }
    fail("Missing option " + prefix);
  }

  private static void button(int which, String label) {
    TextView control = modal().getButton(which);
    assertEquals(label, control.getText().toString());
    assertTrue(control.performClick());
    settle();
  }

  private void compose(String text) {
    tap("权限");
    select(mention, false);
    choose("需审批");
    assertEquals(Guard.Level.REVIEW, desk.level(mention));
    assertEquals(Guard.Level.READ, desk.level(reply));
    tap("收件箱");
    select(mention, true);
    choose("起草回复");
    EditText editor = find(modal().getWindow().getDecorView(), EditText.class, null);
    assertNotNull(editor);
    editor.setText(text);
    button(DialogInterface.BUTTON_POSITIVE, "提交审核");
    rows(mention);
    assertEquals(text, desk.pending(mention).text);
    assertEquals(0, host.opened);
  }

  private static void saveDialog(android.app.Dialog dialog, String name) {
    View view = dialog.getWindow().getDecorView();
    assertTrue(view.getWidth() > 0 && view.getHeight() > 0);
    android.graphics.Bitmap bitmap =
        android.graphics.Bitmap.createBitmap(
            view.getWidth(), view.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
    try {
      view.draw(new android.graphics.Canvas(bitmap));
      java.io.File dir = new java.io.File("build/previews");
      dir.mkdirs();
      try (java.io.OutputStream out =
          new java.io.FileOutputStream(new java.io.File(dir, name + ".png"))) {
        assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out));
      }
    } catch (java.io.IOException e) {
      throw new AssertionError(e);
    } finally {
      bitmap.recycle();
    }
  }

  @Test
  public void duplicateHintSurvivesSearchWithoutDroppingEditsOrChangingOriginalPosition()
      throws Exception {
    ExportReader.Result result;
    try (java.io.InputStream file = new java.io.FileInputStream("examples/repeats.json")) {
      result = ExportReader.read(file);
    }
    LocalArchive archive = new LocalArchive(controller.get(), result, false, () -> {});
    Chat chat = archive.model().chats().get(0);
    assertTrue(archive.open(chat, null));
    settle();
    android.app.Dialog pane = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    ListView rows = find(pane.getWindow().getDecorView(), ListView.class, null);
    assertEquals(5, rows.getCount());
    String hint = "与未筛选列表第 2 条文字重复";
    for (int i = 0; i < 5; i++) {
      TextView row = (TextView) rows.getAdapter().getView(i, null, rows);
      assertEquals(i == 2, row.getText().toString().contains(hint));
    }
    saveDialog(pane, "repeats");
    assertNotNull(archive.hit(chat, "横屏"));
    assertTrue(archive.open(chat, null));
    settle();
    pane = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    rows = find(pane.getWindow().getDecorView(), ListView.class, null);
    assertEquals(3, rows.getCount());
    TextView matching = (TextView) rows.getAdapter().getView(1, null, rows);
    assertTrue(matching.getText().toString().contains(hint));
    assertTrue(matching.getContentDescription().toString().contains(hint));
    assertEquals(2, rows.getItemIdAtPosition(1));
    assertTrue(rows.performItemClick(matching, 1, 2));
    settle();
    assertEquals(5, rows.getCount());
    assertNotNull(find(pane.getWindow().getDecorView(), TextView.class, "3 / 5 条消息"));
    archive.dismiss();
  }

  private LocalArchive useArchive(String file) throws Exception {
    ExportReader.Result result;
    try (java.io.InputStream stream = new java.io.FileInputStream("examples/" + file)) {
      result = ExportReader.read(stream);
    }
    LocalArchive archive = new LocalArchive(controller.get(), result, false, () -> {});
    desk = archive.model();
    board = new Board(controller.get(), desk, archive, false);
    controller.get().setContentView(board);
    settle();
    list = find(board, ListView.class, null);
    return archive;
  }

  @Test
  public void archiveFiltersUseFactsFromThisFileAndLeaveLiveAccountsAlone() throws Exception {
    LocalArchive archive = useArchive("sample.json");
    try {
      Chat first = desk.chats().get(0), second = desk.chats().get(1);
      for (String label : Arrays.asList("未读", "提及我", "回复我", "静音", "筛选账号"))
        assertNull(label, find(board, View.class, label));
      assertNotNull(find(board, TextView.class, "本地导出"));
      assertEquals(-1, archive.lastRepeatedRow(mention));
      tap("参与简报");
      rows();
      desk.level(first, Guard.Level.READ);
      desk.toggle(second);
      board.changed();
      settle();
      rows(first);
      tap("已标记");
      rows(second);
      tap("有重复");
      rows();
      tap("全部");
      rows(first, second);
      assertEquals(Guard.Level.READ, desk.level(first));
      assertTrue(desk.marked(second));
    } finally {
      archive.dismiss();
    }
  }

  @Test
  public void repeatedChatOpensAtDuplicateUnlessTheUserSpecifiesAnotherSearch() throws Exception {
    LocalArchive archive = useArchive("repeats.json");
    try {
      Chat first = desk.chats().get(0);
      assertEquals(2, archive.lastRepeatedRow(first));
      tap("有重复");
      rows(first);
      select(first, false);
      android.app.Dialog pane = org.robolectric.shadows.ShadowDialog.getLatestDialog();
      assertNotNull(find(pane.getWindow().getDecorView(), TextView.class, "3 / 5 条消息"));
      pane.dismiss();
      settle();
      tap("搜索聊天");
      find(board, EditText.class, null).setText("界面草图");
      settle();
      rows(first);
      select(first, false);
      pane = org.robolectric.shadows.ShadowDialog.getLatestDialog();
      ListView entries = find(pane.getWindow().getDecorView(), ListView.class, null);
      assertEquals(1, entries.getCount());
      assertEquals(0, entries.getItemIdAtPosition(0));
    } finally {
      archive.dismiss();
    }
  }

  @Test
  public void resizingRetainsArchiveSearchAndTemporaryReminder() throws Exception {
    LocalArchive archive = useArchive("sample.json");
    try {
      Chat second = desk.chats().get(1);
      desk.toggle(second);
      tap("已标记");
      tap("搜索聊天");
      EditText search = find(board, EditText.class, null);
      search.setText(second.title);
      settle();
      rows(second);
      for (int width : new int[] {844, 320}) {
        int height = width == 320 ? 640 : 350;
        board.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        board.layout(0, 0, width, height);
        settle();
        rows(second);
        assertSame(search, find(board, EditText.class, null));
        assertTrue(desk.marked(second));
      }
    } finally {
      archive.dismiss();
    }
  }

  @Test
  public void emptyTextFollowsTheScrollableInstructionsInAShortWindow() {
    tap("待办");
    rows();
    TextView label = find(board, TextView.class, "暂时没有待办");
    assertNotNull(label);
    ViewGroup group = (ViewGroup) label.getParent();
    assertEquals(android.widget.LinearLayout.class, group.getClass());
    assertTrue(group.indexOfChild(label) > 0);
    assertEquals(group.getChildCount() - 1, group.indexOfChild(label));
    assertTrue(label.getTop() >= group.getChildAt(group.getChildCount() - 2).getBottom());
    assertSame(list, group.getParent());
    desk.toggle(read);
    board.changed();
    settle();
    rows(read);
    assertNull(find(board, TextView.class, "暂时没有待办"));
  }

  @Test
  public void threeButtonNavigationHasContrastOnLegacyAndroid() {
    for (int api = 23; api < 26; api++)
      assertEquals(0xff182431, org.fluxgram.preview.MainActivity.navigationColor(false, api));
    assertEquals(0xffffffff, org.fluxgram.preview.MainActivity.navigationColor(false, 26));
    assertEquals(0xff182431, org.fluxgram.preview.MainActivity.navigationColor(true, 35));
  }

  @Test
  public void backlogRequiresExplicitSameAccountSelectionAndAllowsUndo() {
    tap("简报");
    tap("整理未读");
    choose("工作");
    AlertDialog choices = modal();
    assertEquals(1, choices.getListView().getCount());
    assertTrue(
        String.valueOf(choices.getListView().getItemAtPosition(0)).contains("9 条未读 · 2 次提及"));
    assertFalse(choices.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled());
    choose("项目组");
    assertTrue(choices.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled());
    assertTrue(choices.getListView().isItemChecked(0));
    saveDialog(choices, "backlog");
    assertFalse(desk.marked(mention));
    button(DialogInterface.BUTTON_NEGATIVE, "取消");
    assertFalse(desk.marked(mention));
    tap("整理未读");
    choose("工作");
    choose("项目组");
    button(DialogInterface.BUTTON_POSITIVE, "加入待办");
    assertTrue(desk.marked(mention));
    assertFalse(desk.marked(reply));
    assertEquals(0, host.opened);
    tap("撤销");
    assertFalse(desk.marked(mention));
    statistic("未读消息", 13);
  }

  @Test
  public void dismissingBacklogBeforeQueuedConfirmationKeepsTodosUnchanged() {
    host.selected = mention.owner;
    tap("简报");
    tap("整理未读");
    choose("项目组");
    AlertDialog choices = modal();
    assertTrue(choices.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled());
    assertTrue(choices.getButton(DialogInterface.BUTTON_POSITIVE).performClick());
    board.dismissOverlay();
    settle();
    assertFalse(choices.isShowing());
    assertFalse(desk.marked(mention));
    assertFalse(desk.marked(reply));
  }

  @Test
  public void backlogExplainsTheAccountFilterWithoutSwitchingOrChangingTodos() {
    host.selected = mention.owner;
    tap("筛选账号");
    choose("个人");
    tap("简报");
    tap("整理未读");
    assertEquals("请先在客户端切换到此账号，再整理待办", ShadowToast.getTextOfLatestToast().toString());
    assertEquals(mention.owner, host.selected);
    assertFalse(desk.marked(mention) || desk.marked(reply));
    assertEquals(0, host.opened);
  }

  @Test
  public void backlogDistinguishesOtherAccountsFromAnEmptyList() {
    host.selected = mention.owner;
    desk.level(mention, Guard.Level.OFF);
    board.changed();
    settle();
    tap("简报");
    tap("整理未读");
    assertEquals("可整理的未读聊天在其他账号，请先在客户端切换账号", ShadowToast.getTextOfLatestToast().toString());
    assertFalse(desk.marked(reply));
    assertEquals(0, host.opened);
  }

  @Test
  public void emptyFilteredAccountDoesNotDescribeTheSignedInAccount() {
    host.selected = mention.owner;
    desk.level(reply, Guard.Level.OFF);
    board.changed();
    settle();
    tap("筛选账号");
    choose("个人");
    tap("简报");
    tap("整理未读");
    assertEquals("所选账号没有可加入待办的授权未读聊天", ShadowToast.getTextOfLatestToast().toString());
    assertEquals(mention.owner, host.selected);
    assertFalse(desk.marked(mention) || desk.marked(reply));
  }

  @Test
  public void backlogKeepsTheEmptyStateWhenThereIsNothingToOrganise() {
    host.selected = mention.owner;
    desk.level(mention, Guard.Level.OFF);
    desk.level(reply, Guard.Level.OFF);
    board.changed();
    settle();
    tap("简报");
    tap("整理未读");
    assertEquals("没有可加入待办的授权未读聊天", ShadowToast.getTextOfLatestToast().toString());
  }

  @Test
  public void backlogExplainsTheSwitchWhenTheAccountChangesBeforeConfirmation() {
    host.selected = mention.owner;
    tap("简报");
    tap("整理未读");
    choose("项目组");
    host.selected = reply.owner;
    button(DialogInterface.BUTTON_POSITIVE, "加入待办");
    assertEquals("请先在客户端切换到此账号，再整理待办", ShadowToast.getTextOfLatestToast().toString());
    assertFalse(desk.marked(mention) || desk.marked(reply));
  }

  @Test
  public void backlogAbortsIfPermissionChangesOrAccountSwitches() {
    host.selected = mention.owner;
    tap("简报");
    tap("整理未读");
    choose("项目组");
    desk.level(mention, Guard.Level.OFF);
    button(DialogInterface.BUTTON_POSITIVE, "加入待办");
    assertFalse(desk.marked(mention));
    desk.level(mention, Guard.Level.READ);
    board.changed();
    settle();
    tap("整理未读");
    choose("项目组");
    host.selected = reply.owner;
    button(DialogInterface.BUTTON_POSITIVE, "加入待办");
    assertFalse(desk.marked(mention));
    assertFalse(desk.marked(reply));
    assertEquals(0, host.opened);
  }

  @Test
  public void backlogCancelsWholeSelectionWhenOneRowIsReplaced() {
    Chat other = new Chat(1, 0, 11, 18, "工作", "售后", "核对", 6, 0, false, true, 2, true);
    desk.replace(Arrays.asList(mention, other));
    board.changed();
    settle();
    tap("简报");
    tap("整理未读");
    choose("项目组");
    choose("售后");
    desk.replace(Arrays.asList(mention, read));
    button(DialogInterface.BUTTON_POSITIVE, "加入待办");
    assertFalse(desk.marked(mention));
    assertFalse(desk.marked(other));
    assertEquals(0, host.opened);
  }

  @Test
  public void templatesKeepParentAndRequireCurrentAccountAndApproval() {
    desk.level(mention, Guard.Level.REVIEW);
    select(mention, true);
    choose("起草回复");
    AlertDialog parent = modal();
    EditText editor = find(parent.getWindow().getDecorView(), EditText.class, null);
    editor.setText("待保存");
    host.selected = reply.owner;
    button(DialogInterface.BUTTON_NEUTRAL, "模板");
    assertSame(parent, modal());
    host.selected = mention.owner;
    button(DialogInterface.BUTTON_NEUTRAL, "模板");
    AlertDialog templates = modal();
    assertNotSame(parent, templates);
    saveDialog(templates, "templates");
    assertTrue(parent.isShowing());
    assertEquals("待保存", editor.getText().toString());
    assertNull(desk.pending(mention));
    board.dismissOverlay();
    settle();
    assertFalse(parent.isShowing());
    assertFalse(templates.isShowing());
    assertNull(desk.pending(mention));
    assertEquals(0, host.opened);
  }

  @Test
  public void oversizedDraftEditPreservesOriginalAndExactLimitCanBeReviewed() {
    desk.level(mention, Guard.Level.REVIEW);
    select(mention, true);
    choose("起草回复");
    EditText editor = find(modal().getWindow().getDecorView(), EditText.class, null);
    String full = new String(new char[4096]).replace('\0', '甲');
    editor.getText().replace(0, 0, full + "\n乙");
    assertEquals("", editor.getText().toString());
    assertTrue(ShadowToast.getTextOfLatestToast().toString().contains("4096"));
    button(DialogInterface.BUTTON_POSITIVE, "提交审核");
    assertNull(desk.pending(mention));
    editor.setText("原内容");
    editor.getText().replace(1, 2, full + "\uD83D\uDE00");
    assertEquals("原内容", editor.getText().toString());
    editor.getText().replace(0, editor.length(), full);
    button(DialogInterface.BUTTON_POSITIVE, "提交审核");
    assertEquals(full, desk.pending(mention).text);
    assertEquals(0, host.opened);
  }

  @Test
  public void dismissedDraftFormCannotSubmitLateInput() {
    desk.level(mention, Guard.Level.REVIEW);
    select(mention, true);
    choose("起草回复");
    AlertDialog form = modal();
    find(form.getWindow().getDecorView(), EditText.class, null).setText("已取消的草稿");
    View submit = form.getButton(DialogInterface.BUTTON_POSITIVE);
    board.dismissOverlay();
    assertFalse(form.isShowing());
    assertTrue(submit.performClick());
    settle();
    assertNull(desk.pending(mention));
    assertEquals(0, host.opened);
  }

  @Test
  public void accountSwitchCannotEraseOrMisroutePendingText() {
    host.selected = mention.owner;
    compose("留在工作账号");
    tap("收件箱");
    desk.level(reply, Guard.Level.REVIEW);
    select(reply, true);
    choose("切换到此账号后可起草");
    assertNull(desk.pending(reply));
    select(reply, false);
    assertEquals(0, host.opened);
    assertEquals("留在工作账号", desk.pending(mention).text);
    desk.discard(desk.pending(mention));
    select(reply, false);
    assertEquals(1, host.opened);
    assertSame(reply, host.target);
    assertNull(host.draft);
  }

  @Test
  public void clearingAccountFilterLeavesOtherDraftAndPrivateEditorProtected() {
    desk.level(mention, Guard.Level.REVIEW);
    desk.level(reply, Guard.Level.REVIEW);
    select(mention, true);
    choose("起草回复");
    AlertDialog form = modal();
    assertTrue(
        (form.getWindow().getAttributes().flags
                & android.view.WindowManager.LayoutParams.FLAG_SECURE)
            != 0);
    button(DialogInterface.BUTTON_POSITIVE, "提交审核");
    assertTrue(form.isShowing());
    button(DialogInterface.BUTTON_NEGATIVE, "取消");
    assertTrue(desk.propose(mention, "只留在工作"));
    assertTrue(desk.propose(reply, "个人消息"));
    tap("筛选账号");
    choose("工作");
    tap("更多操作");
    choose("清空待审批草稿");
    button(DialogInterface.BUTTON_POSITIVE, "清空");
    assertNull(desk.pending(mention));
    assertEquals("个人消息", desk.pending(reply).text);
  }

  @Test
  public void inboxFiltersAccountsAndNavigation() {
    rows(mention, reply, read, missing);
    tap("未读");
    rows(mention, reply);
    tap("提及我");
    rows(mention);
    tap("回复我");
    rows(reply);
    tap("静音");
    rows(mention);
    assertTrue(board.back(true));
    settle();
    tap("筛选账号");
    choose("工作");
    rows(mention, read, missing);
    select(missing, false);
    assertEquals(0, host.opened);
    tap("本地列表");
    assertEquals(1, host.refreshes);
    select(read, false);
    assertSame(read, host.target);
    assertNull(host.draft);
    board.reset();
    rows(mention, reply, read, missing);
  }

  @Test
  public void changingAccountDismissesSearchAndKeyboardTogether() {
    tap("搜索聊天");
    EditText input = find(board, EditText.class, null);
    input.setText("朋友");
    InputMethodManager ime = controller.get().getSystemService(InputMethodManager.class);
    assertTrue(Shadows.shadowOf(ime).isSoftInputVisible());
    board.openSection(NativeMenu.Target.ACCOUNTS);
    choose("工作");
    assertEquals("", input.getText().toString());
    assertNull(find(board, EditText.class, null));
    assertFalse(Shadows.shadowOf(ime).isSoftInputVisible());
    rows(mention, read, missing);
  }

  @Test
  public void searchUsesPreviewAndHistoryThenRestoresFilter() {
    tap("搜索聊天");
    EditText input = find(board, EditText.class, null);
    input.setText("  LUNCH ");
    settle();
    rows(reply);
    input.setText("ARCHIVE");
    settle();
    rows(read);
    assertNotNull(find(board, TextView.class, "Archive 历史命中"));
    input.setText("不存在的内容");
    settle();
    rows();
    assertNotNull(find(board, TextView.class, "没有匹配的聊天"));
    tap("关闭搜索");
    tap("提及我");
    tap("搜索聊天");
    find(board, EditText.class, null).setText("朋友");
    settle();
    rows();
    assertTrue(board.back(true));
    settle();
    rows(mention);
  }

  @Test
  public void reboundRowsRejectTapsUntilPendingSearchIsApplied() {
    tap("搜索聊天");
    EditText editor = find(board, EditText.class, null);
    editor.setText("没有这个匹配项");
    // select() asks the adapter for a fresh row before the delayed filter fires.
    select(mention, false);
    assertEquals(0, host.opened);
    rows();
    editor.setText("项目组");
    settle();
    rows(mention);
    select(mention, false);
    assertEquals(1, host.opened);
    assertSame(mention, host.target);
  }

  @Test
  public void laterRechecksOwnerAndNeverFallsBackToOpeningAnOrdinaryChat() {
    host.nativeMode = true;
    host.selected = 1;
    desk.replace(Arrays.asList(mention, reply), 1);
    board.changed();
    settle();
    select(mention, true);
    choose("末条消息稍后看（仅本次）");
    assertTrue(desk.savedForLater(mention));
    assertFalse(desk.marked(mention));
    assertFalse(desk.canSaveForLater(reply));
    tap("待办");
    rows(mention);
    select(mention, false);
    assertEquals(1, host.originals);
    assertSame(mention, host.target);
    host.selected = 2;
    select(mention, false);
    rows();
    assertFalse(desk.savedForLater(mention));
    assertEquals(1, host.originals);
    assertEquals(0, host.opened);
  }

  @Test
  public void delayedTapAndLongPressCannotSelectTheNewOccupantOfARow() {
    int pos = list.getHeaderViewsCount();
    assertSame(mention, list.getItemAtPosition(pos));
    View old = list.getAdapter().getView(pos, null, list);
    long id = list.getItemIdAtPosition(pos);
    desk.replace(Arrays.asList(read, reply));
    board.changed();
    assertSame(reply, list.getItemAtPosition(pos));
    assertTrue(list.performItemClick(old, pos, id));
    assertTrue(list.getOnItemLongClickListener().onItemLongClick(list, old, pos, id));
    View recycled = list.getAdapter().getView(pos, old, list);
    assertTrue(list.performItemClick(recycled, pos, id));
    assertTrue(list.getOnItemLongClickListener().onItemLongClick(list, recycled, pos, id));
    settle();
    assertNull(host.target);
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(dialog == null || !dialog.isShowing());

    select(reply, true);
    choose("添加待办");
    assertTrue(desk.marked(reply));
    select(reply, false);
    assertSame(reply, host.target);
  }

  @Test
  public void oldBookmarkTapAfterAccountSwitchCannotReopenAPersistentTodo() {
    host.nativeMode = true;
    host.selected = mention.owner;
    desk.replace(Arrays.asList(mention, reply), mention.owner);
    desk.toggle(mention);
    assertTrue(desk.changeLater(mention, true, desk.accessRevision()));
    board.changed();
    tap("待办");
    int pos = list.getHeaderViewsCount();
    View old = list.getAdapter().getView(pos, null, list);
    long id = list.getItemIdAtPosition(pos);
    host.selected = reply.owner;
    desk.replace(Arrays.asList(mention, reply), reply.owner);
    board.changed();
    rows(mention);
    assertFalse(desk.savedForLater(mention));
    assertTrue(list.performItemClick(old, pos, id));
    assertEquals(0, host.opened + host.originals);
    assertTrue(desk.marked(mention));
    select(mention, false);
    assertEquals(1, host.opened);
    assertSame(mention, host.target);
  }

  @Test
  public void accountSwitchBeforeRefreshRejectsCallbacksFromPreviouslyBoundRow() {
    host.selected = mention.owner;
    int pos = list.getHeaderViewsCount();
    View old = list.getAdapter().getView(pos, null, list);
    long id = list.getItemIdAtPosition(pos);
    host.selected = reply.owner;
    assertTrue(list.performItemClick(old, pos, id));
    assertTrue(list.getOnItemLongClickListener().onItemLongClick(list, old, pos, id));
    assertNull(host.target);
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(dialog == null || !dialog.isShowing());
    select(mention, false);
    assertSame(mention, host.target);
  }

  @Test
  public void deletedBookmarkWhileRefreshQueuedCannotOpenEvenIfChatIsAlsoATodo() {
    host.nativeMode = true;
    host.selected = 1;
    desk.replace(Arrays.asList(mention), 1);
    desk.toggle(mention);
    assertTrue(desk.changeLater(mention, true, desk.accessRevision()));
    board.changed();
    tap("待办");
    rows(mention);
    desk.clearLater();
    select(mention, false);
    assertEquals(0, host.opened + host.originals);
    assertTrue(desk.marked(mention));
    select(mention, false);
    assertEquals(1, host.opened);
    assertEquals(0, host.originals);
    select(mention, true);
    desk.level(mention, Guard.Level.OFF);
    choose("末条消息稍后看（仅本次）");
    assertFalse(desk.savedForLater(mention));
  }

  @Test
  public void singleTodoRequiresTheActiveAccountForBothAddAndComplete() {
    host.selected = mention.owner;
    select(reply, true);
    choose("切换到此账号后可整理待办");
    assertEquals("请先在客户端切换到此账号，再整理待办", ShadowToast.getTextOfLatestToast().toString());
    assertFalse(desk.marked(reply));

    host.selected = reply.owner;
    select(reply, true);
    choose("添加待办");
    assertTrue(desk.marked(reply));
    host.selected = mention.owner;
    select(reply, true);
    choose("切换到此账号后可整理待办");
    assertTrue(desk.marked(reply));

    host.selected = reply.owner;
    select(reply, true);
    choose("完成待办");
    assertFalse(desk.marked(reply));
    assertFalse(desk.marked(mention));
    assertEquals(0, host.opened);
  }

  @Test
  public void accountSwitchRequiresANewTodoMenu() {
    host.selected = mention.owner;
    select(mention, true);
    host.selected = reply.owner;
    choose("添加待办");
    assertFalse(desk.marked(mention));
    select(mention, true);
    host.selected = mention.owner;
    choose("切换到此账号后可整理待办");
    assertFalse(desk.marked(mention));
    select(mention, true);
    choose("添加待办");
    assertTrue(desk.marked(mention));
    select(mention, true);
    host.selected = reply.owner;
    choose("完成待办");
    assertTrue(desk.marked(mention));
  }

  @Test
  public void personalTodoPersistsWithoutLeakingAcrossAccounts() {
    select(mention, true);
    choose("添加待办");
    tap("待办");
    rows(mention);
    Prefs reopened = new Prefs(prefs, 1);
    assertTrue(reopened.marked(mention.key()));
    assertFalse(reopened.marked(reply.key()));
    select(mention, true);
    choose("完成待办");
    rows();
    assertFalse(reopened.marked(mention.key()));
    assertNotNull(find(board, TextView.class, "暂时没有待办"));
  }

  private static String accessibleLabel(View view) {
    AccessibilityNodeInfo node = view.createAccessibilityNodeInfo();
    assertTrue(node.isVisibleToUser());
    CharSequence description = node.getContentDescription();
    return (description == null ? node.getText() : description).toString();
  }

  @Test
  public void approvalAccessibilityDistinguishesSameNamedChatsAndHandoffActions() {
    host.nativeMode = true;
    Chat other = new Chat(2, 1, 7, 2, "个人", mention.title, "", 0, 0, false, false, 4, true);
    desk.replace(Arrays.asList(mention, other));
    for (Chat chat : Arrays.asList(mention, other)) {
      desk.level(chat, Guard.Level.REVIEW);
      assertTrue(desk.propose(chat, chat.account + "的回复"));
    }
    tap("待办");
    for (Chat chat : Arrays.asList(mention, other)) {
      host.selected = chat.owner;
      select(chat, false);
      String review = accessibleLabel(modal().findViewById(android.R.id.message));
      assertTrue(review, review.contains(chat.title));
      assertTrue(review, review.contains(chat.account + "的回复"));
      assertTrue(review, review.indexOf(chat.account) < review.indexOf(chat.title));
      assertFalse(review, review.contains(chat == mention ? other.account : mention.account));
      assertEquals("丢弃", accessibleLabel(modal().getButton(DialogInterface.BUTTON_NEUTRAL)));
      assertEquals("审核通过", accessibleLabel(modal().getButton(DialogInterface.BUTTON_POSITIVE)));
      button(DialogInterface.BUTTON_POSITIVE, "审核通过");
      String confirm = accessibleLabel(modal().findViewById(android.R.id.message));
      assertTrue(confirm, confirm.contains(chat.account));
      assertTrue(confirm, confirm.contains(chat.title));
      assertEquals("填入编辑器", accessibleLabel(modal().getButton(DialogInterface.BUTTON_POSITIVE)));
      assertEquals("暂不填入", accessibleLabel(modal().getButton(DialogInterface.BUTTON_NEGATIVE)));
      button(DialogInterface.BUTTON_NEGATIVE, "暂不填入");
      assertNotNull(desk.pending(chat));
    }
    assertEquals(0, host.opened);
  }

  @Test
  public void staleApprovalCannotDiscardDraftAfterAccountSwitch() {
    host.selected = mention.owner;
    compose("切换账号后保留");
    Desk.Draft original = desk.pending(mention);
    select(mention, false);
    host.selected = reply.owner;
    button(DialogInterface.BUTTON_NEUTRAL, "丢弃");
    assertSame(original, desk.pending(mention));
    assertEquals(0, host.opened);
    host.selected = mention.owner;
    select(mention, false);
    button(DialogInterface.BUTTON_NEUTRAL, "丢弃");
    assertNull(desk.pending(mention));
  }

  @Test
  public void approvalStopsBeforeSecondPromptOnAccountSwitchOrRevocation() {
    host.nativeMode = true;
    host.selected = mention.owner;
    compose("仅限工作账号");
    Desk.Draft original = desk.pending(mention);
    select(mention, false);
    host.selected = reply.owner;
    button(DialogInterface.BUTTON_POSITIVE, "审核通过");
    AlertDialog latest = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(latest == null || !latest.isShowing());
    assertSame(original, desk.pending(mention));
    host.selected = mention.owner;
    select(mention, false);
    desk.level(mention, Guard.Level.READ);
    button(DialogInterface.BUTTON_POSITIVE, "审核通过");
    latest = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(latest == null || !latest.isShowing());
    assertNull(desk.pending(mention));
    assertEquals(0, host.opened);
  }

  @Test
  public void approvalRequiresFreshReviewForReplacementWithIdenticalText() {
    host.nativeMode = true;
    compose("相同文字的新草稿");
    select(mention, false);
    assertTrue(desk.propose(mention, "相同文字的新草稿"));
    Desk.Draft replacement = desk.pending(mention);
    button(DialogInterface.BUTTON_POSITIVE, "审核通过");
    AlertDialog latest = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(latest == null || !latest.isShowing());
    assertSame(replacement, desk.pending(mention));
    select(mention, false);
    button(DialogInterface.BUTTON_POSITIVE, "审核通过");
    assertEquals(0, host.opened);
    button(DialogInterface.BUTTON_POSITIVE, "填入编辑器");
    assertEquals(1, host.opened);
    assertSame(mention, host.target);
    assertEquals(replacement.text, host.draft);
    assertNull(desk.pending(mention));
  }

  @Test
  public void approvalRequiresSeparateHandoffAndNeverReplacesAnExistingDraft() {
    host.nativeMode = true;
    compose("同意后还需要手动填入");
    select(mention, false);
    button(DialogInterface.BUTTON_POSITIVE, "审核通过");
    assertEquals(0, host.opened);
    TextView warning = modal().findViewById(android.R.id.message);
    assertTrue(warning.getText().toString().contains("同步到其他设备"));
    assertTrue(warning.getText().toString().contains("联网生成链接预览"));
    assertTrue(warning.getText().toString().contains("手动发送"));
    button(DialogInterface.BUTTON_NEGATIVE, "暂不填入");
    assertEquals(0, host.opened);
    assertNotNull(desk.pending(mention));
    select(mention, false);
    button(DialogInterface.BUTTON_POSITIVE, "审核通过");
    host.conflict = true;
    button(DialogInterface.BUTTON_POSITIVE, "填入编辑器");
    assertEquals(0, host.opened);
    assertNotNull(desk.pending(mention));
    host.conflict = false;
    select(mention, false);
    button(DialogInterface.BUTTON_POSITIVE, "审核通过");
    button(DialogInterface.BUTTON_POSITIVE, "填入编辑器");
    assertEquals(1, host.opened);
    assertNull(desk.pending(mention));
  }

  @Test
  public void dismissedSecondApprovalCannotDeliverQueuedHandoff() {
    host.nativeMode = true;
    compose("保留在待办");
    Desk.Draft original = desk.pending(mention);
    select(mention, false);
    button(DialogInterface.BUTTON_POSITIVE, "审核通过");
    AlertDialog confirm = modal();
    TextView fill = confirm.getButton(DialogInterface.BUTTON_POSITIVE);
    assertEquals("填入编辑器", fill.getText().toString());
    assertTrue(fill.performClick());
    board.dismissOverlay();
    settle();
    assertFalse(confirm.isShowing());
    assertSame(original, desk.pending(mention));
    assertEquals(0, host.opened);
  }

  @Test
  public void approvalHandsOffOnlyOnceAndFailedOpenKeepsDraft() {
    compose("周五提交报价");
    assertFalse(prefs.getAll().containsValue("周五提交报价"));
    host.accept = false;
    select(mention, false);
    button(DialogInterface.BUTTON_POSITIVE, "填入编辑器");
    assertEquals(1, host.opened);
    assertNotNull(desk.pending(mention));
    host.accept = true;
    select(mention, false);
    button(DialogInterface.BUTTON_POSITIVE, "填入编辑器");
    assertEquals(2, host.opened);
    assertSame(mention, host.target);
    assertEquals("周五提交报价", host.draft);
    assertNull(desk.pending(mention));
    rows();
  }

  @Test
  public void revokePermissionCanBeCancelledAndReportSkipsMissingChats() {
    compose("保留到确认");
    tap("权限");
    select(mention, false);
    choose("关闭");
    button(DialogInterface.BUTTON_NEGATIVE, "取消");
    assertNotNull(desk.pending(mention));
    assertEquals(Guard.Level.REVIEW, desk.level(mention));
    select(mention, false);
    choose("关闭");
    button(DialogInterface.BUTTON_POSITIVE, "确认");
    assertNull(desk.pending(mention));
    assertEquals(Guard.Level.OFF, desk.level(mention));
    assertEquals(Guard.Level.READ, desk.level(reply));
    assertEquals(0, host.opened);
    tap("简报");
    rows(reply, read);
    assertEquals(1, desk.count(0).excludedChats());
    assertEquals(1, desk.count(0).missingChats());
    assertEquals(4, desk.count(0).unreadCount());
    statistic("未读消息", 4);
    statistic("提及我", 0);
    statistic("静音聊天", 0);
    tap("选择参与简报的聊天");
    rows(mention, reply, read, missing);
  }

  @Test
  public void batchRequiresTheLiveAccountEvenBeforeTheDeskRefreshes() {
    host.selected = mention.owner;
    desk.replace(Arrays.asList(mention, reply, read), mention.owner);
    board.changed();
    settle();
    select(mention, true);
    choose("多选整理待办");
    select(read, false);
    host.selected = reply.owner;
    tap("添加待办");
    assertFalse(desk.marked(mention) || desk.marked(read));
    assertNull(find(board, View.class, "取消多选"));

    host.selected = mention.owner;
    select(mention, true);
    choose("多选整理待办");
    select(read, false);
    tap("添加待办");
    assertTrue(desk.marked(mention) && desk.marked(read));
    host.selected = reply.owner;
    tap("撤销");
    assertTrue(desk.marked(mention) && desk.marked(read));
    assertTrue(ShadowToast.getTextOfLatestToast().toString().contains("切换到原账号"));
    host.selected = mention.owner;
    tap("撤销");
    assertFalse(desk.marked(mention) || desk.marked(read) || desk.marked(reply));
    assertNull(find(board, View.class, "撤销"));
  }

  @Test
  public void batchExplainsTheSwitchAndKeepsTheOriginalSelection() {
    host.selected = mention.owner;
    desk.replace(Arrays.asList(mention, reply, read), mention.owner);
    board.changed();
    settle();
    select(mention, true);
    choose("多选整理待办");
    select(reply, false);
    assertEquals("请先在客户端切换到此账号，再整理待办", ShadowToast.getTextOfLatestToast().toString());
    assertNotNull(find(board, TextView.class, "已选 1"));
    tap("添加待办");
    assertTrue(desk.marked(mention));
    assertFalse(desk.marked(reply));
    assertEquals(0, host.opened);
  }

  @Test
  public void batchChangesOnlySameAccountAndUndoSkipsLaterManualEdits() {
    select(mention, true);
    choose("多选整理待办");
    select(reply, false);
    assertNotNull(find(board, TextView.class, "已选 1"));
    select(read, false);
    assertNotNull(find(board, TextView.class, "已选 2"));
    tap("添加待办");
    assertTrue(desk.marked(mention) && desk.marked(read));
    assertFalse(desk.marked(reply));
    assertEquals(0, host.opened);
    assertNotNull(find(board, TextView.class, "已添加 2 项"));
    desk.toggle(mention);
    tap("撤销");
    assertFalse(desk.marked(mention) || desk.marked(read));
    assertNotNull(find(board, TextView.class, "已撤销 1 项 · 跳过 1"));
    assertNull(find(board, TextView.class, "撤销"));
    assertEquals(9, mention.unread);
  }

  @Test
  public void passiveUpdatesKeepTypedTextForSameIdentityButRejectARenamedChat() {
    desk.level(mention, Guard.Level.REVIEW);
    select(mention, true);
    choose("起草回复");
    EditText edit = find(modal().getWindow().getDecorView(), EditText.class, null);
    edit.setText("仍然有效");
    Chat fresh = new Chat(1, 0, 7, 12, "工作", "项目组", "更新了", 11, 1, false, true, 100, true);
    assertTrue(desk.update(Arrays.asList(fresh, reply, read), 0));
    board.changed();
    settle();
    button(DialogInterface.BUTTON_POSITIVE, "提交审核");
    assertEquals("仍然有效", desk.pending(fresh).text);
    assertSame(fresh, desk.pending(fresh).target);
    desk.discard(desk.pending(fresh));
    tap("收件箱");
    select(fresh, true);
    choose("起草回复");
    EditText second = find(modal().getWindow().getDecorView(), EditText.class, null);
    second.setText("不交给其他聊天");
    Chat renamed = new Chat(1, 0, 7, 13, "工作", "名字已变", "", 1, 0, false, true, 111, true);
    assertTrue(desk.update(Arrays.asList(renamed, reply), 0));
    board.changed();
    settle();
    button(DialogInterface.BUTTON_POSITIVE, "提交审核");
    assertTrue(modal().isShowing());
    assertNull(desk.pending(renamed));
    assertEquals(0, host.opened);
  }

  @Test
  public void refreshInvalidatingSelectionRestoresActiveSearch() {
    tap("搜索聊天");
    EditText input = find(board, EditText.class, null);
    input.setText("项目");
    settle();
    rows(mention);
    select(mention, true);
    choose("多选整理待办");
    assertNotNull(find(board, TextView.class, "已选 1"));
    assertNull(find(board, EditText.class, null));

    // An unrelated removal preserves the selected row and the toolbar.
    assertTrue(desk.update(Arrays.asList(mention, reply, read), 0));
    board.changed();
    settle();
    assertNotNull(find(board, TextView.class, "已选 1"));
    assertNull(find(board, EditText.class, null));

    // Same chat identity, new last message. Selection is now stale.
    Chat fresh = new Chat(1, 0, 7, 8, "工作", "项目组", "新报价", 10, 2, false, true, 8, true);
    assertTrue(desk.update(Arrays.asList(fresh, reply, read), 0));
    board.changed();
    settle();
    assertNull(find(board, TextView.class, "已选 1"));
    assertNull(find(board, View.class, "取消多选"));
    assertSame(input, find(board, EditText.class, null));
    assertEquals("项目", input.getText().toString());
    rows(fresh);
    assertFalse(desk.marked(fresh));
    tap("关闭搜索");
    rows(fresh, reply, read);
  }

  @Test
  public void resumeAfterDismissingSelectionRestoresSearch() {
    tap("搜索聊天");
    find(board, EditText.class, null).setText("项目");
    settle();
    select(mention, true);
    choose("多选整理待办");
    assertNotNull(find(board, TextView.class, "已选 1"));
    board.dismissOverlay();
    board.changed();
    settle();
    assertNull(find(board, View.class, "取消多选"));
    assertNotNull(find(board, View.class, "关闭搜索"));
    rows(mention);
    assertFalse(desk.marked(mention));
  }

  @Test
  public void selectionDoesNotTransferToReusedAccountSlot() {
    select(mention, true);
    choose("多选整理待办");
    Chat other = new Chat(70, 0, 7, 1, "工作", "项目组", "确认报价", 9, 2, false, true, 1, true);
    desk.update(Arrays.asList(other, reply), 70);
    board.changed();
    settle();
    assertNull(find(board, TextView.class, "已选 1"));
    assertFalse(desk.marked(other));
    assertFalse(desk.marked(mention));
  }

  @Test
  public void batchCancelAndCompletionLeaveApprovalAlone() {
    desk.level(mention, Guard.Level.REVIEW);
    assertTrue(desk.propose(mention, "保留审批"));
    desk.toggle(mention);
    desk.toggle(read);
    tap("待办");
    select(read, true);
    choose("多选整理待办");
    assertTrue(board.back(false));
    assertTrue(board.back(true));
    assertTrue(desk.marked(read));
    select(read, true);
    choose("多选整理待办");
    select(mention, false);
    tap("完成待办");
    assertFalse(desk.marked(read));
    assertFalse(desk.marked(mention));
    assertEquals("保留审批", desk.pending(mention).text);
    rows(mention);
    tap("撤销");
    rows(mention, read);
    assertTrue(desk.marked(read) && desk.marked(mention));
    assertEquals(0, host.opened);
  }

  @Test
  public void archiveReportHasNoFalseUnreadAndJumpsByOriginalRow() throws Exception {
    String json =
        "{\"chats\":{\"list\":[{\"id\":40,\"name\":\"甲\",\"messages\":["
            + "{\"id\":8,\"type\":\"message\",\"from\":\"柳\",\"text\":\"较早消息\",\"date_unixtime\":1700000000},"
            + "{\"id\":9,\"type\":\"message\",\"from\":\"柳\",\"text\":\"较晚消息\",\"date_unixtime\":1700172800}]},"
            + "{\"id\":41,\"name\":\"乙\",\"messages\":[{\"id\":8,\"type\":\"message\",\"text\":\"未授权消息\",\"date_unixtime\":1700172800}]}]}}";
    ExportReader.Result result =
        ExportReader.read(
            new java.io.ByteArrayInputStream(
                json.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    LocalArchive archive = new LocalArchive(controller.get(), result, false, () -> {});
    desk = archive.model();
    board = new Board(controller.get(), desk, archive, false);
    controller.get().setContentView(board);
    settle();
    list = find(board, ListView.class, null);
    Chat a = desk.chats().get(0);
    tap("简报");
    rows();
    assertNotNull(find(board, TextView.class, "选择参与简报的聊天"));
    desk.level(a, Guard.Level.READ);
    board.changed();
    settle();
    rows(a);
    statistic("文字消息", 1);
    statistic("当日聊天", 1);
    statistic("待办聊天", 0);
    assertNull(find(board, TextView.class, "未读消息"));
    assertNull(find(board, TextView.class, "整理未读"));
    assertNotNull(find(board, TextView.class, "柳  较晚消息"));
    assertNull(find(board, TextView.class, "未授权消息"));
    tap("上一天有记录的日期");
    assertNotNull(find(board, TextView.class, "柳  较早消息"));
    assertNull(find(board, TextView.class, "柳  较晚消息"));
    select(a, false);
    android.app.Dialog window = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    assertNotNull(find(window.getWindow().getDecorView(), TextView.class, "1 / 2 条消息"));
    window.dismiss();
    settle();
    tap("选择简报日期");
    assertEquals(2, modal().getListView().getCount());
    modal().dismiss();
    settle();
    tap("下一天有记录的日期");
    assertNotNull(find(board, TextView.class, "柳  较晚消息"));
    desk.level(a, Guard.Level.OFF);
    board.changed();
    settle();
    rows();
    assertNull(find(board, TextView.class, "柳  较晚消息"));
    archive.dismiss();
  }

  @Test
  public void reportShowsAllThreeCountsInsideTheirOwnColumns() {
    tap("简报");
    rows(mention, reply, read);
    statistic("未读消息", 13);
    statistic("提及我", 2);
    statistic("静音聊天", 1);
  }

  @Test public void nativeMenuOrderAndBlackBordersInBothThemes() {
    Activity context = controller.get();
    for (boolean dark : new boolean[]{false,true}) {
      java.util.List<NativeMenu.Area> opened = new java.util.ArrayList<>();
      ViewGroup menu = (ViewGroup) NativeMenu.entries(context, dark, opened::add);
      context.setContentView(menu);
      assertEquals(2,menu.getChildCount());
      int width = Math.round(188 * context.getResources().getDisplayMetrics().density);
      menu.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
      menu.layout(0,0,width,menu.getMeasuredHeight());
      android.graphics.Bitmap pixels=android.graphics.Bitmap.createBitmap(width,menu.getHeight(),
          android.graphics.Bitmap.Config.ARGB_8888);
      menu.draw(new android.graphics.Canvas(pixels));
      for (int i=0;i<2;i++) {
        TextView button = (TextView) menu.getChildAt(i);
        assertEquals(i==0 ? "增强功能" : "AI", button.getText().toString());
        assertTrue(button.isClickable());
        assertFalse(button.getText().length()==0);
        int middle = (button.getTop()+button.getBottom())/2;
        int thickness = Math.round(3 * context.getResources().getDisplayMetrics().density);
        for (int x=0;x<thickness;x++) {
          assertEquals(android.graphics.Color.BLACK, pixels.getPixel(button.getLeft()+x,middle));
          assertEquals(android.graphics.Color.BLACK, pixels.getPixel(button.getRight()-1-x,middle));
        }
        assertTrue(button.performClick());
      }
      assertEquals(Arrays.asList(NativeMenu.Area.EXTRAS,NativeMenu.Area.AI),opened);
      pixels.recycle();
    }
  }

  @Test public void consoleOffBlocksStaleClickAndKeepsManualFeatures() {
    Activity c = controller.get();
    c.getSharedPreferences("illgram-menu", 0).edit().clear().commit();
    java.util.List<NativeMenu.Target> actions = new java.util.ArrayList<>();
    View ai=NativeMenu.panel(c, NativeMenu.Area.AI, true, actions::add);
    c.setContentView(ai);
    android.widget.Switch toggle=find(ai,android.widget.Switch.class,"AI 控制台");
    assertFalse(toggle.isChecked());
    assertNull(find(ai,TextView.class,"逐个授权聊天"));
    toggle.performClick();
    find(ai,TextView.class,"跨账号筛选聊天").performClick();
    TextView old=find(ai,TextView.class,"逐个授权聊天");
    old.performClick();
    find(ai,TextView.class,"待我审核的回复").performClick();
    View second=NativeMenu.panel(c,NativeMenu.Area.AI,false,actions::add);
    c.setContentView(second);
    android.widget.Switch restored=find(second,android.widget.Switch.class,"AI 控制台");
    assertTrue(restored.isChecked());
    restored.performClick();
    old.performClick();
    assertEquals(Arrays.asList(NativeMenu.Target.ACCOUNTS,NativeMenu.Target.PERMISSIONS,NativeMenu.Target.REVIEW),actions);
    View extras=NativeMenu.panel(c,NativeMenu.Area.EXTRAS,false,actions::add);
    c.setContentView(extras);
    assertTrue(SettingsRegistry.TODO.matches("消息变待办提醒"));
    assertTrue(SettingsRegistry.TODO.matches("Message reminders"));
    for (String name : new String[]{"收件箱","本机快搜聊天","今日待回复汇总","轻点消息设待办","打开导出的聊天"})
      assertTrue(find(extras,TextView.class,name).performClick());
    assertEquals(Arrays.asList(NativeMenu.Target.INBOX,NativeMenu.Target.SEARCH,
        NativeMenu.Target.REPORT,NativeMenu.Target.TODO,NativeMenu.Target.ARCHIVE),actions.subList(3,8));
    assertFalse(NativeMenu.hidePreviews(c));
    find(extras,android.widget.Switch.class,"防偷看消息预览").performClick();
    assertTrue(NativeMenu.hidePreviews(c));
    assertFalse(restored.isChecked());
    c.getSharedPreferences("illgram-menu", 0).edit().clear().commit();
  }

  @Test public void menuAccountFilterDoesNotSwitchLoginAndPreviewsRespectManualSetting() {
    board.openSection(NativeMenu.Target.ACCOUNTS);
    settle();
    AlertDialog picker=ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(picker.isShowing());
    assertEquals(3,picker.getListView().getCount());
    picker.dismiss();
    host.hidden=true;
    board.changed();
    settle();
    assertNotNull(find(board,TextView.class,"已隐藏预览"));
    assertNull(find(board,TextView.class,mention.preview));
    host.hidden=false;
    board.changed();
    settle();
    assertNotNull(find(board,TextView.class,mention.preview));
    assertEquals(0,host.opened);
  }

  @Test public void menuTargetsDispatchWithoutAutomaticChatOpenOrFileRead() {
    board.openSection(NativeMenu.Target.SEARCH);
    settle();
    assertNotNull(find(board,android.widget.EditText.class,null));
    board.openSection(NativeMenu.Target.REPORT);
    settle();
    assertNull(find(board,android.widget.EditText.class,null));
    board.openSection(NativeMenu.Target.PERMISSIONS);
    settle();
    assertNotNull(find(board,TextView.class,"只读"));
    board.openSection(NativeMenu.Target.REVIEW);
    settle();
    assertNotNull(find(board,TextView.class,"暂时没有待办"));
    board.openSection(NativeMenu.Target.INBOX);
    settle();
    assertEquals(0,host.opened);
    assertEquals(0,host.originals);
  }
}
