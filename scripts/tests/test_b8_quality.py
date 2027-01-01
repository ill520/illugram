# SPDX-License-Identifier: GPL-2.0-or-later
"""从实际宿主源码提取初始画质、尺寸和压缩选择，使用合成媒体参数离线执行。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


def sources():
    tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
    layers = tools["LAYERS"]
    if "b8-quality" not in layers["CORE"]:
        layers["CORE"] += ("b8-quality",)
    prefix = "TMessagesProj/src/main/java/org/telegram/"
    return tools["jdk_bin"](), tools["patched_sources"](*(prefix + name + ".java" for name in (
        "messenger/MediaController", "messenger/AndroidUtilities", "ui/PhotoViewer", "messenger/SendMessagesHelper")))


def method(text, signature):
    start = text.index(signature)
    end = text.index("\n" + " " * (len(signature) - len(signature.lstrip())) + "}", start)
    return text[start:end] + "\n}"


class QualityTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        jdk, (media, sizes, cls.viewer, cls.sender) = sources()
        tmp = tempfile.TemporaryDirectory(prefix="b8-quality-")
        cls.addClassCleanup(tmp.cleanup)
        cls.root = root = Path(tmp.name)
        probe = PROBE.replace("@PHOTO@", method(media, "        public boolean isHighQuality()"))
        probe = probe.replace("@SIZE@", method(sizes, "    public static int getPhotoSize(boolean highQuality)"))
        probe = probe.replace("@RATE@", method(media, "    public static int makeVideoBitrate("))
        probe = probe.replace("@DIRECT@", method(cls.sender, "    private static VideoEditedInfo createCompressionSettings("))
        probe = probe.replace("@VIEWER@", "\n".join(method(cls.viewer, name) for name in (
            "    private int selectCompression()", "    private void updateCompressionsCount(",
            "    private Size calculateResultVideoSize()")))
        probe = probe.replace("org.telegram.ui.IllgramFeatures", "IllgramFeatures")
        (root / "Probe.java").write_text(probe, encoding="utf-8")
        subprocess.run([jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", tmp.name, "Probe.java"], cwd=root, check=True, timeout=30)
        cls.command = [jdk / "java", "-ea", "-cp", tmp.name, "Probe"]

    def run_probe(self, mode):
        result = subprocess.run([*self.command, mode], cwd=self.root, capture_output=True, text=True, timeout=5)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_photo_explicit_and_default(self):
        self.run_probe("photo")
        self.assertIn("generatePhotoSizes(null, info.path, info.uri, info.highQuality)", self.sender)

    def test_editor_preserves_explicit_choice(self):
        self.run_probe("viewer")
        self.assertIn("selectedCompression = compressQuality == -1 ? selectCompression() : compressQuality;", self.viewer)

    def test_direct_video_and_unsupported_codec(self):
        self.run_probe("direct")
        self.assertIn("info.videoEditedInfo != null ? info.videoEditedInfo : createCompressionSettings(", self.sender)


PROBE = r"""
import java.io.File;
import java.util.Locale;

