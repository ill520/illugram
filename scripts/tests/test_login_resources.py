# SPDX-License-Identifier: GPL-2.0-or-later
import importlib.util
from pathlib import Path
import struct
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("login", Path(__file__).parents[1] / "verify-login.py")
login = importlib.util.module_from_spec(spec)
spec.loader.exec_module(login)


def table(*items):
    output = bytearray(struct.pack("<I", len(items)))
    for key, text in items:
        value = text.encode()
        output += struct.pack("<I", key)
        output += bytes([len(value)]) if len(value) < 254 else b"\xfe" + len(value).to_bytes(3, "little")
        output += value
        output += bytes(-len(output) % 4)
    return bytes(output)


class LoginResourceTest(unittest.TestCase):
    def test_archived_login_labels_match_the_host_and_reject_ambiguous_sources(self):
        words = login.expected_words(None)
        self.assertEqual(len(words), 21)
        self.assertIn("注册", words["IllgramSignInSignup"])
        with tempfile.TemporaryDirectory() as folder:
            host = Path(folder)
            xml = host / "TMessagesProj/src/main/res/values-zh/mg_strings.xml"
            xml.parent.mkdir(parents=True)
            data = login.ET.Element("resources")
            for key, value in words.items():
                login.ET.SubElement(data, "string", name=key).text = value
            login.ET.ElementTree(data).write(xml, encoding="utf-8")
            self.assertEqual(login.expected_words(host), words)
            data.append(data[0])
            login.ET.ElementTree(data).write(xml, encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "重复"):
                login.expected_words(host)
        with patch.object(Path, "read_text", return_value="+++ b/unrelated.xml\n"):
            with self.assertRaisesRegex(ValueError, "来源"):
                login.expected_words(None)

    def test_all_chinese_login_labels_are_simplified_chinese(self):
        keys = ("Waiting Stop Offline AppId Restricted Signup Update Restart Permission Changed Failed "
                "Unsupported Network Proxy Connecting StopTitle StopMessage Continue Cancel Rate Ok").split()
        words = {"IllgramSignIn" + name: "合成提示" for name in keys}
        login.check_sign_in_words(words)
        with self.assertRaisesRegex(ValueError, "缺少中文"):
            login.check_sign_in_words(dict(words, IllgramSignInNetwork="Offline"))
        for mixed in ("正在等待網絡", "正在等待 Network"):
            with self.assertRaisesRegex(ValueError, "混有"):
                login.check_sign_in_words(dict(words, IllgramSignInNetwork=mixed))
        login.check_sign_in_words(dict(words, IllgramSignInWaiting="正在等待 Telegram 响应…"))
        del words["IllgramSignInContinue"]
        with self.assertRaisesRegex(ValueError, "缺少必要条目"):
            login.check_sign_in_words(words)

    def test_apk_changed_during_resource_check(self):
        with tempfile.TemporaryDirectory() as temp:
            apk = Path(temp) / "test.apk"
            apk.write_bytes(b"old")
            def replace(path, host):
                path.write_bytes(b"new")
                return {}
            with patch.object(login, "check_resources", replace), self.assertRaisesRegex(ValueError, "发生变化"):
                login.verify(apk, Path(temp))

    def test_short_and_extended_utf8(self):
        source = {3: "请确认号码", 4: "a" * 253, 5: "z" * 254, 6: "验证码" * 100}
        self.assertEqual(login.localized(table(*source.items())), source)

    def test_duplicate_key_is_rejected(self):
        with self.assertRaises(ValueError):
            login.localized(table((8, "visible"), (8, "hidden")))

    def test_damaged_data_is_rejected(self):
        raw = table((123, "abcde"))
        for invalid in (raw[:-1], raw + b"\0", raw[:-1] + b"x", raw[:8] + b"\xff",
                        raw[:8] + b"\xfe\x01", raw[:8] + b"\xfe\x00\x00\x00"):
            with self.subTest(size=len(invalid)), self.assertRaises((ValueError, struct.error)):
                login.localized(invalid)
