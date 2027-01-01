# SPDX-License-Identifier: GPL-2.0-or-later
"""B3 只生成字节或输出补丁。输入为权限层之后的三份文件，绝不就地写宿主。"""
from difflib import unified_diff
from hashlib import sha256
from pathlib import Path

BASE = "TMessagesProj/src/main/java/org/telegram/ui/"
DIALOGS = BASE + "DialogsActivity.java"
TABS = BASE + "Components/FilterTabsView.java"
ADAPTER = BASE + "Adapters/DialogsAdapter.java"
# B2 只移除了菜单注入两行。B3 校验两种精确输入，保留各自的菜单状态。
B2_BEFORE = "16c556f15474a06920e55be675fafcf76b94bd20e2d82b0b9a16c6b810368e94"
B2_AFTER = "860b4234f2cb79764bc0b1d5dec8f38d894ecfe628246e8ae1070cbf1aa68808"
BEFORE = {
    DIALOGS: "06dbee7bd91d55b71b7465b040e1708172c7fe597694f1c21322d3326d17d5c2",
    TABS: "c490623622c709ea2cc7268f8a511c071427791367f92b31a231c0f4bdba11ed",
    ADAPTER: "8dc91cf62d547007a0998443c336d398523b37ed48732771207ab1d4038c8064",
}
AFTER = {
    DIALOGS: "bc661e25aeaef9bb30d32c7df1c63fe9b7ece3f573f77c8fba445b7323d95ed5",
    TABS: "9d40fdcbaacb5cd098c71327228ec17c259cdcf4f15f79f1b3c69cafa37658ed",
    ADAPTER: "7a93154381d42bfbc2af173bcb7fcb0417ce57e10d7c922d2f8746de0d132b77",
}


def once(text, old, new):
    if text.count(old) != 1:
        raise ValueError("首页接入点缺失或不唯一：" + old.splitlines()[0])
    return text.replace(old, new)


def section(text, start, stop, replacement):
    left = text.index(start)
    right = text.index(stop, left)
    return once(text, text[left:right], replacement)


