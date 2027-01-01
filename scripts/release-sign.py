#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""给通过验收的正式包换上正式签名，其余文件逐项核对不变。

密钥路径由 ILLUGRAM_KEYSTORE 提供，口令由 ILLUGRAM_KEY_PASS 提供，均不写进仓库或日志。
"""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile

MARKER = "ISOLATED_TEST"
TEST_ASSET = "assets/illgram-test-public.der"
MANIFEST = "AndroidManifest.xml"
SIGNATURE = re.compile(r"META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|DSA|EC))$")


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def contents(path):
    with zipfile.ZipFile(path) as apk:
        names = apk.namelist()
        require(len(names) == len(set(names)), "安装包含重复文件")
        return {n: hashlib.sha256(apk.read(n)).hexdigest() for n in names if not SIGNATURE.match(n)}


def rewrite(source, target):
    with zipfile.ZipFile(source) as old, zipfile.ZipFile(target, "x") as new:
        require(TEST_ASSET not in old.namelist(), "安装包含隔离测试证书，不能作为正式包")
        for item in old.infolist():
            if SIGNATURE.match(item.filename):
                continue
            blob = old.read(item)
            if item.filename == MANIFEST:
                require(not any(MARKER.encode(code) in blob for code in ("utf-8", "utf-16-le")),
                        "安装包带隔离测试标记，不能作为正式包")
            entry = zipfile.ZipInfo(item.filename, (1981, 1, 1, 1, 1, 2))
            entry.compress_type = item.compress_type
            entry.external_attr = item.external_attr
            new.writestr(entry, blob, compresslevel=9)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("apk", type=Path)
    cli.add_argument("output", type=Path)
    cli.add_argument("--sha256", required=True, help="验收记录里的安装包摘要")
    cli.add_argument("--build-tools", required=True, type=Path)
    args = cli.parse_args()
    key = Path(os.environ["ILLUGRAM_KEYSTORE"])
    require(key.is_file() and not key.stat().st_mode & 0o077, "密钥文件须仅限本人读写")
    require(os.environ.get("ILLUGRAM_KEY_PASS"), "缺少签名口令")
    require(hashlib.sha256(args.apk.read_bytes()).hexdigest() == args.sha256, "安装包与验收记录不符")
    require(not args.output.exists(), "输出文件已存在")
    with tempfile.TemporaryDirectory(dir=args.output.parent) as temp:
        plain, aligned, signed = (Path(temp, n) for n in ("plain.apk", "aligned.apk", "signed.apk"))
        rewrite(args.apk, plain)
        subprocess.run([args.build_tools / "zipalign", "-P", "16", "4", plain, aligned], check=True)
        subprocess.run([args.build_tools / "apksigner", "sign", "--ks", key, "--ks-pass", "env:ILLUGRAM_KEY_PASS",
                        "--v1-signing-enabled", "false", "--v2-signing-enabled", "true", "--v3-signing-enabled", "true",
                        "--v4-signing-enabled", "false", "--out", signed, aligned], check=True)
        subprocess.run([args.build_tools / "apksigner", "verify", signed], check=True)
        subprocess.run([args.build_tools / "zipalign", "-c", "-P", "16", "4", signed], check=True)
        old, new = contents(args.apk), contents(signed)
        require(old == new, "除签名外还有其他内容变化")
        os.link(signed, args.output)
    print(f"{len(new)} 个文件与验收包完全一致，仅更换签名")
    print(hashlib.sha256(args.output.read_bytes()).hexdigest(), args.output.name)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError) as error:
        sys.exit(f"正式包未生成，{error}")
