// SPDX-License-Identifier: GPL-2.0-or-later
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.fluxgram.core.AirportPool.*;
import static org.fluxgram.core.AirportPool.*;

/** 只输出合成用例的断言名称，摘要不应携带地址、任意标签或凭据。 */
public final class AirportSummaryTest {
  private static int checks;
  private static void check(boolean ok, String rule) {
    if (!ok) throw new AssertionError(rule);
    checks++;
  }
  private static String encode(String text) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
  }
  private static void readOnly(Map<?,?> m) {
    try { m.clear(); throw new AssertionError("集合不应可写"); }
    catch (UnsupportedOperationException expected) { checks++; }
  }
  public static void main(String[] args) {
    String base = "trojan://synthetic@one.invalid:443#";
    String mixed = base + "HK-1\n" + base + "香港\nssr://fake\nSSR://other\ntuic://fake\nanytls://fake\n"
        + "sensitive-credential://private.invalid\ninvalid\n" + base + "流量剩余: 12.50GB\n"
        + base + "到期时间：2027/05/01 14:00\n" + base + "官网:https://site.invalid/synthetic?token=secret\n"
        + base + "距离下次重置剩余：7 天";
    ImportResult result = parse(encode(mixed));
    Summary s = result.summary;
    check(s.imported == 1 && s.duplicates == 1 && s.unsupported == 5, "可导入、重复、不支持分别计数");
    check(s.rejected.equals(result.rejected) && s.rejected.get("invalid") == 1, "保留旧错误统计");
    check(s.unsupportedTypes.size() == 4 && Integer.valueOf(2).equals(s.unsupportedTypes.get("SSR"))
        && Integer.valueOf(1).equals(s.unsupportedTypes.get("TUIC"))
        && Integer.valueOf(1).equals(s.unsupportedTypes.get("AnyTLS"))
        && Integer.valueOf(1).equals(s.unsupportedTypes.get("Other")), "协议固定名单");
    check(s.notices.size() == 4 && "12.50 GB".equals(s.notices.get("traffic"))
        && "2027-05-01".equals(s.notices.get("expiry")) && "7".equals(s.notices.get("reset"))
        && "".equals(s.notices.get("website")), "只展示受控字段");
    readOnly(s.notices);
    readOnly(s.rejected);
    readOnly(s.unsupportedTypes);
    Summary y = parse("proxies:\n- {type: ssr, name: '香港'}\n- {type: TUIC, name: fake}\n"
        + "- {type: AnyTLS, name: fake}\n- {type: 'do-not-show-this', name: fake}").summary;
    check(y.unsupported == 4 && y.unsupportedTypes.keySet().equals(s.unsupportedTypes.keySet()),
        "YAML 和链接共用协议名单");
    check("".equals(parse(base + "到期时间:2027-02-31").summary.notices.get("expiry")), "无效日期不显示数值");
    check("".equals(parse(base + "剩余流量:3 GB https://site.invalid/secret").summary.notices.get("traffic")),
        "带地址的流量原文不显示");
    check("".equals(parse(base + "到期时间:2027-03-01 synthetic").summary.notices.get("expiry")),
        "带凭据的日期原文不显示");
    check("".equals(parse(base.replace("synthetic","123") + "剩余流量:123GB").summary.notices.get("traffic")),
        "数字密码不作为用量回显");
    check("5 GiB".equals(parse("vmess://" + encode("{\"ps\":\"剩余流量：5GiB\"}")).summary.notices.get("traffic")),
        "VMess JSON 说明");
    String ssr = "ssr://" + encode("node.invalid:443:origin:plain:plain:ZmFrZQ/?remarks=" + encode("套餐到期:2028-02-29"));
    Summary info = parse(ssr).summary;
    check(info.unsupported == 0 && "2028-02-29".equals(info.notices.get("expiry")), "SSR 说明不计入不支持");
    check(parse(base + "官网:demo.invalid\n" + base + "官网:second.invalid").summary.notices.size() == 1,
        "同类说明合并");
    Summary limit = parse(String.join("\n", Collections.nCopies(MAX_NODES + 1, "ssr://fake"))).summary;
    check(limit.imported == 0 && limit.unsupportedTypes.isEmpty() && limit.rejected.containsKey("limit"),
        "整份拒绝不残留局部摘要");
    String url = "https://demo.invalid/syntheticRoute?token=test%2Donly&value=anotherKey";
    for (String title : Arrays.asList("syntheticRoute", "HK-test-only", "anotherKey")) {
      ImportResult hidden = parse(base + title,url);
      check(hidden.nodes.size() == 1 && "TROJAN".equals(hidden.nodes.get(0).name), "订阅地址片段脱敏");
    }
    check("HK-01".equals(parse(base + "HK-01",url).nodes.get(0).name), "普通节点名不受影响");
    check("".equals(parse(base + "剩余流量:123GB", "https://demo.invalid/sub?token=123")
        .summary.notices.get("traffic")), "订阅地址敏感数字不回显");
    check("TROJAN".equals(parse(base + "hiddenKey\n" + "tuic://demo:hiddenKey@two.invalid:443").nodes.get(0).name),
        "不支持节点的显式凭据同样不回显");
    check("TROJAN".equals(parse(base + "privatePart","https://site.invalid/sub%2FprivatePart").nodes.get(0).name),
        "地址中编码的分隔符");
    check("".equals(parse(base + "剩余流量:18GB", "https://demo.invalid/sub?token=18")
        .summary.notices.get("traffic")), "短数字敏感段不回显");
    check("2029-01-01".equals(parse(base + "Expire Date: 2029-01-01").summary.notices.get("expiry")),
        "英文到期日期");
    check(safeWebSocketPath("") && safeWebSocketPath("/a#b")
        && safeWebSocketPath("/x?id=1&name=ed") && !safeWebSocketPath("/x?%65%64=1024")
        && !safeWebSocketPath("/x?id=1&ed=0&ed=1"), "桥接层路径校验");
    StringBuilder many = new StringBuilder();
    for (int i=0; i<MAX_NODES; i++) many.append("trojan://fakeToken").append(i)
        .append("@node.invalid:443#香港 ").append(i).append('\n');
    check(parse(many.toString(),url).summary.imported == MAX_NODES, "有界批量脱敏");
    System.out.println("AirportSummaryTest 通过 " + checks + " 项");
  }
}
