// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Looper;
import android.text.method.PasswordTransformationMethod;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;
import javax.crypto.KeyGenerator;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public class ModelPanelTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();
  private static final String KEY = "sk-synthetic-only";
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private PrivateVault vault;
  private PanelKit kit;

  @Before
  public void setup() throws Exception {
    Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
    vault = new PrivateVault(tmp.newFolder(), KeyGenerator.getInstance("AES").generateKey());
    kit = new PanelKit(activity, 7, "工作", false, worker, vault, () -> {}, () -> {});
    ModelPanel.show(kit);
  }

  @After
  public void close() {
    kit.dismiss();
    worker.shutdownNow();
  }

  private View find(View v, String prefix) {
    if (v instanceof Spinner && prefix.equals("spinner")) return v;
    if (v instanceof TextView && v.getLabelFor() == View.NO_ID) {
      CharSequence label = v instanceof EditText ? ((EditText) v).getHint() : ((TextView) v).getText();
      if (label != null && label.toString().startsWith(prefix)) return v;
    }
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = find(group.getChildAt(i), prefix);
        if (found != null) return found;
      }
    }
    return null;
  }

  private View item(String prefix) {
    View v = find(kit.dialog.getWindow().getDecorView(), prefix);
    assertNotNull(prefix, v);
    return v;
  }

  private void click(String label) throws Exception {
    item(label).performClick();
    settle();
  }

  private void settle() throws Exception {
    shadowOf(Looper.getMainLooper()).idle();
    worker.submit(() -> {}).get(10, TimeUnit.SECONDS);
    shadowOf(Looper.getMainLooper()).idle();
  }

  private void confirm(int button) throws Exception {
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    String message = ((TextView) dialog.findViewById(android.R.id.message)).getText().toString();
    assertTrue(message.contains("工作") && message.contains("简报"));
    assertFalse(message.contains(KEY));
    assertTrue((dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
    dialog.getButton(button).performClick();
    settle();
  }

  private void rejects(EditText field, String reason) throws Exception {
    click("保存配置");
    assertTrue(field.hasFocus());
    assertNotNull(field.getError());
    assertTrue(field.getError().toString().contains(reason));
    assertFalse(field.getError().toString().contains(KEY));
    assertNull(ShadowAlertDialog.getLatestAlertDialog());
    assertNull(vault.get("model-7-0"));
  }

  @Test
  public void apiKeyRejectsEmojiAfterLimitAndAcceptsExactLimit() throws Exception {
    click("简报模型");
    ((EditText) item("服务商")).setText("示例");
    ((EditText) item("HTTPS")).setText("https://api.example.com/v1");
    ((EditText) item("手动填写")).setText("demo-model");
    EditText key = (EditText) item("API 密钥");
    String full = new String(new char[512]).replace('\0', 'a');
    key.getText().replace(0, 0, full + "\uD83D\uDC4B");
    rejects(key, "8–512");
    key.setText(full);
    click("保存配置");
    assertNull(key.getError());
    confirm(AlertDialog.BUTTON_NEGATIVE);
    assertNull(vault.get("model-7-0"));
  }

  @Test
  public void requiredFieldsFocusFirstErrorAndAllowCorrectionBeforeConfirmation() throws Exception {
    click("简报模型");
    EditText provider = (EditText) item("服务商");
    EditText endpoint = (EditText) item("HTTPS");
    EditText key = (EditText) item("API 密钥");
    EditText manual = (EditText) item("手动填写");
    rejects(provider, "请填写服务商");
    provider.setText("示例");
    rejects(endpoint, "请填写 HTTPS");
    endpoint.setText("https://api.example.com/v1");
    key.setText("   ");
    rejects(key, "请填写 API 密钥");
    key.setText("short");
    rejects(key, "8–512");
    key.setText(KEY);
    rejects(manual, "请填写模型 ID");
    manual.setText("demo-model");
    click("保存配置");
    for (EditText field : new EditText[] {provider, endpoint, key, manual})
      assertNull(field.getError());
    confirm(AlertDialog.BUTTON_NEGATIVE);
    assertNull(vault.get("model-7-0"));
  }

  @Test
  public void rejectedValuesAreNotEchoedAndListChoiceOverridesInvalidManualId() throws Exception {
    click("简报模型");
    EditText provider = (EditText) item("服务商");
    EditText endpoint = (EditText) item("HTTPS");
    EditText manual = (EditText) item("手动填写");
    provider.setText(KEY);
    endpoint.setText("https://api.example.com/v1?key=" + KEY);
    ((EditText) item("API 密钥")).setText(KEY);
    manual.setText("bad..id");
    rejects(provider, "名称");
    provider.setText("示例");
    rejects(endpoint, "HTTPS");
    endpoint.setText("https://api.example.com/v1");
    rejects(manual, "模型 ID");
    click("加载演示列表");
    ((Spinner) item("spinner")).setSelection(1);
    click("保存配置");
    assertNull(manual.getError());
    confirm(AlertDialog.BUTTON_NEGATIVE);
  }

  @Test
  public void changingKeyAfterListSelectionRejectsMatchingIdWithoutRepeatingIt() throws Exception {
    click("简报模型");
    ((EditText) item("服务商")).setText("示例");
    ((EditText) item("HTTPS")).setText("https://api.example.com");
    click("加载演示列表");
    Spinner choice = (Spinner) item("spinner");
    choice.setSelection(1);
    String synthetic = choice.getItemAtPosition(1).toString();
    ((EditText) item("API 密钥")).setText(synthetic);
    EditText manual = (EditText) item("手动填写");
    rejects(manual, "所选模型 ID 不可用");
    assertFalse(manual.getError().toString().contains(synthetic));
    assertEquals(1, choice.getCount());
  }

  @Test
  public void invalidPastedListClearsOldChoicesAndAnnouncesRecovery() throws Exception {
    click("简报模型");
    EditText json = (EditText) item("粘贴 JSON");
    Spinner choice = (Spinner) item("spinner");
    click("解析粘贴列表");
    assertTrue(json.getError().toString().contains("请先粘贴"));
    click("加载演示列表");
    assertNull(json.getError());
    choice.setSelection(1);
    json.setText("{\"data\":[{\"id\":\"" + KEY + "\"}]}");
    click("解析粘贴列表");
    assertTrue(json.hasFocus());
    assertEquals("", json.getText().toString());
    assertTrue(json.getError().toString().contains("data"));
    assertFalse(json.getError().toString().contains(KEY));
    assertEquals(1, choice.getCount());
    json.setText("{\"data\":[{\"id\":\"sample-v1\"}]}");
    click("解析粘贴列表");
    assertNull(json.getError());
    assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE,
        item("粘贴列表 · 1 个").getAccessibilityLiveRegion());
    assertNull(vault.get("model-7-0"));
  }

  @Test
  public void protocolRehearsalRequiresSelectionAndLeavesVaultUntouched() throws Exception {
    vault.put("model-7-0", "untouched");
    click("离线协议演练");
    click("OpenAI 兼容");
    Spinner choice = (Spinner) item("spinner");
    assertEquals("请选择模型", choice.getSelectedItem());
    click("测试所选模型");
    item("请在当前协议的列表中选择模型");
    choice.setSelection(2);
    click("测试所选模型");
    item("模拟回复 · demo-chat-mini\n演练成功");
    click("测试所选模型");
    item("请求过于频繁");
    click("切换协议");
    click("Anthropic");
    choice = (Spinner) item("spinner");
    assertEquals("请选择模型", choice.getSelectedItem());
    assertEquals("demo-messages", choice.getItemAtPosition(1));
    choice.setSelection(1);
    click("测试所选模型");
    item("模拟回复 · demo-messages\n演练成功");
    click("切换协议");
    click("返回模型配置");
    item("简报模型");
    assertEquals("untouched", vault.get("model-7-0"));
    assertNull(vault.get("model-7-1"));
  }

  @Test
  public void demoListIsOptionalAndManualDraftIdStaysInItsOwnSlot() throws Exception {
    click("起草模型");
    ((EditText) item("服务商")).setText("示例模型");
    ((EditText) item("HTTPS")).setText("https://api.example.com/v1");
    ((EditText) item("API 密钥")).setText(KEY);
    ((EditText) item("手动填写")).setText("task-summary");
    click("加载演示列表");
    Spinner choice = (Spinner) item("spinner");
    assertEquals(3, choice.getCount());
    assertEquals(0, choice.getSelectedItemPosition());
    click("保存配置");
    AlertDialog prompt = ShadowAlertDialog.getLatestAlertDialog();
    String message = ((TextView) prompt.findViewById(android.R.id.message)).getText().toString();
    assertTrue(message.contains("手动输入") && message.contains("起草"));
    assertFalse(message.contains(KEY));
    prompt.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    settle();
    assertEquals("task-summary", ModelProfile.decode(vault.get("model-7-1")).model);
    assertNull(vault.get("model-7-0"));
  }

  @Test
  public void chooseAndConfirmBeforeScopedSaveThenDeleteOnlyThisPurpose() throws Exception {
    vault.put("model-7-1", "untouched");
    click("简报模型");
    ((EditText) item("服务商")).setText("示例模型");
    ((EditText) item("HTTPS")).setText("https://api.example.com/v1");
    EditText key = (EditText) item("API 密钥");
    assertTrue(key.getTransformationMethod() instanceof PasswordTransformationMethod);
    assertFalse(key.isSaveEnabled());
    key.setText(KEY);
    EditText json = (EditText) item("粘贴 JSON");
    assertTrue(json.getTransformationMethod() instanceof PasswordTransformationMethod);
    json.setText("{\"data\":[{\"id\":\"sample-v1\"}]}");
    click("解析粘贴列表");
    assertEquals("", json.getText().toString());
    Spinner choice = (Spinner) item("spinner");
    assertEquals(0, choice.getSelectedItemPosition());
    choice.setSelection(1);
    click("保存配置");
    assertNull(vault.get("model-7-0"));
    confirm(AlertDialog.BUTTON_NEGATIVE);
    assertNull(vault.get("model-7-0"));
    click("保存配置");
    confirm(AlertDialog.BUTTON_POSITIVE);
    ModelProfile saved = ModelProfile.decode(vault.get("model-7-0"));
    assertEquals("sample-v1", saved.model);
    assertEquals("粘贴列表", saved.source);
    assertEquals("", ((EditText) item("API 密钥")).getText().toString());
    assertFalse(((TextView) item("已保存")).getText().toString().contains(KEY));
    click("删除配置");
    assertNotNull(vault.get("model-7-0"));
    confirm(AlertDialog.BUTTON_POSITIVE);
    assertNull(vault.get("model-7-0"));
    assertEquals("untouched", vault.get("model-7-1"));
    assertNull(vault.get("model-8-0"));
  }
}
