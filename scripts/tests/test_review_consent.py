# SPDX-License-Identifier: GPL-2.0-or-later
"""离线执行通话确认类。用替身分开模拟按钮点击、退场动画和窗口关闭回调。"""
import os
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest


def write_preferences(root, path):
    source = (root / path).read_text()
    source = re.sub(r"^(?:package .*|import (?!java\.).*)$", "", source, flags=re.M)
    (root / "CallRoutePreferences.java").write_text(source)


class CallRouteConsentTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        stack = tools["LAYERS"]
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = root = Path(tmp.name).resolve()
        name = "TMessagesProj/src/main/java/org/telegram/messenger/voip/CallRouteConsent.java"
        preferences = name.replace("Consent", "Preferences")
        patches = [stack["LAYERS"] / (p + ".patch") for p in stack["BASE"] + stack["CORE"]]
        env = dict(os.environ, GIT_CEILING_DIRECTORIES=str(root.parent))
        for key in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE"):
            env.pop(key, None)
        subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + name,
                        "--include=" + preferences, *patches],
                       cwd=root, env=env, check=True)
        cls.source = (root / name).read_text() if (root / name).exists() else ""
        if not cls.source:
            return
        cls.jdk = tools["jdk_bin"]()
        source = re.sub(r"^(?:package .*|import (?!java\.).*)$", "", cls.source, flags=re.M)
        (root / "CallRouteConsent.java").write_text(source)
        write_preferences(root, preferences)
        (root / "Probe.java").write_text(PROBE)
        subprocess.run([cls.jdk / "javac", "-J-Xmx96m", "-proc:none", "-encoding", "UTF-8",
                        "CallRouteConsent.java", "CallRoutePreferences.java", "Probe.java"],
                       cwd=root, check=True, timeout=30)

    def probe(self, mode):
        self.assertTrue(self.source, "旧版缺少通话线路确认，代理旁路可直接建连")
        result = subprocess.run([self.jdk / "java", "-Xmx48m", "-ea", "Probe", mode],
                                cwd=self.root, text=True, capture_output=True, timeout=10)
        self.assertEqual(0, result.returncode, result.stderr)

    def test_protected_routes_and_direct_override(self):
        self.probe("routes")

    def test_airport_requires_explicit_consent_for_the_same_live_session(self):
        self.probe("airport")

    def test_airport_notification_keeps_the_original_session_until_foreground(self):
        self.probe("airportNotification")

    def test_retry_only_after_dismiss_once_per_call(self):
        self.probe("dismiss")

    def test_remember_only_on_explicit_continue_and_same_account(self):
        self.probe("remember")

    def test_cancel_invitation_preserves_only_original_private_call(self):
        self.probe("privateInvite")

    def test_device_switch_resets_all_exceptions(self):
        self.probe("device")

    def test_storage_failure_and_delayed_writes(self):
        self.probe("storage")

    def test_remembered_choice_counts_only_after_commit(self):
        self.probe("rememberSaved")

    def test_failed_commit_only_allows_current_call(self):
        self.probe("rememberFailed")

    def test_account_replaced_during_commit_cannot_grant_consent(self):
        self.probe("rememberReplaced")

    def test_unchecked_confirmation_only_allows_current_call(self):
        self.probe("onceOnly")

    def test_late_save_cannot_reopen_closed_call(self):
        self.probe("rememberClosed")

    def test_account_invalidation_before_first_call(self):
        self.probe("invalidation")

    def test_device_double_tap_and_late_preload(self):
        self.probe("doubleTap")

    def test_restore_and_stale_switch_cannot_disable_confirmation(self):
        self.probe("restore")

    def test_remember_does_not_follow_route_or_session(self):
        self.probe("routeMemory")

    def test_dismiss_destroy_lock_and_failed_save_never_silence(self):
        self.probe("aborted")

    def test_cancel_back_and_destroy_never_retry(self):
        self.probe("cancel")

    def test_route_and_account_changes(self):
        self.probe("change")

    def test_no_activity_lock_and_failed_show(self):
        self.probe("background")

    def test_notification_wait_rechecks_route_and_destroy(self):
        self.probe("notification")

    def test_bilingual_warning_and_no_storage(self):
        self.probe("language")
        self.assertNotRegex(self.source, r"\.edit\(|FileLog\.|System\.out|\.getPassword\(|\.getSecret\(")


