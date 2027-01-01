#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""只在同一份 ARM64 候选通过各项检查后，生成最终文件名。"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import sys

DIGEST_FIELDS = {
    "client-audit.json": ("sha256",),
    "host-api24.json": ("sha256",),
    "nowidget.json": ("sha256",),
    "linked.json": ("apk", "sha256"),
    "licenses.json": ("apk_comparison", "sha256"),
    "runtime-proof.json": ("apk_sha256",),
    "media.json": ("apk_sha256",),
    "notices.json": ("apk_sha256",),
    "airport-proof.json": ("apk_sha256",),
}


def field(directory, name, keys):
    try:
        value = json.loads((directory / name).read_bytes())
        audit_failed = name == "client-audit.json" and value["errors"] != []
        for key in keys:
            value = value[key]
    except (OSError, ValueError, KeyError, TypeError):
        raise ValueError(f"{name} 缺失或格式不正确，请在新目录重新运行完整检查。") from None
    if audit_failed:
        raise ValueError("client-audit.json 的 errors 必须是空列表，请修复审计问题后重新检查。")
    return value


def check_directory(directory):
    if directory.parent.is_symlink() or directory.is_symlink():
        raise ValueError("构建和候选目录都不能是符号链接，请使用新的 FLUX_CANDIDATE_RUN。")


def check_owned_stage(staged, identity):
    check_directory(staged.parent)
    if identity is None or not os.path.samestat(identity, staged.lstat()):
        raise ValueError("临时 APK 已被替换，请在新目录重新构建。")


def check_staged(staged, directory, digest, device_test=False):
    check_directory(directory)
    if not staged.stat().st_size:
        raise ValueError("APK 为空，请检查构建输出。")
    fields = DIGEST_FIELDS.copy()
    if device_test:
        fields["device-client.json"] = ("sha256",)
        fields["login-resources.json"] = ("sha256",)
    for name, keys in fields.items():
        if field(directory, name, keys) != digest:
            raise ValueError(f"{name} 中的 SHA-256 与本次 APK 不一致，请用新目录重建。")
    if field(directory, "airport-proof.json", ("checked_apk",)) is not True:
        raise ValueError("airport-proof.json 未确认同一包内的机场引擎和署名，请重新核验。")
    if field(directory, "notices.json", ("checked_apk",)) is not True:
        raise ValueError("notices.json 未确认包内许可，请重新检查。")


def finalize(apk, directory, device_test=False):
    check_directory(directory)
    staged = directory / ".incomplete"
    final = directory / "Fluxgram-arm64-debug.apk"
    h = hashlib.sha256()
    # 独占创建成功后才拥有清理权，不删除前一轮留下的文件。
    target = staged.open("xb")
    identity = None
    try:
        with target:
            identity = os.fstat(target.fileno())
            with apk.open("rb") as source:
                for block in iter(lambda: source.read(1024 * 1024), b""):
                    h.update(block)
                    target.write(block)
        digest = h.hexdigest()
        check_staged(staged, directory, digest, device_test)
        check_owned_stage(staged, identity)
        saved = hashlib.sha256()
        with staged.open("rb") as stored:
            for block in iter(lambda: stored.read(1024 * 1024), b""):
                saved.update(block)
        check_owned_stage(staged, identity)
        if saved.hexdigest() != digest:
            raise ValueError("临时 APK 的 SHA-256 不一致，请在新目录重新构建。")
        os.link(staged, final)
    finally:
        try:
            check_owned_stage(staged, identity)
            staged.unlink()
        except (OSError, ValueError):
            print("警告：临时文件 .incomplete 清理失败，请检查目录权限。", file=sys.stderr)
    print(digest, final, sep="  ")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("apk", type=Path)
    cli.add_argument("directory", type=Path)
    cli.add_argument("--device-test", action="store_true")
    args = cli.parse_args()
    try:
        finalize(args.apk, args.directory, args.device_test)
    except ValueError as error:
        print(error, file=sys.stderr)
        return 1
    except FileExistsError:
        print("候选文件已存在，请使用新的 FLUX_CANDIDATE_RUN。", file=sys.stderr)
        return 1
    except OSError:
        print("归档失败，请检查文件权限、可用空间及硬链接支持，保留现场并换目录重试。", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
