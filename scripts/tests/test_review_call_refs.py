# SPDX-License-Identifier: GPL-2.0-or-later
"""离线执行宿主的线路确认、服务取得及释放片段、连接计数。界面、时钟和原生网络为替身。"""
import os
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest


def method(source, signature, indent="\t"):
    begin = source.index(signature)
    return source[begin:source.index("\n" + indent + "}", begin) + len(indent) + 2]


class CallReferenceTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        here = Path(__file__).parent
        tools = runpy.run_path(str(here / "mercury_sources.py"))
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        service, connections = tools["patched_sources"](
            prefix + "messenger/voip/VoIPService.java", prefix + "tgnet/ConnectionsManager.java")
        cls.jdk = tools["jdk_bin"]()
        temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temp.cleanup)
        cls.root = root = Path(temp.name).resolve()
        # 这几个类均由补丁新增，在固定宿主中没有原始文件。
        stack = tools["LAYERS"]
        consent = prefix + "messenger/voip/CallRouteConsent.java"
        preferences = consent.replace("Consent", "Preferences")
        route = prefix + "tgnet/AccountRoute.java"
        env = dict(os.environ, GIT_CEILING_DIRECTORIES=str(root.parent))
        for key in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE"):
            env.pop(key, None)
        patches = [stack["LAYERS"] / (p + ".patch") for p in stack["BASE"] + stack["CORE"]]
        subprocess.run(["git", "apply", "--include=" + consent, "--include=" + route,
                        "--include=" + preferences, *patches],
                       cwd=root, env=env, check=True)
        gate = re.sub(r"^(?:package|import) .*$", "", (root / consent).read_text(), flags=re.M)
        (root / "CallRouteConsent.java").write_text(gate)
        # 复用同一套弹窗和通知等待时钟，分别驱动选择、退场和销毁。
        probes = runpy.run_path(str(here / "test_review_consent.py"))
        probes["write_preferences"](root, preferences)
        ui = probes["PROBE"].split("class Probe {")[0]
        # 使用正式请求门禁，只合成槽位的登录、待选线路和激活状态。
        route_source = (root / route).read_text()
        request = method(route_source, "static boolean allowRequest(int slot)", "    ")
        activation = method(route_source, "public static boolean activationPending(int slot)", "    ")
        ui = ui.replace("class AccountRoute {", """class AccountRoute {
            static final java.util.Set<Integer> waiting = new java.util.HashSet<>();
            static final java.util.Map<Integer,Boolean> pending = new java.util.HashMap<>();
            static final java.util.Map<Integer,Boolean> activating = new java.util.HashMap<>();
            static boolean loginReady(int slot) { return Boolean.TRUE.equals(pending.get(slot)); }
        """ + activation + "\n" + request)
        ui = ui.replace("class MgTorClient {", """class MgTorClient {
            static MgTorClient getInstance() { return new MgTorClient(); }
            void onAppPausedChanged(int slot, int count) {}""")
        ui = ui.replace("class ApplicationLoader {", "class ApplicationLoader { static boolean isScreenOn=true;")
        stop = method(service, "public void onDestroy()")
        start = method(service, "public int onStartCommand(")
        # 截取确认至摄像头、音频与信令初始化之前，成功后直接接宿主实际的账号初始化。
        gate_start = start[start.index("{") + 1:start.index("classGuid = ConnectionsManager.generateClassGuid();")]
        registry = ""
        if "// 来电登记开始" in service:
            registry = service.split("// 来电登记开始", 1)[1].split("// 来电登记结束", 1)[0]
        cls.has_registry = bool(registry)
        cls.service = service
        assert start.index("initializeAccountRelatedThings();") > start.index("allowCallRoute(")
        methods = "\n".join(method(service, signature) for signature in (
            "private boolean allowCallRoute(", "private boolean verifyCallRoute(",
            "private void stopForCallRoute(", "private void abortUnreadyTorCall(",
            "private boolean blockUnreadyTorCall(", "private void initializeAccountRelatedThings()"))
        held = re.search(r"private ConnectionsManager callNetwork;", service)
        body = (PROBE.replace("@UI@", ui).replace("@HOLDER@", held[0] if held else "")
                .replace("@REGISTRY@", registry.replace("VoIPService", "ServiceProbe"))
                .replace("@OWNER_TEST@", OWNER_TEST if registry else "")
                .replace("@NOTIFICATION@", method(service, "public void handleNotificationAction("))
                .replace("@PAUSE@", method(connections, "public void setAppPaused(", "    "))
                .replace("@METHODS@", methods).replace("@START@", gate_start)
                .replace("@CLOSE@", stop[stop.index("routeClosed = true;"):stop.index("routeConsent.close();") + len("routeConsent.close();")])
                .replace("@BACKGROUND@", stop[stop.index("if (currentAccount >= 0)"):stop.index("SensorManager sm =")])
                .replace("@RELEASE@", stop[stop.rindex("if (onDestroyRunnable != null)"):])
                .replace("it.belloworld.mercurygram.tor.MgTorClient.", "MgTorClient.")
                .replace("org.fluxgram.ui.UiText.pick(", "pick("))
        (root / "ServiceProbe.java").write_text(body)
        subprocess.run([cls.jdk / "javac", "-J-Xmx96m", "-proc:none", "-encoding", "UTF-8",
                        "CallRouteConsent.java", "CallRoutePreferences.java", "ServiceProbe.java"],
                       cwd=root, check=True, timeout=30)

    def probe(self, mode):
        result = subprocess.run([self.jdk / "java", "-Xmx48m", "-ea", "ServiceProbe", mode],
                                cwd=self.root, text=True, capture_output=True, timeout=10)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_incoming_identity_and_owner_lifetime(self):
        self.assertTrue(self.has_registry, "等待确认期间没有登记通话占有者")
        self.probe("owner")

    def test_old_notification_cannot_answer_or_decline_another_call(self):
        self.probe("action")
        for name in ("endIntent", "answerIntent"):
            self.assertTrue(name + '.putExtra("account", currentAccount)' in self.service)

    def test_synthetic_queue_honors_native_pause(self):
        self.probe("paused")

    def test_unclaimed_service_keeps_incoming_background_state(self):
        self.probe("background")

    def test_cancel_before_dial(self):
        self.probe("cancel")

    def test_destroy_while_confirming(self):
        self.probe("destroy")

    def test_lock_screen_before_dismiss(self):
        self.probe("lock")

    def test_notification_wait_timeout(self):
        self.probe("timeout")

    def test_confirm_then_normal_end(self):
        self.probe("normal")

    def test_repeated_teardown_and_account_switch(self):
        for mode in ("repeat", "switch"):
            with self.subTest(mode=mode):
                self.probe(mode)

    def test_tor_unready_and_missing_target(self):
        for mode in ("tor", "missing"):
            with self.subTest(mode=mode):
                self.probe(mode)


