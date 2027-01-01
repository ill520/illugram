# SPDX-License-Identifier: GPL-2.0-or-later
"""复用真实通话代码，离线用合成设备、账号、日志和延迟回调检查发送边界。"""
import os
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest

HERE = Path(__file__).resolve().parent
TOOLS = runpy.run_path(str(HERE / "mercury_sources.py"))
STACK = TOOLS["LAYERS"]
JAVA = "TMessagesProj/src/main/java/org/telegram/"
VOIP = JAVA + "messenger/voip/"
AUDIO = "TMessagesProj_Modules/webrtc/src/main/java/org/webrtc/audio/"
JNI = "TMessagesProj/jni/voip/org_telegram_messenger_voip_Instance.cpp"
HELPER = JAVA + "ui/Components/voip/VoIPHelper.java"


def extra_sources():
    """WebRTC 独立模块与补丁新增类不在 patched_sources 支持的固定文件范围内。"""
    host = Path(os.getenv("FLUXGRAM_TEST_HOST") or HERE.parents[3] / "host").resolve()
    env = dict(os.environ, GIT_ALLOW_PROTOCOL="", GIT_NO_LAZY_FETCH="1", GIT_TERMINAL_PROMPT="0")
    for key in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE"):
        env.pop(key, None)
    objects = host.parent.parent / "host/.git/objects"
    if objects.is_dir():
        env.setdefault("GIT_ALTERNATE_OBJECT_DIRECTORIES", str(objects))
    paths = [AUDIO + "WebRtcAudioUtils.java", AUDIO + "WebRtcAudioRecord.java", JAVA + "tgnet/DevicePrivacy.java"]
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp).resolve()
        env["GIT_CEILING_DIRECTORIES"] = str(root.parent)
        for name in paths[:2]:
            (root / name).parent.mkdir(parents=True, exist_ok=True)
            (root / name).write_bytes(subprocess.check_output(
                ["git", "-C", host, "show", STACK["PIN"] + ":" + name], env=env))
        subprocess.run(["git", "apply", "--whitespace=error-all", *("--include=" + name for name in paths),
                        *(STACK["LAYERS"] / (name + ".patch") for name in STACK["BASE"] + STACK["CORE"])],
                       env=env, cwd=root, check=True)
        return tuple((root / path).read_text() for path in paths)


def between(source, start, end):
    return source.split(start, 1)[1].split(end, 1)[0]


class CallPrivacyTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.jni, cls.helper, video, debug = TOOLS["patched_sources"](
            JNI, HELPER, VOIP + "VideoCapturerDevice.java", VOIP + "VoIPDebugToSend.java")
        audio, record, privacy = extra_sources()
        cls.work = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.work.cleanup)
        root = Path(cls.work.name)
        # 保留真实设备规则的包名和导入，编译结果只写入本次探针目录。
        policy = HERE.parents[1] / "core/src/org/fluxgram/core/DevicePolicy.java"
        for name, source in (("DevicePrivacy", privacy), ("VoIPDebugToSend", debug)):
            source = re.sub(r"^(?:package .*|import (?!java\.|org\.fluxgram\.core\.DevicePolicy;).*)$",
                            "", source, flags=re.M)
            (root / (name + ".java")).write_text(source.replace("getStringFromFile(", "VoIPService.getStringFromFile("))
        # 显示评分页与点击提交之间、发送与回调之间分别允许切号或换人。
        rating = cls.helper.split("public static void showRateAlert(final Context", 1)[1]
        parts = {
            "@CAMERA@": between(video, "public VideoCapturerDevice(boolean screencast) {", "AndroidUtilities.runOnUIThread"),
            "@AUDIO@": between(audio, "public static boolean runningOnEmulator() {", "public static String deviceTypeToString").split("}", 1)[1],
            "@ERROR@": between(record, "private void reportWebRtcAudioRecordError(String errorMessage) {", "if (errorCallback"),
            "@DIRECT@": between(cls.helper, "public static void sendCallRating", "public static void showRateAlert"),
            "@OPEN@": between(rating, "boolean userInitiative) {", "final int[] page"),
            "@SUBMIT@": between(rating, "if (rating >= 4 || page[0] == 1) {", "\n\t\t\t} else {"),
            "@LOG_OPTION@": "\n".join(line for line in rating.splitlines() if "final boolean[] includeLogs" in line),
        }
        probe = PROBE
        for key, value in parts.items():
            probe = probe.replace(key, value)
        (root / "Probe.java").write_text(probe.replace("org.fluxgram.ui.UiText.", "UiText."))
        cls.jdk = TOOLS["jdk_bin"]()
        subprocess.run([cls.jdk / "javac", "-J-Xmx96m", "-proc:none", "-encoding", "UTF-8", "-d", root, policy,
                        "DevicePrivacy.java", "VoIPDebugToSend.java", "Probe.java"], cwd=root, check=True, timeout=30)

    def probe(self, case):
        for mode in ("默认", "随机"):
            with self.subTest(mode=mode):
                result = subprocess.run([self.jdk / "java", "-ea", "-Xmx48m", "Probe", case, mode],
                                        cwd=self.work.name, capture_output=True, text=True, timeout=10)
                self.assertEqual(0, result.returncode, result.stderr)

    def test_native_final_state(self):
        method = "jobject asJavaFinalState" + between(self.jni, "jobject asJavaFinalState", "\n}") + "\n}"
        target = Path(self.work.name) / "native"
        subprocess.run(["c++", "-std=c++17", "-x", "c++", "-", "-o", target], input=NATIVE.replace("@METHOD@", method),
                       text=True, check=True, timeout=30)
        result = subprocess.run([target], cwd=self.work.name, text=True, capture_output=True, timeout=5)
        self.assertEqual("", result.stdout, "原生结束回调携带原始日志")
        self.assertEqual(0, result.returncode, "持久状态、流量或评分标志变化")

    def test_camera_preview(self):
        self.probe("camera")

    def test_record_error(self):
        self.probe("audio")

    def test_debug_and_legacy_files(self):
        self.probe("debug")

    def test_rating_without_attachments(self):
        self.probe("rating")

    def test_rating_owner(self):
        self.probe("owner")

    def test_no_log_controls(self):
        rating = between(self.helper, "public static void showRateAlert(final Context", "public static void showCallDebugSettings")
        self.assertIsNone(re.search(r"CallReportIncludeLogs|CallReportLogsExplain|Send log|prepareSendingDocument|"
                                    r"getLogFile\(|EXTRA_STREAM|CallReportSent|includeLogs", rating))


NATIVE = r"""
#include <string>
#include <iostream>
using jobject = int;
using jbyteArray = int;
using jstring = std::string;
using jboolean = bool;
int FinalStateClass, FinalStateInitMethod;
struct FinalState {
    struct { int value = 71; } persistentState;
    std::string debugLog = "SYNTH_MODEL SYNTH_VENDOR SYNTH_HW SYNTH_OS";
    int trafficStats = 92;
    bool isRatingSuggested = true;
};
struct JNIEnv {
    jstring NewStringUTF(const char* text) { return text; }
    int NewObject(int,int,int state,jstring debug,int traffic,bool rating) {
        std::cout << debug;
        return state != 71 || traffic != 92 || !rating;
    }
};
int copyVectorToJavaByteArray(JNIEnv*,int n) { return n; }
int asJavaTrafficStats(JNIEnv*,int n) { return n; }
@METHOD@
int main() { JNIEnv env; return asJavaFinalState(&env, FinalState{}); }
"""


