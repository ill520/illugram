#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""离线验证设置搜索、防撤回、长按菜单和迁移的宿主退场与确认结果。"""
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
from mercury_sources import LAYERS, jdk_bin, patched_sources
from qa_screens import runtime
from b8_sources import PACKAGE

TESTS = ("RecallSettingsDialogTest", "FeatureDialogTest", "SettingsRegistryTest")


def part(text, start, end):
    i = text.index(start)
    return text[i:text.index(end, i)]


def source(root_dir=ROOT):
    root = "TMessagesProj/src/main/java/org/telegram/"
    dialog, fragment, util = patched_sources(*(root + name + ".java" for name in (
        "ui/ActionBar/AlertDialog", "ui/ActionBar/BaseFragment", "messenger/AndroidUtilities")))
    page = (ROOT / "integration/src/org/telegram/ui/IllgramMenuActivity.java").read_text()
    settings = (root_dir / "hosts/mercurygram/src/org/telegram/ui/RecallSettings.java").read_text()
    code = (HERE / "RecallSettingsDialogTest.java.txt").read_text()
    # 点击、退出动画、窗口关闭、页面归属判断和设置逻辑均取自待测源码。
    methods = {
        "DISMISS": part(dialog, "private boolean dismissed;", "    /*\n     * The dialog's window")
        + part(dialog, "private static final float WINDOW_ANIMATION_SCALE =", "    private void startEnterDim()")
        + part(dialog, "private boolean startExitAnimation()", "    @Override\n    public boolean isShowing()")
        + part(dialog, "public boolean isShowing() {", "\n    }") + "\n    }",
        "ITEM": part(dialog, "cell.setOnClickListener(v -> {", "\n                });") + "\n                });",
        "FRAGMENT": part(fragment, "public Dialog showDialog(Dialog dialog) {", "protected void onDialogDismiss(")
        + part(fragment, "public Dialog getVisibleDialog()", "public boolean extendActionMode("),
        "UI": part(util, "public static void runOnUIThread(Runnable runnable)", "public static boolean isValidWallChar("),
        "PAGE": part(page, "protected final boolean allowPrivateCopies()", "static void prepend(")
        + part(page, "private boolean current(Context context)", "protected final void openSection("),
        "SETTINGS": "static " + settings[settings.index("public final class RecallSettings"):],
    }
    for button in ("positive", "negative", "neutral"):
        end = dialog.index(button + "ButtonListener.onClick(")
        start = dialog.rindex("textView.setOnClickListener(v -> {", 0, end)
        methods[button.upper()] = dialog[start:dialog.index("});", end) + 3]
    for key, value in methods.items():
        code = code.replace("// " + key + "_CODE", value)
    return code


def feature_source(work, root_dir=ROOT):
    # 只从补丁层生成这五个文件，不碰已检出的宿主或其偏好。
    names = ("IllgramFeatures", "IllgramMenuOptions", "IllgramBackupFormat",
             "IllgramBackup", "IllgramFeatureSettings")
    layers = root_dir / "hosts/mercurygram"
    patches = [layers / (name + ".patch") for name in LAYERS["CORE"]
               if name in ("b8-base", "b8-menu", "b8-backup", "b8-settings", "b8-hide-repeat",
                           "ux-message-info", "settings-pages", "settings-names")]
    subprocess.run(["git", "apply", "--whitespace=error-all",
                    *("--include=" + PACKAGE + name + ".java" for name in names),
                    *patches],
                   cwd=work, check=True)
    classes = []
    for name in names:
        src = (work / PACKAGE / (name + ".java")).read_text(encoding="utf-8")
        start = src.index("final class " + name)
        classes.append("static " + src[start:])
    template = (HERE / "FeatureDialogTest.java.txt").read_text(encoding="utf-8")
    return template.replace("// FEATURES_CODE", "\n".join(classes))


def compile_tests(work, cp, root_dir=ROOT):
    ui = ROOT / "android/src/org/fluxgram/ui"
    files = [work / (name + ".java") for name in TESTS[:2]]
    files[0].write_text(source(root_dir), encoding="utf-8")
    files[1].write_text(feature_source(work, root_dir), encoding="utf-8")
    files.extend(ui / (name + ".java") for name in ("SettingsRegistry", "SettingsHub", "NativeMenu", "UiText"))
    files.append(ROOT / "android/test/org/fluxgram/ui/SettingsRegistryTest.java")
    subprocess.run([jdk_bin() / "javac", "-proc:none", "-encoding", "UTF-8", "--release", "17",
                    "-cp", cp, "-d", work, *files], cwd=work, check=True, timeout=45)


def run_tests(work, sdks, cp):
    return subprocess.run([jdk_bin() / "java", "-ea", "-Xmx640m", "-Djava.awt.headless=true",
                           f"-Djava.io.tmpdir={work}", "-Drobolectric.offline=true",
                           f"-Drobolectric.dependency.dir={sdks}", "-Drobolectric.graphicsMode=NATIVE",
                           "-cp", str(work) + os.pathsep + cp, "org.junit.runner.JUnitCore",
                           *("org.fluxgram.ui." + name for name in TESTS)], cwd=work, timeout=90).returncode


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--review-root", required=True, type=Path)
    parser.add_argument("--android-jar", required=True, type=Path)
    args = parser.parse_args()
    sdks, cp = runtime(args.review_root.resolve(), args.android_jar.resolve())
    with tempfile.TemporaryDirectory(prefix="recall-settings-") as temp:
        compile_tests(Path(temp), cp)
        raise SystemExit(run_tests(Path(temp), sdks, cp))


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError:
        raise SystemExit("设置弹窗测试编译失败，请查看上方编译诊断。") from None
