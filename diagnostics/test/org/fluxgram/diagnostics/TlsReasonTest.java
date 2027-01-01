// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import static org.junit.Assert.*;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLProtocolException;
import org.fluxgram.diagnostics.Probe.TlsReason;
import org.junit.Test;

public final class TlsReasonTest {
  private static SSLHandshakeException handshake(Throwable cause) {
    SSLHandshakeException error=new SSLHandshakeException("synthetic-private-detail");
    error.initCause(cause);
    return error;
  }

  @Test public void certificateTypesTakePrecedenceOverHandshake() {
    assertEquals(TlsReason.CERT_PATH, TlsReason.classify(handshake(new CertPathValidatorException())));
    assertEquals(TlsReason.CERT_EXPIRED, TlsReason.classify(handshake(
        new CertPathValidatorException(new CertificateExpiredException()))));
    assertEquals(TlsReason.CERT_NOT_YET_VALID, TlsReason.classify(handshake(
        new CertificateException(new CertificateNotYetValidException()))));
    assertEquals(TlsReason.PEER_UNVERIFIED, TlsReason.classify(handshake(
        new SSLPeerUnverifiedException("synthetic-private-detail"))));
  }

  @Test public void messagesNeverDetermineClassification() {
    assertEquals(TlsReason.HANDSHAKE, TlsReason.classify(handshake(
        new CertificateException("expired CertPathValidatorException"))));
    assertEquals(TlsReason.OTHER, TlsReason.classify(new SSLProtocolException("handshake failed")));
    for (TlsReason reason:TlsReason.values()) assertFalse(reason.label.contains("synthetic-private-detail"));
  }

  @Test public void causeTraversalIsBounded() {
    Throwable cause=new CertificateExpiredException();
    for (int i=0;i<6;i++) cause=new CertificateException(cause);
    assertEquals(TlsReason.CERT_EXPIRED, TlsReason.classify(handshake(cause)));
    assertEquals(TlsReason.HANDSHAKE, TlsReason.classify(handshake(new CertificateException(cause))));
  }

  @Test public void syntheticLinkReturnsOnlySafeReasonAndDoesNotRetry() {
    int[] attempts={0};
    Probe probe=new Probe(new Probe.Link() {
      public boolean resolve(URL fixed) { return true; }
      public HttpsURLConnection open(URL fixed) throws SSLException {
        attempts[0]++;
        throw handshake(new CertPathValidatorException("synthetic-private-detail"));
      }
    });
    Probe.Result result=probe.run(Probe.Site.ROUTER);
    assertEquals(Probe.Outcome.TLS_FAILED, result.outcome);
    assertEquals(TlsReason.CERT_PATH, result.tlsReason);
    assertNull(result.payload);
    assertEquals("", result.cipher);
    Probe.Result repeat=probe.run(Probe.Site.ROUTER);
    assertEquals(Probe.Outcome.POLICY, repeat.outcome);
    assertEquals(TlsReason.NONE, repeat.tlsReason);
    assertEquals(1, attempts[0]);
  }

  private static void checkFailure(IOException error, boolean cancel, Probe.Outcome outcome,
      TlsReason reason) {
    class FailingLink implements Probe.Link {
      final Probe probe=new Probe(this);
      public boolean resolve(URL fixed) { return true; }
      public HttpsURLConnection open(URL fixed) throws IOException {
        if (cancel) probe.cancel();
        throw error;
      }
    }
    Probe probe=new FailingLink().probe;
    Probe.Result result=probe.run(Probe.Site.ROUTER);
    probe.cancel(); // A late cancellation must not rewrite a completed result.
    assertEquals(outcome,result.outcome);
    assertEquals(reason,result.tlsReason);
    assertNull(result.payload);
  }

  @Test public void cancellationBeforeAndAfterTlsFailure() {
    checkFailure(handshake(new CertificateExpiredException()), false,
        Probe.Outcome.TLS_FAILED, TlsReason.CERT_EXPIRED);
    checkFailure(handshake(new CertificateExpiredException()), true,
        Probe.Outcome.CANCELLED, TlsReason.NONE);
  }

  @Test public void cancellationBeforeAndAfterTimeout() {
    checkFailure(new SocketTimeoutException(), false, Probe.Outcome.TIMEOUT, TlsReason.NONE);
    checkFailure(new SocketTimeoutException(), true, Probe.Outcome.CANCELLED, TlsReason.NONE);
  }

  @Test public void cancellationBeforeAndAfterIoFailure() {
    checkFailure(new IOException(), false, Probe.Outcome.NETWORK_FAILED, TlsReason.NONE);
    checkFailure(new IOException(), true, Probe.Outcome.CANCELLED, TlsReason.NONE);
  }
}
