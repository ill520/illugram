package org.fluxgram.core;

import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static org.fluxgram.core.AirportParser.*;

/** 有界的配置子集。只识别根 proxies 序列、节点映射和 VMess 的扁平 JSON。 */
final class AirportConfig {
  private AirportConfig() {}
  private static final Pattern ROOT = Pattern.compile("[^:]{1,128}: *&([A-Za-z0-9_-]{1,64})(?: +(.*))?");
  private static final Pattern ANCHORED = Pattern.compile("(?s)&([A-Za-z0-9_-]{1,64})[ \n](.*)");
  private static final Pattern ALIAS = Pattern.compile("\\*[A-Za-z0-9_-]{1,64}");

  static void yaml(String text, AirportParser out) {
    boolean seen = false, active = false;
    int indent = -1;
    StringBuilder block = null;
    Map<String,String> anchors = new HashMap<>();
    String template = null;
    for (String raw : text.split("\n")) {
      out.checkTime();
      String line = uncomment(raw);
      if (line.trim().isEmpty()) continue;
      int level = indent(line);
      String value = line.trim();
      boolean item = value.equals("-") || value.startsWith("- ");
      if (level == 0 && !item) {
        if (template != null) remember(anchors, template, block.toString());
        else if (block != null) out.entry(block.toString(), anchors);
        block = null;
        template = null;
        active = false;
        if (!value.matches("proxies *:.*")) {
          Matcher m = ROOT.matcher(value);
          if (m.matches()) {
            template = m.group(1);
            block = new StringBuilder(m.group(2) == null ? "" : m.group(2));
          }
          continue;
        }
        require(!seen);
        seen = true;
        String rest = value.substring(value.indexOf(':') + 1).trim();
        if (rest.isEmpty()) active = true;
        else {
          require(rest.startsWith("[") && rest.endsWith("]"));
          for (String node : split(rest.substring(1, rest.length()-1))) out.entry(node, anchors);
        }
      } else if (template != null) {
        block.append('\n').append(line);
        require(block.length() <= MAX_LINE, "limit");
      } else if (active) {
        if (item && (indent < 0 || level == indent)) {
          if (block != null) out.entry(block.toString(), anchors);
          indent = level;
          block = new StringBuilder();
          String first = value.substring(1).trim();
          if (!first.isEmpty()) block.append(line.substring(0,level)).append("  ").append(first);
        } else {
          require(block != null && level > indent);
          block.append('\n').append(line);
        }
        require(block.length() <= MAX_LINE, "limit");
      }
    }
    if (template != null) remember(anchors, template, block.toString());
    else if (block != null) out.entry(block.toString(), anchors);
    require(seen);
  }

  private static void remember(Map<String,String> anchors, String key, String source) {
    require(source.length() <= MAX_LINE && (anchors.size() < 128 || anchors.containsKey(key)), "limit");
    // 同名定义无法安全判断引用目标，后续使用时按无效条目处理。
    anchors.put(key, anchors.containsKey(key) ? null : source);
  }

  static Map<String,String> node(String text, Map<String,String> anchors, Consumer<Map<String,String>> mask) {
    String trimmed = text.trim();
    Matcher m = ANCHORED.matcher(trimmed);
    if (m.matches()) {
      text = m.group(2);
      remember(anchors, m.group(1), text);
      trimmed = text.trim();
    }
    boolean reference = ALIAS.matcher(trimmed).matches();
    Map<String,String> fields = reference ? new LinkedHashMap<>() : map(text, false, mask);
    String alias = reference ? trimmed : fields.remove("<<");
    if (alias == null) return fields;
    String source = anchors.get(alias.substring(1));
    require(source != null);
    require(source.length() + text.length() <= MAX_LINE, "limit");
    // 只读一次映射，不递归调用 node，也不对原文做字符串替换。
    // 模板口令即使被覆盖，也不能出现在任何节点名里。
    Map<String,String> defaults = map(source, false, mask);
    require(!defaults.containsKey("<<"));
    Set<String> overridden = new HashSet<>();
    for (String key : fields.keySet()) overridden.add(key.split("\\.",2)[0]);
    for (Map.Entry<String,String> e : defaults.entrySet())
      if (!overridden.contains(e.getKey().split("\\.",2)[0])) fields.put(e.getKey(), e.getValue());
    require(fields.size() <= 64);
    return fields;
  }

  private static int indent(String s) {
    int i = 0;
    while (i < s.length() && s.charAt(i) == ' ') i++;
    require(i == s.length() || s.charAt(i) != '\t');
    return i;
  }

  private static String uncomment(String line) {
    char quote = 0;
    for (int i=0; i<line.length(); i++) {
      char c = line.charAt(i);
      if (quote != 0) {
        if (quote == '"' && c == '\\') i++;
        else if (c == quote) quote = 0;
      } else if (c == '\'' || c == '"') quote = c;
      else if (c == '#' && (i == 0 || Character.isWhitespace(line.charAt(i-1))))
        return line.substring(0, i);
    }
    return line;
  }

