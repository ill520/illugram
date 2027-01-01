# SPDX-License-Identifier: GPL-2.0-or-later
"""普通聊天收件人提示和系统占位优先级。仅执行固定宿主的实际分支，控件、账号与数据均为合成替身。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


class RecipientTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        layer = "b8-recipient"
        if layer not in layers["CORE"]:
            layers["CORE"] += (layer,)
        ui = "TMessagesProj/src/main/java/org/telegram/ui/"
        source, chat = tools["patched_sources"](ui + "Components/ChatActivityEnterView.java", ui + "ChatActivity.java")
        # 重放宿主改名通知分支，确保标题先变化，再由真实回调刷新提示。
        notify = chat.index("} else if (id == NotificationCenter.updateInterfaces) {")
        start = chat.index("if ((updateMask & MessagesController.UPDATE_MASK_NAME)", notify)
        rename = chat[start:chat.index("boolean updateSubtitle = false;", start)]
        start = source.index("    public MessageObject getReplyingMessageObject() {")
        start = source.index("\n    }", start) + 6
        end = source.index("    public void setReplyingMessageObject(", start)
        resume = source.index("    public void onResume() {")
        body = source[start:end] + source[resume:source.index("// [VOICE-FIELD-KEEP]", resume)] + "}"
        for prefix in ("org.telegram.ui.", "org.fluxgram.ui.", "it.belloworld.mercurygram.vault.",
                       "it.belloworld.mercurygram."):
            body = body.replace(prefix, "")
        code = PROBE.replace("@HINT@", body).replace("@RENAME@", rename)
        work = tempfile.TemporaryDirectory(prefix=layer + "-")
        cls.addClassCleanup(work.cleanup)
        cls.root = Path(work.name)
        cls.jdk = tools["jdk_bin"]()
        path = cls.root / "Probe.java"
        path.write_text(code, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", cls.root, "-d", cls.root, path], check=True, timeout=30)

    def run_case(self, case):
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "Probe", case],
                       check=True, timeout=10)

    def test_ordinary_user_and_resume(self):
        self.run_case("ordinary_user_and_resume")

    def test_live_rename_and_title_mask(self):
        self.run_case("live_rename_and_title_mask")

    def test_group_and_anonymous(self):
        self.run_case("group_and_anonymous")

    def test_paid_bot_and_restricted(self):
        self.run_case("paid_bot_and_restricted")

    def test_topic_override_and_edit(self):
        self.run_case("topic_override_and_edit")

    def test_hidden_title_or_identity(self):
        self.run_case("hidden_title_or_identity")

    def test_secret_special_and_mismatched(self):
        self.run_case("secret_special_and_mismatched")


PROBE = r"""
class IllgramFeatures {
    static boolean enabled;
    static boolean on(String key) {assert key.equals("recipient"); return enabled;}
}
class Probe {
    static class R {
        static class string {
            static String PlainTextRestrictedHint="locked",WelcomeMessageEnter="welcome",BusinessGreetingEnter="hi",
                BusinessAwayEnter="away",BusinessRepliesEnter="auto",SuggestPostForStars="payPost",
                SuggestPostForFree="suggest",BusinessLinksEnter="link",Caption="caption",TypeMessage="message",
                TypeMessageForStars="paid",TypeMessageIn="topic",SendAnonymously="anonymous",SendBotNoThread="bot",
                Comment="comment",Reply="reply",ChannelSilentBroadcast="silent",ChannelBroadcast="broadcast";
        }
        static class drawable {static int msg_mini_lock3;}
    }
    static class TextUtils {
        static boolean isEmpty(String s){return s==null || s.isEmpty();}
        static boolean equals(String a,String b){return a.equals(b);}
    }
    static class ColoredImageSpan {float spaceScaleX; ColoredImageSpan(int id){}}
    static class SpannableStringBuilder {
        String s; SpannableStringBuilder(String s){this.s=s;}
        void setSpan(Object... args){} public String toString(){return s;}
    }
    static class EditorInfo {static int IME_ACTION_NONE;}
    static class QuickRepliesController {static String GREETING="hi",AWAY="away";}
    static class StarsIntroActivity {static String replaceStars(String v,ColoredImageSpan... spans){return v;}}
    static class LocaleController {
        static String formatString(String v,Object... args){return v;}
        static String formatNumber(int n,char c){return ""+n;}
    }
    static class TLRPC {
        static class User {
            boolean bot,bot_forum_view,bot_forum_can_manage_topics,restricted,deleted,self,anonymous;
            String first_name="小周", last_name="";
            long id=7;
        }
        static class Chat {
            long id=19;
            boolean channel,anonymous,restricted,left,forum;
            String title="讨论组";
        }
        static class ChatFull {}
        static class TL_forumTopic {String title="年会";}
    }
    static class MessageObject {
        MessageObject messageOwner=this, reply_markup=this;
        String placeholder="bot-keyboard";
        TLRPC.TL_forumTopic replyToForumTopic;
    }
    static class DialogObject {static boolean isChatDialog(long d){return d<0;}}
    static class ChatObject {
        static boolean isNotInChat(TLRPC.Chat c){return c.left;}
        static boolean canSendPlain(TLRPC.Chat c){return !c.restricted;}
        static boolean isChannelAndNotMegaGroup(TLRPC.Chat c){return c.channel;}
        static long getSendAsPeerId(TLRPC.Chat c,TLRPC.ChatFull f){return c.anonymous ? c.id : 0;}
        static boolean isForum(TLRPC.Chat c){return c.forum;}
        static boolean isMonoForum(TLRPC.Chat c){return false;}
    }
    static class UserObject {
        static boolean isDeleted(TLRPC.User u){return u.deleted;}
        static boolean isUserSelf(TLRPC.User u){return u.self;}
        static boolean isReplyUser(TLRPC.User u){return false;}
        static boolean isAnonymous(TLRPC.User u){return u.anonymous;}
        static boolean isService(long d){return false;}
    }
    static class SharedConfig {static boolean appLocked, isWaitingForPasscodeEnter;}
    static class MgVault {static boolean vault; static boolean isVaultDialog(int a,long d){return vault;}}
    static class HiddenAccountHelper {static boolean hidden; static boolean isVisibleActivatedAccount(int a){return !hidden;}}
    static class ContactsController {static String formatName(String a,String b){return a;}}
    static class AndroidUtilities {
        static String removeRTL(String v){return v;} static String removeDiacritics(String v){return v;}
    }
    static class UiText {static boolean zh=true;static String pick(String a,String b){return zh?a:b;}}
    static class MessagesController {
        static final int UPDATE_MASK_NAME=1,UPDATE_MASK_CHAT_NAME=16,UPDATE_MASK_EMOJI_STATUS=32;
        static MessagesController getInstance(int a){return new MessagesController();}
        MessagesController getTopicsController(){return this;}
        TLRPC.TL_forumTopic findTopic(long id,int topic){return new TLRPC.TL_forumTopic();}
    }
    static class ChatActivity {
        static int MODE_DEFAULT=0, MODE_WELCOME_MESSAGES=1, MODE_SUGGESTIONS=2, MODE_QUICK_REPLIES=3;
    }
    Probe accountInstance=this,parentFragment=this,messageEditText=this;
    Probe getAvatarContainer(){return this;} Probe getTitleTextView(){return this;}
    Probe getMessagesController(){return this;}
    TLRPC.User user=new TLRPC.User();
    TLRPC.Chat chat=new TLRPC.Chat();
    TLRPC.User getUser(long d){return d>0?user:null;}
    TLRPC.Chat getChat(long d){return chat;} TLRPC.Chat getCurrentChat(){return chat;}
    TLRPC.ChatFull getChatFull(long d){return null;}
    MessageObject replyingMessageObject,replyingTopMessage,editingMessageObject,botButtonsMessageObject;
    boolean isPaused=true,isStories,isTopic,thread,secret,preview,forumView,botKeyboardViewVisible,
        editingCaption,silent,isSubscriberSuggestions,sendPlainEnabled=true;
    int commonInputType,currentAccount,mode;
    long dialog_id=7,visible=7,price;
    String title="小周",hint,overrideHint,overrideHint2,quickReplyShortcut;
    String getText(){return title;}
    long getDialogId(){return visible;}
    int getCurrentAccount(){return 0;}
    int getChatMode(){return mode;}
    boolean isThreadChat(){return thread;} boolean isSecretChat(){return secret;}
    boolean isInPreviewMode(){return preview;} boolean isReplyChatComment(){return true;}
    boolean isForumInViewAsMessagesMode(){return forumView;}
    boolean isEditingMessage(){return editingMessageObject!=null;} boolean isEditingBusinessLink(){return false;}
    void setHintText(Object s,boolean... animated){hint=s.toString();}
    void setHintText2(Object s,boolean b){} void setText(Object s){} void setEnabled(boolean b){}
    void setInputType(int n){} int getInputType(){return 0;}
    void updateSendButtonPaid(){} int getMessagesCount(){return 1;}
    long getSendPaidMessagesStars(long id){return price;}
    String getString(String... args){return args[args.length-1];}
    Probe chatActivityEnterView=this;
    TLRPC.User currentUser=user;
    TLRPC.Chat currentChat;
    boolean maskTitle;
    void updateTitle(boolean animated){
        title=maskTitle ? "masked" : currentChat!=null ? currentChat.title : currentUser.first_name;
    }
    void notifyRename(int updateMask){@RENAME@}
    @HINT@
    void check(String expected){updateFieldHint(false);assert hint.equals(expected) : expected+" got "+hint;}
    void group(){visible=dialog_id=-19;title=chat.title;}
    void run(String test){
        check("message");
        IllgramFeatures.enabled=true;
        switch(test) {
            case "ordinary_user_and_resume":
                check("发给 小周"); UiText.zh=false; check("Message to 小周");
                IllgramFeatures.enabled=false; onResume(); assert hint.equals("message");
                IllgramFeatures.enabled=true; onResume(); assert hint.equals("Message to 小周"); break;
            case "live_rename_and_title_mask":
                check("发给 小周");
                user=new TLRPC.User(); user.first_name="小林";
                notifyRename(MessagesController.UPDATE_MASK_NAME);
                assert hint.equals("发给 小林");
                maskTitle=true; notifyRename(MessagesController.UPDATE_MASK_NAME);
                assert hint.equals("message");
                maskTitle=false; notifyRename(MessagesController.UPDATE_MASK_NAME);
                assert hint.equals("发给 小林");
                group(); currentUser=null; currentChat=chat; check("发给 讨论组");
                chat=new TLRPC.Chat(); chat.title="新群名";
                notifyRename(MessagesController.UPDATE_MASK_CHAT_NAME);
                assert hint.equals("发给 新群名");
                sendPlainEnabled=false; check(" d locked"); hint="restricted";
                notifyRename(MessagesController.UPDATE_MASK_CHAT_NAME);
                assert hint.equals("restricted"); break;
            case "group_and_anonymous":
                group(); check("发给 讨论组"); chat.anonymous=true; check("anonymous");
                chat.anonymous=false; chat.channel=true; check("broadcast");
                silent=true; check("silent"); chat.channel=false; chat.restricted=true; check("message");
                chat.restricted=false; chat.left=true; check("message"); break;
            case "paid_bot_and_restricted":
                price=99; check("paid"); price=0;
                user.bot=true; check("message"); user.bot_forum_view=true; check("bot");
                botKeyboardViewVisible=true; botButtonsMessageObject=new MessageObject();check("bot-keyboard");
                sendPlainEnabled=false;check(" d locked");break;
            case "topic_override_and_edit":
                group(); chat.forum=true; check("message"); forumView=true; check("topic");
                forumView=false; thread=true; check("comment"); isTopic=true; check("message");
                editingMessageObject=new MessageObject(); editingCaption=true; check("caption");
                overrideHint="custom";check("custom"); break;
            case "hidden_title_or_identity":
                title="masked";check("message"); title="+0000";check("message");title="小周";
                HiddenAccountHelper.hidden=true;check("message");HiddenAccountHelper.hidden=false;
                SharedConfig.appLocked=true;check("message");SharedConfig.appLocked=false;
                user.deleted=true;check("message");user.deleted=false;user.self=true;check("message");
                user.self=false;user.anonymous=true;check("message");user.anonymous=false;
                user.first_name="";check("message"); group(); MgVault.vault=true;check("message");break;
            case "secret_special_and_mismatched":
                secret=true;check("message");secret=false;preview=true;check("message");preview=false;
                currentAccount=1;check("message");currentAccount=0;visible=9;check("message");visible=7;
                mode=ChatActivity.MODE_WELCOME_MESSAGES;check("welcome");
                mode=ChatActivity.MODE_SUGGESTIONS;isSubscriberSuggestions=true;check("suggest");
                price=7;check("payPost");break;
            default: throw new AssertionError();
        }
    }
    public static void main(String[] args){new Probe().run(args[0]);}
}
"""
