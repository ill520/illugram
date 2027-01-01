#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/core
javac --release 8 -encoding UTF-8 -d build/core core/src/org/fluxgram/core/*.java core/tests/*.java
for file in core/tests/*Test.java; do
  java -ea -cp build/core "$(basename "$file" .java)"
done
