# SPDX-License-Identifier: GPL-2.0-or-later
"""离线验证聊天选项。参数与 modules_host/run.py 相同，工作台与宿主分进程运行。"""
import argparse
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(HERE.parent))
from mercury_sources import jdk_bin
from qa_screens import runtime


BOARDS = {"BoardNativeSectionsTest": 6, "BoardTest": 1, "TaskFlowClickTest": 8}


def names(path, package, count):
    source = path.read_text(encoding="utf-8")
    methods = re.findall(r"@Test\s+public void (\w+)\(\)", source)
    if "@Ignore" in source or len(methods) != count or source.count("@Test") != count:
        raise ValueError(f"{path.name} 应有 {count} 个可执行用例，请核对方法和注解")
    return [f"{package}.{path.stem}.{method}" for method in methods]


TASKS = [case for cls, count in BOARDS.items()
         for case in names(HERE / (cls + ".inc"), "org.fluxgram.ui", count)]
INPUT = names(HERE / "InputProbe.java", "org.telegram.ui", 12)
CASES = TASKS + INPUT
if len(CASES) != 27 or len(set(CASES)) != 27:
    raise ValueError("聊天选项应有 27 个不重复的用例")


def prepare(work):
    # 沿用工作台原有初始化和辅助方法，只向临时副本追加用例。
    original = ROOT / "android/test/org/fluxgram/ui"
    copies = []
    for cls in BOARDS:
        base = original / (cls + ".java")
        text = base.read_text(encoding="utf-8").rstrip()
        if not text.endswith("}") or "public final class " + cls not in text:
            raise ValueError(f"{base.name} 的类结构已改变，请核对工作台测试")
        extra = (HERE / (cls + ".inc")).read_text(encoding="utf-8")
        target = work / base.name
        target.write_text(text[:-1] + extra + "\n}\n", encoding="utf-8")
        copies.append(target)
    (work / "examples").symlink_to(ROOT / "examples", target_is_directory=True)
    roots = ("core/src", "android/src", "diagnostics/src", "preview/src", "android/test", "diagnostics/test")
    return copies + [p for folder in roots for p in sorted((ROOT / folder).rglob("*.java"))
                     if p.parent != original or p.stem not in BOARDS]


def checked(result, expected):
    lines = result.stdout.splitlines()
    actual = [line[5:] for line in lines if line.startswith("CASE ")]
    failures = [line[5:] for line in lines if line.startswith("FAIL ")]
    if result.returncode or failures or actual != expected or len(set(actual)) != len(actual):
        failed = next((case for case in failures if case in expected), "未取得完整逐名记录")
        raise RuntimeError("聊天选项测试失败，" + failed)
    for case in actual:
        print("CASE " + case)


def execute(work, jdk, sdks, cp, sources, expected):
    env = dict(os.environ, TMPDIR=str(work), TMP=str(work), TEMP=str(work))
    for key in ("CLASSPATH", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVAC_OPTIONS"):
        env.pop(key, None)

    def call(args):
        return subprocess.run(args, cwd=work, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              text=True, errors="replace", timeout=160)

    flags = ["-source", "8", "-target", "8"] if expected == TASKS else []
    job = call([jdk / "javac", "-J-Xmx1550m", "-proc:none", "-implicit:none", "-nowarn", "-encoding", "UTF-8",
                *flags, "-cp", cp, "-d", work, HERE / "ChatAudit.java", *sources])
    if job.returncode:
        location = re.search(r"(\w+\.java:\d+): (?:error|错误)", job.stdout)
        raise RuntimeError("聊天选项编译失败，" + (location[1] if location else "请核对宿主和离线依赖"))
    gfx = ["-Drobolectric.graphicsMode=NATIVE"] if expected == TASKS else []
    job = call([jdk / "java", "-ea", "-Xmx1200m", "-XX:-UsePerfData", "-Djava.awt.headless=true",
                f"-Djava.io.tmpdir={work}", "-Drobolectric.offline=true", f"-Drobolectric.dependency.dir={sdks}",
                *gfx, "-cp", str(work) + os.pathsep + cp, "ChatAudit", *expected])
    checked(job, expected)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("review-root", "android-jar", "host-classes", "host-classpath"):
        parser.add_argument("--" + key, required=True, type=Path)
    args = parser.parse_args()
    classes = args.host_classes.resolve()
    for name in ("ChatActivity", "Components/ChatActivityEnterView"):
        if not (classes / "org/telegram/ui" / (name + ".class")).is_file():
            raise ValueError(f"缺少 {name}，请用联编后的宿主 classes 目录")
    host = args.host_classpath.read_text(encoding="utf-8").strip()
    if not host:
        raise ValueError("请提供宿主联编使用的非空类路径清单")
    sdks, libs = runtime(args.review_root.resolve(), args.android_jar.resolve())
    jdk = jdk_bin()
    with tempfile.TemporaryDirectory(prefix="chat-board-") as tmp:
        work = Path(tmp).resolve()
        execute(work, jdk, sdks, libs, prepare(work), TASKS)
    with tempfile.TemporaryDirectory(prefix="chat-input-") as tmp:
        work = Path(tmp).resolve()
        helper = work / "ModulesHostTest.java"
        helper.write_bytes((HERE.parent / "modules_host/ModulesHostTest.java.txt").read_bytes())
        cp = os.pathsep.join([str(classes), host, libs])
        execute(work, jdk, sdks, cp, [helper, HERE / "InputProbe.java"], INPUT)
    print(f"聊天选项通过 {len(CASES)} 项")


if __name__ == "__main__":
    try:
        main()
    except subprocess.TimeoutExpired:
        raise SystemExit("聊天选项编译或测试超时，请单独复测") from None
    except OSError:
        raise SystemExit("无法读取聊天测试依赖或启动 Java，请核对文件路径和权限") from None
    except (ValueError, RuntimeError) as error:
        raise SystemExit(str(error)) from None
