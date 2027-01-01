// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.fluxgram.core.DraftBook;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w320dp-h568dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class ReplyTemplatesTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  private ActivityController<Activity> controller;
  private AlertDialog form, picker;
  private EditText editor;
  private File root;
  private SecretKey key;
  private DraftFiles files;
  private boolean valid = true;

  @Before
  public void openForm() throws Exception {
    controller = Robolectric.buildActivity(Activity.class).setup();
    editor = new EditText(controller.get());
    Board.privateInput(editor);
    form = new AlertDialog.Builder(controller.get()).setView(editor).create();
    form.show();
    ShadowLooper.idleMainLooper();
    root = tmp.newFolder();
    key = KeyGenerator.getInstance("AES").generateKey();
    files = new DraftFiles(root, key);
  }

  @After
  public void close() {
    form.dismiss();
    ShadowLooper.idleMainLooper();
    controller.close();
  }

  private void open(long owner, DraftBook.Storage storage) {
    if (picker != null) picker.dismiss();
    ReplyTemplates.show(controller.get(), owner == 7, owner, editor, () -> valid, storage);
    ShadowLooper.idleMainLooper();
    picker = ShadowAlertDialog.getLatestAlertDialog();
    assertNotSame(form, picker);
    assertTrue(picker.isShowing());
    assertNotEquals(
        0, picker.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
  }

  private static View find(View root, String text) {
    if (root instanceof TextView && text.contentEquals(((TextView) root).getText())) return root;
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = find(group.getChildAt(i), text);
        if (found != null) return found;
      }
    }
    return null;
  }

  private View find(String label) {
    return find(picker.getWindow().getDecorView(), label);
  }

  private void tap(String label) {
    View view = find(label);
    assertNotNull(label, view);
    assertTrue(label, view.performClick());
    ShadowLooper.idleMainLooper();
  }

  private void save(String text) {
    editor.setText(text);
    tap("保存当前输入为模板");
    assertNotNull(find("已保存到本机"));
  }

  private static String repeated(int length) {
    char[] value = new char[length];
    Arrays.fill(value, '请');
    return new String(value);
  }

  @Test
  public void savesOnlyOnRequestAndReopensInSameAccountWithoutOverwritingSelection()
      throws Exception {
    String text = "明天回复 🐾\n{姓名}  ";
    editor.setText(text);
    open(7, files);
    assertEquals(0, root.listFiles().length);
    save(text);
    assertEquals(1, root.listFiles().length);
    byte[] disk = Files.readAllBytes(root.listFiles()[0].toPath());
    assertFalse(new String(disk, StandardCharsets.UTF_8).contains("明天回复"));
    open(8, files);
    assertNull(find(text));
    save("其他账号");
    open(7, new DraftFiles(root, key));
    assertNull(find("其他账号"));
    editor.setText("今天好");
    editor.setSelection(1, 2);
    tap(text);
    assertEquals("今天" + text + "好", editor.getText().toString());
    assertEquals(2 + text.length(), editor.getSelectionStart());
    assertFalse(picker.isShowing());
    assertTrue(form.isShowing());
  }

  @Test
  public void refusesBlankDuplicateAndOversizeAndFillsBoundedEncryptedRecord() {
    open(7, files);
    editor.setText(" \n ");
    tap("保存当前输入为模板");
    assertNotNull(find("请先输入回复内容"));
    editor.setText(repeated(513));
    tap("保存当前输入为模板");
    assertNotNull(find("模板过长，请缩短后再保存"));
    String base = repeated(511);
    save(base + "零");
    tap("保存当前输入为模板");
    assertNotNull(find("这条模板已经保存过了"));
    for (int i = 1; i <= 9; i++) save(base + (char) ('一' + i));
    editor.setText("额外内容");
    tap("保存当前输入为模板");
    assertNotNull(find("模板已满，请先删除一条"));
    open(7, new DraftFiles(root, key));
    assertNotNull(find(base + "零"));
    assertNull(find("额外内容"));
  }

  @Test
  public void insertionInsideSurrogatePairKeepsOriginalCharacterIntact() {
    open(7, files);
    save("回复");
    editor.setText("头😀尾");
    editor.setSelection(2);
    tap("回复");
    assertEquals("头😀回复尾", editor.getText().toString());
    assertEquals("头😀回复".length(), editor.getSelectionStart());
  }

  @Test
  public void lengthFilterNeverTruncatesAnInsertionOrDeletesSelection() {
    open(7, files);
    save("待确认");
    editor.setText("头尾");
    editor.setSelection(0, 2);
    editor.setFilters(new InputFilter[] {new InputFilter.LengthFilter(4)});
    tap("待确认");
    assertEquals("头尾", editor.getText().toString());
    assertEquals(0, editor.getSelectionStart());
    assertEquals(2, editor.getSelectionEnd());
    assertNotNull(find("输入框无法完整插入模板，已保留原文"));
    editor.setFilters(new InputFilter[0]);
    editor.setText(repeated(4095));
    tap("待确认");
    assertEquals(repeated(4095), editor.getText().toString());
    assertTrue(picker.isShowing());
  }

  @Test
  public void deleteAndClearRequireConfirmationAndLeaveDraftAndOtherOwnerIntact() throws Exception {
    byte[] draft = {42, 43};
    String draftKey = DraftBook.key(7, 12, 0);
    files.write(draftKey, draft);
    open(8, files);
    save("乙账号");
    open(7, files);
    save("第一条");
    save("第二条");
    assertNull(find("删除第 1 条"));
    assertNull(find("清空本账号模板"));
    tap("管理模板");
    assertNotNull(find("删除第 1 条"));
    tap("返回模板");
    assertNull(find("删除第 1 条"));
    tap("管理模板");
    tap("删除第 1 条");
    tap("取消");
    assertNotNull(find("第二条"));
    tap("管理模板");
    tap("删除第 1 条");
    tap("确认删除");
    assertNull(find("第二条"));
    assertNotNull(find("第一条"));
    save("第三条");
    tap("管理模板");
    tap("清空本账号模板");
    tap("取消");
    assertNotNull(find("第三条"));
    tap("管理模板");
    tap("清空本账号模板");
    tap("确认清空");
    assertEquals("第三条", editor.getText().toString());
    open(7, files);
    assertNull(find("第三条"));
    assertNull(find("第一条"));
    open(8, files);
    assertNotNull(find("乙账号"));
    assertArrayEquals(draft, files.read(draftKey));
  }

  @Test
  public void detachingEditorClosesPickerAndInvalidatesOldActions() {
    open(7, files);
    save("旧模板");
    editor.setText("正在编辑");
    View oldInsert = find("旧模板"), oldSave = find("保存当前输入为模板");
    form.dismiss();
    ShadowLooper.idleMainLooper();
    assertFalse(picker.isShowing());
    oldInsert.performClick();
    oldSave.performClick();
    assertEquals("正在编辑", editor.getText().toString());
    form.show();
    ShadowLooper.idleMainLooper();
    open(7, files);
    assertNull(find("正在编辑"));
    tap("管理模板");
    tap("删除第 1 条");
    View oldDelete = find("确认删除");
    form.dismiss();
    ShadowLooper.idleMainLooper();
    assertFalse(picker.isShowing());
    oldDelete.performClick();
    assertEquals(1, root.listFiles().length);
  }

  @Test
  public void revokedAccessRefusesEntryInsertSaveAndConfirmedDeletion() {
    valid = false;
    ReplyTemplates.show(controller.get(), false, 7, editor, () -> valid);
    assertSame(form, ShadowAlertDialog.getLatestAlertDialog());
    valid = true;
    open(7, files);
    save("原模板");
    editor.setText("新草稿");
    valid = false;
    tap("原模板");
    assertFalse(picker.isShowing());
    assertEquals("新草稿", editor.getText().toString());
    valid = true;
    open(7, files);
    valid = false;
    tap("保存当前输入为模板");
    assertFalse(picker.isShowing());
    valid = true;
    open(7, files);
    assertNull(find("新草稿"));
    tap("管理模板");
    tap("删除第 1 条");
    valid = false;
    tap("确认删除");
    assertFalse(picker.isShowing());
    valid = true;
    open(7, files);
    assertNotNull(find("原模板"));
  }

  @Test
  public void staleFormCannotDeleteAChangedList() {
    open(7, files);
    save("旧模板");
    tap("管理模板");
    tap("删除第 1 条");
    AlertDialog earlier = picker;
    picker = null;
    open(7, files);
    save("来自另一个窗口");
    picker.dismiss();
    picker = earlier;
    tap("确认删除");
    assertNotNull(find("模板列表已更新，请重新选择"));
    assertNotNull(find("来自另一个窗口"));
    assertNotNull(find("旧模板"));
  }

  @Test
  public void diskFailureIsVisibleAndUnreadableRecordIsNotReplaced() throws Exception {
    DraftBook.Storage broken =
        new DraftBook.Storage() {
          public byte[] read(String id) {
            return null;
          }

          public void write(String id, byte[] data) throws IOException {
            throw new IOException();
          }

          public void remove(String id) {
            fail();
          }
        };
    open(7, broken);
    editor.setText("不能丢失");
    tap("保存当前输入为模板");
    assertNotNull(find("无法确认保存结果，请检查本机存储后重试"));
    assertNull(find("已保存到本机"));
    assertEquals("不能丢失", editor.getText().toString());
    open(7, files);
    save("加密记录");
    open(7, new DraftFiles(root, KeyGenerator.getInstance("AES").generateKey()));
    assertNull(find("保存当前输入为模板"));
    assertNotNull(find("无法读取本机模板，请检查设备存储或密钥"));
    open(7, files);
    assertNotNull(find("加密记录"));
  }

  private static final class Keys implements DraftFiles.KeySource {
    SecretKey value;
    boolean broken;

    public SecretKey find() throws IOException {
      if (broken) throw new IOException("合成的密钥库故障");
      return value;
    }

    public SecretKey create() throws java.security.GeneralSecurityException {
      return value = KeyGenerator.getInstance("AES").generateKey();
    }
  }

  @Test
  public void missingKeyOffersFreshStartForOneAccount() throws Exception {
    Keys shared = new Keys(), first = new Keys(), second = new Keys();
    File oldRoot = tmp.newFolder();
    DraftFiles old = new DraftFiles(shared, oldRoot);
    TemplateFiles a = new TemplateFiles(old, new DraftFiles(first, tmp.newFolder()));
    TemplateFiles b = new TemplateFiles(old, new DraftFiles(second, tmp.newFolder()));
    open(7, a);
    save("甲的旧模板");
    open(8, b);
    save("乙的旧模板");
    assertNull("平时继续使用旧库", first.value);

    shared.broken = true;
    open(7, a);
    assertNotNull(find("重试"));
    assertNull("暂时故障不提供删除", find("删除旧模板并重新开始"));

    shared.broken = false;
    SecretKey kept = shared.value;
    shared.value = null;
    open(7, a);
    tap("删除旧模板并重新开始");
    tap("取消");
    assertTrue(old.contains(ReplyTemplates.key(7)));
    tap("删除旧模板并重新开始");
    tap("确认删除");
    assertFalse(old.contains(ReplyTemplates.key(7)));
    assertTrue("不影响其他账号", old.contains(ReplyTemplates.key(8)));
    save("甲的新模板");
    open(7, a);
    assertNotNull(find("甲的新模板"));

    shared.value = kept;
    open(8, b);
    assertNotNull("密钥恢复后乙的旧模板仍可用", find("乙的旧模板"));
    open(7, a);
    assertNotNull(find("甲的新模板"));
  }

  @Test
  public void accountWithoutTemplatesWorksWhenSharedKeyIsMissing() throws Exception {
    Keys shared = new Keys(), mine = new Keys();
    DraftFiles old = new DraftFiles(shared, tmp.newFolder());
    old.write(ReplyTemplates.key(9), new byte[] {1});
    shared.value = null;
    TemplateFiles store = new TemplateFiles(old, new DraftFiles(mine, tmp.newFolder()));
    open(7, store);
    save("没有旧模板也能保存");
    open(7, store);
    assertNotNull(find("没有旧模板也能保存"));
    mine.value = null;
    open(7, store);
    tap("删除旧模板并重新开始");
    tap("确认删除");
    save("新库丢钥后再次开始");
    assertTrue(old.contains(ReplyTemplates.key(9)));
  }
}
