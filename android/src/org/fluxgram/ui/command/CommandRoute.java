// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

/** Only the local host knows what each destination does. Never accept URL or argument payloads. */
public enum CommandRoute {
  CHAT_LIST("聊天列表"), SEARCH("搜索"), SETTINGS("设置"), CONTACTS("联系人"),
  GROUP("新建群组"), CHANNEL("新建频道介绍"), ACCOUNT("账号选择"),
  APPEARANCE("聊天外观"), PRIVACY("隐私"), NOTIFICATIONS("通知和声音"),
  STORAGE("数据与存储"), FOLDERS("聊天文件夹"), POWER("节能模式"),
  LANGUAGE("语言"), ARCHIVE("归档设置"), NIGHT("自动夜间模式");

  public final String title;
  CommandRoute(String title) { this.title = title; }

  static String instructions() {
    StringBuilder out = new StringBuilder(
        "只判断用户希望打开的客户端页面。只返回一个对应的英文代号，不要解释或附加标点。"
        + "不执行操作。多项要求、无法确定、发送、删除、修改设置、直接切换账号等一律返回 NONE。"
        + "仅可打开页面，账号由用户自行选择。可用页面如下。");
    for (CommandRoute route : values()) {
      out.append('\n').append(route.name()).append('=').append(route.title);
    }
    return out.toString();
  }
}
