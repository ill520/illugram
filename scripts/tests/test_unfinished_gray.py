# SPDX-License-Identifier: GPL-2.0-or-later
"""只有实测通过的选项才正常显示，其余标灰；并核对三处外部联网都要先经用户同意。"""
from pathlib import Path
import os
import re
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / "android/src/org/fluxgram/ui"
LAYERS = ROOT / "hosts/mercurygram"

# 27e 前有开关对照或真机收发证据的选项。新增一项必须先有实测记录。
PROVEN = set("""SEARCH TODO HIDE_CHAT_KEYBOARD B8_RECIPIENT SHOW_CHAR_COUNTER B8_QUICKSAVED B8_LOCALNOTES
DISABLE_INSTANT_VIEW B8_SWIPEEDIT B8_DAYSTART DELETE_FOR_ALL_DEFAULT B8_SECONDS B8_SERVICETIME B8_PINSTRIPE
B8_DENSITY B8_RADIUS PREFER_SECRET_CHATS HIDDEN_ACCOUNTS ARCHIVE B8_BACKUP RECALL QUIET_READ B8_VOICE
B8_KEEPPHOTOS B8_KEEPBURNED B8_SCREENSHOTS B8_UNREADHIGHLIGHT HIDE_PREVIEWS""".split())
# 收件箱不在列表显示，版本行只展示版本号。
NOT_OPTIONS = {"INBOX", "VERSION"}

PROBE = """import org.fluxgram.ui.SettingsRegistry;
public class Probe { public static void main(String[] a) {
  for (SettingsRegistry s : SettingsRegistry.values()) System.out.println(s.name() + " " + s.unfinished());
} }"""


class UnfinishedGrayTest(unittest.TestCase):
    def test_only_proven_options_look_finished(self):
        with tempfile.TemporaryDirectory() as folder:
            probe = Path(folder) / "Probe.java"
            probe.write_text(PROBE)
            home = os.environ.get("JAVA_HOME")
            tool = (lambda n: str(Path(home) / "bin" / n)) if home else (lambda n: n)
            subprocess.run([tool("javac"), "-encoding", "UTF-8", "-d", folder, str(UI / "SettingsRegistry.java"),
                            str(probe)], check=True, capture_output=True)
            out = subprocess.run([tool("java"), "-cp", folder, "Probe"], check=True, capture_output=True, text=True).stdout
        state = dict(line.split() for line in out.splitlines())
        finished = {name for name, gray in state.items() if gray == "false"}
        self.assertEqual(finished, PROVEN | NOT_OPTIONS)

    def test_gray_row_and_notice_are_wired(self):
        patch = (LAYERS / "unfinished-gray.patch").read_text()
        added = "\n".join(l[1:] for l in patch.splitlines() if l.startswith("+"))
        self.assertIn("unfinished = entry != null && entry.unfinished();", added)
        self.assertIn("未完工 · ", added)
        self.assertRegex(added, r"if \(entry\.unfinished\(\) && trying != entry\) \{\s+explainUnfinished")
        # 灰色只是提示，不得顺手改掉用户已有的开关。
        self.assertNotRegex(added, r"putBoolean|setChecked|saveConfig")

    def test_outside_requests_need_consent(self):
        patch = (LAYERS / "private-network.patch").read_text()
        added = "\n".join(l[1:] for l in patch.splitlines() if l.startswith("+"))
        removed = "\n".join(l[1:] for l in patch.splitlines() if l.startswith("-"))
        self.assertEqual(len(re.findall(r"\.setStyle\(", added)), 1)
        self.assertEqual(len(re.findall(r"\.setStyle\(", removed)), 2)
        self.assertRegex(added, r"tilesAllowed\(\) \? style\.fromUri\(url\) : style\.fromJson")
        self.assertIn("getBoolean(TILES_ALLOWED, false)", added)
        self.assertEqual(removed.count("ensureVadDownloaded();"), 2)
        self.assertEqual(re.findall(r"\S*ensureVadDownloaded\S*", added), ["confirmDownload(MgWhisperModel::ensureVadDownloaded);"])


if __name__ == "__main__":
    unittest.main()
