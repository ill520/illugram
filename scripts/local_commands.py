#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""用单独的本地 Qwen3 进程为 USB 测试页识别固定示例。只在 Mac 测试时启动。"""
import argparse
from contextlib import contextmanager
from hashlib import file_digest
import http.client
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time

# With python -I the working directory must not supply the test server.
sys.path.insert(0, str(Path(__file__).resolve().parent))
try:
    import isolated_commands as bridge
finally:
    sys.path.pop(0)

WEIGHT_SHA256 = "9465e63a22add5354d9bb4b99e90117043c7124007664907259bd16d043bb031"
WEIGHT_BYTES = 639_446_688
MODEL = bridge.LOCAL_MODEL
LIMIT = 32768
LABELS = {name: code for code, name in bridge.PAGES.items()}
LABELS["其他"] = "NONE"
GRAMMAR = "root ::= " + " | ".join(json.dumps(k, ensure_ascii=False) for k in LABELS) + "\n"
SYSTEM = ("你是一个意图分类助手。你要找出用户想打开的菜单，只返回一个最匹配的菜单名称。菜单："
          + "、".join(LABELS) + "。多个目标或非导航请求时返回其他。")
# Fixed synthetic demonstrations. No history, account state, requests or model responses are retained.
DEMOS = (("转到应用内设置页", "设置"), ("能开节能选项吗", "节能模式"), ("看下联系人的名单", "联系人"),
         ("修改提醒方式", "其他"), ("打开隐私和节能两个页面", "其他"), ("想看看消息归档的设置", "归档设置"))


def payload(sample):
    if (type(sample) is not str or not 1 <= len(sample) <= 64 or sample != sample.strip()
            or not sample.isprintable()):
        raise ValueError("测试文本应为不超过 64 个字符的单行合成指令。")
    messages = [{"role": "system", "content": SYSTEM}]
    for prompt, answer in DEMOS:
        messages.extend(({"role": "user", "content": prompt}, {"role": "assistant", "content": answer}))
    messages.append({"role": "user", "content": sample})
    return dict(model=MODEL, messages=messages, stream=False, temperature=0, seed=43,
                max_tokens=16, cache_prompt=False, grammar=GRAMMAR, chat_template_kwargs={"enable_thinking": False})


def decode(data):
    """Accept a single finished menu choice. Never interpret model output as an action."""
    try:
        if type(data) is not bytes or not 0 < len(data) <= LIMIT:
            raise ValueError()
        obj = json.loads(data.decode("utf-8"), object_pairs_hook=bridge.unique)
        if (type(obj) is not dict or obj.get("model") != MODEL or obj.get("error") is not None
                or type(obj["choices"]) is not list or len(obj["choices"]) != 1):
            raise ValueError()
        choice = obj["choices"][0]
        if (type(choice) is not dict or type(choice["index"]) is not int or choice["index"] != 0
                or choice["finish_reason"] != "stop" or "delta" in choice):
            raise ValueError()
        message = choice["message"]
        if type(message) is not dict or set(message) != {"role", "content"} or message["role"] != "assistant":
            raise ValueError()
        return LABELS[message["content"]]
    except (KeyError, ValueError, TypeError, RecursionError):
        raise ValueError("模型未返回单个完整的页面名称，本次不跳转。") from None


class _Connection(http.client.HTTPConnection):
    """Use a private Unix socket, never a network hostname, proxy or fallback transport."""
    def __init__(self, address, timeout):
        super().__init__("localhost", timeout=timeout)
        self.address = address

    def connect(self):
        self.sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.sock.settimeout(self.timeout)
        self.sock.connect(self.address)


def _request(address, body=None):
    conn = _Connection(address, 1 if body is None else 8)
    try:
        if body is None:
            conn.request("GET", "/health")
        else:
            conn.request("POST", bridge.PATH, json.dumps(body, ensure_ascii=False).encode("utf-8"),
                         {"Content-Type": "application/json"})
        reply = conn.getresponse()
        if reply.status != 200:
            raise OSError("本地模型未就绪，请检查启动终端。")
        data = reply.read(LIMIT + 1)
        if body is None:
            if json.loads(data).get("status") != "ok":
                raise OSError("本地模型未就绪。")
            return
        return decode(data)
    finally:
        conn.close()


