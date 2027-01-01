#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Build TDLib's own Android JSON Java wrapper for a single ABI from pinned sources.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Android SDK required}"
jobs="${JOBS:-2}"
root="$(realpath -m "${TD_BUILD_DIR:-$PWD/build/td}")"
ndk="$ANDROID_HOME/ndk/27.2.12479018"
export PATH="$ANDROID_HOME/cmake/3.22.1/bin:$PATH"
tdpin=022d60202e446ad1287b9fb68e687c8a0760788b
sslpin=3dc4b63808921e914a3fb1fa61869abc3938781b
mkdir -p "$root"
for command in ninja gperf cmake git; do command -v "$command" >/dev/null; done
test -f "$ndk/build/cmake/android.toolchain.cmake"
checkout() {
  local url="$1" hash="$2" dir="$3" source="$3" stage="" extras
  if [[ ! -e "$dir" && ! -L "$dir" ]]; then
    stage=$(mktemp -d "$root/.${dir##*/}.XXXXXXXX")
    source="$stage/${dir##*/}"
    if ! git init --quiet "$source" ||
       ! git -C "$source" remote add origin "$url" ||
       ! git -C "$source" fetch --depth 1 origin "$hash" ||
       ! git -C "$source" checkout --detach "$hash"; then
      echo "依赖获取未完成，临时目录已保留在 $stage。请检查连接后重试。" >&2
      return 1
    fi
  fi
  if [[ -L "$source" || ! -e "$source/.git" ]] ||
     [[ "$(git -C "$source" rev-parse HEAD)" != "$hash" ]] ||
     ! git -C "$source" diff --exit-code --quiet HEAD -- ||
     ! extras=$(git -C "$source" ls-files --others --) || [[ -n "$extras" ]]; then
    echo "依赖目录不完整、版本不符或有本地改动，已保留 $source。请将 TD_BUILD_DIR 指向新的空目录后重试。" >&2
    return 1
  fi
  if ! {
    if [[ "$dir" == "$root/src" ]]; then
      cmp "$source/example/java/org/drinkless/tdlib/JsonClient.java" mobile/vendor/org/drinkless/tdlib/JsonClient.java &&
        cmp "$source/LICENSE_1_0.txt" mobile/third_party/tdlib/LICENSE_1_0.txt
    else
      cmp "$source/LICENSE" mobile/third_party/boringssl/LICENSE
    fi
  }; then
    echo "依赖与本地副本不一致，已保留 $source。请核对源码包并将 TD_BUILD_DIR 指向新的空目录后重试。" >&2
    return 1
  fi
  if [[ -n "$stage" ]]; then
    # POSIX mv -i 在输入结束时拒绝覆盖，但可能返回成功，因此还要检查源目录。
    if [[ -e "$dir" || -L "$dir" ]] || ! mv -i "$source" "$root/" </dev/null || [[ -e "$source" ]]; then
      echo "无法移入 $dir，已保留现有内容。请将 TD_BUILD_DIR 指向新的空目录后重试。" >&2
      return 1
    fi
    rmdir "$stage"
  fi
}
checkout https://github.com/tdlib/td.git "$tdpin" "$root/src"
checkout https://github.com/google/boringssl.git "$sslpin" "$root/boringssl"
cmake -G Ninja -S "$root/src/example/android" -B "$root/native" \
  -DTD_ANDROID_JSON_JAVA=ON -DTD_GENERATE_SOURCE_FILES=ON -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_CXX_FLAGS_RELEASE="-O1 -DNDEBUG" -DCMAKE_C_FLAGS_RELEASE="-O1 -DNDEBUG"
cmake --build "$root/native" --target prepare_cross_compiling --parallel "$jobs"
base=(-G Ninja -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake"
  -DCMAKE_BUILD_TYPE=Release -DANDROID_STL=c++_static -DANDROID_ABI=arm64-v8a)
flags="-ffile-prefix-map=$root/boringssl=/jni/third_party/boringssl -ffile-prefix-map=$ndk=/android-ndk -g0 -fno-ident"
cmake "${base[@]}" -S "$root/boringssl" -B "$root/crypto" -DANDROID_PLATFORM=android-21 \
  -DCMAKE_C_FLAGS="$flags" -DCMAKE_CXX_FLAGS="$flags" -DBUILD_SHARED_LIBS=OFF
cmake --build "$root/crypto" --target crypto ssl --parallel "$jobs"
"$PWD/scripts/td-cross.sh" "$root" "$root/boringssl" "$root/crypto"
