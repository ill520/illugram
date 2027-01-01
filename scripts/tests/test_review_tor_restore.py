# SPDX-License-Identifier: GPL-2.0-or-later
"""运行宿主开关、恢复、停止、超时与插件回调。队列、偏好和代理数据均为离线替身。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest

HERE = Path(__file__).resolve().parent
FIXTURE = runpy.run_path(str(HERE / "test_review_tor.py"))
method = FIXTURE["method"]


class TorRestoreTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(HERE / "mercury_sources.py"))
        j = "TMessagesProj/src/main/java/"
        tor, settings, shared = tools["patched_sources"](
            j + "it/belloworld/mercurygram/tor/MgTorClient.java",
            j + "org/telegram/utils/proxy/ProxySettings.java",
            j + "org/telegram/messenger/SharedConfig.java")
        settings = (settings[settings.index("public final class ProxySettings"):
                             settings.index("    public static ProxySettings fromUri")]
                    + settings[settings.index("    public static final class Builder"):])
        toggle = method(shared, "public static void toggleMgUseTor(").replace(
            "it.belloworld.mercurygram.tor.MgTorClient", "Probe")
        # 只保留冷启动的 Tor 已关闭分支。插件启动、签名验证与测试无关。
        cold = tor[tor.index("public static void preInit()"):tor.index("        if (isFdroidPreS())")] + "}"
        methods = cold + tor[tor.index("public static void snapshotCurrentProxy("):
                             tor.index("    /**\n     * F-Droid build running")]
        for sig in ("private static void commitBlockingStubToDisk(", "private static void persistProxyPortToDisk(",
                    "private static void repairProxyState(", "public static void migrateLegacyOrbotEntry(",
                    "private void restoreOnDisable(", "public void stop(", "private void armDroppedStopWatchdog(",
                    "private void publishLiveProxy(", "public void applyTransportChange("):
            methods += method(tor, sig)
        callbacks = tor[tor.index("    // Callbacks land on a Binder pool thread"):
                        tor.index("    // tor exited on its own")]
        bind = "remoteCallback = new RouteCallback();" if "class RouteCallback" in callbacks else ""
        reset = "routeVersion = 0;" if "volatile int routeVersion" in tor else ""
        source = (FIXTURE["PROBE"].split("    @METHODS@")[0]
                  .replace("@SETTINGS@", "static " + settings.replace("@NonNull", ""))
                  .replace("static boolean mg_useTor;", "static boolean mg_useTor;\n" + toggle + PUBLISH)
                  .replace("return prefs; } }", "mainAccesses++; return prefs; } }")
                  .replace("static void runOnUIThread(Runnable r) { r.run(); }", "static void runOnUIThread(Runnable r) { ui.add(r); }")
                  .replace("BOOTSTRAPPING, READY, ERROR", "BOOTSTRAPPING, READY, ERROR, BOUND_IDLE")
                  + methods.replace("@Nullable", "").replace("org.fluxgram.ui.UiText.", "")
                  + callbacks.replace("MgTorClient.class", "Probe.class")
                  + PROBE.replace("@BIND@", bind).replace("@RESET@", reset))
        cls.jdk = tools["jdk_bin"]()
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.work = Path(tmp.name)
        (cls.work / "Probe.java").write_text(source)
        subprocess.run([cls.jdk / "javac", "-J-Xmx96m", "-encoding", "UTF-8", "Probe.java"],
                       cwd=cls.work, check=True, timeout=30)

    def probe(self, case):
        result = subprocess.run([self.jdk / "java", "-ea", "-Xmx48m", "Probe", case],
                                cwd=self.work, capture_output=True, text=True, timeout=10)
        self.assertEqual(0, result.returncode, result.stderr)

    def test_transport_timeout_after_reenable(self):
        self.probe("transportReopen")

    def test_only_latest_transport_stop_can_restart(self):
        self.probe("transportTwice")
        self.probe("transportCallback")

    def test_late_stop_after_select_or_disable(self):
        self.probe("select")
        self.probe("disable")

    def test_stop_timeout_after_new_selection(self):
        self.probe("timeout")

    def test_restart_during_stop(self):
        self.probe("restart")
        self.probe("restartDisabled")

    def test_same_endpoint_user_choice_survives_restart_and_reenable(self):
        self.probe("same")

    def test_two_cycles_reject_stale_callback_and_port(self):
        self.probe("lateStop")
        self.probe("latePort")
        self.probe("lateReady")
        self.probe("lateRepair")

    def test_legacy_same_endpoint_and_no_early_network(self):
        self.probe("legacy")
        self.probe("legacyUser")


PUBLISH = """
        static void publishMgInternalTorProxy(int port) {
            clearMgInternalTorProxy();
            currentProxy=new ProxyInfo(localSocks(port));
            currentProxy.mgInternal=true;
            proxyList.add(0,currentProxy);
        }
