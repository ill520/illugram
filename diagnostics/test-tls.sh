#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-or-later
set -euo pipefail
cd "$(dirname "$0")"
umask 077
d="$(mktemp -d)"
trap 'unlink "$d/fixture.p12" 2>/dev/null || true' EXIT
keytool -genkeypair -keystore "$d/fixture.p12" -storetype PKCS12 -alias fixture -keyalg RSA \
  -storepass test-only -keypass test-only -validity 1 -dname CN=localhost -ext SAN=dns:localhost
javac --add-modules jdk.httpserver -d "$d" src/org/fluxgram/diagnostics/Probe.java fixtures/TlsCheck.java
python3 ../scripts/run-limited.py 60 java --add-modules jdk.httpserver -cp "$d" org.fluxgram.diagnostics.TlsCheck "$d/fixture.p12"
