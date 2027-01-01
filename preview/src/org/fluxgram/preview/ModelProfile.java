// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Offline settings only. A syntactically valid host is not authorization to connect to it. */
public final class ModelProfile {
  private static final int MAX_JSON = 65536, MAX_MODELS = 256;
  private static final Pattern SECRET = Pattern.compile(
      "(?i)(?:(?:^|[^a-z0-9])sk[-_]|(?:api[-_ ]?key|bearer|token|secret|password)[-_: ]|"
          + "gh[pousr]_|github_pat_|AIza|AKIA|eyJ[A-Za-z0-9_-]{8}|[A-Za-z0-9]{32})");
  private static final Pattern HOST_LABEL =
      Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
  private static final Pattern MODEL = Pattern.compile(
      "[A-Za-z0-9][A-Za-z0-9._:+-]*(?:/[A-Za-z0-9][A-Za-z0-9._:+-]*)?");
  public final String provider, endpoint, model, purpose;
  final String source;
  private final String key;

  private ModelProfile(String provider, String endpoint, String key, String model, String purpose, String source) {
    this.source = source;
    this.provider = provider;
    this.endpoint = endpoint;
    this.key = key;
    this.model = model;
    this.purpose = purpose;
  }

  public static ModelProfile create(
      String provider, String endpoint, String key, String model, String purpose) {
    return create(provider, endpoint, key, model, purpose, "手动输入");
  }

  static ModelProfile create(
      String provider, String endpoint, String key, String model, String purpose, String source) {
    if (provider == null || !provider.matches("[a-zA-Z0-9一-鿿][a-zA-Z0-9一-鿿 ._()-]{0,39}")
        || provider.endsWith(" ") || SECRET.matcher(provider).find()
        || key == null || !key.matches("[A-Za-z0-9._+/=-]{8,512}")
        || !("简报".equals(purpose) || "起草".equals(purpose))
        || !("手动输入".equals(source) || "粘贴列表".equals(source) || "演示列表".equals(source))) {
      throw invalid();
    }
    String base = endpoint(endpoint);
    String id = modelId(model);
    String secret = key.toLowerCase(Locale.ROOT);
    for (String value : new String[] {provider, base, id}) {
      if (value.toLowerCase(Locale.ROOT).contains(secret)) throw invalid();
    }
    return new ModelProfile(provider, base, key, id, purpose, source);
  }

  private static String endpoint(String value) {
    if (value == null || value.length() < 12 || value.length() > 265 || !value.startsWith("https://")
        || SECRET.matcher(value).find()) throw invalid();
    String base = value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    String host = base.substring(8, base.endsWith("/v1") ? base.length() - 3 : base.length());
    if (host.length() > 253 || !host.matches("[a-zA-Z0-9.-]+")) throw invalid();
    host = host.toLowerCase(Locale.ROOT);
    for (String suffix : new String[] {"nip.io", "sslip.io", "localtest.me", "lvh.me"}) {
      if (host.equals(suffix) || host.endsWith("." + suffix)) throw invalid();
    }
    String[] labels = host.split("\\.", -1);
    if (labels.length < 2 || !labels[labels.length - 1].matches("[a-z]{2,63}")) throw invalid();
    for (String part : labels) {
      if (!HOST_LABEL.matcher(part).matches() || part.startsWith("xn--")
          || part.matches("localhost|local|internal|lan|home|intranet|corp|onion|arpa|localdomain"))
        throw invalid();
    }
    return "https://" + host + (base.endsWith("/v1") ? "/v1" : "");
  }

  private static String modelId(String id) {
    if (id == null || id.length() > 128 || !MODEL.matcher(id).matches()
        || id.contains("..") || SECRET.matcher(id).find()) throw invalid();
    return id;
  }

  public String label() {
    return provider + " · " + model + " · " + purpose;
  }

  /** Contains the secret. Pass directly to the encrypted store, never to UI or logs. */
  public String encode() {
    // Every field excludes line breaks. Reject unknown versions and extra fields on restore.
    return "v1\n" + provider + "\n" + endpoint + "\n" + key + "\n" + model + "\n" + purpose + "\n" + source;
  }

  public static ModelProfile decode(String encoded) {
    if (encoded == null || encoded.length() > 1024) throw invalid();
    String[] parts = encoded.split("\n", -1);
    if (parts.length != 7 || !"v1".equals(parts[0])) throw invalid();
    return create(parts[1], parts[2], parts[3], parts[4], parts[5], parts[6]);
  }

  /** Read pasted /models data atomically. Count input entries before deduplicating in order. */
  public static List<String> models(String json) {
    checkJson(json);
    try (JsonReader reader = new JsonReader(new StringReader(json))) {
      reader.setLenient(false);
      Set<String> ids = new LinkedHashSet<>();
      Set<String> fields = new HashSet<>();
      reader.beginObject();
      while (reader.hasNext()) {
        String name = field(reader, fields);
        if ("data".equals(name)) {
          reader.beginArray();
          int entries = 0;
          while (reader.hasNext()) {
            if (++entries > MAX_MODELS) throw invalid();
            ids.add(readModel(reader));
          }
          reader.endArray();
        } else if ("object".equals(name)) {
          expect(reader, "list");
        } else {
          reader.skipValue();
        }
      }
      reader.endObject();
      if (ids.isEmpty() || reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
      return Collections.unmodifiableList(new ArrayList<>(ids));
    } catch (IOException | RuntimeException malformed) {
      // Parser exceptions can include the pasted response.
      throw invalid();
    }
  }

  // Android JsonReader accepts some non-JSON escapes even with leniency disabled.
  // Limit the nesting of ignored metadata as well as the model list itself.
  static void checkJson(String json) {
    if (json == null || json.length() > MAX_JSON) throw invalid();
    boolean quoted = false;
    int depth = 0;
    for (int i = 0; i < json.length(); i++) {
      char c = json.charAt(i);
      if (c == '"') quoted = !quoted;
      else if (quoted) {
        if (c < 32) throw invalid();
        if (c == '\\' && (++i == json.length() || "\"\\/bfnrtu".indexOf(json.charAt(i)) < 0))
          throw invalid();
      } else if (c == '{' || c == '[') {
        if (++depth > 16) throw invalid();
      } else if (c == '}' || c == ']') {
        if (--depth < 0) throw invalid();
      }
    }
    if (quoted || depth != 0) throw invalid();
  }

  private static String readModel(JsonReader reader) throws IOException {
    reader.beginObject();
    String id = null;
    Set<String> fields = new HashSet<>();
    while (reader.hasNext()) {
      String name = field(reader, fields);
      if ("id".equals(name)) {
        if (reader.peek() != JsonToken.STRING) throw invalid();
        id = modelId(reader.nextString());
      } else if ("object".equals(name)) {
        expect(reader, "model");
      } else {
        reader.skipValue();
      }
    }
    reader.endObject();
    if (id == null) throw invalid();
    return id;
  }

  static String field(JsonReader reader, Set<String> fields) throws IOException {
    String name = reader.nextName();
    if ("error".equals(name) || !fields.add(name)) throw invalid();
    return name;
  }

  static void expect(JsonReader reader, String type) throws IOException {
    if (reader.peek() != JsonToken.STRING || !type.equals(reader.nextString())) throw invalid();
  }

  private static IllegalArgumentException invalid() {
    return new IllegalArgumentException("请检查模型配置或列表格式");
  }
}
