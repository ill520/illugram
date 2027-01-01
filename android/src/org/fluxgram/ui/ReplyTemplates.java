// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.*;
import java.util.ArrayList;
import java.util.List;
import org.fluxgram.core.DraftBook;

/** Local, literal snippets. The calling compose form owns the lifetime and the review action. */
public final class ReplyTemplates implements View.OnAttachStateChangeListener {
  /** Revalidate the live account and drafting permission when the user acts. */
  public interface Valid {
    boolean active();
  }

  // Modified UTF-8 takes at most three bytes per UTF-16 unit, plus two bytes per string.
  private static final int COUNT = 10, LENGTH = 512;
  private final Context context;
  private final String key;
  private final EditText editor;
  private final Valid valid;
  private final DraftBook.Storage storage;
  private final AlertDialog dialog;
  private final ScrollView scroll;
  private final LinearLayout body;
  private final int accent, danger, secondary;
  private final boolean dark;
  private List<String> items;

  public static void show(Context context, boolean dark, long owner, EditText editor) {
    show(context, dark, owner, editor, () -> true);
  }

  public static void show(Context context, boolean dark, long owner, EditText editor, Valid valid) {
    show(context, dark, owner, editor, valid, new TemplateFiles(context, key(owner)));
  }

  static void show(
      Context context,
      boolean dark,
      long owner,
      EditText editor,
      Valid valid,
      DraftBook.Storage storage) {
    if (owner == 0 || !editor.isAttachedToWindow() || !editor.isShown()) return;
    new ReplyTemplates(context, dark, owner, editor, valid, storage).open();
  }

  static String key(long owner) {
    return "reply-templates/v1/" + owner;
  }

