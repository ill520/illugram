# SPDX-License-Identifier: GPL-2.0-or-later
"""重放首页权限、筛选和待办三层。只在临时仓库内模拟安装及升级。"""
from hashlib import sha256
import importlib.util
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

from mercury_sources import SCRIPTS, jdk_bin, patched_sources


overlay = SimpleNamespace(**runpy.run_path(str(SCRIPTS / "prompt_overlay.py")))
filters = SimpleNamespace(**runpy.run_path(str(SCRIPTS / "home_filters.py")))
HOME = "IllgramTasks.home(this, io);"


class TaskHomeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory(prefix="task-home-")
        cls.addClassCleanup(temp.cleanup)
        cls.repo = Path(temp.name).resolve()
        host = Path(os.getenv("FLUXGRAM_TEST_HOST") or SCRIPTS.parents[2] / "host").resolve()
        objects = subprocess.check_output(
            ["git", "-C", host, "rev-parse", "--path-format=absolute", "--git-path", "objects"],
            text=True).strip()
        alternates = [objects]
        shared = host.parent.parent / "host/.git/objects"
        if shared.is_dir():
            alternates.append(str(shared))
        if os.getenv("GIT_ALTERNATE_OBJECT_DIRECTORIES"):
            alternates.append(os.environ["GIT_ALTERNATE_OBJECT_DIRECTORIES"])
        env = patch.dict(os.environ, GIT_ALTERNATE_OBJECT_DIRECTORIES=os.pathsep.join(alternates),
                         GIT_ALLOW_PROTOCOL="", GIT_NO_LAZY_FETCH="1", GIT_TERMINAL_PROMPT="0")
        env.start()
        cls.addClassCleanup(env.stop)
        modules = patch.dict(sys.modules, home_filters=filters)
        modules.start()
        cls.addClassCleanup(modules.stop)
        subprocess.run(["git", "init", "-q", cls.repo], check=True)
        for key in overlay.EXPECTED:
            target = cls.repo / key
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(subprocess.check_output(["git", "-C", cls.repo, "show", overlay.PIN + ":" + key]))
        cls.page = cls.repo / overlay.DIALOGS
        cls.fresh = overlay.prepare(cls.repo, b"")
        # 独立生成 p1，不能以待测产物回删接入代码来代替历史基线。
        subprocess.run(["git", "apply", "--whitespace=error-all",
                        *("--include=" + k for k in overlay.EXPECTED), overlay.PATCH], cwd=cls.repo, check=True)
        prior = filters.prepare({k: (cls.repo / k).read_bytes() for k in overlay.EXPECTED})
        cls.p1 = {cls.repo / k: v for k, v in prior.items()}

    def test_exact_upgrade_and_repeat(self):
        for path, data in self.p1.items():
            path.write_bytes(data)
        self.assertEqual(sha256(self.p1[self.page]).hexdigest(), filters.B2_AFTER)
        self.assertNotIn(HOME.encode(), self.p1[self.page])
        with self.assertRaises(SystemExit):
            overlay.prepare(self.repo, b"")
        self.assertEqual(overlay.prepare(self.repo, b"", update=True), self.fresh)
        for path, old in self.p1.items():
            self.assertTrue(path.read_bytes() == old)
            if path != self.page:
                self.assertTrue(self.fresh[path] == old)
        for path, data in self.fresh.items():
            path.write_bytes(data)
        overlay.verify(self.repo)
        self.assertEqual(overlay.prepare(self.repo, b""), self.fresh)

    def test_account_slots_upgrade_and_raw_layer(self):
        page = self.fresh[self.page]
        self.assertIn(b"AccountSlots<Boolean> dialogsLoaded", page)
        self.assertNotIn(b"dialogsLoaded[", page)
        self.assertEqual(page.count(b"dialogsLoaded.get(currentAccount)"), 1)
        self.assertEqual(page.count(b"dialogsLoaded.put(currentAccount,"), 3)
        self.assertEqual(page.count(HOME.encode()), 1)
        self.assertEqual(page.count(b"RecallListNotice.start("), 1)
        for path, data in self.fresh.items():
            path.write_bytes(data)
        # 逐次撤掉聊天层和账号层，分别验收已出包的两代首页。
        self.assertEqual(page.count(b"private boolean openIllgramSavedMessages()"), 1)
        subprocess.run(["git", "apply", "--no-index", "-R", "--include=" + overlay.DIALOGS,
                        overlay.PATCH.with_name("chat-modules.patch")], cwd=self.repo, check=True)
        self.assertEqual(sha256(self.page.read_bytes()).hexdigest(), overlay.HOME_27C)
        with self.assertRaises(SystemExit):
            overlay.prepare(self.repo, b"")
        self.assertEqual(overlay.prepare(self.repo, b"", update=True), self.fresh)
        subprocess.run(["git", "apply", "--no-index", "-R", "--include=" + overlay.DIALOGS,
                        overlay.PATCH.with_name("account-routes.patch")], cwd=self.repo, check=True)
        previous = self.page.read_bytes()
        self.assertEqual(sha256(previous).hexdigest(),
                         "bb66d2f2ebb44352bebd0029b69af177f9b7a41afff079168d3b7400adc35143")
        with self.assertRaises(SystemExit):
            overlay.prepare(self.repo, b"")
        self.assertEqual(overlay.prepare(self.repo, b"", update=True), self.fresh)
        self.assertEqual(self.page.read_bytes(), previous)
        raw, = patched_sources(overlay.DIALOGS)
        self.page.write_bytes(raw.encode())
        self.assertEqual(overlay.prepare(self.repo, b""), self.fresh)

    def test_account_slots_reject_modified_variants(self):
        raw, = patched_sources(overlay.DIALOGS)
        for data in (raw.encode(), self.fresh[self.page]):
            edited = data.replace(b"dialogsLoaded.put(currentAccount, true)",
                                  b"dialogsLoaded.put(currentAccount, false)")
            self.assertNotEqual(data, edited)
            self.page.write_bytes(edited)
            with self.assertRaises(SystemExit):
                overlay.prepare(self.repo, b"", update=True)
            self.assertEqual(self.page.read_bytes(), edited)

    def test_account_home_layer_upgrade_and_export(self):
        spec = importlib.util.spec_from_file_location("mg_layers", SCRIPTS / "mg_layers.py")
        layers = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(layers)
        with tempfile.TemporaryDirectory(prefix="home-upgrade-") as tmp:
            repo = Path(tmp).resolve()
            def git(*args):
                return subprocess.check_output(["git", "-C", repo, *args])
            git("init", "--template=", "-q")
            clean, before = overlay.render(self.repo, slots=False)
            for name, data in clean.items():
                (repo / name).parent.mkdir(exist_ok=True, parents=True)
                (repo / name).write_bytes(data)
            git("add", "--", *clean)
            git("-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                "-c", "commit.gpgsign=false", "-c", "core.hooksPath=/dev/null",
                "commit", "-qm", "首页五页基线")
            layers.PIN = git("rev-parse", "HEAD").decode().strip()
            layers.LAYERS, layers.BASE, layers.CORE = repo, (), ("account-routes",)
            route = overlay.PATCH.with_name("account-routes.patch").read_bytes()
            marker = b"diff --git a/" + overlay.DIALOGS.encode() + b" "
            self.assertEqual(route.count(marker), 1)
            (repo / "account-routes.patch").write_bytes(marker + route.split(marker)[1].split(b"diff --git ")[0])
            for name, data in before.items():
                (repo / name).write_bytes(data)
            page = repo / overlay.DIALOGS
            layers.install_core(repo, update=True)
            layers.install_core(repo)
            _, account_home = overlay.render(self.repo, chat=False)
            self.assertEqual(page.read_bytes(), account_home[overlay.DIALOGS])
            self.assertEqual(sha256(page.read_bytes()).hexdigest(), overlay.HOME_27C)
            git("add", "--", *clean)
            tree = git("write-tree").decode().strip()
            self.assertEqual(layers.verify_layer_files(repo, 1, export_tree=tree), 1)
            git("update-index", "--chmod=+x", overlay.DIALOGS)
            with self.assertRaisesRegex(SystemExit, "Export differs"):
                layers.verify_layer_files(repo, 1, export_tree=git("write-tree").decode().strip())
            for changed in (before[overlay.DIALOGS], account_home[overlay.DIALOGS] + b"// local\n", self.fresh[self.page] + b"// local\n"):
                page.write_bytes(changed)
                with self.assertRaises(SystemExit):
                    layers.verify_layer_files(repo, 1)
            with self.assertRaises(SystemExit):
                layers.verify_layer_files(repo, 0, menu=page.read_bytes(), update=True)

    def test_recall_notice_after_tasks_and_permissions(self):
        previous = overlay.task_home(self.p1[self.page])
        self.assertEqual(sha256(previous).hexdigest(), overlay.TASK_DIALOGS)
        self.assertNotIn(b"RecallListNotice.start(", previous)
        self.page.write_bytes(previous)
        self.assertEqual(overlay.prepare(self.repo, b"", update=True), self.fresh)
        self.assertEqual(self.page.read_bytes(), previous)
        page = self.fresh[self.page].decode()
        self.assertEqual(page.count(HOME), 1)
        self.assertEqual(page.count("RecallListNotice.start("), 1)
        self.assertIn("pendingNotificationCheck == null", page)
        self.assertIn("stopRecallNotice();", page)

    def test_account_layer_home_needs_exact_explicit_upgrade(self):
        # 从固定提交独立生成仅套账号层的旧首页，不从新版删代码反推。
        for path, data in self.fresh.items():
            path.write_bytes(data)
        self.page.write_bytes(subprocess.check_output(
            ["git", "-C", self.repo, "show", overlay.PIN + ":" + overlay.DIALOGS]))
        subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all", "--include=" + overlay.DIALOGS,
                        overlay.PATCH.with_name("account-routes.patch")], cwd=self.repo, check=True)
        previous = self.page.read_bytes()
        self.assertEqual(sha256(previous).hexdigest(), overlay.ACCOUNT_DIALOGS)
        with self.assertRaises(SystemExit):
            overlay.prepare(self.repo, b"")
        self.assertEqual(overlay.prepare(self.repo, b"", update=True), self.fresh)
        self.assertEqual(self.page.read_bytes(), previous)
        changed = previous + b"// local edit\n"
        self.page.write_bytes(changed)
        with self.assertRaises(SystemExit):
            overlay.prepare(self.repo, b"", update=True)
        self.assertEqual(self.page.read_bytes(), changed)

    def test_local_edits_are_never_overwritten(self):
        for pages in (self.p1, self.fresh):
            for path, data in pages.items():
                path.write_bytes(data)
            self.page.write_bytes(pages[self.page] + b"// local edit\n")
            before = {p: p.read_bytes() for p in pages}
            with self.assertRaises(SystemExit):
                overlay.prepare(self.repo, b"", update=True)
            self.assertTrue(all(p.read_bytes() == data for p, data in before.items()))
            with self.assertRaises(SystemExit):
                overlay.verify(self.repo)

    def test_upgrade_from_five_quick_tabs(self):
        previous = overlay.task_home(self.p1[self.page])
        self.assertNotIn(b"bindCompact(", previous)
        for path, data in self.p1.items():
            path.write_bytes(previous if path == self.page else data)
        with self.assertRaises(SystemExit):
            overlay.prepare(self.repo, b"")
        self.assertEqual(overlay.prepare(self.repo, b"", update=True), self.fresh)
        self.assertEqual(self.page.read_bytes(), previous)
        page = self.fresh[self.page].decode()
        self.assertIn("HomeFilterTabs.bindCompact(", page)
        self.assertIn("HomeFilterTabs.groupChoices(zh)", page)
        self.assertEqual(page.count("chooseHomeFilter();"), 2)
        self.assertIn("return confirmHomeFilters(false);", page)
        self.assertIn("user != getUserConfig().getClientUserId()", page)
        self.assertIn("filterTabsView.selectTabWithStableId(stable)", page)

    def test_chats_tab_opens_the_same_more_menu(self):
        main, = patched_sources(overlay.BASE + "MainTabsActivity.java")
        self.assertIn("dialogsActivity = new DialogsActivity(bundle);", main)
        self.assertIn("putFragmentAtPosition(positionChats(), dialogsActivity);", main)
        self.assertIn("dialogsActivity = new DialogsActivity(args);",
                      main[main.index("else if (position == positionChats())"):])
        s = self.fresh[self.page].decode()
        start = s.index("optionsItem = menu.addItem(4, R.drawable.ic_ab_other);")
        buttons = s[start:s.index("searchItem.setSearchFieldHint(", start)]
        for action in ("setOnClickListener", "setOnLongClickListener"):
            listener = buttons.split("optionsItem." + action, 1)[1].split("});", 1)[0]
            self.assertIn("showItemOptions();", listener)
        self.assertEqual(s.count(HOME), 1)
        self.assertNotIn("IllgramMenuActivity.prepend(", s)
        menu = s[s.index("private void showItemOptions() {"):]
        self.assertLess(menu.index("if (communityId != 0)"), menu.index(HOME))
        self.assertLess(menu.index("if (isArchive())"), menu.index(HOME))
        self.assertLess(menu.index(HOME), menu.index("io.add(isCurrentThemeDark ?"))
        self.assertIn("io.show();", menu[menu.index(HOME):menu.index("\n    }")])

    def test_only_normal_home_can_add_tasks(self):
        # 提取实际分支和宿主判断方法，菜单内容由合成回调计数。
        s = self.fresh[self.page].decode()
        at = s.index(HOME)
        branch = s[s.rindex("if (", 0, at):s.index("}", at) + 1]
        predicates = "\n".join(re.search(r"public boolean " + name + r"\(\) \{[^}]*}", s).group()
                               for name in ("isMainDialogList", "isArchive", "isCommunity"))
        source = PROBE.replace("@PREDICATES@", predicates).replace("@BRANCH@", branch)
        self.run_probe(source)

    def test_text_share_does_not_prompt_for_full_screen_calls(self):
        launch, = patched_sources(overlay.BASE + "LaunchActivity.java")
        send = launch.split("private void openDialogsToSend(", 1)[1].split("\n    }", 1)[0]
        self.assertIn('args.putBoolean("onlySelect", true);', send)
        self.assertIn("new DialogsActivity(args)", send)
        self.assertIn("fragment.setSharedText(sendingText, sendingText);", send)
        page = self.fresh[self.page].decode()
        self.assertIn('onlySelect = arguments.getBoolean("onlySelect", false);', page)
        # 重放权限层、首页筛选和待办层合并后的真实分支，弹框用计数器代替。
        at = page.index("notificationManager.canUseFullScreenIntent()")
        start = page.rindex("if (", 0, at)
        stop = page.index("showDialog(", at)
        self.assertIn("R.string.PermissionFSILockscreen", page[stop:page.index(".create());", stop)])
        self.run_probe(PERMISSION_PROBE.replace("@BRANCH@", page[start:stop]))

    def run_probe(self, source):
        with tempfile.TemporaryDirectory() as tmp:
            java = Path(tmp) / "Probe.java"
            java.write_text(source, encoding="utf-8")
            subprocess.run([jdk_bin() / "javac", "-encoding", "UTF-8", "-proc:none", java],
                           check=True, timeout=25)
            subprocess.run([jdk_bin() / "java", "-ea", "-cp", tmp, "Probe"], check=True, timeout=15)


