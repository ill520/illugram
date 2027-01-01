#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Offline JDK 21 replay of the real CLI and Probe with synthetic DNS and HTTPS."""
from pathlib import Path
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
SUITE = "TLS_AES_128_GCM_SHA256"
CONFIRMED = ("--confirm-anonymous", "ROUTER")


def check(label, code, outcome, status=200, cipher=SUITE, fault="none", args=CONFIRMED):
    run = subprocess.run([
        "java", "-XX:-UsePerfData", "-Djava.io.tmpdir=.", "-Djdk.net.hosts.file=hosts",
        "-cp", ".", "org.fluxgram.diagnostics.AnonymousReplay",
        str(status), cipher, fault, *args,
    ], cwd=root, capture_output=True, text=True, timeout=20)
    output = run.stdout + run.stderr
    if (run.returncode != code or output.count("fixture_https=true") != int(bool(outcome))
            or (outcome and f"http={status} outcome={outcome} " not in output)
            or (fault in ("handshake", "certificate") and "tls_reason=CERT_EXPIRED " not in output)
            or "MUST_NOT_ECHO" in output):
        raise AssertionError(f"{label} exit={run.returncode} {output}")
    print(f"PASS {label} exit={run.returncode} outcome={outcome or 'usage'}")


with tempfile.TemporaryDirectory() as root:
    Path(root, "hosts").write_text("127.0.0.1 openrouter.ai\n", encoding="ascii")
    subprocess.run([
        "javac", "-J-XX:-UsePerfData", "-J-Djava.io.tmpdir=.", "--release", "8",
        "-encoding", "UTF-8", "-d", ".", HERE.parent / "src/org/fluxgram/diagnostics/Probe.java",
        HERE.parent / "cli/Anonymous.java", HERE / "AnonymousReplay.java",
    ], cwd=root, check=True, timeout=30)
    for status in (-1, 0, 99, 600):
        check(f"HTTP {status}", 2, "NOT_AVAILABLE", status)
    for status in (100, 503, 599):
        check(f"HTTP {status}", 0, "NOT_AVAILABLE", status)
    check("HTTP 200", 0, "READY")
    check("HTTP 401", 0, "AUTH_REQUIRED", 401)
    for cipher in ("null", "", " ", "SSL_NULL_WITH_NULL_NULL", "TLS_EMPTY_RENEGOTIATION_INFO_SCSV",
                   "TLS_MUST_NOT_ECHO"):
        check(f"invalid suite {cipher!r}", 2, "READY", cipher=cipher)
    check("timeout after headers", 2, "TIMEOUT", fault="timeout")
    check("read error after headers", 2, "NETWORK_FAILED", fault="read")
    check("certificate error after headers", 2, "TLS_FAILED", fault="certificate")
    check("certificate error at handshake", 2, "TLS_FAILED", 0, fault="handshake")
    check("no confirmation", 2, None, args=())
    check("invalid target", 2, None, args=("--confirm-anonymous", "MUST_NOT_ECHO"))
