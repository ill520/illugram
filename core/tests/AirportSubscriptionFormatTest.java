// SPDX-License-Identifier: GPL-2.0-or-later
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.fluxgram.core.AirportPool.*;
import static org.fluxgram.core.AirportPool.*;

/** 合成的订阅格式及错误隔离。失败时只输出断言名。 */
public final class AirportSubscriptionFormatTest {
  private static final String USER = "11111111-2222-4333-8444-555555555555";
  private static final String TLS = "\"tls\":{\"enabled\":true,\"insecure\":false,\"server_name\":\"site.invalid\"}";
  private static final String BASE = "\"server\":\"node.invalid\",\"server_port\":443,";
  private static final String PASS = "\"password\":\"synthetic\"";
  private static final String TROJAN = "{\"type\":\"trojan\",\"tag\":\"香港 01\"," + BASE + PASS + "," + TLS + "}";
  private static final String LINK = "trojan://synthetic@node.invalid:443?sni=site.invalid#香港 01";
  private static int checks;
  private static final List<String> failures = new ArrayList<>();
  private static void check(boolean ok, String rule) {
    checks++;
    if (!ok) failures.add(rule);
  }
  private static String wrap(String... entries) {
    return "{\"outbounds\":[" + String.join(",", entries) + "]}";
  }
  private static String encode(String data) {
    return Base64.getMimeEncoder().encodeToString(data.getBytes(StandardCharsets.UTF_8));
  }
  private static void protocols() {
    String key = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
    String vless = "{\"type\":\"vless\"," + BASE + "\"uuid\":\"" + USER + "\",\"network\":\"tcp\","
        + "\"flow\":\"xtls-rprx-vision\",\"tls\":{\"enabled\":true,\"server_name\":\"site.invalid\","
        + "\"utls\":{\"enabled\":true,\"fingerprint\":\"chrome\"},"
        + "\"reality\":{\"enabled\":true,\"public_key\":\"" + key + "\",\"short_id\":\"0011\"}}}";
    String vmess = "{\"type\":\"vmess\"," + BASE + "\"uuid\":\"" + USER + "\",\"security\":\"auto\","
        + "\"alter_id\":0,\"transport\":{\"type\":\"ws\",\"path\":\"/a,b?x=1\",\"headers\":{\"Host\":\"site.invalid\"}}}";
    String ss = "{\"type\":\"shadowsocks\"," + BASE + PASS + ",\"method\":\"aes-128-gcm\"}";
    String hy = "{\"type\":\"hysteria2\"," + BASE + PASS + "," + TLS + "}";
    String grpc = TROJAN.replace(BASE, BASE + "\"transport\":{\"type\":\"grpc\",\"service_name\":\"service\"},");
    String list = wrap(TROJAN, vless, vmess, ss, hy, grpc, TROJAN.replace("香港", "JP"));
    ImportResult r = parse(list);
    check(r.nodes.size() == 6 && r.duplicates == 1 && r.rejected.isEmpty(), "五种协议、去重与传输");
    check(r.nodes.size() >= 1 && r.nodes.get(0).id.equals(parse(LINK).nodes.get(0).id)
        && r.nodes.get(0).region.equals("HK"), "链接与 JSON 共用标识和地区");
    check(r.nodes.size() >= 2 && r.nodes.get(1).publicKey.equals(key) && r.nodes.get(1).shortId.equals("0011")
        && r.nodes.get(1).fingerprint.equals("chrome") && r.nodes.get(1).flow.equals("xtls-rprx-vision"), "REALITY");
    check(r.nodes.size() >= 3 && !r.nodes.get(2).tls && r.nodes.get(2).path.equals("/a,b?x=1")
        && r.nodes.get(2).hostHeader.equals("site.invalid") && r.nodes.get(2).cipher.equals("auto"), "VMess 与 WS");
    check(r.nodes.size() >= 4 && r.nodes.get(3).type.equals("ss") && r.nodes.get(3).cipher.equals("aes-128-gcm"), "SS");
    check(r.nodes.size() >= 5 && r.nodes.get(4).network.equals("hysteria") && r.nodes.get(4).tls, "固定端口 HY2");
    check(r.nodes.size() >= 6 && r.nodes.get(5).serviceName.equals("service"), "gRPC");
    check(parse(encode("\ufeff" + list)).nodes.size() == 6, "带字节顺序标记和折行的整段 Base64 JSON");
    String nested = "{\"route\":{\"outbounds\":[" + TROJAN + "],\"rules\":[{},true,null,-1.25e2]},"
        + "\"dns\":{\"servers\":[\"https://ignore.invalid/\"]},\"outbounds\":["
        + "{\"type\":\"selector\",\"outbounds\":[\"香港 01\"]},{\"type\":\"direct\"},{\"type\":\"block\"},"
        + "{\"type\":\"urltest\",\"url\":\"https://never.invalid/\"}," + ss + "]}";
    r = parse(nested);
    check(r.nodes.size() == 1 && r.nodes.get(0).type.equals("ss") && r.rejected.isEmpty(), "只认根出站节点");
    check(parse(wrap(vless.replace("\"enabled\":true,", ""))).nodes.isEmpty(), "禁止隐式开启 REALITY");
    check(parse(wrap(vmess.replace("/a,b?x=1", "/a?ed=1"))).rejected.containsKey("options"), "路径校验共用");
    String hostList = vmess.replace("\"site.invalid\"", "[\"site.invalid\"]");
    check(parse(wrap(hostList, vmess)).duplicates == 1, "WS 单值 Host 数组");
    check(parse(wrap(vmess.replace("\"site.invalid\"", "[\"a.invalid\",\"b.invalid\"]")))
        .rejected.containsKey("options"), "不猜测多值 Host");
    check(parse(wrap(vless.replace(BASE, BASE + "\"packet_encoding\":\"xudp\","), vless)).duplicates == 1,
        "仅影响 UDP 的已知编码不改变 TCP 标识");
    check(parse(wrap(vless.replace(BASE, BASE + "\"packet_encoding\":\"unknown\",")))
        .rejected.containsKey("options"), "不接受未知编码");
    String group = "{\"type\":\"selector\",\"outbounds\":["
        + String.join(",", Collections.nCopies(900, "\"synthetic-node-tag\"")) + "]}";
    check(parse(wrap(group, TROJAN)).nodes.size() == 1, "忽略大型分组的节点名列表");
    check(parse(wrap(TROJAN.replace("香港 01", String.join("", Collections.nCopies(16384,"A")))))
        .rejected.containsKey("limit"), "节点条目仍受长度上限约束");
  }
  private static void mixed() {
    String tuic = "{\"type\":\"tuic\",\"password\":\"hiddenPart\",\"alpn\":[\"h3\"]}";
    String info = "{\"type\":\"direct\",\"tag\":\"剩余流量：3 GB\"}";
    ImportResult r = parse(wrap(tuic, TROJAN.replace("香港 01","HK-hiddenPart"), info,
        TROJAN.replace("香港 01","官网：https://example.invalid/abc"),
        TROJAN.replace("香港 01","到期时间：2028-02-29"), TROJAN.replace("香港 01","官网：东京"),
        "{\"type\":\"unknownSecret\"}", TROJAN.replace("443","0"), TROJAN.replace("false","true")));
    check(r.nodes.size() == 1 && r.nodes.get(0).name.equals("TROJAN"), "不支持条目的凭据也脱敏");
    check(r.summary.unsupported == 2 && r.summary.unsupportedTypes.size() == 2
        && r.summary.unsupportedTypes.containsKey("TUIC") && r.summary.unsupportedTypes.containsKey("Other"),
        "固定类型统计");
    check(Integer.valueOf(1).equals(r.rejected.get("invalid")) && Integer.valueOf(1).equals(r.rejected.get("options")),
        "错误与不支持选项分别计数");
    check("3 GB".equals(r.summary.notices.get("traffic")) && "2028-02-29".equals(r.summary.notices.get("expiry"))
        && "".equals(r.summary.notices.get("website")) && r.summary.pendingEntries.equals(Collections.singletonList(6)),
        "说明和待确认条目不进池");
    r = parse(wrap(TROJAN.replace("香港 01","HK-\\u0031")), "https://site.invalid/sub?token=1");
    check(r.nodes.size() == 1 && r.nodes.get(0).name.equals("TROJAN"), "标签转义后再与订阅地址比对");
    r = parse(encode("\ufeff" + LINK + "\r\n剩余流量：1 GiB\r\n官网：https://example.invalid\nssr://fake"));
    check(r.nodes.size() == 1 && r.summary.unsupported == 1 && "1 GiB".equals(r.summary.notices.get("traffic"))
        && r.summary.notices.containsKey("website") && !r.rejected.containsKey("invalid"), "链接混合纯文字说明");
    String yaml = "proxies:\n- {type: trojan, name: '官网: demo.invalid', port: 0}\n"
        + "- {type: trojan, name: HK, server: node.invalid, port: 443, password: synthetic, sni: site.invalid}\n"
        + "- {type: tuic, name: 'JP'}\n- {type: ss, name: 'invalid'}\n";
    r = parse(encode(yaml));
    check(r.nodes.size() == 1 && r.nodes.get(0).id.equals(parse(LINK).nodes.get(0).id) && r.summary.unsupported == 1
        && r.summary.notices.containsKey("website") && r.rejected.containsKey("invalid"), "编码 YAML 部分导入");
    Usage usage = usage("UPLOAD=3; download=5; total=100; expire=2000000000;");
    check(usage.remainingBytes == 92 && usage.expireSeconds == 2000000000L, "流量和过期时间");
    usage = usage("upload=3; download=5; total=100; expire=1; expire=2");
    check(usage.remainingBytes == 92 && usage.expireSeconds == -1, "过期值歧义不污染流量");
  }
  private static void strict() {
    String[] bad = {"null", "false", "[]", "{}", TROJAN.replace("443","65536"), TROJAN.replace("443","443.0"),
        TROJAN.replace("node.invalid","127.0.0.1"), TROJAN.replace("node.invalid","localhost"),
        TROJAN.replace(PASS, PASS + "," + PASS), TROJAN.replace(PASS, "\"password\":true"),
        TROJAN.replace("false","true"), TROJAN.replace("false","\"false\""), TROJAN.replace("true","false"),
        TROJAN.replace(TLS, TLS + ",\"detour\":\"direct\""), TROJAN.replace(TLS,TLS + ",\"extra\":{}"),
        TROJAN.replace(TLS,TLS + ",\"extra\":[]"), TROJAN.replace(TLS,TLS + ",\"tls.enabled\":true"),
        TROJAN.replace(TLS,TLS + ",\"transport\":{\"type\":\"http\"}"),
        TROJAN.replace("\"insecure\":false","\"alpn\":[\"h2\"]")};
    for (int i = 0; i < bad.length; i++) {
      ImportResult r = parse(wrap(bad[i], TROJAN));
      check(r.nodes.size() == 1 && r.duplicates == 0 && r.rejected.size() == 1 && r.rejected.containsValue(1),
          "单节点错误隔离 " + i);
    }
    for (String invalid : Arrays.asList(wrap(TROJAN) + "{}", wrap(TROJAN, ""), wrap(TROJAN.replace("443","0443")),
        wrap(TROJAN.replace("香港","\\z")), "{\"outbounds\":[" + TROJAN + "],\"outbounds\":[]}",
        "{\"route\":{\"outbounds\":[" + TROJAN + "]}}", "{\"outbounds\":{}}", wrap(TROJAN) + "\n" + LINK)) {
      ImportResult r = parse(invalid);
      check(r.nodes.isEmpty() && r.rejected.containsKey("invalid"), "结构损坏不导入局部结果");
    }
    String many = String.join(",", Collections.nCopies(MAX_NODES + 1, TROJAN));
    check(parse(wrap(many)).rejected.containsKey("limit"), "节点数上限");
    String depth = String.join("", Collections.nCopies(80, "["));
    check(parse(wrap(depth + "null" + depth.replace('[', ']'), TROJAN)).rejected.containsKey("limit"), "嵌套深度上限");
  }
  private static void yamlAnchors() {
    String fields = "type: trojan, server: node.invalid, port: 443, password: synthetic, sni: site.invalid";
    String root = "defaults: &common {" + fields + "}\n";
    String valid = "  - {name: 香港流量专线, " + fields + "}\n";
    ImportResult r = parse(root + "proxies:\n  - <<: *common\n    name: 香港流量专线\n"
        + "  - {name: '日本, 东京', server: second.invalid, <<: *common}\n");
    check(r.nodes.size() == 2 && r.nodes.get(0).name.equals("香港流量专线")
        && r.nodes.get(1).region.equals("JP") && r.nodes.get(1).host.equals("second.invalid")
        && r.rejected.isEmpty(), "块与流式合并按本地字段优先");
    String template = "defaults: &base\n  type: trojan\n  server: node.invalid\n  port: 443\n  password: synthetic\n";
    r = parse("\ufeff" + (template + "proxies: [{<<: *base, name: 流量优化香港}, *base]").replace("\n","\r\n"));
    check(r.nodes.size() == 1 && r.duplicates == 1 && r.rejected.isEmpty(), "块模板与流式列表");
    r = parse("proxies:\n  - &a {" + fields + ", name: 香港}\n  - *a\n  - {<<: *a, name: 东京, port: 8443}\n");
    check(r.nodes.size() == 2 && r.duplicates == 1 && r.rejected.isEmpty(), "节点锚点与列表别名");
    r = parse("proxies:\n  - &a\n    " + fields.replace(", ","\n    ")
        + "\n  - {<<: *a, port: 8443}\n");
    check(r.nodes.size() == 2 && r.rejected.isEmpty(), "块节点锚点");
    String broken = "loop: &loop {<<: *loop}\nchain: &chain {<<: *common}\n";
    r = parse(root + broken + "proxies:\n  - *missing\n  - *loop\n  - *chain\n"
        + "  - {<<: [*common, *common]}\n  - !!object {}\n  - {<<: *common, skip-cert-verify: true}\n" + valid);
    check(r.nodes.size() == 1 && r.rejected.values().stream().mapToInt(Integer::intValue).sum() == 6,
        "拒绝嵌套引用和自定义类型，不影响相邻节点");
    r = parse(root + root + "proxies:\n  - *common\n" + valid);
    check(r.nodes.size() == 1 && r.duplicates == 0 && r.rejected.containsKey("invalid"), "重名模板不可猜测");
    r = parse(root.replace("port: 443", "port: 443, skip-cert-verify: true")
        + "proxies:\n  - {<<: *common, name: 香港}\n" + valid);
    check(r.nodes.size() == 1 && r.rejected.containsKey("options"), "合并后仍做安全校验");
    r = parse(root + "proxies:\n  - {<<: *common, name: HK-synthetic, password: otherValue}\n");
    check(r.nodes.size() == 1 && r.nodes.get(0).name.equals("TROJAN"), "覆盖模板口令后仍屏蔽原值");
    StringBuilder templates = new StringBuilder();
    for (int i=0; i<129; i++) templates.append("item").append(i).append(": &a").append(i).append(" {port: 1}\n");
    check(parse(templates + "proxies:\n" + valid).rejected.containsKey("limit"), "模板数量上限");
  }

