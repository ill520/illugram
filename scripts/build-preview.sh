#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Install Android SDK platforms android-35 and build-tools 35.0.0}"
buildtools="$ANDROID_HOME/build-tools/${BUILD_TOOLS:-35.0.0}"
platform="${FLUXGRAM_PLATFORM:-35}"
jarfile="$ANDROID_HOME/platforms/android-$platform/android.jar"
if [[ ! "$platform" =~ ^[0-9]+$ || "$platform" -lt 35 || ! -r "$jarfile" ]]; then
  echo "缺少编译平台。请安装 Android SDK 35，或设置 FLUXGRAM_PLATFORM 为已安装的较新平台编号。" >&2
  exit 2
fi
mkdir -p build
out="$(mktemp -d "$PWD/build/preview.XXXXXX")"
mkdir -p "$out"/{classes,dex,assets/licenses}
cp third_party/netgram/LICENSE "$out/assets/licenses/netgram.txt"
cp third_party/tg-digest/LICENSE "$out/assets/licenses/tg-digest.txt"
cp LICENSE "$out/assets/licenses/GPL-2.txt"
"$buildtools/aapt2" compile --dir preview/res -o "$out/res.zip"
"$buildtools/aapt2" link -o "$out/base.apk" -I "$jarfile" --manifest preview/AndroidManifest.xml -A "$out/assets" "$out/res.zip"
find core/src android/src preview/src -name '*.java' > "$out/inputs"
javac -J-XX:TieredStopAtLevel=1 -J-XX:ActiveProcessorCount=2 -encoding UTF-8 --release 8 -classpath "$jarfile" -d "$out/classes" @"$out/inputs"
jar cf "$out/classes.jar" -C "$out/classes" .
"$buildtools/d8" --release --min-api 23 --lib "$jarfile" --output "$out/dex" "$out/classes.jar"
(cd "$out/dex"; zip -q -0 -X "$out/base.apk" classes.dex)
"$buildtools/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"
key="$PWD/build/preview-debug.jks"
if [[ ! -e "$key" ]]; then
  keytool -genkeypair -keystore "$key" -keyalg RSA -keysize 2048 -validity 3650 -alias demo \
    -storepass android -keypass android -dname 'CN=Fluxgram Offline Local Test'
fi
apk="${FLUXGRAM_PREVIEW_APK:-$PWD/build/Fluxgram-offline.apk}"
mkdir -p "$(dirname "$apk")"
"$buildtools/apksigner" sign --ks "$key" --ks-key-alias demo --ks-pass pass:android --out "$apk" "$out/aligned.apk"
"$buildtools/apksigner" verify --verbose "$apk"
"$buildtools/zipalign" -c 4 "$apk"
"$buildtools/aapt2" dump badging "$apk" | sed -n "1,14p"
if command -v sha256sum >/dev/null; then sha256sum "$apk"; else shasum -a 256 "$apk"; fi