def dialogs(text):
    text = once(text, "package org.telegram.ui;", """package org.telegram.ui;

import org.fluxgram.ui.HomeFilterTabs;""")
    # 首页使用已有两个 ViewPage 和原来的手势动画。无文件夹时原生默认手势为归档。
    text = once(text, "initialDialogsType == DIALOGS_TYPE_FORWARD ||\n                                    SharedConfig",
                "initialDialogsType == DIALOGS_TYPE_FORWARD || homeFiltersVisible() ||\n                                    SharedConfig")
    text = once(text, "filterTabsView.getVisibility() == View.VISIBLE && SharedConfig.getChatSwipeAction(currentAccount) == SwipeGestureSettingsView.SWIPE_GESTURE_FOLDERS",
                "filterTabsView.getVisibility() == View.VISIBLE && (homeFiltersVisible() || SharedConfig.getChatSwipeAction(currentAccount) == SwipeGestureSettingsView.SWIPE_GESTURE_FOLDERS)")
    text = once(text, "return dialogsType == DIALOGS_TYPE_DEFAULT || dialogsType == 7 || dialogsType == 8;",
                "return dialogsType == DIALOGS_TYPE_DEFAULT || dialogsType == 7 || dialogsType == 8 || HomeFilterTabs.isQuick(dialogsType);")
    text = once(text, "|| isPageUnreadOnly(parentPage))", "|| isPageUnreadOnly(parentPage) || HomeFilterTabs.isQuick(parentPage.dialogsType))")
    text = once(text, "actionBar.setOnLongClickListener(v -> {", """actionBar.setOnLongClickListener(v -> {
                    if (filterTabsView != null && initialDialogsType == DIALOGS_TYPE_DEFAULT
                            && !onlySelect && !searching && !IllgramFilters.enabled(currentAccount)
                            && (!getUserConfig().mg.hideAllTab || getMessagesController().getDialogFilters().size() <= 1
                                || filterTabsView.currentTabIsDefault())) {
                        return confirmHomeFilters(true);
                    }""")
    text = once(text, "filterTabsView = new FilterTabsView(context, resourceProvider) {", """filterTabsView = new FilterTabsView(context, resourceProvider) {
                @Override
                protected boolean homeFilterLine() {
                    return hasTab(HomeFilterTabs.UNREAD);
                }

                @Override
                public void setIsEditing(boolean value) {
                    boolean changed = value != isEditing();
                    super.setIsEditing(value);
                    // 先退出快捷页，再让宿主按原始文件夹下标拖动和保存。
                    if (changed && homeFiltersEnabled() && getMessagesController().getDialogFilters().size() > 1) {
                        updateFilterTabs(true, false);
                    }
                }

                @Override
                public void toggleAllTabs(boolean show) {
                    if (!homeFiltersVisible()) {
                        super.toggleAllTabs(show);
                    } else if (showAllChatsTab != show) {
                        showAllChatsTab = show;
                        updateFilterTabs(true, false);
                    }
                }
""")
    text = once(text, "if (!tab.isDefault && (tab.id < 0", "if (!tab.isDefault && !HomeFilterTabs.isQuick(tab.id) && (tab.id < 0")
    text = once(text, "                    final MessagesController.DialogFilter dialogFilter;\n                    if (tabView.getId()",
                """                    if (HomeFilterTabs.isQuick(tabView.getId())) {
                        return confirmHomeFilters(false);
                    }
                    final MessagesController.DialogFilter dialogFilter;
                    if (tabView.getId()""")
    text = once(text, ".addIf(getMessagesController().getDialogFilters().size() > 1, R.drawable.tabs_reorder",
                """.addIf(defaultTab, R.drawable.msg_settings, HomeFilterTabs.toggleLabel(homeFiltersVisible(), IllgramFilters.chinese()), () -> confirmHomeFilters(!homeFiltersVisible()))
                            .addIf(getMessagesController().getDialogFilters().size() > 1, R.drawable.tabs_reorder""")
    text = once(text, "public void onDeletePressed(int id) {", """public void onDeletePressed(int id) {
                    if (HomeFilterTabs.isQuick(id)) return;""")
    text = once(text, "|| filterTabsView.currentTabIsDefault();",
                "|| filterTabsView.currentTabIsDefault() || HomeFilterTabs.isQuick(viewPages[0].selectedType);")
    text = once(text, "} else if (id == remove_from_folder) {", """} else if (id == remove_from_folder) {
                    if (HomeFilterTabs.isQuick(viewPages[0].selectedType)) return;""")
    # 根据稳定标识找自建文件夹，不再把标签位置直接当成文件夹下标。
    text = once(text, "        int index = filterTabsView.getTabsCount() - 1;", """        if (homeFiltersVisible()) {
            for (MessagesController.DialogFilter folder : getMessagesController().getDialogFilters()) {
                if (folder.id == fid) {
                    filterTabsView.selectTabByStableId(folder.isDefault() ? 0 : folder.localId);
                    return;
                }
            }
            return;
        }
        int index = filterTabsView.getTabsCount() - 1;""")
    text = section(text, "        if (viewPages[a].selectedType < 0", "            viewPages[a].dialogsType = initialDialogsType;",
                    """        int id = viewPages[a].selectedType;
        ArrayList<MessagesController.DialogFilter> folders = getMessagesController().getDialogFilters();
        boolean quick = HomeFilterTabs.isQuick(id);
        MessagesController.DialogFilter filter = id >= 0 && id < folders.size() ? folders.get(id) : null;
        if (quick) {
            viewPages[a].dialogsType = id;
            viewPages[a].listView.setScrollEnabled(true);
        } else if (filter == null && (filterTabsView == null || id != filterTabsView.getDefaultTabId())) {
            return;
        } else if (filter == null || filter.isDefault()) {
""")
    text = once(text, "viewPages[1].isLocked = filter.locked;", "viewPages[1].isLocked = filter != null && filter.locked;")
    text = once(text, "    private void updateFilterTabs(boolean force, boolean animated) {", HELPERS + """
    private void updateFilterTabs(boolean force, boolean animated) {""")
    text = once(text, "        if (filters.size() > 1) {\n            if (force || filterTabsView.getVisibility()",
                """        boolean quick = homeFiltersEnabled() && !filterTabsView.isEditing();
        boolean rebuildingHome = quick || homeFiltersVisible();
        if (quick || filters.size() > 1) {
            if (force || quick != homeFiltersVisible() || filterTabsView.getVisibility()""")
    start = text.index("                int id = filterTabsView.getCurrentTabId();")
    end = text.index("                for (int a = 0; a < viewPages.length; a++) {", start)
    original = text[start:end]
    text = once(text, original, """                if (rebuildingHome) {
                    updateCurrentTab |= bindHomeFilters(filters, quick);
                } else {
""" + "".join("    " + line for line in original.splitlines(True)) + "                }\n")
    text = once(text, "if (viewPages[a].selectedType >= filters.size()) {",
                "if (!rebuildingHome && viewPages[a].selectedType >= filters.size()) {")
    text = once(text, "if (filterTabsView.getVisibility() != View.GONE) {",
                "if (filterTabsView.getVisibility() != View.GONE || homeFiltersVisible()) {")
    text = once(text, "if (viewPages[0].selectedType != filterTabsView.getDefaultTabId()) {",
                """if (homeFiltersVisible()) {
                    filterTabsView.removeTabs();
                    filterTabsView.finishAddingTabs(false);
                }
                int landing = Math.max(0, filterTabsView.getDefaultTabId());
                if (viewPages[0].selectedType != landing || viewPages[0].dialogsType != initialDialogsType) {""")
    text = once(text, "viewPages[0].selectedType = filterTabsView.getDefaultTabId();",
                "viewPages[0].selectedType = landing;")
    text = once(text, "        super.onResume();\n        listViewTick();", """        super.onResume();
        if (filterTabsView != null && !filterTabsView.isEditing() && homeFiltersEnabled() != homeFiltersVisible()) {
            updateFilterTabs(true, false);
        }
        listViewTick();""")
    text = once(text, "if (invoked && !getUserConfig().mg.hideAllTab) {", """if (invoked && homeFiltersVisible() && getUserConfig().mg.hideAllTab) {
                filterTabsView.selectFirstTab();
            } else if (invoked && !getUserConfig().mg.hideAllTab) {""")
    text = once(text, "if (visibleItemCount > 0 && lastVisibleItem >= getDialogsArray(currentAccount, viewPage.dialogsType, folderId, dialogsListFrozen).size() - 10 ||",
                """if (visibleItemCount > 0 && lastVisibleItem >= (HomeFilterTabs.isQuick(viewPage.dialogsType)
                ? viewPage.dialogsAdapter.getDialogsCount()
                : getDialogsArray(currentAccount, viewPage.dialogsType, folderId, dialogsListFrozen).size()) - 10 ||""")
    text = once(text, "viewPage.dialogsType == 8 || isPageUnreadOnly(viewPage)", "viewPage.dialogsType == 8 || HomeFilterTabs.isQuick(viewPage.dialogsType) || isPageUnreadOnly(viewPage)")
    text = once(text, "return page != null && isDialogsTypeUnreadOnly(page.dialogsType);",
                "return page != null && (HomeFilterTabs.dropsRead(page.dialogsType) || isDialogsTypeUnreadOnly(page.dialogsType));")
    text = once(text, "            updateVisibleRows(mask);\n            if (filterTabsView", """            if ((mask & (MessagesController.UPDATE_MASK_READ_DIALOG_MESSAGE | MessagesController.UPDATE_MASK_CHAT)) != 0) {
                refreshHomeFilters();
            }
            updateVisibleRows(mask);
            if (filterTabsView""")
    text = once(text, "} else if (id == NotificationCenter.notificationsSettingsUpdated) {", """} else if (id == NotificationCenter.notificationsSettingsUpdated) {
            refreshHomeFilters();""")
    text = once(text, "        if (dialogsType == DIALOGS_TYPE_DEFAULT) {\n            if (folderId == 0 && isAllChatsUnreadOnlyList())",
                """        if (folderId == 0 && HomeFilterTabs.isQuick(dialogsType)) {
            return IllgramFilters.select(messagesController, dialogsType, messagesController::isDialogUnreadForList);
        }
        if (dialogsType == DIALOGS_TYPE_DEFAULT) {
            if (folderId == 0 && isAllChatsUnreadOnlyList())""")
    return text


