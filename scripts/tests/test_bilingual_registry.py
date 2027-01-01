# SPDX-License-Identifier: GPL-2.0-or-later
"""逐对核验设置标题和说明，不把开关键、文件名和测试模块当成译文。"""
from pathlib import Path
import runpy
import unittest


PROJECT = Path(__file__).resolve().parents[2]
TOOL = runpy.run_path(str(PROJECT / "scripts/verify-bilingual.py"))
check = TOOL["java_words"]
TEXT = '"菜单 %1$d", "Menu %1$d", "选择 %2$s", "Choose %2$s"'
ROWS = (
    f'  MENU(CHAT, TOOL, {TEXT}),',
    f'  MENU(CHAT, DEVICE, "menu", false, {TEXT}),',
    f'  MENU(CHAT, DEVICE, "menu", false, {TEXT}, "ChatActivity.java"),',
    f'  B8_MENU(CHAT, "menu", {TEXT}, "ChatActivity.java", "menu"),',
)


class MultilinePickTest(unittest.TestCase):
    def test_wrapped_toast_and_multiple_calls(self):
        source = ('Toast.makeText(context,\n'
                  '    org.fluxgram.ui.UiText.pick("无法恢复原代理，连接已暂停。",\n'
                  '            "Could not restore your proxy. Connection paused."),\n'
                  '    Toast.LENGTH_LONG).show();\n')
        self.assertEqual(2, check("MgTorClient.java", source * 2))
        self.assertEqual(1, check("Other.java", 'UiText.pick("重试 \\"%s\\"",\r\n  "Retry \\"%s\\"")'))

    def test_wrap_right_after_bracket(self):
        self.assertEqual(1, check("Other.java", 'setMessage(UiText.pick(\n    "重试",\n    "Retry"))'))
        with self.assertRaisesRegex(ValueError, "英文混入中文"):
            check("Other.java", 'setMessage(UiText.pick(\n    "重试",\n    "重试"))')

    def test_wrapping_does_not_relax_pair_checks(self):
        for english, reason in (('""', "空文案"), ('"重试"', "英文混入中文"),
                                ('"Retry %1$s"', "占位符不一致"), ('fallback', "未配英文"),
                                ('"Retry" + suffix', "未配英文")):
            with self.subTest(english=english), self.assertRaisesRegex(ValueError, reason):
                check("Other.java", 'return UiText.pick("重试 %1$d 次",\n    ' + english + ');')

    def test_trailing_or_neighboring_text_keeps_its_line_number(self):
        call = 'return UiText.pick("重试",\n    "Retry");'
        for tail, number in [(' warn("漏译");', 2), ('\nwarn("漏译");', 3),
                             (' /* 说明 */ warn("漏译");', 2), (' /*\n */ warn("漏译");', 3)]:
            with self.subTest(number=number), self.assertRaisesRegex(ValueError, f"未配英文 Other.java 第 {number} 行"):
                check("Other.java", call + tail)

    def test_comments_are_not_code_and_markers_in_strings_are_text(self):
        call = 'UiText.pick("重试",\n    "Retry")'
        self.assertEqual(0, check("Other.java", '/*\n' + call + '\n*/'))
        self.assertEqual(1, check("Other.java", '// ' + call.replace('\n', '') + '\n' + call))
        self.assertEqual(1, check("Other.java", '/* 注 */ ' + call.replace(',', ', // 注')))
        self.assertEqual(1, check("Other.java", r'''char c = '"'; String u = "https://a/*"; ''' + call))
        with self.assertRaisesRegex(ValueError, "未配英文 Other.java 第 2 行"):
            check("Other.java", call + ' /* 注 */ + "漏译";')


class RegistryBilingualTest(unittest.TestCase):
    def test_both_pairs_counted(self):
        for row in ROWS:
            with self.subTest(row=row):
                self.assertEqual(2, check("SettingsRegistry.java", row))

    def test_bad_title_or_summary(self):
        for row in ROWS:
            for old, new, reason in (("菜单", "Menu", "缺少中文"), ("Choose", "选择", "英文混入中文"),
                                     ("Menu %1$d", "Menu %1$s", "占位符不一致"),
                                     ("选择 %2$s", "选择 %1$s", "占位符不一致")):
                with self.subTest(row=row, old=old), self.assertRaisesRegex(ValueError, reason):
                    check("SettingsRegistry.java", row.replace(old, new))

    def test_b8_metadata_cannot_hide_missing_text_or_match_old_rows(self):
        row = ROWS[-1]
        for broken in (row.replace(', "Choose %2$s"', ''), row.replace(', "menu")', ')'),
                       row.replace("ChatActivity.java", "无效"), row.replace("B8_MENU", "MENU")):
            with self.subTest(row=broken), self.assertRaises(ValueError):
                check("SettingsRegistry.java", broken)

    def test_settings_cards_need_both_languages(self):
        for row in ('    TODAY(CHATS, "今天", "Today", REPORT, TODO),',
                    '    LOGINS(Section.ACCOUNTS, "多账号", "Multiple accounts", SettingsRegistry.ACCOUNTS),'):
            with self.subTest(row=row):
                self.assertEqual(1, check("SettingsHub.java", row))
                zh, en = row.split('"')[1::2]
                for broken in (row.replace(f'"{en}", ', ""), row.replace(en, zh), row.replace(zh, en),
                               row.replace(f'"{zh}", "{en}"', f'"{en}", "{zh}"')):
                    with self.assertRaises(ValueError):
                        check("SettingsHub.java", broken)

    def test_every_own_source_is_bilingual(self):
        # 打包后才核对太晚。日常用例就检查全部自有界面文案。
        self.assertGreater(TOOL["java_sources"](PROJECT), 900)
