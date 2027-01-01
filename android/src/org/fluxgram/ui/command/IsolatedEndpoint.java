// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import org.fluxgram.ui.UiText;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** Test builds only. The logical endpoint never reaches DNS. Missing test material fails closed. */
final class IsolatedEndpoint implements CommandTransport.Open {
  static final String LOGICAL = "https://illgram.test/v1/chat/completions";
  static final String MODEL = "illgram-isolated";
  static final String LOCAL_MODEL = "illgram-local-qwen3-0.6b";
  static final String ASSET = "illgram-test-public.der";
  private static final String LOCAL = "https://127.0.0.1:49173/v1/chat/completions";
  private static final String TEST_PACKAGE = "org.fluxgram.client.beta";
  private static final String TEST_MARKER = "org.fluxgram.client.ISOLATED_TEST";
  private final AssetManager assets;

  IsolatedEndpoint(AssetManager assets) { this.assets = assets; }

  static boolean testBuild(ApplicationInfo info) {
    return info != null && TEST_PACKAGE.equals(info.packageName)
        && info.metaData != null && info.metaData.getBoolean(TEST_MARKER, false);
  }

  static boolean available(Context context) {
    if (context == null || !TEST_PACKAGE.equals(context.getPackageName())) return false;
    try {
      if (!testBuild(context.getPackageManager().getApplicationInfo(
          TEST_PACKAGE, PackageManager.GET_META_DATA))) return false;
      leaf(context.getAssets());
      return true;
    } catch (PackageManager.NameNotFoundException | IOException | GeneralSecurityException
        | RuntimeException unavailable) {
      return false;
    }
  }

  private static X509Certificate leaf(AssetManager assets) throws IOException, GeneralSecurityException {
    try (InputStream stream = assets.open(ASSET)) {
      X509Certificate peer = (X509Certificate)
          CertificateFactory.getInstance("X.509").generateCertificate(stream);
      if (stream.read() != -1 || peer.getBasicConstraints() >= 0) throw new GeneralSecurityException();
      peer.checkValidity();
      return peer;
    }
  }

  private static final Map<String, CommandRoute> EXAMPLES = exampleRoutes();

  private static Map<String, CommandRoute> exampleRoutes() {
    Map<String, CommandRoute> prompts = new LinkedHashMap<>();
    prompts.put("打开设置", CommandRoute.SETTINGS);
    prompts.put("打开搜索", CommandRoute.SEARCH);
    prompts.put("新建群组", CommandRoute.GROUP);
    prompts.put("新建频道", CommandRoute.CHANNEL);
    prompts.put("选择账号", CommandRoute.ACCOUNT);
    for (CommandRoute route : CommandRoute.values()) prompts.put("打开" + route.title, route);
    prompts.put("请打开设置页", CommandRoute.SETTINGS);
    prompts.put("帮我找一下语言设置", CommandRoute.LANGUAGE);
    prompts.put("回到聊天列表", CommandRoute.CHAT_LIST);
    prompts.put("打开搜索和设置", null);
    return Collections.unmodifiableMap(prompts);
  }

  static String[] examples() {
    return EXAMPLES.keySet().toArray(new String[0]);
  }

  // Validate only. Never replace an absent or incorrect reply with the expected route.
  static boolean matches(String instruction, CommandRoute route) {
    return route != null && EXAMPLES.get(instruction) == route;
  }

  // Do not forward arbitrary typed or pasted text, even to the test machine.
  static String sample(String text) {
    for (String known : EXAMPLES.keySet()) if (known.equals(text)) return known;
    throw new IllegalArgumentException(UiText.pick("隔离测试只接收示例指令。请左右滑动示例栏选一条，也可以输入相同的文字。", "Isolated tests accept examples only. Swipe to choose one or type the same text."));
  }

  static URL destination(URL logical) throws IOException {
    if (logical == null || !LOGICAL.equals(logical.toExternalForm()))
      throw new CommandTransport.Failure(UiText.pick("当前只允许连接隔离测试接口。", "Only the isolated test endpoint is allowed."));
    return new URL(LOCAL);
  }

  @Override public HttpsURLConnection open(URL logical) throws IOException {
    URL local = destination(logical);
    try {
      X509Certificate peer = leaf(assets);
      KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
      store.load(null, null);
      store.setCertificateEntry("illgram-test", peer);
      TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      trust.init(store);
      SSLContext tls = SSLContext.getInstance("TLS");
      tls.init(null, trust.getTrustManagers(), null);
      HttpsURLConnection connection = (HttpsURLConnection) local.openConnection(Proxy.NO_PROXY);
      connection.setSSLSocketFactory(tls.getSocketFactory());
      // Keep Android's hostname verification. The local certificate must contain the loopback IP SAN.
      return connection;
    } catch (IOException | GeneralSecurityException unavailable) {
      throw new CommandTransport.Failure(UiText.pick("本次测试证书缺失或已过期，请使用配套的测试包。", "Test certificate missing or expired. Use the matching test build."));
    }
  }
}
