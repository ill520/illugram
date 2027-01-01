// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import static org.junit.Assert.*;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.security.cert.Certificate;
import javax.net.ssl.HttpsURLConnection;
import org.junit.Test;

public final class ProbeCountTest {
  private enum Mode { OK, TIMEOUT, CLOSE_ERROR, CANCEL, OVERSIZE, DECLARED_OVERSIZE }

  private static Probe.Result replay(Mode mode) {
    class Fixture implements Probe.Link {
      final Probe probe=new Probe(this);
      public boolean resolve(URL url) { return true; }
      public HttpsURLConnection open(URL url) {
        return new HttpsURLConnection(url) {
          public void connect() { throw new AssertionError(); }
          public void disconnect() {}
          public boolean usingProxy() { return false; }
          public int getResponseCode() { return 200; }
          public String getCipherSuite() { return "synthetic"; }
          public Certificate[] getLocalCertificates() { throw new AssertionError(); }
          public Certificate[] getServerCertificates() { throw new AssertionError(); }
          public String getContentType() { return "application/json"; }
          public String getContentEncoding() { return null; }
          public long getContentLengthLong() { return mode==Mode.DECLARED_OVERSIZE ? Probe.MAX+1 : -1; }
          public InputStream getInputStream() {
            if (mode==Mode.DECLARED_OVERSIZE) throw new AssertionError("Unexpected body read");
            return new InputStream() {
              int remaining=mode==Mode.OVERSIZE ? Probe.MAX+1 : 2;
              public int read() { throw new AssertionError(); }
              public int read(byte[] buf, int offset, int length) throws IOException {
                if (remaining==0) {
                  if (mode==Mode.TIMEOUT) throw new SocketTimeoutException();
                  return -1;
                }
                int n=mode==Mode.OVERSIZE ? Math.min(length,remaining) : 1;
                java.util.Arrays.fill(buf,offset,offset+n,(byte)' ');
                remaining-=n;
                if (mode==Mode.CANCEL && remaining==0) probe.cancel();
                return n;
              }
              public void close() throws IOException {
                if (mode==Mode.CLOSE_ERROR) throw new IOException();
              }
            };
          }
        };
      }
    }
    return new Fixture().probe.run(Probe.Site.ROUTER);
  }

  // The Android suite omits cli/. Allow the same fixture to exercise its former count on older builds.
  private static long count(Probe.Result result) throws IllegalAccessException {
    try {
      return Probe.Result.class.getDeclaredField("bodyBytesRead").getLong(result);
    } catch (NoSuchFieldException legacy) {
      return result.payload==null ? 0 : result.payload.length;
    }
  }

  private static void discarded(Mode mode, Probe.Outcome outcome, long bytes) throws Exception {
    Probe.Result result=replay(mode);
    assertEquals(outcome,result.outcome);
    assertNull(result.payload);
    assertEquals(bytes,count(result));
  }

  @Test public void successCountsBothChunks() throws Exception {
    Probe.Result result=replay(Mode.OK);
    assertEquals(Probe.Outcome.READY,result.outcome);
    assertArrayEquals(new byte[]{' ',' '},result.payload);
    assertEquals(2,count(result));
  }

  @Test public void timeoutAfterTwoBytes() throws Exception {
    discarded(Mode.TIMEOUT,Probe.Outcome.TIMEOUT,2);
  }

  @Test public void closeFailurePreservesCount() throws Exception {
    discarded(Mode.CLOSE_ERROR,Probe.Outcome.NETWORK_FAILED,2);
  }

  @Test public void cancellationCountsLastReturnedChunk() throws Exception {
    discarded(Mode.CANCEL,Probe.Outcome.CANCELLED,2);
  }

  @Test public void onlyStreamedOversizeCountsBodyBytes() throws Exception {
    discarded(Mode.DECLARED_OVERSIZE,Probe.Outcome.TOO_LARGE,0);
    discarded(Mode.OVERSIZE,Probe.Outcome.TOO_LARGE,Probe.MAX+1L);
  }
}
