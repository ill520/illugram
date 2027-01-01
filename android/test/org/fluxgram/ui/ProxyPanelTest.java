// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.*;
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
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
@LooperMode(LooperMode.Mode.PAUSED)
public final class ProxyPanelTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();
  private static final String ITEM = "socks5://demo:synthetic@demo.example:1080";
  private ActivityController<Activity> activity;
  private ExecutorService worker;
  private PanelKit kit;
  private PrivateVault vault;

  @Before
  public void setUp() throws Exception {
    activity = Robolectric.buildActivity(Activity.class).setup();
    worker = Executors.newSingleThreadExecutor();
    vault = new PrivateVault(tmp.newFolder(), KeyGenerator.getInstance("AES").generateKey());
    kit = new PanelKit(activity.get(), 7, "样例甲", false, worker, vault, () -> {}, () -> {});
    ProxyPanel.show(kit);
    flush();
  }

  @After
  public void close() {
    kit.dismiss();
    worker.shutdownNow();
    activity.close();
  }

  private void flush() throws Exception {
    // Saving or removing also schedules a fresh read when the page reopens.
    for (int i = 0; i < 2; i++) {
      worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
      ShadowLooper.idleMainLooper();
    }
  }

  private <T extends View> T find(View v, Class<T> type, String text) {
    if (type.isInstance(v)
        && (text == null || ((TextView) v).getText().toString().contains(text))) {
      return type.cast(v);
    }
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        T hit = find(g.getChildAt(i), type, text);
        if (hit != null) return hit;
      }
    }
    return null;
  }

  private <T extends View> T get(Class<T> type, String text) {
    T hit = find(kit.dialog.getWindow().getDecorView(), type, text);
    assertNotNull(text, hit);
    return hit;
  }

  private void click(String text) throws Exception {
    assertTrue(get(Button.class, text).performClick());
    flush();
  }

  private void answer(int action) throws Exception {
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(dialog.isShowing());
    assertNotNull(find(dialog.getWindow().getDecorView(), TextView.class, "样例甲"));
    assertNotNull(find(dialog.getWindow().getDecorView(), TextView.class, "示例账号 7"));
    assertNotNull(find(dialog.getWindow().getDecorView(), TextView.class, "不会更改原生设置"));
    assertNull(find(dialog.getWindow().getDecorView(), TextView.class, "synthetic"));
    dialog.getButton(action).performClick();
    ShadowLooper.idleMainLooper();
    flush();
  }

  @Test
  public void maskedPreviewAndExplicitBindingThenRemovalForOneAccount() throws Exception {
    vault.put("proxy-8", "other");
    assertNotEquals(
        0, kit.dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
    get(TextView.class, "未绑定代理");
    EditText edit = get(EditText.class, null);
    assertTrue(edit.getTransformationMethod() instanceof PasswordTransformationMethod);
    assertFalse(edit.isSaveEnabled());
    edit.setText(ITEM + "\n" + ITEM + "\nhttps://demo.example/list\nsocks5://demo.example:0");
    click("脱敏预览");
    assertEquals(0, edit.length());
    get(TextView.class, "可选 1 · 重复 1 · 无效 1 · 不支持 1");
    get(TextView.class, "待绑定的示例账号 7 · 样例甲");
    get(TextView.class, "未检测连通性");
    Spinner spinner = get(Spinner.class, null);
    assertFalse(spinner.getItemAtPosition(1).toString().contains("synthetic"));
    click("确认所选配置");
    assertEquals("请手动选择代理", ShadowToast.getTextOfLatestToast());
    spinner.setSelection(1);
    click("确认所选配置");
    answer(AlertDialog.BUTTON_NEGATIVE);
    assertNull(vault.get("proxy-7"));
    click("确认所选配置");
    answer(AlertDialog.BUTTON_POSITIVE);
    assertEquals(ProxyCatalog.parse(ITEM).entries.get(0).encode(), vault.get("proxy-7"));
    get(TextView.class, "本地配置有效");
    click("本地解析自检");
    assertTrue(ShadowToast.getTextOfLatestToast().contains("未检测连通性"));
    click("解除绑定");
    answer(AlertDialog.BUTTON_NEGATIVE);
    assertEquals(ProxyCatalog.parse(ITEM).entries.get(0).encode(), vault.get("proxy-7"));
    click("解除绑定");
    answer(AlertDialog.BUTTON_POSITIVE);
    assertEquals("已解除示例账号 7 的本机绑定", ShadowToast.getTextOfLatestToast());
    assertNull(vault.get("proxy-7"));
    assertEquals("other", vault.get("proxy-8"));
    get(TextView.class, "未绑定代理");
  }

  @Test
  public void localRecheckRefreshesChangedRecordsWithoutGuessingNetworkState() throws Exception {
    String record = ProxyCatalog.parse(ITEM).entries.get(0).encode();
    vault.put("proxy-7", record);
    click("本地解析自检");
    get(TextView.class, "本地配置有效 · SOCKS5");
    get(TextView.class, "无法判断授权是否到期");
    click("连接失败预案");
    get(TextView.class, "若提供方已移除节点或授权已失效");
    get(TextView.class, "离线版无法检测这些变化");
    assertEquals(record, vault.get("proxy-7"));
    click("返回代理配置");
    vault.put("proxy-7", "invalid-synthetic");
    click("本地解析自检");
    get(TextView.class, "已存配置格式异常");
    View page = kit.dialog.getWindow().getDecorView();
    assertNull(find(page, TextView.class, "本地配置有效"));
    assertNull(find(page, TextView.class, "synthetic"));
    assertEquals("invalid-synthetic", vault.get("proxy-7"));
    vault.remove("proxy-7");
    click("本地解析自检");
    get(TextView.class, "未绑定代理");
    assertNull(find(page, TextView.class, "已存配置格式异常"));
  }

  @Test
  public void onlineSubscriptionAndBadDataCannotBind() throws Exception {
    get(EditText.class, null).setText("https://demo.example/list\nsocks5://bad:0");
    click("脱敏预览");
    get(TextView.class, "可选 0");
    assertNull(find(kit.dialog.getWindow().getDecorView(), Spinner.class, null));
    click("放弃预览并返回");
    click("本地解析自检");
    assertTrue(ShadowToast.getTextOfLatestToast().contains("未绑定代理"));
    assertNull(vault.get("proxy-7"));
  }

  private EditText field(String hint) {
    TextView label = get(TextView.class, hint);
    EditText field = kit.dialog.findViewById(label.getLabelFor());
    assertNotNull(field);
    assertFalse(field.isSaveEnabled());
    return field;
  }

  @Test
  public void manualSocksValidatesRawCredentialsAndOffersAnOfflinePlan() throws Exception {
    get(TextView.class, "影响全部账号");
    click("连接失败预案");
    get(TextView.class, "当前账号 · 未绑定代理");
    get(TextView.class, "不会回退直连");
    click("返回代理配置");
    click("手动填写 SOCKS5");
    get(TextView.class, "示例账号 7 · 样例甲");
    EditText address = field("服务器地址"), user = field("用户名（可留空）"), pass = field("密码（与用户名");
    for (EditText f : new EditText[] {address, user, pass}) {
      assertTrue(f.getTransformationMethod() instanceof PasswordTransformationMethod);
    }
    address.setText("demo.example");
    field("端口（").setText("1080");
    user.setText("demo+user");
    click("脱敏预览");
    get(TextView.class, "用户名和密码需同时填写");
    pass.setText("synthetic+&% @");
    click("脱敏预览");
    assertEquals(0, pass.length() + address.length() + user.length());
    get(TextView.class, "手动填写 · SOCKS5 d•••:1080");
    get(TextView.class, "待绑定的示例账号 7 · 样例甲");
    click("确认所选配置");
    assertNotNull(
        find(
            ShadowAlertDialog.getLatestAlertDialog().getWindow().getDecorView(),
            TextView.class,
            "未检测连通性"));
    assertNotNull(
        find(
            ShadowAlertDialog.getLatestAlertDialog().getWindow().getDecorView(),
            TextView.class,
            "影响全部账号"));
    answer(AlertDialog.BUTTON_NEGATIVE);
    assertNull(vault.get("proxy-7"));
    click("确认所选配置");
    answer(AlertDialog.BUTTON_POSITIVE);
    String expected =
        "tg://socks?server=demo.example&port=1080&user=demo%2Buser&pass=synthetic%2B%26%25%20%40";
    assertEquals(expected, vault.get("proxy-7"));
    click("连接失败预案");
    get(TextView.class, "未发起连接");
    get(TextView.class, "当前账号 · 本地配置有效");
    assertNull(find(kit.dialog.getWindow().getDecorView(), TextView.class, "synthetic"));
    assertEquals(expected, vault.get("proxy-7"));
  }

  @Test
  public void manualMtprotoRejectsMalformedSecretAndDoesNotOverwriteUntilConfirmed()
      throws Exception {
    vault.put("proxy-7", "invalid");
    click("连接失败预案");
    get(TextView.class, "已存配置格式异常");
    click("返回代理配置");
    click("手动填写 MTProto");
    field("服务器地址").setText("192.0.2.7");
    field("端口（").setText("443");
    EditText key = field("MTProto 密钥");
    assertTrue(key.getTransformationMethod() instanceof PasswordTransformationMethod);
    key.setText("synthetic");
    click("脱敏预览");
    get(TextView.class, "核对 MTProto 密钥");
    String sample = "00112233445566778899aabbccddeeff";
    key.setText(sample);
    click("脱敏预览");
    get(TextView.class, "手动填写 · MTProto");
    assertEquals(0, key.length());
    assertEquals("invalid", vault.get("proxy-7"));
    click("确认所选配置");
    answer(AlertDialog.BUTTON_POSITIVE);
    assertEquals("tg://proxy?server=192.0.2.7&port=443&secret=" + sample, vault.get("proxy-7"));
  }

  @Test
  public void sourceLineNumbersDisambiguateMaskedChoices() throws Exception {
    get(EditText.class, null)
        .setText(
            "# synthetic\n" + ITEM + "\nsocks5://demo.example:0\nsocks5://different.example:1080");
    click("脱敏预览");
    get(TextView.class, "第 3 行 · 端口");
    Spinner choice = get(Spinner.class, null);
    assertTrue(choice.getItemAtPosition(2).toString().contains("第 4 行"));
    choice.setSelection(2);
    click("确认所选配置");
    answer(AlertDialog.BUTTON_POSITIVE);
    assertEquals("tg://socks?server=different.example&port=1080", vault.get("proxy-7"));
  }
}
