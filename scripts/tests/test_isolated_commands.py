# SPDX-License-Identifier: GPL-2.0-or-later
"""隔离指令协议的内存测试，不启动服务、不生成证书。"""
from email.message import Message
from importlib.util import module_from_spec, spec_from_file_location
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch

spec = spec_from_file_location("isolated_commands", Path(__file__).parents[1] / "isolated_commands.py")
commands = module_from_spec(spec)
spec.loader.exec_module(commands)

# 独立记录 Android CommandRoute.instructions() 的文案和枚举顺序。
PROMPT = """只判断用户希望打开的客户端页面。只返回一个对应的英文代号，不要解释或附加标点。不执行操作。多项要求、无法确定、发送、删除、修改设置、直接切换账号等一律返回 NONE。仅可打开页面，账号由用户自行选择。可用页面如下。
CHAT_LIST=聊天列表
SEARCH=搜索
SETTINGS=设置
CONTACTS=联系人
GROUP=新建群组
CHANNEL=新建频道介绍
ACCOUNT=账号选择
APPEARANCE=聊天外观
PRIVACY=隐私
NOTIFICATIONS=通知和声音
STORAGE=数据与存储
FOLDERS=聊天文件夹
POWER=节能模式
LANGUAGE=语言
ARCHIVE=归档设置
NIGHT=自动夜间模式"""
ROUTES = dict(line.split("=") for line in PROMPT.splitlines()[1:])
# IsolatedEndpoint.examples() 还允许以下固定短语，不能扩展为任意文本。
SAMPLES = {"打开" + title: code for code, title in ROUTES.items()}
SAMPLES.update({"新建群组": "GROUP", "新建频道": "CHANNEL", "选择账号": "ACCOUNT",
                "请打开设置页": "SETTINGS", "帮我找一下语言设置": "LANGUAGE",
                "回到聊天列表": "CHAT_LIST", "打开搜索和设置": "NONE"})
LOCAL_MODEL = "illgram-local-qwen3-0.6b"


def request(text="打开设置", model="illgram-isolated"):
    return {"model": model, "stream": False, "store": False,
            "max_completion_tokens": 128, "messages": [
                {"role": "system", "content": PROMPT}, {"role": "user", "content": text}]}


def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":")).encode("utf-8")


