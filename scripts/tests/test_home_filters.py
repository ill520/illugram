# SPDX-License-Identifier: GPL-2.0-or-later
"""只用三个宿主源文件和合成聊天，执行首页接线及回退检查。"""
import importlib.util
from hashlib import sha256
import os
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources

ROOT = Path(__file__).resolve().parents[2]
BASE = "TMessagesProj/src/main/java/org/telegram/ui/"
PATHS = tuple(BASE + name + ".java" for name in
              ("DialogsActivity", "Components/FilterTabsView", "Adapters/DialogsAdapter"))
VIEW = ROOT / "android/src/org/fluxgram/ui/HomeFilterTabs.java"
BRIDGE = ROOT / "integration/src/org/telegram/ui/IllgramFilters.java"


def sources():
    # 验收副本已有权限层。历史回归使用固定提交和单独应用的权限补丁。
    host = os.getenv("ILLGRAM_B3_HOST")
    if host:
        return {p: (Path(host) / p).read_bytes() for p in PATHS}
    result = dict(zip(PATHS, (s.encode() for s in patched_sources(*PATHS))))
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder) / PATHS[0]
        path.parent.mkdir(parents=True)
        path.write_bytes(result[PATHS[0]])
        # 全部补丁中的账号槽位实际在首页生成末尾接入。先精确退回历史探针所需的固定版。
        overlay = runpy.run_path(str(ROOT / "scripts/prompt_overlay.py"))
        if sha256(path.read_bytes()).hexdigest() != overlay["CHAT_LAYER_DIALOGS"]:
            raise ValueError("待还原的聊天首页版本不符")
        subprocess.run(["git", "apply", "--no-index", "--reverse", "--include=" + PATHS[0],
                        ROOT / "hosts/mercurygram/chat-modules.patch"], cwd=folder, check=True)
        if sha256(path.read_bytes()).hexdigest() != overlay["ACCOUNT_DIALOGS"]:
            raise ValueError("待还原的账号槽位首页版本不符")
        subprocess.run(["git", "apply", "--no-index", "--reverse", "--include=" + PATHS[0],
                        ROOT / "hosts/mercurygram/account-routes.patch"], cwd=folder, check=True)
        if sha256(path.read_bytes()).hexdigest() != overlay["PIN_DIALOGS"]:
            raise ValueError("首页未还原到固定提交")
        subprocess.run(["git", "apply", "--no-index", "--include=" + PATHS[0],
                        ROOT / "hosts/mercurygram/prompt-scope.patch"], cwd=folder, check=True)
        result[PATHS[0]] = path.read_bytes()
    return result


class HomeFiltersTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.before = sources()
        cls.after = cls.before
        script = ROOT / "scripts/home_filters.py"
        if script.exists() and not os.getenv("ILLGRAM_B3_BASELINE"):
            spec = importlib.util.spec_from_file_location("home_filters", script)
            cls.layer = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(cls.layer)
            cls.after = cls.layer.prepare(cls.before)

    def test_native_pages(self):
        page, tabs, adapter = (self.after[p].decode() for p in PATHS)
        self.assertTrue("IllgramFilters.select(" in page, "原首页没有筛选数据源")
        for hook in ("HomeFilterTabs.bind(", "IllgramFilters.setEnabled(",
                     "filterTabsView.getNextPageId(forward)", "filterTabsView.selectTabWithId(",
                     "filterTabsView.selectTabWithStableId(", "homeFiltersVisible()",
                     "HomeFilterTabs.isQuick(viewPages[0].selectedType)",
                     "viewPage.dialogsAdapter.getDialogsCount()", "refreshHomeFilters()"):
            self.assertTrue(hook in page, hook)
        self.assertIn("if (homeFilterLine())", tabs)
        self.assertIn("HomeFilterTabs.isQuick(dialogsType)", adapter)
        self.assertIn("TYPE_FILTER_NO_CHATS_TO_DISPLAY", adapter)
        self.assertEqual(page.count("getMessagesController().selectDialogFilter("),
                         self.before[PATHS[0]].decode().count("getMessagesController().selectDialogFilter("))

    def test_replay_and_drift(self):
        self.assertTrue(self.after != self.before, "尚未安装首页补丁")
        self.assertEqual(self.layer.prepare(self.after), self.after)
        # 在含旧菜单的验收副本和移除旧入口的 B2 基线上都不得重新引入菜单。
        old = (b"        // Illgram: main chat menu only.\n"
               b"        if (!onlySelect) IllgramMenuActivity." + b"prepend(this, io, isCurrentThemeDark);\n")
        clean = {**self.before, PATHS[0]: self.before[PATHS[0]].replace(old, b"")}
        merged = self.layer.prepare(clean)
        self.assertTrue(merged[PATHS[0]] == self.after[PATHS[0]].replace(old, b""))
        self.assertEqual(merged, self.layer.prepare(merged))
        for path in PATHS:
            with self.assertRaises(ValueError):
                self.layer.prepare({**self.before, path: self.before[path] + b"// local edit\n"})

    def test_synthetic_chats(self):
        self.assertTrue(BRIDGE.is_file() and VIEW.is_file(), "缺少首页实现")
        self.assertTrue(b"bindHomeFilters(" in self.after[PATHS[0]], "宿主未接入标签绑定")
        with tempfile.TemporaryDirectory() as tmp:
            run_probe(Path(tmp), self.after[PATHS[0]].decode(), self.after[PATHS[1]].decode())

    def test_compact_host_pages(self):
        overlay = runpy.run_path(str(ROOT / "scripts/prompt_overlay.py"))
        page = overlay["compact_home"](self.after[PATHS[0]], once=self.layer.once).decode()
        with tempfile.TemporaryDirectory() as tmp:
            run_probe(Path(tmp), page, self.after[PATHS[1]].decode(), compact=True)
        if not os.getenv("ILLGRAM_B3_HOST"):
            host = Path(os.getenv("FLUXGRAM_TEST_HOST") or ROOT.parents[1] / "host").resolve()
            _, final = overlay["render"](host)
            self.assertEqual(final[PATHS[1]], self.after[PATHS[1]])
            self.assertEqual(final[PATHS[2]], self.after[PATHS[2]])
            self.assertIn(b"HomeFilterTabs.bindCompact(", final[PATHS[0]])
            self.assertIn(b"AccountSlots<Boolean> dialogsLoaded", final[PATHS[0]])
            self.assertNotIn(b"dialogsLoaded[", final[PATHS[0]])


