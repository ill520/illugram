import java.nio.charset.StandardCharsets;
import java.util.*;
import org.fluxgram.core.AirportPool.*;
import static org.fluxgram.core.AirportPool.*;

/** 全部是合成样本。失败时只打印规则名。 */
public final class AirportPoolTest {
  private static final String USER = "11111111-2222-4333-8444-555555555555";
  private static final String PASS = "synthetic+password";
  private static final String SERVER = "node.invalid:443";
  private static final String TROJAN = "trojan://" + PASS + "@" + SERVER;
  private static final String VLESS = "vless://" + USER + "@" + SERVER;
  private static final String KEY = encode(new byte[32]);
  private static int cases;
  private static final List<String> failures = new ArrayList<>();
  private static void check(boolean valid, String rule) {
    if (!valid) failures.add(rule);
    cases++;
  }
  private static String encode(byte[] b) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }
  private static String encode(String s) {
    return encode(s.getBytes(StandardCharsets.UTF_8));
  }
  private static Node one(String text) {
    ImportResult r = parse(text);
    check(r.nodes.size() == 1 && r.rejected.isEmpty(), "应当导入单条，序号 " + cases);
    if (r.nodes.isEmpty()) throw new AssertionError(failures.toString());
    return r.nodes.get(0);
  }
  private static void reject(String text, String code) {
    ImportResult r = parse(text);
    check(r.nodes.isEmpty() && r.rejected.containsKey(code), "拒绝类别 " + code + "，序号 " + cases);
    check(!r.rejected.toString().contains(PASS), "错误不带凭据");
  }
  private static void formats() {
    String ss = "ss://" + encode("aes-256-gcm:" + PASS) + "@" + SERVER + "#香港01";
    Node a = one(ss);
    check(a.type.equals("ss") && a.cipher.equals("aes-256-gcm") && a.password.equals(PASS)
        && a.region.equals("HK") && a.name.equals("香港01") && !a.udp, "SS 与地区");
    String legacy = "ss://" + encode("aes-256-gcm:" + PASS + "@" + SERVER);
    check(one(legacy).id.equals(a.id), "SS 两种格式共用标识");
    check(one("ss://chacha20-ietf-poly1305:p%3Aq@" + SERVER).cipher.equals("chacha20-poly1305"),
        "SS 别名");
    Node ss2022 = one("ss://2022-blake3-aes-256-gcm:" + KEY + "@" + SERVER);
    check(ss2022.password.equals(KEY + "="), "SS2022 标准填充");
    byte[] k = new byte[16];
    Arrays.fill(k,(byte) 255);
    String standard = Base64.getEncoder().encodeToString(k);
    Node padded = one("ss://2022-blake3-aes-128-gcm:" + standard + "@" + SERVER);
    Node unpadded = one("ss://2022-blake3-aes-128-gcm:" + encode(k) + "@" + SERVER);
    check(padded.id.equals(unpadded.id) && unpadded.password.equals(standard), "SS2022 字母表归一并去重");
    reject("ss://2022-blake3-aes-256-gcm:fake@" + SERVER, "invalid");
    String ws = VLESS + "?security=tls&type=ws&host=site.invalid&path=%2Fservice&sni=tls.invalid#JP-01";
    Node w = one(ws);
    check(w.user.equals(USER) && w.tls && w.network.equals("ws") && w.path.equals("/service")
        && w.hostHeader.equals("site.invalid") && w.sni.equals("tls.invalid"), "WS 参数完整");
    String reality = VLESS + "?security=reality&pbk=" + KEY + "&sid=0011&fp=chrome&sni=site.invalid";
    Node r = one(reality + "&flow=xtls-rprx-vision");
    check(r.publicKey.equals(KEY) && r.shortId.equals("0011") && r.fingerprint.equals("chrome")
        && r.flow.equals("xtls-rprx-vision") && r.tls, "Reality 参数完整");
    Node g = one(reality + "&type=grpc&serviceName=foo");
    check(g.network.equals("grpc") && g.serviceName.equals("foo"), "gRPC");
    ImportResult grpc = parse(reality + "&type=grpc&serviceName=foo&authority=site.invalid");
    check(grpc.nodes.size() == 1 && grpc.nodes.get(0).hostHeader.equals("site.invalid"), "gRPC authority");
    String json = "{\"v\":\"2\",\"ps\":\"东京 01\",\"add\":\"node.invalid\",\"port\":443,"
        + "\"id\":\"" + USER + "\",\"aid\":\"0\",\"net\":\"ws\",\"type\":\"none\","
        + "\"path\":\"/chat\",\"tls\":\"tls\",\"host\":\"site.invalid\"}";
    Node v = one("vmess://" + encode(json));
    check(v.type.equals("vmess") && v.region.equals("JP") && v.alterId == 0 && v.tls
        && v.path.equals("/chat") && v.cipher.equals("auto"), "VMess JSON");
    reject("vmess://" + encode(json.replace("\"0\"", "\"1\"")), "options");
    reject("vmess://" + encode(json.replace("\"v\":", "\"v\":1,\"v\":")), "invalid");
    Node t = one(TROJAN + "#%E6%96%B0%E5%8A%A0%E5%9D%A1");
    check(t.password.equals(PASS) && t.region.equals("SG") && t.tls, "加号与 UTF-8");
    Node h = one("hy2://test@[2001:db8::1]:8443/?sni=site.invalid#🇺🇸");
    check(h.type.equals("hysteria2") && h.network.equals("hysteria") && h.port == 8443
        && h.host.equals("2001:db8::1") && h.region.equals("US") && h.tls, "固定端口 HY2 与 IPv6");
    String text = ss + "\r\n" + legacy + "\n" + TROJAN + "\nssr://fake\ntuic://fake\nanytls://fake";
    ImportResult list = parse(encode(text));
    check(list.nodes.size() == 2 && list.duplicates == 1 && list.rejected.get("unsupported") == 3,
        "Base64 展开、去重、报告不支持");
    String folded = Base64.getMimeEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    check(parse(folded).nodes.size() == 2, "标准换行 Base64");
    reject(encode(encode(text)), "invalid");
    reject(encode(new byte[]{(byte) 255}), "invalid");
    reject("a===", "invalid");
    check(!t.toString().contains(PASS) && !t.id.contains(PASS), "默认对象显示与标识不泄漏");
  }

  private static void yaml() {
    String lead = "mixed-port: 7890\nexternal-controller: 0.0.0.0:9900\nproxies:\n";
    String simple = "  - {name: '香港, 1', type: trojan, server: node.invalid, port: 443, "
        + "password: '" + PASS + "', udp: true}\n";
    String block = "  - name: \"日本 01\" # 注释\n    type: vless\n    server: n.invalid\n"
        + "    port: 443\n    uuid: " + USER + "\n    tls: true\n    network: ws\n"
        + "    ws-opts:\n      path: '/a#b'\n      headers:\n        Host: site.invalid\n";
    String external = "proxy-providers:\n  outside:\n    url: https://never.invalid\n"
        + "rules:\n  - MATCH,DIRECT\nscript: bogus\n";
    ImportResult y = parse(lead + simple + block + "  - {type: ssr}\n" + external);
    check(y.nodes.size() == 2 && y.rejected.get("unsupported") == 1, "只读 proxies");
    check(y.nodes.get(0).id.equals(one(TROJAN).id) && !y.nodes.get(0).udp, "分享与 YAML 等价");
    check(y.nodes.get(1).hostHeader.equals("site.invalid") && y.nodes.get(1).path.equals("/a#b"),
        "嵌套白名单");
    Node re = one(lead + block.substring(0, block.indexOf("    network:"))
        + "    servername: site.invalid\n    client-fingerprint: chrome\n"
        + "    reality-opts: {public-key: " + KEY + ", short-id: '0011'}");
    check(re.publicKey.equals(KEY) && re.shortId.equals("0011"), "YAML Reality");
    one("proxies: [" + simple.substring(simple.indexOf('{')).trim() + "]");
    one("proxies:\n" + simple.trim());
    reject(lead + simple.replace("udp: true", "skip-cert-verify: true"), "options");
    reject(lead + simple.replace("udp: true", "dialer-proxy: fake"), "options");
    reject(lead + simple.replace("udp: true", "port: 123"), "invalid");
    reject(lead + block.replace("tls: true", "tls: false\n    security: tls"), "options");
    reject(lead + block.replace("tls: true", "tls: true\n    skip-cert-verify: true"), "options");
    reject(lead + simple.replace("udp: true", "script: { }"), "invalid");
    reject(lead + simple.replace("udp: true", "alpn: [h2]"), "options");
    reject(lead + "  - *alias\n", "invalid");
    reject(lead + simple + lead + simple, "invalid");
    reject(lead + simple.replace("node.invalid", "!!str node.invalid"), "invalid");
    reject("proxy-providers:\n  a:\n    url: https://never.invalid", "invalid");
  }

  private static void limits() {
    reject(null, "invalid");
    reject("", "invalid");
    reject(TROJAN + "?allowInsecure=1", "options");
    reject(TROJAN + "?security=none", "options");
    reject(TROJAN + "?plugin=anything", "options");
    reject(TROJAN + "?sni=a&sni=b", "invalid");
    reject(TROJAN + "?sni=%0a", "invalid");
    reject(TROJAN + "?type=ws&path=%FF", "invalid");
    reject(TROJAN + "?type=ws&path=//host.invalid", "invalid");
    reject(TROJAN + "?type=ws&path=/https://host.invalid", "invalid");
    reject(TROJAN.replace("443", "65536"), "invalid");
    reject(TROJAN.replace("node.invalid", "bad host"), "invalid");
    reject(TROJAN.replace("node.invalid", "127.0.0.1"), "invalid");
    reject(TROJAN.replace("node.invalid", "[::1]"), "invalid");
    reject(TROJAN.replace("node.invalid", "[0:0:0:0:0:0:0:1]"), "invalid");
    reject(TROJAN.replace("node.invalid", "[2001:db8::a::b]"), "invalid");
    reject(TROJAN.replace("node.invalid", "[::ffff:7f00:1]"), "invalid");
    reject(TROJAN.replace("node.invalid", "[fd12::1]"), "invalid");
    reject(TROJAN.replace("node.invalid", "[fe80::1]"), "invalid");
    reject(VLESS + "?security=none", "options");
    reject(VLESS + "?security=reality", "invalid");
    reject(VLESS + "?security=tls&type=ws&flow=xtls-rprx-vision", "options");
    reject(VLESS.replace(USER, "bogus") + "?security=tls", "invalid");
    reject("hysteria2://fake@" + SERVER + "?obfs=salamander", "options");
    reject("ss://unknown:fake@" + SERVER, "options");
    check(MAX_BYTES == 2097152 && MAX_NODES == 1000, "限制不可放宽");
    reject(String.join("", Collections.nCopies(MAX_BYTES / 3 + 1, "甲")), "limit");
    reject(String.join("\n", Collections.nCopies(MAX_NODES + 1, TROJAN)), "limit");
    reject(new String(new char[MAX_BYTES]).replace('\0','\n'), "limit");
    reject("proxies: [" + new String(new char[MAX_BYTES - 12]).replace('\0',',') + "]", "limit");
    reject(TROJAN.replace(PASS, "a%00b"), "invalid");
    reject(TROJAN + "\0", "invalid");
    check(parse(String.join("\n", Collections.nCopies(MAX_NODES, TROJAN))).duplicates == 999, "数量边界");
    check(!one(TROJAN + "#" + PASS).name.contains(PASS), "节点名凭据脱敏");
    check(!one(TROJAN + "#https://never.invalid/secret").name.contains("secret"), "节点名链接脱敏");
    check(one(TROJAN + "#AUSflag").region.isEmpty(), "词中不误认美国");
    check(one(TROJAN + "#香港-日本").region.isEmpty(), "多地区不猜");
  }

  private static Node sample(String server, String name) {
    return one(TROJAN.replace("node.invalid", server + ".invalid") + "#" + name);
  }
  private static void policy() {
    Node a = sample("a", "HK-01"), b = sample("b", "HK-02"), c = sample("c", "日本"),
        d = sample("d", "未标明"), e = sample("e", "未标明");
    List<Node> all = Arrays.asList(a,b,c,d,e);
    Map<String,Long> ping = new HashMap<>();
    ping.put(a.id, 10L); ping.put(b.id, 20L); ping.put(c.id, 5L);
    Set<String> used = new HashSet<>(Arrays.asList(c.id, a.id));
    check(select(all,ping,used,Mode.OFF,"","","").reason.equals("off"), "关闭不接管路由");
    check(select(all,ping,used,Mode.AUTO,"","","").node == b, "未占用优先");
    check(select(all,ping,used,Mode.REGION,"JP","","").node == c, "指定地区");
    check(select(all,ping,used,Mode.REGION,"","","").node == null, "未指定地区不得全局选");
    check(select(all,ping,used,Mode.NODE,a.id,"","").node == a, "手动节点");
    check(select(all,ping,used,Mode.NODE,"gone","","").node == null, "手动缺失等待");
    used.clear();
    check(select(all,ping,used,Mode.AUTO,"","","").node == c, "延迟最低");
    check(select(all,ping,used,Mode.AUTO,"",a.id,"HK").node == a, "重连沿用绑定");
    check(select(all,ping,used,Mode.AUTO,"",a.id,"JP").node == null, "绑定地区冲突等待");
    check(select(all,ping,used,Mode.AUTO,"","gone","HK").reason.equals("missing"), "绑定已删等待");
    ping.remove(a.id);
    check(select(all,ping,used,Mode.AUTO,"",a.id,"HK").reason.equals("untested"), "未测不改绑");
    ping.put(a.id,-1L);
    Selection s = select(all,ping,used,Mode.AUTO,"",a.id,"HK");
    check(s.node == b && s.changed && s.reason.equals("switched"), "明确失效同区切换并提示");
    check(select(all,ping,used,Mode.NODE,a.id,a.id,"HK").node == b, "已建立指定线路失效同区切换");
    ping.put(b.id,-1L);
    check(select(all,ping,used,Mode.AUTO,"",a.id,"HK").node == null, "无同区不得跨区");
    ping.put(d.id,-1L); ping.put(e.id,1L);
    check(select(all,ping,used,Mode.AUTO,"",d.id,"").node == null, "未知地区不得自动换线");
    check(select(all,Collections.emptyMap(),used,Mode.AUTO,"","","").node == null, "未测不得选");
    Node rename = sample("a","香港新名"), move = sample("new","HK-01");
    check(remap(a,Arrays.asList(rename,move)) == rename, "改名优先原标识");
    check(remap(a,Arrays.asList(b,move)) == move, "换地址仅唯一同名同凭据同地区");
    check(remap(a,Arrays.asList(move,sample("another","HK-01"))) == null, "重名冲突");
    check(remap(a,Arrays.asList(sample("a","日本"))) == null, "更新地区冲突");
    check(remap(a,Arrays.asList(one("trojan://different@new.invalid:443#HK-01"))) == null, "同名凭据不同");
    check(remap(a,Collections.emptyList()) == null, "未匹配不猜");
    Usage usage = usage("upload=3; download=2; total=9; expire=2000000000");
    check(usage.remainingBytes == 4 && usage.expireSeconds == 2000000000L, "订阅流量和到期时间");
    check(usage(null).remainingBytes == -1 && usage("expire=0").expireSeconds == -1, "未知元数据");
    check(usage("upload=9223372036854775807;download=1;total=3").remainingBytes == 0, "超额无溢出");
    check(usage("upload=-1;download=0;total=2").remainingBytes == -1, "非法计数");
    check(usage("expire=9223372036854775807").expireSeconds == -1, "毫秒转换不会溢出");
  }
  public static void main(String[] args) {
    formats(); yaml(); limits(); policy();
    if (!failures.isEmpty()) throw new AssertionError(failures.toString());
    System.out.println("AirportPoolTest 通过 " + cases + " 项");
  }
}
