// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.*;

/** Two synthetic servers on loopback, no access to platform credentials or chat. */
public final class TlsCheck {
  static final String DATA="{\"data\":[{\"id\":\"example/read-only\"}]}";
  static int checks;
  static void check(boolean valid,String name) {
    if (!valid) throw new AssertionError(name);
    checks++;
    System.out.println("PASS "+name);
  }
  static SSLContext tls(String file) throws Exception {
    char[] pw="test-only".toCharArray();
    KeyStore ks=KeyStore.getInstance("PKCS12");
    try (InputStream in=Files.newInputStream(Paths.get(file))) {ks.load(in,pw);}
    KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    km.init(ks,pw);
    TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    tm.init(ks);
    SSLContext ctx=SSLContext.getInstance("TLS");
    ctx.init(km.getKeyManagers(),tm.getTrustManagers(),null);
    return ctx;
  }
  static final class Origin {
    final HttpsServer server;
    final AtomicInteger calls=new AtomicInteger(),bad=new AtomicInteger();
    volatile int status=200;
    volatile String location, type="application/json";
    volatile boolean excess;
    Origin(SSLContext ctx) throws IOException {
      server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);
      server.setHttpsConfigurator(new HttpsConfigurator(ctx));
      server.createContext("/v1/models",e->{
        try {
          calls.incrementAndGet();
          Headers h=e.getRequestHeaders();
          if (!"GET".equals(e.getRequestMethod()) || e.getRequestURI().getRawQuery()!=null ||
              h.containsKey("Authorization") || h.containsKey("Cookie") || h.containsKey("Proxy-Authorization")
              || h.containsKey("x-api-key") || e.getRequestBody().read()!=-1) bad.incrementAndGet();
          if (location!=null) e.getResponseHeaders().set("Location",location);
          e.getResponseHeaders().set("Content-Type",type);
          byte[] data=DATA.getBytes(StandardCharsets.UTF_8);
          e.sendResponseHeaders(status,status==304 ? -1 : excess ? 0 : data.length);
          if (status!=304) {
            if(excess) {
              byte[] chunk = new byte[16384];
              for(int i=0;i<=Probe.MAX/chunk.length;i++) e.getResponseBody().write(chunk);
            } else e.getResponseBody().write(data);
          }
        } finally {e.close();}
      });
      server.start();
    }
    String address(boolean wrongName) {
      return "https://"+(wrongName?"127.0.0.1":"localhost")+":"+server.getAddress().getPort()+"/v1/models";
    }
  }
  static Probe client(Origin server,SSLContext trusted,boolean wrong) {
    return new Probe(new Probe.Link(){
      public boolean resolve(URL u) {return true;}
      public HttpsURLConnection open(URL u) throws IOException {
        if (!u.toString().equals(Probe.Site.ROUTER.address)) throw new AssertionError("unexpected destination");
        HttpsURLConnection r=(HttpsURLConnection)new URL(server.address(wrong)).openConnection(Proxy.NO_PROXY);
        // Per-connection trust solely for this generated server. Default host checks stay enabled.
        if(trusted!=null) r.setSSLSocketFactory(trusted.getSocketFactory());
        return r;
      }
    });
  }
  public static void main(String[] args) throws Exception {
    SSLContext tls=tls(args[0]);
    Origin a=new Origin(tls),b=new Origin(tls);
    Probe.Site s=Probe.Site.ROUTER;
    try {
      Probe p=client(a,tls,false);
      Probe.Result ok=p.run(s);
      check(ok.outcome==Probe.Outcome.READY && !ok.cipher.isEmpty() &&
        Arrays.equals(ok.payload,DATA.getBytes(StandardCharsets.UTF_8)),"A TLS + exact body");
      check(p.run(s).outcome==Probe.Outcome.POLICY && a.calls.get()==1,"repeat refused");
      check(client(b,tls,false).run(s).outcome==Probe.Outcome.READY,"B independent TLS");
      a.location=b.address(false);
      for(int code:new int[]{301,302,303,307,308}) {
        a.status=code;
        Probe.Result r=client(a,tls,false).run(s);
        check(r.status==code && r.outcome==Probe.Outcome.REDIRECT_BLOCKED && r.payload==null &&
          b.calls.get()==1,"A to B blocked "+code);
      }
      a.status=302;a.location=a.address(false);
      check(client(a,tls,false).run(s).outcome==Probe.Outcome.REDIRECT_BLOCKED && a.calls.get()==7,
          "same-origin redirect refused");
      a.location=null;
      for (int code:new int[]{304,401,403,429,500}) {
        a.status=code;
        Probe.Result r=client(a,tls,false).run(s);
        Probe.Outcome expected=code==304?Probe.Outcome.NOT_MODIFIED:code==401?Probe.Outcome.AUTH_REQUIRED:
            code==403?Probe.Outcome.REFUSED:code==429?Probe.Outcome.LIMITED:Probe.Outcome.NOT_AVAILABLE;
        check(r.outcome==expected && r.status==code && r.payload==null,"status "+code+" no catalog");
      }
      a.status=200;a.type="text/html";
      check(client(a,tls,false).run(s).outcome==Probe.Outcome.INVALID_CONTENT,"HTML refused");
      a.type="application/json";a.excess=true;
      check(client(a,tls,false).run(s).outcome==Probe.Outcome.TOO_LARGE,"chunked response bounded");
      check(client(b,tls,true).run(s).outcome==Probe.Outcome.TLS_FAILED,"certificate name mismatch");
      check(client(b,null,false).run(s).outcome==Probe.Outcome.TLS_FAILED,"untrusted issuer");
      Probe cancelled=client(b,tls,false);cancelled.cancel();
      check(cancelled.run(s).outcome==Probe.Outcome.CANCELLED && b.calls.get()==1,"no request after cancellation or TLS failure");
      check(a.bad.get()+b.bad.get()==0 && a.calls.get()==14,"GET only, no cookies, credentials, queries or request bodies");
      System.out.println("TOTAL "+checks+" synthetic checks");
    } finally {a.server.stop(0);b.server.stop(0);}
  }
}
