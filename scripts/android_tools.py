#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Select one complete Android Build Tools directory for an entire verification run."""
import argparse
import os
from pathlib import Path
import re

HOST_VERSION = "36.0.0"
LEGACY_VERSION = "35.0.0"
CHECKS = ("aapt", "apksigner", "zipalign")


def missing(folder, names):
    return [name for name in names if not (folder / name).is_file() or not os.access(folder / name, os.X_OK)]


def select_tools(*, candidate=False, offline=False):
    home = os.environ.get("ANDROID_HOME")
    if not home or not Path(home).is_absolute() or not Path(home).is_dir():
        raise SystemExit("请把 ANDROID_HOME 设为已安装的 Android SDK 绝对路径。")
    sdk = Path(home)
    root = sdk / "build-tools"
    version = os.environ.get("BUILD_TOOLS")
    if version and not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-rc[0-9]+)?", version):
        raise SystemExit("BUILD_TOOLS 请只填 SDK 中的版本号，例如 36.0.0，不要填路径。")
    if candidate:
        # Both native modules explicitly request 36.0.0, independent of the verification override.
        if not (sdk / "platforms/android-36/android.jar").is_file():
            raise SystemExit("宿主编译需要 Android SDK Platform 36，请检查 ANDROID_HOME。")
        absent = missing(root / HOST_VERSION, ("aapt2", "aidl", "d8"))
        if absent:
            raise SystemExit(f"宿主固定使用 Build Tools {HOST_VERSION}，请补齐 " + "、".join(absent) + "。")
    if version:
        choices = (version,)
    elif candidate:
        choices = (HOST_VERSION,)
    elif offline:
        choices = (LEGACY_VERSION,)
    else:
        choices = (HOST_VERSION, LEGACY_VERSION)
    reasons = []
    for choice in choices:
        absent = missing(root / choice, CHECKS)
        if not absent:
            return root / choice
        reasons.append(choice + " 缺少或无法执行 " + "、".join(absent))
    raise SystemExit("请检查同一套 Build Tools。" + "。".join(reasons) + "。可用 BUILD_TOOLS 指定已安装的版本。")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--candidate", action="store_true", help="同时检查原生宿主的固定编译环境")
    print(select_tools(candidate=parser.parse_args().candidate).name)
