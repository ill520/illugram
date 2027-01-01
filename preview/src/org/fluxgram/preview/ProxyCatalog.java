// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Local text import only. No resolution, fetching, connection or system proxy settings. */
public final class ProxyCatalog {
  static final int MAX_TEXT = 65536, MAX_LINE = 2048, MAX_ENTRIES = 128;
  public final List<Entry> entries;
  public final int invalid, unsupported, duplicates;

  public final List<String> problems;
  public final List<Integer> sourceLines;
  public final boolean decoded;

  private ProxyCatalog(Import batch) {
    entries = Collections.unmodifiableList(new ArrayList<>(batch.unique.values()));
    sourceLines = Collections.unmodifiableList(batch.lines);
    problems = Collections.unmodifiableList(batch.problems);
    invalid = batch.invalid;
    unsupported = batch.unsupported;
    duplicates = batch.duplicates;
    decoded = batch.decoded;
  }

  private static final class Import {
    final Map<String, Entry> unique = new LinkedHashMap<>();
    final List<Integer> lines = new ArrayList<>();
    final List<String> problems = new ArrayList<>();
    int invalid, unsupported, duplicates;
    boolean decoded;

    void report(int line, String reason) {
      if (problems.size() < 5) problems.add((line > 0 ? "第 " + line + " 行 · " : "") + reason);
    }

    ProxyCatalog reject(String reason) {
      invalid++;
      report(0, reason);
      return new ProxyCatalog(this);
    }

    void add(String raw, int number) {
      try {
        require(raw.length() <= MAX_LINE, "单行超过 2,048 个字符");
        String line = raw.replaceAll("^[ \\t]+|[ \\t]+$", "");
        if (line.isEmpty() || line.startsWith("#")) return;
        Entry entry = parseLine(line);
        if (entry == null) {
          unsupported++;
          report(number, "不支持此链接或协议，未下载");
        } else if (unique.containsKey(entry.canonical)) duplicates++;
        else if (unique.size() == MAX_ENTRIES) {
          invalid++;
          report(number, "最多保留 128 条，请分批导入");
        } else {
          unique.put(entry.canonical, entry);
          lines.add(number);
        }
      } catch (IllegalArgumentException error) {
        invalid++;
        report(number, advice(error));
      }
    }
  }

  // Only display advice authored here. Platform URL/number errors can include raw credentials.
  private static final class Problem extends IllegalArgumentException {
    final String advice;

    Problem(String advice) {
      super("Invalid proxy entry");
      this.advice = advice;
    }
  }

  static String advice(IllegalArgumentException error) {
    return error instanceof Problem ? ((Problem) error).advice : "请检查链接格式、字段和编码";
  }

  public static final class Entry {
    public final String label;
    private final String canonical;

    private Entry(String host, int port, boolean socks, String params) {
      String masked = host.startsWith("[") ? "[•••]" : host.substring(0, 1) + "•••";
      label = (socks ? "SOCKS5 " : "MTProto ") + masked + ":" + port;
      canonical =
          "tg://"
              + (socks ? "socks" : "proxy")
              + "?server="
              + escape(host)
              + "&port="
              + port
              + params;
      require(canonical.length() <= MAX_LINE, "编码后的配置过长，请缩短字段");
    }

    /** Contains credentials. Persist only inside encrypted storage. Never display or log. */
    public String encode() {
      return canonical;
    }

    /** Reject malformed, truncated and noncanonical records without echoing any input. */
    public static Entry decode(String value) {
      try {
        require(value != null && value.length() <= MAX_LINE && value.startsWith("tg://"));
        Entry entry = parseLine(value);
        require(entry != null && entry.canonical.equals(value));
        return entry;
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException("Invalid proxy record");
      }
    }

    @Override
    public String toString() {
      return label;
    }
  }

  public static ProxyCatalog parse(String text) {
    Import batch = new Import();
    if (text == null || text.length() > MAX_TEXT) return batch.reject("请输入不超过 65,536 个字符的本地配置");
    text = stripBom(text);
    if (text.indexOf(':') < 0 && text.indexOf('#') < 0 && !text.trim().isEmpty()) {
      try {
        byte[] bytes = base64(text.replaceAll("[ \t\r\n]", ""));
        text = stripBom(new String(bytes, StandardCharsets.UTF_8));
        require(text.indexOf(':') >= 0 && text.indexOf('\ufffd') < 0);
        batch.decoded = true;
      } catch (IllegalArgumentException e) {
        return batch.reject("请输入逐行链接，或单层 Base64 编码的 UTF-8 列表");
      }
    }
    int number = 0;
    for (String raw : text.split("\\r\\n|[\\r\\n]")) batch.add(raw, ++number);
    return new ProxyCatalog(batch);
  }

