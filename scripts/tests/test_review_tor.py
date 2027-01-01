# SPDX-License-Identifier: GPL-2.0-or-later
"""离线执行宿主的 Tor 快照、端口发布和恢复方法，通话入口另核对调用顺序。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


def method(source, signature, indent="    "):
    begin = source.index(signature)
    return source[begin:source.index("\n" + indent + "}", begin) + len(indent) + 2]


class TorReviewTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        j = "TMessagesProj/src/main/java/"
        tor, settings, cls.voip = tools["patched_sources"](
            j + "it/belloworld/mercurygram/tor/MgTorClient.java",
            j + "org/telegram/utils/proxy/ProxySettings.java",
            j + "org/telegram/messenger/voip/VoIPService.java")
        # 只移除依赖安卓 Uri 的链接解析。类型解析、构造和相等判断均用宿主实现。
        settings = (settings[settings.index("public final class ProxySettings"):
                             settings.index("    public static ProxySettings fromUri")]
                    + settings[settings.index("    public static final class Builder"):])
        methods = (method(tor, "private static void commitBlockingStubToDisk(")
                   + tor[tor.index("public static void snapshotCurrentProxy("):
                         tor.index("    /**\n     * F-Droid build running")]
                   + method(tor, "private static void persistProxyPortToDisk(")
                   + method(tor, "private void restoreOnDisable("))
        if "public static int readyCallPort(" in tor:
            methods += method(tor, "public static int readyCallPort(")
            methods += method(cls.voip, "private boolean blockUnreadyTorCall(", "\t").replace(
                "it.belloworld.mercurygram.tor.MgTorClient.", "")
        cls.jdk = tools["jdk_bin"]()
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.work = Path(tmp.name)
        (cls.work / "Probe.java").write_text(
            PROBE.replace("@SETTINGS@", "static " + settings.replace("@NonNull", ""))
            .replace("@METHODS@", methods.replace("@Nullable", "").replace("org.fluxgram.ui.UiText.", "")), encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "-encoding", "UTF-8", "Probe.java"],
                       cwd=cls.work, check=True, timeout=30)

    def probe(self, scenario):
        subprocess.run([self.jdk / "java", "-ea", "Probe", scenario],
                       cwd=self.work, check=True, timeout=10)

    def test_call_stop_does_not_reload_raw_stats(self):
        # 运行宿主停止回调和文件读取方法，统计文件只含合成标记。
        methods = "\n".join(method(self.voip, signature, "\t") for signature in (
            "public static String convertStreamToString(", "public static String getStringFromFile(",
            "private void onTgVoipStop("))
        (self.work / "StopProbe.java").write_text(STOP_PROBE.replace("@STOP@", methods), encoding="utf-8")
        subprocess.run([self.jdk / "java", "-ea", "StopProbe.java"],
                       cwd=self.work, check=True, timeout=20)

    def test_local_proxy_and_duplicate_stop(self):
        self.probe("local")

    def test_mtproto_becomes_socks_then_restores(self):
        self.probe("mt")

    def test_web_proxy_with_and_without_saved_type(self):
        self.probe("web")
        self.probe("legacy")

    def test_missing_proxy_does_not_fall_back_to_direct(self):
        self.probe("missing")

    def test_ready_requires_live_owned_port(self):
        self.probe("ready")

    def test_private_and_group_call_guards(self):
        for signature, action in (
                ("public int onStartCommand(", "tm.placeCall("),
                ("private void startOutgoingCall(", "TL_phone.requestCall reqCall"),
                ("public void acceptIncomingCall(", "TL_phone.acceptCall req1"),
                ("private void startGroupCall(", "new TL_phone.createGroupCall"),
                ("private void startConferenceGroupCall(", "new ConferenceCall("),
                ("private void createGroupInstance(", "NativeInstance.makeGroup(")):
            with self.subTest(entry=signature):
                body = method(self.voip, signature, "\t")
                self.assertTrue(0 <= body.find("blockUnreadyTorCall(") < body.index(action))
        body = method(self.voip, "private void initiateActualEncryptedCall(", "\t")
        self.assertTrue(0 <= body.find("readyCallPort()") < body.index("Instance.makeInstance("))
        self.assertIn('new Instance.Proxy("127.0.0.1", torPort, "", "")', body)
        self.assertIn("accountProxy == null && privateCall.p2p_allowed", body)
        self.assertIn("endpoints, accountProxy,", body)
        self.assertIn("Tor 尚未就绪", self.voip)
        self.assertIn("Tor is not ready", self.voip)


PROBE = r"""
import java.util.*;
import java.util.regex.Pattern;
import java.net.*;
import java.io.UnsupportedEncodingException;

