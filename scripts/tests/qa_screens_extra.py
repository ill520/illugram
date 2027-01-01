#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""补拍旧工作台。持重活锁后使用 qa_screens.py 的同名参数，另选空闲输出路径。"""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile

from qa_screens import HERE, JAVA_MODES, MODES, UI, jdk_bin, runtime, substitute


PAGES = ("旧简报", "聊天权限", "工作台搜索", "旧待办", "账号筛选", "审核回复", "起草回复", "快速回复模板")


def index(output):
    frames = output / "frames"
    entries = ["编号\t页面\t场景\t宽度dp\t每dp像素\t文件\t合成来源\tSHA256"]
    expected = set()
    hashes = set()
    for page, title in enumerate(PAGES):
        for mode, (label, width) in MODES.items():
            name = f"{mode}-{page:02d}.png"
            expected.add(name)
            path = frames / name
            if not path.is_file():
                raise ValueError(f"缺少旧工作台截图 {name}")
            digest = hashlib.sha256(path.read_bytes()).hexdigest()
            if digest in hashes:
                raise ValueError(f"旧工作台截图重复 {name}")
            hashes.add(digest)
            source = "合成数据与真实工作台" if page < 4 else "合成数据与真实弹窗居中叠加"
            entries.append(f"{page:02d}\t{title}\t{label}\t{width}\t1\t{name}\t{source}\t{digest}")
    if {p.name for p in frames.glob("*.png")} != expected:
        raise ValueError("旧工作台混入额外截图")
    (output / "matrix.tsv").write_text("\n".join(entries) + "\n", encoding="utf-8")
    return len(expected)


def templates(folder):
    source = (HERE / "qa_screens_extra.java.txt").read_text(encoding="utf-8")
    if (UI / "BoardSections.java").is_file():
        # B6 的 REPORT/TODO 旧宿主使用自带列表。新版页面由各自的原生入口测试验收。
        source = substitute(source, "public boolean hasNativeChatList() { return true; }",
                            "public boolean hasNativeChatList() { return false; }")
    test = folder / "ExtraRender.java"
    test.write_text(substitute(source, "/*MODES*/", JAVA_MODES), encoding="utf-8")
    # 沿用同一总览布局和 PNG 检查，只替换本批次的说明。
    overview = folder / "Overview.java"
    grid = (HERE / "qa_screens_overview.java").read_text(encoding="utf-8")
    grid = substitute(grid, "00–10   宿主设置行与开关，合成容器。大字为系统 1.45 倍，原行仍用固定字号。",
                      "00–03   旧工作台的实际 Android 视图，Robolectric 离线渲染。")
    grid = substitute(grid, "11–16   真实筛选逻辑，Java2D 排版示意。未登录，未验证手势。",
                      "04–07   实际弹窗居中合成。模板使用内存存储，未登录。")
    overview.write_text(grid, encoding="utf-8")
    return test, overview


def capture(output, work, sdks, cp):
    test, overview = templates(work)
    jdk = jdk_bin()
    root = HERE.parents[1]
    sourcepath = os.pathsep.join(str(root / src) for src in ("android/src", "core/src"))
    subprocess.run([jdk / "javac", "-proc:none", "-encoding", "UTF-8", "--release", "8",
                    "-sourcepath", sourcepath, "-cp", cp, "-d", work, test], check=True)
    frames = output / "frames"
    frames.mkdir()
    java = [jdk / "java", "-ea", "-XX:-UsePerfData", "-Djava.awt.headless=true", f"-Djava.io.tmpdir={work}"]
    subprocess.run([*java, "-Xmx960m", "-Drobolectric.offline=true", f"-Drobolectric.dependency.dir={sdks}",
                    f"-Dqa.frames={frames}", "-cp", str(work) + os.pathsep + cp,
                    "org.junit.runner.JUnitCore", "org.fluxgram.ui.ExtraRender"], cwd=work, check=True)
    count = index(output)
    subprocess.run([*java, "-Xmx384m", overview, output], cwd=work, check=True)
    print(f"旧工作台兼容截图 {count} 张，仅作旧版证据，不计入新版页面。见 frames、matrix.tsv 和 overview.png。")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--review-root", required=True, type=Path, help="本地离线验收目录")
    parser.add_argument("--android-jar", required=True, type=Path, help="Android SDK 36 的 android.jar")
    parser.add_argument("--output", required=True, type=Path, help="新输出目录")
    args = parser.parse_args()
    output = args.output.resolve()
    try:
        if not (UI / "Board.java").is_file():
            raise ValueError("当前版本没有旧工作台，请按本版本入口重新确认截图范围")
        sdks, cp = runtime(args.review_root.resolve(), args.android_jar.resolve())
        if output.exists():
            raise ValueError("输出目录已存在，请另选新目录")
        output.mkdir(parents=True)
        with tempfile.TemporaryDirectory(dir=output) as folder:
            capture(output, Path(folder), sdks, cp)
    except subprocess.CalledProcessError as exc:
        parser.exit(1, f"截图失败，{Path(exc.cmd[0]).name} 退出码为 {exc.returncode}，请检查上方首条报错。\n")
    except (ValueError, RuntimeError, OSError) as exc:
        parser.exit(1, f"截图失败，{exc}\n")


if __name__ == "__main__":
    main()
