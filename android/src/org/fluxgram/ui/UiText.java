// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.res.Resources;
import java.util.Locale;

/** 仅处理扩展提供的界面文字，聊天、账号名和草稿原文不参与翻译。 */
public final class UiText {
  private UiText() {}

  public static Locale locale() {
    // 宿主会用应用内语言重设 Locale.getDefault()，系统语言需单独读取。
    Locale system = Resources.getSystem().getConfiguration().locale;
    return "zh".equals(system.getLanguage()) ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH;
  }

  public static String pick(String zh, String en) {
    // 首页和联系人页的权限提示按版本摘要锁定，仍写旧名 illgram。只在显示时换成正式名称。
    return (locale() == Locale.ENGLISH ? en : zh).replace("illgram", "illugram");
  }

  public static String suffix(long n, String zh, String one, String other) {
    return pick(zh, n == 1 ? one : other);
  }

  // 隔离演示的原始样例是固定值。只转换显示名称，不翻译用户输入或改写请求。
  public static String exampleLabel(String source) {
    if (locale() != Locale.ENGLISH) return source;
    switch (source) {
      case "聊天列表": return "Chats";
      case "搜索": return "Search";
      case "设置": return "Settings";
      case "联系人": return "Contacts";
      case "新建群组": return "New group";
      case "新建频道": return "New channel";
      case "新建频道介绍": return "New channel introduction";
      case "账号选择": return "Account selection";
      case "选择账号": return "Choose account";
      case "聊天外观": return "Chat appearance";
      case "隐私": return "Privacy";
      case "通知和声音": return "Notifications and sounds";
      case "数据与存储": return "Data and storage";
      case "聊天文件夹": return "Chat folders";
      case "节能模式": return "Power saving";
      case "语言": return "Language";
      case "归档设置": return "Archive settings";
      case "自动夜间模式": return "Auto-night mode";
      case "请打开设置页": return "Please open Settings";
      case "帮我找一下语言设置": return "Find language settings";
      case "回到聊天列表": return "Go back to Chats";
      case "打开搜索和设置": return "Open Search and Settings";
      default:
        return source.startsWith("打开") ? "Open " + exampleLabel(source.substring(2)) : source;
    }
  }

  public static String exampleSource(String label, String[] examples) {
    for (String source : examples) if (exampleLabel(source).equals(label)) return source;
    return label;
  }

  public static String review(int unread, int mentions, boolean muted, String original) {
    if (locale() != Locale.ENGLISH) return original;
    String counts = unread > 0 ? unread + " unread" : "";
    if (mentions > 0) {
      counts += (counts.isEmpty() ? "" : " · ") + mentions + (mentions == 1 ? " mention" : " mentions");
    }
    return muted ? counts + " · Muted" : counts;
  }

  /** 仅在展示时转换固定诊断事件，保留时间戳、服务标识和外部错误原文。 */
  public static String pushEvent(String event) {
    if (event == null || locale() == Locale.ENGLISH) return event;
    switch (event) {
      case "endpoint changed, revoking old token": return "推送地址已更改，正在撤销旧令牌";
      case "endpoint unchanged": return "推送地址未变";
      case "not registered: built-in FCM without a gateway": return "未注册，内置 FCM 缺少网关";
      case "wake-up": return "唤醒应用";
      case "push": return "收到推送";
      case "push (decrypt failed)": return "收到推送，解密失败";
      case "nothing received for a day, taking a fresh endpoint": return "一天未收到推送，正在获取新地址";
      case "direct push: dropping the extra token": return "直接推送，正在移除多余令牌";
      case "disabled by the user": return "已手动关闭";
      case "unregistered by the distributor": return "推送服务已取消注册";
      default:
        if (event.startsWith("endpoint: ")) return "推送地址：" + event.substring("endpoint: ".length());
        if (event.startsWith("register -> ")) return "注册 → " + event.substring("register -> ".length());
        if (event.startsWith("switch -> ")) return "切换 → " + event.substring("switch -> ".length());
        if (event.startsWith("re-register -> ")) return "重新注册 → " + event.substring("re-register -> ".length());
        return event.replaceFirst("^no answer from (.+) after (\\d+)s$", "$1 在 $2 秒内未响应")
            .replaceFirst("^retry registration \\(next in (\\d+)s\\)$", "正在重试注册（下次重试在 $1 秒后）");
    }
  }

  public static String pushEvents(String events) {
    if (locale() == Locale.ENGLISH || events.isEmpty()) return events;
    String[] lines = events.split("\n", -1);
    for (int i = 0; i < lines.length; i++) {
      int start = lines[i].matches("\\d\\d/\\d\\d \\d\\d:\\d\\d:\\d\\d .*") ? 15 : 0;
      lines[i] = lines[i].substring(0, start) + pushEvent(lines[i].substring(start));
    }
    return android.text.TextUtils.join("\n", lines);
  }
}
