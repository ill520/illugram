// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.fluxgram.preview.ModelProvider.Error;
import org.fluxgram.preview.ModelProvider.Failure;
import org.fluxgram.preview.ModelProvider.Protocol;
import org.fluxgram.preview.OfflineModelProvider.Reply;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public class OfflineModelProviderTest {
  private static final String LIST = "{\"data\":[{\"id\":\"demo-chat\"}]}";
  private static final String CHAT = "{\"model\":\"demo-chat\",\"choices\":[{\"message\":"
      + "{\"role\":\"assistant\",\"content\":\"演练成功\"}}]}";
  private static final String MESSAGES = "{\"model\":\"demo-messages\",\"role\":\"assistant\","
      + "\"content\":[{\"type\":\"text\",\"text\":\"演练成功\"}]}";
  private static final String PRIVATE = "private-test-marker";

  private interface Action { void run() throws Failure; }

  private static void fails(Error error, Action action) {
    Failure failure = assertThrows(Failure.class, action::run);
    assertEquals(error, failure.error);
    assertEquals(error.label, failure.getMessage());
    assertFalse(failure.toString().contains(PRIVATE));
    assertNull(failure.getCause());
  }

  @Test public void manualSelectionIsScopedAndRateLimitExpiresWithoutAutomaticRetry() throws Exception {
    ModelProvider chat = new OfflineModelProvider(Protocol.OPENAI);
    ModelProvider messages = new OfflineModelProvider(Protocol.ANTHROPIC);
    fails(Error.SELECT, () -> chat.test("demo-chat"));
    List<String> catalog = chat.models();
    assertEquals(Arrays.asList("demo-chat", "demo-chat-mini"), catalog);
    assertThrows(UnsupportedOperationException.class, () -> catalog.add("fake"));
    assertEquals(Arrays.asList("demo-messages", "demo-messages-mini"), messages.models());
    fails(Error.SELECT, () -> chat.test(null));
    fails(Error.SELECT, () -> chat.test("demo-messages"));
    fails(Error.SELECT, () -> messages.test("demo-chat"));
    assertEquals("演练成功", chat.test("demo-chat-mini"));
    assertEquals("演练成功", messages.test("demo-messages"));
    ShadowSystemClock.advanceBy(Duration.ofMillis(1999));
    fails(Error.LIMITED, () -> chat.test("demo-chat"));
    ShadowSystemClock.advanceBy(Duration.ofMillis(1));
    assertEquals("演练成功", chat.test("demo-chat"));
  }

  @Test public void bothOperationsUseOnlyExpectedHeadersAndSyntheticMessage() throws Exception {
    for (Protocol protocol : Protocol.values()) {
      boolean open = protocol == Protocol.OPENAI;
      String id = open ? "demo-chat" : "demo-messages";
      AtomicInteger count = new AtomicInteger();
      ModelProvider provider = new OfflineModelProvider(protocol, (method, path, headers, body) -> {
        boolean list = count.getAndIncrement() == 0;
        assertEquals(list ? "GET" : "POST", method);
        assertEquals(list ? "/v1/models" : open ? "/v1/chat/completions" : "/v1/messages", path);
        assertEquals((open ? 1 : 2) + (list ? 0 : 1), headers.size());
        if (open) {
          assertEquals("Bearer offline-placeholder", headers.get("Authorization"));
        } else {
          assertEquals("offline-placeholder", headers.get("x-api-key"));
          assertEquals("2023-06-01", headers.get("anthropic-version"));
        }
        if (list) {
          assertNull(body);
          return new Reply(200, LIST.replace("demo-chat", id));
        }
        assertEquals("application/json", headers.get("Content-Type"));
        try {
          JSONObject request = new JSONObject(body);
          assertEquals(3, request.length());
          assertEquals(id, request.getString("model"));
          assertEquals(32, request.getInt(open ? "max_completion_tokens" : "max_tokens"));
          assertEquals(1, request.getJSONArray("messages").length());
          JSONObject message = request.getJSONArray("messages").getJSONObject(0);
          assertEquals(2, message.length());
          assertEquals("user", message.get("role"));
          assertEquals("请只回复「演练成功」。", message.get("content"));
        } catch (JSONException e) {
          throw new AssertionError(e);
        }
        return new Reply(200, open ? CHAT : MESSAGES);
      });
      assertEquals(Arrays.asList(id), provider.models());
      assertEquals("演练成功", provider.test(id));
      assertEquals(2, count.get());
    }
  }

  @Test public void invalidOrFailedRefreshRevokesSelectionAndHidesRawErrors() throws Exception {
    for (String raw : Arrays.asList(null, "", PRIVATE, LIST + "{}", LIST.replace("demo-chat", PRIVATE),
        LIST.replace("demo-chat", "demo-messages"), "{\"data\":[]}")) {
      AtomicInteger calls = new AtomicInteger();
      ModelProvider p = new OfflineModelProvider(Protocol.OPENAI, (method, path, headers, body) ->
          new Reply(200, calls.incrementAndGet() == 1 ? LIST : raw));
      p.models();
      fails(Error.INVALID, p::models);
      fails(Error.SELECT, () -> p.test("demo-chat"));
      assertEquals(2, calls.get());
    }
    for (int code : new int[] {302, 400, 401, 403, 408, 429, 503, -1, -2}) {
      AtomicInteger calls = new AtomicInteger();
      ModelProvider p = new OfflineModelProvider(Protocol.OPENAI, (method, path, headers, body) -> {
        calls.incrementAndGet();
        if (code == -1) throw new IOException(PRIVATE);
        if (code == -2) throw new IllegalStateException(PRIVATE);
        return new Reply(code, PRIVATE);
      });
      Error expected = code == 401 || code == 403 ? Error.AUTH : code == 429 ? Error.LIMITED
          : code == 302 || code == 400 ? Error.INVALID : Error.UNAVAILABLE;
      fails(expected, p::models);
      assertEquals(1, calls.get());
    }
  }

  @Test public void serviceThrottleStopsRepeatedCalls() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    ModelProvider provider = new OfflineModelProvider(Protocol.OPENAI, (method, path, headers, body) -> {
      int count = calls.incrementAndGet();
      if (count == 1) return new Reply(200, LIST);
      return count == 2 ? new Reply(429, PRIVATE) : new Reply(200, CHAT);
    });
    provider.models();
    fails(Error.LIMITED, () -> provider.test("demo-chat"));
    fails(Error.LIMITED, () -> provider.test("demo-chat"));
    assertEquals(2, calls.get());
    ShadowSystemClock.advanceBy(Duration.ofSeconds(2));
    assertEquals("演练成功", provider.test("demo-chat"));
  }

  @Test public void throttledListCannotBeRefreshedDuringCooldown() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    ModelProvider provider = new OfflineModelProvider(Protocol.OPENAI, (method, path, headers, body) ->
        calls.incrementAndGet() == 1 ? new Reply(429, PRIVATE) : new Reply(200, LIST));
    fails(Error.LIMITED, provider::models);
    fails(Error.LIMITED, provider::models);
    assertEquals(1, calls.get());
    ShadowSystemClock.advanceBy(Duration.ofSeconds(2));
    assertEquals(Arrays.asList("demo-chat"), provider.models());
  }

  @Test public void onlyOneFixedAssistantTextForSelectedModelIsAccepted() throws Exception {
    for (Protocol protocol : Protocol.values()) {
      boolean open = protocol == Protocol.OPENAI;
      String valid = open ? CHAT : MESSAGES;
      String id = open ? "demo-chat" : "demo-messages";
      for (String raw : Arrays.asList(null, "", "{}", valid + "{}", open ? MESSAGES : CHAT,
          valid.replace(id, id + "-mini"), valid.replace("assistant", "user"),
          valid.replace("演练成功", PRIVATE), valid.replace("}]", "},{}]"),
          valid.replaceFirst("\\{", "{\"error\":null,"),
          valid.replaceFirst("\\{", "{\"model\":\"" + id + "\","),
          valid.replace("演练成功", new String(new char[65537]).replace('\0', 'a')))) {
        ModelProvider p = new OfflineModelProvider(protocol, (method, path, headers, body) ->
            new Reply(200, body == null ? LIST.replace("demo-chat", id) : raw));
        p.models();
        fails(Error.INVALID, () -> p.test(id));
      }
    }
  }
}
