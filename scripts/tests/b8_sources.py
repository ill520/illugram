# SPDX-License-Identifier: GPL-2.0-or-later
"""在临时目录重放自加宿主类，用于执行离线功能测试。"""
from pathlib import Path
import subprocess

from mercury_sources import LAYERS, jdk_bin

PACKAGE = "TMessagesProj/src/main/java/org/telegram/ui/"


def added_java(root, layer, name):
    path = PACKAGE + name + ".java"
    patch = LAYERS["LAYERS"] / ("b8-" + layer + ".patch")
    subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + path, patch],
                   cwd=root, check=True, timeout=15)
    return (Path(root) / path).read_text(encoding="utf-8")


def compile_run(root, sources, main, *args):
    files = []
    for filename, text in sources.items():
        path = Path(root) / filename
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        files.append(str(path))
    subprocess.run([jdk_bin() / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                    "-cp", root, "-d", root, *files], check=True, timeout=30)
    subprocess.run([jdk_bin() / "java", "-ea", "-cp", root, main, *args], check=True, timeout=10)
