#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""离线复跑 QA4 第 16–19 项的中英文工作台行为，仅编译用例及其依赖。"""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile


HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE.parent))
from mercury_sources import jdk_bin
from qa_screens import runtime


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--review-root", required=True, type=Path, help="包含 Fluxgram/main 和 work/gradle 的离线验收目录")
    parser.add_argument("--android-jar", required=True, type=Path, help="Android SDK 36 的 android.jar")
    args = parser.parse_args()
    try:
        sdks, cp = runtime(args.review_root.resolve(), args.android_jar.resolve())
        jdk = jdk_bin()
        sources = os.pathsep.join(str(ROOT / name / "src") for name in ("android", "core"))
        with tempfile.TemporaryDirectory(prefix="qa-route-detail-") as work:
            subprocess.run([
                jdk / "javac", "-J-Xmx512m", "-proc:none", "-encoding", "UTF-8", "--release", "8",
                "-cp", cp, "-d", work, "-sourcepath", sources, HERE / "QaRouteDetailTest.java",
            ], cwd=work, check=True)
            subprocess.run([
                jdk / "java", "-ea", "-Xmx512m", "-XX:-UsePerfData", "-Djava.awt.headless=true",
                f"-Djava.io.tmpdir={work}", "-Drobolectric.offline=true",
                f"-Drobolectric.dependency.dir={sdks}", "-Drobolectric.graphicsMode=NATIVE",
                "-cp", work + os.pathsep + cp, "org.junit.runner.JUnitCore",
                "org.fluxgram.ui.QaRouteDetailTest",
            ], cwd=work, check=True)
    except subprocess.CalledProcessError as error:
        raise SystemExit(f"QA4 第 16–19 项未通过，请查看上方 {Path(error.cmd[0]).name} 输出。") from None
    except (OSError, RuntimeError, ValueError) as error:
        raise SystemExit(f"无法运行定向测试，请核对 JDK 和离线依赖。{error}") from None


if __name__ == "__main__":
    main()
