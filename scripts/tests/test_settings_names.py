# SPDX-License-Identifier: GPL-2.0-or-later
"""改名兼容性。比较 27c 各条目的登记信息，运行时搜索与布局另由 SettingsRender 验证。"""
import csv
from pathlib import Path
import re
import unittest

from mercury_sources import patched_sources
from test_settings_hub import HOME, HUB, JAVA


ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / "android/src/org/fluxgram/ui"


class SettingsNamesTest(unittest.TestCase):
    def test_catalog_uses_bilingual_feature_names(self):
        source = (UI / "SettingsRegistry.java").read_text(encoding="utf-8")
        rows = re.findall(r"^  ([A-Z_0-9]+)\((.*)\)[,;]$", source, re.M)
        self.assertEqual(91, len(rows))
        self.assertIn("CALL_ROUTE_WARNING", dict(rows))
        self.assertEqual("QUIET_READ", rows[-1][0])
        for name, row in rows:
            if name in {"INBOX", "VERSION"}:
                continue
            data = next(csv.reader([row], skipinitialspace=True, escapechar="\\"))
            start = 2 if name.startswith("B8_") or len(data) == 6 else 4
            zh, en = data[start:start + 2]
            self.assertLessEqual(len(zh), 12, name)
            self.assertRegex(zh, r"[一-鿿]", name)
            self.assertRegex(en, r"[A-Za-z]", name)

    def test_names_layer_updates_host_labels(self):
        patch = ROOT / "hosts/mercurygram/settings-names.patch"
        self.assertTrue(patch.exists(), "缺少分类名、选项标题和双击提示的新补丁层")
        pages = {
            "MgAccountOrderActivity": "ACCOUNT_ORDER",
            "HiddenAccountsActivity": "HIDDEN_ACCOUNTS",
            "MercurygramEmojiSettingsActivity": "EMOJI_PACK",
            "MercurygramTranscriptionSettingsActivity": "TRANSCRIPTION",
            "MercurygramTranslationSettingsActivity": "TRANSLATION",
            "MgTorSettingsActivity": "TOR_SETTINGS",
            "MgUnifiedPushSettingsActivity": "UNIFIED_PUSH",
        }
        folder = JAVA + "it/belloworld/mercurygram/"
        home, hub, chat, vault, *sources = patched_sources(
            HOME, HUB, JAVA + "org/telegram/ui/ChatActivity.java", folder + "vault/MgVaultDialogs.java",
            *(folder + "ui/" + page + ".java" for page in pages))
        self.assertRegex(home, r"String rowTitle\([^)]*\)\s*\{\s*return entry.title\(zh\);")
        self.assertIn("SettingsActivity.SettingCell.Factory.sectionTitle(section, chinese())", hub)
        for name in ("DEFAULT_FOLDER", "CLEAR_SAVED_HISTORY", "REDUCE_TRACKING_FINGERPRINT"):
            self.assertIn("SettingsRegistry." + name + ".title(chinese())", hub)
        self.assertIn("SettingsRegistry.B8_MENU.title(", chat)
        self.assertEqual(2, vault.count("SettingsRegistry.VAULT.title("))
        for (page, item), source in zip(pages.items(), sources):
            with self.subTest(page=page):
                self.assertRegex(source, r"getTitle\(\)\s*\{\s*return org\.fluxgram\.ui\.SettingsRegistry\."
                                 + item + r"\.title\(MercurygramSettingsActivity.chinese\(\)\);")
        recall = ROOT / "hosts/mercurygram/src/org/telegram/ui"
        self.assertIn("simpleActionBar.setTitle(SettingsRegistry.RECALL.title(",
                      (recall / "RecallPage.java").read_text(encoding="utf-8"))
        self.assertIn("SettingsRegistry.pageTitle(zh), SettingsRegistry.RECALL.title(zh)",
                      (recall / "RecallNotice.java").read_text(encoding="utf-8"))
        self.assertIn("RecallNotice.enabledText()", (recall / "RecallListNotice.java").read_text(encoding="utf-8"))
