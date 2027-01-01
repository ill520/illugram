# SPDX-License-Identifier: GPL-2.0-or-later
"""离线运行宿主草稿判重、贴纸确认与定时传参，模拟窗口、存储和投递端。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def part(source, start, stop):
    pos = source.index(start)
    return source[pos:source.index(stop, pos + len(start))]


def program(data, preview, chat, emoji, field):
    def line(source, text):
        lines = [s for s in source.splitlines() if text in s]
        if len(lines) != 1:
            raise AssertionError(f"请核对回调位置 {text}，实际 {len(lines)} 处")
        return lines[0].strip()

    panel = part(field, "public void onStickerSelected(TLRPC.Document sticker,", "public boolean canSchedule()")
    audio = part(field, "SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(audioToSend,",
                 "hideRecordedAudioPanel(true);")
    menu = part(emoji, "public void sendSticker(TLRPC.Document sticker,", "public void resetTouch()")
    prompt = part(chat, 'prompt.setTitle(zh ? "发送这张贴纸？"', "prompt.setView(preview);")
    ui = (Path(__file__).resolve().parents[2] / "android/src/org/fluxgram/ui/UiText.java").read_text(encoding="utf-8")
    return (PROBE
            .replace("@SAVE@", part(data, "sameDraft = (currentDraft.message.equals(", "            } else {"))
            .replace("@EQUALITY@", part(data, "private static boolean suggestedPostEquals(", "private static boolean richMessageEquals("))
            .replace("@SELECT@", part(preview, "public void getSelectedMessages(", "public Messages checkEdits("))
            .replace("@SUFFIX@", part(ui, "public static String suffix(", "  //"))
            .replace("@PROMPT@", prompt.replace("org.fluxgram.ui.UiText", "UiText"))
            .replace("@MENU@", line(menu, "delegate.onStickerSelected("))
            .replace("@BRIDGE@", line(field, "ChatActivityEnterView.this.onStickerSelected(sticker, query,"))
            .replace("@STICKER@", line(panel, ".sendSticker(sticker,"))
            .replace("@NOTIFY@", line(panel, "delegate.onMessageSend("))
            .replace("@AUDIO@", line(audio, "SendMessageParams.of(audioToSend,"))
            .replace("@SENT@", line(audio, "delegate.onMessageSend(")))


class FeatureSendingTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        base = "TMessagesProj/src/main/java/org/telegram/"
        sources = patched_sources(*(base + name + ".java" for name in (
            "messenger/MediaDataController", "messenger/MessagePreviewParams", "ui/ChatActivity",
            "ui/Components/EmojiView", "ui/Components/ChatActivityEnterView")))
        work = tempfile.TemporaryDirectory(prefix="feature-sending-")
        cls.addClassCleanup(work.cleanup)
        root = Path(work.name)
        source = root / "ChatActivityEnterView.java"
        source.write_text(program(*sources), encoding="utf-8")
        jdk = jdk_bin()
        subprocess.run([jdk / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-d", root, source], check=True, timeout=30)
        cls.command = [jdk / "java", "-ea", "-cp", root, "ChatActivityEnterView"]

    def verify(self, case):
        result = subprocess.run([*self.command, case], capture_output=True, text=True, timeout=10)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_suggested_post_price_only(self):
        self.verify("price")

    def test_draft_formatting_and_entity_payload(self):
        self.verify("entities")

    def test_sticker_selected_forward_count_both_languages(self):
        self.verify("count")

    def test_sticker_silent_callback(self):
        self.verify("silent")

    def test_sticker_repeat_both_delegates(self):
        self.verify("sticker")

    def test_voice_repeat_request_matches_callback(self):
        self.verify("audio")


PROBE = r"""
import java.util.*;
import java.nio.charset.StandardCharsets;
class ChatActivityEnterView {
    static class AmountUtils { static class Amount {
        static boolean equals(Long a,Long b){return Objects.equals(a,b);}
    }}
    static class TLRPC {
        static class TL_messages_stickerSet {}
        static class SuggestedPost {Long price; int schedule_date; boolean accepted,rejected;}
        record MessageEntity(String type,int offset,int length,String payload) {
            void serializeToStream(SerializedData data){
                data.writeBytes(toString().getBytes(StandardCharsets.UTF_8));
            }
        }
    }
    static class SerializedData extends java.io.ByteArrayOutputStream {void cleanup(){reset();}}
    static class FileLog {static void e(Exception e){throw new AssertionError(e);}}
    static class Draft {
        String message="示例文字";
        Object reply_to,rich_message;
        int effect; boolean no_webpage;
        TLRPC.SuggestedPost suggested_post;
        ArrayList<TLRPC.MessageEntity> entities=new ArrayList<>();
        Draft(){}
        Draft(long price){suggested_post=new TLRPC.SuggestedPost();suggested_post.price=price;}
        Draft(String type,int start,int length,String payload){
            entities.add(new TLRPC.MessageEntity(type,start,length,payload));
        }
    }
    static boolean replyToEquals(Object a,Object b){return a==b;}
    static boolean richMessageEquals(Object a,Object b){return a==b;}
    @EQUALITY@
    boolean skip(Draft currentDraft,Draft draftMessage){
        boolean sameDraft;
        @SAVE@
        return sameDraft;
    }
    static class MessageObject { int id; MessageObject(int i){id=i;} int getId(){return id;} }
    static class Selection {
        ArrayList<MessageObject> messages=new ArrayList<>(List.of(new MessageObject(3),new MessageObject(5),new MessageObject(7)));
        static class Ids extends HashMap<Integer,Boolean>{boolean get(int id,boolean def){return getOrDefault(id,def);}}
        Ids selectedIds=new Ids();
        @SELECT@
    }
    static class Preview {Selection forwardMessages;}
    Preview messagePreviewParams;
    static class DialogObject {static String getDialogTitle(Object peer){return peer.toString();}}
    static class UiText {
        static boolean chinese;
        static String pick(String zh,String en){return chinese?zh:en;}
        @SUFFIX@
    }
    static class Prompt {
        String message;
        void setTitle(String title){}
        void setMessage(String text){message=text;}
    }
    String confirm(boolean zh,Object payment){
        UiText.chinese=zh;
        Object currentUser="测试",currentChat=null;
        Prompt prompt=new Prompt();
        @PROMPT@
        return prompt.message;
    }
    static class SendMessagesHelper {
        static class SendMessageParams {
            static SendMessageParams of(Object... fields){request=fields;return new SendMessageParams();}
        }
        static SendMessagesHelper getInstance(int account){return new SendMessagesHelper();}
        void sendSticker(Object... fields){request=fields;}
    }
    static Object[] request;
    final int currentAccount=1,dialog_id=11,day=86400,date=1900000000;
    Object sticker,query,parent,sendAnimationData,replyingMessageObject,replyingQuote,storyItem,audioToSend,audioToSendPath;
    ChatActivityEnterView parentFragment=this,delegate=this;
    Object getMessageChatSendParams(){return null;}
    Object getThreadMessage(){return null;}
    long getSendMonoForumPeerId(){return 0;}
    Object getSendMessageSuggestionParams(){return null;}
    boolean callbackNotify;
    int callbackDate,callbackRepeat;
    void onMessageSend(Object text,boolean notify,int date,int repeat,long stars){
        callbackNotify=notify;callbackDate=date;callbackRepeat=repeat;
    }
    class Picker {
        Picker delegate=this;
        void choose(boolean notify,int scheduleDate,int scheduleRepeatPeriod){@MENU@}
        void onStickerSelected(Object view,Object sticker,Object query,Object parent,Object sendAnimationData,
                               boolean notify,int scheduleDate,int scheduleRepeatPeriod){@BRIDGE@}
    }
    void onStickerSelected(Object sticker,Object query,Object parent,Object sendAnimationData,
                           boolean clear,boolean notify,int scheduleDate,int scheduleRepeatPeriod){
        long stars=7;
        @STICKER@
        @NOTIFY@
    }
    void audio(boolean notify,int scheduleDate,int scheduleRepeatPeriod){
        boolean voiceOnce=false; long payStars=0;
        @AUDIO@
        @SENT@
    }
    void check(String which){
        switch(which){
        case "price":
            assert !skip(new Draft(100),new Draft(50)) : "只改报价未保存";
            assert skip(new Draft(100),new Draft(100));
            Draft later=new Draft(100);later.suggested_post.schedule_date=date;
            assert !skip(new Draft(100),later);
            assert !skip(new Draft(),later);
            break;
        case "entities":
            Draft bold=new Draft("bold",0,2,"");
            assert !skip(new Draft(),bold) && !skip(bold,new Draft()) : "增删加粗未保存";
            assert skip(bold,new Draft("bold",0,2,""));
            assert !skip(bold,new Draft("italic",0,2,""));
            assert !skip(bold,new Draft("bold",1,2,""));
            assert !skip(bold,new Draft("bold",0,1,""));
            for(String type:List.of("link","mention","customEmoji","blockquote","formattedDate","pre")){
                assert !skip(new Draft(type,0,2,"a"),new Draft(type,0,2,"b")) : type;
                assert skip(new Draft(type,0,2,"a"),new Draft(type,0,2,"a")) : type;
            }
            break;
        case "count":
            Object payment=new Object();
            assert confirm(false,payment).equals("测试");
            messagePreviewParams=new Preview();
            assert confirm(true,payment).equals("测试");
            Selection selection=messagePreviewParams.forwardMessages=new Selection();
            selection.selectedIds.put(3,false);selection.selectedIds.put(9,true);
            assert confirm(true,payment).equals("测试");
            selection.selectedIds.put(7,true);
            assert confirm(true,payment).equals("测试\n同时转发 1 条消息") : "只应计入实际选中的一条";
            assert confirm(false,payment).equals("测试\nAlso forwarding 1 message");
            selection.selectedIds.put(5,true);
            assert confirm(true,payment).equals("测试\n同时转发 2 条消息");
            assert confirm(false,payment).equals("测试\nAlso forwarding 2 messages");
            assert confirm(true,null).equals("测试") : "问候贴纸不带转发";
            break;
        case "silent":
            for(boolean sound:new boolean[]{false,true}){
                new Picker().choose(sound,0,0);
                assert request[8].equals(sound) && callbackNotify==sound : "转发通知与贴纸不一致";
                assert request[14].equals(7L);
            }
            break;
        case "sticker":
            for(int repeat:new int[]{day,7*day,0}){
                new Picker().choose(false,date,repeat);
                assert request[9].equals(date) && request[10].equals(repeat) : "定时贴纸周期未透传";
                assert !callbackNotify && callbackDate==date && callbackRepeat==repeat;
            }
            break;
        case "audio":
            for(int repeat:new int[]{day,7*day,0}){
                audio(false,date,repeat);
                assert request[12].equals(repeat) && callbackRepeat==repeat : "试听请求和页面重复周期不一致";
                assert request[10].equals(false) && request[11].equals(date) && callbackDate==date && !callbackNotify;
            }
            break;
        default: throw new AssertionError(which);
        }
    }
    public static void main(String[] args){new ChatActivityEnterView().check(args[0]);}
}
"""
