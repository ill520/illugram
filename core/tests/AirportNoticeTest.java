// SPDX-License-Identifier: GPL-2.0-or-later
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.fluxgram.core.AirportPool.*;
import static org.fluxgram.core.AirportPool.*;

/** 只使用第一版已有接口，验证说明项不会占用节点、参与测速候选或影响去重。 */
public final class AirportNoticeTest {
  private static int checks;
  private static final List<String> failures = new ArrayList<>();
  private static void check(boolean ok, String rule) {
    if (!ok) failures.add(rule + " " + checks);
    checks++;
  }

  public static void main(String[] args) {
    String base = "trojan://synthetic@one.invalid:443#";
    for (String name : Arrays.asList("剩余流量：12.3 GB", "剩餘流量: 2.4 GiB", "套餐到期时间:2027-05-15",
        "📅 过期时间：2027/12/31 15:03:00", "官网：https://demo.invalid/token", "官方網站: example.invalid",
        "距离下次重置剩余：6 天", "Traffic%20Left%3A%2012MB", "Remaining Data: 5 GB",
        "Expires on: 2028-02-29", "Expiry Date: 2027-03-01", "Official Website: https://demo.invalid",
        "套餐到期：长期有效", "剩余流量：无限", "Traffic Reset: 3 days", "过期时间：已过期")) {
      ImportResult result = parse(base + name);
      check(result.nodes.isEmpty() && result.rejected.isEmpty(), "说明不进池");
    }
    for (String name : Arrays.asList("香港 01", "HK 官网优化", "官网专线 香港 01", "流量倍率×1",
        "Traffic Pro US", "Expiry Tokyo", "东京 剩余流量 5 GB", "Traffic Light", "官网加速",
        "官网", "Expires Express", "官网日本 1", "剩余流量优化专线")) {
      check(parse(base + name).nodes.size() == 1, "正常节点保留");
    }
    String mixed = base + "到期时间:2027-05-10\n" + base + "HK-1\n" + base + "香港\n"
        + "trojan://synthetic@two.invalid:443#剩余流量:2GB";
    ImportResult result = parse(Base64.getEncoder().encodeToString(mixed.getBytes(StandardCharsets.UTF_8)));
    check(result.nodes.size() == 1 && result.nodes.get(0).name.equals("HK-1") && result.duplicates == 1,
        "说明不抢占去重标识");
    if (!result.nodes.isEmpty()) {
      Node n = result.nodes.get(0);
      check(select(result.nodes, Collections.singletonMap(n.id,12L), Collections.emptySet(),
          Mode.AUTO,"","","").node == n && n.name.equals("HK-1"), "选点只能见到真实节点");
    }
    String yaml = "proxies:\n  - {type: vmess, name: '套餐到期: 2027-05-10', server: 127.0.0.1}\n"
        + "  - {type: ssr, name: '官网: https://demo.invalid'}\n"
        + "  - {type: trojan, name: 'HK-01', server: node.invalid, port: 443, password: fake}\n";
    result = parse(yaml);
    check(result.nodes.size() == 1 && result.rejected.isEmpty(), "先识别 YAML 说明再校验协议");
    result = parse(String.join("\n", Collections.nCopies(MAX_NODES + 1, base + "剩余流量：1GB")));
    check(result.nodes.isEmpty() && result.rejected.containsKey("limit"), "说明同样占用输入限额");
    String secret = "trojan://otherPass@two.invalid:443?type=ws&path=%2FprivatePath#JP-1";
    String service = "trojan://abc@three.invalid:443?type=grpc&serviceName=privateSvc#US-1";
    for (String title : Arrays.asList("HK-otherPass","otherpass","privatePath","US-privateSvc",
        "abc","site.invalid")) {
      result = parse(base + title + "\n" + secret + "\n" + service);
      check(result.nodes.size() == 3 && result.nodes.get(0).name.equals("TROJAN")
          && result.nodes.get(0).region.isEmpty(), "屏蔽其他节点敏感名");
    }
    result = parse(base.replace("synthetic","a") + "Japan-1\n" + service + "\n" + secret);
    check(result.nodes.size() == 3 && result.nodes.get(0).region.equals("JP")
        && result.nodes.get(1).name.equals("US-1"), "短密码不吞正常地区");
    for (String credential : Arrays.asList("a", "qz", "7", "83")) {
      String local = base.replace("synthetic", credential);
      String label = "香港-" + credential.toUpperCase(Locale.ROOT) + "_01";
      check(parse(local + label).nodes.get(0).name.equals("TROJAN"), "本节点短口令");
      check(parse(base + label + "\n" + local.replace("one.invalid", "two.invalid") + "JP-02")
          .nodes.get(0).name.equals("TROJAN"), "跨节点短口令");
      check(parse(base + label, "https://site.invalid/sub?token=" + credential)
          .nodes.get(0).name.equals("TROJAN"), "订阅短令牌");
    }
    check(parse(base + "HK-QZ", "https://site.invalid/sub?access_token=%71%7A")
        .nodes.get(0).name.equals("TROJAN"), "编码短令牌");
    check(parse(base + "香港 (qz)", "https://site.invalid/sub/qz")
        .nodes.get(0).name.equals("TROJAN"), "路径短令牌");
    for (String name : Arrays.asList("Japan-1", "HK-01", "Tokyo-10")) {
      String flags = "https://site.invalid/sub?v=1&emoji=01&limit=10";
      check(parse(base.replace("synthetic","a") + name, flags).nodes.get(0).name.equals(name),
          "普通短参数不吞编号");
    }
    check(parse(base.replace("synthetic","1") + "HK-01").nodes.get(0).name.equals("HK-01"),
        "短数字不匹配较长编号子串");
    check(parse(base.replace("synthetic","gb") + "剩余流量:8GB").summary.notices.get("traffic").isEmpty(),
        "汇总短口令不回显");
    result = parse(secret + "\n" + base + "JP-002");
    check(result.nodes.get(1).region.equals("JP") && remap(result.nodes.get(1),
        parse(base.replace("one.invalid","new.invalid") + "JP-002").nodes) != null, "正常同区更新保留");
    String ws = "trojan://synthetic@one.invalid:443?type=ws&path=";
    for (String path : Arrays.asList("%2Fa%3Fed%3D1024", "%2Fa%3Fk%3D1%26%2565%2564%3D8",
        "%2Fa%3Fed%3D%26ed%3D1", "%2Fa%3Fe%2564%3D16")) {
      result = parse(ws + path);
      check(result.nodes.isEmpty() && result.rejected.containsKey("options"), "拒绝隐藏早发参数");
    }
    for (String path : Arrays.asList("%2Fa%23b", "%2Fa%3Fseed%3D1%26ok%3Ded", "%2Fa%23b%3Fed%3D1"))
      check(parse(ws + path).nodes.size() == 1, "普通查询及片段保留");
    if (!failures.isEmpty()) throw new AssertionError(failures.toString());
    System.out.println("AirportNoticeTest 通过 " + checks + " 项");
  }
}
