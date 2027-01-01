# SPDX-License-Identifier: GPL-2.0-or-later
"""频道上滑。回放实际拖动、松手和延迟跳转的条件及偏移清理。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


LAYER = "b8-swipe"
SOURCE = "TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java"


def section(src, start, end):
    i = src.index(start)
    return src[i:src.index(end, i)]


class SwipeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        layers["CORE"] = tuple(p for p in layers["CORE"] if p != LAYER)
        cls.before, = tools["patched_sources"](SOURCE)
        layers["CORE"] += (LAYER,)
        cls.after, = tools["patched_sources"](SOURCE)
        cls.jdk = tools["jdk_bin"]()
        work = tempfile.TemporaryDirectory(prefix="illgram-swipe-")
        cls.addClassCleanup(work.cleanup)
        cls.root = Path(work.name)
        java = cls.root / "Probe.java"
        java.write_text("import java.util.*;\n" + probe(cls.before, "Before") + probe(cls.after, "After"),
                        encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-cp", cls.root, "-d", cls.root, java], check=True, timeout=30)

    def run_case(self, case, name="After"):
        return subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, name, case],
                              capture_output=True, text=True, timeout=10)

    def test_without_layer(self):
        old = self.run_case("toggle", "Before")
        self.assertNotEqual(old.returncode, 0)
        self.assertIn("AssertionError: channel advanced", old.stderr)

    def test_switch(self):
        result = self.run_case("toggle")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_release_cancel_and_delayed_navigation(self):
        result = self.run_case("release")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_topics_and_native_restrictions(self):
        result = self.run_case("scope")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_draw_and_resume(self):
        self.assertIn("if (pullingDownOffset != 0 && !illgramCancelChannelPull())", self.after)
        self.assertIn("if (pullingDownOffset != 0 && !isInPreviewMode()", self.after)
        self.assertIn("if (pullingDownDrawable != null && pullingDownDrawable.needDrawBottomPanel())", self.after)
        self.assertIn("pullingDownDrawable.runOnAnimationFinish(() -> {\n                                animateToNextChat();", self.after)


def probe(src, name):
    drag = section(src, "final boolean allowPullingDownScroll =", "                    if (pullingDownOffset == 0")
    release = section(src, "if (pullingDownOffset != 0 && (e.getAction()", "                    float progress")
    jump = section(src, "private void animateToNextChat()", "        if (isTopic) {")
    helper = "private boolean illgramCancelChannelPull()"
    reset = section(src, helper, "private void animateToNextChat()") if helper in src else ""
    return (HARNESS.replace("@CLASS@", name).replace("@DRAG@", drag)
            .replace("@RELEASE@", release).replace("@JUMP@", jump)
            .replace("@RESET@", reset.replace("org.telegram.ui.", "")))


HARNESS = """
class @CLASS@ {
    static class IllgramFeatures {
        static boolean enabled;
        static boolean on(String key){ assert key.equals("swipe"); return enabled; }
    }
    static class ChatObject {
        boolean channel=true, megagroup;
        static boolean isChannel(ChatObject c){return c!=null && c.channel;}
    }
    static class UserObject { static boolean isBotForum(boolean user){ return user; } }
    static class MotionEvent {
        static final int ACTION_UP=1,ACTION_CANCEL=3;
        int action;
        int getAction(){return action;}
    }
    static class View { static final int OVER_SCROLL_ALWAYS=0; }
    static class RecyclerView {
        static final int SCROLL_STATE_DRAGGING=1;
        int state=1,overscroll=-1,draw;
        boolean fast,multi;
        int getScrollState(){return state;}
        boolean isFastScrollAnimationRunning(){return fast;}
        boolean isMultiselect(){return multi;}
        void setOverScrollMode(int m){overscroll=m;}
        void invalidate(){draw++;}
    }
    static class Animator {
        boolean removed, cancelled, detached, reset;
        float value;
        void removeAllListeners(){removed=true;}
        void cancel(){assert removed; cancelled=true;}
        float getFloatValue(){return value;}
        void setValue(boolean v,boolean animated){assert !v && !animated; value=0;}
        void reset(){reset=true;}
        void onDetach(){detached=true;}
    }
    Animator pullingDownBackAnimator,pullingDownDrawable,animatorPullingDownContainerVisibility=new Animator();
    ChatObject currentChat=new ChatObject();
    RecyclerView chatListView=new RecyclerView();
    boolean currentUser,isTopic,poll,selected,report;
    int chatMode, jumps;
    int MODE_SAVED=1,MODE_WELCOME_MESSAGES=2,MODE_SCHEDULED=3;
    float pullingDownOffset;
    boolean isInPollAddOptionMode(){return poll;}
    boolean hasSelectedMessages(){return selected;}
    boolean isReport(){return report;}
    @RESET@
    @JUMP@ jumps++; }
    boolean drag(int dy,int scrolled){ @DRAG@ return true; } return false; }
    boolean release(MotionEvent e){ @RELEASE@ return true; } return false; }
    void run(String kind){
        assert drag(30,0);
        IllgramFeatures.enabled=true;
        if(kind.equals("toggle")){
            assert !drag(30,0):"channel advanced";
            assert pullingDownOffset==0 && chatListView.draw==0;
            IllgramFeatures.enabled=false;
            assert drag(30,0);
        } else if(kind.equals("release")){
            for(int action:new int[]{1,3,9}){
                Animator old=pullingDownBackAnimator=new Animator(),draw=pullingDownDrawable=new Animator();
                pullingDownOffset=120;
                animatorPullingDownContainerVisibility.value=1;
                MotionEvent e=new MotionEvent(); e.action=action;
                if(action==9) animateToNextChat(); else assert !release(e);
                assert jumps==0 && old.cancelled && draw.detached && draw.reset;
                assert pullingDownOffset==0 && animatorPullingDownContainerVisibility.value==0;
                assert pullingDownDrawable==null && chatListView.overscroll==0;
                animateToNextChat();
                assert jumps==0;
            }
            IllgramFeatures.enabled=false;
            pullingDownDrawable=new Animator();
            animateToNextChat();
            assert jumps==1;
        } else {
            currentChat.megagroup=true;
            assert !drag(30,0);
            isTopic=true;
            assert drag(30,0);
            pullingDownDrawable=new Animator();
            animateToNextChat();
            assert jumps==1;
            currentUser=true; assert !drag(30,0); currentUser=false;
            for (int mode=1;mode<=3;mode++){chatMode=mode; assert !drag(30,0);}
            chatMode=0;
            assert !drag(30,2) && !drag(-10,0);
            poll=true; assert !drag(30,0); poll=false;
            report=true; assert !drag(30,0); report=false;
            selected=true; assert !drag(30,0); selected=false;
            chatListView.state=0; assert !drag(30,0); chatListView.state=1;
            chatListView.multi=true; assert !drag(30,0); chatListView.multi=false;
            chatListView.fast=true; assert !drag(30,0);
        }
    }
    public static void main(String[] args){new @CLASS@().run(args[0]);}
}
"""