PROBE = """
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;
class AtomicFile {
    File f;
    AtomicFile(File f) { this.f = f; }
    FileInputStream openRead() throws IOException { return new FileInputStream(f); }
    FileOutputStream startWrite() throws IOException { return new FileOutputStream(f); }
    void finishWrite(FileOutputStream s) throws IOException { s.close(); }
    void failWrite(FileOutputStream s) { throw new AssertionError(); }
}
class ApplicationLoader {
    static ApplicationLoader applicationContext = new ApplicationLoader();
    File getNoBackupFilesDir() { return new File("."); }
}
class AccountRoute {
    static void logout(int slot) { throw new AssertionError("通话测试不应触发账号退出"); }
}
class UserConfig {
    static int selectedAccount = 8;
    static long owner;
    static UserConfig getInstance(int slot) { assert slot == 2; return new UserConfig(); }
    long getClientUserId() { return owner; }
    boolean isClientActivated() { return owner != 0; }
}
class Build {
    static String MANUFACTURER="SYNTH_VENDOR", MODEL="SYNTH_MODEL", HARDWARE="SYNTH_HW",
                  BRAND="SYNTH_BRAND", DEVICE="SYNTH_DEVICE", ID="SYNTH_ID", PRODUCT="SYNTH_PRODUCT";
    static class VERSION { static int SDK_INT=35; static String RELEASE="SYNTH_OS"; }
}
class Logging {
    static String logs="";
    enum Severity { LS_VERBOSE }
    static void enableLogToDebugOutput(Severity level) {}
    static void d(String tag, String msg) { logs += msg; }
    static void e(String tag, String msg) { logs += msg; }
}
class Context {}
class AudioManager {}
class WebRtcAudioUtils {
    static void logAudioStateBasic(Object... args) {}
    static void logAudioStateVolume(Object... args) {}
    static void logAudioDeviceInfo(Object... args) {}
    @AUDIO@
}
class Instance { static class FinalState { String debugLog; } }
class VoIPHelper { static String getLogFilePath(String s, boolean b) { return "123_stats.log"; } }
class VoIPService { static String getStringFromFile(String s) throws IOException { return Files.readString(Path.of(s)); } }
class TextUtils {
    static boolean isEmpty(String s) { return s == null || s.isEmpty(); }
    static String join(String s, List<String> tags) { return String.join(s,tags); }
}
class TLRPC {
    static class TL_inputAppEvent { Object data; long time, peer; String type; }
    static class TL_jsonNull {}
    static class TL_dataJSON { String data; }
    static class TL_inputPhoneCall { long id,access_hash; }
    static class TL_boolFalse {}
    static class TL_updates {}
}
class TL_phone {
    static class saveCallDebug { TLRPC.TL_dataJSON debug; TLRPC.TL_inputPhoneCall peer; }
    static class saveCallLog { Object file; TLRPC.TL_inputPhoneCall peer; }
    static class setCallRating { int rating; String comment; boolean user_initiative; TLRPC.TL_inputPhoneCall peer; }
}
class ConnectionsManager {
    static int reports, ratings;
    static TL_phone.setCallRating last;
    static BiConsumer<Object,Object> reply;
    static void native_setPrivateProfile(int s,String model,String system) {}
    static ConnectionsManager getInstance(int slot) { assert slot == 2; return new ConnectionsManager(); }
    void sendRequest(Object request, BiConsumer<Object,Object> cb) {
        if (request instanceof TL_phone.setCallRating r) { ratings++; last=r; reply=cb; }
        else { reports++; if (cb != null) cb.accept(new TLRPC.TL_boolFalse(),null); }
    }
}
class MessagesController {
    static int updated;
    static MessagesController getInstance(int slot) { updated=slot; return new MessagesController(); }
    void processUpdates(Object updates, boolean b) {}
}
class BuildVars { static boolean LOGS_ENABLED=true; }
class FileLog { static void d(String s) {} }
class Utilities { static Utilities searchQueue=new Utilities(); void postRunnable(Runnable r) { r.run(); } }
class AndroidUtilities {
    static boolean gzip(File src,File dst) { return src.exists(); }
    static void runOnUIThread(Runnable r) { r.run(); }
}
class FileLoader {
    static int uploads;
    static FileLoader getInstance(int a) { return new FileLoader(); }
    void uploadFile(String path, Consumer<Object> cb) { uploads++; cb.accept(new Object()); }
}
class AccountInstance { static AccountInstance getInstance(int n) { return new AccountInstance(); } }
class SendMessagesHelper { static int attachments; static void prepareSendingDocument(Object... args) { attachments++; } }
class UiText {
    static boolean zh;
    static String pick(String cn,String en) { return zh ? cn : en; }
}
class Toast {
    static int LENGTH_LONG;
    static String message;
    static Toast makeText(Object context,String text,int length) { message=text; return new Toast(); }
    void show() { Probe.events+="提示"; }
}
class LocaleController { static String getString(int n) { return ""; } }
class R { static class string { static int CallReportSent; } }
class CheckBoxCell { boolean isChecked() { return true; } String getTag() { return "echo"; } }
class Probe {
    static void camera() { @CAMERA@ }
    static void audio(String errorMessage) {
        String TAG="record"; Context context=null; AudioManager audioManager=null;
        @ERROR@
    }
    static int VOIP_SUPPORT_ID;
    static Object context;
    static File getLogFile(long id) { return new File(id+".log"); }
    static int stars;
    static Probe bar=new Probe(), problemsWrap=bar, commentBox=bar, alert=bar;
    int getRating() { return stars; }
    int getChildCount() { return stars < 4 ? 1 : 0; }
    Object getChildAt(int i) { return new CheckBoxCell(); }
    String getText() { return "ok"; }
    static String events;
    void dismiss() { events+="关闭"; }
    public static void sendCallRating@DIRECT@
    static void click(long next) {
        final int account=2;
        final long callID=123, accessHash=456;
        final boolean userInitiative=true;
        @OPEN@
        @LOG_OPTION@
        UserConfig.owner=next;
        int rating=stars;
        @SUBMIT@
    }
    static void score(boolean direct, long before, long after) {
        UserConfig.owner=21;
        UserConfig.selectedAccount=8;
        events="";
        ConnectionsManager.ratings=MessagesController.updated=0;
        if (direct) sendCallRating(123,456,2,stars); else click(before);
        if (before != 21) {
            assert ConnectionsManager.ratings==0 : "换人后发出旧评分";
            assert events.equals("提示关闭") : "换人后未先提示再关闭";
            assert Toast.message.contains(UiText.zh ? "评分未发送" : "Rating not sent");
            return;
        }
        assert ConnectionsManager.ratings==1;
        var r=ConnectionsManager.last;
        assert r.rating==stars && r.peer.id==123 && r.peer.access_hash==456 && r.user_initiative!=direct;
        UserConfig.selectedAccount=9;
        UserConfig.owner=after;
        ConnectionsManager.reply.accept(new TLRPC.TL_updates(),null);
        assert SendMessagesHelper.attachments==0 : "评分发出旧日志附件";
        assert MessagesController.updated==(after==21 ? 2 : 0) : "更新交给槽位 "+MessagesController.updated;
        assert r.comment.equals(direct || stars==5 ? "" : stars<4 ? "ok #echo" : "ok");
    }
    public static void main(String[] args) throws Exception {
        boolean random=args[1].equals("随机");
        assert DevicePrivacy.setRandomBeforeLogin(2,random);
        assert DevicePrivacy.isRandom(2)==random;
        assert DevicePrivacy.profile(2).model.equals("Android")!=random;
        String raw="SYNTH_VENDOR SYNTH_MODEL SYNTH_HW SYNTH_OS";
        for (String file : List.of("123.log","123_stats.log","123.log.gzip")) Files.writeString(Path.of(file),raw);
        switch (args[0]) {
            case "camera" -> camera();
            case "audio" -> audio("ERROR_INVALID_OPERATION");
            case "debug" -> {
                for (boolean need : new boolean[]{false,true}) for (String log : List.of(raw,"")) {
                    var state=new Instance.FinalState(); state.debugLog=log;
                    var debug=new VoIPDebugToSend(2);
                    debug.push(123,456,state,"123.log");
                    debug.done(123,need);
                }
                assert ConnectionsManager.reports==0 && FileLoader.uploads==0 :
                    "诊断请求="+ConnectionsManager.reports+" 文件上传="+FileLoader.uploads;
            }
            case "rating" -> { for (stars=1; stars<=5; stars++) score(false,21,21); }
            case "owner" -> {
                stars=4;
                for (boolean zh : new boolean[]{true,false}) {
                    UiText.zh=zh;
                    for (long id : new long[]{21,0,32}) {
                        score(true,21,id); score(false,21,id); score(false,id,21);
                    }
                }
            }
            default -> throw new AssertionError();
        }
        assert !Logging.logs.contains("SYNTH_") : Logging.logs;
    }
}
"""
