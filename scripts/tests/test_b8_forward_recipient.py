# SPDX-License-Identifier: GPL-2.0-or-later
"""离线执行改选收件人回调。合成账号及相册，手动推进关闭回调，在发送边界记录参数。"""
import tempfile
import unittest

from b8_sources import PACKAGE, compile_run
from mercury_sources import patched_sources
from test_b8_menu import CHAT, section


class ForwardRecipientTest(unittest.TestCase):
    def test_change_recipient(self):
        chat, params, view, dialogs, field = patched_sources(
            CHAT, "TMessagesProj/src/main/java/org/telegram/messenger/MessagePreviewParams.java",
            PACKAGE + "Components/MessagePreviewView.java", PACKAGE + "DialogsActivity.java",
            PACKAGE + "Components/ChatActivityEnterView.java")
        callback = chat[chat.index("private boolean illgramDidSelectDialogs("):]
        # 保留分流、确认、评论及转发循环，在两个发送入口记录顺序与付费参数。
        send = section(callback, "private boolean illgramDidSelectDialogs(", "createUndoView();")
        panel = chat.index("messagePreviewParams.updateForward(messageObjectsToForward, dialog_id);")
        forward = section(chat, "private void forwardMessages(ArrayList<MessageObject>", "AlertsCreator.showSendMediaAlert(result,")
        parts = {
            "GET": section(params, "public void getSelectedMessages(", "public Messages checkEdits"),
            "COUNT": section(params, "public int getForwardedMessagesCount()", "private MessageObject toPreviewMessage("),
            "TOGGLE": section(view, "if (currentTab != TAB_FORWARD || messages.previewMessages.size() <= 1)",
                              "if (view instanceof ChatMessageCell)"),
            "SENDER": section(view, "messagePreviewParams.hideForwardSendersName = !messagePreviewParams.",
                              "sendersNameButton.setState("),
            "CAPTION": section(view, "messagePreviewParams.hideCaption = !messagePreviewParams.hideCaption;",
                               "captionButton.setState("),
            "BACK": section(chat, "if (forwardingPreviewView != null && forwardingPreviewView.isShowing()) {\n"
                            "            if (invoked) forwardingPreviewView.dismiss(true);", " else if (isMessagesSearchListVisible())"),
            "MENU": section(chat, "case IllgramMenuOptions.WITHOUT_SENDER:", "case OPTION_FORWARD:"),
            "REPEAT": section(chat, "case IllgramMenuOptions.REPEAT:", "case IllgramMenuOptions.WITHOUT_SENDER:"),
            "INIT": section(chat, "private void illgramForwardPreview(", "private void processSelectedOption("),
            "PANEL": chat[chat.rindex("if (messagePreviewParams == null)", 0, panel):chat.index(";", panel)+1],
            "NATIVE": section(chat, "public boolean didSelectDialogs(DialogsActivity fragment,", "private boolean illgramDidSelectDialogs("),
            "SUBMIT": section(chat, "if (messagePreviewParams != null && messagePreviewParams.forwardMessages != null) {\n"
                              "                forbidForwardingWithDismiss = false;", "chatActivityEnterView.setForceShowSendButton(false, animated);"),
            "FORWARD": forward + "assert result==0;}",
            "METHODS": section(chat, "public java.util.function.BooleanSupplier illgramForwardGuard(",
                               "private void illgramMessageInfo(")
                       # 「消息信息」夹在转发保护中间，与本用例无关，只略过这一个方法。
                       + section(chat, "private static final class IllgramForward {",
                                 "private boolean illgramOrdinaryMessage("),
            "MATCH": section(field, "public boolean illgramMatchesForward(", "protected boolean sendMessageInternal("),
            "PROMPT": section(chat, "private void openAnotherForward()", "builder.setPositiveButton(") + "}",
            "CHANGE": section(chat, "protected void selectAnotherChat(boolean forward)", "            @Override"),
            "CLOSED": section(chat, "protected void onFullDismiss(boolean canShowKeyboard)", "if (canShowKeyboard)") + "}",
            "REMOVE": section(chat[chat.index("protected void removeForward() {"):],
                              "dismiss(true);", "\n            }"),
            "SEND": send,
            "ACCEPT": section(callback[callback.index("createUndoView();"):],
                              "if (request == null && forwardingMessage", "MessagesStorage.TopicKey topicKey ="),
            "OPEN": section(callback, "if (!getMessagesController().checkCanOpenChat(args, fragment)) {",
                            "\n                }"),
            "TARGET": section(callback, "ChatActivity chatActivity = new ChatActivity(args);",
                              "if (topicKey.topicId != 0 || topicsFragment != null)"),
            "DELEGATE": section(dialogs, "boolean res = delegate.didSelectDialogs(DialogsActivity.this, dids,",
                                "\n            } else {"),
            "PREVIEW": section(callback, "if (request != null) {\n                        chatActivity.illgramShowForward",
                               "if (chatActivity.getDialogId() == getDialogId()"),
            "SAME": section(callback, "if (request != null) {\n                    illgramShowForward(request);",
                            "\n                } else {") + "}",
        }
        source = PROBE
        for key, value in parts.items():
            source = source.replace("@" + key + "@", value)
        with tempfile.TemporaryDirectory(prefix="forward-recipient-") as tmp:
            compile_run(tmp, {"ChatActivity.java": source}, "ChatActivity")


