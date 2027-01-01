// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;

import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public class ModelProfileTest {
  private static final String KEY = "sk-synthetic-test-only";
  private static final String BASE = "https://api.example.com/v1";

  private static void rejected(Runnable action) {
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class, action::run);
    assertNull(e.getCause());
    assertFalse(e.getMessage().contains(KEY));
  }

  private static ModelProfile create(String endpoint) {
    return ModelProfile.create("示例模型", endpoint, KEY, "sample/text-1.0:free", "简报");
  }

  @Test
  public void offlineSettingsRoundTripWithExplicitPurposeAndPrivateKey() {
    for (String purpose : Arrays.asList("简报", "起草")) {
      ModelProfile p = ModelProfile.create("OpenAI 兼容", "https://API.Example.com/v1/",
          KEY, "example/text:demo", purpose);
      assertEquals(BASE, p.endpoint);
      assertEquals("example/text:demo", p.model);
      assertEquals("OpenAI 兼容", p.provider);
      assertEquals(purpose, p.purpose);
      assertFalse(p.label().contains(KEY));
      assertFalse(p.toString().contains(KEY));
      assertTrue(p.label().contains(purpose));
      assertTrue(p.encode().contains(KEY));
      assertEquals(p.encode(), ModelProfile.decode(p.encode()).encode());
    }
    assertEquals("https://test-2.example.com", create("https://test-2.example.com/").endpoint);
    rejected(() -> ModelProfile.create("示例", BASE, KEY, "model", "任意"));
    rejected(() -> ModelProfile.create("示例", BASE, "bad\nkey123", "model", "简报"));
    String raw = create(BASE).encode();
    for (String malformed : Arrays.asList(null, "", raw + "\n", raw.replaceFirst("v1", "v2"),
        raw.replace("https://", "http://"), raw.replace(KEY, ""), raw.replace("简报", "其他"))) {
      rejected(() -> ModelProfile.decode(malformed));
    }
  }

  @Test
  public void onlyNormalizedHttpsDomainAndOptionalV1Path() {
    for (String endpoint : Arrays.asList(null, "", "https://", "https:///v1", "https://a/v1",
        "http://api.example.com", "https://localhost", "https://api.localhost", "https://a.lan",
        "https://api.internal", "https://a.local", "https://example.com.", "https://-foo.example.com",
        "https://127.0.0.1.nip.io", "https://localhost.localdomain", "https://127.0.0.1", "https://2130706433", "https://0x7f.0x0.0x0.0x1", "https://[::1]",
        "https://api..example.com", "https://api.example.com:443", "https://api.example.com:8443",
        "https://xn--demo.example.com", "https://api.测试", "https://api.example.com@localhost",
        "https://user:pass@api.example.com", BASE + "?", BASE + "#ignored", BASE + "//",
        BASE + "/../redirect", BASE + "/%2f", BASE + "/models", BASE + "?key=" + KEY,
        BASE + "/" + KEY, BASE + "\n", BASE + "\\other", "https://api.example.com\u0000")) {
      rejected(() -> create(endpoint));
    }
  }

  @Test
  public void rejectSecretInAnyDisplayFieldEvenWithoutConventionalPrefix() {
    String key = "sampleOnly";
    rejected(() -> ModelProfile.create("sampleOnly", BASE, key, "a", "简报"));
    rejected(() -> ModelProfile.create("X SampleOnly test", BASE, key, "a", "起草"));
    rejected(() -> ModelProfile.create("A", "https://xsampleonly.example.com", key, "a", "简报"));
    rejected(() -> ModelProfile.create("A", BASE, key, "org/SAMPLEONLY-v2", "简报"));
    rejected(() -> ModelProfile.create(KEY, BASE, "different", "model", "简报"));
    rejected(() -> ModelProfile.create("test", BASE, "different", "org/" + KEY, "简报"));
    rejected(() -> create("https://" + KEY + ".example.com"));
  }

  @Test
  public void parseModelIdsInOrderAndIgnoreNestedMetadata() {
    assertEquals("task-summary", ModelProfile.create("Task-Suite", BASE,
        KEY, "task-summary", "简报").model);
    String response = "{\"object\":\"list\",\"data\":["
        + "{\"id\":\"alpha\",\"object\":\"model\",\"created\":12,\"owned_by\":\"sample\"},"
        + "{\"meta\":{\"id\":\"ignored\"},\"id\":\"org/model-1:demo\"},"
        + "{\"id\":\"alpha\"}],\"id\":\"also-ignored\"}";
    assertEquals(Arrays.asList("alpha", "org/model-1:demo"), ModelProfile.models(response));
  }

  @Test
  public void rejectMalformedOrAmbiguousResponsesAtomically() {
    String good = "{\"id\":\"valid\"}";
    for (String item : Arrays.asList("null", "false", "[]", "{}", "{\"id\":null}", "{\"id\":3}",
        "{\"id\":false}", "{\"id\":\"\"}", "{\"id\":\"bad name\"}", "{\"id\":\"../bad\"}",
        "{\"id\":\"bad\\nname\"}", "{\"id\":\"a\",\"id\":\"b\"}", "{\"id\":\"" + KEY + "\"}",
        "{\"id\":\"valid\",\"object\":\"user\"}", "{\"meta\":{\"id\":\"nested\"}}")) {
      rejected(() -> ModelProfile.models("{\"data\":[" + good + "," + item + "]}"));
    }
    String data = "\"data\":[" + good + "]";
    for (String response : Arrays.asList(null, "", "{}", "[]", "{\"data\":[]}", "{\"data\":{}}",
        "{" + data + "}{}", "{" + data + "," + data + "}", "{" + data + ",\"error\":{}}",
        "{" + data + ",\"object\":\"model\"}", "{" + data + "} " + KEY)) {
      rejected(() -> ModelProfile.models(response));
    }
  }

  @Test
  public void rejectsInvalidEscapesDeepMetadataAndUnrecognizedSources() {
    rejected(() -> ModelProfile.models("{\"data\":[{\"id\":\"bad\\qescape\"}]}"));
    StringBuilder deep = new StringBuilder("0");
    for (int i = 0; i < 20; i++) deep.insert(0, '[').append(']');
    rejected(() -> ModelProfile.models("{\"data\":[{\"id\":\"a\",\"meta\":" + deep + "}]}"));
    ModelProfile p = ModelProfile.create("Example", BASE, KEY, "demo", "简报", "演示列表");
    assertEquals("演示列表", ModelProfile.decode(p.encode()).source);
    rejected(() -> ModelProfile.decode(p.encode().replace("演示列表", "在线验证")));
    rejected(() -> ModelProfile.create("Example", BASE, KEY, "demo", "简报和起草"));
  }

  @Test
  public void boundEntryCountBeforeDeduplicationAndInputLengths() {
    StringBuilder list = new StringBuilder("{\"data\":[");
    for (int i = 0; i < 256; i++) {
      if (i > 0) list.append(',');
      list.append("{\"id\":\"same\"}");
    }
    assertEquals(Arrays.asList("same"), ModelProfile.models(list + "]}"));
    rejected(() -> ModelProfile.models(list + ",{\"id\":\"same\"}]}"));
    String longName = new String(new char[65]).replace("\0", "a-");
    rejected(() -> ModelProfile.models("{\"data\":[{\"id\":\"" + longName + "\"}]}"));
    String filler = new String(new char[65536]).replace('\0', ' ');
    rejected(() -> ModelProfile.models(filler + list + "]}"));
  }
}