HELPERS = """    private boolean homeFiltersEnabled() {
        return filterTabsView != null && initialDialogsType == DIALOGS_TYPE_DEFAULT && folderId == 0
                && communityId == 0 && !onlySelect && !inPreviewMode && TextUtils.isEmpty(searchString)
                && IllgramFilters.enabled(currentAccount);
    }

    private boolean homeFiltersVisible() {
        return filterTabsView != null && filterTabsView.hasTab(HomeFilterTabs.UNREAD);
    }

    private boolean confirmHomeFilters(boolean show) {
        if (getParentActivity() == null || filterTabsView == null || filterTabsView.isEditing()
                || startedTracking || tabsAnimationInProgress || filterTabsView.isAnimatingIndicator()) return false;
        final int account = currentAccount;
        final boolean zh = IllgramFilters.chinese();
        final String title = HomeFilterTabs.toggleLabel(!show, zh);
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(title);
        if (!show) builder.setMessage(zh ? "长按聊天首页顶栏可重新显示筛选。" : "Long press the chats header to show filters again.");
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        builder.setPositiveButton(title, (dialog, which) -> {
            if (currentAccount != account || filterTabsView == null) return;
            IllgramFilters.setEnabled(account, show);
            updateFilterTabs(true, true);
        });
        showDialog(builder.create());
        return true;
    }

    private void refreshHomeFilters() {
        if (viewPages == null || dialogsListFrozen) return;
        for (ViewPage page : viewPages) {
            if (page != null && HomeFilterTabs.isQuick(page.dialogsType) && page.getVisibility() == View.VISIBLE) {
                page.updateList(false);
            }
        }
    }

    private boolean bindHomeFilters(ArrayList<MessagesController.DialogFilter> filters, boolean quick) {
        int stable = filterTabsView.getCurrentTabStableId();
        int previous = viewPages[0].selectedType;
        int all = filters.indexOf(findDefaultDialogFilter());
        filterTabsView.resetTabId();
        filterTabsView.removeTabs();
        HomeFilterTabs.bind(filters.size(), all, filterTabsView.showAllChatsTab, quick,
                IllgramFilters.chinese(), (id, title, isAll) -> {
                    if (title != null) {
                        filterTabsView.addTab(id, isAll ? 0 : id, title, false, isAll, false);
                    } else {
                        MessagesController.DialogFilter folder = filters.get(id);
                        filterTabsView.addTab(id, folder.localId, folder.name, folder.entities,
                                folder.title_noanimate, false, folder.locked);
                    }
                });
        if (stable >= 0 && !filterTabsView.selectTabWithStableId(stable)) {
            filterTabsView.selectTabWithStableId(0);
        }
        viewPages[0].selectedType = filterTabsView.getCurrentTabId();
        return previous != viewPages[0].selectedType || stable != filterTabsView.getCurrentTabStableId();
    }
"""


