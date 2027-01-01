// SPDX-License-Identifier: GPL-2.0-or-later
import java.util.*;
import org.fluxgram.core.AirportPool.Node;
import static org.fluxgram.core.AirportPool.*;

/** 用合成节点复核订阅替换。匹配单位是原节点标识，不是账号。 */
public final class AirportRemapTest {
  private static int checks;
  private static void check(boolean ok, String reason) {
    if (!ok) throw new AssertionError(reason);
    checks++;
  }
  private static Node node(String address, String label) {
    return parse("trojan://synthetic@" + address + ".invalid:443#" + label).nodes.get(0);
  }
  private static final Node A = node("one","HK-01"), B = node("two","HK-01"),
      C = node("three","HK-01"), D = node("four","HK-01");

  public static void main(String[] args) {
    List<Node> old = Arrays.asList(A,B);
    List<String> accounts = Arrays.asList(A.id, B.id);
    Map<String,Node> kept = remapAll(old, Collections.singletonList(A), accounts);
    check(kept.size() == 1 && kept.get(A.id) == A && !kept.containsKey(B.id),
        "删掉 B 后不得并入原样保留的 A");
    check(remapAll(Arrays.asList(B,A), Collections.singletonList(A), Collections.singleton(B.id)).equals(kept),
        "未绑定的精确标识仍须保留");
    check(remapAll(old, Collections.singletonList(C), accounts).isEmpty(), "多对一歧义等待");
    check(remapAll(Collections.singletonList(A), Arrays.asList(C,D), accounts).isEmpty(), "一对多歧义等待");
    check(remapAll(old, Arrays.asList(C,D), accounts).isEmpty(), "多对多歧义等待");
    check(remapAll(old, Collections.singletonList(C), Collections.singleton(A.id)).isEmpty(),
        "旧池未绑定项同样可能换址，不能推断是 A");
    Map<String,Node> changed = remapAll(old, Arrays.asList(C,A), accounts);
    check(changed.get(A.id) == A && changed.get(B.id) == C, "精确匹配后剩余唯一可换址");
    check(remapAll(Arrays.asList(B,A), Arrays.asList(A,C), accounts).equals(changed),
        "新旧表顺序均不改变匹配");
    Node rename = node("one","香港 新名");
    changed = remapAll(old, Arrays.asList(rename,C), accounts);
    check(changed.get(A.id) == rename && changed.get(B.id) == C, "原地址改名和另一节点换址");
    check(remapAll(Collections.singletonList(A), Collections.singletonList(B), accounts)
        .equals(Collections.singletonMap(B.id,B)), "B 缺席一轮再恢复时仍优先其原绑定");
    check(remapAll(Collections.emptyList(), old, accounts).size() == 2, "等待绑定按原标识恢复");
    check(remapAll(old, Collections.emptyList(), accounts).isEmpty(), "无映射不填别名");
    check(remapAll(Arrays.asList(A,A), Arrays.asList(C,C), Arrays.asList(A.id,A.id))
        .equals(Collections.singletonMap(A.id,C)), "两个账号原先主动共享同一旧节点可一起迁移");
    Node wrong = node("one","JP-01");
    check(remapAll(Arrays.asList(wrong,B), Collections.singletonList(A), accounts).equals(kept),
        "同 ID 恢复后按账号原地区校验，不受上一轮冲突影响");
    check(remapAll(old, Collections.singletonList(wrong), accounts).get(A.id) == wrong
        && remap(A,Collections.singletonList(wrong)) == null, "批量预留原标识，单条入口仍拒绝跨区");
    Node other = parse("trojan://different@other.invalid:443#HK-01").nodes.get(0);
    check(remapAll(Collections.singletonList(A), Collections.singletonList(other), accounts).isEmpty(),
        "凭据变化不能按同名绑定");
    check(remapAll(Collections.singletonList(node("one","local")), Collections.singletonList(node("two","local")),
        Collections.singleton(A.id)).isEmpty(), "未知地区不猜测");
    try { kept.clear(); throw new AssertionError("同一快照不允许被调用方改写"); }
    catch (UnsupportedOperationException expected) { checks++; }

    // 四个地址的所有旧表、新表与等待标识组合，任何两个不同旧标识均不能合并。
    int combinations = 0;
    for (int i=0; i<16; i++) for (int j=0; j<16; j++) for (int k=0; k<16; k++) {
      List<Node> previous = subset(i), next = subset(j);
      Set<String> bound = new HashSet<>();
      for (Node n : subset(k)) bound.add(n.id);
      Map<String,Node> map = remapAll(previous,next,bound);
      Set<String> targets = new HashSet<>();
      for (Map.Entry<String,Node> entry : map.entrySet()) {
        if (!next.contains(entry.getValue()) || !targets.add(entry.getValue().id))
          throw new AssertionError("跨旧标识共用或表外映射");
      }
      for (Node n : next) if ((previous.contains(n) || bound.contains(n.id)) && map.get(n.id) != n)
        throw new AssertionError("精确标识未保留");
      combinations++;
    }
    System.out.println("AirportRemapTest 通过 " + checks + " 项，穷举 " + combinations + " 组映射");
  }

  private static List<Node> subset(int mask) {
    List<Node> list = new ArrayList<>();
    for (Node n : Arrays.asList(A,B,C,D)) {
      if ((mask & 1) != 0) list.add(n);
      mask >>= 1;
    }
    return list;
  }
}