PERMISSION_PROBE = """
class Probe {
    static class Build {
        static class VERSION { static int SDK_INT; }
        static class VERSION_CODES { static final int UPSIDE_DOWN_CAKE = 34; }
    }
    static class MessagesController {
        static boolean asked;
        static MessagesController getGlobalNotificationsSettings() { return new MessagesController(); }
        boolean getBoolean(String key, boolean fallback) {
            assert key.equals("askedAboutFSILockscreen") && !fallback;
            return asked;
        }
    }
    Probe notificationManager = this;
    boolean onlySelect, granted;
    int folderId, communityId, prompts;
    boolean canUseFullScreenIntent() { return granted; }
    Object getParentActivity() { return this; }
    void resume() {
        @BRANCH@
                prompts++;
            }
        }
    }
    public static void main(String[] args) {
        for (int mask = 0; mask < 64; mask++) {
            Probe p = new Probe();
            p.onlySelect = (mask & 1) != 0;
            p.granted = (mask & 2) != 0;
            p.folderId = mask & 4;
            p.communityId = mask & 8;
            MessagesController.asked = (mask & 16) != 0;
            Build.VERSION.SDK_INT = (mask & 32) == 0 ? 34 : 33;
            p.resume();
            assert p.prompts == (mask == 0 ? 1 : 0)
                : "onlySelect=" + p.onlySelect + ", mask=" + mask + ", prompts=" + p.prompts;
        }
    }
}
"""


PROBE = """
class Probe {
    int initialDialogsType, folderId, communityId, calls;
    static final int DIALOGS_TYPE_DEFAULT = 0;
    boolean onlySelect, searching;
    Object delegate, searchString, io = new Object();
    @PREDICATES@
    static class IllgramTasks {
        static void home(Probe page, Object menu) {
            assert menu == page.io;
            page.calls++;
        }
    }
    void menu() { @BRANCH@ }
    public static void main(String[] args) {
        for (int mask = 0; mask < 128; mask++) {
            Probe p = new Probe();
            p.initialDialogsType = mask & 1;
            p.onlySelect = (mask & 2) != 0;
            p.folderId = (mask & 4) == 0 ? 0 : 1;
            p.communityId = mask & 8;
            p.searching = (mask & 16) != 0;
            p.delegate = (mask & 32) == 0 ? null : p;
            p.searchString = (mask & 64) == 0 ? null : "query";
            p.menu();
            assert p.calls == (mask == 0 ? 1 : 0) : mask;
        }
    }
}
"""