  private static String stripBom(String text) {
    return text.startsWith("\ufeff") ? text.substring(1) : text;
  }

  static Entry manual(String address, String number, String user, String password, String secret) {
    String host = checkedHost(address);
    int port = port(number);
    if (secret != null) {
      require(user == null && password == null);
      return mtproto(host, port, secret);
    }
    if ("".equals(user) && "".equals(password)) return socks(host, port, null, null);
    return socks(host, port, user, password);
  }

  // null means a different protocol or an online subscription, never a URL to open.
  private static Entry parseLine(String line) {
    require(!line.matches("(?s).*?[\\x00-\\x20\\x7f].*"));
    int query = line.indexOf('?');
    String prefix = (query < 0 ? line : line.substring(0, query)).toLowerCase(Locale.ROOT);
    if (prefix.startsWith("socks5://")) {
      require(query < 0 && line.indexOf('#') < 0);
      String authority = line.substring(9);
      if (authority.endsWith("/")) authority = authority.substring(0, authority.length() - 1);
      require(authority.indexOf('/') < 0);
      int at = authority.indexOf('@');
      String user = null, pass = null;
      if (at >= 0) {
        int colon = authority.indexOf(':');
        require(colon > 0 && colon < at, "用户名和密码需同时填写");
        user = unescape(authority.substring(0, colon), false);
        pass = unescape(authority.substring(colon + 1, at), false);
        authority = authority.substring(at + 1);
      }
      int colon = authority.lastIndexOf(':');
      require(colon > 0);
      String host = authority.substring(0, colon);
      require(host.indexOf(':') < 0 || host.startsWith("["));
      return socks(checkedHost(host), port(authority.substring(colon + 1)), user, pass);
    }
    if (!prefix.matches(
        "(?:tg:(?://)?|https://(?:t\\.me|telegram\\.me|telegram\\.dog)/)(?:socks|proxy)/?")) {
      require(prefix.matches("[a-z][a-z0-9+.-]*:.*"));
      return null;
    }
    require(query >= 0 && line.indexOf('#') < 0);
    Map<String, String> fields = new HashMap<>();
    for (String pair : line.substring(query + 1).split("&", -1)) {
      int eq = pair.indexOf('=');
      require(eq > 0);
      require(
          fields.put(pair.substring(0, eq), unescape(pair.substring(eq + 1), true)) == null,
          "配置字段重复");
    }
    require(!(fields.containsKey("server") && fields.containsKey("host")), "地址字段只能填写一次");
    String host = checkedHost(fields.remove(fields.containsKey("server") ? "server" : "host"));
    int port = port(fields.remove("port"));
    if (prefix.endsWith("socks") || prefix.endsWith("socks/")) {
      String user = fields.remove("user"), pass = fields.remove("pass");
      require(fields.isEmpty());
      return socks(host, port, user, pass);
    }
    String secret = fields.remove("secret");
    require(fields.isEmpty());
    return mtproto(host, port, secret);
  }

  private static Entry mtproto(String host, int port, String secret) {
    String hex;
    try {
      require(secret != null && secret.length() <= 540);
      hex = secretHex(secret);
    } catch (IllegalArgumentException invalid) {
      throw new Problem("请核对 MTProto 密钥的长度和编码");
    }
    return new Entry(host, port, false, "&secret=" + hex);
  }

  private static Entry socks(String host, int port, String user, String pass) {
    if (user == null && pass == null) return new Entry(host, port, true, "");
    require(
        user != null && pass != null && !user.trim().isEmpty() && !pass.trim().isEmpty(),
        "用户名和密码需同时填写或留空");
    checkText(user);
    checkText(pass);
    require(
        user.getBytes(StandardCharsets.UTF_8).length <= 255
            && pass.getBytes(StandardCharsets.UTF_8).length <= 255,
        "用户名和密码各限 255 个 UTF-8 字节");
    return new Entry(host, port, true, "&user=" + escape(user) + "&pass=" + escape(pass));
  }

  private static int port(String value) {
    require(value != null && value.matches("[0-9]{1,5}"), "端口应为 1–65535 的整数");
    int number = Integer.parseInt(value);
    require(number > 0 && number <= 65535, "端口应为 1–65535 的整数");
    return number;
  }

  private static String checkedHost(String value) {
    try {
      return host(value);
    } catch (IllegalArgumentException invalid) {
      throw new Problem("请填写有效的域名、IPv4 或 IPv6 地址");
    }
  }

