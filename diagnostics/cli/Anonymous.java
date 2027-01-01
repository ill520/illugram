// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import java.time.Instant;
import java.util.Arrays;
import javax.net.ssl.HttpsURLConnection;

/** One exact endpoint per invocation. The runner doesn't read credentials, personal files or chat. */
public final class Anonymous {
  public static void main(String[] a) throws Exception {
    if (a.length != 2 || !"--confirm-anonymous".equals(a[0])) {
      usage();
      return;
    }
    Probe.Site s;
    try { s=Probe.Site.valueOf(a[1]); }
    catch (IllegalArgumentException invalid) {
      usage();
      return;
    }
    long now=System.nanoTime();
    System.out.println("started_utc="+Instant.now()+" endpoint="+s.address);
    Probe.Result r=new Probe().run(s);
    boolean suite=negotiatedSuite(r.cipher);
    System.out.println("local_dns_resolved="+r.resolved+" cipher="+(suite?r.cipher:"")+" http="+r.status+
          " outcome="+r.outcome+" tls_reason="+r.tlsReason+" body_bytes_read="+r.bodyBytesRead
          +" duration_ms="+((System.nanoTime()-now)/1000000L));
    if (r.payload!=null) {
      // Body not logged. This command checks transport only. Catalog parsing is Android-side.
      Arrays.fill(r.payload,(byte)0);
    }
    if(!suite || !receivedResponse(r)) System.exit(2);
  }
  private static boolean negotiatedSuite(String cipher) {
    if (cipher==null || cipher.isEmpty() || cipher.contains("_NULL_") ||
        cipher.contains("_anon_") || cipher.endsWith("_SCSV")) return false;
    return Arrays.asList(HttpsURLConnection.getDefaultSSLSocketFactory().getSupportedCipherSuites())
        .contains(cipher);
  }
  // 401 and 503 confirm a response only. A subsequent read failure still fails the probe.
  private static boolean receivedResponse(Probe.Result r) {
    if (r.status<100 || r.status>599 || r.tlsReason!=Probe.TlsReason.NONE) return false;
    switch (r.outcome) {
      case READY: case WEBSITE: case STATUS_ONLY: case AUTH_REQUIRED: case REFUSED:
      case LIMITED: case REDIRECT_BLOCKED: case NOT_MODIFIED: case NOT_AVAILABLE:
      case INVALID_CONTENT: case TOO_LARGE:
        return true;
      default:
        return false;
    }
  }
  private static void usage() {
    System.err.println("请选择单次匿名检测目标。用法为 --confirm-anonymous ROUTER|OPENAI|ANTHROPIC|TELEGRAM");
    System.exit(2);
  }
}