def tabs(text):
    text = once(text, "    private void drawSelector(Canvas canvas) {", """    protected boolean homeFilterLine() {
        return false;
    }

    private void drawSelector(Canvas canvas) {""")
    text = once(text, "            final float add = additionalTabWidth / 2f;", """            if (homeFilterLine()) {
                int bottom = listView.getBottom();
                selectorDrawable.setBounds((int) indicatorX - dp(4), bottom - dp(3),
                        (int) (indicatorX + indicatorWidth) + dp(4), bottom);
                selectorDrawable.draw(canvas);
                canvas.restore();
                return;
            }
            final float add = additionalTabWidth / 2f;""")
    text = once(text, "if (showAllChatsTab && firstTab != null)", "if (!homeFilterLine() && showAllChatsTab && firstTab != null)")
    return text


def adapter(text):
    text = once(text, "package org.telegram.ui.Adapters;", """package org.telegram.ui.Adapters;

import org.fluxgram.ui.HomeFilterTabs;""")
    text = once(text, "    public int dialogsEmptyType() {", """    public int dialogsEmptyType() {
        if (HomeFilterTabs.isQuick(dialogsType)) {
            if (!MessagesController.getInstance(currentAccount).isDialogsEndReached(folderId)) {
                return DialogsEmptyCell.TYPE_FILTER_ADDING_CHATS;
            }
            return dialogsType == HomeFilterTabs.UNREAD ? DialogsEmptyCell.TYPE_FILTER_NO_UNREAD_CHATS
                    : DialogsEmptyCell.TYPE_FILTER_NO_CHATS_TO_DISPLAY;
        }""")
    text = once(text, "if (dialogsType != 7 && dialogsType != 8 && lastDialogsEmptyType",
                "if (!HomeFilterTabs.isQuick(dialogsType) && dialogsType != 7 && dialogsType != 8 && lastDialogsEmptyType")
    text = once(text, "if (dialogsCount == 0 && forceUpdatingContacts && !unreadOnly)",
                "if (dialogsCount == 0 && forceUpdatingContacts && !unreadOnly && !HomeFilterTabs.isQuick(dialogsType))")
    text = once(text, "dialogsType != 7 && dialogsType != 8 && !unreadOnly)",
                "dialogsType != 7 && dialogsType != 8 && !unreadOnly && !HomeFilterTabs.isQuick(dialogsType))")
    return once(text, "if (communityId == 0 && !forceShowEmptyCell && dialogsType != 7",
                "if (communityId == 0 && !forceShowEmptyCell && !HomeFilterTabs.isQuick(dialogsType) && dialogsType != 7")


def prepare(pages):
    """返回新映射，拒绝未知基线和非本层生成的修改。"""
    result = dict(pages)
    for key, change in ((DIALOGS, dialogs), (TABS, tabs), (ADAPTER, adapter)):
        digest = sha256(pages[key]).hexdigest()
        b2 = key == DIALOGS and digest in (B2_BEFORE, B2_AFTER)
        expected = B2_AFTER if b2 else AFTER[key]
        if digest == expected:
            continue
        if digest != (B2_BEFORE if b2 else BEFORE[key]):
            raise ValueError("宿主源码已变化，请先核对 " + key)
        result[key] = change(pages[key].decode()).encode()
        if sha256(result[key]).hexdigest() != expected:
            raise ValueError("生成结果与验收摘要不同 " + key)
    return result


def patch(root):
    pages = {key: (root / key).read_bytes() for key in BEFORE}
    for key, data in prepare(pages).items():
        yield from unified_diff(pages[key].decode().splitlines(True), data.decode().splitlines(True),
                                fromfile="a/" + key, tofile="b/" + key)


if __name__ == "__main__":
    import sys
    sys.stdout.writelines(patch(Path(sys.argv[1])))