  private static String host(String value) {
    require(value != null && !value.isEmpty() && value.length() <= 253);
    if (value.indexOf(':') >= 0) return ipv6(value);
    require(value.matches("[A-Za-z0-9.-]+"));
    String name = value.toLowerCase(Locale.ROOT);
    String[] parts = name.split("\\.", -1);
    if (name.matches("[0-9.]+")) {
      require(parts.length == 4);
      for (String part : parts) {
        require(part.matches("0|[1-9][0-9]{0,2}") && Integer.parseInt(part) <= 255);
      }
    } else {
      require(!parts[parts.length - 1].matches("[0-9]+"));
      for (String part : parts) {
        require(part.matches("[a-z0-9-]{1,63}") && !part.startsWith("-") && !part.endsWith("-"));
      }
      require(!name.matches("(?:0x[0-9a-f]+|[0-9]+)(?:\\.(?:0x[0-9a-f]+|[0-9]+))*"));
    }
    return name;
  }

  // Expand ordinary IPv6 hextets locally. Do not use InetAddress.getByName for validation.
  private static String ipv6(String value) {
    if (value.startsWith("[") && value.endsWith("]"))
      value = value.substring(1, value.length() - 1);
    String[] halves = value.split("::", -1);
    require(halves.length <= 2);
    String[] left = halves[0].isEmpty() ? new String[0] : halves[0].split(":", -1);
    String[] right =
        halves.length < 2 || halves[1].isEmpty() ? new String[0] : halves[1].split(":", -1);
    int count = left.length + right.length;
    require(halves.length == 1 ? count == 8 : count < 8);
    StringBuilder out = new StringBuilder("[");
    for (int i = 0; i < 8; i++) {
      String part =
          i < left.length ? left[i] : i < 8 - right.length ? "0" : right[i - 8 + right.length];
      require(part.matches("[0-9A-Fa-f]{1,4}"));
      if (i > 0) out.append(':');
      out.append(Integer.toHexString(Integer.parseInt(part, 16)));
    }
    return out.append(']').toString();
  }

  private static String secretHex(String value) {
    String hex;
    if (value.matches("[0-9a-fA-F]{32,540}")) hex = value.toLowerCase(Locale.ROOT);
    else {
      byte[] bytes = base64(value);
      StringBuilder out = new StringBuilder();
      for (byte b : bytes)
        out.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
      hex = out.toString();
    }
    if (hex.length() == 32 || (hex.length() == 34 && hex.startsWith("dd"))) return hex;
    require(
        hex.startsWith("ee") && hex.length() > 34 && hex.length() <= 540 && hex.length() % 2 == 0);
    StringBuilder domain = new StringBuilder();
    for (int i = 34; i < hex.length(); i += 2)
      domain.append((char) Integer.parseInt(hex.substring(i, i + 2), 16));
    String name = domain.toString();
    require(name.matches("[A-Za-z0-9.-]+") && name.contains(".") && !name.matches("[0-9.]+"));
    host(name);
    return hex;
  }

  private static String escape(String value) {
    try {
      return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
    } catch (UnsupportedEncodingException impossible) {
      throw new AssertionError();
    }
  }

  private static void checkText(String result) {
    require(
        !result.matches("(?s).*[\\p{Cc}\\p{Cf}\\p{Cs}\\ufffd].*")
            && result.equals(
                new String(result.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8)),
        "输入包含无效字符或编码");
  }

  private static String unescape(String value, boolean query) {
    try {
      // Telegram uses Uri.getQueryParameter. A plus in SOCKS userinfo is literal instead.
      String result = URLDecoder.decode(query ? value : value.replace("+", "%2B"), "UTF-8");
      checkText(result);
      return result;
    } catch (UnsupportedEncodingException impossible) {
      throw new AssertionError();
    }
  }

  // java.util.Base64 requires Android API 26. Check padding and unused bits on API 23 too.
  private static byte[] base64(String source) {
    int end = source.indexOf('=');
    if (end < 0) end = source.length();
    else require(source.length() % 4 == 0 && source.substring(end).matches("={1,2}"));
    require(end > 0 && end % 4 != 1);
    String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    byte[] out = new byte[end * 6 / 8];
    int buffer = 0, bits = 0, offset = 0;
    for (int i = 0; i < end; i++) {
      char c = source.charAt(i);
      int d = alphabet.indexOf(c == '-' ? '+' : c == '_' ? '/' : c);
      require(d >= 0);
      buffer = (buffer << 6) | d;
      bits += 6;
      if (bits >= 8) {
        bits -= 8;
        out[offset++] = (byte) (buffer >> bits);
      }
    }
    require((buffer & ((1 << bits) - 1)) == 0);
    return out;
  }

  private static void require(boolean valid, String advice) {
    if (!valid) throw new Problem(advice);
  }

  private static void require(boolean valid) {
    if (!valid) throw new IllegalArgumentException("Invalid proxy entry");
  }
}
