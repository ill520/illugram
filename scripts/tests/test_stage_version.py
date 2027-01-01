# SPDX-License-Identifier: GPL-2.0-or-later
"""重放正式宿主补丁，检查构建阶段名和关于页的实际分支。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from mercury_sources import SCRIPTS, jdk_bin, patched_sources
from test_settings_hub import HOME, HUB


class StageVersionTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.gradle, cls.hub, cls.home = patched_sources("TMessagesProj/build.gradle", HUB, HOME)

    def test_candidate_name_becomes_a_quoted_build_field(self):
        script = (SCRIPTS / "build-candidate.sh").read_text(encoding="utf-8")
        self.assertIn('output="$output-$FLUX_CANDIDATE_RUN"', script)
        self.assertIn("namespace 'org.telegram.messenger'", self.gradle)
        config = self.gradle.split("defaultConfig {", 1)[1].split("buildTypes {", 1)[0]
        self.assertIn('def illgramStage = System.getenv("FLUX_CANDIDATE_RUN") ?: ""', config)
        self.assertIn("""buildConfigField "String", "ILLGRAM_STAGE", '"' + illgramStage + '"'""", config)
        validation = re.search(r'if \(illgramStage && !\(illgramStage ==~ /([^/]+)/\)\) \{\s+'
                               r'throw new GradleException', config)
        self.assertIsNotNone(validation)
        for valid in ("xiaomi25a", "xiaomi26a-p1", "xiaomi26a", "xiaomi26b", "A_1.2"):
            self.assertRegex(valid, "^" + validation[1] + "$")
        for invalid in ("../bad", 'a"b', "a b", "a\\b", "a\nb", "a$1", "-a"):
            self.assertIsNone(re.fullmatch(validation[1], invalid))

    def test_about_uses_stage_or_original_install_version(self):
        self.assertIn("import org.telegram.messenger.BuildConfig;", self.hub)
        branch = re.search(r"case VERSION:\s*(return value\([^;]+;)", self.hub)
        self.assertIsNotNone(branch)
        with tempfile.TemporaryDirectory() as tmp:
            fixture = Path(tmp, "About.java")
            fixture.write_text("""
                class About {
                    static class BuildConfig { static String ILLGRAM_STAGE; }
                    static class MgUpdateChecker {
                        static String currentInstallVersion() { return "host-version"; }
                    }
                    static String value(String text) { return text; }
                    static String about() { %s }
                    public static void main(String[] args) {
                        for (String stage : args) {
                            BuildConfig.ILLGRAM_STAGE = stage;
                            System.out.println(about());
                        }
                    }
                }
            """ % branch[1], encoding="utf-8")
            names = ["xiaomi25a", "xiaomi26a-p1", "xiaomi26a", "xiaomi26b"]
            result = subprocess.run([jdk_bin() / "java", str(fixture), *names, ""], cwd=tmp,
                                    capture_output=True, text=True, timeout=20)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(result.stdout.splitlines(), names + ["host-version"])

    def test_version_can_wrap_and_recycled_rows_reset(self):
        binding = self.home.split("private void bindIllgram(UItem item, boolean divider)", 1)[1].split("boundSetting = entry;", 1)[0]
        self.assertIn("boolean version = entry == SettingsRegistry.VERSION;", binding)
        self.assertIn("boolean singleLine = entry != null && !version;", binding)
        self.assertIn("valueView.setSingleLine(singleLine);", binding)
        self.assertIn("valueView.setEllipsize(singleLine ? TextUtils.TruncateAt.END : null);", binding)
        self.assertIn('", " + item.textValue', binding)

    def test_version_sits_below_the_home_page(self):
        """用例名沿用清单里的旧名。底部那行已按用户要求去掉，这里改为核对首页和搜索都不再显示。"""
        fill = self.hub.split("private void fillItems(", 1)[1].split("\n    }\n", 1)[0]
        start = fill.index("hub.rows(query);")
        self.assertLess(start, fill.index("rows.removeIf(row -> row.item == SettingsRegistry.VERSION);"))
        self.assertLess(fill.index("rows.removeIf("), fill.index("for ("))
        self.assertNotIn("asCenterShadow", fill)
        self.assertEqual(fill.count("SettingsRegistry.VERSION"), 1)

    def test_settings_bottom_shows_only_name_and_date_version(self):
        registry = (SCRIPTS.parent / "android/src/org/fluxgram/ui/SettingsRegistry.java").read_text(encoding="utf-8")
        version = re.search(r'String APP_VERSION = "([^"]+)";', registry)[1]
        # 年后两位.月.日，月和日不补零。
        self.assertRegex(version, r"^\d{2}\.(?:[1-9]|1[0-2])\.(?:[1-9]|[12]\d|3[01])$")
        body = self.home.split("public String getVersionName() {", 1)[1].split("\n    }\n", 1)[0]
        self.assertIn("return formatString(R.string.TelegramVersion, SettingsRegistry.APP_VERSION);", body)
        self.assertNotIn("CPU_ABI", body)
        bottom = self.home.split("versionView = new TextView(context);", 1)[1].split("navigationBar = new View", 1)[0]
        self.assertNotIn("Drawable(R.", bottom)
        self.assertNotIn("setCompoundDrawables", bottom)

    def test_new_name_keeps_stored_data_names(self):
        root = SCRIPTS.parent
        for path, names in {
            "android/src/org/fluxgram/ui/TaskStore.java": ("illgram-tasks.db",),
            "android/src/org/fluxgram/ui/TodayChoices.java": ("illgram-today.db",),
            "android/src/org/fluxgram/ui/RecallVault.java": ("illgram-recalls-v1", "illgram.local-recalls.v1."),
            "android/src/org/fluxgram/ui/ApprovalStorage.java": ("illgram-vault-", "illgram-approvals-"),
            "hosts/mercurygram/src/org/telegram/ui/RecallInstall.java": ("illgram-26g-new", "illgram-26g-checked"),
        }.items():
            source = (root / path).read_text(encoding="utf-8")
            for name in names:
                self.assertIn('"' + name + '"', source, path)
        text = (root / "hosts/mercurygram/illugram-name.patch").read_text(encoding="utf-8")
        for key in ("illgram-features-v1", "illgram-settings-v1", "illgram-profiles-v1", "illgram.airport.pool.v1",
                    "illgram_quiet_read_v1", "illgram-kept"):
            self.assertNotIn(key.replace("illgram", "illugram"), text)
        en, zh, backup = patched_sources("TMessagesProj/src/main/res/values/mg_strings.xml",
                                         created=("TMessagesProj/src/main/res/values-zh/mg_strings.xml",
                                                  "TMessagesProj/src/main/java/org/telegram/ui/IllgramBackup.java"))
        spoken = (root / "android/src/org/fluxgram/ui/UiText.java").read_text(encoding="utf-8")
        self.assertIn('(locale() == Locale.ENGLISH ? en : zh).replace("illgram", "illugram")', spoken)
        self.assertIn('Intent.EXTRA_TITLE, "illugram-settings.txt"', backup)
        for source in (zh, en):
            self.assertEqual(re.findall(r">[^<]*\billgram\b[^<]*</string>", source), [])
            self.assertIn("illugram", source)
