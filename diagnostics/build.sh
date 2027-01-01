#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-or-later
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Android SDK 35 required}"
platform="${FLUXGRAM_PLATFORM:-35}"
sdk="$ANDROID_HOME/platforms/android-$platform/android.jar"
if [[ ! "$platform" =~ ^[0-9]+$ || "$platform" -lt 35 || ! -r "$sdk" ]]; then
  echo "缺少编译平台。请安装 Android SDK 35，或设置 FLUXGRAM_PLATFORM 为已安装的较新平台编号。" >&2
  exit 2
fi
bt="$ANDROID_HOME/build-tools/${BUILD_TOOLS:-35.0.0}"
build="$PWD/build"
dest=""
diagnostic_output() {
  # 签名验证前后分别检查路径，发布时始终使用同一已打开的目录。
  python3 -IB - "$@" <<'PY'
import hashlib
import os
from pathlib import Path
import re
import secrets
import sys

def publish(directory, name, source, expected):
    temporary = ".diagnostic-" + secrets.token_hex(12)
    flags = os.O_CREAT | os.O_EXCL | os.O_WRONLY
    fd = os.open(temporary, flags, 0o600, dir_fd=directory)
    try:
        digest = hashlib.sha256()
        with os.fdopen(fd, "wb") as target, open(source, "rb") as apk:
            for chunk in iter(lambda: apk.read(1024 * 1024), b""):
                digest.update(chunk)
                target.write(chunk)
            target.flush()
            os.fsync(target.fileno())
        if digest.hexdigest() != expected:
            raise SystemExit("诊断 APK 的 SHA-256 已变化，请重新验证。")
        # 仅在目标目录内创建硬链接，原子发布且不覆盖其他构建。
        os.link(temporary, name, src_dir_fd=directory, dst_dir_fd=directory)
    finally:
        os.unlink(temporary, dir_fd=directory)

source, path, expected = sys.argv[1:]
dest = Path(path)
if (not dest.is_absolute() or ".." in dest.parts or "\n" in path or "\r" in path
        or not re.fullmatch(r"[\w-][\w. -]*\.apk", dest.name)):
    raise SystemExit("请为诊断 APK 指定绝对路径，文件名不能为空且须以 .apk 结尾。")
try:
    flags = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW
    directory = os.open(dest.anchor, flags)
    try:
        for part in dest.parent.parts[1:]:
            child = os.open(part, flags, dir_fd=directory)
            os.close(directory)
            directory = child
        try:
            os.stat(dest.name, dir_fd=directory, follow_symlinks=False)
        except FileNotFoundError:
            if source:
                publish(directory, dest.name, source, expected)
        else:
            raise FileExistsError
    finally:
        os.close(directory)
except FileExistsError:
    raise SystemExit("诊断 APK 目标已存在，请更换文件名。") from None
except OSError:
    raise SystemExit("无法保存诊断 APK，请使用无符号链接且支持硬链接的现有可写目录。") from None
PY
}
if [[ -n "${FLUXGRAM_DIAGNOSTICS_APK+x}" ]]; then
  dest="$FLUXGRAM_DIAGNOSTICS_APK"
  diagnostic_output "" "$dest" "" || exit 2
fi
mkdir -p "$build"
stage="$(mktemp -d "$build/stage.XXXXXXXX")"
mkdir -p "$stage"/{classes,dex,assets/licenses}
cp ../LICENSE "$stage/assets/licenses/GPL-2.txt"
"$bt/aapt2" compile --dir res -o "$stage/res.zip"
"$bt/aapt2" link --manifest AndroidManifest.xml -I "$sdk" -A "$stage/assets" -o "$stage/app.apk" "$stage/res.zip"
find src -name '*.java' | LC_ALL=C sort > "$stage/inputs"
javac --release 8 -encoding UTF-8 -Xlint:-options -classpath "$sdk" -d "$stage/classes" @"$stage/inputs"
jar cf "$stage/app.jar" -C "$stage/classes" .
"$bt/d8" --release --min-api 24 --lib "$sdk" --output "$stage/dex" "$stage/app.jar"
(cd "$stage/dex"; zip -q -0 -X "$stage/app.apk" classes.dex)
"$bt/zipalign" -f 4 "$stage/app.apk" "$stage/aligned.apk"
key="$build/diagnostics-local.jks"
if [[ ! -e "$key" ]]; then
  (umask 077; keytool -genkeypair -keystore "$key" -keyalg RSA -keysize 2048 -validity 3650 -alias localdiag \
    -storepass android -keypass android -dname 'CN=Fluxgram Network Diagnostic Local Test')
fi
if [[ -n "$dest" ]]; then
  # Keep the original signing key and isolate only this invocation's output.
  build="$stage"
fi
apk="$build/Fluxgram-network.apk"
"$bt/apksigner" sign --ks "$key" --ks-key-alias localdiag --ks-pass pass:android --out "$apk" "$stage/aligned.apk"
"$bt/apksigner" verify --verbose --print-certs "$apk"
"$bt/zipalign" -c 4 "$apk"
"$bt/aapt" dump permissions "$apk"
if [[ -n "$dest" ]]; then
  # Calculate the digest before publishing. A failed calculation leaves no target.
  diagnostic_digest() {
    if command -v sha256sum >/dev/null; then sha256sum; else shasum -a 256; fi
  }
  if ! digest=$(diagnostic_digest < "$apk") || [[ ! "${digest%% *}" =~ ^[0-9a-f]{64}$ ]]; then
    echo "无法计算诊断 APK 的 SHA-256，请检查摘要工具并重试。" >&2
    exit 1
  fi
  diagnostic_output "$apk" "$dest" "${digest%% *}"
  printf '%s  %s\n' "${digest%% *}" "$dest"
  exit 0
fi
if command -v sha256sum >/dev/null; then sha256sum "$apk"; else shasum -a 256 "$apk"; fi