# 替身只供离线编译。执行真实绑定、宿主页切换和筛选数据源，不另写一份筛选规则。
STUBS = {
    "Test": "package org.junit; public @interface Test {}",
    "TLRPC": """package org.telegram.tgnet;
public class TLRPC {
    public static class Dialog {
        public long id;
        public int unread_count, unread_mentions_count;
        public boolean unread_mark;
        public Dialog(long value) { id = value; }
    }
    public static class TL_dialogFolder extends Dialog { public TL_dialogFolder() { super(99); } }
    public static class Chat {
        public long id;
        public boolean channel, megagroup, forum, monoforum;
        public Chat(long value) { id = value; }
    }
}""",
    "DialogObject": """package org.telegram.messenger;
public class DialogObject {
    public static boolean isChatDialog(long id) { return id < 0; }
    public static boolean isUserDialog(long id) { return id > 0 && id < 1000; }
    public static boolean isEncryptedDialog(long id) { return id == 1000; }
    public static boolean isFolderDialogId(long id) { return id == 1001; }
}""",
    "ChatObject": """package org.telegram.messenger;
import org.telegram.tgnet.TLRPC.Chat;
public class ChatObject {
    public static boolean isChannelAndNotMegaGroup(Chat c) { return c.channel && !c.megagroup; }
    public static boolean isMonoForum(Chat c) { return c.monoforum; }
}""",
    "UiText": """package org.fluxgram.ui;
public class UiText {
    public static java.util.Locale locale() { return java.util.Locale.CHINA; }
}""",
    "MessagesController": """package org.telegram.messenger;
import java.util.*;
import org.telegram.tgnet.TLRPC.*;
public class MessagesController {
    public static class DialogFilter {
        public int localId; public String name; public Object entities;
        public boolean title_noanimate, locked;
        public DialogFilter(int id) { localId = id; name = "#" + id; }
        public boolean isDefault() { return localId == 0; }
    }
    public static class Settings {
        Boolean value;
        public boolean getBoolean(String key, boolean fallback) { return value == null ? fallback : value; }
        public Settings edit() { return this; }
        public Settings putBoolean(String key, boolean v) { value = v; return this; }
        public void apply() {}
    }
    static Settings[] prefs = {new Settings(), new Settings()};
    public static Settings getMainSettings(int account) { return prefs[account]; }
    public ArrayList<Dialog> source = new ArrayList<>();
    public ArrayList<DialogFilter> folders = new ArrayList<>();
    public ArrayList<DialogFilter> getDialogFilters() { return folders; }
    public int selected = -1;
    public void selectDialogFilter(DialogFilter f, int slot) { selected = f.localId; }
    public Map<Long,Chat> chats = new HashMap<>();
    public Set<Long> muted = new HashSet<>();
    public Chat getChat(long id) { return chats.get(id); }
    public boolean isDialogMuted(long id, long topic) { return muted.contains(id); }
    public ArrayList<Dialog> getDialogs(int folder) { assert folder == 0; return source; }
    public boolean isDialogUnreadForList(Dialog d) {
        return d.unread_mark || d.unread_count > 0 || d.unread_mentions_count > 0;
    }
    public MessagesController getTopicsController() { return this; }
    public Object getTopics(long id) { return id == 4 ? this : null; }
    public int[] getForumUnreadCount(long id) { return new int[]{0, 1}; }
}""",
}

