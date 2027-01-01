// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import android.os.SystemClock;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** In-process, single-page protocol rehearsal. Each session belongs to one UI thread. */
final class OfflineModelProvider implements ModelProvider {
  static final String PROMPT = "请只回复「演练成功」。";
  private static final String ACK = "演练成功";
  private static final long INTERVAL_MS = 2000;

  interface Service {
    Reply exchange(String method, String path, Map<String, String> headers, String body)
        throws IOException;
  }

  static final class Reply {
    final int status;
    final String body;
    Reply(int status, String body) { this.status = status; this.body = body; }
  }

  private final Protocol protocol;
  private final Service service;
  private List<String> catalog = Collections.emptyList();
  private long nextTest, retryAfter;

  OfflineModelProvider(Protocol protocol) {
    this(protocol, new Fixture(protocol));
  }

  OfflineModelProvider(Protocol protocol, Service service) {
    if (protocol == null || service == null) throw new IllegalArgumentException();
    this.protocol = protocol;
    this.service = service;
  }

  @Override public Protocol protocol() { return protocol; }

  @Override public List<String> models() throws Failure {
    catalog = Collections.emptyList();
    String raw = call("/v1/models", null);
    try {
      List<String> ids = ModelProfile.models(raw);
      for (String id : ids) {
        if (!Fixture.accepts(protocol, id)) throw new Failure(Error.INVALID);
      }
      catalog = ids;
      return ids;
    } catch (IllegalArgumentException malformed) {
      throw new Failure(Error.INVALID);
    }
  }

  @Override public String test(String selectedId) throws Failure {
    if (selectedId == null || !catalog.contains(selectedId)) throw new Failure(Error.SELECT);
    long now = SystemClock.elapsedRealtime();
    if (now < nextTest) throw new Failure(Error.LIMITED);
    nextTest = now + INTERVAL_MS;
    String limit = protocol == Protocol.OPENAI ? "max_completion_tokens" : "max_tokens";
    String body = "{\"model\":" + JSONObject.quote(selectedId) + ",\"" + limit
        + "\":32,\"messages\":[{\"role\":\"user\",\"content\":" + JSONObject.quote(PROMPT) + "}]}";
    return parse(call(protocol.path, body), selectedId);
  }

  private String call(String path, String body) throws Failure {
    if (SystemClock.elapsedRealtime() < retryAfter) throw new Failure(Error.LIMITED);
    Map<String, String> headers = new HashMap<>();
    if (protocol == Protocol.OPENAI) {
      headers.put("Authorization", "Bearer offline-placeholder");
    } else {
      headers.put("x-api-key", "offline-placeholder");
      headers.put("anthropic-version", "2023-06-01");
    }
    if (body != null) headers.put("Content-Type", "application/json");
    Reply reply;
    try {
      reply = service.exchange(body == null ? "GET" : "POST", path,
          Collections.unmodifiableMap(headers), body);
    } catch (IOException | RuntimeException unavailable) {
      throw new Failure(Error.UNAVAILABLE);
    }
    if (reply == null) throw new Failure(Error.INVALID);
    if (reply.status == 401 || reply.status == 403) throw new Failure(Error.AUTH);
    if (reply.status == 429) {
      retryAfter = SystemClock.elapsedRealtime() + INTERVAL_MS;
      throw new Failure(Error.LIMITED);
    }
    if (reply.status == 408 || reply.status >= 500) throw new Failure(Error.UNAVAILABLE);
    if (reply.status != 200) throw new Failure(Error.INVALID);
    return reply.body;
  }

