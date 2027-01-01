#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Build a local TDLib integration proof. No network keys, no app-store upload.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Install Android SDK platform 35, build-tools 35 and NDK r27c}"
bt="$ANDROID_HOME/build-tools/${BUILD_TOOLS:-35.0.0}"
jarfile="$ANDROID_HOME/platforms/android-35/android.jar"
tdroot="$(realpath -m "${TD_BUILD_DIR:-$PWD/build/td}")"
so="$tdroot/android-arm64/libtdjsonjava.so"
if [[ ! -s "$so" ]]; then
  ./scripts/td-native.sh
fi
test "$(git -C "$tdroot/src" rev-parse HEAD)" = 022d60202e446ad1287b9fb68e687c8a0760788b
git -C "$tdroot/src" diff --exit-code --quiet HEAD --
cmp "$tdroot/src/example/java/org/drinkless/tdlib/JsonClient.java" mobile/vendor/org/drinkless/tdlib/JsonClient.java
mkdir -p build
out="$(mktemp -d "$PWD/build/td-app.XXXXXX")"
mkdir -p "$out"/{classes,dex/lib/arm64-v8a,assets/fluxgram}
for project in netgram tg-digest; do
  mkdir "$out/assets/fluxgram/$project"
  cp "third_party/$project/LICENSE" "$out/assets/fluxgram/$project/"
done
cp mobile/LICENSE "$out/assets/fluxgram/GPL-3.txt"
cp -R mobile/third_party/. "$out/assets/fluxgram/"
cp "$so" "$out/dex/lib/arm64-v8a/"
"$bt/aapt2" compile --dir preview/res -o "$out/res.zip"
"$bt/aapt2" link -o "$out/base.apk" -I "$jarfile" --manifest mobile/AndroidManifest.xml -A "$out/assets" "$out/res.zip"
find core/src android/src preview/src mobile/src mobile/vendor -name '*.java' | LC_ALL=C sort > "$out/inputs"
javac -J-XX:TieredStopAtLevel=1 -J-XX:ActiveProcessorCount=2 -encoding UTF-8 --release 8 \
  -classpath "$jarfile" -d "$out/classes" @"$out/inputs"
jar cf "$out/classes.jar" -C "$out/classes" .
"$bt/d8" --release --min-api 24 --lib "$jarfile" --output "$out/dex" "$out/classes.jar"
(cd "$out/dex"; zip -q -0 -X "$out/base.apk" classes.dex lib/arm64-v8a/libtdjsonjava.so)
"$bt/zipalign" -f -P 16 4 "$out/base.apk" "$out/aligned.apk"
key="$PWD/build/mobile-debug.jks"
if [[ ! -e "$key" ]]; then
  keytool -genkeypair -keystore "$key" -keyalg RSA -keysize 2048 -validity 3650 -alias localtest \
    -storepass android -keypass android -dname 'CN=Fluxgram TDLib Local Test'
fi
apk="$PWD/build/Fluxgram-TDLib-arm64.apk"
"$bt/apksigner" sign --ks "$key" --ks-key-alias localtest --ks-pass pass:android --out "$apk" "$out/aligned.apk"
"$bt/apksigner" verify --verbose "$apk"
"$bt/zipalign" -c -P 16 4 "$apk"
BUILD_TOOLS="${bt##*/}" python3 scripts/audit-apk.py "$apk" --profile client > build/td-audit.json
python3 scripts/verify-td.py "$apk" "$so" > build/td-verify.json
cat build/td-verify.json
sha256sum "$apk"
