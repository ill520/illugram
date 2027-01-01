#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-or-later
set -euo pipefail
cd "$(dirname "$0")"
dest="$(mktemp -d)"
javac --release 8 -d "$dest" src/org/fluxgram/diagnostics/Probe.java cli/Anonymous.java
python3 ../scripts/run-limited.py 34 java -cp "$dest" org.fluxgram.diagnostics.Anonymous "$@"

