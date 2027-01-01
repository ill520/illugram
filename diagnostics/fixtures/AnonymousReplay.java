// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.security.cert.Certificate;
import java.security.cert.CertificateExpiredException;
import java.util.Arrays;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLHandshakeException;

/** One isolated JVM per CLI exit. The launcher supplies a local-only hosts file. */
public final class AnonymousReplay {
  public static void main(String[] args) throws Exception {
    if (!"hosts".equals(System.getProperty("jdk.net.hosts.file"))) throw new AssertionError("hosts");
    final int status=Integer.parseInt(args[0]);
    final String cipher="null".equals(args[1]) ? null : args[1];
    final String fault=args[2];
    URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler() {
      protected URLConnection openConnection(URL url) {
        System.out.println("fixture_https=true");
        return new HttpsURLConnection(url) {
          public void connect() { throw new AssertionError("unexpected connect"); }
          public void disconnect() {}
          public boolean usingProxy() { return false; }
          public int getResponseCode() throws IOException {
            if ("handshake".equals(fault)) throw expired();
            return status;
          }
          public String getCipherSuite() { return cipher; }
          public String getContentType() { return "application/json"; }
          public String getContentEncoding() { return null; }
          public long getContentLengthLong() { return -1; }
          public InputStream getInputStream() throws IOException {
            if ("timeout".equals(fault)) throw new SocketTimeoutException();
            if ("certificate".equals(fault)) throw expired();
            if ("read".equals(fault)) throw new IOException();
            return new ByteArrayInputStream(new byte[] {'{','}'});
          }
          public Certificate[] getLocalCertificates() { throw new AssertionError(); }
          public Certificate[] getServerCertificates() { throw new AssertionError(); }
        };
      }
    });
    Anonymous.main(Arrays.copyOfRange(args,3,args.length));
  }
  private static SSLHandshakeException expired() {
    SSLHandshakeException failure=new SSLHandshakeException("synthetic");
    failure.initCause(new CertificateExpiredException());
    return failure;
  }
}