PROBE = """package org.telegram.ui;
import java.util.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.messenger.*;
import org.telegram.messenger.MessagesController.DialogFilter;
import org.fluxgram.ui.*;
import static org.fluxgram.ui.HomeFilterTabs.*;

public class Probe {
    static class Tabs {
        interface Lookup { int get(int key, int fallback); }
        boolean showAllChatsTab = true;
        List<Integer> ids = new ArrayList<>(), stable = new ArrayList<>();
        int currentPosition = -1, selectedTabId = -1, all = -1;
        int manualScrollingToPosition, manualScrollingToId;
        float animatingIndicatorProgress;
        Tabs listView = this;
        Lookup idToPosition = (key, fallback) -> ids.indexOf(key);
        Lookup positionToId = (key, fallback) -> key < 0 || key >= ids.size() ? fallback : ids.get(key);
        void invalidateViews() {}
        void invalidate() {}
        void scrollToChild(int p) { assert p >= 0 && p < ids.size(); }
        // HOST_SWIPE
        int getDefaultTabId() { return all; }
        void resetTabId() { currentPosition = selectedTabId = -1; }
        void removeTabs() { ids.clear(); stable.clear(); all = -1; }
        int getCurrentTabStableId() { return currentPosition < 0 ? -1 : stable.get(currentPosition); }
        int getCurrentTabId() { return selectedTabId; }
        boolean selectTabWithStableId(int value) {
            if (!stable.contains(value)) return false;
            currentPosition = stable.indexOf(value);
            selectedTabId = ids.get(currentPosition);
            return true;
        }
        void addTab(int id, int key, String title, Object entities, boolean still, boolean a, boolean locked) {
            addTab(id, key, title, still, a, locked);
        }
        void addTab(int id, int key, String title, boolean still, boolean a, boolean locked) {
            assert !ids.contains(id) && !stable.contains(key);
            ids.add(id); stable.add(key);
            if (currentPosition < 0) { currentPosition = 0; selectedTabId = id; }
            if (a) all = id;
        }
    }
    static class Page {
        int selectedType, dialogsType, archivePullViewState, bound;
        boolean isLocked;
        Page listView = this, dialogsAdapter = this, layoutManager = this;
        void stopScroll() {}
        void setScrollEnabled(boolean value) {}
        void updatePullState() {}
        void scrollToPositionWithOffset(int pos, int offset) {}
        void setDialogsType(int type) { bound = type; }
    }
    int initialDialogsType, DIALOGS_TYPE_DEFAULT, ARCHIVE_ITEM_STATE_HIDDEN, scrollYOffset;
    boolean hasHiddenArchive() { return true; }
    void checkListLoad(Page page) {}
    Page[] viewPages = {new Page(), new Page()};
    Tabs filterTabsView = new Tabs();
    MessagesController mc = new MessagesController();
    MessagesController getMessagesController() { return mc; }
    DialogFilter findDefaultDialogFilter() {
        for (DialogFilter f : mc.folders) if (f.isDefault()) return f;
        return null;
    }
    // HOST_METHODS
    static ArrayList<TLRPC.Dialog> list(MessagesController messagesController, int dialogsType) {
        int folderId = 0;
        // HOST_SOURCE
        return messagesController.getDialogs(0);
    }
    void expect(int type, long... ids) {
        long[] got = list(mc, type).stream().mapToLong(d -> d.id).toArray();
        if (!Arrays.equals(got, ids)) throw new AssertionError(type + " " + Arrays.toString(got));
    }
    void testRows() {
        for (long id : new long[]{1,-2,3,-4,-5,1000,1001,-7}) mc.source.add(new TLRPC.Dialog(id));
        mc.source.add(new TLRPC.TL_dialogFolder());
        mc.source.get(0).unread_mark = true;
        mc.source.get(1).unread_count = 2;
        mc.source.get(2).unread_mentions_count = 1;
        mc.source.get(8).unread_count = 20;
        for (long id : new long[]{2,4,5}) mc.chats.put(id, new TLRPC.Chat(id));
        mc.chats.get(4L).channel = mc.chats.get(4L).megagroup = mc.chats.get(4L).forum = true;
        mc.chats.get(5L).channel = true;
        mc.muted.add(-2L);
        assert list(mc, 0) == mc.source;
        expect(UNREAD, 1,-2,3);
        expect(MENTIONS, 3,-4);
        expect(GROUPS, -2,-4);
        expect(PRIVATE, 1,3,1000);
        expect(UNMUTED, 1,3,-4,-5,1000,-7);
        assert list(mc, UNREAD).get(1) == mc.source.get(1);
        mc.source.get(2).unread_mentions_count = 0;
        mc.muted.add(1L);
        expect(MENTIONS, -4);
        expect(UNREAD, 1,-2);
        expect(UNMUTED, 3,-4,-5,1000,-7);
        assert mc.source.size() == 9;
        MessagesController second = new MessagesController();
        assert list(second, PRIVATE).isEmpty();
        assert IllgramFilters.enabled(0);
        IllgramFilters.setEnabled(0, false);
        assert !IllgramFilters.enabled(0) && IllgramFilters.enabled(1);
        IllgramFilters.setEnabled(0, true);
        assert IllgramFilters.enabled(0);
    }
    void testPages() {
        bindHomeFilters(mc.folders, true);
        assert filterTabsView.ids.size() == 6 && filterTabsView.getDefaultTabId() == 0;
        switchToCurrentSelectedMode(false);
        assert filterTabsView.getNextPageId(false) == -1;
        filterTabsView.selectTabWithId(UNREAD, 0.4f);
        filterTabsView.selectTabWithId(UNREAD, 0f);
        assert filterTabsView.getCurrentTabId() == 0 && filterTabsView.manualScrollingToId == -1;
        for (int key = UNREAD; key <= UNMUTED; key++) {
            viewPages[1].selectedType = filterTabsView.getNextPageId(true);
            switchToCurrentSelectedMode(true);
            assert viewPages[1].bound == key && viewPages[0].bound == 0 && mc.selected == -1;
            filterTabsView.selectTabWithId(key, 1f);
        }
        assert filterTabsView.getNextPageId(true) == -1;
        assert filterTabsView.getNextPageId(false) == PRIVATE;
        mc.folders.add(new DialogFilter(0));
        mc.folders.add(new DialogFilter(19));
        mc.folders.add(new DialogFilter(27));
        filterTabsView.selectTabWithStableId(GROUPS);
        viewPages[0].selectedType = GROUPS;
        bindHomeFilters(mc.folders, true);
        assert viewPages[0].selectedType == GROUPS;
        filterTabsView.selectTabWithId(UNMUTED, 1f);
        assert filterTabsView.getNextPageId(true) == 1;
        filterTabsView.selectTabWithId(GROUPS, 1f);
        assert bindHomeFilters(mc.folders, false);
        assert viewPages[0].selectedType == 0 && filterTabsView.ids.size() == 3;
        filterTabsView.selectTabWithStableId(27);
        viewPages[0].selectedType = 2;
        Collections.swap(mc.folders, 1, 2);
        assert bindHomeFilters(mc.folders, true);
        assert viewPages[0].selectedType == 1;
        switchToCurrentSelectedMode(false);
        assert mc.selected == 27 && viewPages[0].bound == 7;
        mc.folders.remove(1);
        assert bindHomeFilters(mc.folders, true);
        assert viewPages[0].selectedType == 0;
    }
    public static void main(String[] args) {
        HomeFilterTabsTest view = new HomeFilterTabsTest();
        view.noFoldersAndEmptyStartup();
        view.orderedFoldersAndHiddenAll();
        view.hideOrEditKeepsOnlyNativeFolders();
        org.fluxgram.ui.HomeFilterTabsCompactTest compact = new org.fluxgram.ui.HomeFilterTabsCompactTest();
        compact.compactDefaultAndMissingAll();
        compact.eachChoiceUsesOneSlotAndEditingDoesNotLeakLocalTabs();
        Probe probe = new Probe();
        probe.testRows();
        probe.testPages();
    }
}"""