  private static void plainNamesAndWrappedLinks() {
    String base = "trojan://synthetic@node.invalid:443#";
    String input = "\ufeff" + base + "香港流量专线\r\n" + base.replace("443","8443") + "流量倍率 2x\r\n"
        + base.replace("443","8444") + "剩余流量优化专线\r\n" + base + "剩余流量：2 GB\r\n"
        + base.replace("node.invalid","127.0.0.1") + "流量正常\r\n";
    String wrapped = Base64.getUrlEncoder().withoutPadding().encodeToString(input.getBytes(StandardCharsets.UTF_8));
    check((wrapped.contains("-") || wrapped.contains("_")) && wrapped.length() % 4 != 0, "缺补位和网址安全字符样例");
    ImportResult r = parse(wrapped.substring(0,40) + "\r\n" + wrapped.substring(40));
    check(r.nodes.size() == 3 && r.duplicates == 0 && "2 GB".equals(r.summary.notices.get("traffic"))
        && Integer.valueOf(1).equals(r.rejected.get("invalid")), "中文线路名含流量字样仍可用");
  }

  private static void deadlineAndCancellation() throws Exception {
    Thread.currentThread().interrupt();
    try {
      ImportResult r = parse(wrap(TROJAN));
      check(Thread.currentThread().isInterrupted() && r.nodes.isEmpty() && r.rejected.containsKey("timeout"),
          "中断不清标志且无局部结果");
    } finally {
      Thread.interrupted();
    }
    Class<?> type = Class.forName("org.fluxgram.core.AirportParser");
    java.lang.reflect.Constructor<?> create = type.getDeclaredConstructor();
    create.setAccessible(true);
    Object parser = create.newInstance();
    java.lang.reflect.Method read = type.getDeclaredMethod("read",String.class,String.class);
    read.setAccessible(true);
    Thread.sleep(3100);
    ImportResult r = (ImportResult)read.invoke(parser,LINK,"");
    check(r.nodes.isEmpty() && r.rejected.containsKey("timeout"), "解析会话超出三秒预算后停止");
  }

