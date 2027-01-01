# SPDX-License-Identifier: GPL-2.0-or-later
"""在合成服务和直播页执行宿主的邀请、确认回调和手动重试分支。"""
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from mercury_sources import LAYERS, jdk_bin, patched_sources
from test_review_consent import PROBE as DIALOG
from test_review_route_entries import method
from test_review_service import PROBE


def calls_probe(service, viewer, peer, rtc):
    methods = "\n".join(method(service, name) for name in (
        "private boolean allowCallRoute(", "private boolean verifyCallRoute()",
        "private void stopForCallRoute(", "public void convertToConferenceCall("))
    tap = method(viewer, "public boolean onSingleTapUp(")
    tap = tap[tap.index("if (peerView != null && peerView.currentStory.isLive())"):tap.index("switchByTap(")]
    request = method(viewer, "public void requestPlayer(TL_stories.StoryItem")
    check = request[request.index("if (livePlayer == null"):request.index("if (liveView != null)")]
    start = method(rtc, "protected void init()").split("if (activeRoute == null)")[0]
    retry = "boolean retryCanceledLive()"
    # 旧版点击直播直接返回，不会调用重试方法。
    source = DIALOG.split("class Probe {")[0] + "class RouteProbe {\n" + PROBE[PROBE.index(
        "static class Toast"):PROBE.index("public static void main")] + PROBE_CASES
    source = source.replace("void show() {}", "static int shown; void show() { shown++; }")
    return ("import java.util.HashSet;\n" + source.replace("@METHODS@", methods)
            .replace("@TAP@", tap).replace("@CHECK@", check).replace("@INIT@", start)
            .replace("@CANCELED@", "boolean watchCanceled;" if "boolean watchCanceled;" in rtc else "")
            .replace("@RETRY@", method(peer, retry) if retry in peer else ""))


class RevisitCallsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        sources = patched_sources(*(prefix + name + ".java" for name in (
            "messenger/voip/VoIPService", "ui/Stories/StoryViewer",
            "ui/Stories/PeerStoriesView", "ui/Stories/RtcLivePlayer")))
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name)
        cls.jdk = jdk_bin()
        # 确认类由补丁新增。只替换 Android 的窗口和系统服务，确认及取消逻辑使用本轮代码。
        names = [prefix + "messenger/voip/CallRoute" + name + ".java" for name in ("Consent", "Preferences")]
        env = dict(os.environ, GIT_CEILING_DIRECTORIES=str(cls.root.parent))
        for key in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE"):
            env.pop(key, None)
        patches = [LAYERS["LAYERS"] / (p + ".patch") for p in LAYERS["BASE"] + LAYERS["CORE"]]
        subprocess.run(["git", "apply", *("--include=" + path for path in names), *patches],
                       env=env, cwd=cls.root, check=True)
        gates = []
        for name in names:
            path = cls.root / name
            if path.exists():
                source = re.sub(r"^(?:package .*|import (?!java\.).*)$", "", path.read_text(), flags=re.M)
                (cls.root / path.name).write_text(source)
                gates.append(path.name)
        (cls.root / "RouteProbe.java").write_text(calls_probe(*sources), encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        *gates, "RouteProbe.java"], cwd=cls.root, timeout=25, check=True)

    def check_case(self, case):
        result = subprocess.run([self.jdk / "java", "-ea", "RouteProbe", case],
                                cwd=self.root, text=True, capture_output=True, timeout=10)
        self.assertEqual(0, result.returncode, result.stderr)

    def test_cancel_then_invite_again(self):
        self.check_case("private")

    def test_dialog_dismissal_paths(self):
        for case in ("back", "outside", "background", "confirm"):
            with self.subTest(case=case):
                self.check_case(case)

    def test_remote_migration_while_asking(self):
        self.check_case("remote")

    def test_cancel_then_tap_same_stream(self):
        self.check_case("live")


