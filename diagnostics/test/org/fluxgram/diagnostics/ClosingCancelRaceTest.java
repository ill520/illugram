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
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;
import org.junit.Test;

public final class ClosingCancelRaceTest {
  @Test(timeout=15000)
  public void cancelFromAnotherThreadBeforeCleanCloseDiscardsBody() throws Exception {
    CountDownLatch closing=new CountDownLatch(1);
    CountDownLatch release=new CountDownLatch(1);
    byte[] body="{\"data\":[{\"id\":\"test/model\"}]}".getBytes(StandardCharsets.UTF_8);
    InputStream stream=new ByteArrayInputStream(body) {
      private boolean eof;

      @Override public int read(byte[] bytes, int offset, int length) {
        int n=super.read(bytes,offset,length);
        if (n==-1) eof=true;
        return n;
      }

      @Override public void close() throws IOException {
        assertTrue("应先读完整个合成响应",eof);
        closing.countDown();
        try {
          assertTrue("未收到关闭放行信号",release.await(5,TimeUnit.SECONDS));
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new AssertionError("合成流关闭被中断",e);
        }
        super.close();
      }
    };
    Probe probe=new Probe(new Probe.Link() {
      public boolean resolve(URL fixed) { return true; }
      public HttpsURLConnection open(URL fixed) {
        return new HttpsURLConnection(fixed) {
          public void connect() { throw new AssertionError("合成连接不得联网"); }
          public void disconnect() {}
          public boolean usingProxy() { return false; }
          public int getResponseCode() { return 200; }
          public String getCipherSuite() { return "synthetic"; }
          public Certificate[] getLocalCertificates() { return null; }
          public Certificate[] getServerCertificates() { return null; }
          public String getContentType() { return "application/json"; }
          public String getContentEncoding() { return null; }
          public long getContentLengthLong() { return body.length; }
          public InputStream getInputStream() { return stream; }
        };
      }
    });
    FutureTask<Probe.Result> run=new FutureTask<>(() -> probe.run(Probe.Site.ROUTER));
    Thread worker=new Thread(run,"SyntheticProbeReader");
    worker.setDaemon(true);
    worker.start();
    try {
      assertTrue("未进入合成流关闭阶段",closing.await(5,TimeUnit.SECONDS));
      probe.cancel();
      release.countDown();
      Probe.Result report=run.get(5,TimeUnit.SECONDS);
      assertEquals(200,report.status);
      assertEquals(Probe.Outcome.CANCELLED,report.outcome);
      assertNull(report.payload);
    } finally {
      release.countDown();
      run.cancel(true);
      worker.join(1000);
      assertFalse("合成读取线程未退出",worker.isAlive());
    }
  }
}
