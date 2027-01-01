// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

/** One local proxy preference per example account. No runtime network configuration. */
final class ProxyPanel {
  private static final String SCOPE = "illugram 原生代理设置会影响全部账号。本页不会更改原生设置。";
  private static final String CHECK = "仅检查本地格式，未检测连通性，也无法判断授权是否到期。";
  private static final String UNREADABLE = "暂时无法读取本机绑定。请重试本地解析自检，或核对账号后解除绑定。";
  private final PanelKit kit;
  private final String slot;

  private ProxyPanel(PanelKit kit) {
    this.kit = kit;
    slot = "proxy-" + kit.owner;
  }

  static void show(PanelKit kit) {
    new ProxyPanel(kit).home();
  }

  private void home() {
    kit.page("代理配置");
    kit.text("示例账号 " + kit.owner + " · " + kit.account + "\n仅在本机保存，不联网、不自动切换，也不会默认直连。");
    kit.text(SCOPE);
    kit.text(CHECK);
    TextView status = kit.text("正在读取当前账号的绑定…");
    status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
    refreshStatus(status, false);
    kit.button("本地解析自检", () -> refreshStatus(status, true));
    kit.button(
        "解除绑定",
        () ->
            kit.read(
                slot,
                value -> {
                  String result = status(value);
                  status.setText(result);
                  if (value == null) {
                    kit.toast("当前账号未绑定代理");
                    return;
                  }
                  confirmRemoval(result);
                },
                () -> {
                  status.setText(UNREADABLE);
                  confirmRemoval("无法读取绑定。可先取消，稍后重试。");
                }));
    kit.text("仅使用已获授权的配置。粘贴 Telegram 代理链接或 socks5:// 地址，每行一条。支持整段 Base64 和以 # 开头的注释行。不会下载在线订阅。");
    EditText source = kit.input("粘贴本地配置", true, ProxyCatalog.MAX_TEXT + 1);
    kit.button(
        "脱敏预览",
        () -> {
          ProxyCatalog catalog = ProxyCatalog.parse(source.getText().toString());
          source.getText().clear();
          if (catalog.entries.isEmpty() && catalog.invalid + catalog.unsupported == 0) {
            kit.toast("请先粘贴本地配置");
            return;
          }
          preview(catalog);
        });
    kit.button("手动填写 SOCKS5", () -> manual(true));
    kit.button("手动填写 MTProto", () -> manual(false));
    kit.button(
        "连接失败预案",
        () ->
            kit.read(
                slot,
                value -> failurePlan(status(value)),
                () -> failurePlan("无法读取本机绑定，请重试自检或重新配置。")));
  }

  private void refreshStatus(TextView view, boolean notify) {
    kit.read(
        slot,
        value -> {
          String result = status(value);
          view.setText(result);
          if (notify) kit.toast(value == null ? "未绑定代理，请先导入配置" : result + "。\n" + CHECK);
        },
        () -> view.setText(UNREADABLE));
  }

  private void failurePlan(String localStatus) {
    kit.page("连接失败预案");
    kit.text("离线预览 · 未发起连接，以下情形没有经过网络检测。");
    kit.text("当前账号 · " + localStatus);
    kit.text("缺少绑定或配置损坏\n停止需要代理的操作。先核对账号和配置来源，修复后重新手动绑定。");
    kit.text("若提供方已移除节点或授权已失效\n请解除本机绑定，取得新授权后再手动配置。离线版无法检测这些变化。");
    kit.text("若连接超时\n停止操作，向配置提供方核对地址和端口。不会回退直连，也不会自动切换代理。");
    kit.text("若认证失败\n核对授权和凭据，勿将含密码或密钥的链接发给他人。");
    kit.text(SCOPE);
    kit.button("返回代理配置", this::home);
  }

