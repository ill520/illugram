# SPDX-License-Identifier: GPL-2.0-or-later
"""直接编译纯 Java 规则，使用合成的保存时间和聊天行状态。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin


CORE = Path(__file__).resolve().parents[2] / "core/src/org/fluxgram/core"


class MediaViewTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(prefix="mediaview")
        cls.addClassCleanup(cls.temp.cleanup)
        cls.out = Path(cls.temp.name)
        cls.jdk = jdk_bin()
        sources = []
        for name, probe in (("DownloadFolders", DOWNLOAD), ("DialogHighlights", HIGHLIGHTS)):
            source = CORE / (name + ".java")
            if source.is_file():
                test = cls.out / (name + "Probe.java")
                test.write_text(probe, encoding="utf-8")
                sources.extend([source, test])
        if sources:
            subprocess.run([cls.jdk / "javac", "--release", "8", "-proc:none", "-encoding", "UTF-8",
                            "-cp", cls.out, "-d", cls.out, *sources], check=True, timeout=25)

    def run_rule(self, name, key):
        self.assertTrue((CORE / (name + ".java")).is_file(), f"{key} 缺少 {name} 规则")
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.out, name + "Probe", key],
                       check=True, timeout=5)

    def test_month_downloads(self):
        self.run_rule("DownloadFolders", "monthdownloads")

    def test_month_directory(self):
        self.run_rule("DownloadFolders", "monthdirectory")

    def test_mixed_batch(self):
        self.run_rule("DownloadFolders", "mixedbatch")

    def test_unread_highlight(self):
        self.run_rule("DialogHighlights", "unreadhighlight")

    def test_pin_stripe(self):
        self.run_rule("DialogHighlights", "pinstripe")


DOWNLOAD = r"""
import java.io.File;
import java.util.Locale;
import java.util.TimeZone;
import static org.fluxgram.core.DownloadFolders.batchFolder;
import static org.fluxgram.core.DownloadFolders.folder;
import static org.fluxgram.core.DownloadFolders.isMonthDirectory;

class DownloadFoldersProbe {
    static void check(String expected, String actual) {
        assert expected.equals(actual) : expected + " / " + actual;
    }

    public static void main(String[] args) {
        if (args[0].equals("mixedbatch")) {
            for (boolean enabled : new boolean[]{false, true}) {
                String base = folder(enabled, 35, 2, 1704067199999L, TimeZone.getTimeZone("UTC"));
                String ordinary = enabled ? "Telegram/2023-12" : "Telegram";
                check(ordinary, batchFolder(base, false, false));
                check("Telegram", batchFolder(base, true, false));
                check(ordinary, batchFolder(base, false, false));
                check("Telegram", batchFolder(base, false, true));
                check("Telegram", batchFolder(base, true, true));
            }
            return;
        }
        if (args[0].equals("monthdirectory")) {
            // File 仅表示路径。用调用方传入的目录标志，不创建或访问下载目录。
            File root = new File("Download");
            File folder = new File(root, "Telegram");
            File month = new File(folder, "2024-01");
            assert isMonthDirectory(true, 29, root, month, true);
            assert isMonthDirectory(true, 35, root, new File(folder, "0001-01"), true);
            assert isMonthDirectory(true, 35, root, new File(folder, "9999-12"), true);
            assert !isMonthDirectory(false, 35, root, month, true);
            assert !isMonthDirectory(true, 28, root, month, true);
            assert !isMonthDirectory(true, 35, root, month, false);
            assert !isMonthDirectory(true, 35, null, month, true);
            assert !isMonthDirectory(true, 35, root, null, true);
            for (String name : new String[]{"0000-01", "2024-00", "2024-13", "２０２４-０１",
                    "2024-1", "20241-01", "2024-01.txt", "sub/2024-01", "2024-01 "}) {
                assert !isMonthDirectory(true, 35, root, new File(folder, name), true) : name;
            }
            assert !isMonthDirectory(true, 35, root, new File(root, "2024-01"), true);
            assert !isMonthDirectory(true, 35, root, new File("Other/Telegram/2024-01"), true);
            return;
        }
        // 西历 2024 年 3 月 1 日零时。西岸仍是闰年 2 月 29 日。
        long start = 1709251200000L;
        TimeZone utc = TimeZone.getTimeZone("UTC");
        TimeZone west = TimeZone.getTimeZone("America/Los_Angeles");
        TimeZone east = TimeZone.getTimeZone("Asia/Shanghai");
        Locale.setDefault(new Locale("th", "TH"));
        TimeZone.setDefault(east);
        check("Telegram/2024-02", folder(true, 29, 2, start, west));
        check("Telegram/2024-03", folder(true, 36, 2, start, utc));
        check("Telegram/2024-02", folder(true, 36, 2, start - 1, utc));
        // 同一保存动作跨年后仍使用传入的开始时间。
        check("Telegram/2023-12", folder(true, 29, 2, 1704067199999L, utc));
        check("Telegram/2024-01", folder(true, 29, 2, 1704067199999L, east));
        Locale.setDefault(new Locale("ar", "EG"));
        check("Telegram/1969-12", folder(true, 35, 2, -1, utc));
        check("Telegram/1970-01", folder(true, 35, 2, 0, utc));
        check("Telegram", folder(false, 35, 2, start, east));
        check("Telegram", folder(true, 28, 2, start, east));
        check("Telegram", batchFolder(folder(true, 35, 2, start, east), false, true));
        for (int type : new int[]{-1, 0, 1, 3, 4, Integer.MAX_VALUE}) {
            check("Telegram", folder(true, 35, type, start, east));
        }
        check("Telegram", folder(true, 35, 2, start, null));
        check("Telegram", folder(true, 35, 2, Long.MIN_VALUE, utc));
        check("Telegram", folder(true, 35, 2, Long.MAX_VALUE, utc));
        check("Telegram/9999-12", folder(true, 35, 2, 253402300799999L, utc));
        check("Telegram", folder(true, 35, 2, 253402300800000L, utc));
    }
}
"""


HIGHLIGHTS = r"""
import static org.fluxgram.core.DialogHighlights.*;

class DialogHighlightsProbe {
    public static void main(String[] args) {
        boolean unreadCase = args[0].equals("unreadhighlight");
        // 每种开关组合都检查另一个标记是否保持独立，并覆盖两种标记同时显示。
        for (int bits = 0; bits < 64; bits++) {
            int result = flags((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0,
                               (bits & 8) != 0, (bits & 16) != 0, (bits & 32) != 0);
            assert result >= 0 && result <= 3 : result;
            if (unreadCase) {
                assert ((result & 1) != 0) == ((bits & 15) == 13) : bits;
            } else {
                assert ((result & 2) != 0) == ((bits & 51) == 49) : bits;
            }
        }
        if (unreadCase) {
            assert tint(0xff123456, false) == 0x1a123456;
            assert tint(0x66445678, true) == 0x24445678;
            assert tint(0x00000000, true) == 0x24000000;
        } else {
            assert stripeLeft(411, 3, false) == 0;
            assert stripeLeft(411, 3, true) == 408;
            assert stripeLeft(2, 3, true) == 0;
            assert stripeLeft(0, 3, true) == 0;
            assert stripeLeft(-1, 3, true) == 0;
            assert stripeLeft(411, 0, true) == 0;
            assert stripeLeft(411, -1, true) == 0;
        }
    }
}
"""
