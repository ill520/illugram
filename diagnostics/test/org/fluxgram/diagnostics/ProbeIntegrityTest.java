// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import static org.junit.Assert.*;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import org.junit.Test;

public final class ProbeIntegrityTest {
  private static final byte[] BODY="{\"data\":[{\"id\":\"test/model\"}]}".getBytes(StandardCharsets.UTF_8);

  private static final class Fixture implements Probe.Link {
    final Probe probe=new Probe(this);
    final AtomicInteger disconnects=new AtomicInteger();
    final CountDownLatch disconnected=new CountDownLatch(1);
    final AtomicReference<Throwable> uncaught=new AtomicReference<>();
    final Thread caller=Thread.currentThread();
    volatile Thread closer;
    long length=BODY.length;
    int status=200;
    boolean cancelOnClose, cancelOnDisconnect, failDisconnect;
    public boolean resolve(URL fixed) { return true; }
    public HttpsURLConnection open(URL fixed) {
      return new HttpsURLConnection(fixed) {
        public void connect() { throw new AssertionError("Unexpected network connection"); }
        public boolean usingProxy() { return false; }
        public int getResponseCode() { return status; }
        public String getCipherSuite() { return "synthetic"; }
        public Certificate[] getLocalCertificates() { return null; }
        public Certificate[] getServerCertificates() { return null; }
        public String getContentType() { return "application/json"; }
        public String getContentEncoding() { return null; }
        public long getContentLengthLong() { return length; }
        public InputStream getInputStream() {
          assertEquals(200,status);
          return new ByteArrayInputStream(BODY) {
            public void close() throws IOException {
              super.close();
              if (cancelOnClose) {
                probe.cancel();
                probe.cancel();
              }
            }
          };
        }
        public void disconnect() {
          disconnects.incrementAndGet();
          if (Thread.currentThread()!=caller) {
            closer=Thread.currentThread();
            closer.setUncaughtExceptionHandler((thread,error)->uncaught.set(error));
          }
          disconnected.countDown();
          if (cancelOnDisconnect) probe.cancel();
          if (failDisconnect) throw new IllegalStateException("Synthetic disconnect failure");
        }
      };
    }
    Probe.Result run() { return probe.run(Probe.Site.ROUTER); }
  }

  @Test public void exactAndUnknownLengthsAllowCompleteBody() {
    for (long length:new long[]{-1,BODY.length}) {
      Fixture f=new Fixture();
      f.length=length;
      Probe.Result r=f.run();
      assertEquals(Probe.Outcome.READY,r.outcome);
      assertArrayEquals(BODY,r.payload);
      assertEquals(1,f.disconnects.get());
    }
  }

  @Test public void lengthMismatchRejectsEvenValidJson() {
    for (long length:new long[]{0,BODY.length-1,BODY.length+1}) {
      Fixture f=new Fixture();
      f.length=length;
      Probe.Result r=f.run();
      assertEquals("declared="+length,Probe.Outcome.NETWORK_FAILED,r.outcome);
      assertEquals(BODY.length,r.bodyBytesRead);
      assertNull(r.payload);
    }
  }

  @Test public void cancellationDuringDisconnectDiscardsBody() {
    Fixture f=new Fixture();
    f.cancelOnDisconnect=true;
    Probe.Result r=f.run();
    assertEquals(Probe.Outcome.CANCELLED,r.outcome);
    assertNull(r.payload);
    assertEquals(1,f.disconnects.get());
  }

  @Test public void failedDisconnectNeverPublishesBody() {
    Fixture f=new Fixture();
    f.failDisconnect=true;
    Probe.Result r=f.run();
    assertEquals(Probe.Outcome.NETWORK_FAILED,r.outcome);
    assertNull(r.payload);
    assertEquals(1,f.disconnects.get());
  }

  @Test public void failedDisconnectPreservesRateLimit() {
    Fixture f=new Fixture();
    f.status=429;
    f.failDisconnect=true;
    Probe.Result r=f.run();
    assertEquals(Probe.Outcome.LIMITED,r.outcome);
    assertEquals(0,r.bodyBytesRead);
    assertEquals(1,f.disconnects.get());
  }

  @Test public void repeatedCancelWinsOverLengthMismatchAndFailedDisconnect() throws Exception {
    Fixture f=new Fixture();
    f.length++;
    f.cancelOnClose=f.failDisconnect=true;
    Probe.Result r=f.run();
    assertTrue(f.disconnected.await(5,TimeUnit.SECONDS));
    assertNotNull(f.closer);
    f.closer.join(5000);
    assertFalse(f.closer.isAlive());
    assertNull(f.uncaught.get());
    assertEquals(1,f.disconnects.get());
    assertEquals(Probe.Outcome.CANCELLED,r.outcome);
    assertNull(r.payload);
    assertEquals(BODY.length,r.bodyBytesRead);
  }
}
