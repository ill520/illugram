// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.system.Os;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.Toast;
import it.belloworld.mercurygram.HiddenAccountHelper;
import it.belloworld.mercurygram.vault.MgVault;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.KeyStore;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.fluxgram.ui.SettingsRegistry;
import org.fluxgram.ui.UiText;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;

/** 只在当前已解锁的聊天菜单读取。本机备注不写入 Telegram 的用户、消息或联系人对象。 */
public final class IllgramLocalNotes {
  private static final String KEY = "illgram_local_notes_v1";
  private static final Executor IO = Executors.newSingleThreadExecutor();
  private static final Object BIND = new Object();
  private static volatile Editor current;

  private IllgramLocalNotes() {}

  private static Context context() { return ApplicationLoader.applicationContext; }

  private static SharedPreferences pending() {
    return context().getSharedPreferences(KEY + "_cleanup", Context.MODE_PRIVATE);
  }

  private static boolean permitted(int slot, long owner, long peer) {
    try {
      if (Build.VERSION.SDK_INT < 23 || !UserConfig.isValidAccount(slot) || owner == peer
          || ApplicationLoader.mainInterfacePaused || SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter
          || DialogObject.isEncryptedDialog(peer) || DialogObject.isFolderDialogId(peer)) return false;
      UserConfig config = UserConfig.getInstance(slot);
      if (!IllgramNoteStore.active(slot, UserConfig.selectedAccount, owner, config.getClientUserId(),
          config.isConfigLoaded() && config.isClientActivated() && (HiddenAccountHelper.isVisibleActivatedAccount(slot)
              || HiddenAccountHelper.isUnlockedHiddenAccount(slot)),
          context().getSharedPreferences("illgram-features-v1", Context.MODE_PRIVATE)
              .getBoolean(SettingsRegistry.B8_LOCALNOTES.key, false))) return false;
      MessagesController controller = MessagesController.getInstance(slot);
      if (DialogObject.isUserDialog(peer)) {
        TLRPC.User user = controller.getUser(peer);
        TLRPC.UserFull info = controller.getUserFull(peer);
        return !UserObject.isDeleted(user) && user.id == peer && !user.min && info != null && info.id == peer
            && IllgramNoteStore.eligible(peer, UserObject.isContact(user) || ContactsController.getInstance(slot).isContact(peer),
                info.note != null);
      }
      if (!DialogObject.isChatDialog(peer)) return false;
      TLRPC.Chat chat = controller.getChat(-peer);
      return chat != null && chat.id == -peer && !chat.min && !ChatObject.isKickedFromChat(chat)
          && !MgVault.isVaultDialog(slot, peer) && IllgramNoteStore.eligible(peer, false, false);
    } catch (RuntimeException unavailable) {
      return false;
    }
  }

  public static boolean available(ChatActivity page) {
    try {
      int slot = page.getCurrentAccount();
      return page.getChatMode() == ChatActivity.MODE_DEFAULT && !page.isInPreviewMode()
          && UserConfig.isValidAccount(slot)
          && permitted(slot, UserConfig.getInstance(slot).getClientUserId(), page.getDialogId());
    } catch (RuntimeException unavailable) {
      return false;
    }
  }

  private static void hint(String text) {
    Toast.makeText(context(), text, Toast.LENGTH_SHORT).show();
  }

  private static boolean foreground(ChatActivity page) {
    Activity activity = page.getParentActivity();
    return !page.isPaused() && !page.isFinished && !page.isRemovingFromStack() && activity != null
        && !activity.isFinishing() && !activity.isDestroyed() && page.getParentLayout() != null
        && page.getParentLayout().getLastFragment() == page && !page.getParentLayout().isSwipeInProgress()
        && !page.getParentLayout().isTransitionAnimationInProgress();
  }

  public static void show(ChatActivity page) {
    if (!foreground(page) || page.getVisibleDialog() != null) return;
    if (!available(page)) {
      hint(UiText.pick("聊天或账号状态已变化，请重新打开聊天。", "Chat or account changed. Reopen the chat."));
      return;
    }
    try {
      Editor editor = new Editor(page);
      synchronized (BIND) {
        if (current != null || !permitted(editor.slot, editor.owner, editor.peer)) return;
        current = editor;
      }
      if (page.getParentActivity().hasWindowFocus()) IO.execute(editor::load);
      else AndroidUtilities.runOnUIThread(() -> {
        if (editor.visible()) IO.execute(editor::load);
        else {
          if (editor.active() && foreground(page)) {
            hint(UiText.pick("请等菜单关闭后再试。", "Wait for the menu to close and try again."));
          }
          editor.close();
        }
      }, 150);
    } catch (RuntimeException failure) {
      hint(readError());
    }
  }

