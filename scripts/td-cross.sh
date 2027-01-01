#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${ANDROID_HOME:?Android SDK required}"
root="$(realpath "$1")"
ssl="$(realpath "$2")"
lib="$(realpath "$3")"
ndk="$ANDROID_HOME/ndk/27.2.12479018"
export PATH="$ANDROID_HOME/cmake/3.22.1/bin:$PATH"
test -e "$lib/libcrypto.a" && test -e "$lib/libssl.a"
out="$root/android-arm64"
precompile="$(realpath "$(dirname "$0")/td-pch.cmake")"
if [[ "${TD_PRECOMPILE:-1}" == 0 ]]; then precompile=""; fi
flags="-ffile-prefix-map=$root/src=/td -ffile-prefix-map=$ssl=/boringssl -ffile-prefix-map=$ndk=/ndk -g0 -fno-ident -ffunction-sections -fdata-sections"
cmake -G Ninja -S "$root/src/example/android" -B "$out" \
  -DCMAKE_PROJECT_TdAndroid_INCLUDE="$precompile" \
  -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_static \
  -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_C_FLAGS="$flags" -DCMAKE_CXX_FLAGS="$flags" \
  -DCMAKE_CXX_FLAGS_RELEASE="-Os -DNDEBUG" -DCMAKE_C_FLAGS_RELEASE="-Os -DNDEBUG" \
  -DTD_ANDROID_JSON_JAVA=ON -DOPENSSL_ROOT_DIR="$ssl" -DOPENSSL_INCLUDE_DIR="$ssl/include" \
  -DOPENSSL_SSL_LIBRARY="$lib/libssl.a" -DOPENSSL_CRYPTO_LIBRARY="$lib/libcrypto.a"
cmake --build "$out" --target tdjni --parallel "${JOBS:-2}"
so="$out/libtdjsonjava.so"
test -s "$so"
"$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf" -d -lW "$so" | grep -E 'LOAD |NEEDED|SONAME'
sha256sum "$so"
