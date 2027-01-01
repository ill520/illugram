// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import org.fluxgram.ui.UiText;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONObject;

/** Stateless Chat Completions adapter. It has no Telegram imports or account context. */
final class CommandProtocol {
  static final int LIMIT = 65_536;

  private CommandProtocol() {}

  static byte[] encode(String model, String command) {
    String body = "{\"model\":" + JSONObject.quote(model)
        + ",\"stream\":false,\"store\":false,\"max_completion_tokens\":128,\"messages\":[{\"role\":\"system\",\"content\":"
        + JSONObject.quote(CommandRoute.instructions()) + "},{\"role\":\"user\",\"content\":"
        + JSONObject.quote(command) + "}]}";
    return body.getBytes(StandardCharsets.UTF_8);
  }

  static CommandRoute decode(byte[] bytes) throws IOException {
    return decode(bytes, null);
  }

  // Ordinary providers may omit the model or return a provider-specific alias.
  static CommandRoute decode(byte[] bytes, String requiredModel) throws IOException {
    try {
      require(bytes != null && bytes.length <= LIMIT);
      String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
      try (JsonReader reader = new JsonReader(new StringReader(text))) {
        reader.setLenient(false);
        reader.beginObject();
        Set<String> names = new HashSet<>();
        CommandRoute route = null;
        while (reader.hasNext()) {
          String name = unique(reader, names);
          if ("choices".equals(name)) {
            reader.beginArray();
            route = choice(reader);
            reader.endArray();
          } else if ("error".equals(name)) {
            reader.nextNull();
          } else if (requiredModel != null && "model".equals(name)) {
            require(requiredModel.equals(string(reader)));
          } else {
            reader.skipValue();
          }
        }
        reader.endObject();
        require(requiredModel == null || names.contains("model"));
        require(route != null && reader.peek() == JsonToken.END_DOCUMENT);
        return route;
      }
    } catch (IOException | RuntimeException invalid) {
      throw new IOException(UiText.pick("模型未返回单个完整的页面指令。", "The model didn’t return a single complete page command."));
    }
  }

  private static CommandRoute choice(JsonReader reader) throws IOException {
    reader.beginObject();
    Set<String> names = new HashSet<>();
    CommandRoute route = null;
    boolean completed = false;
    while (reader.hasNext()) {
      String name = unique(reader, names);
      switch (name) {
        case "index": require(reader.peek() == JsonToken.NUMBER && reader.nextInt() == 0); break;
        case "finish_reason": completed = "stop".equals(string(reader)); break;
        case "message": route = message(reader); break;
        case "delta": throw new IOException();
        default: reader.skipValue();
      }
    }
    reader.endObject();
    require(completed && route != null);
    return route;
  }

  private static CommandRoute message(JsonReader reader) throws IOException {
    reader.beginObject();
    Set<String> names = new HashSet<>();
    boolean assistant = false;
    CommandRoute route = null;
    while (reader.hasNext()) {
      String name = unique(reader, names);
      switch (name) {
        case "role": assistant = "assistant".equals(string(reader)); break;
        case "content": route = CommandRoute.valueOf(string(reader)); break;
        case "tool_calls":
        case "function_call":
        case "refusal": reader.nextNull(); break;
        default: reader.skipValue();
      }
    }
    reader.endObject();
    require(assistant && route != null);
    return route;
  }

  private static String unique(JsonReader reader, Set<String> names) throws IOException {
    String name = reader.nextName();
    require(names.add(name));
    return name;
  }

  private static String string(JsonReader reader) throws IOException {
    require(reader.peek() == JsonToken.STRING);
    return reader.nextString();
  }

  private static void require(boolean yes) throws IOException {
    if (!yes) throw new IOException();
  }
}
