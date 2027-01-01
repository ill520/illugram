# SPDX-License-Identifier: GPL-2.0-or-later
"""设置列表和搜索使用的双语标题应与点击打开的原生表情页一致。"""
from pathlib import Path
import subprocess
import tempfile
import unittest
from xml.etree import ElementTree

from b8_sources import compile_run
from mercury_sources import LAYERS, patched_sources
from test_settings_hub import HOME, HUB, ROOT


class EmojiTitleTest(unittest.TestCase):
    def test_entry_matches_native_title(self):
        res = "TMessagesProj/src/main/res/"
        home, hub, page, en = patched_sources(HOME, HUB, HUB.replace("SettingsActivity", "EmojiSettingsActivity"),
                                              res + "values/mg_strings.xml")
        self.assertIn("entry.title(zh)", home)
        self.assertRegex(hub, r"case EMOJI_PACK:\s+presentFragment\(new MercurygramEmojiSettingsActivity\(\)\)")
        self.assertRegex(page, r"getTitle\(\)\s*\{\s*return org.fluxgram.ui.SettingsRegistry.EMOJI_PACK"
                               r"\.title\(MercurygramSettingsActivity.chinese\(\)\)")
        with tempfile.TemporaryDirectory(prefix="emoji-title-") as tmp:
            # 中文资源由补丁新增，固定宿主提交中没有原文件。
            zh = res + "values-zh/mg_strings.xml"
            subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + zh,
                            *(LAYERS["LAYERS"] / (name + ".patch") for name in LAYERS["CORE"])],
                           check=True, cwd=tmp)
            key = "string[@name='MercurygramEmojiTitle']"
            titles = [ElementTree.fromstring(xml).findtext(key)
                      for xml in ((Path(tmp) / zh).read_text(encoding="utf-8"), en)]
            self.assertTrue(all(titles))
            registry = ROOT / "android/src/org/fluxgram/ui/SettingsRegistry.java"
            compile_run(tmp, {"SettingsRegistry.java": registry.read_text(encoding="utf-8"),
                              "EmojiTitle.java": PROBE}, "EmojiTitle", *titles)


PROBE = """
import org.fluxgram.ui.SettingsRegistry;
class EmojiTitle {
    public static void main(String[] expected) {
        SettingsRegistry row = SettingsRegistry.EMOJI_PACK;
        String[] actual = {row.title(true), row.title(false)};
        assert java.util.Arrays.equals(new String[]{"自选表情符号样式", "Change emoji style"}, actual)
                : "入口 " + java.util.Arrays.toString(actual);
        for (String title : actual) assert row.matches(title) : title;
        for (String title : expected) assert row.matches(title) : title;
    }
}
"""
