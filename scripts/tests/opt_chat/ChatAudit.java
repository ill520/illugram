// SPDX-License-Identifier: GPL-2.0-or-later
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import org.junit.runner.*;
import org.junit.runner.notification.*;

/** 每个请求只接受对应方法的实际起止事件。 */
public final class ChatAudit extends RunListener {
    private final List<String> started = new ArrayList<>(), finished = new ArrayList<>();
    private boolean skipped;
    private static String id(Description d) { return d.getClassName()+"."+d.getMethodName(); }
    public void testStarted(Description d) { started.add(id(d)); }
    public void testFinished(Description d) { finished.add(id(d)); }
    public void testIgnored(Description d) { skipped = true; }
    public void testAssumptionFailure(Failure f) { skipped = true; }
    public static void main(String[] names) throws Exception {
        if (names.length==0 || new HashSet<>(Arrays.asList(names)).size()!=names.length) System.exit(1);
        JUnitCore core = new JUnitCore();
        ChatAudit audit = new ChatAudit();
        core.addListener(audit);
        for (String name : names) {
            int dot = name.lastIndexOf('.');
            Class<?> cls = Class.forName(name.substring(0,dot));
            Result result = core.run(Request.method(cls,name.substring(dot+1)));
            if (!result.wasSuccessful() || result.getRunCount()!=1 || result.getIgnoreCount()!=0 ||
                    audit.skipped || !audit.started.equals(audit.finished) ||
                    audit.finished.size()!=1 || !audit.finished.get(0).equals(name)) {
                System.out.println("FAIL "+name);
                System.exit(1);
            }
            System.out.println("CASE "+audit.finished.get(0));
            audit.started.clear();
            audit.finished.clear();
        }
        System.exit(0);
    }
}
