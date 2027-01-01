// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.CookieHandler;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;

/** Single-use, no automatic retries or redirects. The UI and command-line checker share this code. */
final class Probe {
  enum Site {
    ROUTER("OpenRouter 公开模型", "https://openrouter.ai/api/v1/models"),
    OPENAI("OpenAI 访问状态", "https://api.openai.com/v1/models"),
    ANTHROPIC("Anthropic 访问状态", "https://api.anthropic.com/v1/models"),
    TELEGRAM("Telegram 官网", "https://telegram.org/");
    final String label, address;
    Site(String label, String address) { this.label = label; this.address = address; }
  }

  enum Outcome { READY, WEBSITE, STATUS_ONLY, AUTH_REQUIRED, REFUSED, LIMITED, REDIRECT_BLOCKED, NOT_MODIFIED,
    NOT_AVAILABLE, INVALID_CONTENT, TOO_LARGE, TLS_FAILED, NETWORK_FAILED, TIMEOUT, CANCELLED, POLICY }
  enum TlsReason {
    NONE(""), CERT_PATH("证书链验证失败"), CERT_EXPIRED("证书已过期"),
    CERT_NOT_YET_VALID("证书尚未生效"), PEER_UNVERIFIED("无法验证对端身份"),
    HANDSHAKE("TLS 握手失败"), OTHER("其他 TLS 错误");
    final String label;
    TlsReason(String label) { this.label=label; }

    // Inspect types only. A nested certificate failure is more specific than its TLS wrapper.
    static TlsReason classify(SSLException error) {
      TlsReason reason=OTHER;
      Throwable cause=error;
      for (int depth=0; depth<8 && cause!=null; depth++) {
        if (cause instanceof CertificateExpiredException) return CERT_EXPIRED;
        if (cause instanceof CertificateNotYetValidException) return CERT_NOT_YET_VALID;
        if (cause instanceof CertPathValidatorException) reason=CERT_PATH;
        else if (cause instanceof SSLPeerUnverifiedException && reason!=CERT_PATH) reason=PEER_UNVERIFIED;
        else if (cause instanceof SSLHandshakeException && reason==OTHER) reason=HANDSHAKE;
        cause=cause.getCause();
      }
      return reason;
    }
  }
  static final int MAX = 4 * 1024 * 1024;
  static final class Result {
    final Site site;
    int status;
    boolean resolved;
    String cipher = "";
    Outcome outcome = Outcome.NETWORK_FAILED;
    TlsReason tlsReason = TlsReason.NONE;
    // Bytes returned by the body stream, including chunks discarded after a failed read or cancel.
    long bodyBytesRead;
    byte[] payload;
    Result(Site site) { this.site = site; }
    Result end(Outcome out) { outcome=out; return this; }
  }

