# SPDX-License-Identifier: GPL-2.0-or-later
"""Bind both permission pages and their shared request helper to the reviewed source."""
from hashlib import sha256
import os
from pathlib import Path
import runpy
import subprocess
from tempfile import TemporaryDirectory

PIN = "de8f1c5249ce884b834ccd611c411c0e8afc3dbf"
BASE = "TMessagesProj/src/main/java/org/telegram/ui/"
DIALOGS = BASE + "DialogsActivity.java"
CONTACTS = BASE + "ContactsActivity.java"
PERMISSION_REQUEST = BASE + "Components/PermissionRequest.java"
P1_DIALOGS = "860b4234f2cb79764bc0b1d5dec8f38d894ecfe628246e8ae1070cbf1aa68808"
TASK_DIALOGS = "00ad0ac0fdb1132dfecb1a3b75c42e2e61dd9095760a79a306e1b4ab7fe05605"
PIN_DIALOGS = "a1946a13a93489944ca8b200b74f03a7e20ac0e6d59b9c62571db0c6082af8d3"
MENU_DIALOGS = "e4b87707c2eb03bbb47e04b86423617376490e98e29cce289728db30efa7a73a"
ACCOUNT_DIALOGS = "58cc0b63ed066ab7090aac4870f372cdcdc8357f9285afce07ac5ec7e2e5ba47"
CHAT_LAYER_DIALOGS = "137ef66c8c82f110ea1c8cca1c1dfd10ce67d5732b8f47a1ed24cc120c298fd5"
HOME_27C = "9740da04b46ae757bfdaae84d23f6e54a05838a5d1422463729aaba7ac7174f9"
HOME_27B = "bb66d2f2ebb44352bebd0029b69af177f9b7a41afff079168d3b7400adc35143"
PREVIOUS_PAGES = {
    DIALOGS: (ACCOUNT_DIALOGS, HOME_27C, HOME_27B, TASK_DIALOGS, P1_DIALOGS,
              "14630670664d1fce62880c2c64945a80242ff26709f78edc9e213ad3e90dcd46",
              "ef6f3e3c61401955fec1d91e3531568644e6dd705eefcb9ffc88df385e7c231b",
              "dcc5b59137b2f97b98e0184fb1735752d1591067a2263cfa4beda60695bc563b",
              "831c3401f569772e79c8833f5315b27d4d07e7a97626bc2691aa9c67f534e4cf",
              "06dbee7bd91d55b71b7465b040e1708172c7fe597694f1c21322d3326d17d5c2",
              "fe6afab5acd1ad8488c8b89a654529f09e01a88b1550a375091604cd41bf5b29",
              "4cdabeb91945e222aa077911af61aa4fcb7dadfbc8d80816ad20072afe393938"),
    CONTACTS: ("c7af3b9e0af3c2ac1286fbde99c75b805af9a23aea3509f55422e4a90deca75a",
              "b6f26260e824c59c5370c355f627d2e4fd30c7b991b37bad9ada3e743f7301e9",
               "403362959f658470f527ec38846451e541b7bc803f9bfccf8941f929c1acf0bc"),
    PERMISSION_REQUEST: ("9866818dd5d04cfc293818a25a88c4aa29cadbf0dfa8e7a3473a5e194cef3be8",),
}
EXPECTED = {
    DIALOGS: "f68bb00b7262d49a159befa66093f1b6cf741fe2ab625e9128212aebab1737ba",
    BASE + "Components/FilterTabsView.java": "9d40fdcbaacb5cd098c71327228ec17c259cdcf4f15f79f1b3c69cafa37658ed",
    BASE + "Adapters/DialogsAdapter.java": "7a93154381d42bfbc2af173bcb7fcb0417ce57e10d7c922d2f8746de0d132b77",
    CONTACTS: "b7ab19dbea2b69caf50621090df6585783ba0819be5c812be19690b14a0597a6",
    PERMISSION_REQUEST: "b873e1a6f2987b1c484224314c432bf2bc2b2fd082d3e7c1b42fde8040ab30ae",
}
PATCH = Path(__file__).resolve().parents[1] / "hosts/mercurygram/prompt-scope.patch"


