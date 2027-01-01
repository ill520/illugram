# SPDX-License-Identifier: GPL-2.0-or-later
"""在实际宿主补丁链上检查唯一入口、开关绑定和默认值。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from mercury_sources import LAYERS, patched_sources


ROOT = Path(__file__).resolve().parents[2]
JAVA = "TMessagesProj/src/main/java/"
HOME = JAVA + "org/telegram/ui/SettingsActivity.java"
HUB = JAVA + "it/belloworld/mercurygram/ui/MercurygramSettingsActivity.java"
ACCOUNT = JAVA + "it/belloworld/mercurygram/MgAccountConfig.java"
SHARED = JAVA + "org/telegram/messenger/SharedConfig.java"


class SettingsHubTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.home, cls.hub, cls.account, cls.shared = patched_sources(HOME, HUB, ACCOUNT, SHARED)
        patch = ROOT / "hosts/mercurygram/settings-hub.patch"
        # 独立工单还没有并入总管的补丁顺序。
        if "settings-hub" not in LAYERS["CORE"] and patch.exists():
            with tempfile.TemporaryDirectory() as tmp:
                for path, source in [(HOME, cls.home), (HUB, cls.hub)]:
                    file = Path(tmp, path)
                    file.parent.mkdir(parents=True, exist_ok=True)
                    file.write_text(source, encoding="utf-8")
                subprocess.run(["git", "apply", "--whitespace=error-all", str(patch)],
                               cwd=tmp, check=True)
                cls.home, cls.hub = (Path(tmp, p).read_text(encoding="utf-8") for p in (HOME, HUB))

    def test_one_entry_in_first_group(self):
        self.assertEqual(self.home.count("SettingCell.Factory.of(100,"), 1)
        self.assertLess(self.home.index("SettingCell.Factory.of(100,"),
                        self.home.index("SettingCell.Factory.of(1,"))
        self.assertEqual(self.home.count("MercurygramSettingsActivity(this)"), 1)
        self.assertIn("presentSettingFragment(new it.belloworld.mercurygram.ui.", self.home)
        self.assertNotIn("91407", self.home)

    def test_real_host_routes(self):
        self.assertIn("extends IllgramMenuActivity", self.hub)
        self.assertIn("new SettingsHub", self.hub)
        self.assertIn("PrivateRecalls.enabled(currentAccount)", self.hub)
        self.assertIn("openPrivateCopies(this)", self.hub)
        self.assertNotIn("checkForUpdates(", self.hub)
        self.assertNotIn("setPreReleaseOptIn(", self.hub)
        self.assertIn("HiddenAccountHelper.shouldShowSettingsEntry(currentAccount)", self.hub)
        self.assertIn("handleReduceTrackingFingerprintClick()", self.hub)
        self.assertIn("SettingsActivity.SettingCell.Factory.illgram(", self.hub)
        self.assertIn("new org.telegram.ui.Components.Switch(", self.home)
        self.assertIn("SettingsActivity.afterRecallWrite(", self.hub)
        self.assertIn("PrivateRecalls.detach(recallListener)", self.hub)
        self.assertIn("listView.setSectionsDrawBackground(true)", self.hub)
        self.assertIn("setIsSearchField(true)", self.hub)
        menu = (ROOT / "integration/src/org/telegram/ui/IllgramMenuActivity.java").read_text()
        self.assertLess(menu.index("instanceof PrivateCopies) return;"), menu.index("NativeMenu.entries("))
        self.assertIn("static void prepend(DialogsActivity parent, ItemOptions options, boolean dark)", menu)

    def test_sections_open_native_style_pages(self):
        """分类点开是单独页面。首页不再原位展开，也不落盘展开状态。"""
        self.assertIn("presentFragment(new MercurygramSettingsActivity(this, (SettingsHub.Section) item.object));", self.hub)
        self.assertIn("if (section == null) createSearch();", self.hub)
        for gone in ("illgram-settings-layout", "toggleSection", "expanded("):
            self.assertNotIn(gone, self.hub)
        for gone in ("已收起", "已展开", "headingState", "已开启 ›"):
            self.assertNotIn(gone, self.home)

    def test_unified_routes_and_command_boundary(self):
        ui = ROOT / "android/src/org/fluxgram/ui"
        menu = (ROOT / "integration/src/org/telegram/ui/IllgramMenuActivity.java").read_text()
        registry = (ui / "SettingsRegistry.java").read_text()
        rows = (ui / "SettingsHub.java").read_text()
        read, click = self.hub.split("private void onClick(UItem", 1)
        self.assertIn("if (item == SettingsRegistry.INBOX) continue;", rows)
        routes = {"SEARCH": "CHAT, TOOL", "REPORT": "CHAT, TOOL", "TODO": "CHAT, TOOL",
                  "ARCHIVE": "DATA, TOOL", "ACCOUNTS": "ACCOUNTS_GROUP, TOOL",
                  "PERMISSIONS": "PRIVACY, TOOL", "BACKGROUND": "NOTIFICATIONS, ACCOUNT",
                  "DRAFTS": "MESSAGES, TOOL"}
        for target, location in routes.items():
            with self.subTest(target=target):
                self.assertRegex(registry, rf"\b{target}\({location},")
                case = "case " + target + ":"
                self.assertIn("action()", read.split(case, 1)[1].split(";", 1)[0])
                call = "REVIEW" if target == "DRAFTS" else "valueOf(entry.name())"
                self.assertIn(f"openSection(getParentActivity(), NativeMenu.Target.{call});",
                              click.split(case, 1)[1].split("break;", 1)[0])
        self.assertNotIn("Target.COMMAND", click)
        self.assertEqual(menu.count("new FluxgramActivity("), 1)
        self.assertEqual(menu.count("new IllgramCommandActivity("), 1)
        self.assertEqual(menu.count("openWorkspace(target);"), 2)
        self.assertIn("if (!sameOwner(context) || getVisibleDialog() != null) return;", menu)
        workspace = menu.split("private void openWorkspace(", 1)[1].split("\n  }", 1)[0]
        self.assertIn("if (target == null || target == NativeMenu.Target.COMMAND "
                      "|| target == NativeMenu.Target.BACKGROUND) return;", workspace)
        self.assertIn("presentFragment(new FluxgramActivity(target));", workspace)

    def test_click_and_read_use_same_field(self):
        read, click = self.hub.split("private void onClick(UItem", 1)
        cases = re.findall(r"case (\w+): return checked\(getUserConfig\(\).mg\.(\w+)\);", read)
        self.assertEqual(18, len(cases))
        for name, field in cases:
            branch = click.split(f"case {name}:", 1)[1].split("break;", 1)[0]
            self.assertIn(f"getUserConfig().mg.{field} = !getUserConfig().mg.{field};", branch)
            self.assertIn("getUserConfig().saveConfig(false);", branch)
            self.assertIn("refreshList();", branch)
        for name, toggle in (("USE_SYSTEM_FONT", "toggleUseSystemFont"),
                             ("INAPP_CAMERA", "toggleInappCamera"),
                             ("HIDE_CAMERA_TILE", "toggleMgHideCameraTile"),
                             ("DISABLE_PROXIMITY_SENSOR", "toggleMgDisableProximitySensor"),
                             ("REDUCE_TRACKING_FINGERPRINT", "handleReduceTrackingFingerprintClick")):
            branch = click.split(f"case {name}:", 1)[1].split("break;", 1)[0]
            self.assertIn(toggle + "();", branch)

    def test_original_storage(self):
        self.assertIn("SettingsRegistry", self.hub)
        registry = (ROOT / "android/src/org/fluxgram/ui/SettingsRegistry.java").read_text()
        fields = re.findall(r'getUserConfig\(\)\.mg\.(\w+) = !getUserConfig\(\)\.mg\.\1;', self.hub)
        self.assertEqual(len(set(fields)), 18)
        for key in fields:
            self.assertIn(f'getBoolean("{key}", false)', self.account)
            self.assertIn(f'"{key}", false', registry)
            self.assertIn(f'checked(getUserConfig().mg.{key})', self.hub)
        for key in ("mg_useSystemFont", "inappCamera", "mg_hideCameraTile",
                    "mg_disableProximitySensor", "mg_reduceTrackingFingerprint"):
            default = str(key == "inappCamera").lower()
            self.assertIn(f'getBoolean("{key}", {default})', self.shared)
            self.assertIn(f'"{key}", {default}', registry)
