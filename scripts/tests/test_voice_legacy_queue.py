# SPDX-License-Identifier: GPL-2.0-or-later
"""旧引擎连续直接发送。真实开录、停录、交付分支，合成麦克风、编码器与发送端。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def source(media):
    def part(start, end, offset=0):
        pos = media.index(start, offset)
        return media[pos:media.index(end, pos)]

    def method(signature):
        return part(signature, "\n    }") + "\n}\n"

    # 用最长重载执行准入和实际录音队列，不手动替换录音器的当前身份。
    first = media.index("public void startRecording(int currentAccount, long dialogId,")
    last = media.index("public void generateWaveform(", first)
    start = media.rindex("public void startRecording(", first, last)
    methods = (part("private static final class IllgramTake {", "private static final class IllgramSave {")
               + part("private volatile IllgramTake illgramTake;", "public boolean illgramVoiceSaved(")
               + method("private boolean illgramFinishPreviousVoice()")
               + method("private static String illgramParkKey(")
               + media[start:last]
               + method("private File joinRecord(File prevFile,")
               + method("private void stopRecordingInternal(")
               + method("public void stopRecording(final int send,"))
    eof = part("if (sendAfterDone != 3 && sendAfterDone != 4)", "\n                }",
               media.index("private Runnable recordRunnable ="))
    return JAVA.replace("@METHODS@", methods).replace("@EOF@", eof)


class LegacyVoiceQueueTest(unittest.TestCase):
    def test_two_direct_recordings(self):
        media, = patched_sources("TMessagesProj/src/main/java/org/telegram/messenger/MediaController.java")
        with tempfile.TemporaryDirectory(prefix="illgram-legacy-voice-") as tmp:
            java = Path(tmp, "MediaController.java")
            java.write_text(source(media), encoding="utf-8")
            jdk = jdk_bin()
            subprocess.run([jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none", "-cp", tmp, java],
                           cwd=tmp, check=True, timeout=30)
            subprocess.run([jdk / "java", "-ea", "-cp", tmp, "MediaController"], cwd=tmp, check=True, timeout=15)


JAVA = r"""
import java.io.*;
import java.nio.file.*;
import java.util.*;

