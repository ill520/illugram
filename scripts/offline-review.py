#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""在项目根目录对同一离线 APK 逐步核对构建、检查、审查和两份物料清单。"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys

SCRIPTS = Path(__file__).resolve().parent


class ReviewError(Exception):
    pass


def reject_links(*paths):
    for path in paths:
        if any(item.is_symlink() for item in (path, *path.parents)):
            raise ReviewError("APK 和审查报告路径不能含符号链接，请使用实际文件与目录。")


def digest(apk):
    reject_links(apk)
    if not apk.is_file() or not apk.stat().st_size:
        raise ReviewError("找不到有效的 APK，请核对本次构建输出。")
    h = hashlib.sha256()
    with apk.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def command(name, *args, **kwargs):
    cmd = [SCRIPTS / name, *args]
    if name.endswith(".py"):
        cmd.insert(0, sys.executable)
    try:
        result = subprocess.run(cmd, capture_output=True, timeout=600 if name == "build-preview.sh" else 120,
                                **kwargs)
    except subprocess.TimeoutExpired:
        raise ReviewError(f"{name} 执行超时，请检查工具与输入后用新目录重试。") from None
    if result.returncode:
        raise ReviewError(f"{name} 未通过，请检查工具环境与输入文件后用新目录重试。")
    return result.stdout


def check_output(data, expected, step):
    # build-preview.sh 和 check-offline.py 都在末行先打印摘要，文件名可以有空格。
    lines = data.rstrip().splitlines()
    if not lines or lines[-1].split(maxsplit=1)[:1] != [expected.encode("ascii")]:
        raise ReviewError(f"{step}的 SHA-256 缺失或不一致，已停止审查。")


def save(path, data):
    reject_links(path)
    with path.open("xb") as stream:
        stream.write(data)


def review(apk, out, build):
    reject_links(apk, out)
    audit = out / "offline-audit.json"
    inventories = (out / "Fluxgram-offline.cdx.json", out / "repeat.cdx.json")
    if not out.is_dir():
        raise ReviewError("请先为本次审查创建独立报告目录。")
    if any(p.exists() or p.is_symlink() for p in (audit, *inventories)):
        raise ReviewError("报告已存在，请使用新目录，原报告保持不变。")
    if build:
        if apk.exists() or apk.is_symlink():
            raise ReviewError("目标已存在，请更换 APK 输出文件名。")
        built = command("build-preview.sh", env=dict(os.environ, FLUXGRAM_PREVIEW_APK=str(apk)))
    expected = digest(apk)
    if build:
        check_output(built, expected, "构建")
    checked = command("check-offline.py", apk)
    check_output(checked, expected, "离线检查")
    if digest(apk) != expected:
        raise ReviewError("离线检查后 APK 的 SHA-256 已变化。")
    report = command("audit-apk.py", apk)
    audit_info = json.loads(report)
    if not isinstance(audit_info, dict) or audit_info.get("errors") != []:
        raise ReviewError("audit-apk.py 缺少有效的无错误结论，已停止生成清单。")
    if audit_info.get("sha256") != expected:
        raise ReviewError("审查报告的 SHA-256 与 APK 不一致。")
    save(audit, report)
    previous = None
    for path in inventories:
        reject_links(apk, audit)
        data = command("sbom.py", apk, "--audit", audit)
        hashes = json.loads(data)["metadata"]["component"]["hashes"]
        if hashes != [{"alg": "SHA-256", "content": expected}]:
            raise ReviewError("清单中的应用组件 SHA-256 与 APK 不一致。")
        if previous is not None and previous != data:
            raise ReviewError("两次生成的物料清单内容不一致，请检查源码和输入文件。")
        save(path, data)
        previous = data
    reject_links(audit, *inventories)
    if digest(apk) != expected or audit.read_bytes() != report or any(
            path.read_bytes() != previous for path in inventories):
        raise ReviewError("APK 或审查文件发生变化，无法确认 SHA-256，请重新审查。")
    print(f"两次清单一致，APK 为 {apk}，报告目录为 {out}\nSHA-256 {expected}")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--build", action="store_true", help="先构建到尚不存在的 APK 文件")
    cli.add_argument("apk", type=Path)
    cli.add_argument("out", type=Path)
    args = cli.parse_args()
    try:
        review(args.apk, args.out, args.build)
    except ReviewError as exc:
        print(exc, file=sys.stderr)
        return 1
    except (ValueError, KeyError, TypeError):
        print("无法读取完整的审查或清单 SHA-256 字段，请检查工具输出。", file=sys.stderr)
        return 1
    except OSError:
        print("无法操作本次文件，请检查工具、文件权限和报告目录，勿覆盖旧件。", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
