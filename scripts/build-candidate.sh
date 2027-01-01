#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-or-later
# 单架构精简构建，使用本机调试签名。设置 ILLUGRAM_RELEASE=1 时产出待正式签名的包，再交给 release-sign.py。
set -euo pipefail
repo="$(CDPATH= cd -P -- "${1:?Expected host directory}" && pwd -P)"
root="$(CDPATH= cd "$(dirname "$0")/.." && pwd -P)"
if [[ ! -f "$repo/API_KEYS" || ! -s "$repo/API_KEYS" || ! -r "$repo/API_KEYS" ]]; then
  echo 'Missing local API_KEYS file. Provide your own nonempty, readable identity file privately. See docs/native-build.md.' >&2
  exit 2
fi
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
BUILD_TOOLS="$(python3 -IB "$root/scripts/android_tools.py" --candidate)"
export BUILD_TOOLS
export ANDROID_SDK_ROOT="$ANDROID_HOME" ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018" JOBS="${JOBS:-2}"
export CARGO_BUILD_JOBS="$JOBS" CMAKE_BUILD_PARALLEL_LEVEL="$JOBS"
export PATH="$ANDROID_HOME/cmake/3.22.1/bin:$PATH"
python3 "$root/scripts/verify-privacy.py" "$repo" --installed --without-widgets
python3 "$root/scripts/verify-identity.py" "$repo"
python3 "$root/scripts/verify-native.py" "$repo" --inputs-only
verify=(--fetch-collection)
if [[ -n "${FLUX_COLLECTION_JAR:-}" ]]; then verify=(--collection-jar "$FLUX_COLLECTION_JAR"); fi
python3 "$root/scripts/verify-api/verify.py" "$repo" "${verify[@]}"
for tool in ninja cmake gperf meson; do
  command -v "$tool" >/dev/null || { echo "Missing $tool" >&2; exit 2; }
done
output="$root/build/candidate"
if [[ -n "${FLUX_CANDIDATE_RUN:-}" ]]; then
  if [[ ! "$FLUX_CANDIDATE_RUN" =~ ^[a-zA-Z0-9][a-zA-Z0-9._-]*$ ]]; then
    echo 'FLUX_CANDIDATE_RUN 须以字母或数字开头，只能包含字母、数字、点、下划线或短横线。' >&2
    exit 2
  fi
  output="$output-$FLUX_CANDIDATE_RUN"
fi
python3 - "$output" <<'PY'
from pathlib import Path
import sys

out = Path(sys.argv[1])
try:
    if out.parent.is_symlink() or out.is_symlink():
        sys.exit("请使用本机构建目录，构建和候选目录都不能是符号链接。")
    out.mkdir(parents=True, exist_ok=True)
    if any(out.iterdir()):
        sys.exit("候选目录已有内容，请使用新的 FLUX_CANDIDATE_RUN。")
    # Reserve the first report exclusively. It stays in place even after publication.
    (out / "runtime-dependencies.txt").touch(exist_ok=False)
except OSError as error:
    sys.exit(f"无法预留候选目录（{error.strerror}），请检查访问权限或更换 FLUX_CANDIDATE_RUN。")
PY
printf '本次候选目录 %s\n' "$output" >&2
export FLUX_RUNTIME_EVIDENCE="$output/runtime-selected.json"
cd "$repo"
args=(--console=plain --max-workers="$JOBS" --no-parallel --no-daemon
  -I "$root/scripts/runtime-selected.gradle" -I "$root/scripts/media-ndk.gradle" -I "$root/scripts/bounded-native.gradle" -PMG_BUILD_TAG=13.4.6.0.3
  -Dorg.gradle.jvmargs="-Xmx5300m -XX:MaxMetaspaceSize=1408m -XX:ActiveProcessorCount=3"
  -Pkotlin.compiler.execution.strategy=in-process)
case "${ILLGRAM_DEVICE_TEST:-0}" in
  0) ;;
  1) args+=(-I "$root/scripts/device-test.gradle") ;;
  *) echo 'ILLGRAM_DEVICE_TEST 只能设为 0 或 1。' >&2; exit 2 ;;
esac
case "${ILLUGRAM_RELEASE:-0}" in
  0) ;;
  1) if [[ "${ILLGRAM_DEVICE_TEST:-0}" != 1 || -n "${ILLGRAM_TEST_ASSETS:-}" ]]; then
       echo '正式包须同时设置 ILLGRAM_DEVICE_TEST=1，且不能带测试证书。' >&2
       exit 2
     fi ;;
  *) echo 'ILLUGRAM_RELEASE 只能设为 0 或 1。' >&2; exit 2 ;;