  private ReplyTemplates(
      Context context,
      boolean dark,
      long owner,
      EditText editor,
      Valid valid,
      DraftBook.Storage storage) {
    this.context = context;
    this.dark = dark;
    secondary = dark ? 0xffaabaca : 0xff586c7c;
    this.editor = editor;
    this.valid = valid;
    this.storage = storage;
    key = key(owner);
    accent = dark ? 0xff80ccff : 0xff126ca7;
    danger = dark ? 0xffff9999 : 0xffad3030;
    AlertDialog.Builder builder =
        new AlertDialog.Builder(
            context,
            dark
                ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert);
    scroll = new ScrollView(builder.getContext());
    scroll.setSaveFromParentEnabled(false);
    if (Build.VERSION.SDK_INT >= 26)
      scroll.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    if (Build.VERSION.SDK_INT >= 29)
      scroll.setImportantForContentCapture(
          View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
    body = new LinearLayout(builder.getContext());
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = dp(24);
    body.setPadding(pad, pad / 2, pad, pad / 2);
    scroll.addView(body);
    dialog = builder.setTitle(UiText.pick("快速回复", "Quick replies")).setView(scroll).setNegativeButton(UiText.pick("关闭", "Close"), null).create();
    dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    dialog.setOnDismissListener(d -> editor.removeOnAttachStateChangeListener(this));
  }

  private boolean active() {
    if (context instanceof Activity) {
      Activity activity = (Activity) context;
      if (activity.isFinishing() || activity.isDestroyed()) return false;
    }
    return editor.isAttachedToWindow() && editor.isShown() && editor.isEnabled() && valid.active();
  }

  private void open() {
    if (!active()) return;
    reload("");
    DialogStyle.show(dialog, dark);
    editor.addOnAttachStateChangeListener(this);
  }

  @Override
  public void onViewAttachedToWindow(View view) {}

  @Override
  public void onViewDetachedFromWindow(View view) {
    dialog.dismiss();
  }

  private int dp(int value) {
    return Math.round(value * context.getResources().getDisplayMetrics().density);
  }

  private void label(String text) {
    TextView view = new TextView(body.getContext());
    view.setTextSize(14);
    view.setTextColor(secondary);
    view.setPadding(0, dp(4), 0, dp(6));
    view.setLineSpacing(dp(2), 1);
    view.setText(text);
    view.setSaveEnabled(false);
    body.addView(view);
  }

  private void button(String label, boolean remove, Runnable action) {
    button(label, remove, false, action);
  }

  private void button(String label, boolean remove, boolean primary, Runnable action) {
    Button button = new Button(body.getContext());
    button.setAllCaps(false);
    button.setSingleLine(false);
    button.setText(label);
    button.setTextSize(15);
    button.setMinHeight(dp(48));
    button.setGravity(primary || remove ? Gravity.CENTER : Gravity.CENTER_VERTICAL | Gravity.START);
    button.setPadding(dp(14), dp(8), dp(14), dp(8));
    button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    button.setStateListAnimator(null);
    GradientDrawable fill = new GradientDrawable();
    fill.setCornerRadius(dp(12));
    fill.setColor(
        primary
            ? (dark ? 0xff76c5ff : 0xff096fb5)
            : remove ? 0x08d14551 : dark ? 0xff233f58 : 0xffe5f3ff);
    button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x280f90eb), fill, null));
    button.setTextColor(primary ? (dark ? 0xff102338 : 0xffffffff) : remove ? danger : accent);
    button.setOnClickListener(
        view -> {
          if (!dialog.isShowing() || view.getParent() != body) return;
          if (!active()) dialog.dismiss();
          else action.run();
        });
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
    params.topMargin = dp(4);
    params.bottomMargin = dp(4);
    body.addView(button, params);
  }

  private void reset(String status) {
    body.removeAllViews();
    scroll.scrollTo(0, 0);
    if (!status.isEmpty()) label(status);
  }

  private void render(String status) {
    reset(status);
    label(UiText.pick("本机保存 · ", "On device · ") + items.size() + "/" + COUNT + UiText.pick(" 条 · 每条最多 ", " templates · Up to ") + LENGTH + UiText.pick(" 字符", " characters each"));
    button(UiText.pick("保存当前输入为模板", "Save current text as template"), false, true, this::save);
    if (items.isEmpty()) {
      label(UiText.pick("先在起草框输入文字，再点上方按钮保存。", "Enter a draft, then tap the button above to save."));
      return;
    }
    label(UiText.pick("点按模板插入到光标处，已选文字会保留。", "Tap a template to insert it at the cursor. Selected text stays."));
    for (String item : items) button(item, false, () -> insert(item));
    button(UiText.pick("管理模板", "Manage templates"), false, this::manage);
  }

  private void manage() {
    reset("");
    button(UiText.pick("返回模板", "Back to templates"), false, () -> render(""));
    int number = 0;
    for (String item : items) {
      label(item);
      button(String.format(UiText.locale(), UiText.pick("删除第 %1$d 条", "Delete template %1$d"), ++number), true, () -> confirm(item));
    }
    if (items.size() > 1) button(UiText.pick("清空本账号模板", "Clear templates for this account"), true, () -> confirm(null));
  }

  private void confirm(String item) {
    reset(item == null ? UiText.pick("清空本账号全部 ", "Clear all templates for this account (") + items.size() + UiText.pick(" 条模板？", ")?") : UiText.pick("删除这条模板？", "Delete this template?"));
    if (item != null) label(item);
    button(UiText.pick("取消", "Cancel"), false, () -> render(""));
    button(
        item == null ? UiText.pick("确认清空", "Clear") : UiText.pick("确认删除", "Delete"),
        true,
        () -> {
          List<String> next = new ArrayList<>(items);
          if (item == null) next.clear();
          else next.remove(item);
          commit(next, UiText.pick("已删除", "Deleted"));
        });
  }

  private void save() {
    String value = editor.getText().toString();
    if (value.trim().isEmpty()) render(UiText.pick("请先输入回复内容", "Enter a reply first"));
    else if (value.length() > LENGTH) render(UiText.pick("模板过长，请缩短后再保存", "Template too long. Shorten it and try again."));
    else if (items.contains(value)) render(UiText.pick("这条模板已经保存过了", "Template already saved"));
    else if (items.size() >= COUNT) render(UiText.pick("模板已满，请先删除一条", "Template limit reached. Delete one first."));
    else {
      List<String> next = new ArrayList<>(items);
      next.add(0, value);
      commit(next, UiText.pick("已保存到本机", "Saved on this device"));
    }
  }

  private void insert(String item) {
    if (!current()) return;
    Editable text = editor.getText();
    int pos = Math.max(editor.getSelectionStart(), editor.getSelectionEnd());
    if (pos < 0 || pos > text.length()) pos = text.length();
    // Selection offsets are UTF-16 units. Keep a supplementary character intact.
    if (pos > 0 && pos < text.length()
        && Character.isSurrogatePair(text.charAt(pos - 1), text.charAt(pos))) pos++;
    if (text.length() + item.length() > 4096) {
      render(UiText.pick("插入后超过草稿长度限制，已保留原文", "Draft would be too long. Original text kept."));
      return;
    }
    // Board uses LengthFilter. Reject truncation before touching the real Editable.
    for (InputFilter filter : editor.getFilters()) {
      CharSequence allowed = filter.filter(item, 0, item.length(), text, pos, pos);
      if (allowed != null && !item.contentEquals(allowed)) {
        render(UiText.pick("输入框无法完整插入模板，已保留原文", "Couldn’t insert the entire template. Original text kept."));
        return;
      }
    }
    text.insert(pos, item);
    editor.setSelection(pos + item.length());
    dialog.dismiss();
  }

  private List<String> read() throws IOException {
    byte[] raw = storage.read(key);
    List<String> result = new ArrayList<>();
    if (raw == null) return result;
    try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(raw))) {
      int count = input.readUnsignedByte();
      if (count < 1 || count > COUNT) throw new IOException();
      for (int i = 0; i < count; i++) {
        String value = input.readUTF();
        if (value.trim().isEmpty() || value.length() > LENGTH || result.contains(value))
          throw new IOException();
        result.add(value);
      }
      if (input.available() != 0) throw new IOException();
      return result;
    }
  }

  private void reload(String status) {
    try {
      items = read();
      render(status);
    } catch (IOException error) {
      items = null;
      reset(status);
      if (lost()) {
        label(UiText.pick("用来解开旧模板的密钥已不存在，旧模板无法恢复。", "The key for older templates is missing. They can’t be recovered."));
        button(UiText.pick("重试", "Retry"), false, () -> reload(""));
        button(UiText.pick("删除旧模板并重新开始", "Delete older templates and start over"), true, this::confirmRestart);
        return;
      }
      label(UiText.pick("无法读取本机模板，请检查设备存储或密钥", "Can’t read templates. Check device storage and keys."));
      button(UiText.pick("重试", "Retry"), false, () -> reload(""));
    }
  }

  private boolean lost() {
    try {
      return storage instanceof TemplateFiles && ((TemplateFiles) storage).lost(key);
    } catch (IOException error) {
      return false;
    }
  }

  private void confirmRestart() {
    reset(UiText.pick("删除本账号无法读取的旧模板？删除后不能恢复，其他账号不受影响。", "Permanently delete unreadable templates for this account? Other accounts won’t change."));
    button(UiText.pick("取消", "Cancel"), false, () -> reload(""));
    button(UiText.pick("确认删除", "Delete"), true, () -> {
      try {
        ((TemplateFiles) storage).restart(key);
        reload(UiText.pick("已删除旧模板，可以重新保存", "Older templates deleted. You can save new ones."));
      } catch (IOException error) {
        reload(UiText.pick("旧模板未能删除，请稍后重试", "Couldn’t delete older templates. Try again later."));
      }
    });
  }

  // The shared UI thread serializes operations. A different form may have edited this account.
  private boolean current() {
    try {
      List<String> live = read();
      if (live.equals(items)) return true;
      items = live;
      render(UiText.pick("模板列表已更新，请重新选择", "Templates changed. Select again."));
    } catch (IOException error) {
      reload(UiText.pick("读取模板失败，操作已取消", "Can’t read templates. Action canceled."));
    }
    return false;
  }

  private void commit(List<String> next, String success) {
    if (!current()) return;
    try {
      if (next.isEmpty()) storage.remove(key);
      else {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
          output.writeByte(next.size());
          for (String item : next) output.writeUTF(item);
        }
        storage.write(key, bytes.toByteArray());
      }
      items = next;
      render(success);
    } catch (IOException error) {
      reload(UiText.pick("无法确认保存结果，请检查本机存储后重试", "Save unconfirmed. Check device storage and try again."));
    }
  }
}
