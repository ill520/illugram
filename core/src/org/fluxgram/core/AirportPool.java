package org.fluxgram.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

/** 只处理内存中的数据。节点、标识及原始输入均不得记日志或明文保存。 */
public final class AirportPool {
  private AirportPool() {}
  public static final int MAX_BYTES = 2 * 1024 * 1024, MAX_NODES = 1000;

  /** 可直接用于汇总界面。imported 仅表示成功解析去重，连通性须另行测量。 */
  public static final class Summary {
    public final int imported, unsupported, duplicates;
    public final Map<String,Integer> rejected, unsupportedTypes;
    public final Map<String,String> notices;
    /** 从 1 开始的订阅条目序号。待确认条目不展示原文，也不交给探测器。 */
    public final List<Integer> pendingEntries;

    private Summary(int imported, int duplicates, Map<String,Integer> rejected,
        Map<String,Integer> unsupportedTypes, Map<String,String> notices, List<Integer> pendingEntries) {
      this.imported = imported;
      this.duplicates = duplicates;
      this.rejected = Collections.unmodifiableMap(new LinkedHashMap<>(rejected));
      this.unsupported = rejected.getOrDefault("unsupported",0);
      this.unsupportedTypes = Collections.unmodifiableMap(new LinkedHashMap<>(unsupportedTypes));
      this.notices = Collections.unmodifiableMap(new LinkedHashMap<>(notices));
      this.pendingEntries = Collections.unmodifiableList(new ArrayList<>(pendingEntries));
    }
  }

  public static final class ImportResult {
    public final List<Node> nodes;
    public final Map<String,Integer> rejected;
    public final int duplicates;
    public final Summary summary;

    ImportResult(Collection<Node> nodes, Map<String,Integer> errors, int duplicates,
        Map<String,Integer> unsupportedTypes, Map<String,String> notices, List<Integer> pendingEntries) {
      this.nodes = Collections.unmodifiableList(new ArrayList<>(nodes));
      summary = new Summary(nodes.size(), duplicates, errors, unsupportedTypes, notices, pendingEntries);
      rejected = summary.rejected;
      this.duplicates = duplicates;
    }
  }

  /** 仅返回经过白名单校验的节点，错误按固定码计数。 */
  public static ImportResult parse(String text) {
    return parse(text, "");
  }

  /** 订阅地址仅在本次解析期间供脱敏比对，不请求、不保存、不返回。 */
  public static ImportResult parse(String text, String subscriptionUrl) {
    return new AirportParser().read(text, subscriptionUrl);
  }

  /** 与桥接层共用，防止引擎把路径查询中的 ed 解释成额外发送选项。 */
  public static boolean safeWebSocketPath(String path) {
    return AirportParser.safeWebSocketPath(path);
  }

  public static final class Node {
    public final String id, name, region, type, host, user, password, cipher, network, path,
        hostHeader, sni, flow, fingerprint, publicKey, shortId, serviceName;
    public final int port, alterId = 0;
    public final boolean tls, udp = false;
    private final String profile;
    private final boolean named;
    private final String bindingRegion;

    /** 仅用于核对已持有的绑定，不把隐藏的地区用于新选点或展示。 */
    public boolean matchesBinding(String saved) {
      return region.equals(saved) || (!saved.isEmpty() && bindingRegion.equals(saved));
    }

    Node(Map<String,String> fields, boolean hidden) {
      type = fields.get("type");
      host = fields.get("host");
      port = Integer.parseInt(fields.get("port"));
      user = fields.getOrDefault("user", "");
      password = fields.getOrDefault("password", "");
      cipher = fields.getOrDefault("cipher", "");
      network = fields.get("network");
      path = fields.getOrDefault("path", "");
      hostHeader = fields.getOrDefault("hostHeader", "");
      sni = fields.getOrDefault("sni", "");
      flow = fields.getOrDefault("flow", "");
      fingerprint = fields.getOrDefault("fingerprint", "");
      publicKey = fields.getOrDefault("publicKey", "");
      shortId = fields.getOrDefault("shortId", "");
      serviceName = fields.getOrDefault("serviceName", "");
      tls = Boolean.parseBoolean(fields.get("tls"));
      profile = digest(type, user, password, cipher, network, path, hostHeader, sni, flow,
          fingerprint, publicKey, shortId, serviceName, Boolean.toString(tls));
      id = digest(host, Integer.toString(port), profile);
      String title = fields.getOrDefault("name", "").trim();
      boolean safe = !title.isEmpty() && title.length() <= 80 && !UNSAFE.matcher(title).find();
      bindingRegion = safe ? regionOf(title) : "";
      named = !hidden && safe;
      name = named ? title : type.toUpperCase(Locale.ROOT);
      region = named ? bindingRegion : "";
    }
  }

  private static String digest(String... parts) {
    try {
      MessageDigest sha = MessageDigest.getInstance("SHA-256");
      for (String part : parts) {
        sha.update(part.getBytes(StandardCharsets.UTF_8));
        sha.update((byte) 0);
      }
      char[] hex = "0123456789abcdef".toCharArray();
      StringBuilder out = new StringBuilder(64);
      for (byte b : sha.digest()) out.append(hex[(b & 255) >> 4]).append(hex[b & 15]);
      return out.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256");
    }
  }