  private void manual(boolean socks) {
    kit.page(socks ? "手动填写 SOCKS5" : "手动填写 MTProto");
    kit.text("示例账号 " + kit.owner + " · " + kit.account + "\n" + CHECK);
    kit.text("仅填写已获授权的配置。字段按原文输入，无需链接转义。");
    // Leave room for the validation sentinel even when LengthFilter drops a split surrogate.
    EditText address = kit.input("服务器地址", true, 254);
    EditText port = kit.input("端口（1–65535）", false, 6);
    EditText user = socks ? kit.input("用户名（可留空）", true, 256) : null;
    EditText credential =
        socks ? kit.input("密码（与用户名同时填写或留空）", true, 256) : kit.input("MTProto 密钥", true, 541);
    TextView error = kit.text("");
    error.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
    kit.button(
        "脱敏预览",
        () -> {
          ProxyCatalog.Entry entry;
          try {
            String value = credential.getText().toString();
            entry =
                ProxyCatalog.manual(
                    address.getText().toString(),
                    port.getText().toString(),
                    socks ? user.getText().toString() : null,
                    socks ? value : null,
                    socks ? null : value);
          } catch (IllegalArgumentException invalid) {
            error.setText(ProxyCatalog.advice(invalid));
            return;
          }
          address.getText().clear();
          port.getText().clear();
          if (user != null) user.getText().clear();
          credential.getText().clear();
          kit.page("代理预览");
          kit.text("手动填写 · " + entry.label);
          previewScope();
          kit.button("确认所选配置", () -> confirmBinding(entry.label, entry));
          kit.button("放弃预览并返回", this::home);
        });
    kit.button("返回代理配置", this::home);
  }

  private void confirmRemoval(String detail) {
    kit.confirm(
        "解除示例账号 " + kit.owner + " 的绑定？",
        detail + "\n只删除该账号的本机配置，删除后无法恢复。其他账号的配置不变。\n" + SCOPE,
        () ->
            kit.remove(
                slot,
                () -> {
                  home();
                  kit.toast("已解除示例账号 " + kit.owner + " 的本机绑定");
                }));
  }

  private static String status(String value) {
    if (value == null) return "未绑定代理";
    try {
      return "本地配置有效 · " + ProxyCatalog.Entry.decode(value).label;
    } catch (IllegalArgumentException invalid) {
      return "已存配置格式异常，请解除绑定或重新填写";
    }
  }

  private void previewScope() {
    kit.text("待绑定的示例账号 " + kit.owner + " · " + kit.account + "\n" + CHECK);
    kit.text(SCOPE);
  }

  private void preview(ProxyCatalog catalog) {
    kit.page("代理预览");
    kit.text(
        "可选 "
            + catalog.entries.size()
            + " · 重复 "
            + catalog.duplicates
            + " · 无效 "
            + catalog.invalid
            + " · 不支持 "
            + catalog.unsupported);
    if (catalog.decoded) kit.text("已在本地解码 Base64，行号按解码后的列表计算。");
    for (String problem : catalog.problems) kit.text(problem);
    if (catalog.invalid + catalog.unsupported > catalog.problems.size()) kit.text("仅列出前 5 个问题。");
    if (catalog.unsupported > 0) kit.text("已跳过在线订阅或不支持的协议。");
    if (!catalog.entries.isEmpty()) {
      previewScope();
      String[] labels = new String[catalog.entries.size() + 1];
      labels[0] = "请选择一条配置";
      for (int i = 1; i < labels.length; i++) {
        labels[i] =
            "第 " + catalog.sourceLines.get(i - 1) + " 行 · " + catalog.entries.get(i - 1).label;
      }
      Spinner choice = kit.choose("绑定目标", labels);
      kit.button(
          "确认所选配置",
          () -> {
            int index = choice.getSelectedItemPosition();
            if (index <= 0 || index >= labels.length) {
              kit.toast("请手动选择代理");
              return;
            }
            confirmBinding(labels[index], catalog.entries.get(index - 1));
          });
    }
    kit.button("放弃预览并返回", this::home);
  }

  private void confirmBinding(String label, ProxyCatalog.Entry selected) {
    kit.confirm(
        "为示例账号 " + kit.owner + " 保存代理？",
        label + "\n仅在本机加密保存这一条，如有旧配置将被替换。不会发起连接。\n" + CHECK + "\n" + SCOPE,
        () -> kit.save(slot, selected.encode(), this::home));
  }
}