PROBE = """
@UI@
class BuildVars { static final boolean LOGS_ENABLED=false; }
class FileLog { static void d(String message) {} static void e(String message) {} }
class NotificationCenter {
    static int appDidLogout;
    static NotificationCenter getInstance(int account) { return new NotificationCenter(); }
    void addObserver(Object observer, int id) {}
    void removeObserver(Object observer, int id) {}
}
class ChatObject { static boolean isChannel(Object chat) { return false; } }
class MessagesController {
    static final MessagesController[] accounts={new MessagesController(),new MessagesController()};
    boolean ignoreSetOnline;
    static MessagesController getInstance(int account) { return accounts[account]; }
    void startShortPoll(Object chat, int guid, boolean stop) {}
}
class ConnectionsManager {
    static final ConnectionsManager[] accounts={new ConnectionsManager(0),new ConnectionsManager(1)};
    static ConnectionsManager getInstance(int slot) { return accounts[slot]; }
    final int currentAccount;
    boolean appPaused=true;
    int appResumeCount, pauses, resumes;
    long lastPauseTime;
    ConnectionsManager(int slot) { currentAccount=slot; }
    ConnectionsManager getContactsController() { return this; }
    void checkContacts() {}
    boolean running;
    final java.util.Queue<String> outbound=new java.util.ArrayDeque<>();
    final java.util.Queue<String> inbound=new java.util.ArrayDeque<>();
    void native_pauseNetwork(int slot) { assert slot==currentAccount; pauses++; running=false; }
    void native_resumeNetwork(int slot, boolean partial) { assert slot==currentAccount; resumes++; running=true; }
    // 仅模拟原生暂停指令对收发的影响，不访问网络。
    void transfer() {
        if (running && !outbound.isEmpty()) inbound.add(outbound.remove());
    }
    void roundTrip(String marker) {
        String message=currentAccount+"-"+marker;
        outbound.add(message);
        transfer();
        assert outbound.isEmpty() && message.equals(inbound.poll()) : "离线队列停在 "+marker;
    }
    @PAUSE@
}
class TL_phone { static class PhoneCall { long id; PhoneCall(long id) { this.id=id; } } }
class Intent {
    int slot;
    long call;
    String action;
    String getAction() { return action; }
    int getIntExtra(String name,int value) { return slot; }
    boolean getBooleanExtra(String name,boolean value) { return name.equals("is_outgoing") && call==0; }
    long getLongExtra(String name,long value) { return name.equals("user_id") ? 99 : call; }
    boolean hasExtra(String name) { return false; }
}
class ServiceProbe {
    @HOLDER@
    @REGISTRY@
    TL_phone.PhoneCall privateCall;
    int answers, declines, DISCARD_REASON_LINE_BUSY=1;
    String getPackageName() { return "test"; }
    long getCallID() { return privateCall==null ? 0 : privateCall.id; }
    void stopForeground(boolean value) {}
    void declineIncomingCall(int reason, Runnable cb) { declines++; }
    void acceptIncomingCallFromNotification() { answers++; }
    void stopSelf(int id) { stopped=true; }
    @NOTIFICATION@
    final CallRouteConsent routeConsent=new CallRouteConsent();
    int currentAccount=-1, classGuid, START_NOT_STICKY=2;
    boolean pendingRouteStart,routeClosed,isCallEnded,stopped,missing,isOutgoing;
    ServiceProbe sharedInstance;
    String activeCallRoute;
    Runnable onDestroyRunnable;
    Object chat;
    static String pick(String zh,String en) { return zh; }
    boolean watchingRtmpOnly(long chatId) { return false; }
    void stopSelf() { stopped=true; }
    void callFailed() { throw new AssertionError(); }
    void hangUp() { stopped=true; }
    void updateServerConfig() {}
    boolean isFinished() { return false; }
    @METHODS@
    int onStartCommand(Intent intent,int flags,int startId) {
        @START@
        if (missing) { stopSelf(); return START_NOT_STICKY; }
        sharedInstance=this;
        initializeAccountRelatedThings();
        return START_NOT_STICKY;
    }
    void destroy() {
        @CLOSE@
        @BACKGROUND@
        @RELEASE@
    public static void main(String[] args) {
        String mode=args[0];
        ServiceProbe service=new ServiceProbe();
        ConnectionsManager first=ConnectionsManager.getInstance(0), second=ConnectionsManager.getInstance(1);
        // 两个前台页面各持一次；任何一次额外暂停都能在原生边界观察到。
        first.setAppPaused(false,false);
        second.setAppPaused(false,false);
        if (mode.equals("paused")) {
            AccountRoute.waiting.add(0);
            assert !AccountRoute.allowRequest(0) && AccountRoute.allowRequest(1);
            AccountRoute.waiting.clear();
            AccountRoute.held.add(0);
            assert !AccountRoute.allowRequest(0) && AccountRoute.allowRequest(1);
            AccountRoute.held.clear();
            AirportRoutes.missing.add(0);
            assert !AccountRoute.allowRequest(0) && AccountRoute.allowRequest(1);
            AirportRoutes.missing.clear();
            AccountRoute.activating.put(0, true);
            assert !AccountRoute.allowRequest(0);
            AccountRoute.activating.clear();
            AccountRoute.pending.put(0, false);
            assert !AccountRoute.allowRequest(0);
            AccountRoute.pending.put(0, true);
            assert AccountRoute.allowRequest(0);
            AccountRoute.pending.clear();
            first.setAppPaused(true,false);
            first.outbound.add("test");
            first.transfer();
            assert first.inbound.isEmpty() && first.outbound.size()==1;
            first.setAppPaused(false,false);
            first.transfer();
            assert first.outbound.isEmpty() && "test".equals(first.inbound.poll());
            return;
        }
        for (ConnectionsManager account: ConnectionsManager.accounts) account.roundTrip("before-"+mode);
        AccountRoute.enabled=true;
        if (mode.equals("timeout")) LaunchActivity.instance=null;
        if (mode.equals("tor")) { SharedConfig.mg_useTor=true; MgTorClient.port=0; }
        if (mode.equals("missing")) { AccountRoute.enabled=false; service.missing=true; }
        if (mode.equals("background")) {
            ApplicationLoader.isScreenOn=false;
            MessagesController owner=MessagesController.getInstance(0);
            owner.ignoreSetOnline=true;
            service.currentAccount=0;
            service.destroy();
            assert owner.ignoreSetOnline : "未接手来电的服务重置了后台待接状态";
            ServiceProbe received=new ServiceProbe();
            received.currentAccount=0;
            received.privateCall=new TL_phone.PhoneCall(7000000001L);
            received.destroy();
            assert !owner.ignoreSetOnline : "已接手的来电结束后没有恢复后台状态";
            checkForeground(mode);
            return;
        }
        if (mode.equals("action")) {
            service.privateCall=new TL_phone.PhoneCall(7000000001L);
            service.currentAccount=0;
            for (String action:new String[]{"test.ANSWER_CALL","test.DECLINE_CALL"}) {
                Intent intent=new Intent();
                intent.action=action;
                intent.slot=1; intent.call=service.privateCall.id;
                service.handleNotificationAction(intent);
                intent.slot=0; intent.call+=1L<<32;
                service.handleNotificationAction(intent);
            }
            assert service.answers==0 && service.declines==0 : "旧通知影响了另一次通话";
            Intent valid=new Intent();
            valid.call=service.privateCall.id;
            valid.action="test.ANSWER_CALL"; service.handleNotificationAction(valid);
            valid.action="test.DECLINE_CALL"; service.handleNotificationAction(valid);
            assert service.answers==1 && service.declines==1;
            checkForeground(mode);
            return;
        }
        @OWNER_TEST@
        service.onStartCommand(new Intent(),0,1);
        if (mode.equals("timeout")) {
            assert AndroidUtilities.task!=null;
            AndroidUtilities.timeout();
            assert SystemClock.now==3000 && service.stopped;
        } else if (mode.equals("tor") || mode.equals("missing")) {
            assert service.stopped && AlertDialog.last==null;
        } else if (mode.equals("destroy")) {
            assert AlertDialog.last.shown;
            service.destroy();
            AlertDialog.last.finish();
        } else {
            AlertDialog.last.choose(!mode.equals("cancel"));
            if (mode.equals("lock")) SharedConfig.appLocked=true;
            assert first.appResumeCount==1;
            AlertDialog.last.finish();
            if (mode.equals("cancel") || mode.equals("lock")) {
                assert service.stopped && first.appResumeCount==1;
            } else {
                assert !service.stopped && first.appResumeCount==2;
                if (mode.equals("switch")) service.currentAccount=1;
            }
        }
        if (!mode.equals("destroy")) service.destroy();
        if (mode.equals("repeat")) service.destroy();
        checkForeground(mode);
    }
    static void checkForeground(String mode) {
        for (ConnectionsManager account: ConnectionsManager.accounts) {
            account.roundTrip("after-"+mode);
            assert account.appResumeCount==1 : mode+" 改变了前台引用，槽 "+account.currentAccount+" 剩 "+account.appResumeCount;
            assert account.pauses==0 && account.resumes>=1 : mode+" 向前台账号下发了暂停";
        }
    }
}
"""

