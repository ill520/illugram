# SPDX-License-Identifier: GPL-2.0-or-later
"""语音重试、明确丢弃与拒绝开录。执行宿主写盘和回调，录音器、消息与界面依赖为合成数据。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


def part(text, start, end):
    pos = text.index(start)
    return text[pos:text.index(end, pos)]


def source(root, data, media, entry):
    disk = runpy.run_path(str(root / "test_voice_missing_file.py"))
    fixture = runpy.run_path(str(root / "test_b8_voicekey.py"))
    java = disk["probe_source"](data, media).split(" void check(String scenario, boolean copy)")[0]
    support = fixture["RECOVERY"].split(" void life(String test)")[0]
    reset = part(media, "    private void resetAudioRecorderV2State() {", "\n    }").split("{", 1)[1]
    support = support.replace("@RESET_ENGINE@", reset)
    support += part(media, "    private void illgramDetachVoiceEngine(", "    private static final class IllgramTake {")
    field = part(fixture["DISK"], " class Field {", " static class Audio {")
    field = field.replace("@TARGET@", fixture["voice_target"](entry, "Field", "Field"))
    field = field.replace("@SWITCH@", part(entry, "    private Runnable illgramPendingVoiceSwitch;",
                                           "    private void saveVoiceDraftRegion()"))
    field = field.replace("@PAUSE@", part(entry.split("id == NotificationCenter.recordPaused) {", 1)[1],
                                          "recordingAudioVideo = false;", "            videoToSendMessageObject = null;"))
    notice = part(entry.split("id == NotificationCenter.recordStartError ||", 1)[1],
                  "int guid = (Integer) args[0];", "            pausePreviewPendingUntil = 0;")
    field = field.replace("   void choose(){", "   void notice(int id,int account,Object...args){" + notice
                          + "}\n   void choose(){")
    guard = part(media[media.index("    public void startRecording(int currentAccount, long dialogId,"):],
                 "        if (!take.valid() || illgramParked.containsKey(", "        boolean paused = false;")
    java = java.replace('void postNotificationName(int event,int id,String cause){assert cause.equals("illgramVoiceSave");errors++;error.run();}',
                        """static MediaController.Field listener;
 void postNotificationName(int id,Object...args){errors++;listener.notice(id,1,args);}""")
    java = java.replace("class BulletinFactory {\n static int warnings;", "class BulletinFactory {\n static String last; static int warnings;")
    java = java.replace('assert message.contains("重试");return this;', 'last=message;assert message.contains("重试");return this;')
    return java + support + field + CASES.replace("@GUARD@", guard)


class VoiceRecoveryActionsTest(unittest.TestCase):
    def test_temporary_recordings(self):
        root = Path(__file__).resolve().parent
        if not (root / "mercury_sources.py").is_file():
            root = Path("scripts/tests") if Path("scripts/tests").is_dir() else Path("Fluxgram/scripts/tests")
        tools = runpy.run_path(str(root / "mercury_sources.py"))
        src = tools["patched_sources"](*("TMessagesProj/src/main/java/org/telegram/" + name + ".java"
            for name in ("messenger/MediaDataController", "messenger/MediaController", "ui/Components/ChatActivityEnterView")))
        jdk = tools["jdk_bin"]()
        with tempfile.TemporaryDirectory(prefix="illgram-voice-actions-") as tmp:
            java = Path(tmp) / "MediaController.java"
            java.write_text(source(root, *src))
            subprocess.run([jdk/"javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                            "-cp", tmp, java], check=True, cwd=tmp, timeout=30)
            subprocess.run([jdk/"java", "-ea", "-cp", tmp, "MediaController"], check=True, cwd=tmp, timeout=30)


CASES = r"""
 Object audioRecorder, recordStartRunnable;
 void reject(IllgramTake take,int guid){
   int currentAccount=1;
   recordStartRunnable=new Object();
   @GUARD@
   throw new AssertionError("没有拒绝并发开录");
 }
 boolean discard(Object ticket)throws Exception{
   // 旧版本没有此入口，仍先实际完成保存失败、页面离开和暂存，再报告不可丢弃。
   try{
     return (Boolean)MediaController.class.getMethod("illgramDiscardParkedVoice",int.class,long.class,long.class,
         long.class,Object.class).invoke(this,1,-100L,31L,0L,ticket);
   }catch(NoSuchMethodException absent){
     throw new AssertionError("未保存的录音没有丢弃入口");
   }
 }
 void run(String mode,boolean copy)throws Exception{
   current=this;
   Path dir=Files.createDirectory(Path.of(mode+(copy?"-copy":"-join")));
   File old=create(dir.resolve("old.ogg").toString(),"OLD");
   File part=create(dir.resolve("part.ogg").toString(),"PART");
   IllgramTake take=begin();
   take.committed=old.getPath();
   store.pushDraftVoiceMessage(-100,31,MediaDataController.DraftVoice.of(this,old.getPath(),false,.2f,.8f));
   String snapshot=store.getDraftVoice(-100,31).toString();
   Field input=new Field();
   input.illgramBeginVoice();
   NotificationCenter.listener=input;
   if(mode.equals("blocked")){
     reject(take,7);drain();assert BulletinFactory.warnings==0;
     reject(take,8);drain();
     assert BulletinFactory.warnings==1 && BulletinFactory.last.contains("无法开始录音"):"开录被拒未解释";
     indexed(old);return;
   }
   recordingAudioFile=part;recordingPrevAudioFile=copy?null:old;
   if(copy){audioRecorderV2Active=true;audioRecorderV2Controller=new AudioRecorderV2Controller();}
   SharedPreferences.failCommit=true;
   illgramPreview(take,copy?null:old,part,copy,false,input::publish);
   drain();SharedPreferences.failCommit=false;
   assert !take.saved && take.pending!=null && published==1 && input.illgramVoiceSaveFailed;
   indexed(old);contents(old,"OLD");contents(part,"PART");
   if(mode.equals("retry")){
     assert input.illgramDeferVoiceSwitch(false,()->{});
     assert fileEncodingQueue.size()==1;
     drain();
     assert take.pending==null && take.saved && input.switches==0 && !input.illgramVoiceSwitchBusy();
     indexed(preview);contents(preview,copy?"PART":"OLDPART");return;
   }
   var recorded=recordingAudio;
   illgramParkVoice(1,8);drain();
   Object ticket=illgramVoiceRecovery(1,-100,31,0);
   assert ticket!=null && illgramTake==null;
   if(mode.equals("stale"))assert !discard(new Object());
   if(mode.equals("owner")){
     store.user=78;assert !discard(ticket);store.user=77;
   }
   if(mode.equals("busy")){
     recover(ticket);assert !discard(ticket);drain();
     assert restored!=null && callbacks==1;
     indexed(preview);return;
   }
   if(mode.equals("newer")){
     File newer=create(dir.resolve("next.ogg").toString(),"NEXT");
     // 暂存会清掉录音对象。借用原对象才能真正写入一份较新的草稿。
     recordingAudio=recorded;
     store.pushDraftVoiceMessage(-100,31,MediaDataController.DraftVoice.of(this,newer.getPath(),false,0,1));
     recordingAudio=null;
     indexed(newer);
     assert discard(ticket);
     indexed(newer);contents(newer,"NEXT");contents(old,"OLD");return;
   }
   if(mode.equals("cancel") || mode.equals("owner") || mode.equals("stale")){
     assert illgramVoiceRecovery(1,-100,31,0)==ticket;
     assert releases==0;contents(part,"PART");
   }else{
     assert discard(ticket);assert !discard(ticket);
     assert illgramVoiceRecovery(1,-100,31,0)==null && take.pending==null;
     assert releases==(copy?1:0);
     assert begin().valid() && illgramParked.isEmpty();
   }
   indexed(old);contents(old,"OLD");
   assert snapshot.equals(store.getDraftVoice(-100,31).toString());
 }
 public static void main(String[] args)throws Exception{
   int failures=0;
   for(boolean copy:new boolean[]{false,true}){
     for(String mode:List.of("retry","cancel","stale","owner","busy","newer","discard","blocked")){
       AndroidUtilities.ui=new Jobs();
       ApplicationLoader.applicationContext.files.clear();
       SharedPreferences.failCommit=false;SharedPreferences.fault="";
       MediaDataController.store=new MediaDataController();
       UserConfig.selectedAccount=1;
       BulletinFactory.warnings=0;BulletinFactory.last=null;
       try{new MediaController().run(mode,copy);System.out.println("通过 "+mode+" copy="+copy);}
       catch(AssertionError error){System.out.println("未通过 "+mode+" copy="+copy+" "+error);failures++;}
     }
   }
   assert failures==0:failures+" 组未通过";
 }
}
"""
