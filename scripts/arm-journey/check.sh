#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Only for a dedicated, offline emulator with our local mobile APK already installed.
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd)
root=${FLUXGRAM_ROOT:-$(cd "$here/../.." && pwd)}
out=${TD_JOURNEY_OUT:-$root/build/arm-journey}
app=$root/build/Fluxgram-TDLib-arm64.apk
testapk=$out/instrumentation.apk
target=org.fluxgram.mobile
runner=org.fluxgram.armjourney
die() { echo "$*" >&2; exit 2; }
usage() { die 'Usage: check.sh build | check.sh run emulator-NNNN EXPECTED_MOBILE_APK_SHA256'; }
case "${1:-}" in
    build) [[ $# == 1 ]] || usage ;;
    run) [[ $# == 3 && $2 =~ ^emulator-[0-9]+$ && $3 =~ ^[a-f0-9]{64}$ ]] || usage ;;
    *) usage ;;
esac
: "${ANDROID_HOME:?Android SDK platform 35 and build-tools required}"
bt=$ANDROID_HOME/build-tools/${BUILD_TOOLS:-35.0.0}
sdk=$ANDROID_HOME/platforms/android-35/android.jar
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=2"

build() {
    local work key=$root/build/mobile-debug.jks
    [[ -f "$key" ]] || die 'The existing mobile local-test signing key is required.'
    mkdir -p "$out"
    work=$(mktemp -d "$(realpath "$out")/test.XXXXXXXX")
    mkdir "$work"/{classes,dex}
    "$bt/aapt2" link -o "$work/base.apk" -I "$sdk" --manifest "$here/AndroidManifest.xml"
    javac --release 8 -encoding UTF-8 -classpath "$sdk" -d "$work/classes" "$here/OfflineJourney.java"
    jar cf "$work/test.jar" -C "$work/classes" .
    "$bt/d8" --min-api 24 --lib "$sdk" --output "$work/dex" "$work/test.jar"
    (cd "$work/dex" && zip -q -0 -X "$work/base.apk" classes.dex)
    "$bt/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
    "$bt/apksigner" sign --ks "$key" --ks-key-alias localtest --ks-pass pass:android \
        --out "$testapk" "$work/aligned.apk"
    "$bt/apksigner" verify "$testapk"
    [[ $(cert "$app") == "$(cert "$testapk")" ]] || die 'Unexpected test signer.'
    "$bt/dexdump" "$testapk" | sed -n "s/^ *Class descriptor *: '\(.*\)'$/\1/p" > "$work/defined"
    grep -Fxq 'Lorg/fluxgram/armjourney/OfflineJourney;' "$work/defined"
    if grep -Ev '^Lorg/fluxgram/armjourney/OfflineJourney(\$[^;]+)?;$' "$work/defined"; then
        die 'Unexpected DEX class.'
    fi
    echo "PASS test signer and DEX class origins"
    sha256sum "$testapk"
}

cert() {
    "$bt/apksigner" verify --print-certs "$1" |
        sed -n 's/^Signer #1 certificate SHA-256 digest: //p'
}
device() { "$ANDROID_HOME/platform-tools/adb" -s "$serial" "$@"; }
shell() { device shell "$@" | tr -d '\r'; }
offline() {
    [[ $(shell settings get global airplane_mode_on) == 1 ]] || die 'Airplane mode must be on.'
}
installed() {
    local path digest
    path=$(shell pm path "$1")
    [[ $path =~ ^package:/data/app/(~~[a-zA-Z0-9_+=~-]+/)?[a-zA-Z0-9_~+=.-]+/base\.apk$ ]] ||
        die "Expected one installed base APK for $1"
    digest=$(shell sha256sum "${path#package:}")
    [[ ${digest%% *} == "$2" ]] || die "Installed APK mismatch for $1"
    echo "PASS installed $1 SHA-256 $2"
}

if [[ $1 == build ]]; then build; exit 0; fi
serial=$2
expected=$3
[[ $(sha256sum "$app" | cut -c1-64) == "$expected" ]] || die 'Local mobile APK SHA-256 mismatch.'
meta=$("$bt/aapt" dump badging "$app" | sed -n '1p')
[[ $meta == "package: name='$target' versionCode='6' versionName='0.4.1-tdlib' "* ]] ||
    die 'Unexpected mobile package or version.'
echo "$meta"
signer=$(cert "$app")
[[ -n $signer && $(cert "$testapk") == "$signer" ]] || die 'Test APK and mobile APK need matching signatures.'
[[ $(shell getprop ro.kernel.qemu) == 1 || $(shell getprop ro.boot.qemu) == 1 ]] ||
    die 'Only Android emulators are accepted.'
[[ $(shell getprop sys.boot_completed) == 1 ]] || die 'Boot incomplete.'
offline
installed "$target" "$expected"
echo "PASS $serial booted in airplane mode"
# Never replace the target or an existing runner. Reuse an identical runner on a repeat run.
if [[ -z $(shell pm list packages "$runner") ]]; then
    device install -t "$testapk"
fi
installed "$runner" "$(sha256sum "$testapk" | cut -c1-64)"
offline
report=$(mktemp "$out/journey.XXXXXXXX")
timeout 30m "$ANDROID_HOME/platform-tools/adb" -s "$serial" shell am instrument -w -r \
    "$runner/.OfflineJourney" | stdbuf -o0 tr -d '\r' | tee "$report"
grep -Fxq 'INSTRUMENTATION_RESULT: status=PASS ARM_OFFLINE_JOURNEY' "$report"
grep -Fxq 'INSTRUMENTATION_CODE: -1' "$report"
