// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public final class HomeFilterTabsTest {
  private static List<String> titles(int count, int all, boolean show, boolean quick, boolean zh) {
    List<String> labels = new ArrayList<>();
    HomeFilterTabs.bind(count, all, show, quick, zh, (id, title, isAll) -> {
      if (isAll && id != all && id != count) throw new AssertionError("全部下标");
      if (HomeFilterTabs.isQuick(id) != (!isAll && title != null)) throw new AssertionError("下标冲突");
      labels.add(title == null ? "#" + id : title);
    });
    return labels;
  }

  @Test public void noFoldersAndEmptyStartup() {
    List<String> six = Arrays.asList("全部", "未读", "提到我", "群组", "私聊", "未静音");
    if (!six.equals(titles(0, -1, true, true, true))
        || !six.equals(titles(1, 0, false, true, true))) throw new AssertionError("首页六项");
  }

  @Test public void orderedFoldersAndHiddenAll() {
    if (!titles(3, 1, true, true, false).equals(Arrays.asList(
        "#0", "All", "Unread", "Mentions", "Groups", "Private", "Unmuted", "#2"))) {
      throw new AssertionError("用户目录错位");
    }
    if (!titles(3, 0, false, true, true).equals(Arrays.asList(
        "#1", "#2", "未读", "提到我", "群组", "私聊", "未静音"))) throw new AssertionError("隐藏全部");
  }

  @Test public void hideOrEditKeepsOnlyNativeFolders() {
    if (!titles(3, 0, true, false, true).equals(Arrays.asList("全部", "#1", "#2"))
        || !titles(3, 0, false, false, false).equals(Arrays.asList("#1", "#2"))) {
      throw new AssertionError("编辑中不能混入本地筛选");
    }
    if (!HomeFilterTabs.toggleLabel(true, true).equals("隐藏首页筛选")
        || !HomeFilterTabs.toggleLabel(false, false).equals("Show chat filters")) {
      throw new AssertionError("隐藏和恢复文案");
    }
  }
}