OWNER_TEST = """
        if (mode.equals("owner")) {
            service.onStartCommand(new Intent(),0,1);
            assert isRouteStartPending() && service.sharedInstance==null;
            AlertDialog.last.choose(false);
            AlertDialog.last.finish();
            assert !isRouteStartPending();
            ServiceProbe next=new ServiceProbe();
            next.onStartCommand(new Intent(),0,2);
            assert isRouteStartPending();
            service.destroy();
            assert isRouteStartPending() : "迟到的销毁清除了新服务的等待占用";
            AlertDialog.last.choose(true);
            AlertDialog.last.finish();
            assert !isRouteStartPending() && next.sharedInstance==next;
            next.destroy();
            ServiceProbe waiting=new ServiceProbe();
            waiting.onStartCommand(new Intent(),0,3);
            waiting.destroy();
            AlertDialog.last.finish();
            assert !isRouteStartPending();
            long id=7000000001L;
            setPendingIncoming(0,new TL_phone.PhoneCall(id));
            TL_phone.PhoneCall latest=new TL_phone.PhoneCall(id);
            setPendingIncoming(0,latest);
            clearPendingIncoming(1,id);
            clearPendingIncoming(0,id+(1L<<32));
            assert callIShouldHavePutIntoIntent==latest;
            ServiceProbe late=new ServiceProbe();
            late.onStartCommand(new Intent(),0,4);
            assert !isRouteStartPending() && matchesPendingIncoming(0,id) && late.stopped;
            Intent incoming=new Intent();
            incoming.slot=1; incoming.call=id;
            new ServiceProbe().onStartCommand(incoming,0,5);
            incoming.slot=0; incoming.call=id+(1L<<32);
            new ServiceProbe().onStartCommand(incoming,0,6);
            assert matchesPendingIncoming(0,id);
            incoming.call=id;
            ServiceProbe actual=new ServiceProbe();
            actual.onStartCommand(incoming,0,7);
            assert actual.privateCall==latest && callIShouldHavePutIntoIntent==null;
            actual.destroy();
            assert first.appResumeCount==1 && second.appResumeCount==1;
            checkForeground(mode);
            return;
        }
"""
