// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.KeyGenerator;
import org.fluxgram.core.Desk;
import org.fluxgram.ui.Prefs;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
@LooperMode(LooperMode.Mode.PAUSED)
public final class NoteInputLimitTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();
  private static final String FULL = new String(new char[2048]).replace('\0', '甲');
  private ActivityController<Activity> activity;
  private ExecutorService worker;
  private PrivateVault vault;
  private AgentConsole console;
  private Dialog dialog;
  private EditText note;

  @Before public void open() throws Exception {
    activity = Robolectric.buildActivity(Activity.class).setup();
    worker = Executors.newSingleThreadExecutor();
    vault = new PrivateVault(tmp.newFolder(), KeyGenerator.getInstance("AES").generateKey());
    Desk desk = new Desk(new Prefs(activity.get().getSharedPreferences("synthetic", 0), 1));
    console = new AgentConsole(activity.get(), desk, 1, "工作", false, worker, () -> {}, vault);
    console.home();
    dialog = ShadowDialog.getLatestDialog();
    click("我的本地归档");
    note = find(dialog.getWindow().getDecorView(), EditText.class, null);
    assertNotNull(note);
  }

  @After public void close() {
    console.dismiss();
    worker.shutdownNow();
    activity.close();
  }

  private static <T extends TextView> T find(View view, Class<T> type, String label) {
    if (type.isInstance(view) && (label == null || label.contentEquals(type.cast(view).getText())))
      return type.cast(view);
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        T match = find(group.getChildAt(i), type, label);
        if (match != null) return match;
      }
    }
    return null;
  }

  private void flush() throws Exception {
    // A confirmed save reloads the note in a second job.
    for (int i = 0; i < 2; i++) {
      worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
      ShadowLooper.idleMainLooper();
    }
  }

  private void click(String label) throws Exception {
    Button button = find(dialog.getWindow().getDecorView(), Button.class, label);
    assertNotNull(label, button);
    assertTrue(button.performClick());
    flush();
  }

  private void rejectPaste(String text) throws Exception {
    note.getText().replace(0, 0, text);
    ShadowLooper.idleMainLooper();
    CharSequence feedback = ShadowToast.getTextOfLatestToast();
    click("保存本人笔记");
    assertSame("超长内容不应进入确认框", dialog, ShadowDialog.getLatestDialog());
    assertNull(vault.get("archive-1"));
    assertEquals("", note.getText().toString());
    assertNotNull(feedback);
    assertTrue(feedback.toString().contains("2048"));
  }

  @Test public void preservesPanelFiltersAfterWholeEditCheck() {
    android.text.InputFilter[] filters = note.getFilters();
    assertTrue(filters.length >= 2);
    assertTrue(filters[1] instanceof android.text.InputFilter.LengthFilter);
    note.setText(FULL);
    note.getText().replace(0, 1, "😀");
    assertEquals(FULL, note.getText().toString());
  }

  @Test public void emojiLimitExplainsUtf16WithoutSavingPartialText() throws Exception {
    rejectPaste(FULL.substring(1) + "😀");
    note.setText(FULL + "😀");
    assertTrue(ShadowToast.getTextOfLatestToast().toString().contains("UTF-16"));
  }

  @Test public void newlineCannotHideDiscardedTail() throws Exception {
    rejectPaste(FULL + "\n乙");
  }

  @Test public void emojiCannotBeClippedIntoAnAcceptedPrefix() throws Exception {
    rejectPaste(FULL + "\uD83D\uDE00");
  }

  @Test public void exactlyAtLimitRequiresExplicitConfirmation() throws Exception {
    note.getText().replace(0, 0, FULL);
    click("保存本人笔记");
    AlertDialog prompt = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(prompt.isShowing());
    assertNull(vault.get("archive-1"));
    assertTrue(prompt.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
    ShadowLooper.idleMainLooper();
    flush();
    assertEquals(FULL, vault.get("archive-1"));
  }
}
