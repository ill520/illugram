# SPDX-License-Identifier: GPL-2.0-or-later
"""真实临时文件、合成偏好与队列，验证丢失旧语音后首次暂停的新稿。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


def probe_source(data, media):
    fixture = runpy.run_path(str(Path(__file__).with_name("test_b8_voicekey.py")))
    probe, disk = fixture["PROBE"], fixture["DISK"]
    common = probe[:probe.index("class MediaController {")].replace(
        "class FileLog {", "class FileLog {static void e(String msg){} ")
    base = probe[probe.index("class Base {"):probe.index("class Legacy extends Base")]
    # 沿用磁盘夹具的队列、文件与录音器字段，省去本用例不需要的输入框和编码硬件。
    support = disk[:disk.index(" class Field {")] + disk[disk.index(" static class Audio {"):disk.index(" void unchanged(")]
    start = media.index("    private static final class IllgramTake {")
    methods = media[start:media.index("    public void setReplyingMessage(", start)]
    source = support.replace("@DATA@", fixture["storage"](data)).replace("@MC@", methods)
    start_bubble = ("new IllgramTake(1,-100,31,8,0,null,true)"
                    if "MessageObject top, boolean bubble)" in methods else "begin()")
    return "import java.nio.file.*;\n" + common + base + source + CASES.replace("@BUBBLE@", start_bubble)


class MissingVoiceFileTests(unittest.TestCase):
    def test_first_pause_after_file_loss(self):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        prefix = "TMessagesProj/src/main/java/org/telegram/messenger/"
        data, media = tools["patched_sources"](prefix + "MediaDataController.java", prefix + "MediaController.java")
        jdk = tools["jdk_bin"]()
        with tempfile.TemporaryDirectory(prefix="illgram-voice-missing-") as tmp:
            root = Path(tmp)
            (root / "MediaController.java").write_text(probe_source(data, media), encoding="utf-8")
            subprocess.run([jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                            "-cp", root, "MediaController.java"], cwd=root, check=True, timeout=30)
            subprocess.run([jdk / "java", "-ea", "-cp", root, "MediaController"],
                           cwd=root, check=True, timeout=30)


CASES = r"""
 void check(String scenario, boolean copy) throws Exception {
   current=this;
   Path dir=Files.createDirectory(Path.of(scenario+(copy?"-copy":"-first")));
   Path folder=Files.createDirectory(dir.resolve("cache"));
   File old=create(folder.resolve("old.ogg").toString(),"OLD");
   File part=create(dir.resolve("part.ogg").toString(),"NEW");
   var original=MediaDataController.DraftVoice.of(this,old.getPath(),false,.2f,.8f);
   store.pushDraftVoiceMessage(-100,31,original);
   String expected=original.toString();
   switch(scenario){
     case "exists" -> contents(old,"OLD");
     case "empty" -> Files.writeString(old.toPath(),"");
     case "directory" -> {Files.delete(old.toPath()); Files.createDirectory(old.toPath());}
     case "unavailable" -> {
       // 暂时无法解析父路径。即使以高权限运行也不能将读取失败误判为文件不存在。
       Files.move(folder,dir.resolve("offline"));
       Files.createSymbolicLink(folder,folder.getFileName());
       assert !old.exists() && !Files.notExists(old.toPath()) : "未制造出无法确认存在性的状态";
     }
     default -> Files.delete(old.toPath());
   }
   boolean bubble=scenario.startsWith("bubble");
   if(bubble||scenario.equals("otherPage"))UserConfig.selectedAccount=0;
   IllgramTake take=bubble ? (illgramTake=@BUBBLE@) : begin();
   recordingAudioFile=part;
   illgramPreview(take,null,part,copy,false,this::publish);
   assert take.pending!=null && !fileEncodingQueue.isEmpty();
   switch(scenario){
     case "samePath","external" -> {
       var newer=MediaDataController.DraftVoice.of(this,old.getPath(),true,.3f,.7f);
       assert !expected.equals(newer.toString());
       expected=newer.toString();
       var writer=scenario.equals("external")?new MediaDataController():store;
       writer.pushDraftVoiceMessage(-100,31,newer);
     }
     case "account","bubbleOwner" -> store.user=78;
     case "selected" -> UserConfig.selectedAccount=0;
     case "unmounted" -> android.os.Environment.state="unmounted";
     case "denied" -> android.system.Os.deny=true;
     case "commitFalse" -> SharedPreferences.fault="commitFalse";
     case "reappeared" -> Files.writeString(old.toPath(),"RESTORED");
   }
   drain();
   contents(part,"NEW");
   if(scenario.equals("missing") || scenario.equals("bubble")){
     assert take.saved && take.pending==null && published==1 : "旧文件已丢失，新录音仍无法保存";
     assert illgramVoiceSaved(8,preview.getAbsolutePath());
     contents(preview,"NEW");
     indexed(preview);
     assert !old.exists();
     assert android.widget.Toast.shown==1 : "没有提示失效语音";
     if(bubble)assert UserConfig.selectedAccount==0 && !ApplicationLoader.applicationContext.files.containsKey("3voicedrafts_0");
     return;
   }
   assert android.widget.Toast.shown==0 : "不应提示误删";
   assert !take.saved && take.pending!=null : "旧稿仍存在、状态未知或归属改变时禁止覆盖";
   if(scenario.equals("account")||scenario.equals("bubbleOwner")){
     assert published==0 && store.getDraftVoice(-100,31)==null : "换号后回填了旧录音";
     store.user=77;
   }
   var after=new MediaDataController().getDraftVoice(-100,31);
   assert after!=null && expected.equals(after.toString()) : "原完整索引被改写";
   switch(scenario){
     case "exists" -> contents(old,"OLD");
     case "empty" -> contents(old,"");
     case "directory" -> {assert old.isDirectory();}
     case "reappeared" -> contents(old,"RESTORED");
     case "unavailable" -> {
       Files.delete(folder);
       Files.move(dir.resolve("offline"),folder);
       contents(old,"OLD");
     }
   }
 }
 public static void main(String[] args) throws Exception {
   int failed=0;
   for(boolean copy:new boolean[]{false,true}){
     for(String test:List.of("missing","exists","empty","directory","unavailable",
                             "samePath","external","account","selected","unmounted","denied","commitFalse","reappeared",
                             "bubble","bubbleOwner","otherPage")){
       UserConfig.selectedAccount=1;
       android.os.Environment.state=android.os.Environment.MEDIA_MOUNTED;
       android.system.Os.deny=false;
       android.widget.Toast.shown=0;
       SharedPreferences.fault="";
       ApplicationLoader.applicationContext.files.clear();
       MediaDataController.store=new MediaDataController();
       AndroidUtilities.ui=new Jobs();
       String label=(copy?"复制预览":"首段暂停")+" / "+test;
       try{
         new MediaController().check(test,copy);
         System.out.println("通过 "+label);
       }catch(AssertionError failure){
         System.err.println("失败 "+label);
         failure.printStackTrace();
         failed++;
       }
     }
   }
   assert failed==0 : failed+" 组未通过";
 }
}
"""
