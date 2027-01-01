# SPDX-License-Identifier: GPL-2.0-or-later
"""按实际登录页调用检查中英文。单独传 --apk 可再核对成品语言包和资源 ID。"""
from pathlib import Path
import re
import runpy
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

from mercury_sources import LAYERS, SCRIPTS, jdk_bin, patched_sources


VERIFY = runpy.run_path(str(SCRIPTS / "verify-bilingual.py"))
MAIN = "TMessagesProj/src/main/"
JAVA = MAIN + "java/org/telegram/"
PAGES = (JAVA + "ui/LoginActivity.java", JAVA + "ui/CountrySelectActivity.java",
         JAVA + "ui/Components/LoginOrView.java", JAVA + "ui/CodeFieldContainer.java",
         MAIN + "java/it/belloworld/mercurygram/MgQrLogin.java")
PHONE = ("YourNumber", "StartText", "Country", "PhoneNumber")


def login_keys(pages, alerts):
    # 登录错误还会跳到公用弹窗，限定在登录请求和升级弹窗，避开无关业务。
    code = "\n".join(pages)
    direct = re.search(r'\bset(?:Text|Title|Message|Hint|ContentDescription)\(\s*"[A-Za-z]', code)
    if direct:
        raise ValueError("登录页有硬编码英文 " + direct.group())
    code += alerts[alerts.index("request instanceof TL_account.confirmPhone"):
                   alerts.index("request instanceof TL_account.updateUsername")]
    start = alerts.index("public static AlertDialog showUpdateAppAlert(")
    code += alerts[start:alerts.index("public static AlertDialog.Builder createLanguageAlert(", start)]
    keys = set(re.findall(r"\bR\.string\.(\w+)", code))
    # 宿主自动回退到英文时，数字 1 仍可能使用 _one。
    for key in re.findall(r'\bformatPluralString(?:Comma)?\(\s*"(\w+)"', code):
        keys.update((key + "_one", key + "_other"))
    keys.remove("AppName")  # 品牌名由 verify-login.py 另行核对。
    return keys


def translations():
    # 简中 XML 是补丁新建的文件，在空目录中重放，不能从原版 git show。
    files = [MAIN + "res/values-zh/" + name for name in ("strings.xml", "mg_strings.xml")]
    patches = [LAYERS["LAYERS"] / (n + ".patch") for n in LAYERS["BASE"] + LAYERS["CORE"]]
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run(["git", "apply", "--whitespace=error-all",
                        *("--include=" + p for p in files), *patches], cwd=tmp, check=True)
        base, extra = [VERIFY["read_xml"](Path(tmp) / p) for p in files]
        if base.keys() & extra.keys():
            raise ValueError("原生与扩展简中词条重复")
        return {**base, **extra}


def check_words(keys, en, zh):
    missing = keys - zh.keys()
    if missing:
        first = sorted(missing, key=lambda k: (k not in PHONE, k))
        raise ValueError(f"缺少 {len(first)} 条登录简中 " + ", ".join(first[:8]))
    for key in sorted(keys):
        english, chinese = en[key], zh[key]
        if not english.strip() or VERIFY["HAN"].search(english):
            raise ValueError("英文登录词条缺失或混有中文 " + key)
        if VERIFY["arguments"](key, english) != VERIFY["arguments"](key, chinese):
            raise ValueError("占位符不一致 " + key)
        if key in ("LoginEmailResetInSinglePattern", "LoginEmailResetInDoublePattern"):
            if chinese not in ("%1$s", "%1$s %2$s"):
                raise ValueError("倒计时格式不正确 " + key)
            continue
        text = VERIFY["FORMAT"].sub("", chinese)
        text = re.sub(r"sms@telegram\.org|Telegram(?: Premium)?|Google|Fragment|illugram", "", text)
        if not VERIFY["HAN"].search(text) or re.search(r"[A-Za-z網絡點開後暫時經請輸驗證碼響應連線號確權標識續錯誤過還會]", text):
            raise ValueError("缺少简中或混有英文 " + key)
        # 扫码说明使用普通文本，菜单路径在简中写作“设置 → 设备”。
        if key == "MercurygramQrLoginInfo":
            chinese = chinese.replace("设置 → 设备", "设置 > 设备")
        for marker in ("\n", "*", "**", "<", ">"):
            if chinese.count(marker) != english.count(marker):
                raise ValueError("换行、链接或箭头标记不一致 " + key)


def sources():
    *pages, alerts, controller, native, mg = patched_sources(
        *PAGES, JAVA + "ui/Components/AlertsCreator.java", JAVA + "messenger/LocaleController.java",
        MAIN + "res/values/strings.xml", MAIN + "res/values/mg_strings.xml")
    keys = login_keys(pages, alerts)
    en = {node.get("name"): (node.text or "").replace(r"\n", "\n").replace("\\", "")
          for xml in (native, mg) for node in ET.fromstring(xml).findall("string")
          if node.get("name") in keys}
    zh = translations()
    check_words(keys, en, zh)
    return pages, alerts, controller, en, {key: zh[key] for key in keys}


class LoginChineseTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.pages, cls.alerts, cls.controller, cls.en, cls.zh = sources()

    def test_login_pages(self):
        for key in (*PHONE, "SentSmsCode", "TwoStepVerificationTitle", "MercurygramQrLoginInfo",
                    "RegisterText2", "InvalidPhoneNumber", "Days_one", "SMSFeePurchaseTextDays_other"):
            self.assertIn(key, self.zh)
        self.assertIn("getLoginCountryName(countryWithCode.shortname)", self.pages[0])
        self.assertIn("getLoginCountryName(countryCode)", self.pages[0])

    def test_detects_new_strings_and_broken_translations(self):
        keys = login_keys([*self.pages, "getString(R.string.NewLoginHint)"], self.alerts)
        with self.assertRaisesRegex(ValueError, "NewLoginHint"):
            check_words(keys, self.en, self.zh)
        for key, value in (("PhoneNumber", "Phone number"), ("YourNumber", "你的手機號"),
                           ("CallAvailableIn", "%1$d:%2$s 后可请求来电"),
                           ("TermsOfServiceLogin", "注册即表示你同意\n服务条款")):
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, key):
                check_words(set(self.en), self.en, dict(self.zh, **{key: value}))

    def test_language_fallback(self):
        # 编译重放后的真实取词分支，仅替换 Android 环境、资源读取和宿主依赖。
        start = self.controller.index("    private boolean useLoginChinese()")
        end = self.controller.index("    /* */", start)
        methods = self.controller[start:end].replace("@Nullable", "").replace("@StringRes", "")
        with tempfile.TemporaryDirectory() as tmp:
            java = Path(tmp) / "Probe.java"
            java.write_text(PROBE.replace("@METHODS@", methods), encoding="utf-8")
            subprocess.run([jdk_bin() / "javac", "-proc:none", "-encoding", "UTF-8", java],
                           check=True, timeout=25)
            subprocess.run([jdk_bin() / "java", "-ea", "-cp", tmp, "Probe"], check=True, timeout=15)


PROBE = """
import java.util.*;
class Probe {
    static class Context {}
    static class ApplicationLoader { static final Context applicationContext = new Context(); }
    static class BuildVars { static boolean USE_CLOUD_STRINGS = true; }
    static final Set<String> MG_LOCAL_ONLY_KEYS = new HashSet<>();
    static final Probe instance = new Probe();
    static Probe getInstance() { return instance; }
    static class Pack extends HashMap<String, String> {
        String getByResName(String key) { return get(key); }
        String getByResNameOrResId(Context c, String key, int id) {
            return get(key == null && id == 1 ? "YourNumber" : key);
        }
    }
    Locale systemDefaultLocale = Locale.CHINA, currentLocale = Locale.ENGLISH;
    String languageOverride;
    Pack cn = new Pack(), localizationInternal = new Pack(), localizationExternal = new Pack();
    String extensionString(String key, int id) { return null; }
    Pack chinesePack() { return cn; }
    String localLabelKey(int id) { return null; }
    void checkLocalizationInternal() {}
    static String getCountryName(String code) { return code; }
    @METHODS@
    public static void main(String[] args) {
        Probe p = instance;
        p.cn.put("YourNumber", "你的手机号");
        p.cn.put("Days_one", "%1$d 天");
        p.localizationInternal.put("YourNumber", "Your phone number");
        p.localizationInternal.put("Other", "Other");
        assert p.getStringV2(null, 1, null).equals("你的手机号");
        assert p.getStringV2("YourNumber", 0, null).equals("你的手机号");
        assert p.getLocalizedString("Days_one").equals("%1$d 天");
        assert getLoginCountryName("CN").equals("中国");
        assert getLoginCountryName("FT").equals("FT");
        assert p.getStringV2("Other", 0, null).equals("Other");
        p.localizationExternal.put("YourNumber", "Cloud");
        assert p.getStringV2(null, 1, null).equals("Cloud");
        p.localizationExternal.clear();
        p.languageOverride = "en";
        assert p.getStringV2(null, 1, null).equals("Your phone number");
        assert getLoginCountryName("CN").equals("CN");
        p.languageOverride = null;
        p.systemDefaultLocale = Locale.US;
        assert p.getStringV2(null, 1, null).equals("Your phone number");
        p.systemDefaultLocale = Locale.CHINA;
        p.currentLocale = Locale.FRENCH;
        assert !p.useLoginChinese();
    }
}
"""


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--apk":
        _, _, _, english, chinese = sources()
        try:
            VERIFY["binaries"]({"zh": chinese, "en": english}, None, Path(sys.argv[2]))
        except ValueError as error:
            raise SystemExit(str(error)) from None
        print(f"登录资源通过，共 {len(chinese)} 对中英文和资源 ID")
    else:
        unittest.main()