  private static void allSkipped() {
    ImportResult r = parse("ssr://fake\nanytls://fake\ninvalid\n" + LINK.replace("node.invalid","127.0.0.1")
        + "\n" + LINK.replace("香港 01","剩余流量:1GB"));
    check(r.nodes.isEmpty() && r.summary.unsupported == 2 && Integer.valueOf(2).equals(r.rejected.get("invalid"))
        && "1 GB".equals(r.summary.notices.get("traffic")), "零可用节点时保留分类原因");
  }

  private static void skippedLinkCredentials() {
    String label = LINK.replace("香港 01","HK-QZ");
    String encoded = Base64.getUrlEncoder().withoutPadding()
        .encodeToString("aes-128-gcm:qz".getBytes(StandardCharsets.UTF_8));
    String vmess = encode("{\"id\":\"qz\",\"v\":\"3\"}");
    for (String skipped : Arrays.asList("trojan://qz@second.invalid:443?plugin=other",
        "hy2://%71%7A@second.invalid:443?obfs=other", "ss://" + encoded + "@second.invalid:443?plugin=other",
        "vmess://" + vmess)) {
      ImportResult r = parse(label + "\n" + skipped);
      check(r.nodes.size() == 1 && r.nodes.get(0).name.equals("TROJAN") && r.nodes.get(0).region.isEmpty()
          && r.rejected.equals(Collections.singletonMap("options",1)), "跳过分享链接时遮蔽口令并保留原因");
    }
    ImportResult clean = parse(label + "\ntrojan://other@second.invalid:443?plugin=other");
    check(clean.nodes.size() == 1 && clean.nodes.get(0).region.equals("HK"), "无关的失败链接不影响线路名");
  }