  private static final Pattern UNSAFE = Pattern.compile(
      "[\\p{Cc}\\p{Cf}:/@?=&%\\\\]|[A-Za-z0-9_+-]{20,}|(?:[0-9]{1,3}\\.){3}[0-9]{1,3}"
      + "|[A-Za-z0-9-]+\\.[A-Za-z]{2,}");

  // 地区取自用户可见标签，不把服务器域名、IP 或出口当作地理证明。
  private static final String[][] REGIONS = {
    {"HK","香港","港区","HONG KONG"}, {"TW","台湾","台灣","台北","臺灣","TAIWAN"},
    {"JP","日本","东京","東京","大阪","JAPAN","TOKYO"}, {"SG","新加坡","狮城","SINGAPORE"},
    {"US","美国","美國","洛杉矶","纽约","USA","UNITED STATES"},
    {"GB","英国","英國","伦敦","UK","LONDON"}, {"KR","韩国","韓國","首尔","KOREA"},
    {"CA","加拿大","CANADA"}, {"DE","德国","德國","GERMANY"}, {"FR","法国","法國","FRANCE"},
    {"AU","澳大利亚","澳洲","悉尼","AUSTRALIA"}, {"IN","印度","INDIA"},
    {"NL","荷兰","NETHERLANDS"}, {"RU","俄罗斯","RUSSIA"}, {"MY","马来西亚","MALAYSIA"},
    {"TH","泰国","THAILAND"}, {"VN","越南","VIETNAM"}, {"MO","澳门","澳門","MACAU"},
    {"CN","中国","中國","CHINA"}, {"BR","巴西","BRAZIL"}, {"PH","菲律宾","PHILIPPINES"},
    {"ID","印度尼西亚","印尼","INDONESIA"}, {"TR","土耳其","TURKEY"}
  };
  private static final Set<String> COUNTRIES = new HashSet<>(Arrays.asList(Locale.getISOCountries()));
  private static String regionOf(String title) {
    String upper = title.toUpperCase(Locale.ROOT).replace("印度尼西亚", "印尼");
    String words = " " + upper.replaceAll("[^A-Z]+", " ") + " ";
    Set<String> found = new HashSet<>();
    for (String[] row : REGIONS) {
      for (String label : row) {
        if (label.charAt(0) < 128 ? words.contains(" " + label + " ") : upper.contains(label)) {
          found.add(row[0]);
          break;
        }
      }
    }
    int previous = -1;
    for (int i = 0; i < title.length();) {
      int cp = title.codePointAt(i);
      i += Character.charCount(cp);
      int flag = cp - 0x1f1e6;
      if (flag < 0 || flag >= 26) previous = -1;
      else if (previous < 0) previous = flag;
      else {
        String code = "" + (char) ('A' + previous) + (char) ('A' + flag);
        if (COUNTRIES.contains(code)) found.add(code);
        previous = -1;
      }
    }
    return found.size() == 1 ? found.iterator().next() : "";
  }

  /**
   * 更新时一次传入完整新旧节点表和全部绑定标识（含等待恢复的账号）。
   * 返回只读的旧标识到新节点映射。没有映射的账号应等待，不能再逐条猜测。
   * 相同标识始终预留，调用方须根据各账号保存的地区校验新节点。
   */
  public static Map<String,Node> remapAll(List<Node> previous, List<Node> next, Collection<String> boundIds) {
    Map<String,Node> before = byId(previous), after = byId(next);
    Map<String,Node> result = new LinkedHashMap<>();
    Set<String> reserved = new LinkedHashSet<>(before.keySet());
    reserved.addAll(boundIds);
    for (String id : reserved) {
      Node exact = after.remove(id);
      if (exact != null) {
        before.remove(id);
        result.put(id, exact);
      }
    }
    Map<List<String>,Node> from = uniqueMoves(before.values()), to = uniqueMoves(after.values());
    for (Map.Entry<List<String>,Node> entry : from.entrySet()) {
      Node old = entry.getValue(), replacement = to.get(entry.getKey());
      if (old != null && replacement != null) result.put(old.id, replacement);
    }
    return Collections.unmodifiableMap(result);
  }

  private static Map<String,Node> byId(List<Node> nodes) {
    Map<String,Node> result = new LinkedHashMap<>();
    for (Node n : nodes) result.putIfAbsent(n.id, n);
    return result;
  }

  private static Map<List<String>,Node> uniqueMoves(Collection<Node> nodes) {
    Map<List<String>,Node> result = new LinkedHashMap<>();
    for (Node n : nodes) {
      if (!n.named || n.region.isEmpty()) continue;
      List<String> key = Arrays.asList(n.region, n.name, n.profile);
      // 多个不同标识具有同一组特征时保留歧义标记，后续同名节点不能覆盖它。
      result.put(key, result.containsKey(key) ? null : n);
    }
    return result;
  }

