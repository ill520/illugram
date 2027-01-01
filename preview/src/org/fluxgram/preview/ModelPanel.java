// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Offline editor. Each page is bound to one account and one purpose. */
final class ModelPanel {
  private static final String[] PURPOSES = {"简报", "起草"};
  private final PanelKit kit;
  private final String slot, purpose;
  private EditText provider, endpoint, key, manual, json;
  private Spinner choices;
  private TextView status;
  private String source;

  static void show(PanelKit kit) {
    kit.page("模型配置");
    kit.text("简报和起草分别保存。这里只管理本机配置，不联网验证服务或调用模型。");
    kit.button("简报模型", () -> new ModelPanel(kit, 0).open());
    kit.button("起草模型", () -> new ModelPanel(kit, 1).open());
    kit.button("离线协议演练", () -> protocols(kit));
  }

  private static void protocols(PanelKit kit) {
    kit.page("离线协议演练");
    kit.text("选择协议，从本机模拟服务读取虚构模型列表。演练不联网，不读取密钥或聊天，也不会修改配置。");
    for (ModelProvider.Protocol protocol : ModelProvider.Protocol.values()) {
      kit.button(protocol.label, () -> rehearse(kit, new OfflineModelProvider(protocol)));
    }
    kit.button("返回模型配置", () -> show(kit));
  }

  private static void rehearse(PanelKit kit, ModelProvider provider) {
    kit.page(provider.protocol().label + " · 离线演练");
    kit.text("本机模拟服务 · GET /v1/models");
    try {
      List<String> ids = provider.models();
      String[] options = new String[ids.size() + 1];
      options[0] = "请选择模型";
      for (int i = 0; i < ids.size(); i++) options[i + 1] = ids.get(i);
      Spinner selection = kit.choose("虚构模型", options);
      kit.text("POST " + provider.protocol().path + "\n固定提示 · " + OfflineModelProvider.PROMPT);
      TextView result = kit.text("未测试。每次测试至少间隔 2 秒。");
      result.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
      kit.button("测试所选模型", () -> {
        String id = selection.getSelectedItemPosition() > 0 ? (String) selection.getSelectedItem() : null;
        try {
          String reply = provider.test(id);
          result.setText("模拟回复 · " + id + "\n" + reply + "。未连接真实服务。");
        } catch (ModelProvider.Failure failure) {
          result.setText(failure.getMessage());
        }
      });
    } catch (ModelProvider.Failure failure) {
      kit.text(failure.getMessage());
    }
    kit.button("切换协议", () -> protocols(kit));
  }

  private ModelPanel(PanelKit kit, int index) {
    this.kit = kit;
    purpose = PURPOSES[index];
    slot = "model-" + kit.owner + "-" + index;
  }

  private void open() {
    kit.read(slot, this::form, () -> {
      kit.page(purpose + "模型");
      kit.text("无法读取本机配置。可重试，或删除后重新填写。");
      kit.button("重试读取", this::open);
      removal("无法读取此账号的" + purpose + "模型配置。若存储暂时不可用，可取消后重试。删除后无法恢复。");
    });
  }

  private void removal(String detail) {
    kit.button("删除配置", () -> kit.confirm("删除" + purpose + "模型配置？",
        detail, () -> kit.remove(slot, () -> form(null))));
  }

  private String summary(ModelProfile profile) {
    return profile.label() + "\n" + profile.endpoint + "\n来源 · " + profile.source;
  }

  private void form(String stored) {
    kit.page(purpose + "模型");
    if (stored == null) {
      kit.text("本账号尚未配置" + purpose + "模型。");
    } else {
      String previous;
      try {
        ModelProfile profile = ModelProfile.decode(stored);
        if (!purpose.equals(profile.purpose)) throw new IllegalArgumentException();
        previous = summary(profile);
      } catch (IllegalArgumentException invalid) {
        previous = "原配置无效，请删除或重新填写。";
      }
      kit.text("已保存 · 密钥隐藏\n" + previous);
      removal(previous);
    }
    kit.text("仅在本机加密保存。请填写完整配置，密钥不会回填。");
    provider = kit.input("服务商名称", false, 40);
    endpoint = kit.input("HTTPS 地址，如 https://api.example.com/v1", false, 265);
    key = kit.input("API 密钥（8–512 个字符）", true, 512);
    manual = kit.input("手动填写模型 ID", false, 128);
    kit.text("也可粘贴 /models 的 JSON 响应，或试用虚构列表。列表只在本页解析。");
    json = kit.input("粘贴 JSON（最多 65,536 个字符）", true, 65536);
    json.setMaxLines(4);
    kit.button("解析粘贴列表", this::parse);
    kit.button("加载演示列表", () -> populate("演示列表", Arrays.asList("demo-summary", "demo-draft")));
    status = kit.text("当前使用手填 ID。选择列表项后将忽略手填值。");
    status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
    choices = kit.choose("模型 ID", new String[] {"手动输入"});
    boolean replacing = stored != null;
    kit.button(replacing ? "替换配置" : "保存配置", () -> save(replacing));
  }

