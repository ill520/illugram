# SPDX-License-Identifier: GPL-2.0-or-later
"""从宿主实际补丁链核对转写入口和合成图使用的矢量资源。"""
import unittest

from mercury_sources import patched_sources
from render_settings_hub import render_source, vector
from test_settings_hub import HOME, HUB, JAVA


class TranscriptionIconTest(unittest.TestCase):
    def test_host_speech_icon_and_route(self):
        home, hub, theme = patched_sources(HOME, HUB, JAVA + "org/telegram/ui/ThemeActivity.java")
        self.assertIn("R.string.SpeechToTextPageTitle), R.drawable.msg2_speech,", theme)
        cell = home.split("public static class SettingCell ", 1)[1].split("public static class SuggestionCell ", 1)[0]
        self.assertIn("case TRANSCRIPTION: icon = R.drawable.msg2_speech; break;", cell.split("switch (entry) {", 1)[1].split("}", 1)[0])
        self.assertIn("item.iconResId = icon;", cell)
        self.assertIn("iconColorTop, iconColorBottom, item.iconResId,", cell)
        self.assertIn("iconView.setImageResource(icon);", cell)
        self.assertIn("case TRANSCRIPTION: return value(transcriptionShortLabel());", hub)
        self.assertRegex(hub, r"case TRANSCRIPTION:\s+presentFragment\(new MercurygramTranscriptionSettingsActivity\(\)\);")

    def test_preview_preserves_mic_outline_and_round_stem(self):
        xml, = patched_sources("TMessagesProj/src/main/res/drawable/msg2_speech.xml")
        code = vector("msg2_speech", xml)
        self.assertEqual(2, code.count("draw(canvas,"))
        self.assertIn("1.4f, Paint.Cap.BUTT", code)
        self.assertIn("1.4f, Paint.Cap.ROUND", code)

    def test_focus_uses_host_icon_and_measured_rows(self):
        source = render_source(focus=True)
        self.assertNotRegex(source, r"/\*[A-Z_]+\*/")
        self.assertIn("@Test public void focus()", source)
        self.assertIn("case R.drawable.msg2_speech:", source)
        self.assertIn("pen.setStyle(Paint.Style.STROKE)", source)
        self.assertIn("pen.setStrokeCap(cap)", source)
        self.assertIn("iconView.setImageBitmap(icon(icon))", source)
        self.assertIn("SettingCell.Factory.illgram(row.item,zh,row.state)", source)

    def test_invalid_stage_rejected_before_generating_java(self):
        for version in ('"invalid"', "../outside", "line\nbreak"):
            with self.subTest(version=version), self.assertRaisesRegex(ValueError, "阶段名"):
                render_source(version, focus=True)