  /** 单节点兼容入口。多账号订阅更新必须使用 remapAll。 */
  public static Node remap(Node old, List<Node> nodes) {
    if (old == null) return null;
    Node match = remapAll(Collections.singletonList(old), nodes, Collections.emptySet()).get(old.id);
    return match != null && match.matchesBinding(old.region) ? match : null;
  }

  public enum Mode { OFF, AUTO, NODE, REGION }
  public static final class Selection {
    public final Node node;
    public final String reason;
    public final boolean changed;
    private Selection(Node node, String reason) {
      this.node = node;
      this.reason = reason;
      changed = "switched".equals(reason);
    }
  }

  /** 只有明确失败的负延迟允许自动改绑。未测、失配和地区冲突均等待。 */
  public static Selection select(List<Node> nodes, Map<String,Long> latencyMs, Set<String> occupiedIds,
      Mode mode, String requested, String boundId, String boundRegion) {
    return selectCandidate(nodes, latencyMs, occupiedIds, mode, requested, boundId, boundRegion, Collections.emptySet(), false);
  }

  /** 本账号本轮已经失败的入口不能再试。其他账号仍按各自的连接情况选点。 */
  public static Selection select(List<Node> nodes, Map<String,Long> latencyMs, Set<String> occupiedIds,
      Mode mode, String requested, String boundId, String boundRegion, Set<String> failedIds) {
    return selectCandidate(nodes, latencyMs, occupiedIds, mode, requested, boundId, boundRegion, failedIds, mode == Mode.NODE);
  }

  private static Selection selectCandidate(List<Node> nodes, Map<String,Long> latencyMs, Set<String> occupiedIds,
      Mode mode, String requested, String boundId, String boundRegion, Set<String> failedIds, boolean fixed) {
    if (mode == Mode.OFF) return new Selection(null, "off");
    if (mode == null) return new Selection(null, "missing");
    boolean bound = boundId != null && !boundId.isEmpty();
    String region = mode == Mode.REGION ? requested : "";
    if (region == null || (mode == Mode.REGION && region.isEmpty()))
      return new Selection(null, "missing");
    if (bound || mode == Mode.NODE) {
      Node current = null;
      for (Node n : nodes) if (n.id.equals(bound ? boundId : requested)) current = n;
      if (current == null || (bound && !current.matchesBinding(boundRegion == null ? "" : boundRegion))
          || (!region.isEmpty() && !(bound ? current.matchesBinding(region) : region.equals(current.region)))) return new Selection(null, "missing");
      Long latency = failedIds.contains(current.id) ? Long.valueOf(-1L) : latencyMs.get(current.id);
      if (latency == null) return new Selection(null, "untested");
      if (latency >= 0) return new Selection(current, bound ? "bound" : "selected");
      if (fixed || !bound || boundRegion == null || boundRegion.isEmpty()) return new Selection(null, "unavailable");
      region = boundRegion;
    }
    Node best = null;
    boolean occupied = false, pending = false;
    long bestMs = Long.MAX_VALUE;
    for (Node n : nodes) {
      if (failedIds.contains(n.id) || (!region.isEmpty() && !region.equals(n.region))) continue;
      Long latency = latencyMs.get(n.id);
      if (latency == null) { pending = true; continue; }
      if (latency < 0) continue;
      boolean used = occupiedIds.contains(n.id);
      if (best == null || (occupied && !used) || (used == occupied && latency < bestMs)) {
        best = n;
        bestMs = latency;
        occupied = used;
      }
    }
    if (best == null) return new Selection(null, pending ? "untested" : "unavailable");
    return new Selection(best, bound ? "switched" : "selected");
  }

  public static final class Usage {
    public final long remainingBytes, expireSeconds;
    private Usage(long remaining, long expiry) {
      remainingBytes = remaining;
      expireSeconds = expiry;
    }
  }

  /** Subscription-Userinfo 缺项、零总额或无效值均按未知返回。 */
  public static Usage usage(String header) {
    if (header == null || header.length() > 4096) return new Usage(-1,-1);
    Map<String,Long> values = new HashMap<>();
    for (String part : header.split(";")) {
      int eq = part.indexOf('=');
      if (eq < 1) continue;
      String key = part.substring(0, eq).trim().toLowerCase(Locale.ROOT);
      long value;
      try { value = Long.parseLong(part.substring(eq + 1).trim()); }
      catch (NumberFormatException e) { value = -1; }
      values.put(key, values.containsKey(key) ? -1L : value);
    }
    long total = values.getOrDefault("total", -1L), upload = values.getOrDefault("upload", -1L),
        download = values.getOrDefault("download", -1L), expiry = values.getOrDefault("expire", -1L);
    long left = total > 0 && upload >= 0 && download >= 0
        ? Math.max(0L, Math.max(0L, total - upload) - download) : -1L;
    return new Usage(left, expiry > 0 && expiry <= Long.MAX_VALUE / 1000 ? expiry : -1);
  }
}
