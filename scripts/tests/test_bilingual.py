# SPDX-License-Identifier: GPL-2.0-or-later
"""双语回归，不需要启动客户端或连接设备。"""
from io import StringIO
from pathlib import Path
import re
import runpy
import struct
import subprocess
import tempfile
import unittest
import zipfile

from mercury_sources import jdk_bin

ROOT = Path(__file__).resolve().parents[2]
verify = runpy.run_path(str(ROOT / "scripts/verify-bilingual.py"))
compare = verify["compare"]
read_xml = verify["read_xml"]
key_hash = verify["key_hash"]


def table(key, value):
    data = value.encode()
    size = (bytes([len(data)]) if len(data) < 254 else b"\xfe" + len(data).to_bytes(3, "little"))
    return struct.pack("<II", 1, key_hash(key)) + size + data + bytes(-(len(data) + len(size)) % 4)


class BilingualTest(unittest.TestCase):
    def test_patch_has_complete_index_and_login_pairs(self):
        source = (ROOT / "hosts/mercurygram/bilingual.patch").read_text()
        english, chinese = [source.split(f"+++ b/TMessagesProj/src/main/res/{folder}/mg_strings.xml\n")[1]
                            .split("\ndiff --git", 1)[0] for folder in ("values", "values-zh")]
        # 中文补丁整页重排，包括原来已有、在上下文中保留的词条。
        def strings(section):
            rows = re.findall(r"^[+ ]\s*(<string .*?</string>)$", section, re.M)
            return read_xml(StringIO("<resources>" + "".join(rows) + "</resources>"))
        zh = strings(chinese)
        self.assertGreaterEqual(len(zh), 326)
        index = re.findall(r'^\+\s*add\(R\.string\.(\w+), "(\w+)"\);', source, re.M)
        self.assertCountEqual(index, [(name, name) for name in zh])
        en = strings(english)
        self.assertEqual(21, sum(key.startswith("IllgramSignIn") for key in en))
        compare(en, {k: zh[k] for k in en})
        self.assertIn("注册", zh["IllgramSignInSignup"])
        self.assertIn("extensionString(key, stringRes)", source)

    def test_missing_translation_and_wrong_language(self):
        for en, zh in [({"X": "Settings"}, {}), ({"X": "设置"}, {"X": "设置"}),
                       ({"X": "Settings"}, {"X": "Settings"}), ({"X": "OK"}, {"X": ""}),
                       ({"X": "Settings"}, {"X": "打开 Settings"})]:
            with self.subTest(zh=zh), self.assertRaises(ValueError):
                compare(en, zh)

    def test_placeholders(self):
        en = {"X": "%1$s: %2$d%%"}
        compare(en, {"X": "已完成 %2$d%%，来自 %1$s"})
        for text in ("进度 %1$s %2$s%%", "进度 %2$s %1$d%%", "进度 %2$d%%", "进度 %1$s %2$d%",
                     "进度 %1$s %2$d", "进度 %1$s %2$d%% %1$s", "进度 %1$s %0$d%%"):
            with self.subTest(text=text), self.assertRaises(ValueError):
                compare(en, {"X": text})

    def test_plural_fallback_and_form_coverage(self):
        en = {"Count_one": "%d message", "Count_other": "%d messages"}
        zh = dict.fromkeys(en, "%d 条消息")
        compare(en, zh)
        with self.assertRaises(ValueError):
            compare(en, {"Count_other": "%d 条消息"})
        with self.assertRaisesRegex(ValueError, "复数回退"):
            compare({"Count_one": "%d message"}, {"Count_one": "%d 条消息"})

    def test_duplicates_escapes_and_unsupported_xml(self):
        node = r'''<string name="X">Don\'t\n\"stop\" &amp; &lt;</string>'''
        self.assertEqual(read_xml(StringIO("<resources>" + node + "</resources>")),
                         {"X": "Don't\n\"stop\" & <"})
        for broken in (node + node, node.replace("\\n", "\\t"),
                       '<plurals name="X"><item quantity="other">items</item></plurals>'):
            with self.subTest(xml=broken), self.assertRaises(ValueError):
                read_xml(StringIO("<resources>" + broken + "</resources>"))
        with self.assertRaises(ValueError):
            compare({"X": "Name\n**%s**"}, {"X": "姓名 %s"})

    def test_java_calls(self):
        check = verify["java_words"]
        self.assertEqual(1, check("Menu.java", 'view.setText(UiText.pick("返回", "Back"));'))
        for line in ('view.setText("返回");', 'view.setContentDescription("Back");',
                     'UiText.pick("失败", "失败");', 'UiText.pick("收到 %d 条", "Received %s");',
                     'UiText.suffix(n, " 条", " message", " 消息");'):
            with self.subTest(line=line), self.assertRaises(ValueError):
                check("Menu.java", line)

    def test_generated_and_apk_must_both_match(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            apk = folder / "test.apk"
            values = {"en": {"X": "Hello"}, "zh": {"X": "中文" * 50}}
            with zipfile.ZipFile(apk, "w") as archive:
                for tag, words in values.items():
                    file = folder / f"localization_{tag}.bin"
                    file.write_bytes(table("X", words["X"]))
                    archive.writestr("assets/" + file.name, table("X", "Hello"))
            verify["binaries"](values, folder, None)
            with self.assertRaisesRegex(ValueError, "zh/X"):
                verify["binaries"](values, folder, apk)
            file.write_bytes(table("Y", values["zh"]["X"]))
            with self.assertRaisesRegex(ValueError, "zh/X"):
                verify["binaries"](values, folder, None)

    def test_wrong_id_binding(self):
        blob = struct.pack("<III", 1, 42, key_hash("X"))
        verify["check_bindings"](blob, {"X": 42}, ["X"])
        with self.assertRaises(ValueError):
            verify["check_bindings"](blob, {"Y": 42}, ["Y"])

    def test_ui_language_is_system_language(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            sources = [ROOT / "android/src/org/fluxgram/ui/UiText.java"]
            patch = (ROOT / "hosts/mercurygram/bilingual.patch").read_text()
            # 编译实际补丁的语言分发和完整 ID 索引。只替换宿主与 Android 依赖。
            controller, index = patch.split("/LocaleController.java\n@@", 1)[1].split("\ndiff --git ", 1)
            index = "\n".join(line[1:] for line in index.splitlines() if line.startswith("+")
                              and not line.startswith("+++"))
            names = re.findall(r"add\(R\.string\.(\w+),", index)
            fields = "\n".join(f"static int {name} = {i};" for i, name in enumerate(names, 1))
            body = controller.split("+    private volatile Localization illgramChinese;", 1)[1].split("\n@@", 1)[0]
            method = "private volatile Localization illgramChinese;\n" + "\n".join(
                line[1:] for line in body.splitlines() if line.startswith("+"))
            probe = DISPATCH.replace("@FIELDS@", fields).replace("@METHOD@", method)
            for name, code in dict(STUBS, **{"IllgramStrings.java": index, "Dispatch.java": probe}).items():
                path = root / name
                path.write_text(code)
                sources.append(path)
            subprocess.run([jdk_bin() / "javac", "-encoding", "UTF-8", "-proc:none",
                            "-d", root, *sources], check=True, timeout=25)
            subprocess.run([jdk_bin() / "java", "-ea", "-cp", root, "Probe"], check=True, timeout=15)
            subprocess.run([jdk_bin() / "java", "-ea", "-cp", root, "org.telegram.messenger.Dispatch"],
                           check=True, timeout=15)


DISPATCH = """
package org.telegram.messenger;
import android.content.res.Resources;
import java.util.Locale;
class R { static class string { @FIELDS@ } }
class ApplicationLoader { static Object applicationContext; }
class LocalizationUtils {
  static String getLocalizationAsset(Locale l) { return l.getLanguage(); }
}
class Localization {
  String tag;
  Localization(String tag) { this.tag = tag; }
  String getByResName(String name) { return tag + "/" + name; }
  static class Builder {
    String tag;
    Builder addResLocalization(Object c, String name) { tag = name; return this; }
    Localization build() { return new Localization(tag); }
  }
}
class Dispatch {
  Localization localizationInternalDefault;
  void checkLocalizationInternal() { localizationInternalDefault = new Localization("en"); }
  String getStringV2(String key, int id, String fallback) { return "native/" + key; }
  @METHOD@
  public static void main(String[] args) {
    Dispatch d = new Dispatch();
    Resources.getSystem().locale = Locale.TAIWAN;
    assert d.extensionString(null, R.string.IllgramSignInOk).equals("zh/IllgramSignInOk");
    assert d.extensionString("HiddenAccounts", 0).equals("zh/HiddenAccounts");
    assert d.extensionString("Cancel", 0) == null;
    Resources.getSystem().locale = Locale.US;
    assert d.extensionString(null, R.string.HiddenAccounts).equals("en/HiddenAccounts");
    Resources.getSystem().locale = Locale.ITALIAN;
    assert d.extensionString("HiddenAccounts", 0) == null;
    assert d.extensionString(null, R.string.IllgramUiCancel).equals("native/Cancel");
  }
}
"""


STUBS = {
    "SparseArray.java": """
package android.util;
public class SparseArray<T> extends java.util.HashMap<Integer, T> {}""",
    "Resources.java": """
package android.content.res;
public class Resources {
    static final Resources SYSTEM = new Resources();
    public static Resources getSystem() { return SYSTEM; }
    public Resources getConfiguration() { return this; }
    public java.util.Locale locale;
}""",
    "TextUtils.java": """
package android.text;
public class TextUtils {
    public static String join(String sep, String[] parts) { return String.join(sep, parts); }
}""",
    "Probe.java": r"""
import java.util.Locale;
import android.content.res.Resources;
import org.fluxgram.ui.UiText;
class Probe {
  public static void main(String[] args) {
    Locale.setDefault(Locale.US);
    Resources.getSystem().locale = Locale.TAIWAN;
    assert UiText.pick("返回", "Back").equals("返回");
    assert UiText.pushEvents("30/12 01:02:03 push\nwake-up").equals("30/12 01:02:03 收到推送\n唤醒应用");
    assert UiText.pushEvent("endpoint: example.org").equals("推送地址：example.org");
    Locale.setDefault(Locale.CHINA);
    Resources.getSystem().locale = Locale.UK;
    assert UiText.pick("返回", "Back").equals("Back");
    assert UiText.suffix(1, "条", "message", "messages").equals("message");
    assert UiText.suffix(0, "条", "message", "messages").equals("messages");
    assert UiText.review(2, 1, true, "原文").equals("2 unread · 1 mention · Muted");
    assert UiText.exampleLabel("打开设置").equals("Open Settings");
    assert UiText.exampleSource("Open Settings", new String[]{"打开设置"}).equals("打开设置");
    assert UiText.exampleSource("Unknown", new String[]{"打开设置"}).equals("Unknown");
  }
}"""
}