class MediaController {
    @METHODS@
    static class IllgramSave {boolean busy;}
    Map<String,IllgramSave> illgramParked=new HashMap<>();
    static class MessageObject {}
    static class TL_stories {static class StoryItem {}}
    static class MessageSuggestionParams {}
    static class SendMessageChatArguments {}
    static class TLRPC {
        static class TL_document {
            int dc_id,date,size;
            long id,user_id;
            byte[] file_reference;
            String mime_type;
            List<TL_documentAttributeAudio> attributes=new ArrayList<>();
        }
        static class TL_documentAttributeAudio {
            boolean voice;
            byte[] waveform;
            int flags;
            double duration;
        }
    }
    static class UserConfig {
        static int selectedAccount=1;
        static UserConfig getInstance(int account){assert account==1;return new UserConfig();}
        long getClientUserId(){return 77;}
    }
    static class SharedConfig {
        static int next;
        static long getLastLocalId(){return ++next;}
        static void saveConfig(){}
    }
    static class MediaDataController {
        static MediaDataController getInstance(int account){assert account==1;return new MediaDataController();}
        String illgramVoiceKey(long dialog,long topic){return "p:77:"+dialog+":"+topic;}
        void pushDraftVoiceMessage(long dialog,long topic,Object value,String path){assert value==null && path==null;}
    }
    static class ConnectionsManager {
        static ConnectionsManager getInstance(int account){assert account==1;return new ConnectionsManager();}
        int getCurrentTime(){return 1;}
    }
    static class Jobs extends ArrayDeque<Runnable> {
        void postRunnable(Runnable job){add(job);}
        void postRunnable(Runnable job,long delay){add(job);}
        void cancelRunnable(Runnable job){remove(job);}
        void step(){remove().run();}
        void drain(){int limit=20;while(!isEmpty()){assert --limit>0;step();}}
    }
    static class AndroidUtilities {
        static Jobs ui=new Jobs();
        static void runOnUIThread(Runnable job){ui.add(job);}
    }
    static class NotificationCenter {
        static int recordStarted=1,recordStopped=2,recordStartError=3,audioDidSent=4,audioRecordTooShort=5;
        static List<Integer> events=new ArrayList<>();
        static NotificationCenter getInstance(int account){assert account==1;return new NotificationCenter();}
        void postNotificationName(int id,Object... args){events.add(id);}
    }
    static class SendMessagesHelper {
        static List<String> sent=new ArrayList<>();
        static SendMessagesHelper getInstance(int account){assert account==1;return new SendMessagesHelper();}
        static class SendMessageParams {
            long monoForumPeer,payStars,dialog;
            Object suggestionParams,replyToStoryItem,sendMessageChatArguments;
            String path;
            static SendMessageParams of(TLRPC.TL_document doc,Object ignored,String path,long dialog,Object... rest){
                assert doc.attributes.size()==1 && doc.attributes.get(0).duration==1.25;
                SendMessageParams p=new SendMessageParams();p.dialog=dialog;p.path=path;return p;
            }
        }
        void sendMessage(SendMessageParams p){
            try{sent.add(p.dialog+"/"+Files.readString(Path.of(p.path)));}
            catch(IOException err){throw new AssertionError(err);}
        }
    }
    static class FileLog {
        static void d(String s){}
        static void e(Object error){throw new AssertionError(error);}
    }
    static class BuildVars {static boolean DEBUG_VERSION=false,LOGS_ENABLED=false;}
    static class FileLoader {
        static int MEDIA_DIR_AUDIO=1,MEDIA_DIR_CACHE=2;
        static File getDirectory(int code){return new File(".");}
        static String getAttachFileName(TLRPC.TL_document doc){return doc.id+".ogg";}
    }
    static class AutoDeleteMediaTask {static void lockFile(File f){} static void unlockFile(File f){}}
    static class HapticFeedbackConstants {static int KEYBOARD_TAP,FLAG_IGNORE_GLOBAL_SETTING;}
    void performHapticFeedback(int key,int flag){}
    MediaController feedbackView=this;
    static class MediaRecorder {static class AudioSource {static int DEFAULT;}}
    static class AudioFormat {static int CHANNEL_IN_MONO,ENCODING_PCM_16BIT;}
    static class AudioRecord {
        AudioRecord(int... params){}
        boolean stopped;
        void startRecording(){}
        void stop(){stopped=true;}
        void release(){assert stopped;}
    }
    boolean audioRecorderV2Active,audioRecorderPaused,manualRecording,raiseToEarRecord,ignoreOnPause;
    boolean sendAfterDoneNotify,sendAfterDoneOnce;
    long recordDialogId,recordTopicId,recordMonoForumPeerId,recordStartTime,recordTimeCount,samplesCount,sendAfterDonePayStars;
    int recordingGuid,recordingCurrentAccount,sampleRate=48000,recordBufferSize=1280,writtenFrame,sendAfterDone,sendAfterDoneScheduleDate;
    File recordingPrevAudioFile,recordingAudioFile;
    String recordingDraftPath;
    AudioRecord audioRecorder;
    TLRPC.TL_document recordingAudio;
    MessageObject playingMessageObject,recordReplyingMsg,recordReplyingTopMsg;
    MessageSuggestionParams recordMonoForumSuggestionParams;
    TL_stories.StoryItem recordReplyingStory;
    SendMessageChatArguments recordSendMessageChatArguments;
    Runnable recordStartRunnable;
    java.nio.ByteBuffer fileBuffer=java.nio.ByteBuffer.allocate(16);
    Jobs recordQueue=new Jobs(),fileEncodingQueue=new Jobs(),ui=AndroidUtilities.ui;
    Runnable recordRunnable=this::readMicrophone;
    void readMicrophone(){
        if(!audioRecorder.stopped){recordQueue.postRunnable(recordRunnable);return;}
        @EOF@
    }
    boolean shouldUseAudioRecorderV2(int account){return false;}
    boolean releaseAudioRecorderV2ForNewRecording(){throw new AssertionError();}
    void startRecordingV2(Object... args){throw new AssertionError();}
    void stopRecordingV2(Object... args){throw new AssertionError();}
    void illgramLegacyPreview(Object... args){throw new AssertionError();}
    boolean illgramConfirmVoiceSwitch(int guid,String path){throw new AssertionError();}
    boolean isPlayingMessage(Object msg){return false;}
    boolean isMessagePaused(){return false;}
    void requestRecordAudioFocus(boolean on){}
    void setBluetoothScoOn(boolean on){}
    byte[] getWaveform(String path){return null;}
    boolean joinOpusFiles(String a,String b,String c){throw new AssertionError();}
    int starts,stops;
    int startRecord(String path,int rate) throws IOException {
        Files.writeString(Path.of(path),"录音"+(++starts));
        return 1;
    }
    void stopRecord(){stops++;}
    void start(long dialog){
        startRecording(1,dialog,null,null,null,dialog==-100?8:9,true,null,0,null,false,31);
    }
    void finish(){
        assert audioRecorder!=null;
        recordTimeCount=1250;
        stopRecording(1,true,0,false,0);
        recordQueue.drain();
        ui.drain();
        assert audioRecorder==null && fileEncodingQueue.size()==1;
    }
    void check(String when,long second){
        var sent=SendMessagesHelper.sent;
        var events=NotificationCenter.events;
        sent.clear();events.clear();
        start(-100);
        recordQueue.step();ui.drain();
        assert starts==1 && events.equals(List.of(NotificationCenter.recordStarted));
        if(when.equals("active")){
            start(second);ui.drain();
            assert events.contains(NotificationCenter.recordStartError) && starts==1;
        }
        finish();
        if(!when.equals("beforeWorker"))fileEncodingQueue.step();
        if(!when.equals("beforeUI"))ui.drain();
        start(second);
        fileEncodingQueue.drain();
        ui.drain();
        assert stops==1 && sent.equals(List.of("-100/录音1"))
            : "第一条未完整交付，停止编码次数="+stops+"，发送="+sent+"，事件="+events;
        if(recordQueue.isEmpty()){
            assert events.contains(NotificationCenter.recordStartError) : "第二次开录被静默拒绝";
            start(second);
        }
        recordQueue.step();ui.drain();
        assert starts==2;
        finish();fileEncodingQueue.drain();ui.drain();
        assert stops==2 && sent.equals(List.of("-100/录音1",second+"/录音2")) : sent;
        assert Collections.frequency(events,NotificationCenter.audioDidSent)==2;
    }
    public static void main(String[] args){
        int failures=0;
        for(String when:List.of("beforeWorker","beforeUI","normal","active")){
            for(long second:new long[]{-100,-200}){
                AndroidUtilities.ui=new Jobs();
                try{
                    new MediaController().check(when,second);
                    System.out.println("通过 "+when+" / "+second);
                }catch(AssertionError error){
                    System.err.println("失败 "+when+" / "+second);
                    error.printStackTrace();
                    failures++;
                }
            }
        }
        assert failures==0 : failures+" 组未通过";
    }
}
"""