def run_probe(tmp, page, tabs, compact=False):
    def block(start, end):
        left = page.index(start)
        return page[left:page.index(end, left)]
    methods = block("    private boolean bindHomeFilters(", "    private void updateFilterTabs(")
    methods += block("    public void switchToCurrentSelectedMode(", "    private boolean scrollBarVisible")
    source = block("        if (folderId == 0 && HomeFilterTabs.isQuick(dialogsType))",
                   "        if (dialogsType == DIALOGS_TYPE_DEFAULT)")
    probe = PROBE.replace("// HOST_METHODS", methods).replace("// HOST_SOURCE", source)
    if compact:
        probe = probe.replace("        probe.testPages();", "        probe.testCompact();")
        probe = probe.replace("Tabs filterTabsView = new Tabs();", "FilterTabsView filterTabsView = new FilterTabsView();")
        picker = block("    private int groupedHomeFilter;", "    private boolean homeFiltersEnabled()")
        probe = probe.replace("    void testPages() {", picker + "    void testPages() {")
        probe = probe.replace("    void testPages() {", """
    static class FilterTabsView extends Tabs {
        boolean isEditing() {return false;}
        boolean isAnimatingIndicator() {return false;}
    }
    static class UserConfig {static int selectedAccount;}
    static class SharedConfig {static boolean appLocked, isWaitingForPasscodeEnter;}
    static class LocaleController {static String getString(int key) {return "取消";}}
    static class R {static class string {static int Cancel;}}
    static class AndroidUtilities {
        static Runnable task;
        static void runOnUIThread(Runnable action) {task = action;}
    }
    static class AlertDialog {
        java.util.function.BiConsumer<Object,Integer> click;
        static class Builder extends AlertDialog {
            Builder(Object activity, Object theme) {}
            Builder setTitle(String title) {return this;}
            Builder setItems(String[] labels, java.util.function.BiConsumer<Object,Integer> action){
                assert Arrays.equals(labels,new String[]{"群组","私聊","未静音"});
                click=action;
                return this;
            }
            Builder setNegativeButton(String label,Object ignored) {return this;}
            AlertDialog create(){return this;}
        }
    }
    boolean searching,startedTracking,tabsAnimationInProgress;
    int currentAccount;
    long uid=17;
    AlertDialog picker;
    java.util.function.Consumer<AlertDialog> close;
    Probe getUserConfig(){return this;}
    long getClientUserId(){return uid;}
    boolean homeFiltersEnabled(){return IllgramFilters.enabled(currentAccount);}
    boolean homeFiltersVisible(){return filterTabsView.ids.contains(UNREAD);}
    boolean isPaused(){return false;}
    boolean isFinishing(){return false;}
    Object getParentActivity(){return this;}
    Object getResourceProvider(){return this;}
    Object getVisibleDialog(){return picker;}
    void showDialog(AlertDialog dialog, java.util.function.Consumer<AlertDialog> callback){
        picker=dialog; close=callback;
    }
    void updateFilterTabs(boolean force,boolean animated){
        assert force && !animated;
        if(bindHomeFilters(mc.folders,true)) switchToCurrentSelectedMode(false);
    }
    void choose(int choice,boolean switchAccount){
        int before=viewPages[0].selectedType;
        chooseHomeFilter();
        if(choice>=0)picker.click.accept(picker,choice-GROUPS);
        assert viewPages[0].selectedType==before;
        close.accept(picker);
        picker=null;
        if(switchAccount) uid++;
        AndroidUtilities.task.run();
        if(choice<0 || switchAccount) assert viewPages[0].selectedType==before;
        else assert viewPages[0].selectedType==choice && viewPages[0].bound==choice;
    }
    void testCompact() {
        bindHomeFilters(mc.folders, true);
        assert filterTabsView.ids.equals(List.of(0, UNREAD, MENTIONS, GROUPS));
        choose(-1,false);
        choose(PRIVATE,true);
        choose(GROUPS,false);
        choose(UNMUTED,false);
        choose(-1,false);
        mc.folders.add(new DialogFilter(0));
        mc.folders.add(new DialogFilter(19));
        for (int choice : List.of(PRIVATE, UNMUTED, GROUPS, PRIVATE)) {
            choose(choice,false);
            assert viewPages[0].selectedType == choice && viewPages[0].bound == choice;
            assert filterTabsView.ids.equals(List.of(0, UNREAD, MENTIONS, choice, 1));
            assert filterTabsView.getNextPageId(true) == 1;
            assert filterTabsView.getNextPageId(false) == MENTIONS;
            assert !bindHomeFilters(mc.folders, true);
            assert filterTabsView.selectTabWithStableId(19);
            viewPages[0].selectedType = 1;
            assert !bindHomeFilters(mc.folders, true);
            assert viewPages[0].selectedType == 1;
        }
        assert filterTabsView.selectTabWithStableId(PRIVATE);
        viewPages[0].selectedType = PRIVATE;
        assert bindHomeFilters(mc.folders, false);
        assert viewPages[0].selectedType == 0 && filterTabsView.ids.equals(List.of(0, 1));
    }
    void testPages() {""")
    swipe = tabs[tabs.index("    public int getNextPageId("):tabs.index("    public void removeTabs(")]
    swipe += tabs[tabs.index("    public void selectTabWithId("):tabs.index("    private int getChildWidth(")]
    probe = probe.replace("// HOST_SWIPE", swipe)
    for name, body in {**STUBS, "Probe": probe}.items():
        (tmp / (name + ".java")).write_text(body, encoding="utf-8")
    jdk = jdk_bin()
    files = [VIEW, BRIDGE, ROOT / "android/test/org/fluxgram/ui/HomeFilterTabsTest.java",
             ROOT / "android/test/org/fluxgram/ui/HomeFilterTabsCompactTest.java",
             *tmp.glob("*.java")]
    preview = os.getenv("ILLGRAM_B3_RENDER")
    if preview:
        files.append(Path(preview) / "HomeFilterRender.java")
    subprocess.run([jdk / "javac", "-J-XX:TieredStopAtLevel=1", "-encoding", "UTF-8", "-d", tmp,
                    *files], check=True)
    java = [jdk / "java", "-ea", "-Djava.awt.headless=true", "-cp", tmp]
    subprocess.run([*java, "org.telegram.ui.Probe"], check=True)
    if preview:
        subprocess.run([*java, "org.telegram.ui.HomeFilterRender", preview], check=True)
