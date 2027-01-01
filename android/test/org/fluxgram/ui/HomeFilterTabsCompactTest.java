// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public final class HomeFilterTabsCompactTest {
  private static List<String> labels(int count, int all, boolean show, boolean quick, boolean zh, int selected) {
    List<String> labels = new ArrayList<>();
    List<Integer> ids = new ArrayList<>();
    HomeFilterTabs.bindCompact(count, all, show, quick, zh, selected, (id, title, isAll) -> {
      if (ids.contains(id)) throw new AssertionError("重复页号 " + id);
      ids.add(id);
      if (isAll && id != all && id != count) throw new AssertionError("全部下标");
      if (HomeFilterTabs.isQuick(id) != (!isAll && title != null)) throw new AssertionError("下标冲突");
      if (HomeFilterTabs.isGrouped(id) && id != (HomeFilterTabs.isGrouped(selected) ? selected : HomeFilterTabs.GROUPS)) {
        throw new AssertionError("选项与实际取数编号不一致");
      }
      labels.add(title == null ? "#" + id : title);
    });
    return labels;
  }

  @Test public void compactDefaultAndMissingAll() {
    List<String> four = Arrays.asList("全部", "未读", "提到我", "筛选");
    for (int invalid : new int[]{0, -1, HomeFilterTabs.MENTIONS, HomeFilterTabs.UNMUTED + 1}) {
      if (!four.equals(labels(0, -1, true, true, true, invalid))
          || !four.equals(labels(1, 0, false, true, true, invalid))) throw new AssertionError("启动时应为四项");
    }
    if (!labels(3, 1, true, true, false, 0).equals(Arrays.asList("#0","All","Unread","Mentions","Filters","#2"))) {
      throw new AssertionError("移动全部时自建文件夹顺序改变");
    }
    if (!labels(3, 0, false, true, true, 0).equals(Arrays.asList("#1","#2","未读","提到我","筛选"))) {
      throw new AssertionError("用户隐藏的全部不应恢复");
    }
  }

  @Test public void eachChoiceUsesOneSlotAndEditingDoesNotLeakLocalTabs() {
    for (boolean zh : new boolean[]{true, false}) {
      String[] choices = zh ? new String[]{"群组", "私聊", "未静音"} : new String[]{"Groups", "Private", "Unmuted"};
      if (!Arrays.equals(choices, HomeFilterTabs.groupChoices(zh))) throw new AssertionError("筛选选项顺序");
      for (int i = 0; i < choices.length; ++i) {
        int id = HomeFilterTabs.GROUPS + i;
        List<String> tabs = labels(3, 1, true, true, zh, id);
        if (tabs.size() != 6 || !tabs.get(4).contains(choices[i]) || !"#2".equals(tabs.get(5))) {
          throw new AssertionError("筛选项错位 " + tabs);
        }
        if (!labels(3, 0, false, false, zh, id).equals(Arrays.asList("#1", "#2"))) {
          throw new AssertionError("编辑或关闭筛选时，不能显示快捷标签");
        }
      }
    }
  }
}
