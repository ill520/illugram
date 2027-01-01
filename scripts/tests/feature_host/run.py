#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""用现成宿主类离线检查语音、转写、投稿报价和链接清理。仅在总控安排的重活时段运行。"""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from mercury_sources import jdk_bin
from qa_screens import runtime


SUITES = {
    "VoiceEventsTest": ("org/telegram/messenger/MediaController", "org/telegram/ui/ChatActivity"),
    "DraftLinksTest": ("org/telegram/messenger/MediaDataController", "it/belloworld/mercurygram/MgUrlCleaner"),
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--review-root", type=Path, required=True, help="离线验收目录")
    parser.add_argument("--android-jar", type=Path, required=True, help="本机 SDK 的 android.jar")
    parser.add_argument("--host-classes", type=Path, required=True, help="待验版本的宿主类目录")
    parser.add_argument("--host-classpath", type=Path, required=True, help="编译宿主使用的类路径清单")
    parser.add_argument("--test-class", choices=SUITES, help="仅编译运行指定测试类，省略时运行全部")
    args = parser.parse_args()
    classes = args.host_classes.resolve()
    selected = [args.test_class] if args.test_class else list(SUITES)
    for suite in selected:
        for name in SUITES[suite]:
            if not (classes / (name + ".class")).is_file():
                parser.error(f"宿主类目录缺少 {name}.class，请先核对编译输出")
    if not args.host_classpath.is_file():
        parser.error("未找到宿主类路径清单，请核对 --host-classpath")
    sdks, deps = runtime(args.review_root.resolve(), args.android_jar.resolve())
    host = args.host_classpath.read_text(encoding="utf-8").strip()
    jdk = jdk_bin()
    with tempfile.TemporaryDirectory(prefix="feature-host-") as directory:
        root = Path(directory).resolve()
        cp = os.pathsep.join([str(root), str(classes), host, deps])
        tests = [HERE.parent / "modules_host/ModulesHostTest.java.txt"]
        tests.extend(HERE / (suite + ".java.txt") for suite in selected)
        sources = []
        for template in tests:
            source = root / template.stem
            source.write_bytes(template.read_bytes())
            sources.append(source)
        subprocess.run([jdk / "javac", "-proc:none", "-implicit:none", "-nowarn", "-encoding", "UTF-8",
                        "-cp", cp, "-d", root, *sources], check=True, timeout=90)
        return subprocess.run([jdk / "java", "-ea", "-Xmx1200m", "-XX:ActiveProcessorCount=2",
                               "-Djava.awt.headless=true", f"-Djava.io.tmpdir={root}",
                               "-Drobolectric.offline=true", f"-Drobolectric.dependency.dir={sdks}",
                               "-cp", cp, "org.junit.runner.JUnitCore",
                               *("org.telegram.ui." + suite for suite in selected)],
                              timeout=110).returncode


if __name__ == "__main__":
    sys.exit(main())
