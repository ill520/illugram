# SPDX-License-Identifier: GPL-2.0-or-later
"""用已叠加补丁的宿主开关和设置行生成离线预览。菜单仅预览实际文案。"""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess
import tempfile

from mercury_sources import jdk_bin, patched_sources
from qa_screens import runtime, substitute, UI
from render_settings_hub import render_source
from test_settings_hub import JAVA, SettingsHubTest


def source():
    chat, = patched_sources(JAVA + "org/telegram/ui/ChatActivity.java")
    labels = re.findall(r'lazilyAddSubItem\(ILLGRAM_SEND_READ, R\.drawable\.msg_markread,\s*'
                        r'org\.fluxgram\.ui\.(UiText\.pick\("[^"]+", "[^"]+"\))\);', chat)
    if len(labels) != 1:
        raise ValueError("请核实聊天菜单里的发送已读入口")
    test = Path(__file__).with_name("QuietReadRender.java.txt").read_text(encoding="utf-8")
    test = substitute(test, "/*MENU_LABEL*/", labels[0])
    template = render_source()
    hub = SettingsHubTest.hub
    methods = hub[hub.index("    private static String quietReadNotice("):hub.index("    private boolean quietReadSaving;")]
    anchor = "  private final SettingCell.Factory factory="
    return substitute(template, anchor, methods + test + "\n" + anchor)


def capture(root, android, output):
    sdks, cp = runtime(root, android)
    jdk = jdk_bin()
    output.mkdir(parents=True, exist_ok=False)
    with tempfile.TemporaryDirectory(dir=output) as folder:
        work = Path(folder)
        settings = work / "SettingsRender.java"
        settings.write_text(source(), encoding="utf-8")
        files = [UI / (name + ".java") for name in ("SettingsRegistry", "SettingsHub", "NativeMenu", "UiText")]
        subprocess.run([jdk / "javac", "-proc:none", "-encoding", "UTF-8", "--release", "8",
                        "-cp", cp, "-d", work, settings, *files], check=True)
        subprocess.run([jdk / "java", "-ea", "-Xmx960m", "-XX:-UsePerfData", "-Djava.awt.headless=true",
                        f"-Djava.io.tmpdir={work}", "-Drobolectric.offline=true",
                        f"-Drobolectric.dependency.dir={sdks}", "-cp", str(work) + os.pathsep + cp,
                        "org.junit.runner.JUnitCore", "org.fluxgram.ui.SettingsRender"], check=True)
        names = {f"quiet-{lang}-{mode}-{size}-{state}.png" for lang in ("zh", "en")
                 for mode in ("light", "dark") for size in ("normal", "large")
                 for state in ("off", "on", "error")}
        if names != {p.name for p in work.glob("quiet-*.png")}:
            raise ValueError("悄悄看预览场景缺失或多出未登记图片")
        checks = [hashlib.sha256((work / name).read_bytes()).hexdigest() for name in sorted(names)]
        if len(checks) != len(set(checks)):
            raise ValueError("不同状态生成了相同图片，请核对开关、语言和主题")
        for name in names:
            (work / name).rename(output / name)
        print(f"完成 {len(names)} 张合成预览。实际菜单弹出、点击和网络回执仍需单独验证。")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--review-root", required=True, type=Path, help="离线 Robolectric 验收目录")
    parser.add_argument("--android-jar", required=True, type=Path, help="Android SDK 的 android.jar")
    parser.add_argument("--output", required=True, type=Path, help="新的输出目录，已有目录不会覆盖")
    args = parser.parse_args()
    try:
        capture(args.review_root.resolve(), args.android_jar.resolve(), args.output.resolve())
    except subprocess.CalledProcessError as error:
        parser.exit(1, f"{Path(error.cmd[0]).name} 退出码为 {error.returncode}，请核对上方首个失败用例。\n")
    except (OSError, RuntimeError, ValueError) as error:
        parser.exit(1, f"无法生成悄悄看预览，{error}\n")