  private void parse() {
    String pasted = json.getText().toString();
    json.setText("");
    try {
      List<String> ids = ModelProfile.models(pasted);
      String secret = key.getText().toString().toLowerCase(Locale.ROOT);
      for (String id : ids) {
        if (!secret.isEmpty() && id.toLowerCase(Locale.ROOT).contains(secret))
          throw new IllegalArgumentException();
      }
      populate("粘贴列表", ids);
    } catch (IllegalArgumentException invalid) {
      populate("手动输入", java.util.Collections.emptyList());
      error(json, pasted.trim().isEmpty() ? "请先粘贴模型列表 JSON，或加载演示列表。"
          : "请重新粘贴模型列表 JSON。data 数组须含 1–256 项，每项需有有效的 id，请勿包含密钥。");
    }
  }

  private void populate(String origin, List<String> ids) {
    json.setError(null);
    source = origin;
    ArrayAdapter<String> options = new ArrayAdapter<>(choices.getContext(), android.R.layout.simple_spinner_item);
    options.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
    options.add("手动输入");
    options.addAll(ids);
    choices.setAdapter(options);
    choices.setSelection(0);
    status.setText(ids.isEmpty() ? "当前使用手填 ID。" : origin + " · " + ids.size() + " 个，请手动选择。");
  }

  private static void error(EditText field, String message) {
    field.setError(message);
    field.requestFocus();
  }

  // ModelProfile intentionally hides rejected values. Locate the field using the same
  // validator with neutral defaults, without copying its host or secret detection rules.
  private boolean accepts(String name, String url, String secret) {
    try {
      ModelProfile.create(name, url, secret, "m", purpose);
      return true;
    } catch (IllegalArgumentException invalid) {
      return false;
    }
  }

  private void explainInvalid(String name, String url, String secret, String id, boolean typed) {
    if (name.trim().isEmpty()) {
      error(provider, "请填写服务商名称。");
    } else if (url.trim().isEmpty()) {
      error(endpoint, "请填写 HTTPS 地址，例如 https://api.example.com/v1。");
    } else if (secret.trim().isEmpty()) {
      error(key, "请填写 API 密钥，已保存的密钥不会自动回填。");
    } else if (!accepts("A", "https://a.test", secret)) {
      error(key, "API 密钥须为 8–512 个字符，仅可使用英文字母、数字和 . _ + / = -，不含空格。");
    } else if (!accepts(name, "https://a.test", secret)) {
      error(provider, "请用中文、英文字母或数字开头，名称最多 40 个字符，不含密钥或首尾空格。");
    } else if (!accepts(name, url, secret)) {
      error(endpoint, "请填写 HTTPS 公网域名，可加 /v1。请去掉端口、参数和密钥。");
    } else if (typed) {
      error(manual, id.trim().isEmpty() ? "请填写模型 ID，或从列表中选择。"
          : "请用英文字母或数字开头，模型 ID 最多 128 个字符，不含空格、连续的点或密钥。");
    } else {
      populate("手动输入", java.util.Collections.emptyList());
      error(manual, "所选模型 ID 不可用，请手动填写或重新加载不含密钥的列表。");
    }
  }

  private void save(boolean replacing) {
    boolean typed = choices.getSelectedItemPosition() <= 0;
    String id = typed ? manual.getText().toString() : choices.getSelectedItem().toString();
    String name = provider.getText().toString();
    String url = endpoint.getText().toString();
    String secret = key.getText().toString();
    provider.setError(null);
    endpoint.setError(null);
    key.setError(null);
    manual.setError(null);
    ModelProfile profile;
    try {
      profile = ModelProfile.create(name, url, secret, id, purpose, typed ? "手动输入" : source);
    } catch (IllegalArgumentException invalid) {
      explainInvalid(name, url, secret, id, typed);
      return;
    }
    kit.confirm((replacing ? "替换" : "保存") + purpose + "模型配置？",
        summary(profile) + "\n仅保存到本机，不联网。",
        () -> kit.save(slot, profile.encode(), () -> {
          key.setText("");
          form(profile.encode());
        }));
  }
}
