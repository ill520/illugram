#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
if [[ $# != 3 ]]; then
  echo "Usage: compare.sh original-isoparser-1.0.6.jar aspectjrt-1.8.2.jar port.jar" >&2
  exit 2
fi
old="$(realpath "$1")"
aspect="$(realpath "$2")"
port="$(realpath "$3")"
test "$(sha256sum "$old" | cut -d' ' -f1)" = 3d7912f831364448fa1e5ba295edda94b4f33dd2cd54f1e8ad77027bb9f7313b
test "$(sha256sum "$aspect" | cut -d' ' -f1)" = c7964f00c3d3889c5223e8fcb7476610c59453c86bccc68ef493a56d171bf655
here="$(dirname "$(realpath "$0")")"
mkdir -p "$here/../../build/mp4"
dir="$(mktemp -d "$here/../../build/mp4/check.XXXXXX")"
cd "$dir"
mkdir input original port classes
ff=(-hide_banner -loglevel error -nostdin -filter_threads 1 -filter_complex_threads 1)
ffmpeg "${ff[@]}" -f lavfi -i "testsrc2=size=160x90:rate=12:duration=1" \
  -f lavfi -i "sine=frequency=440:sample_rate=44100:duration=1" \
  -c:v libx264 -threads:v 1 -preset ultrafast -pix_fmt yuv420p -c:a aac -threads:a 1 input/movie.mp4
ffmpeg "${ff[@]}" -i input/movie.mp4 -c copy -movflags +faststart input/fast.mp4
ffmpeg "${ff[@]}" -i input/movie.mp4 -an -c copy input/video.mp4
ffmpeg "${ff[@]}" -i input/movie.mp4 -vn -c copy input/sound.m4a
javac -proc:none -classpath "$old" -d classes "$here/Mp4Compatibility.java"
java -classpath "classes:$old:$aspect" Mp4Compatibility input original > original.txt
java -classpath "classes:$port" Mp4Compatibility input port > port.txt
diff -u original.txt port.txt
cat port.txt
for file in movie.mp4 fast.mp4 video.mp4 sound.m4a; do
  cmp "original/$file" "port/$file"
  ffmpeg "${ff[@]}" -xerror -threads 1 -i "port/$file" -f null -
  sha256sum "port/$file"
done
echo "PASS identical original and source port output. All four rewritten files decoded."
