# SPDX-License-Identifier: GPL-2.0-or-later
"""离线运行宿主语音收件人检查和回调。窗口、计时、数据与投递端均为合成，绝不联网。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


def between(source, start, end):
    pos = source.index(start)
    return source[pos:source.index(end, pos)]


class VoiceSendTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        cls.field, = tools["patched_sources"](
            "TMessagesProj/src/main/java/org/telegram/ui/Components/ChatActivityEnterView.java")
        jdk = tools["jdk_bin"]()
        work = tempfile.TemporaryDirectory(prefix="illgram-voice-send-")
        cls.addClassCleanup(work.cleanup)
        root = Path(work.name)
        cls.root = root
        cls.command = [jdk / "java", "-ea", "-cp", root, "ChatActivityEnterView"]
        fields = between(cls.field, "    private static final class IllgramVoiceTarget",
                         "    private void illgramInvalidateVoiceSend()")
        checks = between(cls.field, "    private void illgramInvalidateVoiceSend()",
                         "    private void illgramHideVoiceLabel()")
        sends = between(cls.field, "    private boolean illgramPauseUnsafeDirectVoice()",
                        "    private boolean illgramVoiceReady")
        claim = between(cls.field, "            if (voiceSend != null) {", "            dismissSendPreviewSent = true;")
        java = (PROBE.replace("@FIELDS@", fields).replace("@CHECKS@", checks).replace("@SEND@", sends)
                .replace("@CLAIM@", claim).replace("org.fluxgram.ui.UiText", "UiText")
                .replace("it.belloworld.mercurygram.vault.MgVault", "MgVault")
                .replace("org.telegram.ui.ActionBar.BottomSheet", "BottomSheet")
                .replace("android.view.ViewTreeObserver", "ViewTreeObserver"))
        (root / "ChatActivityEnterView.java").write_text(java, encoding="utf-8")
        subprocess.run([jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", root, "ChatActivityEnterView.java"], cwd=root, check=True, timeout=25)

    def check(self, *scenarios):
        subprocess.run([*self.command, *scenarios], cwd=self.root, check=True, timeout=12)

    def test_direct_requires_visible_matching_recipient(self):
        self.assertEqual(self.field.count("if (illgramPauseUnsafeDirectVoice()) return true;"), 2)
        self.check("direct", "invisible", "saving", "wrongTarget", "paidDirect", "scheduleDirect")

    def test_approval_only_after_dismiss_and_once(self):
        self.check("cancel", "twice", "paid", "scheduled", "dateCancel", "focus", "price", "focusChanged")

    def test_recipient_includes_the_correct_conversation(self):
        self.check("names")

    def test_bubble_keeps_local_recording_and_explains_blocked_send(self):
        self.check("bubble", "bubble-en")

    def test_saved_recipient_and_source_filters(self):
        for page in ("main", "self", "user", "group"):
            for action in ("direct", "review"):
                for language in ("zh", "en"):
                    case = f"saved-{page}-{action}-{language}"
                    with self.subTest(case=case):
                        self.check(case)

    def test_saved_filter_change_invalidates_both_paths(self):
        self.check("saved-self-retarget-zh", "saved-main-retarget-en")

    def test_stale_callbacks_keep_the_draft(self):
        self.check("owner", "backend", "account", "mode", "dialog", "topic", "mono", "thread",
                   "changed", "returned", "reply", "replaced", "newTake", "once", "paused", "failed",
                   "dateChanged", "oldPaid", "trim", "destroyed", "oldWindow", "missing", "empty")


PROBE = r"""
import java.util.*;
import java.util.function.*;
import java.io.File;
import java.nio.file.*;

