// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import static org.junit.Assert.*;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLHandshakeException;
import org.junit.Test;

public final class ProbeStreamTest {
  private static final byte[] BODY="{\"data\":[{\"id\":\"test/model\"}]}".getBytes(StandardCharsets.UTF_8);

  private static Probe.Result runStream(boolean onClose, boolean cancel, IOException failure) {
    class SyntheticLink implements Probe.Link {
      final Probe probe=new Probe(this);
      boolean sent, closed, triggered;
      void trigger() throws IOException {
        triggered=true;
        if (cancel) probe.cancel();
        if (failure!=null) throw failure;
      }
      public boolean resolve(URL fixed) { return true; }
      public HttpsURLConnection open(URL fixed) {
        return new HttpsURLConnection(fixed) {
          public void connect() { throw new AssertionError(); }
          public void disconnect() {}
          public boolean usingProxy() { return false; }
          public int getResponseCode() { return 200; }
          public String getCipherSuite() { return "synthetic"; }
          public Certificate[] getLocalCertificates() { return null; }
          public Certificate[] getServerCertificates() { return null; }
          public String getContentType() { return "application/json"; }
          public String getContentEncoding() { return null; }
          public long getContentLengthLong() { return -1; }
          public InputStream getInputStream() {
            return new InputStream() {
              public int read() { throw new AssertionError(); }
              public int read(byte[] buffer, int offset, int length) throws IOException {
                if (!sent) {
                  sent=true;
                  System.arraycopy(BODY,0,buffer,offset,BODY.length);
                  return BODY.length;
                }
                if (!onClose) trigger();
                return -1;
              }
              public void close() throws IOException {
                closed=true;
                if (onClose) trigger();
              }
            };
          }
        };
      }
    }
    SyntheticLink link=new SyntheticLink();
    Probe.Result result=link.probe.run(Probe.Site.ROUTER);
    assertTrue(link.sent && link.triggered && link.closed);
    assertEquals(200,result.status);
    return result;
  }

  @Test public void cleanCloseDeliversDirectory() {
    Probe.Result result=runStream(true,false,null);
    assertEquals(Probe.Outcome.READY,result.outcome);
    assertArrayEquals(BODY,result.payload);
  }

  @Test public void cancellationOnCleanCloseDiscardsDirectory() {
    Probe.Result result=runStream(true,true,null);
    assertEquals(Probe.Outcome.CANCELLED,result.outcome);
    assertNull(result.payload);
  }

  private static void checkFailures(boolean onClose) {
    for (boolean cancel:new boolean[]{false,true}) {
      for (IOException failure:new IOException[]{new SSLHandshakeException("synthetic"),
          new SocketTimeoutException(), new IOException()}) {
        Probe.Result result=runStream(onClose,cancel,failure);
        boolean tls=failure instanceof SSLHandshakeException;
        String scenario=failure.getClass().getSimpleName()+" cancel="+cancel;
        assertEquals(scenario,cancel ? Probe.Outcome.CANCELLED : tls ? Probe.Outcome.TLS_FAILED :
            failure instanceof SocketTimeoutException ? Probe.Outcome.TIMEOUT : Probe.Outcome.NETWORK_FAILED,
            result.outcome);
        assertEquals(scenario,tls && !cancel ? Probe.TlsReason.HANDSHAKE : Probe.TlsReason.NONE,
            result.tlsReason);
        assertNull(scenario,result.payload);
      }
    }
  }

  @Test public void readFailureDiscardsDirectory() { checkFailures(false); }
  @Test public void closeFailureDiscardsDirectory() { checkFailures(true); }
}
