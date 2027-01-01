# SPDX-License-Identifier: GPL-2.0-or-later
"""音量键调节时不启动视频预览。仅执行固定宿主的实际分支，控件、账号与数据均为合成替身。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


class VolumeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        layer = "b8-volume"
        if layer not in layers["CORE"]:
            layers["CORE"] += (layer,)
        ui = "TMessagesProj/src/main/java/org/telegram/ui/"
        chat, launch = tools["patched_sources"](ui + "ChatActivity.java", ui + "LaunchActivity.java")
        start = chat.index("public boolean maybePlayVisibleVideo() {")
        end = chat.index("\n    }", start) + 6
        route = launch.index("if (event.getAction() == KeyEvent.ACTION_DOWN && (event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP")
        path = launch[route:launch.index("return super.dispatchKeyEvent(event);", route)]
        if path.count(".maybePlayVisibleVideo()") != 2 or "VoIPService.getSharedInstance() != null" not in path:
            raise AssertionError("请复核手机、平板和通话按键分流")
        code = PROBE.replace("@METHOD@", chat[start:end])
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

    def test_preview_and_native_volume(self):
        self.run_case("preview_and_native_volume")

    def test_round_video_and_explicit_play(self):
        self.run_case("round_video_and_explicit_play")

    def test_already_playing_and_once_media(self):
        self.run_case("already_playing_and_once_media")


PROBE = r"""
class IllgramFeatures {
    static boolean enabled;
    static boolean on(String key) {assert key.equals("volume"); return enabled;}
}
class Probe {
    static class View {int getTop(){return 10;}}
    static class MessageObject {
        boolean video=true, round, once;
        Object videoEditedInfo;
        float audioProgress;
        int audioProgressMs;
        boolean isVideo(){return video;}
        boolean isRoundVideo(){return round;}
        boolean isRoundOnce(){return round&&once;}
        boolean isVoiceOnce(){return false;}
    }
    static class ImageReceiver {
        AnimatedFileDrawable animation = new AnimatedFileDrawable();
        AnimatedFileDrawable getAnimation(){return animation;}
        int getImageY(){return 0;} int getImageY2(){return 45;} int getImageHeight(){return 45;}
    }
    static class AnimatedFileDrawable {
        boolean stopped;
        float getCurrentProgress(){return 0.4f;} int getCurrentProgressMs(){return 440;}
        void stop(){stopped=true;}
    }
    static class ChatMessageCell extends View {
        MessageObject message=new MessageObject();
        ImageReceiver image=new ImageReceiver();
        ImageReceiver getPhotoImage(){return image;} MessageObject getMessageObject(){return message;}
    }
    static class MediaController {
        static MediaController mc=new MediaController();
        static MediaController getInstance(){return mc;}
        MessageObject playing;
        int plays, lists;
        MessageObject getPlayingMessageObject(){return playing;}
        boolean isPlayingMessage(MessageObject m){return playing==m;}
        boolean playMessage(MessageObject m){plays++;playing=m;return true;}
        void setVoiceMessagesPlaylist(Object list,boolean b){lists++;}
    }
    static class SharedConfig {static void setNoSoundHintShowed(boolean v){}}
    static class PhotoViewer {
        static boolean isPlayingMessageInPip(MessageObject m){return false;}
        static PhotoViewer getPipInstance(){throw new AssertionError();} void destroyPhotoViewer(){}
    }
    boolean scrollToVideo;
    int hidden;
    Probe chatListView=this, noSoundHintView;
    ChatMessageCell noSoundHintCell=new ChatMessageCell();
    int getChildCount(){return 1;} View getChildAt(int i){return noSoundHintCell;}
    int getMeasuredHeight(){return 160;} boolean isShowing(){return true;}
    void hideHints(boolean v){hidden++;}
    Object createVoiceMessagesPlaylist(MessageObject m,boolean b){return m;}
    @METHOD@
    void run(String test){
        MediaController mc=MediaController.mc;
        MessageObject m=noSoundHintCell.message;
        switch(test){
            case "preview_and_native_volume":
                noSoundHintView=this;
                IllgramFeatures.enabled=true;
                assert !maybePlayVisibleVideo() && mc.plays==0 && hidden==0 : "volume started preview";
                assert !noSoundHintCell.image.animation.stopped && m.audioProgressMs==0;
                IllgramFeatures.enabled=false;
                assert maybePlayVisibleVideo() && mc.plays==1 && hidden==1 && m.audioProgressMs==440;
                assert noSoundHintCell.image.animation.stopped;
                break;
            case "round_video_and_explicit_play":
                m.round=true; m.video=false; IllgramFeatures.enabled=true;
                assert !maybePlayVisibleVideo() && mc.plays==0 && mc.lists==0;
                assert mc.playMessage(m) && !maybePlayVisibleVideo() && mc.playing==m && mc.plays==1;
                mc.playing=null; IllgramFeatures.enabled=false;
                assert maybePlayVisibleVideo() && mc.plays==2 && mc.lists==1; break;
            case "already_playing_and_once_media":
                mc.playing=m; assert !maybePlayVisibleVideo() && mc.plays==0;
                mc.playing=null; m.once=m.round=true; assert !maybePlayVisibleVideo() && hidden==0;
                chatListView=null; assert !maybePlayVisibleVideo(); break;
            default: throw new AssertionError();
        }
    }
    public static void main(String[] args){new Probe().run(args[0]);}
}
"""