def checked(repo, key):
    path = repo / key
    if not path.is_file() or path.is_symlink() or path.resolve() != repo.resolve() / key:
        raise SystemExit("缺少原始文件或目录含链接，请保留本地修改并检查 " + key)
    return path.read_bytes()


def verify(repo, *, slots=True, chat=True):
    for key, digest in EXPECTED.items():
        if key == DIALOGS and not slots:
            digest = HOME_27B
        elif key == DIALOGS and not chat:
            digest = HOME_27C
        if sha256(checked(repo, key)).hexdigest() != digest:
            raise SystemExit("权限相关源码和本次核验版本不一致，请先检查 " + key)


def task_home(page):
    """仅在 B3 的已验收首页菜单加入待办，保留权限层和筛选层原有校验。"""
    if sha256(page).hexdigest() != P1_DIALOGS:
        raise SystemExit("首页筛选层与已验收版本不一致，请检查 " + DIALOGS)
    anchor = b"        io.add(isCurrentThemeDark ? R.drawable.menu_day_mode_24 : R.drawable.menu_night_mode_24,"
    if page.count(anchor) != 1:
        raise SystemExit("首页菜单接入点缺失或重复，请检查 " + DIALOGS)
    return page.replace(anchor, b"""        if (initialDialogsType == DIALOGS_TYPE_DEFAULT && isMainDialogList() && !onlySelect
                && !searching && !isArchive() && !isCommunity()) {
            IllgramTasks.home(this, io);
        }
""" + anchor)


def compact_home(page, *, once=None):
    """在已校验的首页层上收起三个次常用筛选。文件夹和翻页仍然使用宿主编号。"""
    if once is None:
        once = runpy.run_path(str(Path(__file__).with_name("home_filters.py")))["once"]
    text = page.decode()
    text = once(text, "    private boolean homeFiltersEnabled() {", """
    private int groupedHomeFilter;
    private boolean selectGroupedHomeFilter;

    private boolean canChooseHomeFilter() {
        return homeFiltersEnabled() && homeFiltersVisible() && !searching && !isPaused()
                && !isFinishing() && getParentActivity() != null && getVisibleDialog() == null
                && !filterTabsView.isEditing() && !startedTracking && !tabsAnimationInProgress
                && !filterTabsView.isAnimatingIndicator() && currentAccount == UserConfig.selectedAccount
                && !SharedConfig.appLocked && !SharedConfig.isWaitingForPasscodeEnter;
    }

    private void chooseHomeFilter() {
        if (!canChooseHomeFilter()) return;
        final int account = currentAccount;
        final long user = getUserConfig().getClientUserId();
        final FilterTabsView tabs = filterTabsView;
        final boolean zh = IllgramFilters.chinese();
        final int[] result = {-1};
        AlertDialog picker = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(zh ? "筛选" : "Filters")
                .setItems(HomeFilterTabs.groupChoices(zh), (d, i) -> result[0] = HomeFilterTabs.GROUPS + i)
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null).create();
        showDialog(picker, ignored -> AndroidUtilities.runOnUIThread(() -> {
            if (tabs != filterTabsView || account != currentAccount || user == 0
                    || user != getUserConfig().getClientUserId() || !canChooseHomeFilter()
                    || !HomeFilterTabs.isGrouped(result[0])) return;
            groupedHomeFilter = result[0];
            selectGroupedHomeFilter = true;
            try {
                updateFilterTabs(true, false);
            } finally {
                selectGroupedHomeFilter = false;
            }
        }));
    }

    private boolean homeFiltersEnabled() {""")
    text = once(text, "                protected boolean homeFilterLine() {", """                public void scrollToTab(FilterTabsView.Tab tab, int position) {
                    if (HomeFilterTabs.isGrouped(tab.id)) {
                        chooseHomeFilter();
                        return;
                    }
                    super.scrollToTab(tab, position);
                }

                @Override
                protected boolean homeFilterLine() {""")
    text = once(text, "                public void onSamePageSelected() {", """                public void onSamePageSelected() {
                    if (HomeFilterTabs.isGrouped(filterTabsView.getCurrentTabId())) {
                        chooseHomeFilter();
                        return;
                    }""")
    text = once(text, "HomeFilterTabs.bind(filters.size(), all, filterTabsView.showAllChatsTab, quick,",
                "HomeFilterTabs.bindCompact(filters.size(), all, filterTabsView.showAllChatsTab, quick,")
    text = once(text, "IllgramFilters.chinese(), (id, title, isAll) -> {",
                "IllgramFilters.chinese(), groupedHomeFilter, (id, title, isAll) -> {")
    text = once(text, "        if (stable >= 0 && !filterTabsView.selectTabWithStableId(stable)) {", """
        if (quick && HomeFilterTabs.isGrouped(groupedHomeFilter)
                && (selectGroupedHomeFilter || HomeFilterTabs.isGrouped(stable))) stable = groupedHomeFilter;
        if (stable >= 0 && !filterTabsView.selectTabWithStableId(stable)) {""")
    return text.encode()


