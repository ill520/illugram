# SPDX-License-Identifier: GPL-2.0-or-later
"""静态图片边缘点击、双击和辅助功能。仅执行固定宿主的实际分支，控件、账号与数据均为合成替身。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


class EdgesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        layer = "b8-edges"
        if layer not in layers["CORE"]:
            layers["CORE"] += (layer,)
        ui = "TMessagesProj/src/main/java/org/telegram/ui/"
        viewer, = tools["patched_sources"](ui + "PhotoViewer.java")
        start = viewer.index("public boolean onDown(MotionEvent e)")
        helper = viewer.find("private boolean illgramKeepPhoto()")
        press = viewer[helper if helper >= 0 else start:viewer.index("private void hidePressedDrawables()", start)]
        tap = viewer.index("public boolean onSingleTapConfirmed(MotionEvent e)")
        click = viewer[tap:viewer.index("if (currentMessageObject != null && currentMessageObject.isSponsored())", tap)]
        swipe = viewer.index("if (switchImageAfterAnimation == 1)")
        swiping = viewer[swipe:viewer.index("switchImageAfterAnimation = 0;", swipe)]
        code = PROBE.replace("@PRESS@", press.replace("@Override", "")).replace("@CLICK@", click).replace("@SWIPE@", swiping)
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

    def test_disable_both_edges_and_keep_zoom(self):
        self.run_case("disable_both_edges_and_keep_zoom")

    def test_swipe_and_original_preference(self):
        self.run_case("swipe_and_original_preference")

    def test_video_and_reader(self):
        self.run_case("video_and_reader")

    def test_video_without_message_preserves_edge_navigation(self):
        self.run_case("video_without_message")

    def test_selection_and_toolbar(self):
        self.run_case("selection_and_toolbar")


PROBE = r"""
class IllgramFeatures {
    static boolean enabled;
    static boolean on(String key) {assert key.equals("edges"); return enabled;}
}
class Probe {
    static class MotionEvent {
        float x, y=240;
        MotionEvent(float x){this.x=x;}
        float getX(){return x;} float getY(){return y;}
    }
    static class View {
        static int VISIBLE=0;
        int visibility=8;
        int getVisibility(){return visibility;}
        int getMeasuredWidth(){return 800;}
        boolean hasImageSet(){return true;}
        void invalidate(){}
    }
    static class AndroidUtilities {
        static int statusBarHeight=24;
        static boolean reader;
        static boolean isAccessibilityScreenReaderEnabled(){return reader;}
        static void runOnUIThread(Runnable r){r.run();}
    }
    static class ActionBar {static int getCurrentActionBarHeight(){return 44;}}
    static class SharedConfig {static boolean nextMediaTap=true;}
    static class SystemClock {static long elapsedRealtime(){return 1000;}}
    View checkImageView=new View(), containerView=new View(), leftImage=new View(), rightImage=new View();
    boolean doubleTap, discardTap, isCurrentVideo, centerImageIsVideo, centerImageIsLivePhoto;
    boolean[] drawPressedDrawable=new boolean[2];
    Probe currentMessageObject=this, photoViewerWebView;
    int SELECT_TYPE_STICKER=3, sendPhotoType, lastPhotoSetTime, index;
    boolean isControllable(){return true;}
    boolean isPhoto(){return !isCurrentVideo;}
    boolean isVideo(){return isCurrentVideo;}
    boolean isSponsored(){return false;}
    boolean canDoubleTapSeekVideo(MotionEvent e){return true;}
    int dp(int n){return n;}
    void switchToNextIndex(int add,boolean init){index+=add;}
    @PRESS@
    @CLICK@
        return false;
    }
    void swipe(int switchImageAfterAnimation){@SWIPE@}
    void run(String test){
        MotionEvent left=new MotionEvent(5),right=new MotionEvent(799);
        IllgramFeatures.enabled=true;
        switch(test) {
            case "disable_both_edges_and_keep_zoom":
                for(MotionEvent event:new MotionEvent[]{left,right}){
                    assert !onSingleTapConfirmed(event) && index==0 : "edge flipped photo";
                    assert !onDown(event) && !drawPressedDrawable[0] && !drawPressedDrawable[1];
                    assert canDoubleTap(event);
                }
                IllgramFeatures.enabled=false;
                assert !canDoubleTap(left);
                assert !onDown(left) && drawPressedDrawable[0];
                assert onSingleTapConfirmed(left) && index==-1;
                assert onSingleTapConfirmed(right) && index==0; break;
            case "swipe_and_original_preference":
                swipe(1); assert index==1; swipe(2); assert index==0;
                SharedConfig.nextMediaTap=false;
                assert !onSingleTapConfirmed(right);
                IllgramFeatures.enabled=false; assert !onSingleTapConfirmed(right) && index==0; break;
            case "video_and_reader":
                isCurrentVideo=true;
                assert canDoubleTap(right) && onSingleTapConfirmed(right) && index==1;
                isCurrentVideo=false; centerImageIsLivePhoto=true;
                assert onSingleTapConfirmed(left) && index==0;
                centerImageIsLivePhoto=false; photoViewerWebView=this;
                assert onSingleTapConfirmed(right) && index==1;
                photoViewerWebView=null; AndroidUtilities.reader=true;
                assert onSingleTapConfirmed(left) && index==0;
                AndroidUtilities.reader=false; assert !onSingleTapConfirmed(left) : "edges still active"; break;
            case "video_without_message":
                // 本地无选择模式和网页原生视频只设置中心媒体标记。
                currentMessageObject=null;
                isCurrentVideo=false;
                centerImageIsVideo=true;
                assert onSingleTapConfirmed(right) && index==1 : "video edge blocked";
                assert onSingleTapConfirmed(left) && index==0;
                assert canDoubleTap(right);
                assert !onDown(right) && drawPressedDrawable[1];
                drawPressedDrawable[1]=false;
                centerImageIsVideo=false;
                assert !onSingleTapConfirmed(right) && index==0 : "local photo flipped";
                break;
            case "selection_and_toolbar":
                for(boolean state:new boolean[]{false,true}){
                    IllgramFeatures.enabled=state; checkImageView.visibility=View.VISIBLE;
                    assert !onSingleTapConfirmed(right); checkImageView.visibility=8;
                    right.y=40; assert !onSingleTapConfirmed(right); right.y=250;
                    sendPhotoType=SELECT_TYPE_STICKER; assert !onSingleTapConfirmed(right); sendPhotoType=0;
                    assert !onSingleTapConfirmed(new MotionEvent(400)) && index==0;
                }
                break;
            default: throw new AssertionError();
        }
    }
    public static void main(String[] args){new Probe().run(args[0]);}
}
"""
