#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

# Plain JVM tests. GRADLE may point to the executable wrapper of an upstream checkout.
runner="${GRADLE:-gradle}"
if ! command -v "$runner" >/dev/null; then
    echo "Set GRADLE to an absolute path to gradlew, or install Gradle 9.x." >&2
    exit 2
fi
out="${UI_TEST_BUILD_DIR:-$PWD/build/ui}"
mkdir -p "$out"
out="$(cd "$out" && pwd -P)"
exec "$runner" -p "$PWD/tools" --project-cache-dir "$out/gradle-cache" \
    -PuiBuildDir="$out" --max-workers=3 --console=plain test --rerun "$@"
