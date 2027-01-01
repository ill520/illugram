# SPDX-License-Identifier: GPL-2.0-or-later
"""离线核对宿主最终发送值，并对新增的设备信息读取和出口做保守检查。"""
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest

HERE = Path(__file__).resolve().parent
TOOLS = runpy.run_path(str(HERE / "mercury_sources.py"))
ROOT = HERE.parents[1]
SENSITIVE = re.compile(
    r"Build\s*\.\s*(?:MODEL|MANUFACTURER|BRAND|FINGERPRINT|HARDWARE|SERIAL|PRODUCT|DEVICE|BOARD|getSerial)\b"
    r"|ANDROID_ID|getCertificateSHA256Fingerprint|getInstallSourceInfo|getInstallerPackageName"
    r"|getDeviceId\(|getImei\(|getSubscriberId\(|getSystemLocaleStringIso639\(|getRawOffset\("
    r"|(?:device_model|system_version|system_lang_code)\s*=|(?:certFingerprint|currentPerformanceClass|currentDeviceTimezone)\b"
    r"|(?:\.put\(|\.write\w*\(|\w+\.\w+\s*=).*(?:Build\.VERSION\.(?:SDK_INT|RELEASE)|TimeZone\.getDefault\()"
    r"|ro\.(?:product\.|build\.fingerprint)|(?:tz_offset|perf_cat|device_token)\"")


def function(source, signature):
    start = source.index(signature)
    return source[start:source.index("\n}", start)+2]


class DevicePrivacyTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        n = "TMessagesProj/jni/tgnet/"
        j = "TMessagesProj/src/main/java/"
        cls.cm, cls.engine, cls.scheme, cls.java, cls.locale, cls.messages, cls.ui = TOOLS["patched_sources"](
            n+"ConnectionsManager.cpp", n+"ConnectionsManagerEngine.cpp", n+"MTProtoScheme.cpp",
            j+"org/telegram/tgnet/ConnectionsManager.java", j+"org/telegram/messenger/LocaleController.java",
            j+"org/telegram/messenger/MessagesController.java", j+"it/belloworld/mercurygram/ui/MercurygramSettingsActivity.java")

    def test_native_parameters(self):
        methods = [function(self.scheme, "void "+name+"::serializeToStream(") for name in
                   ("TL_jsonString", "TL_jsonNumber", "TL_jsonObjectValue", "TL_jsonObject", "initConnection")]
        methods.extend([function(self.cm, "void ConnectionsManager::setPrivateProfile("),
                        function(self.cm, "JSONValue *ConnectionsManager::createInitParams("),
                        function(self.cm, "std::unique_ptr<TLObject> ConnectionsManager::wrapInLayer("),
                        function(self.engine, "static inline MTString engineString("),
                        function(self.engine, "void ConnectionsManager::engineFillEnvironment(")])
        source = (HERE/"privacy_host/params.cpp.txt").read_text().replace("@FUNCTIONS@", "\n".join(methods))
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp)/"probe"
            subprocess.run(["c++", "-std=c++17", "-x", "c++", "-", "-o", target], input=source,
                           text=True, check=True, timeout=45)
            subprocess.run([target], cwd=tmp, check=True, timeout=10)

    def test_no_new_device_sources(self):
        bad = []
        for folder in ("core/src", "android/src", "integration/src", "hosts/mercurygram"):
            for file in (ROOT/folder).rglob("*"):
                if file.suffix not in (".java", ".kt", ".cpp", ".h", ".rs", ".patch"):
                    continue
                for num, line in enumerate(file.read_text().splitlines(), 1):
                    if file.suffix == ".patch" and not line.startswith("+"):
                        continue
                    if SENSITIVE.search(line):
                        bad.append((file.name, num))
        self.assertEqual([], bad)
        self.assertIsNotNone(SENSITIVE.search("req.source = android.os.Build.MODEL;"))
        self.assertIsNotNone(SENSITIVE.search("event.data = Build.FINGERPRINT;"))

    def test_init_logout_and_push(self):
        init = self.java.split("public ConnectionsManager(int instance)")[1].split("public boolean isPushConnectionEnabled")[0]
        self.assertIsNone(SENSITIVE.search(init))
        self.assertIn("DevicePrivacy.profile(", self.java)
        self.assertIn("profile.model, profile.system", self.java)
        self.assertIn('LocaleController.connectionLanguage(), "en", configPath, logPath, "", "", "", packageId,', self.java)
        self.assertIn('currentSystemLangCode = "en";', self.cm)
        self.assertIn('mt_set_init_connection_flags(0);', self.cm)
        self.assertNotIn("getInitFlags(", self.cm)
        self.assertNotIn("setSystemLangCode(", self.locale)
        self.assertIn("DevicePrivacy.logout(currentAccount)", self.messages)
        self.assertIn("req.token = regid;", self.messages)
        self.assertIn("currentDeviceModel", self.engine.split("std::string hash =")[1].split("uint8_t digest")[0])

    def test_read_only_privacy_note(self):
        audit = runpy.run_path(str(ROOT/"scripts/verify-bilingual.py"))["java_words"]
        self.assertGreater(audit("MercurygramSettingsActivity.java", self.ui), 0)
        self.assertIn("section == SettingsHub.Section.PRIVACY", self.ui)
        self.assertIn("SettingsRegistry.REDUCE_TRACKING_FINGERPRINT", self.ui)
        for value in ("默认", "通用", "随机", "登录时间", "网络地址", "手机号", "会发送当前界面语言",
                      "random", "login time", "IP address", "phone number", "current interface language"):
            self.assertIn(value, self.ui)