"""

PROBE = """
    static int mainAccesses;
    static class R { static class string { static int MercurygramTorActiveProxyLocked; } }
    static void showLongToast(int id) {}
    static class RemoteException extends Exception {}
    interface IMgTorCallback {
        abstract class Stub {
            abstract void onStopped(int code,String reason);
            abstract void onReady(int port);
            abstract void onError(String reason);
            abstract void onBootstrapProgress(int percent,String status);
            abstract void onRecycling(boolean restart);
        }
    }
    static class IMgTorService { void stop() throws RemoteException {} }
    IMgTorService service=new IMgTorService();
    static List<Runnable> ui=new ArrayList<>(),timeouts=new ArrayList<>();
    static class Handler {
        void post(Runnable r) { r.run(); }
        void postDelayed(Runnable r,long ms) { timeouts.add(r); }
    }
    static Handler workerHandler=new Handler();
    static void ensureWorker() {}
    static void flush() { while (!ui.isEmpty()) ui.remove(0).run(); }
    long onStoppedDeliveryCount, STOP_WATCHDOG_MS, stopWatchdogSequence;
    boolean pendingStart,restartForTransportRequested,recycleExpected,recycleRestart;
    int bootstrapPercent,consecutiveAbortiveBinds,unexpectedExitCount,lastPushedAccount;
    void updateState(State s) { state=s; }
    void dispatchProgress(int p,String s) {}
    void dispatchReady(int p) { socksPort=p; }
    void dispatchError(String s) {}
    void handleUnexpectedExit() {}
    int starts;
    void userInitiatedStart() { starts++; }
    void pushTransportConfig(IMgTorService svc) {}
    static final SharedConfig.ProxyInfo original=new SharedConfig.ProxyInfo(localSocks(19050));
    static final SharedConfig.ProxyInfo other=new SharedConfig.ProxyInfo(localSocks(42001));
    static void select(SharedConfig.ProxyInfo info,boolean enabled) {
        var edit=prefs.edit().putBoolean("proxy_enabled",enabled);
        if (info!=null) info.settings.toSharedPreferences(edit);
        edit.commit();
        if (info!=null) SharedConfig.currentProxy=info;
        ConnectionsManager.setProxySettings(enabled,info==null ? null : info.settings);
    }
    void enable(int port) {
        snapshotCurrentProxy(); SharedConfig.toggleMgUseTor();
        @BIND@
        remoteCallback.onReady(port); flush();
        assert localSocks(port).equals(ConnectionsManager.last);
    }
    static void restart() {
        torOwnedPort=-1; @RESET@
        SharedConfig.clearMgInternalTorProxy(); SharedConfig.currentProxy=null;
        ConnectionsManager.last=null;
        mainAccesses=0;
        appContext=null;
        migrateLegacyOrbotEntry(); preInit(); flush();
        appContext=ApplicationLoader.applicationContext;
        assert ConnectionsManager.last==null && mainAccesses==0 : "冷启动提前访问网络控制器";
    }
    void run(String scenario) {
        SharedConfig.proxyList.add(original); SharedConfig.proxyList.add(other);
        prefs.edit().putString("proxy_list","synthetic-pool").commit();
        boolean enabled=!scenario.equals("restartDisabled");
        select(original,enabled); enable(42001);
        var old=remoteCallback;
        if (scenario.startsWith("transport")) {
            applyTransportChange();
            if (scenario.equals("transportReopen")) {
                SharedConfig.toggleMgUseTor(); stop();
                enable(42002);
            }
            applyTransportChange();
            int latest=timeouts.size()-1;
            for (int i=0; i<latest; i++) timeouts.get(i).run();
            assert starts==0 && restartForTransportRequested : "旧停止超时提前重启了新线路";
            if (scenario.equals("transportCallback")) remoteCallback.onStopped(0,"");
            timeouts.get(latest).run();
            timeouts.get(latest).run();
            assert starts==1 && !restartForTransportRequested : "本轮传输未正确重启一次";
            assert "synthetic-pool".equals(prefs.getString("proxy_list",""));
            return;
        }
        if (scenario.equals("latePort")) old.onReady(42001);
        if (scenario.equals("lateRepair")) repairProxyState(42001);
        if (scenario.startsWith("legacy")) {
            SharedConfig.mg_useTor=false;
            prefs.edit().remove("mg_tor_ownedVersion").remove("mg_tor_ownedPort").remove("mg_tor_routeVersion").commit();
            boolean selected=scenario.equals("legacyUser");
            if (selected) select(other,true);
            restart();
            assert (selected ? other : original).settings.equals(ProxySettings.fromSharedPreferences(prefs));
        } else if (scenario.startsWith("restart") || scenario.equals("same")) {
            // 模拟仅开关已落盘，进程先于恢复操作退出。
            SharedConfig.mg_useTor=false;
            if (scenario.equals("same")) select(other,true);
            restart();
            if (scenario.equals("same")) {
                assert prefs.getBoolean("proxy_enabled",false);
                assert other.settings.equals(ProxySettings.fromSharedPreferences(prefs));
                SharedConfig.currentProxy=other;
                enable(42002); SharedConfig.toggleMgUseTor(); restoreOnDisable();
                assert other.settings.equals(ConnectionsManager.last) : "第二轮仍恢复了上上次选择";
            } else {
                assert prefs.getBoolean("proxy_enabled",!enabled)==enabled;
                assert original.settings.equals(ProxySettings.fromSharedPreferences(prefs)) : "冷启动沿用了过期的临时端口";
                if (enabled) assert SharedConfig.currentProxy==original;
            }
        } else {
            SharedConfig.toggleMgUseTor(); stop();
            if (scenario.startsWith("late")) {
                select(other,true);
                var queued=new ArrayList<>(ui); ui.clear();
                enable(42002);
                if (scenario.equals("lateStop")) old.onStopped(0,"");
                if (scenario.equals("lateReady")) old.onReady(41000);
                queued.forEach(Runnable::run); flush();
                assert localSocks(42002).equals(ConnectionsManager.last) : "前一轮回调改写了新端口";
                assert localSocks(42002).equals(ProxySettings.fromSharedPreferences(prefs));
                SharedConfig.toggleMgUseTor(); stop();
                timeouts.get(0).run(); remoteCallback.onStopped(0,""); flush();
                assert other.settings.equals(ConnectionsManager.last) : "两次开关后选择错误";
            } else {
                boolean off=scenario.equals("disable");
                select(off ? null : other,!off);
                if (scenario.equals("timeout")) timeouts.get(0).run();
                old.onStopped(0,""); timeouts.get(0).run(); flush();
                assert prefs.getBoolean("proxy_enabled",off)!=off : "用户开关被旧快照覆盖";
                if (off) assert ConnectionsManager.last==null;
                else assert SharedConfig.currentProxy==other && other.settings.equals(ConnectionsManager.last)
                        && other.settings.equals(ProxySettings.fromSharedPreferences(prefs)) : "用户改选被覆盖";
            }
        }
        assert !prefs.getBoolean("mg_tor_savedProxy_present",false);
        assert "synthetic-pool".equals(prefs.getString("proxy_list",""));
        assert SharedConfig.proxyList.equals(Arrays.asList(original,other));
    }
    public static void main(String[] args) { INSTANCE.run(args[0]); }
}
"""