  private static String readError() {
    return UiText.pick("无法读取本机备注，未改动原记录。请解锁设备并检查存储后重试。", "Couldn’t read your notes. Nothing was changed. Unlock the device, check storage and try again.");
  }

  public static void dismiss(ChatActivity page) {
    Editor editor = current;
    if (editor != null && editor.page == page) editor.close();
  }

  public static void dismissAll() {
    Editor editor = current;
    if (editor != null) editor.close();
  }

  private static final class Editor {
    final ChatActivity page;
    final int slot;
    final long owner, peer;
    final SharedPreferences prefs;
    final String binding, id;
    final Vault vault;
    final IllgramNoteStore store;
    volatile boolean fresh;
    AlertDialog dialog;
    EditText input;
    boolean saving;
    volatile boolean closed;

    Editor(ChatActivity page) {
      this.page = page;
      slot = page.getCurrentAccount();
      peer = page.getDialogId();
      UserConfig config = UserConfig.getInstance(slot);
      owner = config.getClientUserId();
      prefs = config.getPreferences();
      boolean test = ConnectionsManager.getInstance(slot).isTestBackend();
      String existing = prefs.getString(KEY, null);
      fresh = existing == null && !prefs.contains(KEY);
      if (!fresh && !IllgramNoteStore.owns(existing, slot, owner, test)) throw new IllegalStateException();
      binding = fresh ? IllgramNoteStore.prefix(slot, owner, test) + UUID.randomUUID() : existing;
      id = IllgramNoteStore.vaultId(binding);
      vault = new Vault(id, this);
      store = new IllgramNoteStore(binding, vault);
    }

    boolean active() {
      try {
        return !closed && current == this && permitted(slot, owner, peer) && (fresh || !pending().contains(id))
            && (binding.equals(prefs.getString(KEY, null)) || fresh && !prefs.contains(KEY));
      } catch (RuntimeException unavailable) {
        return false;
      }
    }

    boolean visible() {
      return active() && foreground(page) && page.getCurrentAccount() == slot && page.getDialogId() == peer
          && page.getVisibleDialog() == dialog && (dialog == null ? page.getParentActivity().hasWindowFocus()
              : dialog.isShowing() && input.hasWindowFocus());
    }

    void close() {
      if (closed) return;
      closed = true;
      synchronized (BIND) {
        if (current == this) current = null;
      }
      if (input != null) {
        input.setVisibility(View.INVISIBLE);
        input.getText().clear();
      }
      if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }

    void load() {
      try {
        String text = store.read(peer, this::active);
        AndroidUtilities.runOnUIThread(() -> {
          try {
            open(text);
          } catch (RuntimeException unavailable) {
            close();
            hint(UiText.pick("无法打开备注，请重新进入聊天。", "Couldn’t open the note. Reopen the chat."));
          }
        });
      } catch (Exception unavailable) {
        AndroidUtilities.runOnUIThread(() -> {
          if (current == this && permitted(slot, owner, peer) && foreground(page)
              && page.getParentActivity().hasWindowFocus()) hint(readError());
          close();
        });
      }
    }

