# SPDX-License-Identifier: GPL-2.0-or-later
"""合成纯文字和录音草稿，执行宿主回填、取文、保存、去重和云请求构造。"""
import tempfile
import unittest

from b8_sources import PACKAGE, compile_run
from mercury_sources import patched_sources


def part(source, start, stop):
    pos = source.index(start)
    return source[pos:source.index(stop, pos)]


class VoiceTextDraftTest(unittest.TestCase):
    def test_text_and_voice(self):
        chat, entry, media = patched_sources(
            PACKAGE + "ChatActivity.java", PACKAGE + "Components/ChatActivityEnterView.java",
            "TMessagesProj/src/main/java/org/telegram/messenger/MediaDataController.java")
        # 保留完整 saveDraft 和文字回填分支，只省去富文本、链接及回复样式的绘制。
        apply = part(chat, "public void applyDraftMaybe(boolean canClear) {",
                     "                if (!draftMessage.entities.isEmpty()) {")
        apply += "                assert draftMessage.entities.isEmpty();\n"
        apply += part(chat, "message = draftMessage.message;\n                }\n\n                chatActivityEnterView",
                      'if (getArguments().getBoolean("hasUrl"').replace("message;\n                }", "message;", 1)
        apply += part(chat, "chatActivityEnterView.setEffectId(draftMessage.effect);",
                      "if (/*messageSuggestionParams == null &&*/") + "}"
        save = part(chat, "public void saveDraft() {", "public long getDraftThreadId()")
        save += part(chat, "private long computeDraftThreadId(", "\n    }") + "\n    }"
        compare = media[media.index("TLRPC.DraftMessage currentDraft = threads == null"):]
        source = JAVA.replace("@APPLY@", apply).replace("@SAVE@", save)
        source = source.replace("@ENTITIES@", part(media, "private static boolean draftEntitiesEqual(",
                                                   "private static boolean richMessageEquals("))
        reload = media[media.index("public void saveDraft(long dialogId, long threadId, TLRPC.DraftMessage draft,"):]
        reload = reload[reload.index("messagesController.removeDraftDialogIfNeed(dialogId);"):]
        source = source.replace("@RELOAD@", part(reload, "LongSparseArray<TLRPC.DraftMessage> threads = drafts.get(dialogId);",
                                                 "if (threadId == 0) {"))
        source = source.replace("@REPEAT@", part(chat,
            "private java.lang.ref.WeakReference<MessagePreviewParams> illgramRepeatPreview;",
            "private void illgramFinishRepeat()"))
        source = source.replace("@FIELD@", part(entry, "public CharSequence getDraftMessage()",
                                                "public void openRichEditor()"))
        source = source.replace("@SYNC@", part(compare, "if (!clean) {", "getMessagesController().sortDialogs(null);") + "}")
        with tempfile.TemporaryDirectory(prefix="voice-text-") as root:
            compile_run(root, {"ChatActivity.java": source,
                               "org/telegram/tgnet/SerializedData.java": SERIALIZED}, "ChatActivity")


SERIALIZED = """
package org.telegram.tgnet;
public class SerializedData {
    public byte[] bytes;
    public byte[] toByteArray(){return bytes;}
    public void cleanup(){}
}
"""


