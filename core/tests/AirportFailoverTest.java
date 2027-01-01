// SPDX-License-Identifier: GPL-2.0-or-later
import java.util.*;
import static org.fluxgram.core.AirportPool.*;

/** 同轮失败只影响这次选点，不写回其他账号共享的测速结果。 */
public final class AirportFailoverTest {
  static void check(boolean valid, String message) {
    if (!valid) throw new AssertionError(message);
  }
  static Set<String> ids(String... ids) {
    return new HashSet<>(Arrays.asList(ids));
  }
  public static void main(String[] args) {
    List<Node> pool = parse("trojan://fake@a.invalid:443#HK-A\n"
        + "trojan://fake@b.invalid:443#HK-B\n"
        + "trojan://fake@c.invalid:443#HK-C\n"
        + "trojan://fake@d.invalid:443#JP-D\n"
        + "trojan://fake@e.invalid:443#Unknown").nodes;
    Node a = pool.get(0), b = pool.get(1), c = pool.get(2), d = pool.get(3), e = pool.get(4);
    Map<String, Long> delays = new HashMap<>();
    delays.put(a.id, 5L);
    delays.put(b.id, 10L);
    delays.put(c.id, 12L);
    delays.put(d.id, 4L);
    delays.put(e.id, 20L);
    Set<String> failed = ids(a.id, b.id);
    check(select(pool, delays, ids(), Mode.AUTO, "", b.id, "HK", failed).node == c, "同区第三条");
    check(select(pool, delays, ids(), Mode.AUTO, "", c.id, "HK", failed).node == c, "保留健康绑定");
    check(select(pool, delays, ids(), Mode.AUTO, "", a.id, "HK", ids(a.id,b.id,c.id)).node == null, "同区耗尽");
    check(select(pool, delays, ids(), Mode.NODE, a.id, "", "", failed).node == null, "未绑定时不替换手选");
    check(select(pool, delays, ids(), Mode.REGION, "HK", "", "", failed).node == c, "不跨指定地区");
    check(select(pool, delays, ids(), Mode.AUTO, "", e.id, "", ids(e.id)).node == null, "未知地区停住");
    check(select(pool, delays, ids(), Mode.AUTO, "", "gone", "HK", failed).node == null, "失配等待");
    check(select(pool, delays, ids(), Mode.AUTO, "", a.id, "HK").node == a, "不影响其他账号");
    check(select(pool, delays, ids(d.id), Mode.AUTO, "", "", "", failed).node == c, "新账号先选空闲");
    check(select(pool, delays, ids(), Mode.AUTO, "", "", "", failed).node == d, "无约束自动选最快");
    check(select(pool, delays, ids(), Mode.NODE, a.id, a.id, "HK", failed).node == null, "已固定入口不可改绑");
    delays.put(a.id, -1L);
    check(select(pool, delays, ids(), Mode.NODE, a.id, a.id, "HK", ids()).node == null, "固定测速失败等待");
    System.out.println("AirportFailoverTest 通过 12 项");
  }
}
