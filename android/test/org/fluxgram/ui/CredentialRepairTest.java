// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.KeyGenerator;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public final class CredentialRepairTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private ActivityController<Activity> activity;
  private PrivateVault vault;
  private PanelKit kit;
  private File root;

  @Before
  public void setup() throws Exception {
    activity = Robolectric.buildActivity(Activity.class).setup();
    root = tmp.newFolder();
    vault = new PrivateVault(root, KeyGenerator.getInstance("AES").generateKey());
    kit = new PanelKit(activity.get(), 7, "账号甲", false, worker, vault, () -> {}, () -> {});
  }

  @After
  public void close() {
    kit.dismiss();
    worker.shutdownNow();
    activity.close();
  }

  private void settle() throws Exception {
    ShadowLooper.idleMainLooper();
    for (int i = 0; i < 2; i++) {
      worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
      ShadowLooper.idleMainLooper();
    }
  }

  private Button button(View view, String text) {
    if (view instanceof Button && text.contentEquals(((Button) view).getText())) return (Button) view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        Button hit = button(group.getChildAt(i), text);
        if (hit != null) return hit;
      }
    }
    return null;
  }

  private void click(String label) throws Exception {
    Button action = button(kit.dialog.getWindow().getDecorView(), label);
    assertNotNull(label, action);
    assertTrue(action.performClick());
    settle();
  }

  private void remove(String label, String target, Path file) throws Exception {
    byte[] before = Files.readAllBytes(file);
    for (int answer : new int[] {AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_POSITIVE}) {
      click(label);
      AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
      assertNotNull(dialog);
      assertTrue(dialog.isShowing());
      String detail = ((TextView) dialog.findViewById(android.R.id.message)).getText().toString();
      assertTrue(detail.contains("账号甲") && detail.contains(target) && detail.contains("无法读取"));
      assertArrayEquals(before, Files.readAllBytes(file));
      dialog.getButton(answer).performClick();
      settle();
      if (answer == AlertDialog.BUTTON_NEGATIVE) assertArrayEquals(before, Files.readAllBytes(file));
    }
    assertFalse(Files.exists(file));
  }

  @Test
  public void truncatedProxyRequiresConfirmationAndKeepsOtherAccounts() throws Exception {
    vault.put("proxy-8", "other");
    Path file = root.toPath().resolve("proxy-7.vault");
    Files.write(file, new byte[] {1, 2});
    ProxyPanel.show(kit);
    settle();
    remove("解除绑定", "代理", file);
    assertNull(vault.get("proxy-7"));
    assertEquals("other", vault.get("proxy-8"));
  }

  @Test
  public void unreadableModelCanRetryThenRemoveOnlyOnePurpose() throws Exception {
    vault.put("model-7-1", "draft");
    vault.put("model-8-0", "other");
    Path file = root.toPath().resolve("model-7-0.vault");
    Files.write(file, new byte[] {1, 2});
    ModelPanel.show(kit);
    click("简报模型");
    click("重试读取");
    remove("删除配置", "简报", file);
    assertNull(vault.get("model-7-0"));
    assertEquals("draft", vault.get("model-7-1"));
    assertEquals("other", vault.get("model-8-0"));
  }

  @Test
  public void telegramQueryAndSocksUserInfoKeepDistinctPlusRules() {
    String base = "socks?server=demo.example&port=1080&user=sample+name&pass=a+b%2Bc";
    String query = "tg://" + base;
    String web = "https://t.me/" + base;
    String socks = "socks5://sample+name:a+b%2Bc@demo.example:1080";
    ProxyCatalog catalog = ProxyCatalog.parse(query + "\n" + web + "\n" + socks);
    assertEquals(2, catalog.entries.size());
    assertEquals(1, catalog.duplicates);
    Uri normalized = Uri.parse(catalog.entries.get(0).encode());
    for (String field : new String[] {"user", "pass"}) {
      assertEquals(Uri.parse(query).getQueryParameter(field), normalized.getQueryParameter(field));
    }
    assertEquals("a b+c", normalized.getQueryParameter("pass"));
    Uri authority = Uri.parse(catalog.entries.get(1).encode());
    assertEquals("sample+name", authority.getQueryParameter("user"));
    assertEquals("a+b+c", authority.getQueryParameter("pass"));
  }
}
