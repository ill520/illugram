# SPDX-License-Identifier: GPL-2.0-or-later
"""离线执行真实菜单、编辑器和预览分支。界面控件、原生权限与消息均为合成替身。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from b8_sources import added_java, compile_run, PACKAGE
from mercury_sources import LAYERS, patched_sources

CHAT = PACKAGE + "ChatActivity.java"


def section(text, begin, end):
    start = text.index(begin)
    return text[start:text.index(end, start)]


def release_menu_sources(menu):
    # 正式菜单按登记表取标题。将原来的嵌套 org 替身拆成包，避免遮蔽真实类。
    from test_voice_text_draft import SERIALIZED
    registry = Path(__file__).resolve().parents[2] / "android/src/org/fluxgram/ui/SettingsRegistry.java"
    return {
        "Widgets.java": "import java.util.*;\n" + WIDGETS[WIDGETS.index("class Context {}"):],
        "org/telegram/tgnet/SerializedData.java": SERIALIZED,
        "org/fluxgram/ui/SettingsRegistry.java": registry.read_text(encoding="utf-8"),
        "org/fluxgram/ui/UiText.java": """package org.fluxgram.ui;
public class UiText { public static String pick(String zh, String en) { return zh; } }""",
        "IllgramMenuOptions.java": "import java.util.*;\n" + menu[menu.index("public final class"):],
    }


def draft_callbacks(chat, field, media):
    # 执行宿主的通知、草稿覆盖/清空条件和关闭面板时的转发逻辑。只合成无实体纯文字草稿。
    parts = {
        "REQUEST": section(chat, "private static final class IllgramForward ", "private boolean illgramCheckForward("),
        "PREVIEW": section(chat, "private void illgramShowForward(", "private boolean illgramOrdinaryMessage("),
        "EDIT": section(chat, "public void onTextChanged(final CharSequence text, boolean bigChange, boolean fromDraft) {",
                        "MediaController.getInstance().setInputFieldHasText(") + "}",
        "SAVE": section(chat, "public void saveDraft() {", "public long getDraftThreadId()"),
        "GETDRAFT": section(field, "public CharSequence getDraftMessage()", "public CharSequence getFieldText()"),
        "PAUSE": section(chat, "saveDraft();\n            pausedDraft =", "getMessagesController().cancelTyping("),
        "RESUME": section(chat, "final boolean draftChanged = pausedDraftSaved", "applyChatLinkMessageMaybe();"),
        "COMPARE": section(media[media.index("TLRPC.DraftMessage currentDraft = threads == null"):],
                           "if (!clean) {", "saveDraft(dialogId, threadId, draftMessage, replyToMessage, false);"),
        "ENTITIES": section(media, "private static boolean draftEntitiesEqual(", "private static boolean richMessageEquals("),
        "CANCEL": section(chat[chat.index("builder.setPositiveButton(LocaleController.getString(R.string.CancelForwarding)"):],
                          "forbidForwardingWithDismiss = false;", "});"),
        "REMOVE": section(chat[chat.index("protected void removeForward() {"):],
                          "messagePreviewParams.updateForward(null, dialog_id);", "\n            }"),
        "FALLBACK": section(chat, "public void fallbackFieldPanel()", "private boolean keyboardWasVisible;"),
        "NOTIFY": section(chat, "if (id == NotificationCenter.newDraftReceived)",
                          "} else if (id == NotificationCenter.pinnedInfoDidLoad)") + "}",
        "APPLY": section(chat, "public void applyDraftMaybe(boolean canClear) {",
                         "TLRPC.DraftMessage draftMessage = null;"),
        "READ": section(field, "public CharSequence getFieldText() {", "public void openRichEditor()"),
        "CONDITION": section(chat, "if ((forceSet && draftMessage != null)", "if (voiceDraft != null)"),
        "SET": section(chat, "message = draftMessage.message;\n                }\n\n                chatActivityEnterView",
                       'if (getArguments().getBoolean("hasUrl"'),
        "CLEAR": section(chat, "} else if (canClear && draftMessage == null)",
                         "if (/*messageSuggestionParams == null &&*/"),
        "HIDE": section(chat, "public void hideFieldPanel(boolean animated)", "public void showFieldPanelForWebPage("),
        "SENT": chat[chat.rindex("\n\n", 0, chat.index("hideFieldPanel(notify, scheduleDate, payStars, true);")):
                     chat.index("if (chatActivityEnterView != null && chatActivityEnterView.getEmojiView() != null)",
                                chat.index("hideFieldPanel(notify, scheduleDate, payStars, true);"))],
        "FORWARD": section(chat, "if (messagePreviewParams != null && messagePreviewParams.forwardMessages != null) {\n"
                           "                forbidForwardingWithDismiss = false;", "chatActivityEnterView.setForceShowSendButton(false, animated);"),
    }
    code = DRAFT
    for name, body in parts.items():
        code = code.replace("@" + name + "@", body)
    return code


class MenuTest(unittest.TestCase):
    def test_menu(self):
        with tempfile.TemporaryDirectory(prefix="menu-") as tmp:
            path = Path(tmp) / CHAT
            path.parent.mkdir(parents=True)
            chat, field, media, alert = patched_sources(CHAT, PACKAGE + "Components/ChatActivityEnterView.java",
                    "TMessagesProj/src/main/java/org/telegram/messenger/MediaDataController.java",
                    PACKAGE + "ActionBar/AlertDialog.java")
            path.write_text(chat, encoding="utf-8")
            if "b8-menu" not in LAYERS["CORE"]:
                enter = PACKAGE + "Components/ChatActivityEnterView.java"
                enter_path = Path(tmp) / enter
                enter_path.parent.mkdir(parents=True, exist_ok=True)
                enter_path.write_text(field, encoding="utf-8")
                subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + CHAT, "--include=" + enter,
                                LAYERS["LAYERS"] / "b8-menu.patch"], cwd=tmp, check=True)
                field = enter_path.read_text(encoding="utf-8")
            source = path.read_text(encoding="utf-8")
            options = added_java(tmp, "menu", "IllgramMenuOptions")
            constants = re.findall(r"public final static int OPTION_(?:COPY|EDIT|TRANSLATE|REPLY|FORWARD|DELETE) = \d+;", source)
            self.assertEqual(len(constants), 6)
            gate = section(source, 'if (!suggestEdit && selectedObject != null && optionsView == null',
                           'if (options.isEmpty() && optionsView == null)')
            methods = section(source, 'private boolean illgramOrdinaryMessage(', 'private void processSelectedOption(')
            click = section(source, "case IllgramMenuOptions.DETAILS:", "case IllgramMenuOptions.WITHOUT_SENDER:")
            popup = section(source, "final IllgramForwardPreview illgramPreview =", "TextView button = (TextView) dialog.getButton")
            negative = section(alert, "if (negativeButtonListener != null) {\n                        negativeButtonListener.onClick(AlertDialog.this, Dialog.BUTTON_NEGATIVE);",
                               "                });")
            has_text = section(field, "public boolean hasText() {", "\n    }") + "\n    }"
            # 取真实输入框的取文、发送、清空及通知转发分支，网络终点只作计数。
            send = section(field, 'CharSequence message = messageEditText == null ? "" : messageEditText.getTextToUse();', '\n')
            send_start = field.index("if (processSendingText(message, notify, scheduleDate, scheduleRepeatPeriod, payStars))")
            send += field[field.rindex("            }\n", 0, send_start) + len("            }\n"):send_start]
            send += section(field[send_start:], "if (processSendingText(", "                } else {") + "}\n"
            send += section(field[send_start:], "} else if (forceShowSendButton) {", "            updateSendButtonPaid();")
            self.assertIn("if (processSendingText(message, notify, scheduleDate, scheduleRepeatPeriod, payStars))", field)
            self.assertIn("forwardMessages(messagesToForward, messagePreviewParams.hideForwardSendersName,", source)
            self.assertIn("illgramChooseForward(new IllgramForward(currentAccount, getUserConfig().getClientUserId(), dialog_id, batch, null))", source)
            self.assertIn("final boolean hideSender = request != null && request.hideSender;", source)
            self.assertIn("sendMessage(fmessages, did, hideSender, hideCaption, notify,", source)
            self.assertEqual(source.count("illgramShowForward(request);"), 2)
            self.assertEqual(source.count("illgramForwardPreview(fmessages, false);"), 2)
            menu = "import java.util.*;\n" + options[options.index("public final class IllgramMenuOptions"):]
            probe = (HOST + "\n".join(constants) + has_text + methods + draft_callbacks(source, field, media)
                     + "void pressSend() { if (!preview) return; " + send + "}\n"
                     + "void render() {" + gate + " }\nvoid click(int option) { switch (option) {"
                     + click + "}}\n" + CONFIRM.replace("@POPUP@", popup) + CASES)
            compile_run(tmp, {"IllgramMenuOptions.java": menu, "ChatActivity.java": probe,
                              "Widgets.java": WIDGETS.replace("/*负按钮*/", negative)}, "ChatActivity")


HOST = """
import java.util.*;
class IllgramFeatures {
    static boolean enabled;
    static int order, hidden;
    static boolean on(String key) { assert key.equals("menu"); return enabled; }
    static int value(String key, int fallback) {
        assert fallback == 0 && (key.equals("menu_order") || key.equals("menu_hidden"));
        return key.equals("menu_order") ? order : hidden;
    }
    static void saveMenu(int o, int h) { order = o; hidden = h; }
}
class TLRPC {
    static class MessageEntity {
        void serializeToStream(org.telegram.tgnet.SerializedData out){throw new AssertionError("仅覆盖纯文字");}
    }
    static class Reply {
        int reply_to_msg_id;
        void serializeToStream(org.telegram.tgnet.SerializedData out){out.bytes=java.nio.ByteBuffer.allocate(4).putInt(reply_to_msg_id).array();}
    }
    static class TL_messageMediaWidget {}
    static class DraftMessage {
        TL_iv.RichMessage rich_message;
        ArrayList<MessageEntity> entities=new ArrayList<>();
        Object media, ai_style; boolean invert_media;
        void serializeToStream(org.telegram.tgnet.SerializedData out){throw new AssertionError("仅覆盖纯文字");}
        Reply reply_to; Object suggested_post; boolean no_webpage; long effect;
        String message; int date;
        DraftMessage(String message, int date) { this.message=message; this.date=date; }
    }
}
class TL_iv {static class RichMessage {}}
class TextUtils {static boolean isEmpty(CharSequence v){return v==null || v.length()==0;}}
class View {
    static int VISIBLE=0; int getVisibility(){return 8;}
    interface OnAttachStateChangeListener {
        void onViewAttachedToWindow(View v);
        void onViewDetachedFromWindow(View v);
    }
    List<OnAttachStateChangeListener> listeners=new ArrayList<>();
    View getContentView(){return this;}
    void addOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.add(l);}
    void removeOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.remove(l);}
    void detach(){for(var l:List.copyOf(listeners)) l.onViewDetachedFromWindow(this);}
}
class MessageObject {
    boolean deleted, isTopicMainMessage; Object replyToForumTopic;
    static class Group { ArrayList<MessageObject> messages = new ArrayList<>(); }
    static final int TYPE_PAID_MEDIA=21, TYPE_TEXT=0, TYPE_ARTICLE=22;
    MessageObject messageOwner=this;
    boolean locked, noForward, mgDeletedGhost, isMediaSpoilersRevealed, edit_hide, sensitive, ephemeral;
    int type, contentType, currentAccount, date=1, edit_date=2, views=3;
    boolean noforwards, roundOnce, voiceOnce;
    boolean isRoundOnce(){return roundOnce;} boolean isVoiceOnce(){return voiceOnce;}
    String message="private synthetic"; Object action, media, extended;
    static Object getMedia(MessageObject m) { return m.extended == null ? m.media : m.extended; }
    int getId() { return 53; } long getDialogId() { return 8; }
    boolean isSponsored() { return false; } boolean isEphemeral() { return ephemeral; }
    boolean isSecret() { return false; } boolean isSecretMedia() { return false; }
    boolean isExpiredStory() { return false; } boolean isSending() { return false; }
    boolean isEditing() { return false; } boolean isHiddenSensitive() { return sensitive; }
    boolean canForwardMessage() { return !locked && !noForward; } boolean isDice() { return false; }
    boolean isPoll() { return false; } boolean isTodo() { return false; }
    boolean isInvoice() { return false; } boolean isPaidSuggestedPostProtected() { return false; }
}
class UserConfig {static int selectedAccount;}
class Activity extends Context {
    boolean destroyed;
    boolean isFinishing(){return false;}
    boolean isDestroyed(){return destroyed;}
}
class BulletinFactory {
    static MenuHost of(MenuHost host){return host;}
}
class MenuHost extends BaseFragment {
    Activity activity=new Activity();
    Activity getParentActivity(){return activity;}
    View scrimPopupWindow;
    boolean filtered,paused,busy,isFinished,last=true;
    long mergeDialogId=-1;
    String warning;
    static class Index extends HashMap<Integer,MessageObject> {}
    Index[] messagesDict={new Index(),new Index()};
    Index filteredMessagesDict=new Index();
    boolean isFiltered(){return filtered;}
    boolean isPaused(){return paused;}
    boolean isFinishing(){return false;}
    boolean isLastFragment(){return last;}
    Object getVisibleDialog(){return busy ? this : dialog;}
    MenuHost createErrorBulletin(String text){warning=text;return this;}
    void show(){}
}
class MessagePreviewParams {
    MessagePreviewParams(boolean a, boolean b, boolean c) {}
    boolean hideForwardSendersName, hideCaption;
    static class Selection {
        final ArrayList<MessageObject> messages;
        Selection(ArrayList<MessageObject> messages){this.messages=messages;}
        void getSelectedMessages(ArrayList<MessageObject> out) { out.addAll(messages); }
    }
    Selection forwardMessages;
    void updateForward(ArrayList<MessageObject> batch,long peer){assert batch==null;forwardMessages=null;}
    void attach(Object ignored) {}
}
class ChatActivity extends MenuHost {
    int currentAccount, chatMode, MODE_DEFAULT=0;
    boolean bubble,paused;
    boolean isInBubbleMode(){return bubble;}
    boolean isPaused(){return paused;}
    Object themeDelegate;
    static class BulletinFactory {
        static int errors;
        static BulletinFactory of(Object owner){return new BulletinFactory();}
        BulletinFactory createErrorBulletin(String text){return createErrorBulletin(text,null);}
        BulletinFactory createErrorBulletin(String text,Object theme){
            assert !text.isEmpty() && !text.contains("private synthetic");
            return this;
        }
        void show(){errors++;}
    }
    long dialog_id=8;
    boolean suggestEdit, secret, send=true, frozen, preview, hideSenderFlag=true, richDraft;
    class DraftBox {
        String text="";
        CharSequence getText(){return text;}
        CharSequence getTextToUse(){return text;}
        int length(){return text.length();}
        void setText(String value){text=value;onTextChanged(text,true,false);}
    }
    DraftBox messageEditText=new DraftBox();
    ChatActivity delegate=this;
    int textSends, forwardSends, scheduleDate, scheduleRepeatPeriod, payStars;
    boolean notify;
    boolean processSendingText(CharSequence m, boolean n, int d, int r, int p) {
        if (m.length()==0) return false;
        textSends++; incoming=null; return true;
    }
    boolean hasForwardingMessages(){return preview;}
    boolean isInScheduleMode(){return false;}
    boolean forceShowSendButton=true,explicitSend;
    ChatActivity parentFragment=this;
    MessageObject replyingMessageObject, threadMessageObject;
    Object replyingQuote, foundWebPage;
    ChatActivity messageSuggestionParams,currentEncryptedChat;
    int layer;
    Object toTl(){return null;}
    boolean isRichDraftActive() {return richDraft;}
    boolean isTopViewVisible() {return false;}
    Object optionsView, currentChat, editingMessageObject, forwardingPreviewView;
    MessagePreviewParams messagePreviewParams;
    MessageObject selectedObject=new MessageObject();
    { messagesDict[0].put(selectedObject.getId(),selectedObject); }
    MessageObject.Group selectedObjectGroup;
    ChatActivity chatActivityEnterView=this;
    ArrayList<Integer> icons=new ArrayList<>(), options=new ArrayList<>();
    ArrayList<CharSequence> items=new ArrayList<>();
    ArrayList<MessageObject> fmessages=new ArrayList<>();
    static class ChatObject {
        static boolean canManageMonoForum(int account, Object chat) {return false;}
        static boolean isMonoForum(Object chat) { return false; }
        static boolean canSendMessages(Object chat) { return true; }
        static boolean canSendPlain(Object chat) { return true; }
    }
    static class SendMessagesHelper { static int canSendMessageToChat(Object c, MessageObject m) { return 0; } }
    static class UserObject { static int VERIFY=12; }
    static class AccountFrozenAlert {
        static void show(int a) {}
        static void show(Object activity,int account,Object theme) {}
    }
    static class R {
        static class string { static int OK=1, CancelForwarding=2, ShowForwardingOptions=3; }
        static class drawable { static int msg_retry=71, msg_forward_replace=72, msg_info=73; }
    }
    static class LocaleController {
        static String getString(int key) { return "OK"; }
        static String formatDateTime(int n, boolean b) { return "time"+n; }
    }
    boolean isSecretChat() { return secret; } boolean isInPreviewMode() { return false; }
    boolean canSaveSelectedMessage(MessageObject m) {
        return !m.locked && !isPeerNoForwards() && !m.noforwards && !m.isRoundOnce() && !m.isVoiceOnce();
    }
    boolean canSendMessage() { return send; } boolean hasAudioToSend() { return false; }
    boolean premium;
    long protectedPeer;
    boolean isPremium() {return premium;}
    boolean isPeerNoForwards() { return isPeerNoForwards(dialog_id); }
    boolean isPeerNoForwards(long did) { return did==protectedPeer; }
    ChatActivity getMessagesController() { return this; } boolean isFrozen() { return frozen; }
    void showFieldPanelForForward(boolean show, ArrayList<MessageObject> batch) {
        assert show && batch.contains(selectedObject);
        if (messagePreviewParams!=null) messagePreviewParams.forwardMessages=new MessagePreviewParams.Selection(batch);
        preview=true;
    }
"""

DRAFT = """
    static class SerializedData extends org.telegram.tgnet.SerializedData {}
    static class FileLog {static void e(Exception error){throw new AssertionError(error);}}
    @ENTITIES@
    static class DialogsActivity {
        boolean isFinished;
        boolean isRemovingFromStack(){return false;}
        int getCurrentAccount(){return UserConfig.selectedAccount;}
    }
    @REQUEST@
    @PREVIEW@
    IllgramForward forwardRequest() {
        return hideSenderFlag ? new IllgramForward(currentAccount,getClientUserId(),dialog_id,fmessages,null) : null;
    }
    boolean confirm() {
        IllgramForward request=forwardRequest();
        return request==null || illgramForwardValid(request,null);
    }
    static class NotificationCenter { static final int newDraftReceived=44; }
    int MODE_SUGGESTIONS=11, MODE_SAVED=12, threadMessageId, syncForwards;
    boolean forbidForwardingWithDismiss;
    ChatActivity getUserConfig(){return this;}
    long getClientUserId(){return 91;} long getDialogId(){return dialog_id;} long getSavedDialogId(){return 92;}
    TLRPC.DraftMessage incoming;
    View bottomChannelButtonsLayout=new View();
    boolean ignoreAttachOnPause,ignoreDraft;
    CharSequence draftMessage;
    int writes, clears;
    ChatActivity getMediaDataController(){return this;}
    long computeDraftThreadId(MessageObject reply){return threadMessageId;}
    TLRPC.DraftMessage getDraft(long did,long thread){assert did==dialog_id && thread==threadMessageId;return incoming;}
    boolean isMessageWebPageSearchEnabled(){return true;}
    long getEffectId(){return 0;}
    ArrayList<TLRPC.MessageEntity> getEntities(CharSequence[] text,boolean a, boolean b){return null;}
    boolean replyToEquals(Object a,Object b){return Objects.equals(a,b);}
    boolean suggestedPostEquals(Object a,Object b){return Objects.equals(a,b);}
    boolean richMessageEquals(Object a,Object b){return Objects.equals(a,b);}
    void saveDraft(long did,long thread,CharSequence text,Object entities,Object reply,Object quote,Object params,
                   long effect,boolean noWebpage,boolean clean,TL_iv.RichMessage rich){
        assert reply==null && quote==null && params==null && rich==null;
        TLRPC.DraftMessage draftMessage=new TLRPC.DraftMessage(text==null?"":text.toString(),103);
        TLRPC.DraftMessage currentDraft=getDraft(did,thread);
        @COMPARE@
        writes++;
        incoming=draftMessage;
        if (TextUtils.isEmpty(text)) {clears++;incoming=null;}
    }
    void pause(){@PAUSE@}
    void resume(){@RESUME@}
    void cancelRepeat(){@CANCEL@}
    void removeRepeat(){@REMOVE@}
    void showFieldPanelForSuggestionParams(Object o){throw new AssertionError();}
    void showFieldPanelForReplyQuote(Object a,Object b){throw new AssertionError();}
    void showFieldPanelForReply(Object m){throw new AssertionError();}
    void showFieldPanelForEdit(boolean b,Object m){throw new AssertionError();}
    void showFieldPanelForWebPage(boolean show,Object page,boolean cancel){
        assert messagePreviewParams.forwardMessages==null;
        if (show) {assert page==foundWebPage;preview=false;return;}
        assert cancel;
        preview=false;
        if (forwardingPreviewView==null) messagePreviewParams=null;
    }
    @GETDRAFT@
    @SAVE@
    @FALLBACK@
    void syncDraft(String value) {
        incoming = value == null ? null : new TLRPC.DraftMessage(value, 101);
        Object[] args = {dialog_id};
        int id = NotificationCenter.newDraftReceived;
        @NOTIFY@
    }
    @READ@
    @EDIT@
    void setFieldText(CharSequence s, boolean... flags){
        messageEditText.text=s.toString();
        onTextChanged(s,true,flags.length>1 && flags[1]);
    }
    void setEffectId(int effect){}
    @APPLY@
        Long topicId=null;
        TLRPC.DraftMessage draftMessage=incoming;
        @CONDITION@
            if (draftMessage != null) {
                CharSequence message;
                { @SET@
            }
        @CLEAR@
    }
    @HIDE@
    void onMessageSend(CharSequence message, boolean notify, int scheduleDate, int r, int payStars) {
        explicitSend=true;
        @SENT@
        explicitSend=false;
    }
    void showFieldPanel(boolean show, Object a, Object b, Object c, Object d, boolean notify, int scheduleDate,
                        Object quote, boolean cancel, long payStars, boolean animated) {
        assert !show;
        @FORWARD@
        preview=false;
    }
    void forwardMessages(ArrayList<MessageObject> selected, boolean hidden, boolean caption, boolean notify,
                         int date, long stars) {
        assert selected.contains(selectedObject);
        if (explicitSend) forwardSends++; else syncForwards++;
    }
"""

CONFIRM = """
    static class MessagePreviewView {static final int TAB_FORWARD=3;}
    int opened;
    ChatActivity getParentLayout(){return this;}
    ChatActivity getLastFragment(){return this;}
    boolean illgramCheckForward(IllgramForward request, DialogsActivity picker){
        return illgramForwardValid(request,picker);
    }
    void openForwardingPreview(int tab){
        assert tab==MessagePreviewView.TAB_FORWARD && dialog.closed : "关闭确认框前重开预览";
        opened++;
    }
    void showDialog(AlertDialog popup){throw new AssertionError("丢失确认框关闭回调");}
    void showDialog(AlertDialog popup, java.util.function.Consumer<AlertDialog> closed){
        dialog=(AlertDialog.Builder)popup;
        popup.onClosed=closed;
    }
    void openAnotherForward(){
        AlertDialog.Builder builder=new AlertDialog.Builder(getParentActivity(),getResourceProvider());
        @POPUP@
    }
    void checkCancelDialog(){
        IllgramFeatures.enabled=true;
        fmessages.add(selectedObject);
        illgramShowForward(forwardRequest());
        MessagePreviewParams original=messagePreviewParams;
        openAnotherForward(); dialog.close();
        assert opened==0 && original==messagePreviewParams;
        openAnotherForward(); dialog.pressOptions();
        assert opened==0 && dialog.closing;
        dialog.close(); assert opened==1 && original==messagePreviewParams;
        openAnotherForward(); dialog.pressOptions(); paused=true; dialog.close(); paused=false;
        assert opened==1;
        openAnotherForward(); dialog.pressOptions(); UserConfig.selectedAccount=1;
        dialog.close(); UserConfig.selectedAccount=0; assert opened==1;
        openAnotherForward(); dialog.pressOptions(); illgramShowForward(forwardRequest()); dialog.close();
        assert opened==1 && original!=messagePreviewParams;
        openAnotherForward(); dialog.save.click(dialog,1); dialog.close();
        assert messagePreviewParams==null && !preview && opened==1;
        illgramShowForward(forwardRequest());
        illgramForwardPreview(fmessages,false);
        assert preview && messagePreviewParams==null && syncForwards==0 && forwardSends==0;
    }
    void backFromPicker(){
        IllgramFeatures.enabled=true;
        fmessages.add(selectedObject);
        illgramShowForward(forwardRequest());
        MessagePreviewParams original=messagePreviewParams;
        messageEditText.setText("待转发的评论");
        pause();
        incoming=null; // 选择收件人期间，另一端清除了已同步的评论草稿。
        resume();
        assert syncForwards==0 && forwardSends==0 : "返回选人页时触发转发 "+syncForwards;
        assert preview && messagePreviewParams==original && original.hideForwardSendersName;
        pressSend();
        assert forwardSends==1 && syncForwards==0;
    }
    void clearOrdinaryDraft(boolean background){
        // 普通转发的容器由原生面板创建，既不是复读也不是“不带出处转发”。
        IllgramFeatures.enabled=true;
        messagePreviewParams=new MessagePreviewParams(false,false,false);
        illgramForwardPreview(new ArrayList<>(List.of(selectedObject)),false);
        assert preview && !illgramRepeating() && messagePreviewParams.forwardMessages!=null;
        syncDraft("普通转发评论");
        assert "普通转发评论".equals(messageEditText.text);
        if(background){
            pause();
            assert incoming!=null;
            incoming=null;
            resume();
        }else{
            syncDraft(null);
        }
        assert !hasText() && incoming==null;
        assert textSends==0 && forwardSends==0 && syncForwards==0
                : (background?"后台返回":"前台通知")+"清稿时未经点击转发 "+syncForwards+" 次";
    }
"""

CASES = """
    void init(int... ids) {
        icons.clear(); items.clear(); options.clear();
        for (int id : ids) { icons.add(id+100); items.add("item"+id); options.add(id); }
        render();
    }
    TextView control(int row, int col) { return ((LinearLayout)dialog.list.rows.get(row)).rows.get(col); }
    void protectDraft() {
        IllgramFeatures.enabled=true;
        init(2); assert options.contains(708822);
        messageEditText.setText("synthetic unsent text");
        click(708822);
        pressSend();
        assert textSends==0 && forwardSends==0 : "draft sent="+textSends+", forward triggered="+forwardSends;
        assert !preview && messagePreviewParams==null : "repeat included draft";
        assert messageEditText.text.equals("synthetic unsent text") && dialog.message.contains("草稿");
        messageEditText.setText("");
        MessageObject reply=replyingMessageObject=new MessageObject();
        MessagePreviewParams saved=messagePreviewParams=new MessagePreviewParams(false,false,false);
        dialog=null; click(708822);
        assert !preview && dialog.message.contains("回复") && replyingMessageObject==reply && messagePreviewParams==saved;
        replyingMessageObject=null;
        Object quote=replyingQuote=new Object(); click(708822);
        assert !preview && replyingQuote==quote && messagePreviewParams==saved;
        replyingQuote=null; richDraft=true; click(708822); assert !preview && richDraft;
        richDraft=false;
        replyingMessageObject=threadMessageObject=new MessageObject();
        click(708822); assert preview && messagePreviewParams.hideForwardSendersName;
        // 阳性对照：用户主动在已打开的预览中添加文字时，原生发送仍包含文字。
        messageEditText.setText("synthetic comment");
        pressSend(); assert textSends==1 && forwardSends==1 && !hasText();
    }
    void pauseDuringRepeat(boolean remove) {
        IllgramFeatures.enabled=true;
        threadMessageId=24;
        click(708822); assert preview;
        syncDraft("异端初稿");
        TLRPC.DraftMessage stored=incoming;
        IllgramFeatures.enabled=false;
        pause();
        assert incoming==stored && clears==0 && writes==0 : "后台保存覆盖了异端草稿，清空次数="+clears;
        syncDraft("异端更新");
        resume();
        assert !hasText() && preview && syncForwards==0;
        if (remove) {forwardingPreviewView=new Object();removeRepeat();}
        else cancelRepeat();
        assert !preview && messageEditText.text.equals("异端更新") : "取消复读后未恢复最新草稿";
        pause(); resume();
        assert writes==0 && incoming.message.equals("异端更新") && syncForwards==0;
        messageEditText.setText(""); pause();
        assert incoming==null && clears==1 : "取消后未恢复正常删除";
    }
    void cancelWithoutPause() {
        IllgramFeatures.enabled=true;
        click(708822); syncDraft("未显示的草稿");
        cancelRepeat(); pause();
        assert clears==0 && incoming!=null && messageEditText.text.equals("未显示的草稿")
                : "直接取消后切后台清空了草稿";
        messageEditText.setText("");pause();click(708822);
        syncDraft("旧稿");syncDraft(null);removeRepeat();
        assert !hasText() && incoming==null && syncForwards==0;
    }
    void retainLocalAndNative() {
        IllgramFeatures.enabled=true;
        click(708822);syncDraft("异端");
        messageEditText.setText("本机新输入");pause();resume();
        assert writes==0 && incoming.message.equals("异端") && messageEditText.text.equals("本机新输入");
        syncDraft("异端更新");cancelRepeat();
        assert messageEditText.text.equals("本机新输入") && syncForwards==0;
        pause();assert writes==0 && incoming.message.equals("异端更新");
        messageEditText.setText("");resume();assert messageEditText.text.equals("异端更新");
        illgramForwardPreview(new ArrayList<>(List.of(selectedObject)),true);
        messageEditText.setText("");pause();
        assert clears==1 && incoming==null : "普通转发的保存行为改变";
    }
    void draftConflict(boolean saveFirst) {
        IllgramFeatures.enabled=true;click(708822);messageEditText.setText("新评论");
        if (saveFirst) pause();
        syncDraft("异端后到");resume();pause();
        assert incoming.message.equals("异端后到") && messageEditText.text.equals("新评论");
        pressSend();
        assert dialog.message.contains("复制") && forwardSends==0 && textSends==0 && syncForwards==0;
        assert incoming.message.equals("异端后到") && messageEditText.text.equals("新评论");
        messageEditText.setText("");pressSend();
        assert textSends==0 && forwardSends==1 && !preview;
        pause();resume();
        assert clears==0 && incoming.message.equals("异端后到") && messageEditText.text.equals("异端后到");
    }
    void cancelWithLocalComment(boolean remove) {
        IllgramFeatures.enabled=true;
        click(708822);messageEditText.setText("本机评论");syncDraft("云稿一");
        if (remove) removeRepeat(); else cancelRepeat();
        IllgramFeatures.enabled=false;
        assert !preview && messageEditText.text.equals("本机评论") && incoming.message.equals("云稿一");
    }
    void newerDraftAfterCancel(boolean whilePaused) {
        cancelWithLocalComment(whilePaused);
        if (whilePaused) pause();
        syncDraft("云稿二");
        TLRPC.DraftMessage latest=incoming;
        if (whilePaused) resume();
        assert messageEditText.text.equals("本机评论") : "取消后后台同步覆盖了本机评论";
        pause();resume();
        assert writes==0 && incoming==latest && messageEditText.text.equals("本机评论")
                : "取消后暂停覆盖了新同步的草稿";
        messageEditText.setText("");pause();resume();
        assert incoming==latest && messageEditText.text.equals("云稿二") && writes==0 && syncForwards==0;
        messageEditText.setText("");pause();
        assert incoming==null && clears==1 : "已显示的新稿仍不能手动删除";
    }
    void resyncWithoutComment(boolean remove) {
        IllgramFeatures.enabled=true;
        click(708822);syncDraft("first");
        if (remove) removeRepeat(); else cancelRepeat();
        assert !preview && messageEditText.text.equals("first");
        IllgramFeatures.enabled=false;
        syncDraft("newest");
        TLRPC.DraftMessage latest=incoming;
        pause();
        assert writes==0 && incoming==latest && messageEditText.text.equals("newest")
                : (remove ? "移除转发" : "取消复读")+"后空评论回写旧稿";
        resume();syncDraft("继续更新");
        assert messageEditText.text.equals("继续更新") && syncForwards==0;
        messageEditText.setText("");pause();resume();
        assert incoming==null && clears==1 && !hasText();
    }
    void editRestoredDraft() {
        IllgramFeatures.enabled=true;
        click(708822);syncDraft("回填");cancelRepeat();
        messageEditText.setText("本机编辑");syncDraft("云端更新");
        pause();resume();
        assert incoming.message.equals("云端更新") && writes==0 && messageEditText.text.equals("本机编辑");
        messageEditText.setText("");pause();resume();
        assert messageEditText.text.equals("云端更新") && writes==0;
    }
    void sameDraftAfterCancel() {
        cancelWithLocalComment(false);
        TLRPC.DraftMessage same=incoming;
        applyDraftMaybe(true,true);pause();resume();
        assert incoming==same && messageEditText.text.equals("本机评论") && writes==0;
        messageEditText.setText("");pause();resume();
        assert incoming==same && messageEditText.text.equals("云稿一") && writes==0;
    }
    void clearedCommentAfterCancel() {
        cancelWithLocalComment(true);
        messageEditText.setText("");syncDraft("清空后新稿");
        assert messageEditText.text.equals("清空后新稿") && writes==0;
        messageEditText.setText("用户修改");pause();resume();
        assert incoming.message.equals("用户修改") && writes==1 && syncForwards==0;
        messageEditText.setText("");pause();resume();
        assert incoming==null && clears==1 && !hasText();
    }
    void changedTopicAfterCancel() {
        cancelWithLocalComment(false);
        threadMessageId=47;
        incoming=new TLRPC.DraftMessage("另一话题",101);
        applyDraftMaybe(true,true);
        assert messageEditText.text.equals("另一话题") : "取消后的保护不能带到别的话题";
    }
    void deletionAndLinks() {
        IllgramFeatures.enabled=true;
        syncDraft("手动删除");messageEditText.setText("");click(708822);cancelRepeat();
        assert !hasText();pause();assert incoming==null;
        click(708822);messageEditText.setText("本机");pause();resume();
        messageEditText.setText("");removeRepeat();assert !hasText();pause();assert incoming==null;
        click(708822);messageEditText.setText("已清空");pause();resume();messageEditText.setText("");
        pressSend();pause();resume();assert !hasText() && incoming==null && forwardSends==1;
        click(708822);syncDraft("链接旁的草稿");foundWebPage=new Object();removeRepeat();
        assert messageEditText.text.equals("链接旁的草稿") && syncForwards==0;
    }
    void protectSyncedDraft() {
        IllgramFeatures.enabled=true;
        selectedObject.noForward=true;
        click(708822); assert !preview;
        fmessages.add(selectedObject); assert !confirm(); fmessages.clear();
        selectedObject.noForward=false;
        editingMessageObject=selectedObject; click(708822); assert !preview && editingMessageObject==selectedObject;
        editingMessageObject=null;
        click(708822); assert preview && messagePreviewParams.forwardMessages!=null;
        syncDraft("来自另一端的草稿");
        boolean leaked=hasText();
        messageEditText.setText("手动输入");
        syncDraft(null);
        assert !leaked && syncForwards==0 && messageEditText.text.equals("手动输入")
                : "同步填入="+leaked+"，自动转发="+syncForwards+"，本机输入保留="+hasText();
        // 从后台恢复时的强制回填，以及预览中关掉菜单开关，都不能覆盖本次输入。
        IllgramFeatures.enabled=false;
        incoming=new TLRPC.DraftMessage("另一端更新", 102);
        applyDraftMaybe(true,true);
        assert messageEditText.text.equals("手动输入") && syncForwards==0;
        pressSend(); assert textSends==0 && forwardSends==0 && messageEditText.text.equals("手动输入");
        syncDraft(null);
        pressSend(); assert textSends==1 && forwardSends==1 && !hasText();
        messagePreviewParams=null;
        syncDraft("发送后同步"); assert messageEditText.text.equals("发送后同步");

        IllgramFeatures.enabled=true;
        messageEditText.setText(""); click(708822);
        messagePreviewParams.forwardMessages=null; // 取消，预览容器仍可能用于链接。
        syncDraft("取消后同步"); assert messageEditText.text.equals("取消后同步");
        messageEditText.setText("");
        illgramForwardPreview(new ArrayList<>(List.of(selectedObject)), false);
        syncDraft("普通转发"); assert messageEditText.text.equals("普通转发");
        assert syncForwards==0;
    }
    void protectForwardSelection() {
        IllgramFeatures.enabled=true;
        fmessages.add(selectedObject);
        assert confirm();
        selectedObject.currentAccount=1; assert !confirm();
        selectedObject.currentAccount=0; protectedPeer=dialog_id; assert !confirm();
        protectedPeer=0; selectedObject.voiceOnce=true; assert !confirm();
        selectedObject.voiceOnce=false; selectedObject.roundOnce=true; assert !confirm();
        selectedObject.roundOnce=false; selectedObject.noforwards=true; assert !confirm();
        selectedObject.noforwards=false; selectedObject.type=MessageObject.TYPE_ARTICLE;
        init(2); assert !options.contains(708823) && !confirm();
        premium=true; init(2); assert options.contains(708823) && confirm();
    }
    void protectWidget() {
        IllgramFeatures.enabled=true;
        selectedObject.media=new TLRPC.TL_messageMediaWidget();
        init(2); assert options.equals(List.of(2,708824)) : "widget retained anonymous action";
        click(708822); assert !preview;
        fmessages.add(selectedObject); assert !confirm();
        hideSenderFlag=false; assert confirm();
        hideSenderFlag=true; selectedObject.media=null;
        MessageObject part=new MessageObject();
        selectedObjectGroup=new MessageObject.Group();
        selectedObjectGroup.messages.add(selectedObject);
        selectedObjectGroup.messages.add(part);
        init(2); assert options.contains(708822) && options.contains(708823);
        part.extended=new TLRPC.TL_messageMediaWidget();
        click(708822); assert !preview;
        init(2); assert options.equals(List.of(2,708824));
        fmessages.add(part); assert !confirm();
        part.extended=null; part.media=new TLRPC.TL_messageMediaWidget();
        init(2); assert options.equals(List.of(2,708824));
        hideSenderFlag=false; assert confirm();
        illgramForwardPreview(fmessages,false); assert preview && messagePreviewParams==null;
    }
    void verify() {
        final int task=20741, repeat=708822, plain=708823, info=708824;
        init(1, 2, 99, task, 8);
        assert options.equals(List.of(1,2,99,task,8));
        IllgramFeatures.enabled=true;
        init(1, 2, 99, task, 8);
        assert options.equals(List.of(8,2,repeat,plain,task,info,1,99));
        assert icons.equals(List.of(108,102,71,72,task+100,73,101,199));
        assert items.get(4).equals("item20741") && items.get(7).equals("item99");
        for (int code : new int[]{0,1,2,7,105,50842,3628799})
            assert new IllgramMenuOptions(code,0).encode()==code;
        assert new IllgramMenuOptions(3628800,-1).encode()==0;
        IllgramMenuOptions.show(this, true);
        assert dialog.title.equals("消息长按菜单") && control(3,0).text.equals("复读");
        control(5,0).click(); control(3,1).click();
        assert control(2,0).text.equals("复读") && IllgramFeatures.order==0 && IllgramFeatures.hidden==0;
        dialog.save.click(null,0);
        assert IllgramFeatures.order!=0 && IllgramFeatures.hidden==32;
        init(2,task,8,110); assert options.equals(List.of(8,repeat,2,plain,info,110));
        IllgramMenuOptions.show(this, false);
        assert control(2,0).text.equals("Repeat") && !((CheckBox)control(5,0)).checked;
        control(2,2).click(); assert control(3,0).text.equals("Repeat");
        control(5,0).click(); dialog.save.click(null,0);
        dialog=null; // 设置窗口已保存退出，下一次长按没有可见弹窗。
        assert IllgramFeatures.order==0 && IllgramFeatures.hidden==0;
        init(3); assert options.equals(List.of(3,info));
        selectedObject.locked=true; init(2); assert options.equals(List.of(2));
        selectedObject.locked=false; selectedObject.ephemeral=true; init(2); assert options.equals(List.of(2));
        selectedObject.ephemeral=false; selectedObject.sensitive=true; init(2); assert options.equals(List.of(2));
        selectedObject.sensitive=false; secret=true; init(2); assert options.equals(List.of(2));
        secret=false; send=false; init(2); assert options.equals(List.of(2,plain,info));
        send=true; selectedObjectGroup = new MessageObject.Group();
        MessageObject other=new MessageObject(); other.locked=true; selectedObjectGroup.messages.add(other);
        init(2); assert options.equals(List.of(2,info)); click(repeat); assert !preview;
        selectedObjectGroup=null;
        click(info); assert dialog.message.contains("53") && dialog.message.contains("time2")
                && !dialog.message.contains("private synthetic");
        frozen=true; click(repeat); assert !preview; frozen=false;
        fmessages.add(selectedObject); assert confirm(); fmessages.add(other); assert !confirm();
        fmessages.remove(other); click(repeat); assert preview && messagePreviewParams.hideForwardSendersName;
        IllgramFeatures.enabled=false; preview=false; messagePreviewParams=null; click(repeat);
        assert !preview && !confirm(); init(1,2,8,task); assert options.equals(List.of(1,2,8,task));
    }
    void bubbleDetails(){
        bubble=true;
        UserConfig.selectedAccount=1;
        IllgramFeatures.enabled=true;
        try{
            init(2);
            assert currentAccount==0 && options.contains(IllgramMenuOptions.DETAILS);
            click(IllgramMenuOptions.DETAILS);
            assert dialog!=null && dialog.message.contains("53") && !dialog.message.contains("private synthetic");
            dialog=null;
            init(2);
            assert options.contains(IllgramMenuOptions.DETAILS);
            int errors=BulletinFactory.errors;
            selectedObject.locked=true;
            click(IllgramMenuOptions.DETAILS);
            assert dialog==null && BulletinFactory.errors==errors+1 : "消息在点详情前失效，应显示错误";
            selectedObject.locked=false;
            init(2);
            assert options.contains(IllgramMenuOptions.DETAILS);
            rejectWindow=true;
            click(IllgramMenuOptions.DETAILS);
            assert dialog==null && rejected==1 && BulletinFactory.errors==errors+2
                    : "气泡详情窗口被宿主拒绝，未提示";
        }finally{
            UserConfig.selectedAccount=0;
            IllgramFeatures.enabled=false;
        }
    }
    public static void main(String[] args) {
        new ChatActivity().bubbleDetails();
        new ChatActivity().verify();
        new ChatActivity().protectDraft();
        new ChatActivity().protectForwardSelection();
        new ChatActivity().checkCancelDialog();
        new ChatActivity().backFromPicker();
        new ChatActivity().protectWidget();
        AssertionError failures=new AssertionError("复读预览生命周期回归");
        for (Runnable check : new Runnable[]{
                () -> new ChatActivity().clearOrdinaryDraft(false),
                () -> new ChatActivity().clearOrdinaryDraft(true),
                () -> new ChatActivity().protectSyncedDraft(),
                () -> new ChatActivity().pauseDuringRepeat(false),
                () -> new ChatActivity().pauseDuringRepeat(true),
                () -> new ChatActivity().cancelWithoutPause(),
                () -> new ChatActivity().draftConflict(false),
                () -> new ChatActivity().draftConflict(true),
                () -> new ChatActivity().newerDraftAfterCancel(false),
                () -> new ChatActivity().newerDraftAfterCancel(true),
                () -> new ChatActivity().resyncWithoutComment(false),
                () -> new ChatActivity().resyncWithoutComment(true),
                () -> new ChatActivity().editRestoredDraft(),
                () -> new ChatActivity().sameDraftAfterCancel(),
                () -> new ChatActivity().clearedCommentAfterCancel(),
                () -> new ChatActivity().changedTopicAfterCancel(),
                () -> new ChatActivity().deletionAndLinks(),
                () -> new ChatActivity().retainLocalAndNative()}) {
            try {check.run();} catch (AssertionError mismatch) {failures.addSuppressed(mismatch);}
        }
        if (failures.getSuppressed().length>0) throw failures;
    }
}
"""

WIDGETS = """
import java.util.*;
class org {
    static class telegram {static class tgnet {static class SerializedData {
        byte[] bytes;
        byte[] toByteArray(){return bytes;}
        void cleanup(){}
    }}}
    static class fluxgram { static class ui { static class UiText {
    static String pick(String zh, String en) { return zh; }
}}}}
class Context {}
class android { static class R { static class attr { static int state_checked; } } }
class ColorStateList { ColorStateList(int[][] states, int[] colors) {} }
class Gravity { static int CENTER_VERTICAL, CENTER; }
class Theme {
    static class ResourcesProvider {}
    static int key_dialogTextBlue, key_dialogTextBlack, key_dialogCheckboxSquareUnchecked;
    static int getColor(int key, ResourcesProvider p) {return key;}
    static Object getSelectorDrawable(boolean b, ResourcesProvider p) {return p;}
}
class AndroidUtilities {
    static Queue<Runnable> queue=new ArrayDeque<>();
    static void runOnUIThread(Runnable task){queue.add(task);}
    static void drain(){while(!queue.isEmpty()) queue.remove().run();}
    static int dp(int value) {return value;}
    static int getPeerLayerVersion(int version){return version;}
    static String getTrimmedString(CharSequence s){return s==null?null:s.toString().trim();}
}
class TextView {
    interface Click { void click(TextView v); }
    String text; Click event;
    TextView(Context c) {}
    void setText(String s) {text=s;} void setTextSize(int n) {} void setGravity(int n) {}
    void setTextColor(int n) {} void setContentDescription(String s) {} void setBackground(Object d) {}
    void setOnClickListener(Click c) {event=c;} void click() {event.click(this);}
    void setEnabled(boolean b) {} void setAlpha(float f) {}
}
class LinearLayout extends TextView {
    ArrayList<TextView> rows=new ArrayList<>();
    static int VERTICAL;
    LinearLayout(Context c) {super(c);}
    static class LayoutParams { LayoutParams(int a,int b,float... w) {} }
    void setOrientation(int n) {} void setPadding(int a,int b,int c,int d) {}
    void addView(TextView v, LayoutParams... p) {rows.add(v);}
}
class CheckBox extends TextView {
    boolean checked;
    CheckBox(Context c) {super(c);}
    void setMinHeight(int n) {} void setButtonTintList(ColorStateList l) {}
    void setChecked(boolean c) {checked=c;}
    void click() {checked=!checked;super.click();}
}
class BaseFragment {
    AlertDialog.Builder dialog;
    Context getParentActivity() {return new Context();}
    Theme.ResourcesProvider getResourceProvider() {return null;}
    boolean rejectWindow;
    int rejected;
    AlertDialog.Builder showDialog(AlertDialog.Builder d) {
        if(rejectWindow){rejected++;return null;}
        return dialog=d;
    }
}
class AlertDialog {
    interface Click {
        void click(Object dialog,int which);
        default void onClick(Object dialog,int which){click(dialog,which);}
    }
    static class Dialog {static final int BUTTON_NEGATIVE=-2;}
    Click negativeButtonListener;
    boolean dismissDialogByButtons=true,closing,closed;
    java.util.function.Consumer<AlertDialog> onClosed;
    void cancel(){closing=true;}
    void close(){closed=true;onClosed.accept(this);}
    void pressOptions(){/*负按钮*/}
    static class Builder extends AlertDialog {
        String title, message; LinearLayout list; Click save;
        Builder(Context c, Theme.ResourcesProvider p) {}
        Builder setTitle(String s) {title=s;return this;} Builder setView(LinearLayout v) {list=v;return this;}
        Builder setMessage(String s) {message=s;return this;}
        Builder setNegativeButton(String s, Click l) {negativeButtonListener=l;return this;}
        Builder setPositiveButton(String s, Click l) {save=l;return this;}
        Builder create() {return this;}
    }
}
"""
