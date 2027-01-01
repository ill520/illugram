// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
public final class LocalModelResponseTest {
  private static final String URL = IsolatedEndpoint.LOGICAL;
  private static final String LOCAL = IsolatedEndpoint.LOCAL_MODEL;
  private static final String FIELD = "\"model\":\"" + LOCAL + "\"";
  private static final String CHOICES = "\"choices\":[{\"message\":{\"role\":\"assistant\","
      + "\"content\":\"SETTINGS\"},\"finish_reason\":\"stop\"}]";

  private static CommandRoute request(String url, String model, String prompt, String json)
      throws IOException {
    CommandTransportTest.Fake fake = new CommandTransportTest.Fake();
    fake.response = json.getBytes(UTF_8);
    return new CommandTransport(ignored -> fake).run(url, model, "synthetic-09", prompt);
  }

  private static void reject(String prompt, String json) {
    CommandTransport.Failure failure = assertThrows(CommandTransport.Failure.class,
        () -> request(URL, LOCAL, prompt, json));
    assertEquals("没有得到完整、可用的页面建议。请只描述一个要打开的页面。", failure.getMessage());
  }

  @Test public void requireOneExactTopLevelStringEvenAfterChoices() throws IOException {
    String start = "{" + CHOICES;
    assertSame(CommandRoute.SETTINGS, request(URL, LOCAL, "打开设置", start + "," + FIELD + "}"));
    reject("打开设置", start + "}");
    reject("打开设置", start + "," + FIELD);
    for (String fields : new String[]{"\"metadata\":{" + FIELD + "}", "\"model\":null",
        "\"model\":7", "\"model\":[\"" + LOCAL + "\"]", "\"model\":\"" + LOCAL + " \"",
        "\"model\":\"" + IsolatedEndpoint.MODEL + "\"", FIELD + "," + FIELD,
        FIELD + ",\"m\\u006fdel\":\"" + LOCAL + "\""}) {
      reject("打开设置", start + "," + fields + "}");
    }
  }

  @Test public void validateAllExamplesWithoutRepairingWrongOrMissingAnswers() throws IOException {
    Map<String, CommandRoute> expected = new LinkedHashMap<>();
    for (CommandRoute route : CommandRoute.values()) expected.put("打开" + route.title, route);
    expected.put("新建群组", CommandRoute.GROUP);
    expected.put("新建频道", CommandRoute.CHANNEL);
    expected.put("选择账号", CommandRoute.ACCOUNT);
    expected.put("请打开设置页", CommandRoute.SETTINGS);
    expected.put("帮我找一下语言设置", CommandRoute.LANGUAGE);
    expected.put("回到聊天列表", CommandRoute.CHAT_LIST);
    expected.put("打开搜索和设置", null);
    assertEquals(23, IsolatedEndpoint.examples().length);
    assertTrue(Arrays.asList(IsolatedEndpoint.examples()).containsAll(expected.keySet()));
    String json = "{" + FIELD + "," + CHOICES + "}";
    for (String prompt : expected.keySet()) {
      CommandRoute right = expected.get(prompt);
      reject(prompt, json.replace("SETTINGS", "NONE"));
      for (CommandRoute returned : CommandRoute.values()) {
        String reply = json.replace("SETTINGS", returned.name());
        if (returned == right) assertSame(right, request(URL, LOCAL, prompt, reply));
        else reject(prompt, reply);
      }
    }
  }

  @Test public void nonSampleCannotReachLocalTransport() {
    CommandTransport transport = new CommandTransport(url -> {
      throw new AssertionError("非示例文字不得发送");
    });
    assertThrows(IllegalArgumentException.class,
        () -> transport.run(URL, LOCAL, "synthetic-09", "请打开搜索"));
  }

  @Test public void rulePathAlsoRequiresAnExactExampleAndMatchingRoute() {
    CommandTransport transport = new CommandTransport(url -> {
      throw new AssertionError("普通示例也需要检查");
    });
    assertThrows(IllegalArgumentException.class,
        () -> transport.run(URL, IsolatedEndpoint.MODEL, "synthetic-09", "请打开搜索"));
    assertThrows(CommandTransport.Failure.class,
        () -> request(URL, IsolatedEndpoint.MODEL, "打开搜索", "{" + CHOICES + "}"));
    IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
        () -> IsolatedEndpoint.sample("任意输入"));
    assertFalse(failure.getMessage().contains("下方"));
  }

  @Test public void errorsOnlySuggestAvailableTestActions() throws Exception {
    for (String mode : new String[]{LOCAL, IsolatedEndpoint.MODEL}) {
      for (int status : new int[]{301, 400, 401, 402, 403, 429, 500, 502, 503, 504}) {
        CommandTransportTest.Fake fake = new CommandTransportTest.Fake();
        fake.status = status;
        String text = assertThrows(CommandTransport.Failure.class,
            () -> new CommandTransport(url -> fake).run(URL, mode, "synthetic-09", "打开设置")).getMessage();
        for (String word : new String[]{"令牌", "额度", "填写", "计费", "域名"}) assertFalse(text.contains(word));
        if (mode.equals(LOCAL)) {
          if (status == 400) assertTrue(text.contains("版本"));
          if (status == 502) assertTrue(text.contains("识别失败"));
          if (status == 503) assertTrue(text.contains("启动配套"));
          if (status == 504) assertTrue(text.contains("超时"));
        }
        assertEquals(1, fake.statusReads);
      }
    }
  }

  @Test public void ruleModeAndOrdinaryProvidersRetainTheirResponseContract() throws IOException {
    String bare = "{" + CHOICES + "}";
    assertSame(CommandRoute.SETTINGS, request(URL, IsolatedEndpoint.MODEL, "打开设置", bare));
    String other = "https://gateway.example/v1/chat/completions";
    assertSame(CommandRoute.SETTINGS, request(other, LOCAL, "请打开搜索", bare));
    assertSame(CommandRoute.SETTINGS, request(other, LOCAL, "打开搜索",
        "{\"model\":\"alias\"," + CHOICES + "}"));
  }
}