esac
if [[ "${ILLGRAM_OFFLINE_BUILD:-0}" = 1 ]]; then args+=(--offline); fi
python3 -IB "$root/tools/airport-engine/build.py" --output "$output/airport-engine"
args+=(-I "$root/tools/airport-engine/attach.gradle" "-PillAirportDir=$output/airport-engine")
./gradlew "${args[@]}" :TMessagesProj_App:dependencies --configuration afatFdArm64DebugRuntimeClasspath :TMessagesProj_App:fluxRuntimeInventory \
  > "$output/runtime-dependencies.txt"
if grep -Eq ' FAILED($| )' "$output/runtime-dependencies.txt"; then
  echo "Runtime dependency unresolved. See $output/runtime-dependencies.txt." >&2
  exit 1
fi
python3 "$root/scripts/runtime-inventory.py" "$output/runtime-dependencies.txt" --repo "$repo" > "$output/runtime-inventory.json"
python3 "$root/scripts/runtime-proof.py" "$output/runtime-inventory.json" "$FLUX_RUNTIME_EVIDENCE" > "$output/runtime-proof-before.json"
./gradlew "${args[@]}" :TMessagesProj_App:assembleAfatFdArm64Debug
python3 -IB "$root/scripts/prompt_overlay.py" "$repo"
apk="$(find TMessagesProj_App/build/outputs/apk -name 'afatFdArm64.apk' -path '*/debug/*' -type f -print0 |
  python3 -c '
import sys
paths = sys.stdin.buffer.read().split(b"\0")[:-1]
if len(paths) != 1:
    raise SystemExit(f"Expected one ARM64 debug APK. Found {len(paths)}.")
sys.stdout.buffer.write(paths[0])
')"
python3 -IB "$root/tools/airport-engine/build.py" --output "$output/airport-engine" --verify-apk "$apk" > "$output/airport-proof.json"
audit="$output/client-audit.json"
python3 "$root/scripts/audit-apk.py" "$apk" --profile client --source "$repo" > "$audit"
python3 - "$audit" <<'PY'
import json, os, sys
report=json.load(open(sys.argv[1]))
if report['package']!='org.illugram.client'+('' if os.environ.get('ILLUGRAM_RELEASE')=='1' else '.beta') or not report['fluxgram_activity']:
    raise SystemExit("Unexpected client identity or missing Fluxgram activity")
if (report['manifest_push_markers'] or report['embedded_archives'] or not report['elf_16k_checked']
        or not all(p.startswith('lib/arm64-v8a/') for p in report['native_libraries'])
        or any(report['class_prefix_counts'].get(package) for package in
        ('com.google.android.gms','com.google.firebase','com.google.mlkit','com.google.android.play',
         'com.android.billingclient','com.google.android.recaptcha','com.huawei.hms',
         'org.unifiedpush.android.embedded_fcm_distributor'))):
    raise SystemExit("Review ABI or unexpected dependencies")
PY
python3 "$root/scripts/verify_abi.py" "$apk" > "$output/host-api24.json"
python3 "$root/scripts/verify-nowidget.py" "$apk" --source "$repo" > "$output/nowidget.json"
python3 "$root/scripts/verify-native.py" "$repo" --apk "$apk" > "$output/linked.json"
python3 "$root/scripts/host-licenses.py" "$repo" --without-widgets --apk "$apk" > "$output/licenses.json"
python3 "$root/scripts/runtime-proof.py" "$output/runtime-inventory.json" "$FLUX_RUNTIME_EVIDENCE" --apk "$apk" > "$output/runtime-proof.json"
python3 "$root/scripts/verify-media.py" TMessagesProj_Modules/fluxmp4/build/libs/fluxmp4.jar --apk "$apk" > "$output/media.json"
if [[ "${ILLGRAM_DEVICE_TEST:-0}" = 1 ]]; then
  python3 "$root/scripts/verify-device-client.py" "$apk" "$audit" > "$output/device-client.json"
  python3 "$root/scripts/verify-login.py" "$apk" "$repo" > "$output/login-resources.json"
fi
python3 "$root/scripts/host_notices.py" --repo "$repo" --apk "$apk" > "$output/notices.json"
if [[ "${ILLGRAM_DEVICE_TEST:-0}" = 1 ]]; then
  python3 "$root/scripts/finalize-candidate.py" "$apk" "$output" --device-test
else
  python3 "$root/scripts/finalize-candidate.py" "$apk" "$output"
fi