def render(repo, *, slots=True, chat=True):
    """只从固定提交重建五份页面，联编、安装、核对均使用相同字节。"""
    with TemporaryDirectory(prefix="illgram-contacts-") as folder:
        root = Path(folder).resolve()
        clean = {}
        for key in EXPECTED:
            clean[key] = subprocess.check_output(["git", "-C", repo, "show", PIN + ":" + key])
            dest = root / key
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(clean[key])
        env = {key: value for key, value in os.environ.items() if not key.startswith("GIT_")}
        env["GIT_CEILING_DIRECTORIES"] = str(root.parent)
        subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all",
                        *("--include=" + k for k in EXPECTED), PATCH], cwd=root, env=env, check=True)
        if BASE + "Components/FilterTabsView.java" in EXPECTED:
            filters = runpy.run_path(str(Path(__file__).with_name("home_filters.py")))
            files = {key: checked(root, key) for key in EXPECTED}
            pages = filters["prepare"](files)
            pages[DIALOGS] = task_home(pages[DIALOGS])
            if sha256(pages[DIALOGS]).hexdigest() != TASK_DIALOGS:
                raise SystemExit("待办菜单版本不一致，未加入防撤回提示。请核对 " + DIALOGS)
            pages[DIALOGS] = compact_home(pages[DIALOGS], once=filters["once"])
            for key, data in pages.items():
                if data != files[key]:
                    (root / key).write_bytes(data)
            # 此处会重建聊天首页，提示必须在权限、筛选、待办菜单和收起的筛选都已写入后接入。
            subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all", "--include=" + DIALOGS,
                            PATCH.with_name("recall-list-notice.patch")], cwd=root, env=env, check=True)
            verify(root, slots=False)
            if slots:
                subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all", "--include=" + DIALOGS,
                                PATCH.with_name("account-routes.patch")], cwd=root, env=env, check=True)
                verify(root, chat=False)
                if chat:
                    subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all", "--include=" + DIALOGS,
                                    PATCH.with_name("chat-modules.patch")], cwd=root, env=env, check=True)
        verify(root, slots=slots, chat=chat)
        return clean, {key: checked(root, key) for key in EXPECTED}


def prepare(repo, menu, *, update=False):
    clean, pages = render(repo)
    for key, original in clean.items():
        installed = checked(repo, key)
        digest = sha256(installed).hexdigest()
        prior = update and digest in PREVIOUS_PAGES.get(key, ())
        raw = key == DIALOGS and digest == CHAT_LAYER_DIALOGS
        if not prior and not raw and installed not in (original, pages[key], menu if key == DIALOGS else original):
            raise SystemExit("发现本地改动，请保留并使用干净的副本 " + key)
    return {repo / key: data for key, data in pages.items()}


if __name__ == "__main__":
    import sys
    verify(Path(sys.argv[1]).resolve())
