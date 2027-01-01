#!/usr/bin/env python3
"""Run a single diagnostic with a time limit on Linux and macOS."""
import os
import signal
import subprocess
import sys

if len(sys.argv) < 3 or not sys.argv[1].isdigit() or not 1 <= int(sys.argv[1]) <= 600:
    sys.exit("请指定 1 到 600 秒的超时和要执行的诊断命令。")
try:
    # Keep diagnostics and their children separate from the caller's process group.
    process = subprocess.Popen(sys.argv[2:], start_new_session=True)
except OSError:
    sys.exit("无法启动诊断，请检查 JDK 和命令路径。")
try:
    try:
        status = process.wait(timeout=int(sys.argv[1]))
    finally:
        if process.returncode is None:
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            process.wait()
except subprocess.TimeoutExpired:
    print("诊断超时，已停止。请检查本机环境后手动重试。", file=sys.stderr)
    sys.exit(124)
sys.exit(status)