PROBE_CASES = """
    static class User { long id=9; }
    User user = new User();
    long convertingFromCallWithUserId;
    boolean inviteUsersToConferenceVideo;
    boolean micMute;
    HashSet<Long> inviteUsersToConference;
    int CAPTURE_DEVICE_CAMERA, detached, created, joined;
    Object[] tgVoip = { new Object() };
    Object convertingVoip, prevTrafficStats, joinConference;
    boolean blockUnreadyTorCall() { return false; }
    void stopRinging() {}
    void detachSignalingTarget() { detached++; }
    void startConferenceGroupCall(boolean create,int ssrc,String json,boolean reconnect) {
        if (create) created++; else joined++;
    }
    static class LivePlayer {
        boolean destroyed, outgoing, isRtmpStream;
        long dialogId=8;
        int currentAccount=5;
        long getCallId() { return 12; }
        boolean equals(long id) { return getCallId()==id; }
    }
    static class RtcLivePlayer extends LivePlayer {
        @CANCELED@
        CallRouteConsent routeConsent = new CallRouteConsent();
        int engines;
        boolean verifyLiveRoute() { return !destroyed; }
        boolean liveRouteReady() { return true; }
        void destroy() { destroyed = true; routeConsent.close(); }
        @INIT@
            engines++;
        }
    }
    static class Story {
        long id=12;
        boolean isLive() { return true; }
        boolean isThisCall(long callId) { return id==callId; }
    }
    static class Scope { LivePlayer livePlayer; }
    static class Comments { void setLivePlayer(LivePlayer player) {} }
    RouteProbe storyViewer=this;
    Story currentStory = new Story();
    Comments liveCommentsView = new Comments();
    Scope playerSharedScope = new Scope();
    long dialogId = 8;
    boolean isActive = true;
    LivePlayer livePlayer;
    @RETRY@
    boolean tap() {
        RouteProbe peerView = this;
        @TAP@
        return false;
    }
    void requestVideoPlayer(long t) {
        long call = currentStory.id;
        @CHECK@
            var rtc = new RtcLivePlayer();
            rtc.init();
            playerSharedScope.livePlayer = livePlayer = rtc;
        }
    }
    static void finish(boolean accept) {
        AlertDialog.last.choose(accept);
        AlertDialog.last.finish();
    }
    public static void main(String[] args) {
        AccountRoute.enabled = true;
        var r = new RouteProbe();
        if ("live".equals(args[0])) {
            r.requestVideoPlayer(0);
            var first=(RtcLivePlayer)r.livePlayer;
            finish(false);
            assert first.destroyed && first.engines==0;
            r.requestVideoPlayer(0);
            assert r.livePlayer==first : "刷新页面不应自动再次申请";
            r.isActive=false;
            r.tap();
            r.isActive=true;
            r.currentStory.id++;
            r.tap();
            r.currentStory.id--;
            assert r.livePlayer==first : "非当前直播不能重试";
            r.tap();
            var next=(RtcLivePlayer)r.livePlayer;
            assert next!=first && !next.destroyed && AlertDialog.last.isShowing() : "取消后同页点击未重新申请";
            for(int i=0;i<8;i++) r.tap();
            assert r.livePlayer==next && AlertDialog.count==2 : "等待确认时重复创建播放器或弹窗";
            finish(true);
            assert next.engines==1 && first.engines==0;
            return;
        }
        var ids=new HashSet<Long>();
        ids.add(44L);
        r.connect();
        finish(true);
        assert r.started==1 && !r.micMute;
        String route=r.activeCallRoute;
        Object before=r.tgVoip[0];
        r.convertToConferenceCall(true,ids);
        assert r.detached==0 && AlertDialog.last.isShowing();
        if ("remote".equals(args[0])) {
            r.joinConference = new Object();
            finish(false);
            assert r.stops==1 && r.created==0;
            assert Toast.shown>0 : "远端迁移后取消应解释原通话已结束";
            var accepted=new RouteProbe();
            accepted.convertToConferenceCall(true,ids);
            accepted.joinConference = new Object();
            finish(true);
            assert accepted.created==0 && accepted.joined==1 : "远端已迁移，不应另开群通话";
            return;
        }
        switch(args[0]) {
            case "confirm" -> AlertDialog.last.choose(true);
            case "private" -> AlertDialog.last.choose(false);
            case "back", "outside" -> AlertDialog.last.dismiss();
            case "background" -> {
                AlertDialog.last.choose(true);
                LaunchActivity.isResumed=false;
            }
            default -> throw new AssertionError();
        }
        assert r.detached==0 && r.stops==0 && r.created==0 : "窗口尚未关闭就改变了通话";
        AlertDialog.last.finish();
        LaunchActivity.isResumed=true;
        if ("confirm".equals(args[0])) {
            assert r.created==1 && r.detached==1 && r.inviteUsersToConferenceVideo;
            return;
        }
        assert r.stops==0 && r.hangs==0 && !r.routeClosed : "取消邀请挂断了私聊";
        assert !r.micMute && route.equals(r.activeCallRoute) && r.verifyCallRoute();
        assert r.detached==0 && r.tgVoip[0]==before && r.inviteUsersToConference==null;
        assert r.allowCallRoute(false, r::connect) : "取消邀请丢失原通话的线路确认";
        r.convertToConferenceCall(false,ids);
        finish(true);
        assert r.created==1 && r.detached==1 && r.convertingVoip==before;
        assert !r.inviteUsersToConferenceVideo && r.inviteUsersToConference.equals(ids);
    }
}
"""
