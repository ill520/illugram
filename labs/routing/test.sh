#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
classes=$(mktemp -d)
trap 'rm -rf -- "$classes"' EXIT
javac --release 8 -encoding UTF-8 -Xlint:all,-options -Werror -d "$classes" \
    src/org/fluxgram/lab/routing/ManualRoutingLab.java tests/ManualRoutingLabTest.java
java -ea -cp "$classes" org.fluxgram.lab.routing.ManualRoutingLabTest