public class Probe {
    static boolean active;
    static class IllgramFeatures {static boolean on(String key){return active && key.equals("quality");}}
    static class SharedConfig {static boolean photoHighQualityDefault;}
    static class MediaEditState {boolean isVideo; Boolean highQuality; @PHOTO@ }
    static class PhotoEntry extends MediaEditState {}
    static Integer highQualityPhotoSize,photoSize;
    @SIZE@
    static class UserConfig { static int selectedAccount; }
    static class DownloadController {
        static DownloadController getInstance(int account){return new DownloadController();}
        int getMaxVideoBitrate(){return 25;}
    }
    static class SharedPreferences { int getInt(String key,int fallback){return 0;} }
    static class MessagesController {static SharedPreferences getGlobalMainSettings(){return new SharedPreferences();}}
    record Size(int w,int h) {}
    boolean sendPhotoTypeIsGif,sendPhotoTypeIsPollMedia;
    int sendPhotoType,currentAccount,compressionsCount,originalWidth,originalHeight,selectedCompression;
    long originalSize;
    @VIEWER@
    static class MediaController {
        static int getVideoBitrate(String path){return 8_000_000;}
        static int extractRealEncoderBitrate(int w,int h,int rate,boolean ignored){return rate;}
        static int getVideoBitrateWithFactor(float f){return (int)(1_000_000*f);}
        @RATE@
    }
    static class VideoEditedInfo {
        int originalWidth,originalHeight,resultWidth,resultHeight,rotationValue,bitrate,framerate;
        long startTime,endTime,estimatedDuration,originalDuration,estimatedSize,videoOffset;
        String originalPath;
    }
    static class AnimatedFileInfo {
        static final int PARAM_NUM_SUPPORTED_VIDEO_CODEC=0,PARAM_NUM_WIDTH=1,PARAM_NUM_HEIGHT=2,
            PARAM_NUM_BITRATE=3,PARAM_NUM_DURATION=4,PARAM_NUM_VIDEO_FRAME_SIZE=5,
            PARAM_NUM_AUDIO_FRAME_SIZE=6,PARAM_NUM_FRAMERATE=7,PARAM_NUM_ROTATION=8,PARAM_NUM_COUNT=9;
    }
    static class AnimatedFileNative {
        static int w=3840,h=2160,codec=1;
        static void getVideoInfo(String path,int[] p,long offset){p[0]=codec;p[1]=w;p[2]=h;p[4]=10000;p[7]=30;}
    }
    static class BuildVars {static boolean LOGS_ENABLED;}
    static class FileLog {static void d(String msg){}}
    @DIRECT@
    void test(String mode) {
        if(mode.equals("photo")){
            PhotoEntry p=new PhotoEntry();
            assert getPhotoSize(p.isHighQuality())==1280;
            active=true;assert getPhotoSize(p.isHighQuality())==2560;
            assert !SharedConfig.photoHighQualityDefault && p.highQuality==null;
            p.highQuality=false;assert !p.isHighQuality();
            p.highQuality=null;p.isVideo=true;assert !p.isHighQuality();
            assert !new MediaEditState().isHighQuality();
            active=false;p.isVideo=false;assert !p.isHighQuality();
            SharedConfig.photoHighQualityDefault=true;assert p.isHighQuality();
        }else if(mode.equals("viewer")){
            originalWidth=3840;originalHeight=2160;updateCompressionsCount(originalWidth,originalHeight);
            assert selectCompression()==0;
            active=true;selectedCompression=selectCompression();
            assert selectedCompression==3 && calculateResultVideoSize().equals(new Size(1920,1080));
            for(int w:new int[]{320,720,960,1280,1600}){
                originalWidth=w;originalHeight=480;updateCompressionsCount(480,w);
                selectedCompression=selectCompression();
                assert selectedCompression==compressionsCount-1 && calculateResultVideoSize().w()==w;
            }
            sendPhotoType=1;assert selectCompression()==0;
            sendPhotoType=0;sendPhotoTypeIsGif=true;assert selectCompression()==0;
            sendPhotoTypeIsGif=false;active=false;assert selectCompression()==0;
        }else if(mode.equals("direct")){
            assert createCompressionSettings("sample.mp4",0).resultWidth==432;
            active=true;
            VideoEditedInfo video=createCompressionSettings("sample.mp4",0);
            assert video.resultWidth==1920 && video.resultHeight==1080 && video.bitrate>0;
            assert createCompressionSettings("sample.mp4",77).resultWidth==432;
            AnimatedFileNative.w=1080;AnimatedFileNative.h=1920;
            video=createCompressionSettings("sample.mp4",0);
            assert video.resultWidth==1080 && video.resultHeight==1920;
            AnimatedFileNative.w=320;AnimatedFileNative.h=180;
            assert createCompressionSettings("sample.mp4",0).resultWidth==320;
            AnimatedFileNative.codec=0;assert createCompressionSettings("sample.mp4",0)==null;
        }else throw new AssertionError();
    }
    public static void main(String[] args){new Probe().test(args[0]);}
}
"""