  static Map<String,String> map(String text, boolean json, Consumer<Map<String,String>> mask) {
    Map<String,String> result = new LinkedHashMap<>();
    try {
      readMap(text, json, result);
      return result;
    } finally {
      // 后续字段不支持时，已读到的口令也必须参与遮蔽。
      mask.accept(result);
    }
  }

  private static void readMap(String text, boolean json, Map<String,String> result) {
    Set<String> keys = new HashSet<>();
    String trimmed = text.trim();
    if (trimmed.startsWith("{")) {
      flow(trimmed, json, "", result, keys, 0);
    } else {
      require(!json);
      int[] levels = new int[5];
      String[] prefixes = new String[5];
      prefixes[0] = "";
      int depth = 0;
      boolean first = true, expectChild = false;
      for (String line : text.split("\n")) {
        if (line.trim().isEmpty()) continue;
        int n = indent(line);
        if (first) { levels[0] = n; first = false; }
        if (expectChild) {
          require(n > levels[depth] && depth < 4);
          levels[++depth] = n;
        } else {
          while (depth > 0 && n < levels[depth]) depth--;
          require(n == levels[depth]);
        }
        String parent = pair(line.trim(), false, prefixes[depth], result, keys, depth);
        expectChild = parent != null;
        if (expectChild) {
          require(depth < 4);
          prefixes[depth+1] = parent;
        }
      }
      require(!expectChild);
    }
    require(!result.isEmpty());
  }

  private static void flow(String s, boolean json, String prefix, Map<String,String> result,
      Set<String> keys, int depth) {
    require(depth <= 4 && s.endsWith("}"));
    String content = s.substring(1, s.length()-1);
    require(!content.trim().isEmpty());
    for (String item : split(content))
      require(pair(item, json, prefix, result, keys, depth) == null);
  }

  private static String pair(String item, boolean json, String prefix, Map<String,String> result,
      Set<String> keys, int depth) {
    int colon = item.indexOf(':');
    require(colon > 0 && keys.size() < 64);
    String rawKey = item.substring(0,colon).trim();
    if (!json && depth == 0 && rawKey.equals("<<")) {
      String alias = item.substring(colon+1).trim();
      require(keys.add(rawKey) && ALIAS.matcher(alias).matches());
      result.put(rawKey,alias);
      return null;
    }
    require(!json || rawKey.startsWith("\""));
    String part = scalar(rawKey, false).toLowerCase(Locale.ROOT);
    require(part.matches("[a-z][a-z0-9_-]{0,63}"));
    String key = prefix + part;
    require(keys.add(key));
    String value = item.substring(colon+1).trim();
    if (value.isEmpty()) return key + ".";
    require(!value.startsWith("["), "options");
    if (value.startsWith("{")) {
      require(!json);
      flow(value, false, key + ".", result, keys, depth + 1);
    } else result.put(key, scalar(value, json));
    return null;
  }

  private static List<String> split(String body) {
    List<String> items = new ArrayList<>();
    if (body.trim().isEmpty()) return items;
    int start = 0, depth = 0;
    char quote = 0;
    for (int i=0; i<body.length(); i++) {
      char c = body.charAt(i);
      if (quote != 0) {
        if (quote == '"' && c == '\\') i++;
        else if (c == quote) quote = 0;
      } else if (c == '\'' || c == '"') quote = c;
      else if (c == '{') require(++depth <= 5);
      else if (c == '}') require(--depth >= 0);
      else if (c == ',' && depth == 0) {
        require(items.size() < AirportPool.MAX_NODES, "limit");
        items.add(body.substring(start,i).trim());
        start = i+1;
      }
    }
    require(quote == 0 && depth == 0);
    items.add(body.substring(start).trim());
    return items;
  }

  private static String scalar(String s, boolean json) {
    require(!s.isEmpty() && s.length() <= 4096);
    char quote = s.charAt(0);
    if (quote != '"' && (json || quote != '\'')) {
      require(!json || s.matches("0|[1-9][0-9]*|true|false"));
      require("!&*|>[]{},%".indexOf(quote) < 0 && !s.contains(": "));
      return s;
    }
    int last = s.length() - 1;
    require(last > 0 && s.charAt(last) == quote);
    StringBuilder out = new StringBuilder();
    for (int i=1; i<last; i++) {
      char c = s.charAt(i);
      if (c == quote) require(quote == '\'' && ++i < last && s.charAt(i) == quote);
      if (quote == '"' && c == '\\') {
        require(++i < last);
        c = s.charAt(i);
        if (c == 'u') {
          require(i+4 < last && s.substring(i+1,i+5).matches("[0-9a-fA-F]{4}"));
          c = (char) Integer.parseInt(s.substring(i+1,i+5),16);
          i += 4;
        } else require(c == '/' || c == '"' || c == '\\');
      }
      out.append(c);
    }
    return out.toString();
  }
}