class IsolatedCommandsTest(unittest.TestCase):
    def test_android_contract(self):
        self.assertEqual((commands.HOST, commands.PORT, commands.PATH),
                         ("127.0.0.1", 49173, "/v1/chat/completions"))
        self.assertEqual(commands.LEAF, "illgram-test-public.der")
        self.assertEqual(commands.SYSTEM, PROMPT)
        self.assertEqual(commands.PAGES, ROUTES)
        self.assertEqual(commands.EXAMPLES, SAMPLES)
        self.assertEqual(commands.MODEL, "illgram-isolated")
        self.assertEqual(commands.LOCAL_MODEL, LOCAL_MODEL)

    def test_model_selection_is_explicit_and_exact(self):
        for sample in SAMPLES:
            with self.subTest(sample=sample):
                body = encode(request(sample, LOCAL_MODEL))
                self.assertEqual(encode(commands.request_for(sample, model=LOCAL_MODEL)), body)
                self.assertEqual(commands.check(body, model=LOCAL_MODEL), sample)
                with self.assertRaises(ValueError):
                    commands.check(body)
                with self.assertRaises(ValueError):
                    commands.check(encode(request(sample)), model=LOCAL_MODEL)
        for model in ("", LOCAL_MODEL + " ", LOCAL_MODEL.upper(), "other", None, []):
            with self.subTest(model=model):
                with self.assertRaises(ValueError):
                    commands.request_for("打开设置", model=model)
                with self.assertRaises(ValueError):
                    commands.check(encode(request(model=model)), model=model)

    def test_each_sample_has_exact_request_and_one_fixed_reply(self):
        for sample, expected in SAMPLES.items():
            with self.subTest(sample=sample):
                body = encode(request(sample))
                self.assertEqual(encode(commands.request_for(sample)), body)
                accepted = commands.check(body)
                self.assertEqual(accepted, sample)
                reply = commands.response(commands.EXAMPLES[accepted])
                self.assertIsInstance(reply, bytes)
                self.assertEqual(json.loads(reply.decode("ascii")), {"choices": [
                    {"index": 0, "finish_reason": "stop",
                     "message": {"role": "assistant", "content": expected}}]})

    def test_multiple_intents_do_not_select_either_page(self):
        sample = commands.check(encode(request("打开搜索和设置")))
        self.assertEqual(commands.EXAMPLES[sample], "NONE")
        self.assertNotIn("NONE", commands.PAGES)

    def test_other_reply_codes_are_rejected(self):
        for code in ("", "none", "SEARCH ", "SETTINGS\nSEARCH", "打开搜索", "SEND", None):
            with self.subTest(code=code), self.assertRaises(ValueError):
                commands.response(code)

    def test_duplicate_keys_at_each_depth_even_when_values_match(self):
        body = encode(request())
        for field in (b'"stream":false', b'"role":"system"', b'"role":"user"'):
            duplicated = body.replace(field, field + b"," + field, 1)
            with self.subTest(field=field), self.assertRaises(ValueError):
                commands.check(duplicated)
        with self.assertRaises(ValueError):
            commands.check(body.replace(b'"store":', br'"st\u006fre":false,"store":'))

    def test_missing_and_unknown_fields_at_each_depth(self):
        for index in (None, 0, 1):
            obj = request()
            target = obj if index is None else obj["messages"][index]
            for key in list(target):
                saved = target.pop(key)
                with self.subTest(index=index, missing=key), self.assertRaises(ValueError):
                    commands.check(encode(obj))
                target[key] = saved
            target["extra"] = None
            with self.subTest(index=index, extra=True), self.assertRaises(ValueError):
                commands.check(encode(obj))

    def test_flags_and_token_count_require_exact_types(self):
        for key in ("stream", "store"):
            for value in (0, 0.0, "false", None, True):
                with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                    commands.check(encode({**request(), key: value}))
        for value in (128.0, "128", True, 127, 129):
            with self.subTest(value=value), self.assertRaises(ValueError):
                commands.check(encode({**request(), "max_completion_tokens": value}))

    def test_only_original_roles_prompt_model_and_samples(self):
        system, user = request()["messages"]
        for messages in (None, {}, [], [system], [user, system], [system, user, user],
                         [system, None], [dict(system, content=PROMPT + " "), user],
                         [dict(system, role="user"), user], [system, dict(user, role="assistant")]):
            with self.subTest(messages=messages), self.assertRaises(ValueError):
                commands.check(encode({**request(), "messages": messages}))
        for text in ("打开设置 ", "打开设置\n", "打开设置和搜索", "设置", "SETTINGS", None, [], {}):
            with self.subTest(text=text), self.assertRaises(ValueError):
                commands.check(encode(request(text)))
        with self.assertRaises(ValueError):
            commands.check(encode({**request(), "model": "other"}))

    def test_strict_utf8_and_single_json_document(self):
        body = encode(request())
        for invalid in (b"", b"null", b"[]", body[:-1], body + b"{}",
                        body.replace(b'"model"', b'"mo\xffdel"', 1), body.decode().encode("utf-16")):
            with self.subTest(length=len(invalid)), self.assertRaises(ValueError):
                commands.check(invalid)

    def test_limit_counts_utf8_bytes_including_whitespace(self):
        body = encode(request()).ljust(8192)
        self.assertEqual(commands.check(body), "打开设置")
        with self.assertRaises(ValueError):
            commands.check(body + b" ")


