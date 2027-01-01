// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;
import java.io.*;
import java.net.URL;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
public class CommandTransportTest {
  private static final String ENDPOINT = "https://gateway.example/v1/chat/completions";
  private static final String TOKEN = "synthetic-test-credential-07";
  private static final String MODEL = "test-model", INPUT = "打开设置";
  private static final String OK = "{\"choices\":[{\"message\":{\"role\":\"assistant\","
      + "\"content\":\"SETTINGS\"},\"finish_reason\":\"stop\"}]}";
  private static final String PRIVATE = "raw-provider-detail " + TOKEN;

  static final class Fake extends HttpsURLConnection {
    final ByteArrayOutputStream body = new ByteArrayOutputStream() {
      @Override public void close() throws IOException { outputCloses++; super.close(); }
    };
    final CountDownLatch disconnected = new CountDownLatch(1);
    final AtomicInteger disconnects = new AtomicInteger();
    byte[] response = OK.getBytes(UTF_8);
    int status = 200, opens, outputRequests, outputCloses, statusReads;
    long fixed = -1;
    Runnable onOpen = () -> {}, onOutput = () -> {};
    Runnable onRead = () -> {};
    Fake() throws IOException { super(new URL(ENDPOINT)); }
    @Override public void connect() {}
    @Override public void disconnect() {
      disconnects.incrementAndGet();
      disconnected.countDown();
    }
    @Override public boolean usingProxy() { return false; }
    @Override public String getCipherSuite() { return "TLS_FAKE"; }
    @Override public Certificate[] getLocalCertificates() { return null; }
    @Override public Certificate[] getServerCertificates() { return null; }
    @Override public void setFixedLengthStreamingMode(int n) { fixed = n; }
    @Override public void setFixedLengthStreamingMode(long n) { fixed = n; }
    @Override public OutputStream getOutputStream() {
      outputRequests++;
      onOutput.run();
      return body;
    }
    @Override public int getResponseCode() throws IOException {
      statusReads++;
      if (status < 0) throw new IOException(PRIVATE);
      return status;
    }
    @Override public String getContentType() { return "application/json"; }
    @Override public String getHeaderField(String name) {
      return "Content-Type".equalsIgnoreCase(name) ? getContentType() : null;
    }
    @Override public InputStream getErrorStream() { return new ByteArrayInputStream(PRIVATE.getBytes(UTF_8)); }
    @Override public InputStream getInputStream() {
      return new FilterInputStream(new ByteArrayInputStream(response)) {
        @Override public int read(byte[] b, int off, int len) throws IOException {
          int count = super.read(b, off, len);
          if (available() == 0) onRead.run();
          return count;
        }
        @Override public int read() throws IOException {
          int value = super.read();
          if (available() == 0) onRead.run();
          return value;
        }
      };
    }
    CommandTransport transport() {
      return new CommandTransport(url -> {
        assertEquals(ENDPOINT, url.toExternalForm());
        assertEquals(1, ++opens);
        onOpen.run();
        return this;
      });
    }
  }

  private static CommandRoute run(CommandTransport t) throws IOException {
    return t.run(ENDPOINT, MODEL, TOKEN, INPUT);
  }
  private static void rejected(CommandTransport t) {
    try { run(t); fail("Expected rejection"); }
    catch (IOException e) {
      for (Throwable cause = e; cause != null; cause = cause.getCause()) {
        assertFalse(cause.toString().contains("raw-provider-detail"));
        assertFalse(cause.toString().contains(TOKEN));
      }
    }
  }