    void open(String text) {
      if (!visible()) { close(); return; }
      Activity activity = page.getParentActivity();
      input = new EditText(activity);
      input.setSaveEnabled(false);
      input.setSaveFromParentEnabled(false);
      input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
          | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
      input.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
      if (Build.VERSION.SDK_INT >= 26) input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
      if (Build.VERSION.SDK_INT >= 29) input.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
      input.setMinLines(3);
      input.setMaxLines(7);
      input.setGravity(Gravity.TOP | Gravity.START);
      input.setTextSize(16);
      input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, page.getResourceProvider()));
      input.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray, page.getResourceProvider()));
      int side = AndroidUtilities.dp(24), top = AndroidUtilities.dp(8);
      input.setPadding(side, top, side, top);
      input.setHint(UiText.pick("最多 500 字，清空后保存可删除", "Up to 500 characters. Clear and save to delete."));
      input.setText(text);
      input.setSelection(text.length());
      dialog = new AlertDialog.Builder(activity, page.getResourceProvider())
          .setTitle(UiText.pick("仅本机备注", "Private note on this device"))
          .setMessage(UiText.pick("只有你自己看得到。备注不上传，退出此账号时删除。", "Only you can see this. Notes stay on this device and are deleted when you log out."))
          .setView(input)
          .setNegativeButton(UiText.pick("取消", "Cancel"), (d, i) -> close())
          .setPositiveButton(UiText.pick("保存", "Save"), (d, i) -> {
            d.setDismissDialogByButtons(false);
            save(text);
          }).create();
      if (dialog.getWindow() == null) { close(); hint(readError()); return; }
      dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
      if (page.showDialog(dialog, d -> close()) != dialog || page.getVisibleDialog() != dialog || !dialog.isShowing()) {
        close();
        hint(UiText.pick("请等当前窗口关闭后再试。", "Wait for the current window to close and try again."));
        return;
      }
      input.getViewTreeObserver().addOnWindowFocusChangeListener(focused -> {
        if (!focused || !visible()) close();
      });
      input.getViewTreeObserver().addOnPreDrawListener(() -> {
        if (current != this || !foreground(page) || !active() || page.getDialogId() != peer) close();
        return true;
      });
      input.requestFocus();
    }

    void save(String old) {
      if (!visible()) { close(); return; }
      if (saving) return;
      if (input.length() > IllgramNoteStore.MAX_LENGTH) {
        input.setError(UiText.pick("请缩短到 500 字以内，部分表情占两字。", "Use up to 500 characters. Some emoji count as two."));
        return;
      }
      String value = input.getText().toString();
      saving = true;
      input.setEnabled(false);
      IO.execute(() -> {
        try {
          store.save(peer, old, value, this::active);
          AndroidUtilities.runOnUIThread(this::close);
        } catch (Exception failure) {
          // 首次密钥生成后、进入文件事务前也可能撤权。
          vault.discardNew();
          String message = failure instanceof IllgramNoteStore.Full
              ? UiText.pick("每个账号最多 500 条，请先删除一条备注。", "Each account can have 500 notes. Delete a note first.")
              : failure instanceof IllgramNoteStore.Stale
              ? UiText.pick("原备注已变化，请重新打开后再修改。", "The note changed. Reopen it before editing.")
              : UiText.pick("未能保存，请检查设备存储后重试。", "Couldn’t save. Check device storage and try again.");
          AndroidUtilities.runOnUIThread(() -> {
            if (!visible()) { close(); return; }
            saving = false;
            input.setEnabled(true);
            input.setError(message);
          });
        }
      });
    }
  }

  private static String checkedId(String id) {
    if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException();
    return id;
  }

  /** 文件名、密钥别名和待清理队列只使用每次登录的随机库号。 */
  private static final class Vault implements IllgramNoteStore.Backend {
    final String id, alias;
    final Editor editor;
    private boolean generated;

    Vault(String id, Editor editor) {
      this.id = checkedId(id);
      this.alias = KEY + "." + id;
      this.editor = editor;
    }

    private File file(String suffix) throws IOException {
      File root = context().getNoBackupFilesDir();
      if (root == null || !root.isDirectory()) throw new IOException();
      File result = new File(root, alias + suffix);
      if (!result.getCanonicalFile().equals(new File(root.getCanonicalFile(), result.getName()))) throw new IOException();
      return result;
    }

    @Override public byte[] read() throws Exception {
      File file = file(".bin");
      if (editor.fresh) {
        if (pending().contains(id) || file.exists() || file(".tmp").exists()) throw new IOException();
        return null;
      }
      try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
        long size = file.length();
        if (size <= 0 || size > IllgramNoteStore.MAX_BYTES) throw new IOException();
        byte[] bytes = new byte[(int) size];
        in.readFully(bytes);
        if (in.read() != -1) throw new IOException();
        return bytes;
      }
    }

    private KeyStore keys() throws Exception {
      KeyStore store = KeyStore.getInstance("AndroidKeyStore");
      store.load(null);
      return store;
    }

    @Override public SecretKey key(boolean create) throws Exception {
      KeyStore store = keys();
      java.security.Key key = store.getKey(alias, null);
      if (key instanceof SecretKey && !create) return (SecretKey) key;
      if (!create || !editor.fresh || key != null || store.containsAlias(alias)) throw new IOException();
      KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
      generator.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setKeySize(256).build());
      SecretKey created = generator.generateKey();
      generated = true;
      return created;
    }

    @Override public void replace(byte[] bytes) throws Exception {
      File tmp = file(".tmp"), target = file(".bin");
      IllgramNoteStore.commit(new IllgramNoteStore.Transaction() {
        @Override public void stage() throws IOException {
          try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
            out.getFD().sync();
          }
        }

        @Override public void publish() throws Exception {
          synchronized (BIND) {
            if (!editor.active()) throw new IllgramNoteStore.Stale();
            Os.rename(tmp.getPath(), target.getPath());
          }
        }

        @Override public void bind() throws Exception {
          synchronized (BIND) {
            if (!generated || !editor.active() || editor.prefs.contains(KEY)) throw new IllgramNoteStore.Stale();
            if (!editor.prefs.edit().putString(KEY, editor.binding).commit()) {
              editor.prefs.edit().remove(KEY).apply();
              throw new IOException();
            }
            editor.fresh = false;
            generated = false;
          }
        }

        @Override public void discardTemp() throws IOException {
          if (tmp.exists() && !tmp.delete()) throw new IOException();
        }

        @Override public void discardNew() { Vault.this.discardNew(); }
      }, editor.fresh, editor::active);
    }

    private void discardNew() {
      if (!generated || !editor.fresh) return;
      try {
        if (editor.binding.equals(editor.prefs.getString(KEY, null))) return;
        generated = false;
        erase();
      } catch (Exception failure) {
        if (!generated) schedule(id);
        else cleanupError();
      }
    }

    @Override public void erase() throws Exception {
      try {
        KeyStore keys = keys();
        keys.deleteEntry(alias);
        if (keys.containsAlias(alias)) throw new IOException();
      } finally {
        for (String suffix : new String[]{".bin", ".tmp"}) {
          File data = file(suffix);
          if (data.exists() && !data.delete()) throw new IOException();
        }
      }
    }
  }

  public static CharSequence logoutMessage(int slot, CharSequence original) {
    try {
      if (!UserConfig.isValidAccount(slot) || !UserConfig.getInstance(slot).getPreferences().contains(KEY)) return original;
    } catch (RuntimeException unavailable) {
      // 无法读取偏好时也保留原退出说明并提示删除范围。
    }
    return new SpannableStringBuilder(original).append("\n\n").append(UiText.pick("退出后，此账号的本机备注也会删除。", "Logging out also deletes this account’s notes on this device."));
  }

  public static void logout(int slot, long owner) {
    if (Build.VERSION.SDK_INT < 23 || slot < 0 || slot >= UserConfig.MAX_ACCOUNT_COUNT) return;
    try {
      synchronized (BIND) {
        UserConfig config = UserConfig.getInstance(slot);
        long live = config.getClientUserId();
        if (owner != live) return;
        Editor editor = current;
        if (editor != null && editor.slot == slot) {
          current = null;
          AndroidUtilities.runOnUIThread(editor::close);
        }
        SharedPreferences prefs = config.getPreferences();
        String binding = prefs.getString(KEY, null);
        if (binding == null) return;
        if (!IllgramNoteStore.owns(binding, slot, owner, ConnectionsManager.getInstance(slot).isTestBackend())) {
          cleanupError();
          return;
        }
        schedule(IllgramNoteStore.vaultId(binding));
        prefs.edit().remove(KEY).apply();
      }
    } catch (RuntimeException failure) {
      cleanupError();
    }
  }

  private static void schedule(String id) {
    try {
      pending().edit().putBoolean(id, true).apply();
    } catch (RuntimeException unavailable) {
      // 即便无法登记重试，仍要执行这次清理。
      cleanupError();
    }
    IO.execute(() -> clean(id));
  }

  private static void clean(String id) {
    try {
      new Vault(id, null).erase();
      pending().edit().remove(id).apply();
    } catch (Exception failure) {
      // 失败时在后台同步保留重试标记，不让退出页面等待密钥库。
      try {
        if (!pending().edit().putBoolean(checkedId(id), true).commit()) {
          cleanupError();
          return;
        }
      } catch (RuntimeException unavailable) {
        cleanupError();
        return;
      }
      cleanupError();
    }
  }

  private static void cleanupError() {
    AndroidUtilities.runOnUIThread(() -> hint(UiText.pick("本机备注清理未完成，请检查设备存储并重启应用。", "Couldn’t finish clearing local notes. Check storage and restart the app.")));
  }

  public static void resumeCleanup() {
    if (Build.VERSION.SDK_INT < 23) return;
    IO.execute(() -> {
      try {
        for (String id : pending().getAll().keySet()) {
          if (pending().getBoolean(id, false)) clean(id);
        }
      } catch (RuntimeException unavailable) {
        cleanupError();
      }
    });
  }
}
