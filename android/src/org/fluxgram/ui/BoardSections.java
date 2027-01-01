// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import org.fluxgram.core.Desk;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.ui.NativeMenu.Target;

/** 原生设置一次只打开一个工具。离线样例和导出文件查看器保留自己的标签与筛选。 */
final class BoardSections {
  final boolean nativePage;
  private Target target;

  BoardSections(boolean nativePage) {
    this.nativePage = nativePage;
  }

  void select(Target next) {
    if (nativePage) target = next;
  }

  Target current() { return target; }

  boolean waiting() { return nativePage && target == null; }
  boolean archive() { return target == Target.ARCHIVE; }
  boolean review() { return target == Target.REVIEW; }
  boolean search() { return target == Target.SEARCH; }

  String title() {
    return (target == null ? Target.SEARCH : target).displayLabel();
  }

  String empty(String query, boolean tasks) {
    if (query.isEmpty()) {
      if (review()) return UiText.pick("暂时没有待审批草稿", "No pending drafts");
      if (target == Target.ACCOUNTS) return UiText.pick("没有可显示的普通聊天，请先打开聊天列表", "No regular chats to show. Open your chat list first.");
      if (search()) return UiText.pick("输入关键词搜索聊天", "Enter a keyword to find chats");
      if (tasks) return UiText.pick("暂时没有待办", "No tasks yet");
    }
    return UiText.pick("没有匹配的聊天", "No matching chats");
  }

  boolean includes(Chat chat, Desk desk, String query) {
    if (review()) return desk.pending(chat) != null;
    if (search()) return !query.isEmpty();
    return target == Target.PERMISSIONS || target == Target.ACCOUNTS;
  }
}
