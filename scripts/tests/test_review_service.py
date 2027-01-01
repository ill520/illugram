# SPDX-License-Identifier: GPL-2.0-or-later
"""检查宿主的通话入口和重连路径，并离线执行实际线路确认、失效及退场方法。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


def method(source, signature):
    start = source.index(signature)
    return source[start:source.index("\n\t}", start) + 3]


class ServiceRouteTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        cls.jdk = tools["jdk_bin"]()
        cls.source, = tools["patched_sources"](
            "TMessagesProj/src/main/java/org/telegram/messenger/voip/VoIPService.java")

    def ordered(self, signature, *tokens):
        body = method(self.source, signature)
        index = 0
        for token in tokens:
            index = body.find(token, index)
            self.assertGreaterEqual(index, 0, signature + " 没在正确顺序看到 " + token)
            index += len(token)

    def test_private_outgoing_incoming_and_engine(self):
        self.ordered("public int onStartCommand(", "blockUnreadyTorCall()", "allowCallRoute(",
                     "NativeInstance.createVideoCapturer(", "tm.placeCall(")
        self.ordered("private void startOutgoingCall()", "blockUnreadyTorCall()", "allowCallRoute(false",
                     "TL_phone.requestCall reqCall")
        self.ordered("public void acceptIncomingCall()", "blockUnreadyTorCall()", "allowCallRoute(false",
                     "TL_phone.acceptCall req1")
        self.ordered("private void initiateActualEncryptedCall()", "blockUnreadyTorCall()",
                     "allowCallRoute(false", "verifyCallRoute()", "Instance.makeInstance(")
        self.ordered("public void onCreate()", "startForeground(")

    def test_group_meeting_presentation_and_rtmp(self):
        self.ordered("private void startGroupCall(", "blockUnreadyTorCall()", "watchingRtmpOnly(",
                     "allowCallRoute(true", "new TL_phone.createGroupCall", "new TL_phone.joinGroupCall")
        self.ordered("private void startConferenceGroupCall(", "allowCallRoute(true", "new ConferenceCall(")
        self.ordered("public void convertToConferenceCall(", "allowCallRoute(true", "detachSignalingTarget()")
        self.ordered("private void createGroupInstance(", "blockUnreadyTorCall()", "isRtmpStreamCall()",
                     "startGroupCall(ssrc", "return;", "allowCallRoute(true", "NativeInstance.makeGroup(",
                     "resetGroupInstance(")
        self.ordered("public void setMicMute(", "!mute", "allowCallRoute(true", "micMute = mute;")
        self.ordered("private void startScreenCapture(", "allowCallRoute(true", "joinGroupCallPresentation")

    def test_route_changes_reconnect_and_destroy(self):
        for signature, action in (("private void updateNetworkType()", "setNetworkType("),
                                  ("private void updateConnectionState(", "dispatchStateChanged("),
                                  ("public void onConnectionStateChanged(", "STATE_ESTABLISHED"),
                                  ("public void onGroupCallUpdated(", "setJoinResponsePayload(")):
            with self.subTest(entry=signature):
                self.ordered(signature, "verifyCallRoute()", action)
        self.ordered("public void onDestroy()", "routeConsent.close()", "unregisterOnSharedPreferenceChangeListener(",
                     "stopForeground(")
        self.assertIn('"mainconfig"', self.source)
        self.assertIn('"userconfing"', self.source)
        self.assertIn("registerOnSharedPreferenceChangeListener(", self.source)

    def test_consent_retry_cancel_and_route_change(self):
        self.assertTrue("private boolean allowCallRoute(" in self.source)
        methods = "\n".join(method(self.source, s) for s in (
            "private boolean allowCallRoute(", "private boolean verifyCallRoute()",
            "private void stopForCallRoute("))
        with tempfile.TemporaryDirectory() as folder:
            Path(folder, "RouteProbe.java").write_text(PROBE.replace("@METHODS@", methods), encoding="utf-8")
            subprocess.run([self.jdk / "java", "-ea", "RouteProbe.java"], cwd=folder, timeout=20, check=True)


PROBE = r"""
class RouteProbe {
    static class CallRouteConsent {
        static String key = "direct";
        boolean accepted;
        Runnable retry, cancel;
        static String routeKey(int account) { return key; }
        boolean allow(int account, boolean group, Runnable retry, Runnable cancel) {
            if ("direct".equals(key) || accepted) return true;
            this.retry = retry;
            this.cancel = cancel;
            return false;
        }
        void close() {}
    }
    static class Toast {
        static int LENGTH_LONG;
        static Toast makeText(Object c, String s, int t) { return new Toast(); }
        void show() {}
    }
    static class AndroidUtilities { static void runOnUIThread(Runnable r) { r.run(); } }
    static class ApplicationLoader { static Object applicationContext; }
    static class org { static class fluxgram { static class ui { static class UiText {
        static String pick(String zh, String en) { return zh; }
    }}}}
    final CallRouteConsent routeConsent = new CallRouteConsent();
    int currentAccount = 5, attempts, started, stops, hangs;
    boolean routeClosed, isCallEnded;
    String activeCallRoute;
    RouteProbe sharedInstance = this;
    boolean isFinished() { return false; }
    int releases;
    void releaseRouteStart() { releases++; }
    void hangUp() { hangs++; }
    void stopSelf() { stops++; }
    void connect() {
        attempts++;
        if (allowCallRoute(false, this::connect)) started++;
    }
    @METHODS@
    public static void main(String[] args) {
        RouteProbe plain = new RouteProbe();
        plain.connect();
        assert plain.started == 1 && plain.verifyCallRoute();
        CallRouteConsent.key = "proxy-a";
        assert !plain.verifyCallRoute() && plain.stops == 1 && plain.hangs == 1;
        RouteProbe guarded = new RouteProbe();
        guarded.connect();
        assert guarded.started == 0 && guarded.routeConsent.retry != null;
        guarded.routeConsent.accepted = true;
        guarded.routeConsent.retry.run();
        guarded.connect();
        assert guarded.started == 2 && guarded.stops == 0;
        CallRouteConsent.key = "proxy-b";
        guarded.connect();
        guarded.routeConsent.retry.run();
        assert guarded.started == 2 && guarded.stops == 1 && guarded.hangs == 1;
        RouteProbe canceled = new RouteProbe();
        canceled.sharedInstance = null;
        canceled.connect();
        canceled.routeConsent.cancel.run();
        canceled.routeConsent.retry.run();
        assert canceled.started == 0 && canceled.stops == 1 && canceled.hangs == 0;
        assert plain.releases == 1 && guarded.releases == 1 && canceled.releases == 1;
    }
}
"""