class ChatActivityEnterView {
    static class UserConfig {
        static int selectedAccount=1;
        static long owner=71;
        static UserConfig getInstance(int account){return new UserConfig();}
        long getClientUserId(){return owner;}
    }
    static class ConnectionsManager {
        static boolean test;
        static ConnectionsManager getInstance(int account){return new ConnectionsManager();}
        boolean isTestBackend(){return test;}
    }
    static class SharedConfig {static boolean appLocked,isWaitingForPasscodeEnter;}
    static class MgVault {static boolean refusesLockedSend(int a,long b){return false;}}
    static class TLRPC {
        static class TL_document {}
        static class Chat {String title="测试群";boolean mono;}
        static class TL_forumTopic {String title="话题甲";}
        static class User {String first_name="测试",last_name="收件人";boolean self;}
    }
    static class MessagesController {
        static MessagesController messages=new MessagesController();
        TLRPC.Chat chat=new TLRPC.Chat();
        TLRPC.User user=new TLRPC.User();
        static MessagesController getInstance(int a){return messages;}
        TLRPC.Chat getChat(long id){return id==77 ? chat : null;}
        TLRPC.User getUser(long id){
            if(id==71){TLRPC.User owner=new TLRPC.User();owner.self=true;return owner;}
            return id==5?user:null;
        }
        MessagesController getTopicsController(){return this;}
        TLRPC.TL_forumTopic findTopic(long group,long topic){
            return group==77&&topic==31 ? new TLRPC.TL_forumTopic() : null;
        }
    }
    static class ChatObject {static boolean isMonoForum(TLRPC.Chat chat){return chat!=null&&chat.mono;}}
    static class ForumUtilities {
        static String getMonoForumTitle(int account,TLRPC.Chat chat,boolean channel){return "频道";}
    }
    static class UserObject {
        static boolean isDeleted(TLRPC.User u){return false;}
        static boolean isUserSelf(TLRPC.User u){return u.self;}
        static boolean isAnonymous(TLRPC.User u){return false;}
        static boolean isReplyUser(TLRPC.User u){return false;}
    }
    static class ContactsController {static String formatName(String first,String last){return first+last;}}
    static class TextView {}
    static class TextUtils {
        static boolean equals(Object a,Object b){return Objects.equals(a,b);}
        static boolean isEmpty(String s){return s==null||s.isEmpty();}
    }
    static class R {static class string {static int Cancel,SavedMessages=1,AnonymousForward=2,RepliesTitle=3;}}
    String getString(int s){return s==1 ? "收藏夹" : "取消";}
    static class UiText {
        static boolean english;
        static String pick(String zh,String en){return english?en:zh;}
    }
    static class AndroidUtilities {
        static String removeRTL(String s){return s;}
        static ArrayDeque<Runnable> queue=new ArrayDeque<>();
        static void runOnUIThread(Runnable r){queue.add(r);}
        static void runOnUIThread(Runnable r,long delay){queue.add(r);}
        static void cancelRunOnUIThread(Runnable r){queue.remove(r);}
        static void flush(){for(int i=0;!queue.isEmpty();i++){assert i<20;queue.remove().run();}}
    }
    static class MessageObject {}
    static class MessageSendPreview {boolean isShowing(){return false;}void dismissInstant(){}}
    static class Activity {boolean isFinishing(){return false;}boolean isDestroyed(){return false;}}
    static class AlertDialog {
        String recipient;
        BiConsumer<Object,Integer> ok;
        Consumer<Object> dismiss;
        static class Builder {
            AlertDialog dialog=new AlertDialog();
            Builder(Object a,Object b){}
            Builder setTitle(String title){return this;}
            Builder setMessage(String text){dialog.recipient=text;return this;}
            Builder setNegativeButton(String s,Object ignored){return this;}
            Builder setPositiveButton(String s,BiConsumer<Object,Integer> action){dialog.ok=action;return this;}
            AlertDialog create(){return dialog;}
        }
    }
    static class ViewTreeObserver {
        interface OnWindowFocusChangeListener {void onWindowFocusChanged(boolean focused);}
        OnWindowFocusChangeListener focus;
        void addOnWindowFocusChangeListener(OnWindowFocusChangeListener c){focus=c;}
        void removeOnWindowFocusChangeListener(OnWindowFocusChangeListener c){assert focus==c;focus=null;}
    }
    static class View {
        interface OnAttachStateChangeListener {
            void onViewAttachedToWindow(View v);
            void onViewDetachedFromWindow(View v);
        }
        OnAttachStateChangeListener listener;
        void addOnAttachStateChangeListener(OnAttachStateChangeListener c){listener=c;}
        void removeOnAttachStateChangeListener(OnAttachStateChangeListener c){assert listener==c;listener=null;}
    }
    static class BottomSheet {
        static class Builder {BottomSheet create(){return AlertsCreator.picker;}}
        final View window=new View();
        View getWindowView(){return window;}
    }
    static class AlertsCreator {
        interface Choice {void run(boolean notify,int date,int repeat);}
        static Choice date;
        static Consumer<Long> pay;
        static boolean paid;
        static BottomSheet picker;
        static boolean needsPaidMessageAlert(int account,long dialog){return paid;}
        static void ensurePaidMessageConfirmation(int a,long d,int count,Consumer<Long> callback){
            assert a==1 && d==MediaDataController.expectedDialog;pay=callback;
        }
        static BottomSheet.Builder createScheduleDatePickerDialog(Activity a,long dialog,Choice c,Object p){
            date=c;picker=new BottomSheet();return new BottomSheet.Builder();
        }
    }
    static class MediaController {
        static MediaController getInstance(){return new MediaController();}
        int getRecordingGuid(){return 19;}
        boolean isRecordingPaused(){return false;}
    }
    static class MediaDataController {
        static class DraftVoice {String path="voice.ogg";}
        static DraftVoice draft;
        static long expectedDialog=-77,expectedThread=31;
        static MediaDataController getInstance(int a){return new MediaDataController();}
        DraftVoice getDraftVoice(long d,long t){assert d==expectedDialog&&t==expectedThread;return draft;}
    }
    static class ChatActivity {
        boolean bubble;
        boolean isInBubbleMode(){return bubble;}
        static int MODE_SAVED=2;
        boolean isSecretChat(){return false;}
        TLRPC.User getCurrentUser(){return MessagesController.messages.user;}
        TLRPC.Chat getCurrentChat(){return MessagesController.messages.chat;}
        long getSavedDialogId(){return mode==MODE_SAVED?thread:0;}
        static class ReplyQuote {boolean outdated;}
        ChatActivityEnterView input;
        boolean isFinished;
        int mode,account=1;
        long thread=31,topic=31,dialog=-77;
        int getChatMode(){return mode;}
        int getClassGuid(){return 19;}
        int getCurrentAccount(){return account;}
        long getDialogId(){return dialog;}
        long getThreadId(){return thread;}
        long getTopicId(){return topic;}
        ChatActivityEnterView getChatActivityEnterView(){return input;}
        boolean isLastFragment(){return true;}
        boolean isPaused(){return false;}
        Activity getParentActivity(){return input.parentActivity;}
        AlertDialog shown;
        AlertDialog getVisibleDialog(){return shown;}
        AlertDialog showDialog(AlertDialog d,Consumer<Object> c){shown=d;d.dismiss=c;return d;}
    }
    @FIELDS@
    int currentAccount=1,recordingGuid=19,sends,warnings,pauses,sendDate;
    long dialog_id=-77,mono=5,left=10;
    boolean destroyed,isPaused,busy,voiceOnce,voiceTextMode,newVoiceActive,scheduled,illgramPauseRequested;
    boolean recordingAudioVideo=true,illgramVoiceReady=true,sendVoiceEnabled=true,visible=true;
    String audioToSendPath="voice.ogg",name="频道 · 测试收件人";
    TLRPC.TL_document audioToSend=new TLRPC.TL_document();
    ChatActivity parentFragment=new ChatActivity();
    Activity parentActivity=new Activity();
    ChatActivityEnterView audioTimelineView=this;
    Object videoToSendMessageObject,resourcesProvider;
    MessageObject replyingMessageObject;
    ChatActivity.ReplyQuote replyingQuote;
    MessageSendPreview messageSendPreview;
    Runnable dismissSendPreview;
    long getAudioLeftMs(){return left;}
    long getAudioRightMs(){return 900;}
    long getSendMonoForumPeerId(){return mono;}
    boolean illgramStaleVoicePreview(){return false;}
    boolean illgramVoiceSwitchBusy(){return busy;}
    void illgramResetVoiceSwitch(){busy=false;}
    boolean isInScheduleMode(){return scheduled;}
    boolean illgramDirectVoiceVisible(){return visible;}
    ViewTreeObserver observer=new ViewTreeObserver();
    ViewTreeObserver getViewTreeObserver(){return observer;}
    boolean focused=true;
    boolean hasWindowFocus(){return focused;}
    long illgramVoicePrice(){return AlertsCreator.paid?8:0;}
    void illgramHideVoiceLabel(){visible=false;}
    String warning;
    static class BulletinFactory {
        static ChatActivityEnterView of(ChatActivity page){return page.input;}
    }
    ChatActivityEnterView createErrorBulletin(String message){warning=message;return this;}
    void show(){warnings++;}
    void illgramPauseForReview(){pauses++;}
    int getMessagesCount(){return 1;}
    @CHECKS@
    @SEND@
    void illgramSendChecked(boolean notify,int date,int repeat,long stars,boolean confirm,IllgramVoiceSend voiceSend){
        @CLAIM@
        assert parentFragment.shown==null && !confirm;
        if(MediaDataController.expectedDialog==71){
            assert stars==0 && mono==0 && currentAccount==1 && dialog_id==71 && parentFragment.dialog==71;
            assert parentFragment.thread==MediaDataController.expectedThread;
            assert parentFragment.thread==0 || parentFragment.thread==71;
        }else{
            assert stars==8;
            assert parentFragment.thread==31 && parentFragment.dialog==-77 && mono==5 && currentAccount==1;
        }
        assert audioToSendPath.equals("voice.ogg");sendDate=date;sends++;
    }
    void saved(String scenario){
        String[] parts=scenario.split("-");
        UiText.english=parts[3].equals("en");
        String recipient=UiText.english?"Saved Messages (yourself)":"收藏（本人）";
        long owner=UserConfig.getInstance(currentAccount).getClientUserId();
        long source=switch(parts[1]){
            case "main" -> 0;
            case "self" -> owner;
            case "user" -> 5;
            case "group" -> -77;
            default -> throw new AssertionError(scenario);
        };
        boolean allowed=source==0 || source==owner;
        boolean retarget=parts[2].equals("retarget");
        parentFragment.mode=source==0?0:ChatActivity.MODE_SAVED;
        parentFragment.dialog=dialog_id=MediaDataController.expectedDialog=owner;
        parentFragment.thread=parentFragment.topic=MediaDataController.expectedThread=source;
        mono=0;
        parentFragment.getCurrentChat().mono=false;
        illgramBeginVoice();
        assert illgramVoiceTargetMatches() : "外部收藏来源也要能留在原页暂停存稿";
        assert illgramVoiceTarget.thread==source && illgramVoiceTarget.topic==source;
        if(!allowed){
            parentFragment.thread=parentFragment.topic=owner;
            assert !illgramVoiceTargetMatches();
            parentFragment.thread=parentFragment.topic=source;
        }
        if(parts[2].equals("direct")){
            visible=true;
            boolean sent=!illgramPauseUnsafeDirectVoice();
            assert sent==allowed : scenario+" 直发目标 "+illgramVoiceTarget.recipient;
            assert illgramPauseUnsafeDirectVoice() && pauses==(allowed?0:1);
            assert illgramVoiceTarget.sent==allowed && parentFragment.shown==null;
        }else{
            recordingAudioVideo=false;
            illgramRequestVoiceSend(true,0,0,false);
            AlertDialog dialog=parentFragment.shown;
            if(!allowed){
                assert dialog==null : scenario+" 来源被误当成收件人 "+dialog.recipient;
                assert warnings>0 && sends==0 && AlertsCreator.pay==null;
            }else{
                assert dialog!=null;
                assert dialog.recipient.equals((UiText.english?"To ":"发给 ")+recipient) : dialog.recipient;
                dialog.ok.accept(null,1);
                parentFragment.shown=null;dialog.dismiss.accept(dialog);AndroidUtilities.flush();
                assert AlertsCreator.pay!=null && sends==0;
                if(retarget){
                    parentFragment.mode=ChatActivity.MODE_SAVED;
                    parentFragment.thread=parentFragment.topic=source==0?owner:5;
                    assert !illgramVoiceTargetMatches();
                }
                AlertsCreator.pay.accept(0L);AlertsCreator.pay.accept(0L);AndroidUtilities.flush();
                assert sends==(retarget?0:1);
            }
        }
        if(allowed)assert recipient.equals(illgramVoiceTarget.recipient) : illgramVoiceTarget.recipient;
        else{
            assert illgramVoiceTarget.recipient==null && !illgramVoiceSendAllowed();
            assert illgramVoiceTargetMatches() && !illgramVoiceTarget.sent;
        }
        if(!allowed||retarget)assert audioToSend!=null && MediaDataController.draft.path.equals(audioToSendPath);
    }
    void run(String scenario) throws Exception {
        Files.writeString(Path.of(audioToSendPath),"合成文件");
        UserConfig.owner=71;ConnectionsManager.test=false;UserConfig.selectedAccount=1;
        UiText.english=false;
        MediaDataController.expectedDialog=-77;MediaDataController.expectedThread=31;
        parentFragment.input=this;
        MessagesController.messages=new MessagesController();
        parentFragment.getCurrentChat().mono=true;
        if(scenario.equals("names")){
            assert illgramVoiceRecipient().equals(name);
            mono=99;assert illgramVoiceRecipient()==null;
            mono=0;parentFragment.getCurrentChat().mono=false;
            assert illgramVoiceRecipient().equals("测试群 · 话题甲");
            parentFragment.topic=45;assert illgramVoiceRecipient().equals("测试群 · 话题 #45");
            parentFragment.topic=0;assert illgramVoiceRecipient().equals("测试群 · 讨论串 #31");
            dialog_id=71;parentFragment.mode=ChatActivity.MODE_SAVED;parentFragment.thread=5;
            assert illgramVoiceRecipient()==null : illgramVoiceRecipient();
            parentFragment.thread=99;assert illgramVoiceRecipient()==null;
            return;
        }
        AlertsCreator.pay=null;AlertsCreator.date=null;AlertsCreator.paid=scenario.equals("paidDirect");
        MediaDataController.draft=new MediaDataController.DraftVoice();
        if(scenario.startsWith("saved-")){saved(scenario);return;}
        if(scenario.startsWith("bubble")){
            UiText.english=scenario.endsWith("-en");
            parentFragment.bubble=true;
            UserConfig.selectedAccount=0;
            illgramBeginVoice();
            visible=true;
            assert illgramVoiceAllowed(true) && !illgramVoiceSendAllowed();
            assert illgramPauseUnsafeDirectVoice() && pauses==1 && sends==0 && warnings==1;
            assert warning.contains(UiText.english?"voice draft":"语音草稿");
            assert warning.contains(UiText.english?"Switch to this account":"切换到此账号");
            parentFragment.bubble=false;
            assert !illgramVoiceAllowed(true);
            parentFragment.bubble=true;
            parentFragment.thread++;
            assert !illgramVoiceAllowed(true);
            parentFragment.thread--;
            UserConfig.owner++;
            assert !illgramVoiceAllowed(true);
            return;
        }
        illgramBeginVoice();visible=!scenario.equals("invisible");
        if (Set.of("direct","invisible","saving","wrongTarget","paidDirect","scheduleDirect").contains(scenario)){
            busy=scenario.equals("saving");scheduled=scenario.equals("scheduleDirect");
            if(scenario.equals("wrongTarget"))parentFragment.thread++;
            boolean allowed=!illgramPauseUnsafeDirectVoice();
            assert allowed==scenario.equals("direct") : scenario;
            assert illgramPauseUnsafeDirectVoice() && pauses<=1;
            assert !allowed || pauses==0;
            assert !busy || pauses==0;
            return;
        }
        recordingAudioVideo=false;
        boolean schedule=Set.of("scheduled","dateChanged","dateCancel").contains(scenario);
        illgramRequestVoiceSend(true,0,0,schedule);
        AlertDialog dialog=parentFragment.shown;
        assert dialog.recipient.equals("发给 "+name);
        if(!scenario.equals("cancel")){dialog.ok.accept(null,1);dialog.ok.accept(null,1);}
        if(scenario.equals("oldWindow"))illgramInvalidateVoiceSend();
        assert sends==0&&AlertsCreator.pay==null&&AlertsCreator.date==null;
        parentFragment.shown=null;dialog.dismiss.accept(dialog);dialog.dismiss.accept(dialog);AndroidUtilities.flush();
        if(scenario.equals("cancel")||scenario.equals("oldWindow")){
            assert sends==0&&AlertsCreator.pay==null;return;
        }
        if(schedule){
            assert AlertsCreator.pay==null;
            if(!scenario.equals("dateCancel"))AlertsCreator.date.run(true,123,0);
            if(scenario.equals("dateChanged"))parentFragment.thread++;
            assert AlertsCreator.pay==null;
            View window=AlertsCreator.picker.window;
            window.listener.onViewDetachedFromWindow(window);AndroidUtilities.flush();
            if(!scenario.equals("scheduled")){assert AlertsCreator.pay==null && sends==0;return;}
        }
        Consumer<Long> callback=AlertsCreator.pay;
        assert callback!=null;
        switch(scenario){
            case "owner" -> UserConfig.owner++;
            case "backend" -> ConnectionsManager.test=true;
            case "account" -> UserConfig.selectedAccount++;
            case "mode" -> parentFragment.mode++;
            case "dialog" -> parentFragment.dialog--;
            case "topic" -> parentFragment.topic++;
            case "mono" -> mono++;
            case "thread" -> parentFragment.thread++;
            case "changed" -> parentFragment.getCurrentUser().last_name="另一人";
            case "returned" -> {parentFragment.thread++;illgramInvalidateVoiceSend();parentFragment.thread--;}
            case "reply" -> replyingMessageObject=new MessageObject();
            case "replaced" -> MediaDataController.draft.path="other.ogg";
            case "missing" -> Files.delete(Path.of(audioToSendPath));
            case "empty" -> Files.writeString(Path.of(audioToSendPath),"");
            case "newTake" -> illgramBeginVoice();
            case "once" -> voiceOnce=true;
            case "paused" -> isPaused=true;
            case "failed" -> busy=true;
            case "oldPaid" -> illgramRequestVoiceSend(true,0,0,false);
            case "trim" -> left++;
            case "destroyed" -> destroyed=true;
            case "focus","focusChanged" -> focused=false;
            case "price" -> AlertsCreator.paid=true;
            case "paid","twice","scheduled" -> {}
            default -> throw new AssertionError(scenario);
        }
        callback.accept(8L);callback.accept(8L);AndroidUtilities.flush();
        if(!focused){
            assert sends==0 && observer.focus!=null;
            if(scenario.equals("focusChanged"))mono++;
            focused=true;observer.focus.onWindowFocusChanged(true);AndroidUtilities.flush();
            assert observer.focus==null;
        }
        boolean ok=Set.of("paid","twice","scheduled","focus").contains(scenario);
        assert sends==(ok?1:0) : scenario;
        if(ok)assert sendDate==(schedule?123:0);
        else assert audioToSend!=null && MediaDataController.draft!=null;
    }
    public static void main(String[] cases) throws Exception {for(String s:cases)new ChatActivityEnterView().run(s);}
}
"""
