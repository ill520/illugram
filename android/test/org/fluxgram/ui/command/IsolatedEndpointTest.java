// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import static org.junit.Assert.*;

import android.content.res.AssetManager;
import android.content.res.Resources;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
public final class IsolatedEndpointTest {
  private static final String PATH = "/v1/chat/completions";
  private static final String LOGICAL = "https://illgram.test" + PATH;
  private static final String LOCAL = "https://127.0.0.1:49173" + PATH;

  @Test public void testMenuNeedsBothTheVariantAndItsExplicitMarker() {
    android.content.pm.ApplicationInfo info = new android.content.pm.ApplicationInfo();
    info.packageName = "org.illugram.client.beta";
    assertFalse(IsolatedEndpoint.testBuild(null));
    assertFalse(IsolatedEndpoint.testBuild(info));
    info.metaData = new android.os.Bundle();
    info.metaData.putBoolean("org.fluxgram.client.ISOLATED_TEST", false);
    assertFalse(IsolatedEndpoint.testBuild(info));
    info.metaData.putBoolean("org.fluxgram.client.ISOLATED_TEST", true);
    assertTrue(IsolatedEndpoint.testBuild(info));
    info.packageName = "org.illugram.client";
    assertFalse(IsolatedEndpoint.testBuild(info));
    assertFalse(CommandPanel.isolatedAvailable(null));
    assertFalse(CommandPanel.isolatedAvailable(org.robolectric.RuntimeEnvironment.getApplication()));
  }

  @Test public void onlyExactLogicalAddressMapsToLoopback() throws IOException {
    assertEquals(LOGICAL, IsolatedEndpoint.LOGICAL);
    assertEquals(LOGICAL, CommandInput.endpoint(LOGICAL));
    // Compare strings only. URL.equals and URL.hashCode may resolve hostnames.
    assertEquals(LOCAL, IsolatedEndpoint.destination(new URL(LOGICAL)).toExternalForm());
    assertThrows(CommandTransport.Failure.class, () -> IsolatedEndpoint.destination(null));
    for (String variant : new String[]{
        LOCAL, "http://illgram.test" + PATH, "https://ILLGRAM.test" + PATH,
        "https://illgram.test." + PATH, "https://illgram.test:443" + PATH,
        "https://illgram.test:8443" + PATH, "https://demo@illgram.test" + PATH,
        "https://illgram.test.example.org" + PATH, "https://illgram.test",
        "https://illgram.test/v1", "https://illgram.test/v1/../v1/chat/completions",
        "https://illgram.test/v1/%63hat/completions", LOGICAL + "/", LOGICAL + "?",
        LOGICAL + "?test=yes", LOGICAL + "#", LOGICAL + "#fragment"}) {
      URL parsed = new URL(variant);
      assertThrows(variant, CommandTransport.Failure.class, () -> IsolatedEndpoint.destination(parsed));
    }
  }

  @Test public void allExamplesAreUniqueValidAndMatchedLiterally() {
    String[] examples = IsolatedEndpoint.examples();
    Set<String> allowed = new LinkedHashSet<>(Arrays.asList(
        "打开设置", "打开搜索", "新建群组", "新建频道", "选择账号",
        "请打开设置页", "帮我找一下语言设置", "回到聊天列表", "打开搜索和设置"));
    for (CommandRoute route : CommandRoute.values()) allowed.add("打开" + route.title);
    assertEquals(allowed, new LinkedHashSet<>(Arrays.asList(examples)));
    assertEquals(allowed.size(), examples.length);
    for (String example : examples) {
      CommandInput.check(IsolatedEndpoint.MODEL, "synthetic-only-07", example);
      assertEquals(example, IsolatedEndpoint.sample(new String(example)));
      for (String changed : new String[]{" " + example, example + " ", example + "\n",
          example + "\u200B", example + "！", example + "其他内容"})
        assertThrows(IllegalArgumentException.class, () -> IsolatedEndpoint.sample(changed));
    }
    examples[0] = "临时测试指令";
    for (String unknown : new String[]{null, "", examples[0], "设置", "请打开搜索"})
      assertThrows(IllegalArgumentException.class, () -> IsolatedEndpoint.sample(unknown));
  }

  @Test public void missingCertificateStopsOpenBeforeConnection() throws IOException {
    AssetManager assets = Resources.getSystem().getAssets();
    assertThrows(IOException.class, () -> {
      try (InputStream ignored = assets.open(IsolatedEndpoint.ASSET)) {
        fail("离线测试的系统资源不应包含测试证书");
      }
    });
    URL logical = new URL(LOGICAL);
    CommandTransport.Failure error = assertThrows(CommandTransport.Failure.class,
        () -> new IsolatedEndpoint(assets).open(logical));
    assertTrue(error.getMessage().contains("证书"));
  }
}
