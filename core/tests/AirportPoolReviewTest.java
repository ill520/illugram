// SPDX-License-Identifier: GPL-2.0-or-later
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.fluxgram.core.AirportPool;
import org.fluxgram.core.AirportPool.ImportResult;
import org.fluxgram.core.AirportPool.Mode;
import org.fluxgram.core.AirportPool.Node;

/** 从导入结果到账号绑定的独立复验，全程仅使用合成样本。 */
public final class AirportPoolReviewTest {
    private static int checked;

    private static void check(boolean valid, String rule) {
        if (!valid) throw new AssertionError(rule);
        checked++;
    }

    public static void main(String[] args) {
        String prefix = "trojan://synthetic@";
        String first = prefix + "one.invalid:443#HK-1";
        String second = prefix + "two.invalid:443#HK-2";
        String mixed = prefix + "three.invalid:443#JP-HK";
        String changed = "hysteria2://synthetic@four.invalid:443#HK-1";
        ImportResult pool = AirportPool.parse(String.join("\n", first, second, first, mixed,
                changed, "tuic://synthetic@bad.invalid:443"));
        check(pool.nodes.size() == 4 && Integer.valueOf(1).equals(pool.rejected.get("unsupported")),
                "多协议列表应合并重复项，并报告未支持项");

        Node current = pool.nodes.get(0), spare = pool.nodes.get(1);
        check(pool.nodes.get(2).region.isEmpty(), "冲突的地区标签不得猜测");
        check(AirportPool.remap(current, Collections.singletonList(pool.nodes.get(3))) == null,
                "同名同密但协议变化不得继承绑定");
        Map<String, Long> latency = new HashMap<>();
        latency.put(spare.id, 100L);
        check(AirportPool.select(pool.nodes, latency, Collections.emptySet(), Mode.AUTO, "",
                current.id, "HK").node == null, "未测绑定节点不得擅自切换");
        latency.put(current.id, -1L);
        check(AirportPool.select(pool.nodes, latency, Collections.emptySet(), Mode.AUTO, "",
                current.id, "HK").node == spare, "确定失败后只能选可用同区节点");
        check(AirportPool.select(pool.nodes, latency, Collections.emptySet(), Mode.REGION, "JP",
                current.id, "HK").node == null, "指定地区和原绑定不符时等待");
        check(AirportPool.select(pool.nodes, latency, Collections.emptySet(), Mode.OFF, "",
                "", "").node == null, "关闭后不自动挑选节点");
        check(AirportPool.usage("total=100;upload=1;download=2;upload=1").remainingBytes == -1,
                "重复的流量计数应显示未知");
        System.out.println("AirportPoolReviewTest 通过 " + checked + " 项");
    }
}