  // A local test can replace the connection to run a loopback TLS fixture. No input URI in the app.
  interface Link {
    boolean resolve(URL fixed) throws IOException;
    HttpsURLConnection open(URL fixed) throws IOException;
  }
  private static final class Platform implements Link {
    public boolean resolve(URL fixed) throws IOException {
      return InetAddress.getAllByName(fixed.getHost()).length != 0;
    }
    public HttpsURLConnection open(URL fixed) throws IOException {
      return (HttpsURLConnection)fixed.openConnection();
    }
  }
  private final Link link;
  private final AtomicBoolean used = new AtomicBoolean();
  private volatile boolean cancelled;
  private final AtomicReference<HttpsURLConnection> connection = new AtomicReference<>();
  Probe() { this(new Platform()); }
  Probe(Link link) { this.link=link; }
  void cancel() {
    cancelled=true;
    // Either cancellation or the worker owns disconnect, never both.
    HttpsURLConnection c=connection.getAndSet(null);
    if (c!=null) new Thread(()->disconnect(c), "CloseProbe").start();
  }
  private static boolean disconnect(HttpsURLConnection c) {
    try {
      c.disconnect();
      return true;
    } catch (RuntimeException failure) {
      // No retry or exception text. Cancelled probes already discard their responses.
      return false;
    }
  }
  Result run(Site site) {
    if (site == null) throw new IllegalArgumentException("Unknown destination");
    Result r = new Result(site);
    if (!used.compareAndSet(false,true)) return r.end(Outcome.POLICY);
    if (cancelled) return r.end(Outcome.CANCELLED);
    long start=System.nanoTime();
    try {
      if (CookieHandler.getDefault()!=null) return r.end(Outcome.POLICY);
      URL u = new URL(site.address);
      // System proxy DNS can still succeed when local name resolution isn't available.
      try { r.resolved=link.resolve(u); } catch (UnknownHostException ignored) {}
      if (cancelled) return r.end(Outcome.CANCELLED);
      if (elapsed(start)) return r.end(Outcome.TIMEOUT);
      HttpsURLConnection c=link.open(u);
      connection.set(c);
      if (cancelled) return r.end(Outcome.CANCELLED);
      c.setInstanceFollowRedirects(false);
      c.setUseCaches(false);
      c.setAllowUserInteraction(false);
      c.setConnectTimeout(8000);
      c.setReadTimeout(10000);
      c.setRequestMethod("GET");
      c.setRequestProperty("User-Agent","Fluxgram-Diagnostics/0.7");
      c.setRequestProperty("Accept", site==Site.TELEGRAM ? "text/html" : "application/json");
      c.setRequestProperty("Accept-Encoding","identity");
      if (site==Site.ANTHROPIC) c.setRequestProperty("anthropic-version","2023-06-01");
      if (cancelled) return r.end(Outcome.CANCELLED);
      int s=c.getResponseCode();
      r.status=s;
      r.cipher=c.getCipherSuite();
      if (cancelled) return r.end(Outcome.CANCELLED);
      if (s==304) return r.end(Outcome.NOT_MODIFIED);
      if (s==301 || s==302 || s==303 || s==307 || s==308) return r.end(Outcome.REDIRECT_BLOCKED);
      if (s==401) return r.end(Outcome.AUTH_REQUIRED);
      if (s==403) return r.end(Outcome.REFUSED);
      if (s==429) return r.end(Outcome.LIMITED);
      if (s!=200) return r.end(Outcome.NOT_AVAILABLE);
      String type=c.getContentType();
      String mime=type==null ? "" : type.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
      if (site==Site.TELEGRAM)
        return r.end("text/html".equals(mime)?Outcome.WEBSITE:Outcome.INVALID_CONTENT);
      if (site!=Site.ROUTER) return r.end(Outcome.STATUS_ONLY);
      if (!"application/json".equals(mime) || (c.getContentEncoding()!=null &&
          !"identity".equalsIgnoreCase(c.getContentEncoding()))) return r.end(Outcome.INVALID_CONTENT);
      long declared=c.getContentLengthLong();
      if (declared>MAX) return r.end(Outcome.TOO_LARGE);
      byte[] payload;
      try(InputStream in=c.getInputStream(); ByteArrayOutputStream b=new ByteArrayOutputStream()) {
        byte[] buf=new byte[8192];
        for (int n;(n=in.read(buf))!=-1;) {
          r.bodyBytesRead+=n;
          if (cancelled) return r.end(Outcome.CANCELLED);
          if (elapsed(start)) return r.end(Outcome.TIMEOUT);
          if (n>MAX-b.size()) return r.end(Outcome.TOO_LARGE);
          b.write(buf,0,n);
        }
        if (cancelled) return r.end(Outcome.CANCELLED);
        if (declared>=0 && declared!=r.bodyBytesRead) return r.end(Outcome.NETWORK_FAILED);
        payload=b.toByteArray();
      }
      if (cancelled) return r.end(Outcome.CANCELLED);
      r.payload=payload;
      return r.end(Outcome.READY);
    } catch (SSLException e) {
      if (cancelled) return r.end(Outcome.CANCELLED);
      r.tlsReason=TlsReason.classify(e);
      return r.end(Outcome.TLS_FAILED);
    } catch (SocketTimeoutException e) {
      return r.end(cancelled?Outcome.CANCELLED:Outcome.TIMEOUT);
    } catch (IOException | RuntimeException e) { return r.end(cancelled?Outcome.CANCELLED:Outcome.NETWORK_FAILED); }
    finally {
      HttpsURLConnection owned=connection.getAndSet(null);
      boolean cleaned=owned==null || disconnect(owned);
      // Retain explicit HTTP refusals and transport errors if cleanup also failed.
      if (cancelled || (!cleaned && r.outcome==Outcome.READY)) {
        if (r.payload!=null) Arrays.fill(r.payload,(byte)0);
        r.payload=null;
        r.tlsReason=TlsReason.NONE;
        r.end(cancelled?Outcome.CANCELLED:Outcome.NETWORK_FAILED);
      }
    }
  }
  private static boolean elapsed(long start) { return System.nanoTime()-start >= 20_000_000_000L; }
}