  private static void partialYamlCredentials() {
    String good = "  - {type: trojan, name: HK-QZ, server: node.invalid, port: 443, password: synthetic}\n";
    String fields = "type: trojan, server: second.invalid, port: 443, password: 'qz', alpn: [h2]";
    for (String yaml : Arrays.asList("proxies:\n" + good + "  - {" + fields + "}",
        "proxies:\n  - " + fields.replace(", ","\n    ") + "\n" + good,
        "defaults: &base {" + fields + "}\nproxies:\n  - {<<: *base, name: 东京}\n" + good)) {
      ImportResult r = parse(yaml);
      check(r.nodes.size() == 1 && r.nodes.get(0).name.equals("TROJAN") && r.nodes.get(0).region.isEmpty()
          && r.rejected.equals(Collections.singletonMap("options",1)), "映射读取中止后仍遮蔽已读口令");
    }
    ImportResult clean = parse("proxies:\n" + good + "  - {" + fields.replace("'qz'","'other'") + "}");
    check(clean.nodes.size() == 1 && clean.nodes.get(0).region.equals("HK"), "无关的失败映射不影响线路名");
  }

  public static void main(String[] args) throws Exception {
    protocols();
    mixed();
    strict();
    yamlAnchors();
    plainNamesAndWrappedLinks();
    deadlineAndCancellation();
    allSkipped();
    skippedLinkCredentials();
    partialYamlCredentials();
    if (!failures.isEmpty()) throw new AssertionError(failures.size() + "/" + checks + " " + failures);
    System.out.println("AirportSubscriptionFormatTest 通过 " + checks + " 项");
  }
}
