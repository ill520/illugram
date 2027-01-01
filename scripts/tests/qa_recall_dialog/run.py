#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""离线运行固定宿主的退场动画、对话框回调、撤回入口和真实副本预览代码。"""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE.parent))
from mercury_sources import jdk_bin, patched_sources
from qa_screens import runtime


def part(text, start, end):
    i = text.index(start)
    return text[i:text.index(end, i)]


def source():
    root = "TMessagesProj/src/main/java/"
    dialog, fragment, util, controller = patched_sources(*(root + name + ".java" for name in (
        "org/telegram/ui/ActionBar/AlertDialog", "org/telegram/ui/ActionBar/BaseFragment",
        "org/telegram/messenger/AndroidUtilities", "it/belloworld/mercurygram/ui/MgChatGhostController")))
    media = (HERE.parents[2] / "hosts/mercurygram/src/org/telegram/ui/RecallMedia.java").read_text()
    export = (HERE.parents[2] / "hosts/mercurygram/src/org/telegram/ui/RecallExport.java").read_text()
    code = (HERE / "RecallDialogTest.java.txt").read_text()
    # 只替换样式、键盘、通知和合成数据源，保留点击后自动关闭、退场和导出逻辑。
    methods = {
        "EXPORT_IMPORTS": "\n".join(line for line in export.splitlines()
                                   if line.startswith("import android.")),
        "EXPORT": "static " + export[export.index("final class RecallExport {"):],
        "ITEM": part(dialog, "cell.setOnClickListener(v -> {\n                    if (onClickListener != null)",
                     "\n                });") + "\n                });",
        "DISMISS": part(dialog, "private boolean dismissed;", "    /*\n     * The dialog's window")
        + part(dialog, "private static final float WINDOW_ANIMATION_SCALE =", "    private void startEnterDim()")
        + part(dialog, "private boolean startExitAnimation()", "    @Override\n    public boolean isShowing()")
        + part(dialog, "public boolean isShowing() {", "\n    }") + "\n    }",
        "FRAGMENT": part(fragment, "public Dialog showDialog(Dialog dialog) {", "protected void onDialogDismiss(")
        + part(fragment, "public Dialog getVisibleDialog()", "public void setVisibleDialog("),
        "UI": part(util, "public static void runOnUIThread(Runnable runnable)", "public static boolean isValidWallChar("),
        "CONTROLLER": (part(controller, "private boolean destroyed;", "public void destroy()")
                       + controller[controller.index("public boolean canShowHistory("):controller.rindex("}")])
            .replace("org.fluxgram.ui.RecallAttachment.", "RecallAttachment.")
            .replace("org.telegram.ui.RecallMedia.", "RecallMedia."),
        "PREVIEW": part(media, "private static int since(", "static String label(")
        + media[media.index("private static BitmapFactory.Options photoBounds("):media.rindex("}")],
    }
    for button in ("positive", "negative", "neutral"):
        listener = button + "ButtonListener"
        start = dialog.rindex("textView.setOnClickListener(v -> {", 0, dialog.index(listener + ".onClick("))
        methods[button.upper()] = dialog[start:dialog.index("\n                });", start)] + "\n                });"
    for key, value in methods.items():
        code = code.replace("// " + key + "_CODE", value)
    return code


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--review-root", required=True, type=Path)
    parser.add_argument("--android-jar", required=True, type=Path)
    args = parser.parse_args()
    sdks, cp = runtime(args.review_root.resolve(), args.android_jar.resolve())
    jdk = jdk_bin()
    with tempfile.TemporaryDirectory(prefix="recall-dialog-") as temp:
        path = Path(temp, "RecallDialogTest.java")
        path.write_text(source(), encoding="utf-8")
        subprocess.run([jdk / "javac", "-proc:none", "-encoding", "UTF-8", "--release", "17",
                        "-cp", cp, "-d", temp, path], cwd=temp, check=True)
        run = subprocess.run([jdk / "java", "-ea", "-Xmx640m", "-Djava.awt.headless=true",
                              f"-Djava.io.tmpdir={temp}", "-Drobolectric.offline=true",
                              f"-Drobolectric.dependency.dir={sdks}", "-Drobolectric.graphicsMode=NATIVE",
                              "-cp", temp + os.pathsep + cp, "org.junit.runner.JUnitCore",
                              "org.fluxgram.ui.RecallDialogTest"], cwd=temp)
        raise SystemExit(run.returncode)


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as error:
        raise SystemExit("撤回弹窗测试编译失败，请查看上方编译诊断。") from None
