# SPDX-License-Identifier: GPL-2.0-or-later
"""执行固定宿主的翻译分发代码，用计数器替代外部服务。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


class OfflineTranslationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        root = "TMessagesProj/src/main/java/it/belloworld/mercurygram/"
        source, cls.settings = patched_sources(root + "translate/MgTranslateDispatcher.java",
                                               root + "ui/MercurygramTranslationSettingsActivity.java")
        # 保留字符串与批量调度、服务识别和密聊的真实实现，替代实体转换及 UI。
        code = (source[source.index("public final class"):source.index("    /** Result of the entity")]
                + source[source.index("    public static Outcome dispatchTexts("):
                         source.index("    private static void maybeShowFormatToast()")])
        temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temp.cleanup)
        cls.base = Path(temp.name)
        probe = cls.base / "MgTranslateDispatcher.java"
        probe.write_text("import java.util.List;\n" + code + PROBE, encoding="utf-8")
        subprocess.run([jdk_bin() / "javac", "--release", "17", str(probe)], check=True, timeout=30)

    def run_case(self, case):
        process = subprocess.run([jdk_bin() / "java", "-ea", "-cp", self.base,
                                  "MgTranslateDispatcher", case], capture_output=True, text=True, timeout=15)
        self.assertEqual(process.returncode, 0, process.stderr)

    def test_unavailable_or_failed(self):
        for mode in ("missing", "failed", "empty"):
            with self.subTest(mode=mode):
                self.run_case(mode)

    def test_batch_keeps_offline_choice(self):
        self.run_case("batch")

    def test_success_and_explicit_other_modes(self):
        self.run_case("success")

    def test_no_fallback_control_or_hint(self):
        self.assertNotIn("ID_AUTO_FALLBACK", self.settings)
        self.assertNotIn("R.string.MercurygramTranslationOfflineNoApp", self.settings)


PROBE = """
    @interface Nullable {}
    static class ApplicationLoader { static Object applicationContext; }
    static class SharedConfig {
        static final String MG_TRANSLATE_MODE_DEFAULT = "default", MG_TRANSLATE_MODE_CLOUD = "cloud",
            MG_TRANSLATE_MODE_OFFLINE = "offline", MG_TRANSLATE_MODE_ALTERNATIVE = "alternative";
        static String mg_translateMode = "offline", mg_translateAltEngine = "other";
        static boolean mg_translateAutoFallback = true;
    }
    static class Utilities { interface Callback<T> { void run(T value); } }
    static class MgMozhiClient { static String engineLabel(String name) { return name; } }
    static class MgAidlTranslate {
        enum Reason { PROVIDER_UNAVAILABLE, MODEL_NOT_INSTALLED, UNEXPECTED }
        record Failure(Reason reason) { static Failure of(Reason reason) { return new Failure(reason); } }
        static boolean isUsable(Object context) { return !test.equals("missing"); }
        static String providerLabel(Object context) { return "local"; }
        static void translate(String text, String lang, Result callback) {
            if (test.equals("failed")) callback.done(null, false, Failure.of(Reason.MODEL_NOT_INSTALLED));
            else if (test.equals("empty")) callback.done(null, false, null);
            else {
                if (test.equals("batch")) SharedConfig.mg_translateMode = "alternative";
                callback.done("ok", false, null);
            }
        }
    }
    static class TranslateAlert2 {
        interface Callback { void run(String output, boolean rate); }
        static void alternativeTranslate(String text, String from, String to, Callback callback) {
            http++;
            callback.run("http", false);
        }
    }
    static void maybeShowFormatToast() {}
    static int http, callbacks;
    static String test, output;
    static MgAidlTranslate.Failure error;
    public static void main(String[] args) {
        test = args[0];
        Result done = (text, rate, failure) -> { callbacks++; output = text; error = failure; };
        if (test.equals("batch")) {
            assert dispatchTexts(List.of("a", "b"), "zh", values -> callbacks++) == Outcome.HANDLED;
            assert callbacks == 1 && http == 0 : "批量翻译切换设置后联网";
            return;
        }
        assert dispatch("sample", null, "zh", done) == Outcome.HANDLED;
        assert http == 0 : "离线模式调用 HTTP " + http + " 次";
        assert callbacks == 1;
        assert !"other".equals(poweredByLabel());
        if (test.equals("success")) {
            assert "ok".equals(output) && error == null;
            SharedConfig.mg_translateMode = "alternative";
            assert dispatch("sample", null, "zh", done) == Outcome.HANDLED;
            assert http == 1 && "http".equals(output) && callbacks == 2;
            SharedConfig.mg_translateMode = "cloud";
            assert dispatch("sample", null, "zh", done) == Outcome.FORCE_CLOUD;
            SharedConfig.mg_translateMode = "default";
            assert dispatch("sample", null, "zh", done) == Outcome.PUNT_TO_UPSTREAM;
        } else {
            assert output == null && error != null;
            assert error.reason == (test.equals("missing") ? MgAidlTranslate.Reason.PROVIDER_UNAVAILABLE
                        : test.equals("failed") ? MgAidlTranslate.Reason.MODEL_NOT_INSTALLED
                        : MgAidlTranslate.Reason.UNEXPECTED);
        }
    }
}
"""
