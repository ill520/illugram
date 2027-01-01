#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""仅供 illgram 测试包使用。只接受固定示例，默认查表，支持单独启动的本地分类器。"""
import argparse
from http.server import BaseHTTPRequestHandler, HTTPServer
import json
import os
from pathlib import Path
import re
import ssl
import subprocess
import sys
import time
from typing import Callable

HOST, PORT = "127.0.0.1", 49173
PATH = "/v1/chat/completions"
LEAF = "illgram-test-public.der"
MODEL = "illgram-isolated"
LOCAL_MODEL = "illgram-local-qwen3-0.6b"
PAGES = {
    "CHAT_LIST": "聊天列表", "SEARCH": "搜索", "SETTINGS": "设置", "CONTACTS": "联系人",
    "GROUP": "新建群组", "CHANNEL": "新建频道介绍", "ACCOUNT": "账号选择",
    "APPEARANCE": "聊天外观", "PRIVACY": "隐私", "NOTIFICATIONS": "通知和声音",
    "STORAGE": "数据与存储", "FOLDERS": "聊天文件夹", "POWER": "节能模式",
    "LANGUAGE": "语言", "ARCHIVE": "归档设置", "NIGHT": "自动夜间模式",
}
SYSTEM = ("只判断用户希望打开的客户端页面。只返回一个对应的英文代号，不要解释或附加标点。"
          "不执行操作。多项要求、无法确定、发送、删除、修改设置、直接切换账号等一律返回 NONE。"
          "仅可打开页面，账号由用户自行选择。可用页面如下。"
          + "".join(f"\n{key}={title}" for key, title in PAGES.items()))
EXAMPLES = {"打开" + label: key for key, label in PAGES.items()}
EXAMPLES.update({"新建群组": "GROUP", "新建频道": "CHANNEL", "选择账号": "ACCOUNT",
                 "请打开设置页": "SETTINGS", "帮我找一下语言设置": "LANGUAGE",
                 "回到聊天列表": "CHAT_LIST", "打开搜索和设置": "NONE"})


def prepare(directory):
    """在全新、私有的本机构建目录生成专用短期证书。密钥永远不进 assets。"""
    directory.mkdir(mode=0o700, parents=True, exist_ok=False)
    public = directory / "assets"
    public.mkdir(mode=0o700)
    leaf = directory / "test-public.pem"
    common = dict(stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=30, check=True)
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-sha256", "-noenc",
                    "-subj", "/CN=illgram isolated test", "-addext", "subjectAltName=IP:127.0.0.1",
                    "-addext", "basicConstraints=critical,CA:FALSE", "-addext", "extendedKeyUsage=serverAuth",
                    "-days", "3", "-keyout", directory / ".env", "-out", leaf], **common)
    subprocess.run(["openssl", "x509", "-in", leaf, "-outform", "DER", "-out", public / LEAF], **common)
    tls_context(directory)


def tls_context(directory):
    if (directory.is_symlink() or directory.stat().st_mode & 0o077
            or (directory / ".env").is_symlink() or (directory / ".env").stat().st_mode & 0o077):
        raise ValueError("请在私有测试目录中生成证书。")
    leaf = directory / "test-public.pem"
    public = directory / "assets" / LEAF
    if leaf.is_symlink() or public.parent.is_symlink() or public.is_symlink():
        raise ValueError("请使用本地生成的公开证书和目录，不能使用符号链接。")
    if ssl.PEM_cert_to_DER_cert(leaf.read_text("ascii")) != public.read_bytes():
        raise ValueError("公开证书与本地服务不一致。")
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(leaf, directory / ".env")
    return context


def unique(pairs):
    out = dict(pairs)
    if len(out) != len(pairs):
        raise ValueError()
    return out


def request_for(example, model=MODEL):
    if type(model) is not str or model not in (MODEL, LOCAL_MODEL):
        raise ValueError()
    return {"model": model, "stream": False, "store": False, "max_completion_tokens": 128,
            "messages": [{"role": "system", "content": SYSTEM}, {"role": "user", "content": example}]}


def _checked_request(body):
    if not 0 < len(body) <= 8192:
        raise ValueError()
    obj = json.loads(body.decode("utf-8"), object_pairs_hook=unique)
    if type(obj) is not dict or type(obj.get("messages")) is not list or len(obj["messages"]) != 2:
        raise ValueError()
    last = obj["messages"][1]
    if type(last) is not dict or type(last.get("content")) is not str or last["content"] not in EXAMPLES:
        raise ValueError()
    example = last["content"]
    model = obj.get("model")
    if (obj != request_for(example, model) or obj["stream"] is not False or obj["store"] is not False
            or type(obj["max_completion_tokens"]) is not int):
        raise ValueError()
    return example, model


