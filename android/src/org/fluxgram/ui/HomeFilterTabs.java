// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

/** 首页标签的视图绑定。保留原生文件夹的编号、顺序和富文本标题。 */
public final class HomeFilterTabs {
  private HomeFilterTabs() {}

  // 宿主的页号、文件夹下标和本次进程内递增的 localId 都从小整数开始。
  public static final int UNREAD = 0x51000001;
  public static final int MENTIONS = UNREAD + 1;
  public static final int GROUPS = UNREAD + 2;
  public static final int PRIVATE = UNREAD + 3;
  public static final int UNMUTED = UNREAD + 4;

  private static final String[] ZH = {"全部", "未读", "提到我", "群组", "私聊", "未静音"};
  private static final String[] EN = {"All", "Unread", "Mentions", "Groups", "Private", "Unmuted"};

  public static boolean isQuick(int id) {
    return id >= UNREAD && id <= UNMUTED;
  }

  public static boolean dropsRead(int id) {
    return id == UNREAD || id == MENTIONS;
  }

  public static boolean isGrouped(int id) {
    return id >= GROUPS && id <= UNMUTED;
  }

  public static String[] groupChoices(boolean zh) {
    String[] labels = zh ? ZH : EN;
    return new String[]{labels[3], labels[4], labels[5]};
  }

  /** 保留每个筛法的取数编号，只让当前选项占一个标签位置。 */
  public static void bindCompact(int count, int allIndex, boolean showAll, boolean quick,
                                 boolean zh, int selected, Target target) {
    bind(count, allIndex, showAll, quick, zh, (id, title, all) -> {
      if (!isGrouped(id)) target.add(id, title, all);
      else if (id == GROUPS) {
        if (isGrouped(selected)) target.add(selected, groupChoices(zh)[selected - GROUPS] + " ▾", false);
        else target.add(GROUPS, zh ? "筛选" : "Filters", false);
      }
    });
  }

  public static String toggleLabel(boolean visible, boolean zh) {
    if (visible) return zh ? "隐藏首页筛选" : "Hide chat filters";
    return zh ? "显示首页筛选" : "Show chat filters";
  }

  public interface Target {
    void add(int id, String title, boolean all);
  }

  /** title 为空时由宿主直接绑定用户文件夹。尚未加载文件夹时也能使用全部。 */
  public static void bind(int count, int allIndex, boolean showAll, boolean quick,
                          boolean zh, Target target) {
    String[] labels = zh ? ZH : EN;
    boolean visibleAll = showAll || count == 0 || (count == 1 && allIndex == 0);
    if (allIndex < 0 && visibleAll) target.add(count, labels[0], true);
    for (int i = 0; i < count; i++) {
      if (i != allIndex) target.add(i, null, false);
      else if (visibleAll) target.add(i, labels[0], true);
      if (quick && i == allIndex && visibleAll) addQuick(labels, target);
    }
    if (quick && (!visibleAll || allIndex < 0)) addQuick(labels, target);
  }

  private static void addQuick(String[] labels, Target target) {
    for (int i = 1; i < labels.length; i++) target.add(UNREAD + i - 1, labels[i], false);
  }
}