PROBE = """
import java.util.*;
import java.util.function.Consumer;
class ChatActivity {
    static class MessageObject {
        static final int TYPE_TEXT=0;
        static final int PHOTO=1,VOICE=2,ROUND=3;
        int id,type=PHOTO,currentAccount;
        Object media,extended;
        static Object getMedia(MessageObject m){return m.extended==null?m.media:m.extended;}
        boolean noforwards;
        boolean canForwardMessage(){return !noforwards;}
        boolean isRoundOnce(){return false;} boolean isVoiceOnce(){return false;}
        boolean isPaidSuggestedPostProtected(){return false;}
        MessageObject messageOwner=this;
        static boolean isVoiceMessage(MessageObject m){return m.type==VOICE;}
        static boolean isRoundVideoMessage(MessageObject m){return m.type==ROUND;}
        long origin;
        MessageObject(int id){this(id,8);}
        MessageObject(int id,long origin){this.id=id;this.origin=origin;}
        int getId(){return id;} long getDialogId(){return origin;} long getFromChatId(){return 42;}
        boolean isTodo(){return false;} boolean isPoll(){return false;}
        boolean isPublicPoll(){return false;} boolean isInvoice(){return false;}
        public String toString(){return ""+id;}
    }
    static class Ids extends HashMap<Integer,Boolean> {
        boolean get(int i,boolean f){return getOrDefault(i,f);}
        void delete(int i){remove(i);}
    }
    static class Batch {
        Ids selectedIds=new Ids();
        ArrayList<MessageObject> messages=new ArrayList<>(),previewMessages=new ArrayList<>();
        Batch(List<MessageObject> items){
            for(MessageObject item:items){
                messages.add(item); previewMessages.add(0,item); selectedIds.put(item.id,true);
            }
        }
        @GET@
    }
    static class MessagePreviewParams {
        Batch forwardMessages,replyMessage; Object quote;
        boolean hideForwardSendersName,hideCaption;
        MessagePreviewParams(boolean a,boolean b,boolean c){}
        boolean isEmpty(){return forwardMessages==null;}
        @COUNT@
        void attach(Object view){}
        public void updateForward(ArrayList<MessageObject> items,long dialogId){
            forwardMessages=items==null?null:new Batch(items);
        }
    }
    static class Bundle extends HashMap<String,Object> {
        void putBoolean(String k,boolean v){put(k,v);} void putInt(String k,int v){put(k,v);}
        void putLong(String k,long v){put(k,v);}
    }
    static class MessagesStorage {
        static class TopicKey {
            long dialogId,topicId;
            TopicKey(long id){dialogId=id;}
            static TopicKey of(long id,long topic){
                TopicKey key=new TopicKey(id); key.topicId=topic; return key;
            }
            public boolean equals(Object o){
                return o instanceof TopicKey k && dialogId==k.dialogId && topicId==k.topicId;
            }
            public int hashCode(){return Objects.hash(dialogId,topicId);}
        }
    }
    static class TopicsFragment {}
    interface Delegate {
        boolean didSelectDialogs(DialogsActivity fragment,ArrayList<MessagesStorage.TopicKey> dids,CharSequence message,
                                 boolean param,boolean notify,int date,int period,TopicsFragment topics);
    }
    static class DialogsActivity {
        static final int DIALOGS_TYPE_FORWARD=1;
        Bundle args; Delegate delegate; boolean isFinished,isQuote,resetDelegate=true;
        CharSequence comment;
        DialogsActivity(Bundle args){this.args=args;}
        void setDelegate(Delegate d){delegate=d;}
        void setDelegate(Object c){
            ChatActivity chat=(ChatActivity)c;
            assert chat.nativeCase : "误用常规转发回调";
            delegate=chat::didSelectDialogs;
        }
        int account=UserConfig.selectedAccount;
        boolean bubble;
        void setInBubbleMode(boolean value){bubble=value;}
        void setCurrentAccount(int slot){account=slot;}
        int getCurrentAccount(){return account;} boolean isRemovingFromStack(){return isFinished;}
        void finishFragment(){isFinished=true;}
        boolean choose(long... ids){
            var keys=new ArrayList<MessagesStorage.TopicKey>();
            for(long id:ids) keys.add(new MessagesStorage.TopicKey(id));
            return delegate.didSelectDialogs(this,keys,comment,false,true,0,0,null);
        }
        void tap(long id){
            var dids=new ArrayList<MessagesStorage.TopicKey>();
            dids.add(new MessagesStorage.TopicKey(id));
            boolean param=false,notify=true;
            int scheduleDate=0,scheduleRepeatPeriod=0;
            TopicsFragment topicsFragment=null;
            @DELEGATE@
        }
    }
    static class UserConfig {
        static int selectedAccount; long owner=101;
        long getClientUserId(){return owner;} boolean isPremium(){return false;}
    }
    static class IllgramFeatures {static boolean on(String key){return true;}}
    static class IllgramMenuOptions {static final int WITHOUT_SENDER=708823,REPEAT=708822;}
    static class AccountFrozenAlert {
        static int count;
        static boolean expected;
        static void show(int account){assert expected && account==UserConfig.selectedAccount;count++;}
        static void show(Object activity,int account,Object theme){assert expected && activity!=null && account==0;count++;}
    }
    static class DialogObject {
        static boolean isEncryptedDialog(long did){return false;}
        static boolean isUserDialog(long did){return did>0;}
    }
    static class UserObject {static boolean isDeleted(TLRPC.User user){return user==null;}}
    static class ChatObject {
        static boolean canWriteToChat(TLRPC.Chat c){return c.writable;}
        static boolean canSendMessages(TLRPC.Chat c){return true;}
        static boolean canSendPlain(TLRPC.Chat c){return c.plain;}
        static boolean isMonoForum(Object o){return false;}
        static boolean canManageMonoForum(int account,Object o){return false;}
    }
    static class TLRPC {
        static class DraftMessage {}
        static class TL_messageMediaWidget {}
        static class Chat {long linked_monoforum_id; String title="群聊"; boolean photos=true,plain=true,writable=true;}
        static class UserFull {boolean voice_messages_forbidden;}
        static class User {String first_name="私聊",last_name="";}
    }
    static class BulletinFactory {
        static int errors;
        static String lastError;
        String message;
        static BulletinFactory of(Object o){return new BulletinFactory();}
        BulletinFactory createErrorBulletin(Object... args){message=args[0].toString();return this;}
        void show(){errors++;lastError=message;}
    }
    static class org {static class fluxgram {static class ui {static class UiText {
        static String pick(String zh,String en){return zh;}
    }}}}
    static class TextUtils {static boolean isEmpty(CharSequence text){return text==null||text.length()==0;}}
    static class SendMessagesHelper {
        static int canSendMessageToChat(TLRPC.Chat c,MessageObject m){return c.photos?0:12;}
        static class SendMessageParams {
            long did,payStars; String text;
            Object sendMessageChatArguments,monoForumPeer,suggestionParams;
            static SendMessageParams of(String text,long did,Object... args){
                var params=new SendMessageParams(); params.did=did; params.text=text; return params;
            }
        }
    }
    static class AlertsCreator {
        static Runnable beforeConfirm=()->{};
        static Map<Long,Long> prices;
        static void showSendMediaAlert(int error,Object owner,Object theme){
            assert error==7 && first.type==MessageObject.VOICE || error==8 && first.type==MessageObject.ROUND
                    || prices!=null && error==12 : "意外的媒体限制";
        }
        static boolean ensurePaidMessagesMultiConfirmationTopicKeys(int account,Object dids,int count,
                Consumer<Map<Long,Long>> confirmed){beforeConfirm.run();confirmed.accept(prices);return false;}
    }
    static class IdMap extends TreeMap<Integer,MessageObject> {
        int keyAt(int i){return new ArrayList<>(keySet()).get(i);}
    }
    IdMap[] selectedMessagesIds={new IdMap(),new IdMap()};
    IdMap[] selectedMessagesCanCopyIds={new IdMap(),new IdMap()},selectedMessagesCanStarIds={new IdMap(),new IdMap()};
    UserConfig config=new UserConfig(); int currentAccount=UserConfig.selectedAccount; long dialog_id=8;
    ChatActivity(){}
    ChatActivity(Bundle args){}
    void setCurrentAccount(int account){currentAccount=account;}
    boolean bubble,frozen;
    void setInBubbleMode(boolean value){bubble=value;}
    boolean isInBubbleMode(){return bubble;}
    UserConfig getUserConfig(){return config;}
    boolean isFinished,ignoreDraft,paused;
    boolean isFinishing(){return false;} boolean isFrozen(){return frozen;}
    boolean isPaused(){return paused;}
    ChatActivity getParentLayout(){return this;}
    ChatActivity getLastFragment(){return this;}
    ChatActivity getMessagesController(){return this;}
    final TLRPC.Chat group=new TLRPC.Chat();
    TLRPC.Chat getChat(long id){return id==71?group:null;}
    boolean allowOpen=true;
    boolean checkCanOpenChat(Bundle args,DialogsActivity f){return allowOpen;}
    boolean protectedSource;
    boolean isPeerNoForwards(long id){return protectedSource && id==8;} boolean isPeerNoForwards(){return false;}
    boolean illgramForwardable(MessageObject m,boolean repeat,long source){return source==m.getDialogId();}
    boolean illgramCanForwardSelection(boolean repeat){return !isPeerNoForwards(selectedObject.getDialogId());}
    Object currentEncryptedChat,replyingMessageObject,themeDelegate;
    Preview forwardingPreviewView;
    TLRPC.Chat currentChat;
    MessageObject selectedObject,forwardingMessage; Batch selectedObjectGroup,forwardingMessageGroup;
    MessagePreviewParams messagePreviewParams;
    DialogsActivity picker; ChatActivity target;
    boolean presentFragment(DialogsActivity f){assert picker==null;picker=f;return true;}
    void putReplyToArgs(Bundle b,MessageObject m){}
    void hideActionMode(){} void updatePinnedMessageView(boolean b){} void updateVisibleRows(){}
    boolean nativeCase;
    void hideFieldPanel(boolean b){assert nativeCase && messagePreviewParams==null;}
    void fallbackFieldPanel(){assert messagePreviewParams.forwardMessages==null;}
    void showFieldPanelForForward(boolean show,ArrayList<MessageObject> messageObjectsToForward){
        assert show;
        @PANEL@
    }
    Object replyingQuote,threadMessageObject,foundWebPage;
    java.lang.ref.WeakReference<TLRPC.DraftMessage> illgramRepeatSaved;
    java.lang.ref.WeakReference<MessagePreviewParams> illgramRepeatPreview;
    boolean illgramDeferredHere(long thread){return false;}
    ChatActivity getMediaDataController(){return this;}
    TLRPC.DraftMessage getDraft(long did,long thread){return null;}
    Object getResourceProvider(){return null;}
    void showDialog(Object d){throw new AssertionError();}
    boolean forbidForwardingWithDismiss,waitingForSendingMessageLoad;
    int chatMode,MODE_SCHEDULED=1;
    ChatActivity chatAdapter;
    void checkRemoveBotForumRowsStartThreadRow(boolean b){}
    Object getThreadMessage(){return null;}
    @INIT@
    @NATIVE@
    @FORWARD@
    void submitPreview(){
        boolean notify=true; int scheduleDate=0; long payStars=0;
        @SUBMIT@
    }
    ChatActivity getSendMessagesHelper(){return this;}
    Object messageSuggestionParams;
    Object getMessageChatSendParams(){return null;}
    long getSendMonoForumPeerId(){return 0;} Object getSendMessageSuggestionParams(){return null;}
    long threadMessageId;
    boolean checkSlowModeAlert(){return true;}
    class ChatActivityEnterView {
        ChatActivity parentFragment=ChatActivity.this;
        int currentAccount=parentFragment.currentAccount;
        long dialog_id=parentFragment.dialog_id;
        String text="评论";
        boolean hasText(){return !text.isEmpty();}
        boolean isRichDraftActive(){return false;}
        boolean isTopViewVisible(){return false;}
        CharSequence getFieldText(){return text;}
        @MATCH@
    }
    ChatActivityEnterView chatActivityEnterView;
    record Delivery(long did,List<MessageObject> items,boolean hidden,boolean caption){}
    ArrayList<Delivery> sent=new ArrayList<>();
    ArrayList<String> order=new ArrayList<>();
    void sendMessage(SendMessagesHelper.SendMessageParams params){
        assert picker.comment!=null && params.text.contentEquals(picker.comment);
        order.add(params.text+":"+params.did+":"+params.payStars);
    }
    int sendMessage(ArrayList<MessageObject> items,long did,boolean hidden,boolean caption,Object... rest){
        order.add("转发:"+did+":"+rest[5]);
        sent.add(new Delivery(did,List.copyOf(items),hidden,caption));
        return 0;
    }
    @METHODS@
    // 执行原窗构造文案的部分，在设置标题和正文时记录格式化参数。
    static class R {static class string {static int CancelForwardPrivate=1,CancelForwardChat=2,OK=3;}}
    static class LocaleController {
        static String getString(int id){return "确定";}
        static String formatPluralString(String key,int count){return key+"="+count;}
        static String formatString(String key,int res,String count,String name){return key+" "+count;}
    }
    static class ContactsController {static String formatName(String first,String last){return first+last;}}
    static class AndroidUtilities {static String replaceTags(String text){return text;}}
    boolean missing;
    TLRPC.UserFull full=new TLRPC.UserFull();
    TLRPC.UserFull getUserFull(long id){return id==28?full:null;}
    TLRPC.User getUser(long id){return missing && id==28?null:new TLRPC.User();}
    ChatActivity getParentActivity(){return this;}
    String title,body;
    static class AlertDialog {
        static class Builder {
            ChatActivity owner;
            Builder(ChatActivity owner,Object theme){this.owner=owner;}
            void setButtonsVertical(boolean vertical){}
            Builder setMessage(String message){owner.body=message;return this;}
            Builder setTitle(String title){owner.title=title;return this;}
            Builder setPositiveButton(String label,Object action){return this;}
            Object create(){throw new AssertionError();}
        }
    }
    @PROMPT@
    void start(){int option=IllgramMenuOptions.WITHOUT_SENDER;switch(option){@MENU@}}
    void repeat(){int option=IllgramMenuOptions.REPEAT;switch(option){@REPEAT@}}
    void click(int position){
        int currentTab=0,TAB_FORWARD=0;
        Batch messages=messagePreviewParams.forwardMessages;
        @TOGGLE@
    }
    boolean returnSendersNames;
    void toggleCaption(){@CAPTION@}
    boolean back(boolean invoked){@BACK@ return true;}
    void toggleSender(){
        class Caption {void setState(boolean a,boolean b){}}
        Caption captionButton=null;
        @SENDER@
    }
    class Preview {
        IllgramForward illgramPendingForward;
        boolean closing;
        boolean isShowing(){return !closing;}
        void dismiss(boolean b){closing=true;}
        void removeForward(){@REMOVE@}
        @CHANGE@
        @CLOSED@
    }
    @SEND@
            });
        }
        @ACCEPT@
        if (dialog_id==dids.get(0).dialogId) {
            @SAME@
            return true;
        }
        Bundle args=new Bundle();
        @OPEN@
        @TARGET@
        target=chatActivity;
        chatActivity.dialog_id=dids.get(0).dialogId;
        @PREVIEW@
        return true;
    }

    // 非递增顺序可同时发现按 ID 重排和按预览顺序倒排。
    static final MessageObject first=new MessageObject(45),middle=new MessageObject(12),last=new MessageObject(31);
    static final List<MessageObject> all=List.of(first,middle,last),remaining=List.of(first,last);
    void clean(){
        assert selectedMessagesIds[0].isEmpty() && selectedMessagesIds[1].isEmpty();
        assert forwardingMessage==null && forwardingMessageGroup==null;
    }
    static ChatActivity open(){
        ChatActivity source=new ChatActivity();
        source.selectedObject=middle;
        source.selectedObjectGroup=new Batch(all);
        source.start();
        assert source.picker.args.get("messagesCount").equals(3);
        assert source.picker.choose(19);
        assert !source.picker.choose(20);
        assert source.sent.isEmpty();
        source.clean();
        ChatActivity chat=source.target;
        assert chat.messagePreviewParams.hideForwardSendersName;
        assert chat.messagePreviewParams.forwardMessages.messages.equals(all);
        chat.click(1);
        return chat;
    }
    void closePreview(){
        picker=null;
        Preview preview=new Preview();
        forwardingPreviewView=preview;
        preview.selectAnotherChat(true);
        assert preview.closing && picker==null : "预览关闭前打开了选择器";
        forwardingPreviewView=null;
        preview.onFullDismiss(false);
        preview.onFullDismiss(false); // 重复通知不能重复打开。
    }
    DialogsActivity change(int count){
        closePreview();
        assert picker.args.get("messagesCount").equals(count);
        clean();
        return picker;
    }
    static void verify(boolean hidden){
        ChatActivity chat=open();
        if(!hidden)chat.toggleSender();
        var cancelled=chat.change(2);
        cancelled.finishFragment();
        assert !cancelled.choose(27) && chat.target==null && chat.sent.isEmpty();
        chat.clean();
        assert chat.change(2).choose(28);
        assert chat.messagePreviewParams.forwardMessages==null;
        var result=chat.target.messagePreviewParams;
        assert chat.sent.isEmpty() && result.hideForwardSendersName==hidden;
        assert result.forwardMessages.messages.equals(remaining) : result.forwardMessages.messages;
        chat.target.click(0);
        chat.target.click(1); // 仅剩一条，不能继续取消。
        assert chat.target.change(1).choose(29,30);
        assert chat.target.sent.equals(List.of(new Delivery(29,List.of(first),hidden,false),
                                               new Delivery(30,List.of(first),hidden,false))) : chat.target.sent;
        chat.target.clean();
    }
    static void verifyPrompt(long origin,String key){
        ChatActivity chat=new ChatActivity(){
            @Override TLRPC.Chat getChat(long id){return new TLRPC.Chat();}
        };
        var items=new ArrayList<MessageObject>();
        for(int id:new int[]{45,12,31})items.add(new MessageObject(id,origin));
        chat.illgramShowForward(new IllgramForward(0,chat.config.owner,origin,items,null));
        for(int count:new int[]{3,2,1}){
            if(count<3)chat.click(count-1);
            chat.title=chat.body=null;
            chat.openAnotherForward();
            assert ("messages="+count).equals(chat.title) && (key+" MessagesBold="+count).equals(chat.body)
                    : key+" 应显示 "+count+"，实际 "+chat.title+" / "+chat.body;
            assert chat.sent.isEmpty();
        }
    }
    // 在确认前获取真实发送检查，模拟回调返回前更换状态。失效不能消费当前预览。
    static void verifyConfirmation(){
        var chat=open();
        var input=chat.chatActivityEnterView=chat.new ChatActivityEnterView();
        var preview=chat.messagePreviewParams;
        var pending=chat.illgramForwardGuard(input);
        chat.protectedSource=true;
        assert !pending.getAsBoolean();
        chat.protectedSource=false;
        assert !pending.getAsBoolean() : "旧确认不可重放";
        pending=chat.illgramForwardGuard(input);
        chat.threadMessageId++;
        assert !pending.getAsBoolean();
        pending=chat.illgramForwardGuard(input);
        input.text="新评论";
        assert !pending.getAsBoolean();
        pending=chat.illgramForwardGuard(input);
        chat.click(0);
        assert !pending.getAsBoolean();
        assert chat.messagePreviewParams==preview && preview.getForwardedMessagesCount()==1;
        assert input.text.equals("新评论") && chat.order.isEmpty();
        pending=chat.illgramForwardGuard(input);
        assert pending.getAsBoolean() && !pending.getAsBoolean();
        pending=chat.illgramForwardGuard(input);
        chat.new Preview().removeForward();
        assert !pending.getAsBoolean() && chat.illgramForwardGuard(input)==null;
        assert input.text.equals("新评论") && chat.order.isEmpty();
    }
    static void verifyNativeConfirmation(boolean repeat,String change){
        var chat=nativePreview(repeat);
        chat.click(1);
        var input=chat.chatActivityEnterView=chat.new ChatActivityEnterView();
        var pending=chat.illgramForwardGuard(input);
        String label=(repeat?"复读":"普通转发")+"确认时"+change;
        try{
            switch(change){
                case "取消" -> chat.new Preview().removeForward();
                case "改勾选" -> chat.click(0);
                case "切号" -> UserConfig.selectedAccount=1;
                case "开始改选" -> {assert chat.change(2).delegate!=null && chat.target==null;}
                case "换收件人" -> {assert chat.change(2).choose(27) && chat.target!=null;}
                case "未变" -> {}
                default -> throw new AssertionError(change);
            }
            assert pending!=null : label+" 缺少原请求检查";
            assert pending.getAsBoolean()==change.equals("未变") : label;
            assert !pending.getAsBoolean() : label+" 重复确认";
            assert input.text.equals("评论") && chat.order.isEmpty() && chat.sent.isEmpty() : label;
        }finally{
            UserConfig.selectedAccount=0;
        }
    }
    static void verifyPaidRecipients(){
        var chat=open();
        var picker=chat.change(2);
        picker.comment="评论";
        AlertsCreator.prices=Map.of(27L,3L,-71L,5L);
        try {
            for(boolean photo:new boolean[]{true,false}){
                AlertsCreator.beforeConfirm=()->{
                    assert chat.order.isEmpty();
                    if(photo)chat.group.photos=false; else chat.group.plain=false;
                };
                picker.choose(27,-71);
                assert chat.order.isEmpty() && chat.sent.isEmpty() : "不能向第一个收件人先发出评论";
                assert picker.delegate!=null && !picker.isFinished;
                assert chat.messagePreviewParams.forwardMessages!=null && "评论".contentEquals(picker.comment);
                chat.group.photos=chat.group.plain=true;
            }
            AlertsCreator.beforeConfirm=()->{};
            assert picker.choose(27,-71);
            assert chat.order.equals(List.of("评论:27:3","转发:27:3","评论:-71:5","转发:-71:5")) : chat.order;
            assert chat.sent.size()==2 && picker.isFinished;
        } finally {
            AlertsCreator.prices=null;
            AlertsCreator.beforeConfirm=()->{};
        }
    }
    static void rejectChangedTarget(int type,long target,Consumer<ChatActivity> change){
        var chat=open();
        var picker=chat.change(2);
        picker.comment="评论";
        first.type=type;
        try {
            AlertsCreator.beforeConfirm=()->change.accept(chat);
            picker.choose(27,target);
            assert chat.order.isEmpty() && chat.sent.isEmpty() : chat.order;
            assert picker.delegate!=null && !picker.isFinished;
            assert chat.messagePreviewParams.getForwardedMessagesCount()==2;
        } finally {
            first.type=MessageObject.PHOTO;
            AlertsCreator.beforeConfirm=()->{};
        }
    }
    static ChatActivity nativePreview(boolean repeat){
        var source=new ChatActivity();
        source.nativeCase=true;
        if(repeat){
            source.selectedObject=middle;
            source.selectedObjectGroup=new Batch(all);
            source.chatActivityEnterView=source.new ChatActivityEnterView();
            source.chatActivityEnterView.text="";
            source.repeat();
            assert source.illgramRepeatPreview.get()==source.messagePreviewParams;
            return source;
        }
        source.forwardingMessage=middle;
        source.forwardingMessageGroup=new Batch(all);
        var picker=new DialogsActivity(new Bundle());
        picker.setDelegate(source);
        picker.tap(19);
        assert source.sent.isEmpty();
        var target=source.target;
        target.nativeCase=true;
        assert !target.messagePreviewParams.hideForwardSendersName;
        target.toggleSender();
        return target;
    }
    static void changeNative(boolean repeat,boolean caption,String route){
        var chat=nativePreview(repeat);
        chat.click(1);
        if(caption)chat.toggleCaption();
        assert chat.messagePreviewParams.getForwardedMessagesCount()==2;
        assert chat.messagePreviewParams.hideForwardSendersName && chat.messagePreviewParams.hideCaption==caption;
        Preview preview=chat.forwardingPreviewView=chat.new Preview();
        preview.selectAnotherChat(true);
        assert preview.closing && chat.order.isEmpty();
        boolean early=chat.picker!=null;
        chat.forwardingPreviewView=null;
        preview.onFullDismiss(false);
        var picker=chat.picker;
        assert picker!=null;
        long[] ids=switch(route){
            case "多人" -> new long[]{27,28};
            case "收藏" -> new long[]{101};
            default -> new long[]{27};
        };
        if(route.equals("单人")){
            picker.tap(ids[0]);
            assert chat.order.isEmpty() && chat.target!=null;
            chat=chat.target;
            chat.submitPreview();
        }else{
            if(route.equals("附评论"))picker.comment="评论";
            assert picker.choose(ids);
        }
        var expected=new ArrayList<Delivery>();
        var order=new ArrayList<String>();
        for(long id:ids){
            expected.add(new Delivery(id,remaining,true,caption));
            if(picker.comment!=null)order.add("评论:"+id+":0");
            order.add("转发:"+id+":0");
        }
        String label=(repeat?"复读":"普通隐藏发送者")+" "+route+" 隐藏说明="+caption;
        assert chat.sent.equals(expected) && chat.order.equals(order)
                : label+" 实际提交 "+chat.sent+" 顺序 "+chat.order;
        assert !early && picker.args.get("messagesCount").equals(2) : label+" 退场或数量错误";
    }
    static void verifyNativeChanges(){
        var failures=new AssertionError("改接收人后应仅转发 [45,31]，保留匿名和说明选项");
        for(boolean repeat:new boolean[]{false,true})
            for(boolean caption:new boolean[]{false,true})
                for(String route:List.of("单人","多人","收藏","附评论")){
                    try{changeNative(repeat,caption,route);}
                    catch(AssertionError failure){failures.addSuppressed(failure);}
                }
        if(failures.getSuppressed().length!=0)throw failures;
    }
    // 改选后的付费确认期间出现来源限制或必须显示出处的媒体，不能先发送评论。
    static void rejectNativeChange(int reason){
        var chat=nativePreview(false);
        chat.click(1);
        var picker=chat.change(2);
        picker.comment="评论";
        int errors=BulletinFactory.errors;
        try{
            AlertsCreator.beforeConfirm=()->{
                switch(reason){
                    case 0 -> chat.protectedSource=true;
                    case 1 -> last.noforwards=true;
                    case 2 -> last.media=new TLRPC.TL_messageMediaWidget();
                    case 3 -> last.extended=new TLRPC.TL_messageMediaWidget();
                }
            };
            picker.choose(27,28);
            assert chat.order.isEmpty() && chat.sent.isEmpty() : reason+" "+chat.order;
            assert picker.delegate!=null && !picker.isFinished;
            assert chat.messagePreviewParams.getForwardedMessagesCount()==2;
            if(reason==2 || reason==3){
                String hint=BulletinFactory.lastError;
                assert BulletinFactory.errors==errors+1 && hint.contains("组件") && hint.contains("发送者")
                        : "组件消息必须明确解释为何无法隐藏发送者，实际提示："+hint;
            }
        }finally{
            last.noforwards=false;
            last.media=last.extended=null;
            AlertsCreator.beforeConfirm=()->{};
        }
    }
    static void verifyBubble(){
        var source=new ChatActivity();
        source.bubble=true;
        source.selectedObject=middle;
        source.selectedObjectGroup=new Batch(all);
        UserConfig.selectedAccount=1;
        try{
            int errors=BulletinFactory.errors;
            source.start();
            assert source.picker!=null && source.picker.getCurrentAccount()==0 && source.picker.bubble;
            source.picker.tap(19);
            var page=source.target;
            assert page!=null && page.currentAccount==0 && page.bubble && UserConfig.selectedAccount==1;
            page.click(1);
            var input=page.chatActivityEnterView=page.new ChatActivityEnterView();
            var pending=page.illgramForwardGuard(input);
            assert pending.getAsBoolean() && BulletinFactory.errors==errors;
            pending=page.illgramForwardGuard(input);
            page.config.owner++;
            assert !pending.getAsBoolean() && BulletinFactory.errors==errors+1;
            assert page.sent.isEmpty() && page.messagePreviewParams.getForwardedMessagesCount()==2;
            page.config.owner--;
            page.protectedSource=true;
            assert !page.illgramForwardGuard(input).getAsBoolean() && BulletinFactory.errors==errors+2;
            page.protectedSource=false;
            var picker=page.change(2);
            assert picker.getCurrentAccount()==0;
            assert picker.choose(27,28);
            assert page.sent.equals(List.of(new Delivery(27,remaining,true,false),
                                            new Delivery(28,remaining,true,false)));
            assert UserConfig.selectedAccount==1;
            source.picker=null;
            source.config.owner=0;
            int before=BulletinFactory.errors;
            source.start();
            assert source.picker==null && source.sent.isEmpty() && BulletinFactory.errors==before+1;
        }finally{
            UserConfig.selectedAccount=0;
        }
        var ordinary=open();
        ordinary.chatActivityEnterView=ordinary.new ChatActivityEnterView();
        var pending=ordinary.illgramForwardGuard(ordinary.chatActivityEnterView);
        UserConfig.selectedAccount=1;
        try{
            assert !pending.getAsBoolean() && ordinary.sent.isEmpty();
        }finally{
            UserConfig.selectedAccount=0;
        }
    }
    static void verifyFrozen(boolean bubble,boolean sourceChanged){
        int errors=BulletinFactory.errors;
        int freezes=AccountFrozenAlert.count;
        var chat=new ChatActivity();
        chat.selectedObject=middle;
        assert chat.illgramCanForwardSelection(false);
        chat.protectedSource=sourceChanged;
        chat.frozen=true;
        chat.bubble=bubble;
        AccountFrozenAlert.expected=true;
        if(bubble)UserConfig.selectedAccount=1;
        try{
            chat.start();
            assert chat.picker==null && chat.sent.isEmpty() && AccountFrozenAlert.count==freezes+1
                    : "冻结且来源权限变化时未优先提示冻结，来源禁转="+sourceChanged;
            assert BulletinFactory.errors==errors : "冻结说明不能与通用错误重复";
        }finally{
            AccountFrozenAlert.expected=false;
            UserConfig.selectedAccount=0;
        }
    }
    public static void main(String... args){
        verifyBubble();
        verifyFrozen(false,false);
        verifyFrozen(true,false);
        verifyFrozen(true,true);
        verifyNativeChanges();
        for(int reason=0;reason<4;reason++)rejectNativeChange(reason);
        rejectChangedTarget(MessageObject.VOICE,28,c->c.full.voice_messages_forbidden=true);
        rejectChangedTarget(MessageObject.ROUND,28,c->c.full.voice_messages_forbidden=true);
        rejectChangedTarget(MessageObject.PHOTO,28,c->c.missing=true);
        rejectChangedTarget(MessageObject.PHOTO,-71,c->c.group.writable=false);
        verifyConfirmation();
        for(String change:List.of("未变","取消","改勾选","切号","开始改选","换收件人")){
            verifyNativeConfirmation(false,change);
            verifyNativeConfirmation(true,change);
        }
        verifyPaidRecipients();
        verifyPrompt(8,"CancelForwardPrivate");
        verifyPrompt(-8,"CancelForwardChat");
        verify(true);
        verify(false);
        ChatActivity chat=open();
        var retry=chat.change(2);
        chat.allowOpen=false; retry.tap(27);
        assert chat.target==null && chat.sent.isEmpty() && retry.delegate!=null : "目标不可打开后无法重新选择";
        chat.allowOpen=true; retry.tap(28);
        assert retry.delegate==null && chat.target.messagePreviewParams.hideForwardSendersName;
        assert chat.target.messagePreviewParams.forwardMessages.messages.equals(remaining);
        chat=open();
        chat.toggleCaption();
        var original=chat.messagePreviewParams;
        Preview preview=chat.forwardingPreviewView=chat.new Preview();
        assert !chat.back(false) && !preview.closing;
        assert !chat.back(true) && preview.closing;
        chat.forwardingPreviewView=null;
        preview.onFullDismiss(true);
        assert chat.picker==null && chat.messagePreviewParams==original && chat.sent.isEmpty();
        assert chat.change(2).choose(19);
        assert chat.messagePreviewParams!=original && chat.messagePreviewParams.hideCaption;
        assert chat.messagePreviewParams.forwardMessages.messages.equals(remaining);
        assert chat.change(2).choose(101); // 收藏走单目标直发分支。
        assert chat.sent.equals(List.of(new Delivery(101,remaining,true,true)));
        chat=open();
        chat.paused=true;
        chat.closePreview();
        assert chat.picker==null && chat.sent.isEmpty();
        chat=open();
        assert chat.change(2).choose(27,28);
        assert chat.sent.equals(List.of(new Delivery(27,remaining,true,false),
                                        new Delivery(28,remaining,true,false))) : chat.sent;
        chat=open();
        var stale=chat.change(2);
        chat.new Preview().removeForward();
        assert !chat.messagePreviewParams.hideForwardSendersName;
        assert !stale.choose(27,28) && chat.sent.isEmpty();
        for(boolean sameSlot:new boolean[]{true,false}){
            chat=open();
            var picker=chat.change(2);
            if(sameSlot)chat.config.owner++; else UserConfig.selectedAccount++;
            assert !picker.choose(27,28) && chat.target==null && chat.sent.isEmpty();
            chat.clean();
            UserConfig.selectedAccount=0;
        }
        ChatActivity pending=open();
        AlertsCreator.beforeConfirm=()->pending.new Preview().removeForward();
        pending.change(2).choose(27,28);
        assert pending.sent.isEmpty();
        ChatActivity replaced=open();
        AlertsCreator.beforeConfirm=()->UserConfig.selectedAccount++;
        replaced.change(2).choose(27,28);
        assert replaced.sent.isEmpty();
    }
}
"""