def check(body, model=MODEL):
    example, actual_model = _checked_request(body)
    if type(model) is not str or actual_model != model:
        raise ValueError()
    return example


def response(code, *, local=False):
    if code != "NONE" and code not in PAGES:
        raise ValueError()
    body = {"choices": [{"index": 0, "finish_reason": "stop",
                         "message": {"role": "assistant", "content": code}}]}
    if local:
        body["model"] = LOCAL_MODEL
    return json.dumps(body).encode("ascii")


class Handler(BaseHTTPRequestHandler):
    # Never print paths, inputs, addresses, headers or exceptions.
    def log_message(self, *args):
        pass

    def reply(self, status, data=b"{}"):
        self.send_response_only(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Connection", "close")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)
        self.close_connection = True

    def _reject(self, status):
        self.server.rejected += 1
        try:
            self.reply(status)
        except OSError:
            # 已统计本次拒绝，连接中断时不要再交给 Server.handle_error 计数。
            self.close_connection = True

    def do_POST(self):
        try:
            def header(name):
                values = self.headers.get_all(name, [])
                if len(values) != 1:
                    raise ValueError()
                return values[0]

            length = header("Content-Length")
            if (self.path != PATH or header("Host") != f"{HOST}:{PORT}"
                    or not re.fullmatch(r"[1-9][0-9]{0,3}", length) or int(length) > 8192
                    or not re.fullmatch(r"Bearer [a-f0-9-]{36}", header("Authorization"))
                    or header("Content-Type").lower() != "application/json; charset=utf-8"
                    or any(name in self.headers for name in ("Cookie", "Transfer-Encoding", "Proxy-Authorization",
                                                              "Content-Encoding", "Expect"))):
                raise ValueError()
            body = self.rfile.read(int(length))
            if len(body) != int(length):
                raise ValueError()
            sample, model = _checked_request(body)
        except OSError:
            self.close_connection = True
            self.server.rejected += 1
            return
        except (ValueError, RecursionError):
            self._reject(400)
            return
        if model == LOCAL_MODEL:
            classify = getattr(self.server, "classify", None)
            if not callable(classify):
                self._reject(503)
                return
            self.server.local_requests += 1
            # 注入端负责限时中止推理。即使它迟到后才返回，也不得向手机建议跳转。
            started = time.monotonic()
            try:
                code = classify(sample)
            except TimeoutError:
                self._reject(504)
                return
            except Exception:
                self._reject(502)
                return
            if time.monotonic() - started >= 10:
                self._reject(504)
                return
            if type(code) is not str or code == "NONE" or code != EXAMPLES[sample]:
                code = "NONE"
                self.server.local_refusals += 1
            data = response(code, local=True)
        else:
            data = response(EXAMPLES[sample])
        try:
            self.reply(200, data)
        except OSError:
            self.close_connection = True
            self.server.rejected += 1
            return
        self.server.accepted += 1


class Server(HTTPServer):
    def __init__(self, directory, classify: Callable[[str], str] | None = None):
        self.accepted = self.rejected = 0
        self.classify = classify
        # 实际调用数与判定为 NONE 的次数，独立于 HTTP 回写是否成功。
        self.local_requests = self.local_refusals = 0
        self.tls = tls_context(directory)
        super().__init__((HOST, PORT), Handler)

    def server_bind(self):
        # HTTPServer.server_bind normally looks up a host name. Stay on numeric loopback.
        super(HTTPServer, self).server_bind()
        self.server_name, self.server_port = HOST, PORT

    def get_request(self):
        client, address = super().get_request()
        client.settimeout(4)
        try:
            return self.tls.wrap_socket(client, server_side=True), address
        except BaseException:
            client.close()
            raise

    def handle_error(self, request, client_address):
        self.rejected += 1


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("prepare", "serve"))
    parser.add_argument("directory", type=Path)
    args = parser.parse_args()
    if args.action == "prepare":
        prepare(args.directory)
        print("公开证书已生成，仅将 assets 子目录用于本机测试构建。")
        return
    with Server(args.directory) as server:
        print("隔离测试服务已就绪，仅监听本机回环地址。", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            print(f"测试服务已关闭，接受 {server.accepted} 次，拒绝 {server.rejected} 次。", flush=True)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.SubprocessError):
        sys.exit("启动失败。请检查本机端口、OpenSSL 版本及专用证书目录，不要覆盖已有目录。")
