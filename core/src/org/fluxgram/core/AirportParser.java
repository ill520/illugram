package org.fluxgram.core;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static org.fluxgram.core.AirportPool.*;

/** 解析期间不做 DNS、文件、脚本、规则、外部资源或网络访问。 */
final class AirportParser {
  static final int MAX_LINE = 16384;
  private static final Pattern YAML = Pattern.compile("(?m)^proxies *:");
  private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cs}]");
  private final List<Map<String,String>> candidates = new ArrayList<>();
  private final Map<String,Integer> errors = new LinkedHashMap<>();
  private final Map<String,Integer> unsupportedTypes = new LinkedHashMap<>();
  private final Map<String,String> notices = new LinkedHashMap<>();
  private final Masks masks = new Masks();
  private final List<Integer> pending = new ArrayList<>();
  private final long started = System.nanoTime();
  private int count;

  private static final class Rejected extends IllegalArgumentException {
    final String reason;
    Rejected(String reason) { this.reason = reason; }
  }
  static void require(boolean valid) { require(valid, "invalid"); }
  static void require(boolean valid, String reason) {
    if (!valid) throw new Rejected(reason);
  }
  private static void option(boolean supported) { require(supported, "options"); }

  // 同一次解析共享预算，解码、展开与最终脱敏都不能重新计时。
  void checkTime() {
    require(!Thread.currentThread().isInterrupted() && System.nanoTime() - started < 3_000_000_000L, "timeout");
  }

  private static void checkLines(String text) {
    int lines = 0;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      require(c != '\0' && c != '\r');
      if (c == '\n') require(++lines <= 32000, "limit");
    }
  }

  private static String clean(String text) {
    text = text.replace("\r\n","\n");
    if (text.startsWith("\ufeff")) text = text.substring(1);
    checkLines(text);
    return text;
  }

  ImportResult read(String original, String subscriptionUrl) {
    try {
      checkTime();
      require(original != null);
      if (subscriptionUrl != null && !subscriptionUrl.isEmpty()) {
        require(subscriptionUrl.length() <= 8192, "limit");
        masks.parts(subscriptionUrl);
      }
      require(original.length() <= MAX_BYTES && original.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES,
          "limit");
      String text = clean(original);
      if (!text.trim().startsWith("{") && !text.contains("://") && !YAML.matcher(text).find())
        text = clean(utf8(base64(text.replaceAll("[ \t\n]",""))));
      checkTime();
      if (text.trim().startsWith("{")) new SingBox(text).read();
      else if (YAML.matcher(text).find()) AirportConfig.yaml(text, this);
      else {
        for (String line : text.split("\n")) {
          String s = line.trim();
          if (!s.isEmpty() && !s.startsWith("#")) entry(s, null);
        }
      }
      require(count > 0);
      // 全部解析完才决定显示名，防止前面的节点借名称暴露后面的凭据。
      Map<String,Node> nodes = new LinkedHashMap<>();
      for (Map<String,String> fields : candidates) {
        checkTime();
        Node n = new Node(fields, masks.hidden(fields.get("name")));
        nodes.putIfAbsent(n.id,n);
      }
      for (Map.Entry<String,String> e : notices.entrySet())
        if (masks.hiddenNotice(e.getValue())) e.setValue("");
      checkTime();
      return new ImportResult(nodes.values(), errors, candidates.size()-nodes.size(), unsupportedTypes, notices, pending);
    } catch (Rejected e) {
      return new ImportResult(Collections.emptyList(), Collections.singletonMap(e.reason,1), 0,
          Collections.emptyMap(), Collections.emptyMap(), Collections.emptyList());
    }
  }

  void entry(String text, Map<String,String> anchors) {
    checkTime();
    require(++count <= MAX_NODES && text.length() <= MAX_LINE, "limit");
    try {
      if (anchors == null && notice(text)) return;
      Map<String,String> data;
      if (anchors == null) {
        data = new LinkedHashMap<>();
        try {
          link(text, data);
        } finally {
          masks.collect(data);
        }
      } else data = AirportConfig.node(text, anchors, masks::collect);
      if (notice(data.get("name"))) return;
      checkProtocol(data.getOrDefault("type","").toLowerCase(Locale.ROOT));
      candidates.add(normalize(data));
    } catch (Rejected e) {
      rejected(e);
    }
  }

  private void rejected(Rejected e) {
    if ("limit".equals(e.reason) || "timeout".equals(e.reason)) throw e;
    errors.put(e.reason, errors.getOrDefault(e.reason,0) + 1);
  }

  private void checkProtocol(String kind) {
    require(!kind.isEmpty());
    if (!supported(kind)) {
      String label = protocolLabel(kind);
      unsupportedTypes.put(label, unsupportedTypes.getOrDefault(label,0)+1);
      throw new Rejected("unsupported");
    }
  }

  /** 只在内存里保留当前出站项。根下其他设置（包括 DNS、规则、入站）只检查 JSON 结构。 */
  private final class SingBox {
    private final String text;
    private int pos, fields, steps;
    private boolean invalid;

    SingBox(String text) { this.text = text; }

    private char peek() {
      while (pos < text.length() && " \n\t".indexOf(text.charAt(pos)) >= 0) pos++;
      return pos < text.length() ? text.charAt(pos) : 0;
    }

    private boolean consume(char c) {
      if (peek() != c) return false;
      pos++;
      return true;
    }

    void read() {
      require(consume('{'));
      boolean found = false;
      do {
        String key = string();
        require(consume(':'));
        if ("outbounds".equals(key)) {
          require(!found && consume('['));
          found = true;
          if (!consume(']')) {
            do { outbound(); } while (consume(','));
            require(consume(']'));
          }
        } else value(1, false);
      } while (consume(','));
      require(found && consume('}') && peek() == 0);
    }

    private void outbound() {
      checkTime();
      require(++count <= MAX_NODES, "limit");
      fields = 0;
      invalid = false;
      peek();
      int start = pos;
      Object item = value(1, true);
      // 分组的成员名单可能比单个节点长得多。只忽略分组，真正的节点仍限长。
      if (pos - start > MAX_LINE) {
        require(!invalid && item instanceof JsonObject && Arrays.asList("selector","urltest")
            .contains(((JsonObject)item).get("type")), "limit");
        return;
      }
      // 读完一项再判断能否转换，字段错误不影响相邻项。结构损坏则不能推测下一项的边界。
      try {
        require(!invalid && item instanceof JsonObject);
        JsonObject node = (JsonObject) item;
        String name = node.text("tag", "");
        if (notice(name)) return;
        String kind = node.text("type", "").toLowerCase(Locale.ROOT);
        if (kind.matches("selector|urltest|direct|block|dns")) return;
        if ("shadowsocks".equals(kind)) kind = "ss";
        checkProtocol(kind);
        Map<String,String> data = node.convert(kind, name);
        masks.collect(data);
        candidates.add(normalize(data));
      } catch (Rejected e) {
        rejected(e);
      }
    }

    private String string() {
      require(consume('"'));
      StringBuilder out = new StringBuilder();
      while (pos < text.length()) {
        char c = text.charAt(pos++);
        if (c == '"') return out.toString();
        require(c >= 0x20);
        if (c == '\\') {
          require(pos < text.length());
          c = text.charAt(pos++);
          if (c == 'u') {
            require(pos + 4 <= text.length());
            int code = 0;
            for (int i = 0; i < 4; i++) {
              char hex = text.charAt(pos++);
              int digit = Character.digit(hex,16);
              require(hex < 128 && digit >= 0);
              code = code * 16 + digit;
            }
            c = (char)code;
          } else {
            int escape = "\"\\/bfnrt".indexOf(c);
            require(escape >= 0);
            c = "\"\\/\b\f\n\r\t".charAt(escape);
          }
        }
        out.append(c);
      }
      throw new Rejected("invalid");
    }

    private Object value(int depth, boolean keep) {
      if ((++steps & 1023) == 0) checkTime();
      require(depth <= 16, "limit");
      if (consume('{')) {
        JsonObject obj = keep ? new JsonObject() : null;
        if (!consume('}')) {
          do {
            String key = string();
            require(consume(':'));
            if (keep && ++fields > 64) invalid = true;
            Object v = value(depth + 1, keep && !invalid);
            if (keep) {
              if (v instanceof String) {
                String s = (String)v;
                if (JSON_PRIVATE.matcher(key).matches()) masks.add(s);
                if (s.length() <= MAX_LINE && (key.equals("path") || key.equals("service_name"))) masks.parts(s);
              }
              if (obj.containsKey(key)) invalid = true;
              if (!invalid) obj.put(key,v);
            }
          } while (consume(','));
          require(consume('}'));
        }
        return obj;
      }
      if (consume('[')) {
        // 仅保留单字符串数组以解析 Host。分组和规则中的长数组不驻留内存。
        String single = null;
        int size = 0;
        if (!consume(']')) {
          do {
            Object v = value(depth + 1, false);
            if (++size == 1 && v instanceof String) single = (String)v;
          } while (consume(','));
          require(consume(']'));
        }
        return keep && size == 1 && single != null ? Collections.singletonList(single) : Collections.emptyList();
      }
      if (peek() == '"') return string();
      if (text.startsWith("true",pos)) { pos += 4; return Boolean.TRUE; }
      if (text.startsWith("false",pos)) { pos += 5; return Boolean.FALSE; }
      if (text.startsWith("null",pos)) { pos += 4; return null; }
      Matcher m = JSON_NUMBER.matcher(text).region(pos,text.length());
      require(m.lookingAt());
      pos = m.end();
      if (!keep || m.end() - m.start() > 9 || !m.group().matches("[0-9]+")) return null;
      return Integer.valueOf(m.group());
    }
  }

  private static final Pattern JSON_NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");
  private static final Pattern JSON_PRIVATE = Pattern.compile("password|uuid|server|public_key|private_key|token|username");

  /** 逐个移走可无损转换的字段。任何未消费的字段都不能直接传给引擎。 */
  private static final class JsonObject extends LinkedHashMap<String,Object> {
    private String text(String key, String fallback) {
      if (!containsKey(key)) return fallback;
      Object v = remove(key);
      require(v instanceof String);
      return (String)v;
    }

    private String number(String key) {
      Object v = remove(key);
      require(v instanceof Integer);
      return v.toString();
    }

    private boolean flag(String key) {
      Object v = remove(key);
      require(v instanceof Boolean);
      return (Boolean)v;
    }

    private JsonObject object(String key) {
      Object v = remove(key);
      require(v instanceof JsonObject);
      return (JsonObject)v;
    }

    private void move(String key, String target, Map<String,String> out) {
      if (containsKey(key)) AirportParser.put(out,target,text(key,""));
    }

    private void hostHeader(String key, Map<String,String> out) {
      if (get(key) instanceof List<?>) {
        List<?> list = (List<?>)get(key);
        option(list.size() == 1);
        put(key,list.get(0));
      }
      move(key,"ws-opts.headers.host",out);
    }

    private Map<String,String> convert(String kind, String name) {
      Map<String,String> out = new LinkedHashMap<>();
      out.put("type",kind);
      out.put("name",name);
      out.put("server",text("server",""));
      out.put("port",number("server_port"));
      // sing-box 的 network 指 TCP/UDP，传输层类型由 transport 决定。
      option("tcp".equals(text("network","tcp")));
      if (kind.equals("vmess") || kind.equals("vless")) {
        move("uuid","uuid",out);
        // 只转发 TCP，已知的 UDP 包编码不改变连接。
        option(text("packet_encoding","").matches("xudp|packetaddr|"));
        if (kind.equals("vmess")) {
          move("security","cipher",out);
          if (containsKey("alter_id")) out.put("alterid",number("alter_id"));
        } else move("flow","flow",out);
      } else {
        move("password","password",out);
        if (kind.equals("ss")) move("method","cipher",out);
      }
      if (containsKey("multiplex")) {
        JsonObject mux = object("multiplex");
        option(!mux.flag("enabled") && mux.isEmpty());
      }
      if (containsKey("tls")) {
        JsonObject tls = object("tls");
        out.put("tls",Boolean.toString(tls.flag("enabled")));
        if (tls.containsKey("insecure")) option(!tls.flag("insecure"));
        tls.move("server_name","sni",out);
        if (tls.containsKey("utls")) {
          JsonObject u = tls.object("utls");
          if (u.flag("enabled")) out.put("client-fingerprint",u.text("fingerprint","chrome"));
          option(u.isEmpty());
        }
        if (tls.containsKey("reality")) {
          JsonObject r = tls.object("reality");
          if (r.flag("enabled")) {
            out.put("security","reality");
            r.move("public_key","reality-opts.public-key",out);
            r.move("short_id","reality-opts.short-id",out);
          }
          option(r.isEmpty());
        }
        option(tls.isEmpty());
      }
      if (containsKey("transport")) {
        JsonObject t = object("transport");
        String type = t.text("type","");
        option(type.equals("ws") || type.equals("grpc"));
        out.put("network",type);
        if (type.equals("ws")) {
          t.move("path","ws-opts.path",out);
          if (t.containsKey("headers")) {
            JsonObject h = t.object("headers");
            h.hostHeader("host",out);
            h.hostHeader("Host",out);
            option(h.isEmpty());
          }
        } else t.move("service_name","grpc-opts.grpc-service-name",out);
        option(t.isEmpty());
      }
      option(isEmpty());
      return out;
    }
  }

  // 未知类型可能是完整的链接或密钥，绝不借错误提示原样显示。
  private static String protocolLabel(String kind) {
    switch (kind) {
      case "ssr": case "shadowsocksr": return "SSR";
      case "tuic": return "TUIC";
      case "anytls": return "AnyTLS";
      case "http": return "HTTP";
      case "https": return "HTTPS";
      case "socks": case "socks5": return "SOCKS5";
      case "wireguard": case "wg": return "WireGuard";
      case "hysteria": case "hy": return "Hysteria";
      case "snell": return "Snell";
      case "ssh": return "SSH";
      case "mieru": return "Mieru";
      default: return "Other";
    }
  }

  /** 使用短前缀索引，普通标签无需和全表一一比较。异常密集的前缀一律隐藏。 */
  private static final class Masks {
    private final Map<String,Set<String>> index = new HashMap<>();
    private final Set<String> shortValues = new HashSet<>();
    private final Set<String> shortCredentials = new HashSet<>();
    private int size;

    private void add(String token) { add(token, true); }
    private void add(String token, boolean credential) {
      if (token == null || token.isEmpty() || token.length() > 80) return;
      token = token.toLowerCase(Locale.ROOT);
      if (credential && token.length() < 3) shortCredentials.add(token);
      boolean added = token.length() < 3 ? shortValues.add(token)
          : index.computeIfAbsent(token.substring(0,3), k -> new HashSet<>()).add(token);
      if (added) require(++size <= 16384, "limit");
    }
    void parts(String value) {
      if (value == null || value.isEmpty()) return;
      addParts(value);
      if (value.contains("%")) {
        try { addParts(decode(value)); }
        catch (Rejected malformed) {
          if ("limit".equals(malformed.reason)) throw malformed;
          // 无效转义仍受原文及百分号过滤保护。
        }
      }
    }
    private void addParts(String source) {
      for (String token : source.split("[/?&#]")) {
        int eq = token.indexOf('=');
        String part = token.substring(eq+1);
        // 普通开关、版本、分页数常和节点编号相同。保留整名及汇总保护，
        // 只对这些已知参数的短数字放宽词段检查，未知参数一律按凭据处理。
        boolean flag = eq > 0 && part.matches("[0-9]{1,2}") && token.substring(0,eq)
            .matches("(?i)v|version|emoji|udp|tls|flag|page|limit|size|sort|index|mode|format");
        add(part, !flag);
      }
    }
    void collect(Map<String,String> data) {
      add(data.get("password"));
      add(data.get("uuid"));
      add(data.get("server"));
      add(data.get("reality-opts.public-key"));
      parts(data.get("ws-opts.path"));
      parts(data.get("grpc-opts.grpc-service-name"));
    }
    boolean hiddenNotice(String value) {
      if (hidden(value)) return true;
      for (String token : value.split("[^0-9]+")) if (shortValues.contains(token)) return true;
      return false;
    }
    boolean hidden(String value) {
      if (value == null || value.isEmpty() || value.length() > 80) return true;
      String lower = value.trim().toLowerCase(Locale.ROOT);
      if (shortValues.contains(lower)) return true;
      if (!shortCredentials.isEmpty()) {
        for (int i = 0; i < lower.length(); i++) {
          if (i > 0 && Character.isLetterOrDigit(lower.codePointBefore(i))) continue;
          for (int end = i+1; end <= lower.length() && end <= i+2; end++) {
            if (end < lower.length() && Character.isLetterOrDigit(lower.codePointAt(end))) continue;
            if (shortCredentials.contains(lower.substring(i,end))) return true;
          }
        }
      }
      for (int i = 0; i+3 <= lower.length(); i++) {
        Set<String> candidates = index.get(lower.substring(i,i+3));
        if (candidates == null) continue;
        if (candidates.size() > 128) return true;
        for (String token : candidates) if (lower.startsWith(token,i)) return true;
      }
      return false;
    }
  }

  private static final Pattern TRAFFIC = Pattern.compile(
      "(?i)^(?:剩[余餘]流量|流量剩[余餘]|可用流量|remaining (?:traffic|data|bandwidth)|(?:traffic|data) left)");
  private static final Pattern EXPIRY = Pattern.compile(
      "(?i)^(?:(?:套餐|订阅|訂閱)?(?:到期|过期|過期)(?:时间|時間|日期)?|有效期至|expires?(?: on| at| date| time)?|expiry(?: date| time)?|expiration(?: date| time)?)");
  private static final Pattern RESET = Pattern.compile(
      "(?i)^(?:距[离離]?下次重置(?:剩[余餘])?|流量重置(?:剩[余餘])?|下次重置|traffic reset|reset in|resets in)");
  private static final Pattern WEBSITE = Pattern.compile(
      "(?i)^(?:官[网網](?:地址)?|官方[网網][站址]|official (?:web ?site|site)|website|homepage)");
  private static final Pattern AMOUNT = Pattern.compile("(?i)([0-9]{1,12}(?:\\.[0-9]{1,4})?) *([kmgtp]?)(i?b)?");
  private static final Pattern DATE = Pattern.compile(
      "([0-9]{4})[-/.年]([0-9]{1,2})[-/.月]([0-9]{1,2})日?(?:[ T](?:[01]?[0-9]|2[0-3]):[0-5][0-9](?::[0-5][0-9])?)?");
  private static final Pattern DAYS = Pattern.compile("(?i)([0-9]{1,4}) *(?:天|days?)");

  private static String detail(Pattern label, String name) {
    Matcher m = label.matcher(name);
    if (!m.find()) return null;
    String rest = name.substring(m.end()).trim();
    if (rest.startsWith(":") || rest.startsWith("：")) return rest.substring(1).trim();
    // 没有冒号时还要匹配明确值，保留“官网专线”“Traffic Pro”等正常节点。
    if (label == WEBSITE) return rest.matches("(?i)(?:https?://|www\\.).+") ? rest : null;
    if (label == TRAFFIC && AMOUNT.matcher(rest).matches()) return rest;
    if (label == EXPIRY && DATE.matcher(rest).matches()) return rest;
    if (label == RESET && DAYS.matcher(rest).matches()) return rest;
    return rest.matches("(?i)已过期|已過期|长期有效|長期有效|永久|无限|無限|expired|unlimited|never") ? rest : null;
  }

  private static boolean website(String text) {
    try {
      java.net.URI uri = new java.net.URI(text.contains("://") ? text : "https://" + text);
      String host = uri.getHost();
      return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
          && host != null && host.indexOf('.') > 0 && uri.getRawUserInfo() == null && uri.getPort() <= 65535;
    } catch (java.net.URISyntaxException invalid) { return false; }
  }

  private boolean notice(String name) {
    if (name == null) return false;
    name = name.trim().replaceFirst("^[\\p{So}\\p{Cf}\\s\\uFE0F]+","").trim();
    String value = detail(TRAFFIC,name);
    String key, safe = "";
    if (value != null) {
      key = "traffic";
      Matcher m = AMOUNT.matcher(value);
      if (m.matches() && (!m.group(2).isEmpty() || m.group(3) != null)) {
        safe = m.group(1) + " " + m.group(2).toUpperCase(Locale.ROOT)
            + (m.group(3) != null && m.group(3).length() == 2 ? "iB" : "B");
      }
    } else if ((value = detail(EXPIRY,name)) != null) {
      key = "expiry";
      Matcher m = DATE.matcher(value);
      if (m.matches()) {
        int y = Integer.parseInt(m.group(1)), month = Integer.parseInt(m.group(2)), day = Integer.parseInt(m.group(3));
        boolean leap = y % 4 == 0 && (y % 100 != 0 || y % 400 == 0);
        int[] lengths = {0,31,leap ? 29 : 28,31,30,31,30,31,31,30,31,30,31};
        if (y > 0 && month > 0 && month <= 12 && day > 0 && day <= lengths[month])
          safe = String.format(Locale.ROOT,"%04d-%02d-%02d",y,month,day);
      }
    } else if ((value = detail(RESET,name)) != null) {
      key = "reset";
      Matcher m = DAYS.matcher(value);
      if (m.matches()) safe = m.group(1);
    } else if ((value = detail(WEBSITE,name)) != null) {
      if (!website(value)) { pending.add(count); return true; }
      key = "website";
    } else return false;
    if (!key.equals("website") && safe.isEmpty()
        && !value.matches("(?i)已过期|已過期|长期有效|長期有效|永久|无限|無限|expired|unlimited|never")) {
      pending.add(count);
      // 旧版调用方依靠空值隐藏无法安全展示的日期和流量。
      if (!value.isEmpty() && Character.isDigit(value.charAt(0))) notices.putIfAbsent(key, "");
      return true;
    }
    if (notices.getOrDefault(key,"").isEmpty()) notices.put(key,safe);
    return true;
  }

  private static String utf8(byte[] data) {
    try { return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString(); }
    catch (CharacterCodingException e) { throw new Rejected("invalid"); }
  }

  // 宿主最低 API 24。沿用本项目 ProxyCatalog 的严格填充与尾位检查。
  private static byte[] base64(String s) {
    int end = s.indexOf('=');
    if (end < 0) end = s.length();
    else require(s.length() % 4 == 0 && s.length()-end <= 2 && s.substring(end).matches("={1,2}"));
    require(end > 0 && end % 4 != 1);
    String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    byte[] out = new byte[end * 6 / 8];
    int buffer = 0, bits = 0, pos = 0;
    for (int i = 0; i < end; i++) {
      char c = s.charAt(i);
      int value = alphabet.indexOf(c == '-' ? '+' : c == '_' ? '/' : c);
      require(value >= 0);
      buffer = (buffer << 6) | value;
      bits += 6;
      if (bits >= 8) {
        bits -= 8;
        out[pos++] = (byte) (buffer >> bits);
      }
    }
    require((buffer & ((1 << bits) - 1)) == 0);
    return out;
  }

  private static String decode(String s) {
    if (!s.contains("%")) return s;
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] input = s.getBytes(StandardCharsets.UTF_8);
    for (int i = 0; i < input.length; i++) {
      if (input[i] != '%') out.write(input[i]);
      else {
        require(i+2 < input.length);
        int a = Character.digit(input[++i],16), b = Character.digit(input[++i],16);
        require(a >= 0 && b >= 0);
        out.write(a * 16 + b);
      }
    }
    return utf8(out.toByteArray());
  }

  private static boolean supported(String name) {
    return name.matches("ss|vmess|vless|trojan|hysteria2|hy2");
  }

  // 固定版本会单独解析路径查询，提取名为 ed 的参数。片段和普通参数值不参与判断。
  private static final Pattern EARLY_DATA = Pattern.compile("(?:^|&)(?:e|%65)(?:d|%64)(?:=|&|$)");
  static boolean safeWebSocketPath(String path) {
    if (path == null || path.length() > 4096) return false;
    if (path.isEmpty()) return true;
    if (!path.startsWith("/") || path.startsWith("//") || path.contains("://")
        || path.contains(" ") || CONTROL.matcher(path).find()) return false;
    int q = path.indexOf('?'), end = path.indexOf('#');
    if (q < 0 || end >= 0 && q > end) return true;
    return !EARLY_DATA.matcher(path.substring(q+1, end < 0 ? path.length() : end)).find();
  }

  // 仅取 SSR 备注，既不构造节点，也不把其他字段带入展示层。
  private static String ssrRemark(String source) {
    try {
      String decoded = utf8(base64(source));
      int q = decoded.indexOf('?');
      if (q >= 0) {
        for (String part : decoded.substring(q+1).split("&"))
          if (part.startsWith("remarks=")) return utf8(base64(decode(part.substring(8))));
      }
    } catch (Rejected malformed) {
      // 备注损坏仍归入 SSR 不支持计数。
    }
    return "";
  }

  private static void put(Map<String,String> data, String key, String value) {
    require(!data.containsKey(key) && data.size() < 64);
    data.put(key,value);
  }

  private void link(String line, Map<String,String> data) {
    int sep = line.indexOf("://");
    require(sep > 0);
    String type = line.substring(0,sep).toLowerCase(Locale.ROOT);
    String source = line.substring(sep + 3);
    put(data, "type", type);
    int hash = source.indexOf('#');
    if (hash >= 0) {
      put(data, "name", decode(source.substring(hash+1)));
      source = source.substring(0,hash);
    }
    if (!supported(type)) {
      if ("ssr".equals(type) && hash < 0) put(data,"name",ssrRemark(source));
      int at = source.lastIndexOf('@');
      if (at > 0) {
        String auth = decode(source.substring(0,at));
        int colon = auth.indexOf(':');
        if (colon >= 0) put(data,"uuid",auth.substring(0,colon));
        put(data,"password",auth.substring(colon+1));
      }
      return;
    }
    if ("vmess".equals(type)) {
      Map<String,String> v = AirportConfig.map(utf8(base64(source)), true, fields -> {
        masks.add(fields.get("id"));
        masks.add(fields.get("add"));
        masks.parts(fields.get("path"));
      });
      option(take(v,"v","2").equals("2") && take(v,"type","none").matches("none|"));
      if (v.containsKey("ps")) put(data,"name",v.remove("ps"));
      put(data,"server",take(v,"add",""));
      put(data,"port",take(v,"port",""));
      put(data,"uuid",take(v,"id",""));
      put(data,"alterid",take(v,"aid","0"));
      put(data,"cipher",take(v,"scy","auto"));
      String net = take(v,"net","tcp");
      put(data,"network",net);
      String tls = take(v,"tls","");
      option(tls.matches("tls|none|"));
      put(data,"tls",Boolean.toString(tls.equals("tls")));
      put(data,"sni",take(v,"sni",""));
      put(data,"client-fingerprint",take(v,"fp",""));
      put(data,"ws-opts.headers.host",take(v,"host",""));
      put(data,"grpc".equals(net) ? "grpc-opts.grpc-service-name" : "ws-opts.path",take(v,"path",""));
      option(take(v,"alpn","").isEmpty() && v.isEmpty());
      return;
    }
    int query = source.indexOf('?');
    // 先读凭据，避免不支持的查询选项让口令漏过遮蔽。
    authority(query < 0 ? source : source.substring(0,query), type, data);
    if (query >= 0) {
      for (String param : source.substring(query+1).split("&",-1)) {
        if (param.isEmpty()) continue;
        int eq = param.indexOf('=');
        require(eq > 0);
        String key = decode(param.substring(0,eq)).toLowerCase(Locale.ROOT);
        String value = decode(param.substring(eq+1));
        switch (key) {
          case "type": key = "network"; break;
          case "pbk": key = "reality-opts.public-key"; break;
          case "sid": key = "reality-opts.short-id"; break;
          case "fp": key = "client-fingerprint"; break;
          case "host": key = "ws-opts.headers.host"; break;
          case "path": key = "ws-opts.path"; break;
          case "servicename": key = "grpc-opts.grpc-service-name"; break;
          case "authority": key = "grpc-opts.grpc-authority"; break;
          case "allowinsecure": case "insecure": key = "skip-cert-verify"; break;
          case "sni": case "security": case "flow": case "encryption": break;
          case "headertype": option("none".equals(value)); break;
          case "mode": option("gun".equals(value)); break;
          default: throw new Rejected("options");
        }
        put(data,key,value);
      }
    }
  }

  private static void authority(String source, String type, Map<String,String> data) {
    boolean legacy = "ss".equals(type) && !source.contains("@");
    if (legacy) source = utf8(base64(decode(source)));
    else if (source.endsWith("/")) source = source.substring(0,source.length()-1);
    int at = source.lastIndexOf('@');
    require(at > 0);
    String auth = legacy ? source.substring(0,at) : decode(source.substring(0,at));
    String address = source.substring(at+1);
    int port = address.lastIndexOf(':');
    require(port > 0);
    put(data,"server",address.substring(0,port));
    put(data,"port",address.substring(port+1));
    if ("ss".equals(type)) {
      if (!auth.contains(":")) auth = utf8(base64(auth));
      int colon = auth.indexOf(':');
      require(colon > 0);
      put(data,"cipher",auth.substring(0,colon));
      put(data,"password",auth.substring(colon+1));
    } else put(data,"vless".equals(type) ? "uuid" : "password",auth);
  }

  private static String take(Map<String,String> data, String key, String fallback) {
    String value = data.remove(key);
    return value == null ? fallback : value;
  }

  // 不调用 InetAddress.getByName，畸形地址也不能触发系统解析。
  private static void ipv6(String s) {
    require(s.matches("[a-f0-9:]{2,39}"));
    int hole = s.indexOf("::");
    require(hole == s.lastIndexOf("::"));
    String left = hole < 0 ? s : s.substring(0,hole);
    String right = hole < 0 ? "" : s.substring(hole+2);
    String[] a = left.isEmpty() ? new String[0] : left.split(":",-1);
    String[] b = right.isEmpty() ? new String[0] : right.split(":",-1);
    require(hole < 0 ? a.length == 8 : a.length + b.length < 8);
    for (String group : a) require(group.matches("[a-f0-9]{1,4}"));
    for (String group : b) require(group.matches("[a-f0-9]{1,4}"));
    // 只允许全球单播前缀，排除回环、内网、链路本地和映射地址。
    require(a.length > 0 && (Integer.parseInt(a[0],16) & 0xe000) == 0x2000);
  }

  private static String host(String input) {
    String s = input.toLowerCase(Locale.ROOT);
    require(!s.isEmpty() && s.length() <= 253);
    if (s.startsWith("[") && s.endsWith("]")) {
      s = s.substring(1, s.length()-1);
      require(s.contains(":"));
    }
    if (s.contains(":")) {
      ipv6(s);
    } else if (s.matches("[0-9.]+")) {
      String[] parts = s.split("\\.",-1);
      require(parts.length == 4);
      for (String part : parts)
        require(part.matches("0|[1-9][0-9]{0,2}") && Integer.parseInt(part) < 256);
      int a = Integer.parseInt(parts[0]), b = Integer.parseInt(parts[1]);
      require(a != 0 && a != 10 && a != 127 && a < 224 && !(a==169 && b==254)
          && !(a==172 && b>=16 && b<=31) && !(a==192 && b==168) && !(a==100 && b>=64 && b<=127));
    } else {
      require(s.contains(".") && !s.endsWith(".localhost") && !s.endsWith(".local"));
      for (String part : s.split("\\.",-1))
        require(part.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"));
      require(s.matches(".*[a-z].*") && !s.matches("(?:0x[a-f0-9]+|[0-9]+)(?:\\.(?:0x[a-f0-9]+|[0-9]+))*"));
    }
    return s;
  }

  private static Map<String,String> normalize(Map<String,String> data) {
    for (Map.Entry<String,String> field : data.entrySet()) {
      String value = field.getValue();
      require(value.length() <= 4096 && ("name".equals(field.getKey()) || !CONTROL.matcher(value).find()));
    }
    Map<String,String> f = new HashMap<>();
    String type = data.remove("type").toLowerCase(Locale.ROOT);
    if ("hy2".equals(type)) type = "hysteria2";
    boolean ss = type.equals("ss"), hy = type.equals("hysteria2"), vmess = type.equals("vmess"),
        vless = type.equals("vless"), trojan = type.equals("trojan");
    f.put("type",type);
    f.put("name",take(data,"name",""));
    f.put("host",host(take(data,"server","")));
    String port = take(data,"port","");
    require(port.matches("[0-9]{1,5}") && Integer.parseInt(port)>0 && Integer.parseInt(port)<=65535);
    f.put("port",port);
    String network = take(data,"network",hy ? "hysteria" : "tcp").toLowerCase(Locale.ROOT);
    if (network.equals("raw")) network = "tcp";
    option(hy ? network.equals("hysteria") : ss ? network.equals("tcp") : network.matches("tcp|ws|grpc"));
    f.put("network",network);
    option(take(data,"udp","false").matches("true|false"));
    option(take(data,"skip-cert-verify","false").matches("false|0"));
    if (vmess || vless) {
      String user = take(data,"uuid","").toLowerCase(Locale.ROOT);
      require(user.matches("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}"));
      f.put("user",user);
    } else {
      String password = take(data,"password","");
      require(!password.trim().isEmpty());
      f.put("password",password);
    }
    if (ss) {
      String cipher = take(data,"cipher","").toLowerCase(Locale.ROOT).replace("-ietf-poly1305","-poly1305");
      option(cipher.matches("aes-(128|256)-gcm|x?chacha20-poly1305|2022-blake3-(aes-(128|256)-gcm|chacha20-poly1305)"));
      if (cipher.startsWith("2022-")) {
        String key = f.get("password");
        require(base64(key).length == (cipher.contains("128") ? 16 : 32));
        // 仅 SS2022 出站使用带填充的标准字母表。Reality 仍保留无填充 URL 格式。
        key = key.replace('-','+').replace('_','/');
        while (key.length() % 4 != 0) key += "=";
        f.put("password",key);
      }
      f.put("cipher",cipher);
    }
    if (vmess) {
      option(take(data,"alterid","0").equals("0"));
      String cipher = take(data,"cipher","auto").toLowerCase(Locale.ROOT);
      if (cipher.isEmpty()) cipher = "auto";
      option(cipher.matches("auto|aes-128-gcm|chacha20-poly1305"));
      f.put("cipher",cipher);
    }
    if (vless) {
      option(take(data,"encryption","none").equals("none"));
      String flow = take(data,"flow","");
      option(flow.isEmpty() || (flow.equals("xtls-rprx-vision") && network.equals("tcp")));
      f.put("flow",flow);
    }
    boolean hasReality = data.containsKey("reality-opts.public-key") || data.containsKey("reality-opts.short-id");
    boolean explicitTls = data.containsKey("tls");
    String tls = take(data,"tls",trojan || hy ? "true" : "false");
    option(tls.matches("true|false"));
    String security = take(data,"security","true".equals(tls) ? (hasReality ? "reality" : "tls") : "none");
    boolean reality = security.equals("reality");
    option(reality ? vless && !network.equals("ws") : !hasReality && security.matches("tls|none"));
    boolean secure = !security.equals("none");
    option(!explicitTls || secure == Boolean.parseBoolean(tls));
    option(ss ? !secure : vmess || secure);
    f.put("tls",Boolean.toString(secure));
    String sni = take(data,"sni","");
    if (data.containsKey("servername")) {
      require(sni.isEmpty());
      sni = data.remove("servername");
    }
    if (!sni.isEmpty()) { option(secure); f.put("sni",host(sni)); }
    String fp = take(data,"client-fingerprint",reality ? "chrome" : "");
    if (!fp.isEmpty()) {
      option(secure && !hy && fp.matches("chrome|firefox|safari|ios|android|edge|360|qq|random|randomized"));
      f.put("fingerprint",fp);
    }
    if (reality) {
      String pbk = take(data,"reality-opts.public-key","");
      String sid = take(data,"reality-opts.short-id","");
      require(!sni.isEmpty() && !fp.isEmpty() && pbk.matches("[a-zA-Z0-9_-]{43}") && base64(pbk).length == 32
          && sid.matches("([A-Fa-f0-9]{2}){0,8}"));
      f.put("publicKey",pbk);
      f.put("shortId",sid.toLowerCase(Locale.ROOT));
    }
    String path = take(data,"ws-opts.path",""), header = take(data,"ws-opts.headers.host","");
    String service = take(data,"grpc-opts.grpc-service-name","");
    if ("ws".equals(network)) {
      option(!data.containsKey("mode"));
      if (path.isEmpty()) path = "/";
      require(path.startsWith("/") && !path.startsWith("//") && !path.contains("://") && !path.contains(" "));
      option(safeWebSocketPath(path));
      f.put("path",path);
      if (!header.isEmpty()) f.put("hostHeader",host(header));
    } else option(path.isEmpty() && header.isEmpty());
    if ("grpc".equals(network)) {
      option(take(data,"mode","gun").equals("gun"));
      require(service.matches("[a-zA-Z0-9._/-]{1,255}"));
      f.put("serviceName",service);
      String authority = take(data,"grpc-opts.grpc-authority","");
      if (!authority.isEmpty()) f.put("hostHeader",host(authority));
    } else option(service.isEmpty());
    if (network.equals("tcp")) option(take(data,"headertype","none").equals("none"));
    option(data.isEmpty());
    return f;
  }
}
