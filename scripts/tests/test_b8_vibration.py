# SPDX-License-Identifier: GPL-2.0-or-later
"""滑动回复的触觉反馈与阈值复位。仅执行固定宿主的实际分支，控件、账号与数据均为合成替身。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


class VibrationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        layer = "b8-vibration"
        if layer not in layers["CORE"]:
            layers["CORE"] += (layer,)
        ui = "TMessagesProj/src/main/java/org/telegram/ui/"
        chat, = tools["patched_sources"](ui + "ChatActivity.java")
        start = chat.index("if (Math.abs(dx) >= AndroidUtilities.dp(50))", chat.index("if (startedTrackingSlidingView) {"))
        end = chat.index("MessageObject messageObject = getSlidingMessageObject();", start)
        release = chat[chat.index("} else if (slidingView != null", end):chat.index("endTrackingX = slidingViewGetOffsetX();", end)]
        if "showFieldPanelForReply(getSlidingMessageObject())" not in release or "IllgramFeatures" in release:
            raise AssertionError("回复动作不应受触觉开关控制")
        code = PROBE.replace("@DRAG@", chat[start:end])
        work = tempfile.TemporaryDirectory(prefix=layer + "-")
        cls.addClassCleanup(work.cleanup)
        cls.root = Path(work.name)
        cls.jdk = tools["jdk_bin"]()
        path = cls.root / "Probe.java"
        path.write_text(code, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", cls.root, "-d", cls.root, path], check=True, timeout=30)

    def run_case(self, case):
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "Probe", case],
                       check=True, timeout=10)

    def test_threshold_and_reset(self):
        self.run_case("threshold_and_reset")

    def test_no_feedback_while_dragging(self):
        self.run_case("no_feedback_while_dragging")

    def test_failed_haptic_keeps_offset(self):
        self.run_case("failed_haptic_keeps_offset")


PROBE = r"""
class IllgramFeatures {
    static boolean enabled;
    static boolean on(String key) {assert key.equals("vibration"); return enabled;}
}
class Probe {
    static class AndroidUtilities {static int dp(int n){return n*2;}}
    static class HapticFeedbackConstants { static int KEYBOARD_TAP=3, FLAG_IGNORE_GLOBAL_SETTING=2; }
    boolean wasTrackingVibrate, fail;
    int calls, offset, moves;
    void performHapticFeedback(int type,int flags){
        assert type==3 && flags==2;
        calls++;
        if(fail)throw new IllegalStateException();
    }
    void slidingViewSetOffset(int dx){offset=dx; moves++;}
    void move(int dx) {
        @DRAG@
    }
    void run(String test) {
        switch(test) {
            case "threshold_and_reset":
                move(-99); assert calls==0 && !wasTrackingVibrate;
                move(-100); move(-112); assert wasTrackingVibrate && calls==1 && offset==-112;
                move(-90); move(-104); assert calls==2 && moves==5; break;
            case "no_feedback_while_dragging":
                IllgramFeatures.enabled=true;
                move(-100); move(-140);
                assert calls==0 && wasTrackingVibrate && moves==2 && offset==-140 : "unexpected haptic";
                IllgramFeatures.enabled=false; move(-134); assert calls==0;
                move(-22); move(-119); assert calls==1 && moves==5; break;
            case "failed_haptic_keeps_offset":
                fail=true; move(-122); assert wasTrackingVibrate && calls==1 && offset==-122; break;
            default: throw new AssertionError();
        }
    }
    public static void main(String[] args){new Probe().run(args[0]);}
}
"""