  @Test public void postIsSingleFixedAndCredentialScoped() throws Exception {
    Fake f = new Fake();
    assertEquals(CommandRoute.SETTINGS, run(f.transport()));
    assertEquals("POST", f.getRequestMethod());
    assertEquals(f.body.size(), f.fixed);
    assertFalse(f.getUseCaches());
    assertFalse(f.getInstanceFollowRedirects());
    assertEquals("Bearer " + TOKEN, f.getRequestProperty("Authorization"));
    f.getRequestProperties().forEach((name, values) -> {
      if (!"Authorization".equalsIgnoreCase(name)) assertFalse(values.toString().contains(TOKEN));
    });
    String payload = new String(f.body.toByteArray(), UTF_8);
    assertFalse(payload.contains(TOKEN));
    JSONObject json = new JSONObject(payload);
    assertEquals(MODEL, json.getString("model"));
    assertTrue(json.getJSONArray("messages").toString().contains(INPUT));
  }

  @Test public void errorsAreSanitizedWithoutReplay() throws Exception {
    for (int code : new int[]{302, 307, 401, 429, -1}) {
      Fake f = new Fake(); f.status = code; rejected(f.transport()); assertEquals(1, f.opens);
    }
  }

  @Test public void byteLimitIncludesTrailingBytesWithoutDeclaredLength() throws Exception {
    for (int n : new int[]{65536, 65537}) {
      Fake f = new Fake();
      int size = f.response.length;
      f.response = Arrays.copyOf(f.response, n);
      Arrays.fill(f.response, size, n, (byte) ' ');
      if (n == 65536) assertEquals(CommandRoute.SETTINGS, run(f.transport()));
      else rejected(f.transport());
    }
  }

  @Test public void cancelledBeforeOpeningOrAtLastByte() throws Exception {
    Fake before = new Fake(), late = new Fake();
    CommandTransport first = before.transport(), second = late.transport();
    first.cancel(); rejected(first); assertEquals(0, before.opens);
    late.onRead = second::cancel; rejected(second); assertEquals(1, late.opens);
  }

  @Test public void cancelWhileOpeningReleasesLateConnection() throws Exception {
    cancelBlocked(false);
  }

  @Test public void cancelWhileAcquiringOutputClosesLateStreamWithoutWriting() throws Exception {
    cancelBlocked(true);
  }

  private static void cancelBlocked(boolean acquiringOutput) throws Exception {
    Fake f = new Fake();
    CountDownLatch entered = new CountDownLatch(1), resume = new CountDownLatch(1);
    Runnable block = () -> {
      entered.countDown();
      try {
        assertTrue("Adapter was never released", resume.await(15, TimeUnit.SECONDS));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new AssertionError(e);
      }
    };
    if (acquiringOutput) f.onOutput = block;
    else f.onOpen = block;
    CommandTransport transport = f.transport();
    FutureTask<Void> request = new FutureTask<>(() -> {
      // The fake would otherwise produce SETTINGS. No route may reach the caller.
      CommandTransport.Failure failure = assertThrows(CommandTransport.Failure.class,
          () -> run(transport));
      assertTrue(failure.getMessage().contains("取消"));
      return null;
    });
    Thread worker = new Thread(request, "test-command-transport");
    worker.setDaemon(true);
    worker.start();
    try {
      assertTrue("Adapter not reached", entered.await(5, TimeUnit.SECONDS));
      transport.cancel();
      transport.cancel();
      // Only a connection already published to the transport can be disconnected here.
      if (acquiringOutput) assertTrue(f.disconnected.await(5, TimeUnit.SECONDS));
      assertEquals(acquiringOutput ? 1 : 0, f.disconnects.get());
    } finally {
      resume.countDown();
      worker.join(5000);
    }
    assertFalse("Request worker did not exit", worker.isAlive());
    request.get(1, TimeUnit.SECONDS);
    transport.cancel();
    assertEquals(1, f.opens);
    assertEquals(acquiringOutput ? 1 : 0, f.outputRequests);
    assertEquals(f.outputRequests, f.outputCloses);
    assertEquals(0, f.body.size());
    assertEquals(0, f.statusReads);
    // One final cleanup, plus the asynchronous abort only when already connected.
    assertEquals(acquiringOutput ? 2 : 1, f.disconnects.get());
  }
}