class Probe {
    static class TextUtils { static boolean isEmpty(String s) { return s == null || s.isEmpty(); } }
    static class Base64 {
        static int URL_SAFE, NO_WRAP, NO_PADDING;
        static byte[] decode(String s, int flags) { return java.util.Base64.getUrlDecoder().decode(s); }
        static String encodeToString(byte[] b, int flags) {
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        }
    }
    @SETTINGS@
    static class SharedPreferences {
        final Map<String, Object> values = new HashMap<>();
        boolean contains(String k) { return values.containsKey(k); }
        String getString(String k, String d) { return (String) values.getOrDefault(k, d); }
        int getInt(String k, int d) { return (int) values.getOrDefault(k, d); }
        boolean getBoolean(String k, boolean d) { return (boolean) values.getOrDefault(k, d); }
        Editor edit() { return new Editor(); }
        class Editor {
            Map<String, Object> changes = new HashMap<>();
            Editor putString(String k, String v) { changes.put(k, v); return this; }
            Editor putInt(String k, int v) { changes.put(k, v); return this; }
            Editor putBoolean(String k, boolean v) { changes.put(k, v); return this; }
            Editor remove(String k) { changes.put(k, null); return this; }
            boolean commit() {
                changes.forEach((k,v) -> { if (v == null) values.remove(k); else values.put(k,v); });
                return true;
            }
            void apply() { commit(); }
        }
    }
    static SharedPreferences prefs = new SharedPreferences();
    static class MessagesController { static SharedPreferences getGlobalMainSettings() { return prefs; } }
    static class SharedConfig {
        static boolean mg_useTor;
        static class ProxyInfo {
            final ProxySettings settings;
            boolean mgInternal;
            ProxyInfo(ProxySettings p) { settings = p; }
        }
        static ProxyInfo currentProxy;
        static List<ProxyInfo> proxyList = new ArrayList<>();
        static void loadProxyList() {}
        static void clearMgInternalTorProxy() {
            proxyList.removeIf(p -> p.mgInternal);
            if (currentProxy != null && currentProxy.mgInternal) currentProxy = null;
        }
    }
    static class ConnectionsManager {
        static ProxySettings last;
        static void setProxySettings(boolean enabled, ProxySettings p) { last = enabled ? p : null; }
    }
    static class AndroidUtilities { static void runOnUIThread(Runnable r) { r.run(); } }
    static class Context {
        static int MODE_PRIVATE;
        SharedPreferences user = new SharedPreferences();
        SharedPreferences getSharedPreferences(String name, int mode) {
            return "mainconfig".equals(name) ? prefs : user;
        }
    }
    static Context appContext = new Context();
    static class ApplicationLoader { static Context applicationContext = appContext; }
    static class Toast {
        static int LENGTH_LONG, count;
        static Toast makeText(Object c, String s, int t) { return new Toast(); }
        void show() { count++; }
    }
    static class FileLog { static void e(Throwable t) { throw new AssertionError(t); } }
    static String pick(String zh, String en) { return zh; }
    static void notifyProxySettingsChanged() {}
    static void teardownPluginService() {}
    static int torOwnedPort = -1;
    static final int BLOCKING_STUB_PORT = 1;
    static final Probe INSTANCE = new Probe();
    enum State { BOOTSTRAPPING, READY, ERROR }
    State state = State.BOOTSTRAPPING;
    int socksPort = -1;
    boolean bound = true;
    int aborted;
    void abortUnreadyTorCall() { aborted++; }
    @METHODS@
    public static void main(String[] args) throws Exception {
        String scenario = args[0];
        if (scenario.equals("ready")) {
            SharedConfig.mg_useTor = true;
            var port = Probe.class.getMethod("readyCallPort");
            var block = Probe.class.getDeclaredMethod("blockUnreadyTorCall");
            torOwnedPort = INSTANCE.socksPort = 42001;
            assert (int) port.invoke(null) == 0;
            assert (boolean) block.invoke(INSTANCE) && INSTANCE.aborted == 1;
            INSTANCE.state = State.READY;
            assert !(boolean) block.invoke(INSTANCE);
            assert (int) port.invoke(null) == 42001;
            INSTANCE.bound = false;
            assert (int) port.invoke(null) == 0 : "插件已断开却沿用旧端口";
            assert (boolean) block.invoke(INSTANCE) && INSTANCE.aborted == 2;
            INSTANCE.bound = true;
            torOwnedPort = 42002;
            assert (int) port.invoke(null) == 0;
            torOwnedPort = INSTANCE.socksPort = 1;
            assert (int) port.invoke(null) == 0;
            SharedConfig.mg_useTor = false;
            assert !(boolean) block.invoke(INSTANCE) && INSTANCE.aborted == 2;
            return;
        }
        boolean local = scenario.equals("local");
        boolean web = scenario.equals("web") || scenario.equals("legacy");
        ProxySettings original = ProxySettings.builder().setAddress(local ? "127.0.0.1" : "proxy.invalid")
                .setType(local ? ProxySettings.Type.SOCKS5 : web ? ProxySettings.Type.WEB : ProxySettings.Type.MTPROTO)
                .setPort(19050).setUser("test").setPassword("synthetic").setSecret("0".repeat(32)).build();
        SharedConfig.ProxyInfo selected = new SharedConfig.ProxyInfo(original);
        SharedConfig.currentProxy = selected;
        SharedConfig.proxyList.add(selected);
        var editor = prefs.edit().putBoolean("proxy_enabled", true).putString("proxy_list", "fixture");
        original.toSharedPreferences(editor);
        editor.commit();
        snapshotCurrentProxy();
        assert prefs.getBoolean("mg_tor_savedProxy_present", false) : "遗漏用户代理";
        if (scenario.equals("legacy")) prefs.edit().remove("mg_tor_savedProxy_type").commit();
        SharedConfig.mg_useTor = true;
        commitBlockingStubToDisk();
        if (!scenario.equals("missing"))
            assert ProxySettings.fromSharedPreferences(prefs).equals(localSocks(1)) : "等待期间类型错误";
        persistProxyPortToDisk(42001);
        if (!scenario.equals("missing"))
            assert ProxySettings.fromSharedPreferences(prefs).equals(localSocks(42001)) : "就绪类型错误";
        snapshotCurrentProxy();
        SharedConfig.mg_useTor = false;
        if (scenario.equals("missing")) {
            SharedConfig.proxyList.clear();
            INSTANCE.restoreOnDisable();
            assert localSocks(1).equals(ConnectionsManager.last) && Toast.count > 0 : "未阻止直连或未提示";
            return;
        }
        INSTANCE.restoreOnDisable();
        assert original.equals(ConnectionsManager.last) && SharedConfig.currentProxy == selected : "原选择恢复失败";
        INSTANCE.restoreOnDisable();
        assert original.equals(ConnectionsManager.last) && ProxySettings.fromSharedPreferences(prefs).equals(original)
                && prefs.getBoolean("proxy_enabled", false) : "重复回调清除了选择";
        assert SharedConfig.proxyList.equals(Collections.singletonList(selected)) && selected.settings.equals(original);
        assert prefs.getString("proxy_list", "").equals("fixture");
        assert !prefs.getBoolean("mg_tor_savedProxy_present", false);
    }
}
"""


STOP_PROBE = r"""
import java.io.*;
import java.nio.file.*;
class StopProbe {
    static class TextUtils { static boolean isEmpty(String s) { return s == null || s.isEmpty(); } }
    static class Instance { static class FinalState { String debugLog = ""; } }
    static class VoIPHelper {
        static int requests;
        static String getLogFilePath(String id, boolean stats) { requests++; return "stats.txt"; }
    }
    static class MessagesController {
        static final MessagesController controller = new MessagesController();
        static MessagesController getInstance(int account) { return controller; }
        VoIPDebugToSend voipDebug;
    }
    static class VoIPDebugToSend {
        Instance.FinalState state;
        boolean finished;
        VoIPDebugToSend(int account) {}
        void push(long id, long hash, Instance.FinalState s, String path) { state = s; }
        void done(long id, boolean send) { finished = send; }
    }
    Object user = new Object();
    static class Call { long id = 3, access_hash = 4; }
    Call privateCall = new Call();
    int currentAccount = 7;
    String lastLogFilePath = "call.txt";
    boolean needSendDebugLog = true;
    @STOP@
    public static void main(String[] args) throws Exception {
        Files.writeString(Path.of("stats.txt"), "synthetic-model");
        StopProbe service = new StopProbe();
        Instance.FinalState state = new Instance.FinalState();
        service.onTgVoipStop(state);
        VoIPDebugToSend sink = MessagesController.controller.voipDebug;
        assert sink.state == state && sink.finished && !service.needSendDebugLog && service.lastLogFilePath == null;
        assert !state.debugLog.contains("synthetic-model") : "停止回调把磁盘统计原文填回空诊断";
        assert VoIPHelper.requests == 0 && state.debugLog.isEmpty() : "停止回调仍尝试读取本机日志";
    }
}
"""
