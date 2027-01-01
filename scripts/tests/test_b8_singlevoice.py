# SPDX-License-Identifier: GPL-2.0-or-later
"""语音单条播放。执行宿主手动点播分支，核对未读、圆视频和音乐入口。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


LAYER = "b8-singlevoice"
SOURCE = "TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java"


def section(src, start, end):
    i = src.index(start)
    return src[i:src.index(end, i)]


class SingleVoiceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        layers["CORE"] = tuple(p for p in layers["CORE"] if p != LAYER)
        cls.before, = tools["patched_sources"](SOURCE)
        layers["CORE"] += (LAYER,)
        cls.after, = tools["patched_sources"](SOURCE)
        cls.jdk = tools["jdk_bin"]()
        work = tempfile.TemporaryDirectory(prefix="illgram-singlevoice-")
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
        self.assertIn("AssertionError: old queue retained", old.stderr)

    def test_switch(self):
        result = self.run_case("toggle")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_round_video_and_failed_playback(self):
        result = self.run_case("round")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_native_queue_and_special_routes_unchanged(self):
        for marker, end in (("public boolean playFirstUnreadVoiceMessage()", "setVoiceMessagesPlaylist("),
                            ("private ArrayList<MessageObject> createVoiceMessagesPlaylist(", "private void alertUserOpenError("),
                            ("public boolean needPlayMessage(ChatMessageCell cell,", "boolean result = MediaController.getInstance().playMessage(messageObject, muted);"),
                            ("} else if (messageObject.isMusic()) {\n                boolean result =", "public void videoTimerReached()")):
            self.assertEqual(section(self.before, marker, end), section(self.after, marker, end))
        self.assertIn("createVoiceMessagesPlaylist(messageObject, true) : null, true", self.after)
        self.assertIn("createVoiceMessagesPlaylist(visibleMessage, false) : null, false", self.after)
        self.assertEqual(self.after.count('IllgramFeatures.on("singlevoice")'), 1)


def probe(src, name):
    code = section(src, "boolean result = MediaController.getInstance().playMessage(messageObject, muted);",
                   "} else if (messageObject.isMusic())")
    return HARNESS.replace("@CLASS@", name).replace("@PLAY@", code.replace("org.telegram.ui.", ""))


HARNESS = """
class @CLASS@ {
    static class IllgramFeatures {
        static boolean enabled;
        static boolean on(String key) { assert key.equals("singlevoice"); return enabled; }
    }
    record MessageObject(boolean voice, boolean round) {
        boolean isVoice(){ return voice; }
        boolean isRoundVideo(){ return round; }
    }
    static class MediaController {
        static MediaController player=new MediaController();
        static MediaController getInstance(){ return player; }
        boolean success=true, muted;
        List<MessageObject> queue;
        int calls;
        boolean playMessage(MessageObject m, boolean muted){ this.muted=muted; return success; }
        void setVoiceMessagesPlaylist(List<MessageObject> list, boolean unread){
            assert !unread;
            calls++;
            queue=list;
        }
    }
    int metrics, builds;
    @CLASS@ messageMetricsView=this;
    void feedPlay(MessageObject m){ metrics++; }
    List<MessageObject> createVoiceMessagesPlaylist(MessageObject m, boolean unread){
        assert !unread;
        builds++;
        return List.of(m, new MessageObject(true,false));
    }
    boolean play(MessageObject messageObject, boolean muted){ @PLAY@ }
    void run(String kind){
        MediaController player=MediaController.getInstance();
        MessageObject voice=new MessageObject(true,false);
        assert play(voice,false) && player.queue.size()==2 && metrics==1;
        IllgramFeatures.enabled=true;
        if(kind.equals("toggle")){
            assert play(voice,false);
            assert player.queue==null && player.calls==2 : "old queue retained";
            assert builds==1 && metrics==2;
            assert play(voice,true) && player.queue==null && player.muted && metrics==2;
            IllgramFeatures.enabled=false;
            assert play(voice,false) && player.queue.size()==2 && builds==2;
        } else {
            MessageObject video=new MessageObject(false,true);
            assert play(video,false) && player.queue.get(0)==video && player.queue.size()==2;
            assert play(new MessageObject(true,true),false) && player.queue.size()==2;
            player.success=false;
            assert !play(voice,false) && player.queue==null && metrics==3;
        }
    }
    public static void main(String[] args){ new @CLASS@().run(args[0]); }
}
"""
