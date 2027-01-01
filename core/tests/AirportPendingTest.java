// SPDX-License-Identifier: GPL-2.0-or-later
import java.util.*;
import static org.fluxgram.core.AirportPool.*;

public final class AirportPendingTest {
  public static void main(String[] args) throws Exception {
    String base = "trojan://synthetic@one.invalid:443#";
    String[] names = {"HK", "官网：香港专线", "到期时间：东京", "剩余流量：香港", "重置专线",
        "官网：demo.invalid", "到期时间：2028-02-29", "流量重置：3天", "官网：https://",
        "官网：demo.invalid/secret", "剩余流量：1 GiB", "到期时间：2027-02-29", "官网：线路.中文",
        "Official Website: JP-A", "官网：demo.invalid:443/path", "流量重置：香港线路"};
    ImportResult result = parse(base + String.join("\n" + base, names));
    List<?> pending = (List<?>) Summary.class.getField("pendingEntries").get(result.summary);
    if (!pending.equals(Arrays.asList(2,3,4,9,12,13,14,16))) throw new AssertionError(pending);
    if (result.nodes.size() != 1 || result.duplicates != 1 || !result.rejected.isEmpty()) throw new AssertionError();
    try { pending.clear(); throw new AssertionError(); }
    catch (UnsupportedOperationException expected) { /* 只读汇总 */ }
    System.out.println("AirportPendingTest 3 checks");
  }
}
