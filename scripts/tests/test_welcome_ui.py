# SPDX-License-Identifier: GPL-2.0-or-later
"""重放欢迎页补丁，用宿主实际英文资源和简中资源检查六页文案与底栏。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET

from mercury_sources import LAYERS, jdk_bin, patched_sources


def section(source, start, end):
    left = source.index(start)
    return source[left:source.index(end, left)]


class WelcomeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        prefix = "TMessagesProj/src/main/"
        java = prefix + "java/org/telegram/"
        cls.intro, cls.base, cls.utilities, cls.english = patched_sources(
            java + "ui/IntroActivity.java", java + "ui/ActionBar/BaseFragment.java",
            java + "messenger/AndroidUtilities.java", prefix + "res/values/strings.xml")

    def test_language(self):
        intro = self.intro
        self.assertIn("getSystemDefaultLocale()", section(
            intro, "public boolean onFragmentCreate()", "public View createView"))
        self.assertIn("startMessagingButton.setText(welcomeString(R.string.StartMessaging))", intro)
        self.assertEqual(intro.count("themeIconView.setContentDescription(welcomeString("), 2)
        self.assertIn("switchLanguageTextView.setText(continueLabel(", intro)
        keys = [f"Page{n}{suffix}" for suffix in ("Title", "Message") for n in (2, 3, 5, 4, 6)]
        pages = section(intro, "titles = new CharSequence", "return true;")
        self.assertEqual(re.findall(r"welcomeString\(R.string.(Page\w+)\)", pages), keys)
        keys += ["StartMessaging", "AccDescrSwitchToDayTheme", "AccDescrSwitchToNightTheme"]
        with tempfile.TemporaryDirectory() as tmp:
            # 简中资源由 app-labels 新增，固定提交中还没有这个文件。
            path = "TMessagesProj/src/main/res/values-zh/strings.xml"
            patches = [LAYERS["LAYERS"] / (name + ".patch") for name in LAYERS["BASE"] + LAYERS["CORE"]]
            subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + path,
                            *patches], cwd=tmp, check=True)
            chinese = ET.parse(Path(tmp) / path).getroot()
            self.assertCountEqual([node.get("name") for node in chinese if node.get("name") in keys], keys)
            english = ET.fromstring(self.english)
            for key in keys:
                query = f"string[@name='{key}']"
                en = english.findtext(query)
                zh = chinese.findtext(query).replace(r"\n", "\n")
                self.assertRegex(en, "[a-zA-Z]")
                self.assertNotRegex(en, "[一-鿿]")
                self.assertRegex(zh, "[一-鿿]")
                self.assertNotRegex(zh.replace("Telegram", ""), "[a-zA-Z]")
                self.assertEqual(zh.count("**") % 2, 0)
            self.assertEqual(chinese.findtext("string[@name='StartMessaging']"), "开始聊天")
        self.assertIn("LocalizationUtils.getLocalizationAsset(welcomeLocale)", intro)
        self.assertIn(".addResLocalization(ApplicationLoader.applicationContext, asset)", intro)
        self.assertIn("welcomePack.getByResId(ApplicationLoader.applicationContext, id)", intro)
        self.assertIn("value != null ? value : LocaleController.getString(id)", intro)
        self.probe("""
            import java.util.Locale;
            class Probe {
                Locale welcomeLocale;
                %s
                %s
                %s
                public static void main(String[] args) {
                    Probe p = new Probe();
                    for (String tag : new String[]{"zh", "zh-CN", "zh-SG", "zh-Hans-HK", "zh-Hans",
                            "zh-Hant", "zh-HK", "zh-TW", "zh-MO", "zh-Hant-TW", "zh-Hant-HK"}) {
                        p.welcomeLocale = welcomeLocaleFor(Locale.forLanguageTag(tag));
                        assert Locale.SIMPLIFIED_CHINESE.equals(p.welcomeLocale) : tag;
                        assert p.welcomeIntro().contains("非官方 Telegram 客户端");
                        assert p.continueLabel("en", "Continue in English").contains("英语");
                    }
                    for (String tag : new String[]{"en-US", "en-GB"}) {
                        p.welcomeLocale = welcomeLocaleFor(Locale.forLanguageTag(tag));
                        assert Locale.ENGLISH.equals(p.welcomeLocale);
                        assert p.welcomeIntro().contains("Telegram API");
                        assert !p.welcomeIntro().matches("(?s).*[一-鿿].*");
                        assert p.continueLabel("zh-CN", "使用中文").contains("Chinese");
                    }
                    for (String tag : new String[]{"fr", "it", "de"}) {
                        p.welcomeLocale = welcomeLocaleFor(Locale.forLanguageTag(tag));
                        assert p.welcomeLocale == null : tag;
                        assert p.continueLabel("de", "Deutsch").equals("Deutsch");
                    }
                }
            }
        """ % (section(intro, "private static Locale welcomeLocaleFor", "private String welcomeString"),
               section(intro, "private String welcomeIntro()", "private String continueLabel"),
               section(intro, "private String continueLabel", "    @Override")))
        self.assertIn("welcomeIntro(),", pages)

    def test_theme(self):
        intro = self.intro
        for start, end in (("public void onResume()", "public void onPause()"),
                           ("private void updateColors(", "private int glTexturesColor"),
                           ("public void onThemeColorsChanged()", "private void reloadGlTextures()")):
            self.assertIn("syncWelcomeNavigation();", section(intro, start, end))
        # 执行实际的宿主 setter 和亮度公式，模拟前后台、旧系统及深浅往返。
        self.probe("""
            class Probe {
                static class Build {
                    static class VERSION { static int SDK_INT = 34; }
                    static class VERSION_CODES { static final int O = 26; }
                }
                static class Color {
                    static int red(int x) { return (x >> 16) & 255; }
                    static int green(int x) { return (x >> 8) & 255; }
                    static int blue(int x) { return x & 255; }
                }
                static class Window { int getNavigationBarColor() { return 0; } }
                static class Activity { Window getWindow() { return null; } }
                static class LaunchActivity extends Activity {
                    int color;
                    void setNavigationBarColor(int value) { color = value; }
                }
                static class AndroidUtilities {
                    static boolean light;
                    static void setLightNavigationBar(Activity a, boolean value) { light = value; }
                    %s
                }
                LaunchActivity parentLayout = new LaunchActivity(), activity = new LaunchActivity();
                Activity getParentActivity() { return activity; }
                boolean last = true;
                boolean isLastFragment() { return last; }
                boolean isSupportEdgeToEdge() { return false; }
                int color;
                int getNavigationBarColor() { return color; }
                %s
                %s
                public static void main(String[] args) {
                    Probe p = new Probe();
                    for (int color : new int[]{0xfff1f1f2, 0xff000000, 0xfff1f1f2}) {
                        p.color = color;
                        p.syncWelcomeNavigation();
                        assert p.activity.color == color && p.parentLayout.color == color;
                        assert AndroidUtilities.light == (color != 0xff000000);
                    }
                    p.last = false;
                    p.color = 0xff000000;
                    p.syncWelcomeNavigation();
                    assert p.activity.color == 0xfff1f1f2 && AndroidUtilities.light;
                    p.last = true;
                    Build.VERSION.SDK_INT = 24;
                    p.syncWelcomeNavigation();
                    assert p.activity.color == 0xfff1f1f2 && AndroidUtilities.light;
                }
            }
        """ % (section(self.utilities, "public static float computePerceivedBrightness(", "public static int getPatternColor"),
               section(self.base, "public void setNavigationBarColor(", "public boolean isBeginToShow"),
               section(intro, "private void syncWelcomeNavigation()", "private void updateColors(")))

    def probe(self, source):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "Probe.java"
            path.write_text(source, encoding="utf-8")
            subprocess.run([jdk_bin() / "java", "-ea", "-Dfile.encoding=UTF-8", path.name],
                           cwd=tmp, timeout=30, check=True)