class IsolatedServiceTest(unittest.TestCase):
    def handler(self, body, classify=None):
        handler = object.__new__(commands.Handler)
        with patch.object(commands, "tls_context"), patch.object(commands.HTTPServer, "__init__", return_value=None):
            handler.server = commands.Server(Path("unused"), classify=classify)
        handler.path = commands.PATH
        handler.headers = Message()
        handler.headers["Host"] = f"{commands.HOST}:{commands.PORT}"
        handler.headers["Content-Length"] = str(len(body))
        handler.headers["Authorization"] = "Bearer " + "0" * 36
        handler.headers["Content-Type"] = "application/json; charset=utf-8"
        handler.rfile = Mock()
        handler.rfile.read.return_value = body
        handler.reply = Mock()
        handler.close_connection = False
        return handler

    def assert_counts(self, handler, accepted, rejected, requests, refusals):
        server = handler.server
        self.assertEqual((server.accepted, server.rejected, server.local_requests, server.local_refusals),
                         (accepted, rejected, requests, refusals))

    def test_rule_mode_never_uses_injected_model(self):
        classify = Mock(return_value="SEARCH")
        handler = self.handler(encode(request()), classify)
        handler.do_POST()
        handler.reply.assert_called_once_with(200, commands.response("SETTINGS"))
        classify.assert_not_called()
        self.assert_counts(handler, 1, 0, 0, 0)

    def test_model_receives_only_one_fixed_sample_without_headers_or_prompt(self):
        for sample, expected in SAMPLES.items():
            with self.subTest(sample=sample):
                classify = Mock(return_value=expected)
                handler = self.handler(encode(request(sample, LOCAL_MODEL)), classify)
                handler.do_POST()
                classify.assert_called_once_with(sample)
                handler.reply.assert_called_once_with(200, commands.response(expected, local=True))
                self.assertEqual(json.loads(handler.reply.call_args.args[1])["model"], LOCAL_MODEL)
                self.assert_counts(handler, 1, 0, 1, int(expected == "NONE"))

    def test_wrong_ambiguous_or_invalid_prediction_never_falls_back_to_rules(self):
        for sample, codes in (("打开搜索和设置", ("SEARCH", "SETTINGS")),
                              ("打开设置", ("NONE", "SEARCH", "SETTINGS ", "SETTINGS\nSEARCH",
                                            "settings", "SEND", "", None, [], {}))):
            for code in codes:
                with self.subTest(sample=sample, code=code):
                    classify = Mock(return_value=code)
                    handler = self.handler(encode(request(sample, LOCAL_MODEL)), classify)
                    handler.do_POST()
                    classify.assert_called_once_with(sample)
                    handler.reply.assert_called_once_with(200, commands.response("NONE", local=True))
                    self.assert_counts(handler, 1, 0, 1, 1)

    def test_invalid_local_body_never_reaches_classifier(self):
        obj = request(model=LOCAL_MODEL)
        body = encode(obj)
        malformed = (encode(request("非示例", LOCAL_MODEL)), encode(request(model=LOCAL_MODEL + " ")),
                     encode({**obj, "extra": True}), encode({**obj, "stream": 0}),
                     encode({**obj, "store": 0}), encode({**obj, "max_completion_tokens": 128.0}),
                     body.replace(b'"system"', b'"user"'), body.replace(b"CHAT_LIST", b"CHAT_LIST "),
                     body.replace(b'"model":', b'"model":"illgram-isolated","model":'),
                     body.replace(b'"role":"user"', b'"role":"user","role":"user"'),
                     body[:-1], body + b"{}", body.ljust(8193))
        for index, invalid in enumerate(malformed):
            with self.subTest(index=index):
                classify = Mock(return_value="SETTINGS")
                handler = self.handler(invalid, classify)
                handler.do_POST()
                handler.reply.assert_called_once_with(400)
                classify.assert_not_called()
                self.assert_counts(handler, 0, 1, 0, 0)

    def test_invalid_headers_are_rejected_before_reading_local_body(self):
        for name in ("Authorization", "Content-Length", "Host", "Content-Type", "Transfer-Encoding",
                     "Cookie", "Proxy-Authorization", "Content-Encoding", "Expect"):
            with self.subTest(name=name):
                classify = Mock()
                handler = self.handler(encode(request(model=LOCAL_MODEL)), classify)
                handler.headers[name] = "unexpected"
                handler.do_POST()
                handler.rfile.read.assert_not_called()
                handler.reply.assert_called_once_with(400)
                classify.assert_not_called()
                self.assert_counts(handler, 0, 1, 0, 0)

    def test_missing_classifier_does_not_fall_back_to_rules(self):
        handler = self.handler(encode(request(model=LOCAL_MODEL)))
        handler.do_POST()
        handler.reply.assert_called_once_with(503)
        self.assert_counts(handler, 0, 1, 0, 0)

    def test_classifier_failures_never_expose_exception_or_retry(self):
        for error in (TimeoutError, OSError, ValueError, RuntimeError):
            with self.subTest(error=error):
                classify = Mock(side_effect=error("内部错误详情"))
                handler = self.handler(encode(request(model=LOCAL_MODEL)), classify)
                handler.do_POST()
                classify.assert_called_once_with("打开设置")
                handler.reply.assert_called_once_with(504 if error == TimeoutError else 502)
                self.assert_counts(handler, 0, 1, 1, 0)

    def test_late_success_is_discarded_at_deadline(self):
        for duration in (9.999, 10, 11):
            with self.subTest(duration=duration):
                classify = Mock(return_value="SETTINGS")
                handler = self.handler(encode(request(model=LOCAL_MODEL)), classify)
                with patch.object(commands.time, "monotonic", side_effect=[0, duration]):
                    handler.do_POST()
                classify.assert_called_once_with("打开设置")
                if duration < 10:
                    handler.reply.assert_called_once_with(200, commands.response("SETTINGS", local=True))
                    self.assert_counts(handler, 1, 0, 1, 0)
                else:
                    handler.reply.assert_called_once_with(504)
                    self.assert_counts(handler, 0, 1, 1, 0)

    def test_local_reply_disconnect_counts_only_one_rejection(self):
        for result in ("SETTINGS", "NONE", TimeoutError()):
            with self.subTest(result=result):
                classify = Mock(side_effect=[result])
                handler = self.handler(encode(request(model=LOCAL_MODEL)), classify)
                handler.reply.side_effect = BrokenPipeError()
                handler.do_POST()
                classify.assert_called_once_with("打开设置")
                handler.reply.assert_called_once()
                self.assertTrue(handler.close_connection)
                self.assert_counts(handler, 0, 1, 1, int(result == "NONE"))

    def test_disconnected_read_rejected_once_without_writing(self):
        handler = self.handler(encode(request()))
        handler.rfile.read.side_effect = OSError()
        handler.reply.side_effect = BrokenPipeError()
        handler.do_POST()
        handler.reply.assert_not_called()
        self.assertTrue(handler.close_connection)
        self.assertEqual((handler.server.accepted, handler.server.rejected), (0, 1))

    def test_failed_error_reply_rejected_once(self):
        handler = self.handler(b"{}")
        handler.reply.side_effect = BrokenPipeError()
        handler.do_POST()
        handler.reply.assert_called_once_with(400)
        self.assertTrue(handler.close_connection)
        self.assertEqual((handler.server.accepted, handler.server.rejected), (0, 1))

    def test_fixed_sample_and_invalid_body_keep_their_status(self):
        valid = self.handler(encode(request()))
        valid.do_POST()
        valid.reply.assert_called_once_with(200, commands.response("SETTINGS"))
        self.assertEqual((valid.server.accepted, valid.server.rejected), (1, 0))
        invalid = self.handler(encode(request("非样例")))
        invalid.do_POST()
        invalid.reply.assert_called_once_with(400)
        self.assertEqual((invalid.server.accepted, invalid.server.rejected), (0, 1))

    def test_public_paths_reject_links_before_decoding(self):
        with TemporaryDirectory() as tmp, patch.object(commands.ssl, "SSLContext") as context, \
                patch.object(commands.ssl, "PEM_cert_to_DER_cert", return_value=b"sample") as decode:
            root = Path(tmp)
            (root / ".env").touch(mode=0o600)
            assets = root / "assets"
            assets.mkdir()
            pem = root / "test-public.pem"
            der = assets / commands.LEAF
            pem.write_text("sample", encoding="ascii")
            der.write_bytes(b"sample")
            self.assertIs(commands.tls_context(root), context.return_value)
            context.reset_mock()
            decode.reset_mock()
            for path in (pem, der, assets):
                with self.subTest(path=path.name):
                    saved = path.rename(path.with_suffix(".saved"))
                    path.symlink_to(saved)
                    try:
                        with self.assertRaisesRegex(ValueError, "符号链接"):
                            commands.tls_context(root)
                    finally:
                        path.unlink()
                        saved.rename(path)
            context.assert_not_called()
            decode.assert_not_called()


if __name__ == "__main__":
    unittest.main()