def _stop(process):
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=2)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()


def verify(weights):
    if weights.is_symlink() or not weights.is_file() or weights.stat().st_size != WEIGHT_BYTES:
        raise ValueError("请选择完整的官方 Qwen3-0.6B-Q8_0.gguf 文件。")
    with weights.open("rb") as stream:
        if file_digest(stream, "sha256").hexdigest() != WEIGHT_SHA256:
            raise ValueError("文件与核验过的官方版本不一致，请检查下载。")


@contextmanager
def local_model(weights):
    """One session, one private worker. A timeout terminates it rather than queueing further jobs."""
    verify(weights)
    runner = shutil.which("llama-server")
    if not runner:
        raise ValueError("未找到 llama-server，请先安装支持本地套接字的 llama.cpp。")
    # Keep the path within macOS sockaddr_un length. TemporaryDirectory uses a private 0700 directory.
    with tempfile.TemporaryDirectory(prefix="illgram-q-", dir="/private/tmp") as temp:
        address = temp + "/local.sock"
        cmd = [runner, "--offline", "--host", address, "--model", str(weights.resolve()),
               "--alias", MODEL, "--reasoning", "off", "--ctx-size", "2048", "--threads", "4",
               "--parallel", "1", "--no-ui", "--no-ui-mcp-proxy", "--no-slots", "--cache-ram", "0",
               "--no-cache-prompt", "--no-context-shift", "--log-disable"]
        env = dict(HOME=temp, TMPDIR=temp, PATH="/usr/bin:/bin", LANG="en_US.UTF-8")
        worker = subprocess.Popen(cmd, env=env, cwd=temp, stdin=subprocess.DEVNULL,
                                  stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            deadline = time.monotonic() + 45
            while time.monotonic() < deadline:
                if worker.poll() is not None:
                    raise OSError("模型进程已退出，请检查 llama.cpp 版本和模型文件。")
                try:
                    _request(address)
                    break
                except (OSError, http.client.HTTPException):
                    time.sleep(.1)
            else:
                raise TimeoutError("模型启动超时，请退出其他耗内存的程序后重试。")

            def classify(sample):
                if worker.poll() is not None:
                    raise OSError("本地模型已停止，请重新启动。")
                # HTTPServer dispatches a single request at a time. Bound the entire transaction.
                deadline = time.monotonic() + 8
                watchdog = threading.Timer(8, _stop, (worker,))
                expired = False
                watchdog.start()
                try:
                    result = _request(address, payload(sample))
                except TimeoutError:
                    expired = True
                    raise
                finally:
                    watchdog.cancel()
                    watchdog.join()
                    expired = expired or time.monotonic() >= deadline
                    if expired:
                        _stop(worker)
                if expired or worker.poll() is not None:
                    raise TimeoutError("本地模型未及时回复，请重新启动。")
                return result

            yield classify
        finally:
            _stop(worker)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="与测试包配套的隔离目录")
    parser.add_argument("weights", type=Path, help="已核验的 Qwen3-0.6B-Q8_0.gguf")
    args = parser.parse_args()
    os.umask(0o077)
    with local_model(args.weights) as classify, bridge.Server(args.directory, classify) as server:
        print("Mac 本地模型已就绪。请在手机的隔离测试页选择「使用 Mac 本地模型」。", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            print(f"已停止。本地推理 {server.local_requests} 次，未建议跳转 {server.local_refusals} 次，"
                  f"协议或服务错误 {server.rejected} 次。")


if __name__ == "__main__":
    try:
        main()
    except ValueError as error:
        sys.exit(str(error))
    except (OSError, subprocess.SubprocessError):
        sys.exit("无法启动本地模型。请检查 llama.cpp 版本、模型、测试证书与本机回环端口。")
