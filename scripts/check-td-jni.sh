#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Run only on the team's own build, after verifying its signature and native library.
set -euo pipefail
cd "$(dirname "$0")/.."
apk="${1:-$PWD/build/Fluxgram-TDLib-arm64.apk}"
native="${TD_BUILD_DIR:-$PWD/build/td}/android-arm64/libtdjsonjava.so"
python3 scripts/verify-td.py "$apk" "$native" >/dev/null
work="$PWD/build/native-check"
mkdir -p "$work"
unzip -p "$apk" lib/arm64-v8a/libtdjsonjava.so > "$work/libtdjsonjava.so"
cmp "$work/libtdjsonjava.so" "$native"
sha256sum "$work/libtdjsonjava.so"
"${GRADLE:-gradle}" -p scripts/jni --project-cache-dir "$work/cache" --max-workers=1 --console=plain smoke "${@:2}"
