# SPDX-License-Identifier: GPL-2.0-or-later
"""从两处抬起开录入口到输入框试听状态。传感器、音频硬件和绘制用合成对象。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def source(media, field):
    def part(text, begin, end):
        pos = text.index(begin)
        return text[pos:text.index(end, pos)]

    def method(text, signature):
        return part(text, signature, "\n    }") + "\n}"

    fixture = runpy.run_path(str(Path(__file__).with_name("test_b8_voicekey.py")))
    identity = part(fixture["PROBE"], "class UserConfig {", "class SharedPreferences {")
    target = fixture["voice_target"](field, "ChatActivityEnterView", "ChatActivity")
    hook = "public boolean illgramBeginRaisedVoice()"
    if hook in field and hook not in target:
        target += method(field, hook)
    recorder = "\n".join(method(media, name) for name in (
        "private void raiseToSpeakUpdated(", "public void startRecordingIfFromSpeaker()", "private Object[] illgramVoiceEvent()"))
    notice = field.split("public void didReceivedNotification(int id, int account, Object... args) {", 1)[1]
    gate = notice.split("if (id == NotificationCenter.aiChatStyleUpdated)", 1)[0]
    # 使用原始通知判断，去掉波形、计时器、动画及视频帧绘制，保留进入录音和试听的调用。
    start = part(notice, "if (id == NotificationCenter.recordStarted) {", "if (audioVideoSendButton != null)")
    start += part(notice[notice.index("if (id == NotificationCenter.recordStarted) {"):],
                  "if (!recordingAudioVideo) {", " else if (recordCircle != null)")
    start += part(notice[notice.index("recordDot.enterAnimation = false;"):],
                  "if (audio) {", "            { // [VOICE-PAUSE-FLICKER]")
    receive = part(notice, "} else if (id == NotificationCenter.audioDidSent) {", "                ArrayList<Bitmap> keyframes")
    receive += part(notice[notice.index("} else if (id == NotificationCenter.audioDidSent) {"):],
                    "updateRecordInterface(RECORD_STATE_PREPARING, true);", "                    TLRPC.TL_message message =")
    receive += part(notice, "updateRecordInterface(RECORD_STATE_PREPARING, !fromDraft);",
                    "if (fromDraft && org.telegram.ui.VoiceLive.") + "} } }"
    switch = part(field, "private Runnable illgramPendingVoiceSwitch;", "    private void illgramVoiceSaveError()")
    ready = method(field, "private void illgramVoicePreviewReady()")
    return (identity + JAVA.replace("@RECORDER@", recorder).replace("@TARGET@", target)
            .replace("@NOTICE@", gate + start + receive).replace("@SWITCH@", switch + ready))


class RaiseVoiceTest(unittest.TestCase):
    def test_raise_to_preview(self):
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        media, field = patched_sources(prefix + "messenger/MediaController.java",
                                       prefix + "ui/Components/ChatActivityEnterView.java")
        with tempfile.TemporaryDirectory(prefix="illgram-raise-") as tmp:
            java = Path(tmp, "MediaController.java")
            java.write_text(source(media, field), encoding="utf-8")
            jdk = jdk_bin()
            subprocess.run([jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none", "-cp", tmp, java],
                           cwd=tmp, check=True, timeout=30)
            subprocess.run([jdk / "java", "-ea", "-cp", tmp, "MediaController"], cwd=tmp, check=True, timeout=15)


JAVA = r"""
class MediaController {
    static MediaController current;
    static MediaController getInstance(){return current;}
    static class NotificationCenter {
        static int recordStarted=1,recordPaused=2,recordResumed=3,audioDidSent=4;
    }
    static class SharedConfig {
        static boolean enabledRaiseTo(boolean speak){return speak;}
    }
    static class TLRPC {static class TL_document {}}
    static class VideoEditedInfo {}
    static class ChatActivity {
        int guid=8;
        long thread=31;
        ChatActivityEnterView input=new ChatActivityEnterView(this);
        ChatActivityEnterView getChatActivityEnterView(){return input;}
        int getClassGuid(){return guid;}
        int getChatMode(){return 0;}
        int getCurrentAccount(){return 1;}
        long getDialogId(){return -100;}
        long getThreadId(){return thread;}
        long getTopicId(){return thread;}
        long getSendMonoForumPeerId(){return 0;}
        Object getThreadMessage(){return null;}
        Object getMessageChatSendParams(){return null;}
        Object getSendMessageSuggestionParams(){return null;}
        boolean isFinished;
        boolean isLastFragment(){return true;}
        boolean isInBubbleMode(){return false;}
        boolean isPaused(){return false;}
    }
    static class ChatActivityEnterView {
        final ChatActivity parentFragment;
        ChatActivityEnterView(ChatActivity page){parentFragment=page;}
        final int RECORD_STATE_ENTER=1,RECORD_STATE_PREPARING=2;
        int currentAccount=1,recordingGuid=8,state;
        long dialog_id=-100,millisecondsRecorded,pausePreviewPendingUntil;
        boolean destroyed,isPaused,recordingAudioVideo,isInVideoMode,illgramVoiceReady,illgramPauseRequested;
        Object recordedAudioPanel;
        TLRPC.TL_document audioToSend;
        VideoEditedInfo videoToSendMessageObject;
        String audioToSendPath,illgramExpectedVoicePath;
        String illgramVoiceRecipient(){return "合成会话";}
        long getSendMonoForumPeerId(){return 0;}
        boolean isInVideoMode(){return isInVideoMode;}
        void illgramInvalidateVoiceSend(){}
        void illgramHideVoiceLabel(){}
        void illgramPauseForReview(){throw new AssertionError();}
        void illgramVoiceSaveError(){throw new AssertionError();}
        void illgramFinishVoiceSwitch(int id){throw new AssertionError();}
        void createRecordAudioPanel(){recordedAudioPanel=new Object();}
        void updateRecordInterface(int next,boolean animated){state=next;}
        void checkSendButton(boolean animated){}
        @TARGET@
        boolean illgramUpdateRetry(){return false;}
        @SWITCH@
        void notice(int id,int account,Object...args){
            @NOTICE@
        }
    }
    ChatActivity raiseChat=new ChatActivity();
    boolean useFrontSpeaker=true,allowStartRecord=true,raiseToEarRecord,ignoreOnPause;
    TLRPC.TL_document recordingAudio;
    int recordingGuid,starts,pauses;
    @RECORDER@
    void startRecording(int account,long dialog,Object reply,Object top,Object story,int guid,boolean manual,
                        Object params,long mono,Object suggestion,long thread){
        assert account==1 && dialog==-100 && thread==31 && guid==8 && !manual;
        starts++;
        recordingGuid=guid;
        recordingAudio=new TLRPC.TL_document();
    }
    void toggleRecordingPause(boolean once){pauses++;}
    void stopRecording(int send,boolean notify,int date,boolean once,long stars){throw new AssertionError();}
    boolean illgramVoiceSaved(int guid,String path){return guid==recordingGuid && "voice.ogg".equals(path);}
    void check(String route,String action){
        current=this;
        UserConfig.owner=77;UserConfig.selectedAccount=1;
        ChatActivityEnterView input=raiseChat.input;
        if(action.startsWith("invalid-")){
            switch(action.substring(8)){
                case "paused" -> input.isPaused=true;
                case "missing" -> raiseChat.input=null;
                case "owner" -> UserConfig.owner=0;
                case "other" -> UserConfig.selectedAccount=0;
                case "guid" -> input.recordingGuid++;
                case "destroyed" -> input.destroyed=true;
                case "preview" -> input.audioToSend=new TLRPC.TL_document();
                case "active" -> input.recordingAudioVideo=true;
                default -> throw new AssertionError(action);
            }
            if(route.equals("speaker"))startRecordingIfFromSpeaker();
            else raiseToSpeakUpdated(true);
            assert starts==0 && !raiseToEarRecord && !ignoreOnPause;
            assert input.illgramVoiceTarget==null;
            return;
        }
        if(action.equals("video")){
            input.notice(NotificationCenter.recordStarted,1,8,false);
            input.notice(NotificationCenter.recordPaused,1,8);
            VideoEditedInfo video=new VideoEditedInfo();
            input.notice(NotificationCenter.audioDidSent,1,8,video,"video.mp4");
            assert input.videoToSendMessageObject==video && input.state==input.RECORD_STATE_PREPARING;
            assert input.illgramVoiceTarget==null && input.audioToSend==null;
            return;
        }
        if(route.equals("speaker"))startRecordingIfFromSpeaker();
        else raiseToSpeakUpdated(true);
        assert starts==1;
        input.notice(NotificationCenter.recordStarted,1,recordingGuid,true);
        assert input.recordingAudioVideo && input.state==input.RECORD_STATE_ENTER;
        if(action.equals("topic"))raiseChat.thread=32;
        if(action.equals("owner"))UserConfig.owner=78;
        if(action.equals("input"))raiseChat.input=new ChatActivityEnterView(raiseChat);
        raiseToSpeakUpdated(false);
        assert pauses==1 && starts==1;
        input.notice(NotificationCenter.recordPaused,1,illgramVoiceEvent());
        input.notice(NotificationCenter.audioDidSent,1,recordingGuid,recordingAudio,"voice.ogg");
        if(action.equals("normal")){
            assert input.audioToSend==recordingAudio && "voice.ogg".equals(input.audioToSendPath)
                && input.state==input.RECORD_STATE_PREPARING && !input.illgramAwaitVoicePreview
                && !input.recordingAudioVideo : "放下后未进入试听";
            assert input.illgramVoiceTargetMatches();
        }else{
            assert input.audioToSend==null && input.recordedAudioPanel==null && input.state!=input.RECORD_STATE_PREPARING
                && raiseChat.input.audioToSend==null : "旧录音被回填";
        }
    }
    public static void main(String[] args){
        int failed=0;
        for(String route:java.util.List.of("raise","speaker")){
            for(String action:java.util.List.of("normal","topic","owner","input","video","invalid-paused",
                    "invalid-missing","invalid-owner","invalid-other","invalid-guid","invalid-destroyed",
                    "invalid-preview","invalid-active")){
                if(action.equals("video") && route.equals("speaker"))continue;
                try{
                    new MediaController().check(route,action);
                    System.out.println("通过 "+route+" / "+action);
                }catch(AssertionError e){
                    System.err.println("失败 "+route+" / "+action);
                    e.printStackTrace();
                    failed++;
                }
            }
        }
        assert failed==0 : failed+" 组未通过";
    }
}
"""
