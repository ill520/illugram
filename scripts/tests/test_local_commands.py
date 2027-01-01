# SPDX-License-Identifier: GPL-2.0-or-later
"""本地分类请求与回包的合成测试，不启动服务或访问模型。"""
from importlib.util import module_from_spec, spec_from_file_location
import json
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

scripts = Path(__file__).resolve().parents[1]
spec = spec_from_file_location("local_commands", scripts / "local_commands.py")
commands = module_from_spec(spec)
with patch.object(sys, "path", [str(scripts), *sys.path]):
    spec.loader.exec_module(commands)

MODEL = "illgram-local-qwen3-0.6b"
LABELS = {
    "聊天列表": "CHAT_LIST", "搜索": "SEARCH", "设置": "SETTINGS", "联系人": "CONTACTS",
    "新建群组": "GROUP", "新建频道介绍": "CHANNEL", "账号选择": "ACCOUNT",
    "聊天外观": "APPEARANCE", "隐私": "PRIVACY", "通知和声音": "NOTIFICATIONS",
    "数据与存储": "STORAGE", "聊天文件夹": "FOLDERS", "节能模式": "POWER",
    "语言": "LANGUAGE", "归档设置": "ARCHIVE", "自动夜间模式": "NIGHT", "其他": "NONE",
}


def reply(content="设置"):
    return {"model": MODEL, "choices": [{"index": 0, "finish_reason": "stop",
                                         "message": {"role": "assistant", "content": content}}]}


def encode(obj):
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")


class LocalCommandsTest(unittest.TestCase):
    def test_exact_labels(self):
        for title, code in LABELS.items():
            with self.subTest(title=title):
                self.assertEqual(commands.decode(encode(reply(title))), code)

    def test_reject_ambiguous_or_nonliteral_labels(self):
        for content in ("", " 设置", "设置\n", "设置　", "设置\u200b", "设置。", "设置和搜索",
                        "设置\n搜索", "SETTINGS", "NONE", "打开设置", None, False, 0, ["设置"], {}):
            with self.subTest(content=content), self.assertRaises(ValueError):
                commands.decode(encode(reply(content)))

    def test_reject_incomplete_or_multiple_choices(self):
        choice = reply()["choices"][0]
        for choices in (None, {}, [], [None], [choice, choice]):
            with self.subTest(choices=choices), self.assertRaises(ValueError):
                commands.decode(encode({"model": MODEL, "choices": choices}))

    def test_reject_missing_fields_or_invalid_values(self):
        for depth, key, values in (
            (0, "model", ("illgram-isolated", MODEL + " ", None)),
            (0, "choices", ()), (1, "index", (1, False, 0.0, "0", None)),
            (1, "finish_reason", ("length", "tool_calls", None)),
            (1, "message", (None, [], "设置")), (2, "role", ("user", "tool", None)),
            (2, "content", ()),
        ):
            obj = reply()
            choice = obj["choices"][0]
            target = (obj, choice, choice["message"])[depth]
            del target[key]
            with self.subTest(missing=key), self.assertRaises(ValueError):
                commands.decode(encode(obj))
            for value in values:
                target[key] = value
                with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                    commands.decode(encode(obj))

    def test_reject_tool_actions_even_with_valid_text(self):
        for key, value in (("tool_calls", [{"type": "function", "function": {"name": "test"}}]),
                           ("function_call", {"name": "test", "arguments": "{}"})):
            obj = reply()
            obj["choices"][0]["message"][key] = value
            with self.subTest(key=key), self.assertRaises(ValueError):
                commands.decode(encode(obj))

    def test_reject_duplicate_keys_and_broken_documents(self):
        data = encode(reply())
        for field in (b'"model":' + encode(MODEL), b'"index":0', b'"role":"assistant"'):
            with self.subTest(field=field), self.assertRaises(ValueError):
                commands.decode(data.replace(field, field + b"," + field, 1))
        for invalid in (b"", b"null", b"[]", data[:-1], data + b"{}", data + b"\xff",
                        data.replace(b'"index":', br'"ind\u0065x":0,"index":')):
            with self.subTest(data=invalid), self.assertRaises(ValueError):
                commands.decode(invalid)

    def test_only_final_user_input_varies(self):
        fixed = None
        for sample in ("打开设置", "打开搜索和设置", "帮我找一下语言设置", "甲", "乙" * 64):
            with self.subTest(sample=sample):
                body = commands.payload(sample)
                self.assertEqual(body["model"], MODEL)
                self.assertIs(body["stream"], False)
                self.assertFalse({"tools", "functions", "user", "metadata"} & body.keys())
                messages = body["messages"]
                self.assertEqual([m["role"] for m in messages],
                                 ["system"] + ["user", "assistant"] * 6 + ["user"])
                self.assertEqual(messages[-1], {"role": "user", "content": sample})
                for demo in messages[2:-1:2]:
                    self.assertIn(demo["content"], LABELS)
                prefix = json.loads(encode({**body, "messages": messages[:-1]}))
                if fixed is None:
                    fixed = prefix
                self.assertEqual(prefix, fixed)

    def test_reject_invalid_sample_without_trimming_or_truncation(self):
        for sample in ("", " ", " 打开设置", "打开设置\n", "打开设置　", "甲" * 65, None, 1, []):
            with self.subTest(sample=sample), self.assertRaises(ValueError):
                commands.payload(sample)


if __name__ == "__main__":
    unittest.main()
