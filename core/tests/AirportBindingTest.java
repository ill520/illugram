// SPDX-License-Identifier: GPL-2.0-or-later
import java.util.*;
import static org.fluxgram.core.AirportPool.*;

public final class AirportBindingTest {
  static void require(boolean b, String reason) {
    if (!b) throw new AssertionError(reason);
  }
  public static void main(String[] args) {
    String first = "trojan://fake@one.invalid:443#HK-01";
    String add = "\ntrojan://other@two.invalid:443?type=ws&path=%2Fhk#JP-02";
    Node before = parse(first).nodes.get(0);
    List<Node> fresh = parse(first + add).nodes;
    Node same = fresh.get(0);
    require(same.name.equals("TROJAN") && same.region.isEmpty(), "脱敏名和地区不得泄露");
    require(remap(before, fresh) == same, "脱敏不应导致原 ID 被判失效");
    Map<String,Long> latency = Collections.singletonMap(before.id, 5L);
    for (Mode mode : Arrays.asList(Mode.AUTO, Mode.NODE, Mode.REGION)) {
      require(select(fresh, latency, Collections.emptySet(), mode, "HK", before.id, "HK").node == same,
          "已绑定节点只校验原地区");
    }
    require(remap(before, parse(first.replace("HK-01","JP-01")+add).nodes)==null, "真实地区变化仍等待");
    require(remap(before, parse(first.replace("HK-01","private")+add).nodes)==null, "未知地区仍等待");
    require(remap(before, parse(first.replace("one.invalid","new.invalid")+add).nodes)==null, "隐藏名不用于猜新地址");
    System.out.println("AirportBindingTest 通过 8 项");
  }
}