JAVA = r"""
import java.util.*;
import org.telegram.tgnet.SerializedData;

class ChatActivity {
    static class LongSparseArray<T> extends HashMap<Long,T> {}
    static class TLRPC {
        static class MessageEntity {
            void serializeToStream(SerializedData out){throw new AssertionError("仅覆盖纯文字");}
        }
        static class Message {}
        static class Reply {
            int reply_to_msg_id,quote_offset;
            void serializeToStream(SerializedData out){
                out.bytes=java.nio.ByteBuffer.allocate(8).putInt(reply_to_msg_id).putInt(quote_offset).array();
            }
        }
        static class DraftMessage {
            String message;
            Object media, ai_style; boolean invert_media;
            void serializeToStream(SerializedData out){throw new AssertionError("仅覆盖纯文字");}
            Reply reply_to;
            Object suggested_post;
            TL_iv.RichMessage rich_message;
            boolean no_webpage;
            int effect, date=1, flags;
            ArrayList<MessageEntity> entities=new ArrayList<>();
        }
        static class TL_messages_saveDraft extends DraftMessage {Object peer;}
    }
    static class TL_iv {static class RichMessage {}}
    static class Pair<A,B> {A first; B second;}
    static class MessagePreviewParams {
        Object forwardMessages;
        void updateForward(ArrayList<MessageObject> batch,long peer){assert batch==null;forwardMessages=null;}
    }
    static class IllgramForwardPreview extends MessagePreviewParams {boolean active;}
    static class View {static int VISIBLE=0; int getVisibility(){return 8;}}
    static class MessageObject {
        boolean isTopicMainMessage;
        TLRPC.Message messageOwner;
        MessageObject replyToForumTopic;
        long id;
        static long getTopicId(int account,TLRPC.Message m,boolean forum){throw new AssertionError();}
    }
    static class TextUtils {static boolean isEmpty(CharSequence s){return s==null || s.length()==0;}}
    static class AndroidUtilities {
        static CharSequence getTrimmedString(CharSequence s){return s==null?null:s.toString().trim();}
        static int getPeerLayerVersion(int layer){throw new AssertionError();}
    }
    static class ChatObject {
        static boolean isForum(Object chat){return chat!=null;}
        static boolean isMonoForum(Object chat){return false;}
        static boolean canManageMonoForum(int a,Object chat){return false;}
    }
    static class DialogObject {static boolean isEncryptedDialog(long d){return false;}}
    static class MediaDataController {
        static class FileLog {static void e(Exception error){throw new AssertionError(error);}}
        @ENTITIES@
        static class DraftVoice {}
        static final MediaDataController[] stores={new MediaDataController(),new MediaDataController()};
        static MediaDataController getInstance(int account){return stores[account];}
        LongSparseArray<LongSparseArray<TLRPC.DraftMessage>> drafts=new LongSparseArray<>();
        List<String> cloud=new ArrayList<>();
        int writes;
        DraftVoice audio;
        boolean sync=true;
        TLRPC.DraftMessage getDraft(long d,long t){return drafts.containsKey(d)?drafts.get(d).get(t):null;}
        void reload(long dialogId,long threadId,TLRPC.DraftMessage draft){@RELOAD@}
        TLRPC.Message getDraftMessage(long d,long t){return null;}
        Pair<Long,TLRPC.DraftMessage> getOneThreadDraft(long d){throw new AssertionError();}
        DraftVoice getDraftVoice(long d,long t){return audio;}
        ArrayList<TLRPC.MessageEntity> getEntities(CharSequence[] message,boolean a,boolean b){return null;}
        boolean replyToEquals(Object a,Object b){return Objects.equals(a,b);}
        boolean suggestedPostEquals(Object a,Object b){return Objects.equals(a,b);}
        boolean richMessageEquals(Object a,Object b){return Objects.equals(a,b);}
        MediaDataController getUserConfig(){return this;}
        MediaDataController mg=this;
        boolean allowsCloudSync(TLRPC.DraftMessage draft){return sync;}
        MediaDataController getConnectionsManager(){return this;}
        MediaDataController getMessagesController(){return this;}
        Object getInputPeer(long d){return d;}
        TL_iv.RichMessage toInputRichMessage(Object obj){throw new AssertionError();}
        void sendRequest(TLRPC.TL_messages_saveDraft req,java.util.function.BiConsumer<Object,Object> done){
            cloud.add(req.peer+"="+req.message);
        }
        void saveDraft(long d,long t,TLRPC.DraftMessage draft,Object reply,boolean fromServer){
            writes++;
            if(draft.message.isEmpty())drafts.get(d).remove(t);else reload(d,t,draft);
        }
        void saveDraft(long dialogId,long threadId,CharSequence text,Object entities,Object replyToMessage,
                       Object quote,Object post,long effect,boolean noWebpage,boolean clean,TL_iv.RichMessage rich){
            assert replyToMessage==null && quote==null && post==null && rich==null;
            TLRPC.DraftMessage draftMessage=new TLRPC.DraftMessage();
            draftMessage.message=text==null?"":text.toString();
            draftMessage.no_webpage=noWebpage;
            draftMessage.effect=(int)effect;
            TLRPC.DraftMessage currentDraft=getDraft(dialogId,threadId);
            Object chat=threadId==0?null:this;
            @SYNC@
        }
    }
    static class Input {
        boolean pending, rich;
        int prompts, previews, effect;
        Object editingMessageObject;
        CharSequence draftMessage;
        String text="";
        Input messageEditText=this;
        CharSequence getText(){return text;}
        boolean hasText(){return !text.isEmpty();}
        boolean isRichDraftActive(){return rich;}
        boolean isMessageWebPageSearchEnabled(){return true;}
        void setRichDraftPreview(Object r){}
        void setVoiceDraft(MediaDataController.DraftVoice voice){previews++;}
        boolean illgramOfferVoiceRecovery(){if(pending)prompts++;return pending;}
        void setFieldText(CharSequence s,boolean... flags){text=s.toString();}
        void setWebPage(Object obj,boolean search){}
        int getEffectId(){return effect;}
        void setEffectId(int value){effect=value;}
        @FIELD@
    }
    final int MODE_SAVED=1,MODE_SUGGESTIONS=2;
    int currentAccount,chatMode,layer;
    long dialog_id=100,threadMessageId;
    boolean isTopic,ignoreDraft,ignoreAttachOnPause;
    Input chatActivityEnterView=new Input();
    MessageObject replyingMessageObject;
    Object replyingQuote,currentChat;
    MessagePreviewParams messagePreviewParams;
    boolean forbidForwardingWithDismiss;
    View bottomChannelButtonsLayout=new View();
    ChatActivity messageSuggestionParams,currentEncryptedChat;
    Object toTl(){return null;}
    ChatActivity getUserConfig(){return this;}
    long getClientUserId(){return 91+currentAccount;}
    long getDialogId(){return dialog_id;}
    long getSavedDialogId(){return 99;}
    long getThreadId(){return threadMessageId;}
    boolean isForumInViewAsMessagesMode(){return false;}
    MediaDataController getMediaDataController(){return MediaDataController.getInstance(currentAccount);}
    void hideFieldPanel(boolean animated){}
    @REPEAT@
    @SAVE@
    @APPLY@

    void seed(String text){
        MediaDataController data=getMediaDataController();
        TLRPC.DraftMessage draft=new TLRPC.DraftMessage();
        draft.message=text;
        data.reload(dialog_id,threadMessageId,draft);
    }
    void reloadAndClear(String mode){
        MediaDataController data=getMediaDataController();
        seed("文字丙");
        TLRPC.DraftMessage shown=data.getDraft(dialog_id,threadMessageId);
        if(mode.startsWith("重载回复")){
            shown.reply_to=new TLRPC.Reply();
            shown.reply_to.reply_to_msg_id=67;
        }
        chatActivityEnterView.pending=true;
        applyDraftMaybe(false,false);
        assert chatActivityEnterView.text.equals("文字丙"):mode;
        chatActivityEnterView.text="";
        boolean inPlace=mode.startsWith("原地");
        TLRPC.DraftMessage replacement=inPlace?shown:new TLRPC.DraftMessage();
        replacement.message=new String(shown.message);
        replacement.date=shown.date;
        replacement.reply_to=shown.reply_to;
        if(shown.reply_to!=null){
            replacement.reply_to=new TLRPC.Reply();
            replacement.reply_to.reply_to_msg_id=shown.reply_to.reply_to_msg_id;
        }
        switch(mode){
            case "重载回复变号" -> replacement.reply_to.reply_to_msg_id++;
            case "重载回复引用变化" -> replacement.reply_to.quote_offset++;
            case "重载回复变空" -> replacement.reply_to=null;
            case "仅日期不同","复读拦截同文新版","原地改日期" -> replacement.date++;
            case "仅回复不同","原地改回复" -> {replacement.reply_to=new TLRPC.Reply();replacement.reply_to.reply_to_msg_id=77;}
            case "同秒文字更新","原地改文字" -> replacement.message="文字丁";
            case "仅效果不同" -> replacement.effect=31;
            case "仅预览不同" -> replacement.no_webpage=true;
        }
        if(mode.equals("同页切论坛目标")){
            currentChat=this;
            replyingMessageObject=new MessageObject();
            replyingMessageObject.replyToForumTopic=new MessageObject();
            replyingMessageObject.replyToForumTopic.id=27;
        }
        long saveThread=computeDraftThreadId(replyingMessageObject);
        if(!inPlace)data.reload(dialog_id,saveThread,replacement);
        assert (replacement==shown)==inPlace && data.getDraft(dialog_id,saveThread)==replacement:mode;
        if(mode.equals("复读拦截同文新版")){
            messagePreviewParams=new MessagePreviewParams();
            messagePreviewParams.forwardMessages=new Object();
            illgramRepeatPreview=new java.lang.ref.WeakReference<>(messagePreviewParams);
            chatActivityEnterView.text=shown.message;
            saveDraft();
            assert data.writes==0 && data.cloud.isEmpty() && data.getDraft(dialog_id,threadMessageId)==replacement:mode;
            messagePreviewParams=null;
            chatActivityEnterView.text="";
        }
        saveDraft();
        TLRPC.DraftMessage stored=data.getDraft(dialog_id,saveThread);
        String label=mode+" 对象已替换="+!inPlace+" 本地="+(stored==null?"空":stored.message)+" 云请求="+data.cloud;
        System.out.println(label);
        if(mode.equals("等价重载后主动删除") || mode.equals("重载回复同号")){
            assert stored==null && data.writes==1 && data.cloud.equals(List.of("100=")):label;
        }else{
            assert stored==replacement && data.writes==0 && data.cloud.isEmpty():label;
        }
    }
    void scenario(String mode){
        MediaDataController data=getMediaDataController();
        Input input=chatActivityEnterView;
        if(mode.equals("话题"))threadMessageId=42;
        seed("文字甲");
        input.pending=!mode.equals("已存录音") && !mode.equals("普通");
        if(mode.equals("已存录音") || mode.equals("新旧录音"))data.audio=new MediaDataController.DraftVoice();
        if(mode.equals("禁云"))data.sync=false;
        if(mode.equals("先有输入"))input.text="本机编辑";
        if(!mode.equals("未回填"))applyDraftMaybe(false,false);
        if(mode.equals("编辑后删")){
            input.text="本机修改";
            saveDraft();
            assert data.cloud.equals(List.of("100=本机修改")):mode;
            assert data.getDraft(dialog_id,threadMessageId).message.equals(input.text):mode;
            input.text="";
        }
        if(mode.equals("主动清空"))input.text="";
        if(mode.equals("隐藏输入"))ignoreAttachOnPause=true;
        if(mode.equals("更新晚到")){seed("文字乙");input.text="";}
        if(mode.equals("切号") || mode.equals("换聊天") || mode.equals("换话题")){
            if(mode.equals("切号"))currentAccount=1;
            if(mode.equals("换聊天"))dialog_id++;
            if(mode.equals("换话题"))threadMessageId++;
            data=getMediaDataController();
            seed("文字乙");
            input.text="";
        }
        saveDraft();
        TLRPC.DraftMessage stored=data.getDraft(dialog_id,threadMessageId);
        String label=mode+" 输入="+input.text+" 本地="+(stored==null?"空":stored.message)+" 云请求="+data.cloud;
        System.out.println(label);
        if(mode.equals("编辑后删")){
            assert stored==null && data.cloud.equals(List.of("100=本机修改","100=")):label;
        }else if(mode.equals("主动清空")){
            assert stored==null && data.cloud.equals(List.of("100=")):label;
        }else if(mode.equals("先有输入")){
            assert input.text.equals("本机编辑") && stored.message.equals(input.text):label;
        }else{
            boolean newer=List.of("切号","换聊天","换话题","更新晚到").contains(mode);
            assert stored!=null && stored.message.equals(newer?"文字乙":"文字甲") && data.writes==0 && data.cloud.isEmpty():label;
            if(!newer && !mode.equals("未回填"))assert input.text.equals("文字甲"):label;
        }
        if(input.pending && !mode.equals("未回填"))assert input.prompts==1:label;
        assert input.previews==(mode.equals("已存录音")?1:0):label;
    }
    public static void main(String[] args){
        List<String> failed=new ArrayList<>();
        for(String mode:List.of("待恢复","已存录音","新旧录音","话题","禁云","未回填","更新晚到","切号",
                               "换聊天","换话题","隐藏输入","先有输入","主动清空","编辑后删","普通")){
            for(int i=0;i<2;i++)MediaDataController.stores[i]=new MediaDataController();
            try {new ChatActivity().scenario(mode);} catch(AssertionError e){failed.add(e.getMessage());}
        }
        for(String mode:List.of("等价重载后主动删除","仅日期不同","仅回复不同","同秒文字更新","仅效果不同","仅预览不同",
                                "复读拦截同文新版","重载回复同号","重载回复变号","重载回复引用变化","重载回复变空",
                                "原地改日期","原地改回复","原地改文字","同页切论坛目标")){
            MediaDataController.stores[0]=new MediaDataController();
            try {new ChatActivity().reloadAndClear(mode);} catch(AssertionError e){failed.add(e.getMessage());}
        }
        assert failed.isEmpty():failed;
    }
}
"""