  // This subset accepts one complete assistant text, never tools, extra choices or arbitrary output.
  private String parse(String raw, String id) throws Failure {
    boolean openAI = protocol == Protocol.OPENAI;
    try {
      ModelProfile.checkJson(raw);
      try (JsonReader reader = new JsonReader(new StringReader(raw))) {
        reader.beginObject();
        Set<String> seen = new HashSet<>();
        String text = null;
        while (reader.hasNext()) {
          String field = ModelProfile.field(reader, seen);
          if ("model".equals(field)) {
            ModelProfile.expect(reader, id);
          } else if (!openAI && "role".equals(field)) {
            ModelProfile.expect(reader, "assistant");
          } else if ((openAI ? "choices" : "content").equals(field)) {
            reader.beginArray();
            if (openAI) {
              reader.beginObject();
              if (!"message".equals(reader.nextName())) throw new Failure(Error.INVALID);
            }
            text = readText(reader, openAI);
            if (openAI) reader.endObject();
            reader.endArray();
          } else {
            throw new Failure(Error.INVALID);
          }
        }
        reader.endObject();
        if (!seen.contains("model") || (!openAI && !seen.contains("role"))
            || !ACK.equals(text) || reader.peek() != JsonToken.END_DOCUMENT)
          throw new Failure(Error.INVALID);
        return text;
      }
    } catch (IOException | RuntimeException malformed) {
      throw new Failure(Error.INVALID);
    }
  }

  private static String readText(JsonReader reader, boolean openAI) throws IOException, Failure {
    reader.beginObject();
    Set<String> seen = new HashSet<>();
    String text = null;
    while (reader.hasNext()) {
      String field = ModelProfile.field(reader, seen);
      if ((openAI ? "role" : "type").equals(field)) {
        ModelProfile.expect(reader, openAI ? "assistant" : "text");
      } else if ((openAI ? "content" : "text").equals(field) && reader.peek() == JsonToken.STRING) {
        text = reader.nextString();
      } else {
        throw new Failure(Error.INVALID);
      }
    }
    reader.endObject();
    if (seen.size() != 2) throw new Failure(Error.INVALID);
    return text;
  }

  /** Checks the caller's protocol independently of the request builder. No sockets or persistence. */
  private static final class Fixture implements Service {
    private final Protocol protocol;
    Fixture(Protocol protocol) { this.protocol = protocol; }

    static boolean accepts(Protocol protocol, String id) {
      return protocol == Protocol.OPENAI ? "demo-chat".equals(id) || "demo-chat-mini".equals(id)
          : "demo-messages".equals(id) || "demo-messages-mini".equals(id);
    }

    @Override public Reply exchange(String method, String path, Map<String, String> headers, String body) {
      boolean openAI = protocol == Protocol.OPENAI;
      boolean auth = openAI ? "Bearer offline-placeholder".equals(headers.get("Authorization"))
          : "offline-placeholder".equals(headers.get("x-api-key"))
              && "2023-06-01".equals(headers.get("anthropic-version"));
      if (!auth) return new Reply(401, "");
      if ("GET".equals(method) && "/v1/models".equals(path) && body == null) {
        return new Reply(200, openAI
            ? "{\"object\":\"list\",\"data\":[{\"id\":\"demo-chat\"},{\"id\":\"demo-chat-mini\"}]}"
            : "{\"has_more\":false,\"data\":[{\"id\":\"demo-messages\"},{\"id\":\"demo-messages-mini\"}]}");
      }
      if (!"POST".equals(method) || !(openAI ? "/v1/chat/completions" : "/v1/messages").equals(path)
          || !"application/json".equals(headers.get("Content-Type")) || body == null)
        return new Reply(400, "");
      try {
        JSONObject request = new JSONObject(body);
        String id = request.getString("model");
        JSONArray messages = request.getJSONArray("messages");
        JSONObject message = messages.getJSONObject(0);
        if (request.length() != 3 || !accepts(protocol, id)
            || request.getInt(openAI ? "max_completion_tokens" : "max_tokens") != 32
            || messages.length() != 1 || message.length() != 2 || !"user".equals(message.get("role"))
            || !PROMPT.equals(message.get("content"))) return new Reply(400, "");
        return new Reply(200, "{\"model\":" + JSONObject.quote(id) + (openAI
            ? ",\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"演练成功\"}}]}"
            : ",\"role\":\"assistant\",\"content\":[{\"type\":\"text\",\"text\":\"演练成功\"}]}"));
      } catch (JSONException badRequest) {
        return new Reply(400, "");
      }
    }
  }
}
