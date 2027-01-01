# SPDX-License-Identifier: GPL-2.0-or-later
"""逐个核对最终宿主入口，执行动态直播开播与媒体引擎前的真实分支。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def method(source, signature):
    start = source.index(signature)
    indent = source[source.rfind("\n", 0, start)+1:start]
    return source[start:source.index("\n" + indent + "}", start) + len(indent) + 2]


class RouteEntriesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        names = ("messenger/voip/VoIPService", "ui/Components/voip/VoIPHelper", "ui/LaunchActivity",
                 "ui/ChatActivity", "ui/LinkManager", "ui/GroupCallActivity", "ui/VoIPFragment",
                 "messenger/voip/VoIPActionsReceiver", "messenger/voip/VoIPPreNotificationService",
                 "messenger/voip/VoIPGroupNotification", "ui/VoIPPermissionActivity",
                 "ui/Stories/LivePlayer", "ui/Stories/RtcLivePlayer", "ui/Stories/StoryViewer",
                 "ui/Stories/recorder/StoryRecorder", "ui/Stories/RtmpLivePlayer")
        for name, source in zip(names, patched_sources(*(prefix+n+".java" for n in names))):
            setattr(cls, name.split("/")[-1], source)

    def guarded(self, signature, operation, guard="allowCallRoute("):
        body = method(self.VoIPService, signature)
        self.assertTrue(guard in body[:body.index(operation)], signature + " 未在 " + operation + " 前核对线路")

    def test_chat_link_scheduled_and_redial(self):
        self.assertIn("VoIPHelper.startCall(currentUser,", self.ChatActivity)
        self.assertIn("VoIPHelper.startCall(currentChat,", self.ChatActivity)
        self.assertIn("VoIPHelper.startCall(chat, null, hash", self.LaunchActivity)
        self.assertIn("VoIPHelper.joinConference(", self.LinkManager)
        self.assertIn("VoIPHelper.joinConference(", self.VoIPGroupNotification)
        self.assertIn("voIPService.setGroupCallHash(hash)", self.VoIPHelper)
        for source in (self.VoIPHelper, self.GroupCallActivity, self.VoIPFragment):
            self.assertIn('putExtra("is_outgoing", true)', source)
            self.assertIn(".startService(intent)", source)
        for op in ("startConferenceGroupCall(", "startOutgoingCall(", "startGroupCall("):
            self.guarded("public int onStartCommand(", op)

    def test_answer_notification_permission_and_telecom(self):
        self.assertIn("VoIPPreNotificationService.answer(", self.VoIPActionsReceiver)
        self.assertIn("VoIPPreNotificationService.answer(", self.LaunchActivity)
        for source in (self.VoIPPermissionActivity, self.VoIPPreNotificationService, self.VoIPFragment):
            self.assertIn(".acceptIncomingCall()", source)
        self.assertIn("acceptIncomingCallFromNotification()", method(self.VoIPService, "public void onAnswer()"))
        self.assertIn("acceptIncomingCall();", method(self.VoIPService, "private void acceptIncomingCallFromNotification()"))
        self.assertIn("acceptIncomingCall();", method(self.VoIPService, "public int onStartCommand("))
        self.guarded("public void acceptIncomingCall()", "TL_phone.acceptCall")

    def test_private_and_group_media_entry(self):
        for signature, op in (("private void startOutgoingCall()", "TL_phone.requestCall"),
                              ("private void initiateActualEncryptedCall()", "Instance.makeInstance("),
                              ("public void convertToConferenceCall(", "detachSignalingTarget()"),
                              ("private void startConferenceGroupCall(", "new ConferenceCall("),
                              ("private void startGroupCall(", "TL_phone.createGroupCall"),
                              ("private void startScreenCapture(", "TL_phone.joinGroupCallPresentation"),
                              ("private void createGroupInstance(", "NativeInstance.makeGroup(")):
            with self.subTest(entry=signature):
                self.guarded(signature, op)

    def test_private_async_requests_recheck(self):
        for sig, op in (("private void startOutgoingCall()", "TL_phone.requestCall"),
                        ("public void acceptIncomingCall()", "TL_phone.acceptCall")):
            with self.subTest(entry=sig):
                body = method(self.VoIPService, sig).split(op)[0]
                self.assertGreater(body.rfind("verifyCallRoute("), body.find("allowCallRoute("), "异步结果未复核线路")

    def test_network_changes_and_engine_rejoin(self):
        self.assertIn("createGroupInstance(", method(self.VoIPService, "public void setGroupCallHash("))
        for sig in ("private void updateNetworkType()", "private void updateConnectionState(",
                    "public void onConnectionStateChanged("):
            with self.subTest(entry=sig):
                self.assertTrue("verifyCallRoute(" in method(self.VoIPService, sig), sig)
        self.assertTrue(".registerOnSharedPreferenceChangeListener(" in self.VoIPService, "未监听线路偏好")
        self.assertIn("unregisterOnSharedPreferenceChangeListener(", self.VoIPService)
        self.assertIn("AccountRoute.addRouteInvalidationListener(callTransportListener)", self.VoIPService)
        self.assertIn("AccountRoute.removeRouteInvalidationListener(callTransportListener)", self.VoIPService)

    def test_live_story_watch_rejoin_and_rtmp(self):
        self.assertIn("livePlayer = LivePlayer.create(", self.StoryViewer)
        self.assertIn("if (isRtmpStream && !outgoing)", self.LivePlayer)
        self.assertIn("new RtmpLivePlayer(", self.LivePlayer)
        self.assertNotIn("NativeInstance.makeGroup(", self.RtmpLivePlayer)
        self.assertNotIn("CallRouteConsent", self.RtmpLivePlayer)
        rtc = self.RtcLivePlayer
        self.assertIn("init();", method(rtc, "protected void onJoinMissing()"))
        self.assertIn("init();", method(rtc, "public void continueStreaming()"))
        init = method(rtc, "protected void init()")
        self.assertIn("routeConsent.allow(", init[:init.index("NativeInstance.makeGroup(")], "动态直播直接启动引擎")
        self.assertIn("verifyLiveRoute(", method(rtc, "private void startBroadcastListenerSession()").split("instance.resetGroupInstance(")[0])
        self.assertIn("registerOnSharedPreferenceChangeListener(", rtc)
        self.assertIn("unregisterOnSharedPreferenceChangeListener(", rtc)
        self.assertIn("routeConsent.close()", method(rtc, "protected void onDestroy()"))

    def test_live_story_consent_before_publish(self):
        start = method(self.StoryRecorder, "private void startLive()")
        self.assertIn("prepareLive(", start[:start.index("new TL_stories.TL_startLive()")], "开播先于线路确认")
        self.assertIn("isFrontface, routeConsent)", start)
        self.assertIn("routeConsent", self.LivePlayer)
        prepare = method(self.StoryRecorder, "private void prepareLive(")
        self.assertIn("routeConsent.allow(", prepare)
        self.assertIn("isRtmpStream", prepare)
        self.assertIn("routeConsent", self.RtcLivePlayer)

    def test_live_publish_retry_cancel_and_stale_sheet(self):
        self.assertTrue("private void prepareLive(" in self.StoryRecorder, "缺少发布前的确认")
        source = LIVE_PROBE.replace("@PREPARE@", method(self.StoryRecorder, "private void prepareLive("))
        with tempfile.TemporaryDirectory() as folder:
            java = Path(folder, "LiveProbe.java")
            java.write_text(source, encoding="utf-8")
            jdk = jdk_bin()
            subprocess.run([jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                            "-cp", folder, java], cwd=folder, check=True, timeout=20)
            subprocess.run([jdk / "java", "-ea", "-cp", folder, "LiveProbe"], cwd=folder, check=True, timeout=10)


LIVE_PROBE = """
class LiveProbe {
    static class Utilities { interface Callback<T> { void run(T value); } }
    static class R { static class raw { static int permission_request_camera; } static class string { static int PermissionNoCameraMicVideo; } }
    static class Manifest { static class permission { static String CAMERA, RECORD_AUDIO; } }
    static class PermissionRequest {
        static void ensureAllPermissions(int a, int b, String[] list, Utilities.Callback<Boolean> callback) { callback.run(true); }
    }
    static class LivePlayer { static boolean ready=true; static boolean liveRouteReady() { return ready; } }
    static class StoryPrivacyBottomSheet { boolean isShowing() { return true; } }
    static class CallRouteConsent {
        static Runnable retry, cancel;
        static boolean confirmed;
        static CallRouteConsent last;
        boolean allow(int account, boolean group, Runnable yes, Runnable no) {
            assert account==199 && group;
            last=this;
            retry=yes;
            cancel=no;
            return confirmed;
        }
        void close() {}
    }
    boolean isShown=true;
    int currentAccount=199;
    StoryPrivacyBottomSheet privacySheet=new StoryPrivacyBottomSheet();
    int started, cancelled;
    CallRouteConsent used;
    @PREPARE@
    void start(boolean rtmp) {
        prepareLive(rtmp, () -> cancelled++, consent -> { started++; used=consent; });
    }
    public static void main(String[] args) {
        LiveProbe p=new LiveProbe();
        p.start(false);
        assert p.started==0 && p.cancelled==0;
        CallRouteConsent.cancel.run();
        assert p.cancelled==1 && p.started==0;
        p.start(false);
        CallRouteConsent.confirmed=true;
        CallRouteConsent.retry.run();
        assert p.started==1 && p.used==CallRouteConsent.last;
        CallRouteConsent.confirmed=false;
        p.start(false);
        p.privacySheet=new StoryPrivacyBottomSheet();
        CallRouteConsent.confirmed=true;
        CallRouteConsent.retry.run();
        assert p.started==1;
        CallRouteConsent.confirmed=false;
        CallRouteConsent.last=null;
        LivePlayer.ready=false;
        p.start(false);
        assert p.started==1 && p.cancelled==2 && CallRouteConsent.last==null;
        p.start(true);
        assert p.started==2 && CallRouteConsent.last==null;
    }
}
"""