PROBE = """
class LaunchActivity {
    static LaunchActivity instance = new LaunchActivity();
    static boolean isResumed=true;
    boolean isFinishing() { return false; }
    boolean isDestroyed() { return false; }
}
class ApplicationLoader {
    static ApplicationLoader applicationContext = new ApplicationLoader();
    static boolean mainInterfacePaused;
    static SharedPreferences prefs=new SharedPreferences();
    SharedPreferences getSharedPreferences(String name,int mode) {
        if (name.equals("mainconfig")) return new SharedPreferences();
        assert name.equals("illgram_call_warning") && mode==0;
        return prefs;
    }
}
class Base64 {
    static int NO_WRAP=2;
    static String encodeToString(byte[] bytes,int flags) { return java.util.Base64.getEncoder().encodeToString(bytes); }
}
class UiText {
    static String pick(String zh,String en) { return LocaleController.lang.startsWith("zh") ? zh : en; }
}
class Utilities {
    static final Utilities globalQueue=new Utilities();
    static boolean worker,paused;
    static java.util.Queue<Runnable> queue=new java.util.ArrayDeque<>();
    void postRunnable(Runnable task) { queue.add(task); if (!paused && !worker) flush(); }
    static void flush() {
        while (!queue.isEmpty()) {
            worker=true;
            try { queue.remove().run(); } finally { worker=false; }
        }
    }
}
class SharedPreferences {
    java.util.Map<String,String> values=new java.util.HashMap<>();
    boolean fail,enforce;
    Runnable beforeCommitReturns;
    String getString(String key,String fallback) { return values.getOrDefault(key,fallback); }
    java.util.Map<String,?> getAll() {
        assert Utilities.worker : "主线程预读记忆";
        return new java.util.HashMap<>(values);
    }
    boolean contains(String key) { return values.containsKey(key); }
    Editor edit() { return new Editor(); }
    class Editor {
        String key,value;
        boolean clear;
        Editor clear() { clear=true; return this; }
        Editor putString(String k,String v) { key=k; value=v; return this; }
        Editor remove(String k) { return putString(k,null); }
        void apply() {
            assert !enforce || Utilities.worker : "主线程写入通话偏好";
            if (clear) values.clear();
            if (value==null) values.remove(key); else values.put(key,value);
        }
        boolean commit() {
            apply();
            if (beforeCommitReturns!=null) beforeCommitReturns.run();
            return !fail;
        }
    }
}
class AndroidUtilities {
    static void runOnUIThread(Runnable task) {
        boolean worker=Utilities.worker; Utilities.worker=false;
        try { task.run(); } finally { Utilities.worker=worker; }
    }
    static boolean needShowPasscode(boolean b) { return false; }
    static boolean isSafeToShow(Object activity) { return true; }
    static Runnable task;
    static long delay;
    static void runOnUIThread(Runnable next,long ms) {
        assert task==null && ms>0 : "重复等待";
        task=next; delay=ms;
    }
    static void cancelRunOnUIThread(Runnable old) { if (task==old) task=null; }
    static void tick() {
        var next=task; task=null;
        SystemClock.now+=delay; next.run();
    }
    static void timeout() {
        long start=SystemClock.now;
        while (task!=null) { tick(); assert SystemClock.now-start<=3000; }
    }
}
class SystemClock { static long now; static long elapsedRealtime() { return now; } }
class LocaleController {
    static String lang="zh";
    static String connectionLanguage() { return lang; }
}
class SharedConfig { static boolean mg_useTor,appLocked,isWaitingForPasscodeEnter; }
class MgTorClient { static int port=9080; static int readyCallPort() { return port; } }
class UserConfig {
    static long id=32;
    static UserConfig getInstance(int slot) { return new UserConfig(); }
    long getClientUserId() { return id; }
}
class ProxySettings {
    static String key="socks";
    boolean isValid() { return true; }
    static ProxySettings fromSharedPreferences(Object prefs) { return new ProxySettings(); }
}
class AirportRoutes {
    enum CallState { OTHER, WAIT, CONFIRM }
    static long generation = -1;
    static final java.util.Set<Integer> missing = new java.util.HashSet<>();
    static boolean waitingForMatch(int slot) { return missing.contains(slot); }
    static CallState callState(int slot) {
        return generation < 0 ? CallState.OTHER : generation == 0 ? CallState.WAIT : CallState.CONFIRM;
    }
    static long callGeneration(int slot) { return Math.max(0, generation); }
}
class AccountRoute {
    static java.util.function.IntConsumer changed;
    static void addRouteInvalidationListener(java.util.function.IntConsumer listener) { changed=listener; }
    static long version=1;
    static long routeVersion(int slot) { return version; }
    static final java.util.Set<Integer> held = new java.util.HashSet<>();
    static boolean poolHeld(int slot) { return held.contains(slot); }
    static final String FOLLOW="follow", DIRECT="direct";
    static String route=FOLLOW;
    static boolean enabled,missing;
    static String choice(int slot) { return route; }
    static boolean globalEnabled() { return enabled; }
    static String id(ProxySettings p) { return ProxySettings.key; }
    static ProxySettings lookup(String key) { return missing ? null : new ProxySettings(); }
}
class Toast {
    static int LENGTH_LONG,count;
    static Toast makeText(Object ctx,String text,int duration) { assert !text.isEmpty(); return new Toast(); }
    void show() { count++; }
}
class CheckBoxCell {
    boolean checked;
    String label;
    java.util.function.Consumer<CheckBoxCell> click;
    CheckBoxCell(LaunchActivity activity,int type) {}
    void setMultiline(boolean value) {}
    void setText(String label,String value,boolean checked,boolean divider) {
        this.label=label; this.checked=checked;
    }
    void setChecked(boolean value,boolean animated) { checked=value; }
    boolean isChecked() { return checked; }
    void setOnClickListener(java.util.function.Consumer<CheckBoxCell> listener) { click=listener; }
    void performClick() { click.accept(this); }
}
class AlertDialog {
    interface Click { void onClick(AlertDialog d,int which); }
    interface Dismiss { void onDismiss(AlertDialog d); }
    static AlertDialog last;
    static int count,fail;
    String title,message,positive,negative;
    CheckBoxCell box;
    Click accept,decline;
    Dismiss listener;
    boolean exiting,shown;
    static class Builder {
        AlertDialog d=new AlertDialog();
        Builder(LaunchActivity a) { assert a!=null; }
        Builder setTitle(String text) { d.title=text; return this; }
        Builder setView(CheckBoxCell cell) { d.box=cell; return this; }
        Builder setMessage(String text) { d.message=text; return this; }
        Builder setPositiveButton(String text,Click c) { d.positive=text; d.decline=c; return this; }
        Builder setNegativeButton(String text,Click c) { d.negative=text; d.accept=c; return this; }
        Builder setOnDismissListener(Dismiss l) { d.listener=l; return this; }
        AlertDialog create() { return d; }
    }
    void show() {
        if (fail==1) return;
        if (fail==2) throw new IllegalStateException();
        assert last==null || !last.shown : "旧窗口尚未关闭";
        last=this; count++; shown=true;
    }
    boolean isShowing() { return shown && !exiting; }
    boolean isDismissed() { return exiting; }
    void dismiss() { exiting=true; }
    void choose(boolean yes) {
        Click cb=yes ? accept : decline;
        if (cb!=null) cb.onClick(this,0);
        dismiss();
    }
    void finish() { assert exiting; shown=false; listener.onDismiss(this); }
}
class Probe {
    static CallRouteConsent gate=new CallRouteConsent();
    static int retries,cancels;
    static boolean allow(int account,boolean group) {
        return gate.allow(account,group,()->{ assert !AlertDialog.last.shown; retries++; },()->cancels++);
    }
    static void open() { assert !allow(2,false); assert AlertDialog.last.isShowing(); }
    static void yes() { AlertDialog.last.choose(true); AlertDialog.last.finish(); }
    static Object setting(String name,Class<?>[] types,Object... args) {
        try { return CallRoutePreferences.class.getMethod(name,types).invoke(null,args); }
        catch (NoSuchMethodException missing) { throw new AssertionError("缺少通话偏好入口 " + name); }
        catch (ReflectiveOperationException failed) { throw new AssertionError(failed); }
    }
    static boolean master() { return (Boolean) setting("masterEnabled",new Class<?>[0]); }
    static void master(boolean value) {
        int[] done={0};
        setting("setMasterEnabled",new Class<?>[]{boolean.class,Runnable.class},value,
                (Runnable) ()->{ assert !Utilities.worker; done[0]++; });
        assert done[0]==1;
    }
    static void routes(boolean expected) {
        assert CallRouteConsent.protectedRoute(2)==expected;
        for (boolean group : new boolean[]{true,false}) {
            assert CallRouteConsent.requiresConsent(2,group)==expected;
            assert allow(2,group)!=expected;
            if (expected) { AlertDialog.last.dismiss(); AlertDialog.last.finish(); }
        }
    }
    public static void main(String[] args) {
        AccountRoute.enabled=true;
        switch (args[0]) {
            case "doubleTap" -> {
                Utilities.paused=true;
                ApplicationLoader.prefs.values.put("disabled","1");
                assert master();
                int[] callbacks={0};
                Runnable done=()->{ assert !Utilities.worker; callbacks[0]++; };
                for (int i=0;i<2;i++) {
                    setting("setMasterEnabled",new Class<?>[]{boolean.class,Runnable.class},!master(),done);
                    if (i==0) assert CallRoutePreferences.capture(2).ask() : "尚未落盘不能直接放行";
                }
                assert master() : "连点两次应恢复询问";
                while (!Utilities.queue.isEmpty()) {
                    Utilities.worker=true;
                    try { Utilities.queue.remove().run(); } finally { Utilities.worker=false; }
                    assert CallRoutePreferences.capture(2).ask() : "旧预读或落后写入把询问关闭";
                }
                assert master() && callbacks[0]==2 && ApplicationLoader.prefs.values.isEmpty();
                open();
            }
            case "device" -> {
                assert master();
                open(); AlertDialog.last.box.performClick(); yes();
                assert !CallRoutePreferences.capture(2).ask();
                CallRoutePreferences.capture(3).setAsk(false);
                master(false);
                assert !master();
                gate=new CallRouteConsent();
                assert allow(2,true) && allow(3,false) && allow(4,true);
                AirportRoutes.generation=0;
                assert !allow(4,true) && cancels==1;
                AirportRoutes.generation=-1;
                master(true);
                assert master() && CallRoutePreferences.capture(2).ask() && CallRoutePreferences.capture(3).ask();
                open();
            }
            case "onceOnly" -> {
                open(); yes();
                assert retries==1 && allow(2,false);
                assert ApplicationLoader.prefs.values.isEmpty() : "未勾选时只能许可本次通话";
                gate=new CallRouteConsent();
                open();
            }
            case "rememberClosed" -> {
                open(); AlertDialog.last.box.performClick();
                Utilities.paused=true;
                yes(); gate.close(); Utilities.flush();
                assert !allow(2,false) && retries==1;
            }
            case "rememberSaved", "rememberFailed", "rememberReplaced" -> {
                boolean replaced=args[0].equals("rememberReplaced");
                var prefs=ApplicationLoader.prefs;
                prefs.enforce=true;
                open(); AlertDialog.last.box.performClick();
                Utilities.paused=true;
                prefs.fail=args[0].equals("rememberFailed");
                int[] commits={0};
                prefs.beforeCommitReturns=()->{
                    assert CallRoutePreferences.capture(2).ask() : "写盘尚未返回就算记住";
                    commits[0]++;
                    if (replaced) UserConfig.id++;
                };
                yes();
                assert retries==1 && cancels==0 && allow(2,false) : "本次确认后应可继续通话";
                assert prefs.values.isEmpty() && CallRoutePreferences.capture(2).ask();
                Utilities.flush();
                assert commits[0]==1 && retries==1 && cancels==0;
                boolean saved=!prefs.fail && !replaced;
                assert prefs.values.size()==(saved ? 1 : 0);
                assert CallRoutePreferences.capture(2).ask()!=saved;
                if (prefs.fail) assert Toast.count>0 : "写盘失败未提示";
                if (replaced) {
                    open();
                } else {
                    assert allow(2,false) : "写盘结果不能中断本次通话";
                    gate=new CallRouteConsent();
                    if (saved) assert allow(2,false); else open();
                }
            }
            case "storage" -> {
                ApplicationLoader.prefs.enforce=true;
                open(); AlertDialog.last.box.performClick();
                Utilities.paused=true; yes();
                assert retries==1 && ApplicationLoader.prefs.values.isEmpty();
                AccountRoute.version++;
                Utilities.flush();
                assert ApplicationLoader.prefs.values.isEmpty();
                Utilities.paused=false;
                ApplicationLoader.prefs.fail=true;
                gate=new CallRouteConsent(); open(); AlertDialog.last.box.performClick(); yes();
                assert retries==2 && Toast.count>0 && CallRoutePreferences.capture(2).ask();
                master(false);
                assert master();
            }
            case "invalidation" -> {
                setting("start",new Class<?>[0]);
                CallRoutePreferences.capture(2).setAsk(false);
                assert !CallRoutePreferences.capture(2).ask();
                Utilities.paused=true;
                AccountRoute.version++; AccountRoute.changed.accept(2);
                AccountRoute.version++; AccountRoute.changed.accept(2);
                assert CallRoutePreferences.capture(2).ask();
                Utilities.flush();
                assert ApplicationLoader.prefs.values.isEmpty();
                open();
            }
            case "restore" -> {
                var original=CallRoutePreferences.capture(2);
                assert original.ask();
                original.setAsk(false);
                assert !original.ask() && allow(2,false);
                assert CallRoutePreferences.capture(3).ask();
                AccountRoute.version++;
                assert !CallRoutePreferences.capture(2).ask() : "稳定代理在新进程中仍可读取选择";
                CallRoutePreferences.capture(2).setAsk(true);
                original.setAsk(false);
                assert CallRoutePreferences.capture(2).ask();
                open();
                AlertDialog.last.box.performClick();
                AlertDialog.last.choose(true);
                AccountRoute.version++;
                AlertDialog.last.finish();
                assert retries==0 && AlertDialog.last.isShowing() && !AlertDialog.last.box.checked;
                assert ApplicationLoader.prefs.values.isEmpty();
            }
            case "routeMemory" -> {
                ProxySettings.key="hidden-test-route";
                open(); AlertDialog.last.box.performClick(); yes();
                var saved=ApplicationLoader.prefs.values;
                assert saved.size()==1 && !saved.toString().contains("hidden");
                for (String mode : new String[]{"global","pinned","tor","port","airport","next"}) {
                    switch(mode) {
                        case "global" -> ProxySettings.key="other";
                        case "pinned" -> AccountRoute.route="pinned-1";
                        case "tor" -> SharedConfig.mg_useTor=true;
                        case "port" -> MgTorClient.port++;
                        case "airport" -> { SharedConfig.mg_useTor=false; AirportRoutes.generation=7; }
                        case "next" -> AirportRoutes.generation++;
                    }
                    gate=new CallRouteConsent(); open();
                    AlertDialog.last.box.performClick(); yes();
                    gate=new CallRouteConsent(); assert allow(2,true);
                }
                AirportRoutes.generation=0;
                assert !allow(2,false) && cancels==1 && CallRoutePreferences.capture(2)==null;
            }
            case "aborted" -> {
                for (String reason : new String[]{"back","destroy","lock","user","disk"}) {
                    gate=new CallRouteConsent(); open();
                    var d=AlertDialog.last;
                    d.box.performClick();
                    if (reason.equals("back")) d.dismiss(); else d.choose(true);
                    assert ApplicationLoader.prefs.values.isEmpty();
                    switch (reason) {
                        case "destroy" -> gate.close();
                        case "lock" -> SharedConfig.appLocked=true;
                        case "user" -> UserConfig.id++;
                        case "disk" -> ApplicationLoader.prefs.fail=true;
                    }
                    d.finish(); SharedConfig.appLocked=false;
                    assert ApplicationLoader.prefs.values.isEmpty();
                }
                assert retries==1 && cancels==3;
                gate=new CallRouteConsent(); open();
            }
            case "privateInvite" -> {
                open(); yes();
                assert retries==1 && allow(2,false);
                assert !allow(2,true);
                AlertDialog.last.choose(false); AlertDialog.last.finish();
                assert cancels==1 && allow(2,false) : "取消加人后原私聊丢失确认";
                assert AlertDialog.count==2 && retries==1;
                assert !allow(2,true) : "取消不能授权群聊";
                assert allow(2,false) : "加人确认期间仍允许同线路的原私聊";
                AlertDialog.last.dismiss(); AlertDialog.last.finish();
                assert cancels==2 && allow(2,false);
                assert !allow(3,false) : "不能借给其他账号槽位";
                AlertDialog.last.choose(false); AlertDialog.last.finish();
                open(); yes();
                assert !allow(2,true);
                AccountRoute.version++;
                AlertDialog.last.choose(false); AlertDialog.last.finish();
                assert !allow(2,false) : "切线后的私聊要重新确认";
                yes();
                assert !allow(2,true);
                UserConfig.id++;
                AlertDialog.last.choose(false); AlertDialog.last.finish();
                assert !allow(2,false) : "同槽换号要重新确认";
                assert ApplicationLoader.prefs.values.isEmpty();
            }
            case "remember" -> {
                open();
                var d=AlertDialog.last;
                assert d.box!=null : "缺少本账号不再询问选项";
                assert d.box.label.equals("本账号不再询问") && !d.box.checked;
                d.box.performClick(); d.choose(false); d.finish();
                assert retries==0 && cancels==1;
                gate=new CallRouteConsent(); open();
                assert !AlertDialog.last.box.checked;
                AlertDialog.last.box.performClick(); yes();
                gate=new CallRouteConsent();
                assert allow(2,false) && allow(2,true) && retries==1;
                assert CallRouteConsent.requiresConsent(2,true) && CallRouteConsent.protectedRoute(2);
                UserConfig.id++;
                open();
                AlertDialog.last.choose(false); AlertDialog.last.finish();
                LocaleController.lang="en";
                open();
                assert AlertDialog.last.box.label.contains("account");
            }
            case "airportNotification" -> {
                AccountRoute.enabled=false;
                for (String change : new String[]{"direct","follow","node","wait","account","same"}) {
                    gate=new CallRouteConsent();
                    UserConfig.id=32;
                    AccountRoute.route="airport.hidden";
                    AirportRoutes.generation=9;
                    LaunchActivity.isResumed=false;
                    int before=cancels;
                    assert !allow(2,false) && AndroidUtilities.task!=null;
                    AndroidUtilities.tick();
                    assert AndroidUtilities.task!=null && AlertDialog.count==0 && retries==0;
                    switch (change) {
                        case "direct", "follow" -> {
                            AccountRoute.route=change;
                            AirportRoutes.generation=-1;
                        }
                        case "node" -> AirportRoutes.generation++;
                        case "wait" -> AirportRoutes.generation=0;
                        case "account" -> UserConfig.id++;
                    }
                    LaunchActivity.isResumed=true;
                    AndroidUtilities.tick();
                    assert AndroidUtilities.task==null && retries==0;
                    if (!change.equals("same")) {
                        assert cancels==before+1 && AlertDialog.count==0;
                        continue;
                    }
                    assert cancels==before && AlertDialog.count==1;
                    assert AlertDialog.last.message.contains("通话不走机场节点");
                    assert AlertDialog.last.positive.equals("取消");
                    AlertDialog.last.choose(true);
                    assert retries==0;
                    AlertDialog.last.finish();
                    assert retries==1 && allow(2,false);
                }
                assert cancels==5 && retries==1;
            }
            case "airport" -> {
                AccountRoute.route="airport.hidden";
                LocaleController.lang="zh";
                AirportRoutes.generation=0;
                assert !allow(2,false) && cancels==1 && AlertDialog.count==0;
                AirportRoutes.generation=1;
                open();
                assert AlertDialog.last.message.contains("通话不走机场节点");
                assert AlertDialog.last.positive.equals("取消");
                assert !CallRouteConsent.routeKey(2).contains("hidden");
                AlertDialog.last.choose(false); AlertDialog.last.finish();
                assert retries==0 && cancels==2;
                open(); AlertDialog.last.choose(true);
                AirportRoutes.generation=2;
                AlertDialog.last.finish();
                assert retries==0 && cancels==3;
                open(); AlertDialog.last.choose(true);
                AirportRoutes.generation=0;
                AlertDialog.last.finish();
                assert retries==0 && cancels==4;
                AirportRoutes.generation=3;
                open(); AlertDialog.last.choose(true);
                assert retries==0;
                AlertDialog.last.finish();
                assert retries==1 && allow(2,false);
                AirportRoutes.generation=4;
                open(); yes();
                assert retries==2;
                LocaleController.lang="en";
                assert !allow(2,true) && AlertDialog.last.message.contains("subscription node");
                yes();
                assert retries==3 && allow(2,true);
                AirportRoutes.generation=0;
                assert !allow(2,true) && cancels==5;
            }
            case "routes" -> {
                AccountRoute.enabled=false; routes(false);
                AccountRoute.enabled=true; routes(true);
                AccountRoute.route="direct"; routes(false);
                SharedConfig.mg_useTor=true; routes(true);
                SharedConfig.mg_useTor=false; AccountRoute.enabled=false;
                AccountRoute.route="socks5"; routes(true);
                AccountRoute.route="mtproto"; routes(true);
                AccountRoute.missing=true; routes(true);
            }
            case "dismiss" -> {
                open(); open(); assert AlertDialog.count==1;
                var old=AlertDialog.last; old.choose(true);
                assert retries==0 && !allow(2,false) && AlertDialog.count==1;
                old.finish(); old.finish();
                assert retries==1 && cancels==0 && allow(2,false) && allow(2,false);
                gate.close(); gate=new CallRouteConsent(); open();
                assert AlertDialog.count==2;
            }
            case "cancel" -> {
                open(); AlertDialog.last.choose(false); AlertDialog.last.finish();
                open(); AlertDialog.last.dismiss(); AlertDialog.last.finish();
                assert cancels==2 && retries==0;
                open(); AlertDialog.last.choose(true); gate.close(); AlertDialog.last.finish();
                assert retries==0 && cancels==2 && !allow(2,false);
            }
            case "change" -> {
                open(); yes(); assert allow(2,false);
                ProxySettings.key="web"; open();
                SharedConfig.mg_useTor=true; yes();
                assert retries==1 && AlertDialog.last.isShowing() && AlertDialog.last.message.contains("Tor");
                yes(); assert allow(2,false);
                MgTorClient.port++; open(); yes();
                assert !allow(3,false); yes();
                assert !allow(3,true); yes();
                SharedConfig.mg_useTor=false; AccountRoute.route="socks5"; open(); yes();
                AccountRoute.route="mtproto"; open(); yes();
                UserConfig.id++; open(); UserConfig.id++; yes();
                assert cancels==1;
                open(); UserConfig.id=0; yes(); assert cancels==2;
                UserConfig.id=32; AccountRoute.route="direct"; assert allow(2,false);
                AccountRoute.route="mtproto"; open();
            }
            case "background" -> {
                var activity=LaunchActivity.instance;
                LaunchActivity.instance=null; assert !allow(2,false); AndroidUtilities.timeout();
                LaunchActivity.instance=activity; ApplicationLoader.mainInterfacePaused=true;
                assert !allow(2,false); AndroidUtilities.timeout();
                ApplicationLoader.mainInterfacePaused=false; SharedConfig.appLocked=true;
                assert !allow(2,false); AndroidUtilities.timeout();
                SharedConfig.appLocked=false; AlertDialog.fail=1; assert !allow(2,false);
                AlertDialog.fail=2; assert !allow(2,false);
                assert Toast.count==5 && cancels==5 && retries==0;
                AlertDialog.fail=0; open(); LaunchActivity.isResumed=false; yes();
                assert retries==0 && cancels==6;
            }
            case "notification" -> {
                var activity=LaunchActivity.instance;
                LaunchActivity.instance=null;
                assert !allow(2,false) && !allow(2,false);
                assert AndroidUtilities.task!=null && cancels==0 && retries==0;
                AndroidUtilities.tick(); assert cancels==0 && AlertDialog.count==0;
                SharedConfig.mg_useTor=true;
                LaunchActivity.instance=activity; AndroidUtilities.tick();
                assert AlertDialog.last.message.contains("Tor") && retries==0 && cancels==0;
                yes(); assert retries==1 && allow(2,false);
                MgTorClient.port++; LaunchActivity.isResumed=false;
                assert !allow(2,false); UserConfig.id++; AndroidUtilities.tick();
                assert cancels==1 && retries==1;
                assert !allow(2,false); Runnable late=AndroidUtilities.task;
                gate.close(); assert AndroidUtilities.task==null;
                LaunchActivity.isResumed=true; late.run();
                assert AlertDialog.count==1 && cancels==1 && retries==1;
            }
            case "language" -> {
                for (String lang : new String[]{"zh-hans","en"}) for (boolean tor : new boolean[]{true,false}) {
                    LocaleController.lang=lang; SharedConfig.mg_useTor=tor; open();
                    var d=AlertDialog.last; boolean zh=lang.startsWith("zh");
                    assert d.message.contains(tor ? "Tor" : zh ? "代理" : "proxy");
                    assert d.message.contains(zh ? "网络地址" : "network address") && d.message.contains("Telegram");
                    assert d.positive.equals(zh ? "取消" : "Cancel") && d.negative.equals(zh ? "继续" : "Continue");
                    d.choose(false); d.finish();
                }
            }
            default -> throw new AssertionError();
        }
    }
}
"""
