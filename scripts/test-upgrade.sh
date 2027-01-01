#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-or-later
# Local Android PackageManager checks through 0.6.0. Only a newly created AOSP test emulator.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Android SDK required}"
bt="$ANDROID_HOME/build-tools/${BUILD_TOOLS:-35.0.0}"
sdk="$ANDROID_HOME/platforms/android-35/android.jar"
package=org.fluxgram.preview
here="${FLUXGRAM_UPGRADE_DIR:-$PWD/build/upgrade-check}"
key="$PWD/build/preview-debug.jks"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=1"
mkdir -p "$here"

build() {
    local out
    out=$(mktemp -d "$here/test.XXXXXXXX")
    mkdir -p "$out"/{api,test,dex,assets}
    cp examples/sample.json "$out/assets/"
    "$bt/aapt2" link -o "$out/base.apk" -I "$sdk" --manifest tools/upgrade/AndroidManifest.xml -0 json -A "$out/assets"
    find core/src android/src preview/src -name '*.java' > "$out/inputs"
    javac -encoding UTF-8 --release 8 -classpath "$sdk" -d "$out/api" @"$out/inputs"
    javac -encoding UTF-8 --release 8 -classpath "$sdk:$out/api" -d "$out/test" tools/upgrade/*.java
    jar cf "$out/test.jar" -C "$out/test" .
    "$bt/d8" --min-api 23 --lib "$sdk" --classpath "$out/api" --output "$out/dex" "$out/test.jar"
    (cd "$out/dex" && zip -q -0 -X "$out/base.apk" classes.dex)
    "$bt/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"
    test -s "$key" || { echo "Build and sign both demo APKs locally with the same test key first." >&2; return 2; }
    "$bt/apksigner" sign --ks "$key" --ks-key-alias demo --ks-pass pass:android \
        --out "$here/instrumentation.apk" "$out/aligned.apk"
    "$bt/apksigner" verify "$here/instrumentation.apk"
    echo "PASS test-only instrumentation built outside both applications"
}

cert() {
    "$bt/apksigner" verify --print-certs "$1" |
        sed -n 's/^Signer #1 certificate SHA-256 digest: //p'
}

version() {
    local marks
    marks=$("$bt/aapt" dump badging "$1" | sed -n '1p')
    [[ "$marks" == "package: name='$package' versionCode='$2' versionName='$3-offline' "* ]] ||
        { echo "Unexpected application or version" >&2; return 1; }
    sha256sum "$1" | cut -c1-64
    echo "$marks"
}

serial="${ANDROID_SERIAL:-}"
device() { "$ANDROID_HOME/platform-tools/adb" -s "$serial" "$@"; }
phase() {
    local result
    result=$(device shell am instrument -w -r -e phase "$1" org.fluxgram.upgrade/.UpgradeCheck)
    printf '%s\n' "$result"
    grep -Fq "PASS UPGRADE_$1" <<<"$result"
    grep -Fq 'INSTRUMENTATION_CODE: -1' <<<"$result"
}

# Running the installer is deliberately separate. Neither uninstall nor clear is used.
case "${1:-}" in
    build) build; exit ;;
    run|patch|console|modules) test "$#" = 3 ;;
    *) echo 'Usage: test-upgrade.sh build | run 0.3.0.apk 0.4.0.apk | patch 0.4.0.apk 0.4.1.apk | console 0.4.1.apk 0.5.0.apk | modules 0.5.0.apk 0.6.0.apk' >&2; exit 2 ;;
esac
old="$(realpath "$2")"; new="$(realpath "$3")"
if [[ "$1" == modules ]]; then
    version "$old" 7 0.5.0
    version "$new" 8 0.6.0
elif [[ "$1" == console ]]; then
    version "$old" 6 0.4.1
    version "$new" 7 0.5.0
elif [[ "$1" == patch ]]; then
    version "$old" 5 0.4.0
    version "$new" 6 0.4.1
else
    version "$old" 4 0.3.0
    version "$new" 5 0.4.0
fi
signer="$(cert "$old")"
[[ -n "$signer" && "$(cert "$new")" == "$signer" && "$(cert "$here/instrumentation.apk")" == "$signer" ]]
echo "PASS matching signer SHA-256 $signer"
[[ "$serial" == emulator-[0-9]* && "$(device shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(device shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]
installed_matches() {
    local path
    path="$(device shell pm path "$package" | tr -d '\r' | sed -n 's/^package://p')"
    [[ "$path" == /data/app/*/base.apk && "$path" != *$'\n'* ]]
    device exec-out cat "$path" | cmp - "$1"
    echo "PASS installed bytes match $(basename "$1")"
}
if [[ "$1" == patch ]]; then
    installed_matches "$old"
    device install -r "$here/instrumentation.apk"
    first="$(device shell dumpsys package "$package" | sed -n 's/^[ ]*userId=//p' | head -n1)"
    [[ -n "$first" ]]
    device install -r "$new"
    installed_matches "$new"
    second="$(device shell dumpsys package "$package" | sed -n 's/^[ ]*userId=//p' | head -n1)"
    [[ "$first" == "$second" ]]
    echo "PASS same application uid $second"
    phase patch
    device shell am force-stop "$package"
    phase patchrestart
    echo "PASS replace-in-place and fresh process, no uninstall or clear"
    exit
fi
for name in org.fluxgram.preview org.fluxgram.upgrade; do
    existing="$(device shell pm list packages "$name")"
    [[ -z "$existing" ]] || { echo 'A fresh disposable emulator is required.' >&2; exit 2; }
done
echo "Isolated emulator $serial"
device shell getprop ro.build.fingerprint
device install "$old"
device install "$here/instrumentation.apk"
first="$(device shell dumpsys package "$package" | sed -n 's/^[ ]*userId=//p' | head -n1)"
[[ -n "$first" ]]
echo "Initial application uid $first"
if [[ "$1" == modules ]]; then
    installed_matches "$old"
    phase modseed
elif [[ "$1" == console ]]; then
    installed_matches "$old"
    phase consoleseed
else
    phase seed
fi
device install -r "$new"
second="$(device shell dumpsys package "$package" | sed -n 's/^[ ]*userId=//p' | head -n1)"
[[ "$first" == "$second" ]]
echo "PASS same application uid $second"
if [[ "$1" == modules ]]; then
    installed_matches "$new"
    phase modverify
    device shell am force-stop "$package"
    phase modrestart
    device shell am force-stop "$package"
    phase modsettings
elif [[ "$1" == console ]]; then
    installed_matches "$new"
    phase consoleverify
    device shell am force-stop "$package"
    phase consolerestart
    device shell am force-stop "$package"
    phase consolesettings
else
    phase verify
    device shell am force-stop "$package"
    phase restart
fi
echo "PASS replace-in-place and fresh process, no uninstall or clear"
