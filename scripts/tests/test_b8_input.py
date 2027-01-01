# SPDX-License-Identifier: GPL-2.0-or-later
"""重放宿主补丁，解析整份 Java，离线执行输入框的实际确认回调。"""
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest


def input_sources():
    tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
    layers = tools["LAYERS"]
    if "b8-input" not in layers["CORE"]:
        layers["CORE"] += ("b8-input",)
    prefix = "TMessagesProj/src/main/java/org/telegram/ui/"
    return tools["jdk_bin"](), tools["patched_sources"](
        prefix + "ChatActivity.java", prefix + "Components/ChatActivityEnterView.java",
        "TMessagesProj/src/main/java/org/telegram/messenger/MediaController.java",
        prefix + "Components/InstantCameraView2.java", prefix + "Components/AlertsCreator.java",
        prefix + "Stars/StarsIntroActivity.java")


def section(source, start, end):
    i = source.index(start)
    return source[i:source.index(end, i)]


class InputTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        jdk, (cls.chat, cls.field, cls.media, cls.camera, alerts, stars) = input_sources()
        tmp = tempfile.TemporaryDirectory(prefix="b8-input-")
        cls.addClassCleanup(tmp.cleanup)
        cls.root = root = Path(tmp.name)
        probe = PROBE.replace("@STICKER@", section(cls.chat, "    public void illgramConfirmSticker(",
            "    public ChatActivityEnterView getChatActivityEnterViewForStickers()"))
        probe = probe.replace("@SUGGEST@", section(cls.chat,
            "                String query = MessageObject.findAnimatedEmojiEmoticon(document);",
            "            } else if (object instanceof TLRPC.Chat) {"))
        panel = section(cls.field, "    public void onStickerSelected(TLRPC.Document",
                        "    @Override\n    public boolean canSchedule()")
        probe = probe.replace("@PANEL@", panel.replace("ChatActivity.IllgramStickerPayment", "Probe.IllgramStickerPayment"))
        probe = probe.replace("@CONFIRM@", section(cls.field, "    protected boolean showConfirmAlert(Runnable",
                                                 "    public static boolean checkPremiumAnimatedEmoji("))
        # 余额、贴纸选择和页面时序由测试驱动。沿用固定宿主的余额分支、确认价格回调和一次性通知分派。
        payment = section(alerts, "    public static boolean ensurePaidMessageConfirmation(",
                          "    public static void showPayForMessageAlert(")
        branch = section(payment, "                if (balance < price) {", "            };")
        start = branch.index("                    final Activity activity")
        end = branch.index("                        confirmedPrice.run(send_paid_messages_stars);")
        assert "new StarsIntroActivity.StarsNeededSheet(" in branch[start:end]
        branch = branch[:start] + "                    whenPurchased = () -> {\n" + branch[end:]
        probe = probe.replace("@BALANCE@", branch.replace("}, dialogId).show();", "};"))
        sheet = section(stars, "    public static class StarsNeededSheet ", "        public void show() {")
        probe = probe.replace("@PURCHASED@", section(sheet, "                if (balance >= starsNeeded) {",
                                                    "\n            }\n        }"))
        resume = section(cls.chat, "    public void onResume() {", "    public float getPullingDownOffset()")
        destroy = section(cls.chat, "    public void onFragmentDestroy() {", "        super.onFragmentDestroy();")
        # 旧版没有恢复与销毁钩子，空串原样复现丢失请求。新钩子须在应用草稿后及销毁前执行。
        probe = probe.replace("@STICKER_RESUME@", "\n".join(re.findall(
            r"^        illgramResumeSticker\(\);$", resume[resume.index("applyDraftMaybe("):], re.M)))
        probe = probe.replace("@STICKER_DESTROY@", "\n".join(re.findall(
            r"^        illgramDestroySticker\(\);$", destroy, re.M)))
        probe = probe.replace("@VOICE@", section(cls.field, "    private boolean illgramVoiceReady",
            "    private boolean recordingAudioVideo;"))
        probe = probe.replace("@STARTED@", section(cls.field, "            if (audio) {\n                illgramVoiceReady",
            "        } else if (id == NotificationCenter.recordPaused)"))
        # 直接重放同账号的广播、输入框接收分支和发送参数构造。仅替换录音硬件和联网发送。
        notices = re.findall(r"NotificationCenter\.getInstance\(recordingCurrentAccount\)\.postNotificationName\("
                             r"\s*NotificationCenter\.record(?:Paused|Resumed)\b[^;]*;", cls.media)
        if len(notices) != 6:
            raise AssertionError("录音暂停或恢复的通知来源已改变，请逐个复核")
        probe = probe.replace("@NOTICES@", "\n".join("case %d: %s break;" % (i, notice)
                                                   for i, notice in enumerate(notices)))
        probe = probe.replace("@ORIGIN@", section(cls.media, "    public int getRecordingGuid()",
            "    private boolean isNearToSensor("))
        probe = probe.replace("@ROUND@", section(cls.camera, "                    resumeNotificationPending = false;",
            "                }\n            } else {\n                setRecordingUiFrameClockActive(false);"))
        probe = probe.replace("@FILTER@", section(cls.field, "    public void didReceivedNotification(",
            "        if (id == NotificationCenter.aiChatStyleUpdated)"))
        probe = probe.replace("@EVENTS@", section(cls.field, "        } else if (id == NotificationCenter.recordPaused)",
            "            Object audio = args[1];"))
        probe = probe.replace("@DRAFT@", section(cls.field, "                audioToSend = (TLRPC.TL_document) args[1];",
            "                boolean fromDraft = args.length"))
        sending = section(cls.field, "            } else if (audioToSend != null) {\n                MessageObject playing =",
                          "                    delegate.onMessageSend(null, notify, scheduleDate, scheduleRepeatPeriod")
        probe = probe.replace("@CLEAN@", section(sending, "                }\n", "                MediaDataController.getInstance("))
        probe = probe.replace("@PARAMS@", section(sending, "                SendMessagesHelper.SendMessageParams params =",
            "                params.sendMessageChatArguments"))
        probe = probe.replace("@RESTORE@", section(cls.field, "        calledRecordRunnable = true;\n        recordingAudioVideo = true;",
            "        if (delegate != null) {"))
        audio = section(cls.field, "if (pausePressed && AndroidUtilities.rectTmp.contains(x, y))", "else if (oncePressed &&")
        probe = probe.replace("@RESUME@", section(audio, "final boolean wasPaused =", "if (pauseHint != null"))
        probe = probe.replace("@TRIM@", section(audio, "final IllgramVoiceSend trimSource =", "if (MessagesController.getGlobalMainSettings()"))
        probe = probe.replace("@PAID@", section(cls.field, "if (alertShown && sendButtonVisible) {",
                                                "        } else {\n            send.run();"))
        for marker, start, end in (("@RESET@", "    private void resetRecordedState()", "        millisecondsRecorded = 0;"),
                                   ("@TEXT@", "    private void sendVoiceAsText(", "        cancelVoiceTranscription();")):
            body = section(cls.field, start, end)
            probe = probe.replace(marker, body.split("cleanupPlayer(true, true);", 1)[1].split("\n        }\n", 1)[1])
        probe = probe.replace("org.telegram.ui.IllgramFeatures", "IllgramFeatures").replace("it.belloworld.mercurygram.vault.MgVault", "MgVault")
        probe = probe.replace("org.fluxgram.ui.UiText", "UiText")
        for name, code in (("ChatActivity", cls.chat), ("ChatActivityEnterView", cls.field),
                           ("MediaController", cls.media), ("InstantCameraView2", cls.camera), ("Probe", probe)):
            (root / (name + ".java")).write_text(code, encoding="utf-8")
        subprocess.run([jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", tmp.name, "Probe.java"], cwd=root, check=True, timeout=30)
        cls.command = [jdk / "java", "-ea", "-cp", tmp.name, "Probe"]

    def run_probe(self, scenario):
        result = subprocess.run([*self.command, scenario], cwd=self.root, timeout=15, capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_host_syntax(self):
        self.run_probe("parse")

    def test_voice_off_review_resume_and_fast_release(self):
        self.run_probe("voice")
        self.assertEqual(self.field.count("if (illgramReviewVoice()) return true;"), 2)
        for block in self.field.split("if (illgramReviewVoice()) return true;")[1:]:
            self.assertLess(block.index("AlertsCreator.needsPaidMessageAlert"), block.index("stopRecording(isInScheduleMode()"))
        self.assertIn("illgramVoiceReady = illgramPauseRequested = false;", self.field)
        self.assertIn("NotificationCenter.recordResumed) {\n            illgramPauseRequested = false;", self.field)

    def test_same_account_pause_keeps_other_draft(self):
        self.run_probe("pause")

    def test_same_account_resume_keeps_other_draft(self):
        self.run_probe("resume")

    def test_round_resume_only_updates_its_own_input_during_review(self):
        self.assertIn("recordingGuid = delegate.getClassGuid();", self.camera)
        self.assertIn("recordingGuid = parentFragment.getClassGuid();", self.field)
        self.run_probe("round")

    def test_disabled_review_preserves_round_resume_broadcast(self):
        self.run_probe("roundOff")

    def test_send_previous_draft_does_not_cancel_current_recording(self):
        self.run_probe("send")

    def test_disabled_review_still_isolates_voice_events_and_cleanup(self):
        self.run_probe("disabled")

    def test_restored_recorder_still_enters_review(self):
        self.run_probe("restored")

    def test_resumed_recorder_still_enters_review(self):
        self.run_probe("resumed")

    def test_dismiss_old_draft_keeps_live_recorder(self):
        self.run_probe("dismiss")

    def test_old_draft_controls_do_not_change_another_recording(self):
        for scenario in ("continue", "trim", "paid"):
            with self.subTest(scenario=scenario):
                self.run_probe(scenario)

    def test_sticker_cancel_confirm_once_and_off(self):
        self.assertIn("org.fluxgram.ui.UiText.locale().getLanguage()", self.chat)
        self.run_probe("sticker")
        self.assertEqual(self.chat.count("illgramConfirmSticker(sticker, null,"), 2)
        self.assertIn("illgramConfirmSticker(document, parent, () -> AlertsCreator.ensurePaidMessageConfirmation", self.chat)
        block = section(self.field, "    public void onStickerSelected(TLRPC.Document", "    public boolean canSchedule()")
        self.assertIn("BottomSheet.Builder picker = AlertsCreator.createScheduleDatePickerDialog", self.chat)
        markers = ["illgramScheduleSticker", "final Runnable selected", "ensurePaidMessageConfirmation",
                   "slowModeTimer", ".sendSticker(", "setFieldText", "parentFragment.illgramConfirmSticker("]
        self.assertEqual([block.index(m) for m in markers], sorted(block.index(m) for m in markers))

    def test_stale_or_forbidden_destination(self):
        self.run_probe("stale")

    def test_scheduled_sticker_cancel_and_stale_input(self):
        self.run_probe("schedule")

    def test_paid_sticker_waits_and_preserves_new_text(self):
        self.run_probe("paidSticker")

    def test_paid_sticker_topup_resume(self):
        for source in ("suggest", "panel"):
            for mode in ("active", "paused", "cancel", "duplicate", "destroy", "late", "resumed"):
                with self.subTest(source=source, mode=mode):
                    self.run_probe("topup:" + source + ":" + mode)

    def test_paid_sticker_topup_changed_destination(self):
        for source in ("suggest", "panel"):
            with self.subTest(source=source):
                self.run_probe("topup:" + source + ":changed")

    def test_paid_sticker_only_confirmed_paid_requests_resume(self):
        self.run_probe("topupSafety")

    def test_paid_sticker_panel_binding_and_bubble(self):
        for mode in ("bound", "slot", "peer", "detached", "panelDestroyed", "bubble", "bubbleOwner"):
            with self.subTest(mode=mode):
                self.run_probe("binding:" + mode)

    def test_paid_sticker_topup_price_balance_and_cancel(self):
        for source in ("suggest", "panel"):
            for mode in ("priceUp","priceDown","priceZero","contact","lowBalance","unknownBalance","payCancel","stickerCancel"):
                with self.subTest(source=source, mode=mode):
                    self.run_probe("topup:" + source + ":" + mode)

    def test_paid_sticker_dismiss_race_and_new_operation(self):
        for source in ("suggest","panel"):
            for mode in ("race","closed","replace","newAction","pendingNew","differentSticker","switchBack",
                         "bubbleLow","bubbleUnknown","bubbleEnough","priceRetry","balanceTimeout","readEnough","readLow","readFailure"):
                with self.subTest(source=source,mode=mode):
                    self.run_probe("race:" + source + ":" + mode)

    def test_关闭动画中到账沿用原版会发送(self):
        # 同页、目标、贴纸和已确认价格均未变。原生在窗口完全移除前仍派发余额回调。
        for source in ("suggest", "panel"):
            for mode in ("unchanged", "unchangedPaused"):
                with self.subTest(source=source, mode=mode):
                    self.run_probe("race:" + source + ":" + mode)


PROBE = r"""
import java.io.File;
import javax.tools.*;
import com.sun.source.util.JavacTask;
import java.util.*;
public class Probe {
    static class BuildVars {static final boolean LOGS_ENABLED=false;}
    static class FileLog {static void d(String s){}}
    static boolean voice, sticker, gif, allowed=true, locked, paused;
    static Locale language=Locale.CHINESE;
    static class IllgramFeatures { static boolean on(String key) {
        return key.equals("voice") ? voice : key.equals("sticker") && sticker;
    }}
    static class TLRPC {
        static class Document { long id=301,access_hash=41;int dc_id=2; } static class TL_document extends Document {}
        static class TL_messages_stickerSet {}
    }
    static class TL_stories { static class StoryItem {} }
    static class ChatActivityEnterView {
        String text="🙂";
        int recent;
        CharSequence getFieldText(){return text;}
        void setFieldText(String value){text=value;}
        void addStickerToRecent(Object doc){recent++;}
    }
    static class MessageObject {
        static class SendAnimationData {}
        static boolean isGifDocument(TLRPC.Document doc){return gif;}
        static String findAnimatedEmojiEmoticon(Object doc){return "🙂";}
    }
    static class ReplyQuote { boolean outdated; }
    static class DialogObject {
        static String getDialogTitle(Object peer){return peer.toString();}
        static long getMessagesStarsPrice(boolean blocked){return blocked?2L:0L;}
    }
    static class StarsController {
        static final StarsController instance=new StarsController();
        static StarsController getInstance(int account){assert account==1;return instance;}
        boolean available=true;
        long amount=2;
        boolean balanceAvailable(){return available;}
        StarsController getBalance(){return this;}
        int reads;
        Runnable loaded;
        Object snapshot=new Object();
        Object getBalance(boolean withMinus,Runnable after,boolean force){
            if(after!=null){assert force;reads++;loaded=after;}
            return snapshot;
        }
        void result(boolean success,long n){
            available=true;
            if(success){amount=n;snapshot=new Object();}
            loaded.run();
        }
    }
    static class ChatObject { static boolean canSendStickers(Object chat){return allowed;} }
    static class MgVault { static boolean refusesLockedSend(int a,long p){return locked;} }
    static class UiText {
        static Locale locale(){return language;}
        static String pick(String zh,String en){return language.equals(Locale.CHINESE)?zh:en;}
        static String suffix(long n,String zh,String one,String other){return pick(zh,n==1?one:other);}
    }
    static class BulletinFactory {
        static Probe of(Probe fragment){return fragment;}
    }
    int warnings;
    String lastWarning;
    Probe createErrorBulletin(String text){assert !text.isBlank();lastWarning=text;return this;}
    void show(){warnings++;}
    static class FrameLayout {
        FrameLayout(Object context){}
        void addView(StickerCell cell,Object layout){assert cell.document==chosen;}
    }
    static class StickerCell {
        Object document;
        StickerCell(Object context,Object theme){}
        void setSticker(Object doc,Object parent){document=doc;}
    }
    static class LayoutHelper {static Object createFrame(int a,int b,int c){return null;}}
    static class Gravity {static int CENTER;}
    interface Click {void run(Object d,int w);}
    static class AlertDialog {
        static class Builder {
            String title,text,positive,negative; Click accept; FrameLayout preview;
            Builder(Object c,Object t){}
            void setTitle(String s){title=s;}
            void setMessage(String s){text=s;}
            void setView(FrameLayout v){preview=v;}
            void setNegativeButton(String s,Click c){negative=s;assert c==null;}
            void setPositiveButton(String s,Click c){positive=s;accept=c;}
            Builder create(){return this;}
        }
    }
    static final TLRPC.TL_document chosen=new TLRPC.TL_document();
    AlertDialog.Builder shown;
    interface Dismiss {void closed(Object d);}
    Dismiss dismissed;
    Object showDialog(AlertDialog.Builder dialog){return showDialog(dialog,null);}
    Object showDialog(AlertDialog.Builder dialog,Dismiss listener){
        assert shown==null;shown=dialog;dismissed=listener;return dialog;
    }
    Object getVisibleDialog(){return shown;}
    void closePrompt(){
        var old=shown;
        if(dismissed!=null)dismissed.closed(old);
        if(shown==old)shown=null;
        AndroidUtilities.drain();
    }
    static class BottomSheet {
        static class Builder {
            BottomSheet sheet=new BottomSheet();
            BottomSheet create(){return sheet;}
        }
        Dismiss dismissed;
        void setOnDismissListener(Dismiss d){dismissed=d;}
    }
    static class AlertsCreator {
        interface ScheduleDatePickerDelegate {void didSelectDate(boolean notify,int date,int repeat);}
        static ScheduleDatePickerDelegate choose;
        static BottomSheet.Builder picker;
        static BottomSheet.Builder createScheduleDatePickerDialog(Object activity,long peer,ScheduleDatePickerDelegate callback,Object theme){
            choose=callback;
            return picker=new BottomSheet.Builder();
        }
        static void closeDate(){
            var sheet=picker.create();
            if(sheet.dismissed!=null)sheet.dismissed.closed(sheet);
            picker=null;choose=null;
            AndroidUtilities.drain();
        }
        static boolean delayed;
        static java.util.function.LongConsumer pending;
        static boolean topup;
        static boolean cancelPayment;
        static int paymentPrompts;
        static long initialBalance;
        static boolean observing;
        static Runnable whenPurchased;
        interface Price { void run(long stars); }
        // 与正式代码的判断一致：不是当前账号就不进充值页。
        static boolean illgramTopUpElsewhere(int account){return account!=UserConfig.selectedAccount;}
        static void payment(int currentAccount,long balance,long price,long send_paid_messages_stars,Price confirmedPrice) {
            @BALANCE@
        }
        static int dismissedSheets;
        static void dismiss(){dismissedSheets++;}
        static void dismissInternal(){observing=false;}
        static void deliverBalance(){if(observing)balanceUpdated(2,2);}
        static void balanceUpdated(long balance,long starsNeeded) {
            @PURCHASED@
        }
        static void ensurePaidMessageConfirmation(int account,long peer,int count,java.util.function.LongConsumer paid){
            if(topup){
                assert account==1 && peer==42L && count==1;
                paymentPrompts++;
                if(cancelPayment)return;
                observing=initialBalance<2;
                payment(account,initialBalance,2L,2L,paid::accept);
                return;
            }
            if(delayed)pending=paid;else paid.accept(0L);
        }
    }
    int chatMode,MODE_SCHEDULED=1;
    Object sendAnimationData;
    long getDialogId(){return dialog_id;}
    Object getMessageChatSendParams(){return null;}
    Object getSendMessageSuggestionParams(){return null;}
    void hideFieldPanel(boolean value){}
    SendMessagesHelper getSendMessagesHelper(){return SendMessagesHelper.instance;}
    void suggest(){
        TLRPC.TL_document document=chosen;
        Object parent=null;
        @SUGGEST@
    }
    int currentAccount=1, sends;
    int getCurrentAccount(){return currentAccount;}
    boolean inBubbleMode;
    boolean isInBubbleMode(){return inBubbleMode;}
    Probe inputPanel=this;
    Probe getChatActivityEnterView(){return inputPanel;}
    long dialog_id=42,topicId=9,subId=3;
    long getTopicId(){return topicId;}
    long threadId=9;
    long getThreadId(){return threadId;}
    long getSendMonoForumPeerId(){return subId;}
    Probe activity=this;
    Probe getParentActivity(){return activity;}
    boolean isDestroyed(){return destroyed;}
    boolean lastFragment=true;
    boolean isLastFragment(){return lastFragment;}
    boolean isPaused(){return paused;}
    boolean isFinishing(){return false;}
    boolean isFinished;
    static class UserConfig {
        static int selectedAccount=1;
        long owner=99;
        long getClientUserId(){return owner;}
    }
    final UserConfig config=new UserConfig();
    UserConfig getUserConfig(){return config;}
    void resumeSticker(){paused=false; @STICKER_RESUME@ AndroidUtilities.drain();}
    void destroySticker(){@STICKER_DESTROY@ isFinished=true;destroyed=true;}
    Object currentUser=null,currentChat="测试群",themeDelegate;
    Probe parentFragment=this;
    boolean isTopic;
    ChatActivityEnterView chatActivityEnterView=new ChatActivityEnterView();
    MessageObject replyingMessageObject=new MessageObject();
    ReplyQuote replyingQuote=new ReplyQuote();
    static class Preview {
        Preview forwardMessages;
        void getSelectedMessages(ArrayList<MessageObject> out){out.clear();}
    }
    Preview messagePreviewParams;
    @STICKER@
    boolean isLiveComment;
    int slowModeTimer,searchingType;
    Probe emojiView=this,slowModeButton=this;
    void showQuoteMessageUpdate(){throw new AssertionError();}
    boolean isInScheduleMode(){return chatMode==MODE_SCHEDULED;}
    String getText(){return "";}
    void onUpdateSlowModeButton(Object button,boolean animate,String text){warnings++;}
    void setSearchingTypeInternal(int n,boolean animate){searchingType=n;}
    void closeSearch(boolean animate){} void hideSearchKeyboard(){}
    void setStickersExpanded(boolean b,boolean c,boolean d){}
    TL_stories.StoryItem getReplyToStory(){return null;}
    int panelSends;
    void onMessageSend(Object message,boolean notify,int date,int n,int m){panelSends++;}
    void setFieldText(String value){chatActivityEnterView.setFieldText(value);}
    @CONFIRM@
    @PANEL@
    void select(){illgramConfirmSticker(chosen,null,()->sends++);}
    static class MediaController {
        static MediaController instance=new MediaController();
        static MediaController getInstance(){return instance;}
        int pauses, recordingGuid=7, recordingCurrentAccount=1, cleanups; boolean paused,once;
        String recordingDraftPath;
        @ORIGIN@
        void cleanRecording(boolean delete){cleanups++;}
        int trims;
        void trimCurrentRecording(long left,long right,Runnable resume){trims++;resume.run();}
        void stopRecording(int mode,boolean notify,int date,boolean once,long stars){cleanups++;}
        void notice(int n){switch(n){ @NOTICES@ default:throw new AssertionError();}}
        boolean isRecordingPaused(){return paused;}
        void toggleRecordingPause(boolean value){pauses++;paused=!paused;once=value;}
    }
    boolean destroyed,recordingAudioVideo=true,sendButtonVisible=true,calledRecordRunnable,voiceOnce=true;
    boolean illgramAwaitVoicePreview, illgramSavingVoice;
    long illgramVoiceEpoch;
    static class IllgramVoiceTarget {}
    IllgramVoiceTarget illgramVoiceTarget=new IllgramVoiceTarget();
    void illgramInvalidateVoiceSend(){illgramVoiceEpoch++;}
    boolean illgramVoiceSendAllowed(){return !illgramVoiceSwitchBusy();}
    boolean illgramVoiceAllowed(boolean localDraft){return illgramVoiceSendAllowed();}
    class IllgramVoiceSend {
        boolean claimed;
        boolean check(){return illgramVoiceSendAllowed();}
        boolean valid(boolean localDraft){return check();}
    }
    boolean illgramVoiceSwitchBusy(){return illgramSavingVoice || illgramAwaitVoicePreview;}
    void illgramVoicePreviewReady(){illgramAwaitVoicePreview=false;}
    int recordingGuid=7, stopped;
    Probe delegate=this,slideText=this;
    void needStartRecordAudio(int n){assert n==0;stopped++;}
    void setEnabled(boolean enabled){assert !enabled;}
    @VOICE@
    void started(boolean audio){ @STARTED@ }
    static class NotificationCenter {
        static final int recordPaused=1,recordResumed=2,audioDidSent=3;
        static final NotificationCenter center=new NotificationCenter();
        static NotificationCenter getInstance(int account){assert account==1;return center;}
        Probe a,b;
        int lastArgumentCount;
        void postNotificationName(int id,Object...args){
            lastArgumentCount=args.length;
            a.didReceivedNotification(id,1,args);b.didReceivedNotification(id,1,args);
        }
    }
    static class SendMessagesHelper {
        static SendMessagesHelper instance=new SendMessagesHelper();
        static SendMessagesHelper getInstance(int account){return instance;}
        int stickers;
        Object[] last;
        void sendSticker(Object...args){stickers++;last=args;}
        static class SendMessageParams {
            Object[] fields;
            static SendMessageParams of(Object... values){var p=new SendMessageParams();p.fields=values;return p;}
        }
    }
    static class AndroidUtilities {
        static Queue<Runnable> queued=new ArrayDeque<>();
        static Runnable timeout;
        static void runOnUIThread(Runnable r,long t){timeout=r;}
        static void cancelRunOnUIThread(Runnable r){if(timeout==r)timeout=null;}
        static void runOnUIThread(Runnable r){queued.add(r);}
        static void drain(){while(!queued.isEmpty())queued.remove().run();}
    }
    static class SystemClock {static long uptimeMillis(){return 100;}}
    int PAUSE_PREVIEW_WAIT_VIDEO=2,PAUSE_PREVIEW_WAIT=1,RECORD_STATE_ENTER=1;
    long millisecondsRecorded,pausePreviewPendingUntil;
    Probe recordTimerView;
    void start(long ignored){} boolean pausePreviewPending(){return false;}
    boolean videoMode, resumeNotificationPending;
    void checkSendButton(boolean ignored){} boolean isInVideoMode(){return videoMode;}
    void roundResume(){ @ROUND@ }
    void updateRecordInterface(int state,boolean flag){}
    void restored(){@RESTORE@}
    static class MessagesController {
        static final MessagesController instance=new MessagesController();
        static MessagesController getInstance(int account){assert account==1;return instance;}
        long price=2;
        boolean blocked;
        long getSendPaidMessagesStars(long dialog){assert dialog==42;return price;}
        boolean isUserContactBlocked(long dialog){assert dialog==42;return blocked;}
        static MessagesController getGlobalMainSettings(){return new MessagesController();}
        MessagesController edit(){return this;}
        MessagesController putInt(String key,int value){return this;}
        void apply(){}
    }
    MessagesController getMessagesController(){return MessagesController.getInstance(currentAccount);}
    Probe audioTimelineView=this;
    long getAudioLeftMs(){return 200;}
    long getAudioRightMs(){return 1200;}
    boolean isVideoRecordingPaused(){return false;}
    void toggleVideoRecordingPause(){throw new AssertionError();}
    boolean confirmPaid(boolean alertShown){@PAID@}
    void controls(String scenario){
        @RESUME@
        @TRIM@
        if(scenario.equals("paid"))assert confirmPaid(true);
        else if(scenario.equals("trim"))trim.run();
        else resume.run();
    }
    static class MediaDataController {
        static final int TYPE_IMAGE=1;
        static int recent;
        void addRecentSticker(int type,Object parent,Object sticker,int time,boolean gif){recent++;}
        static MediaDataController getInstance(int account){return new MediaDataController();}
        void pushDraftVoiceMessage(long dialog,long topic,Object draft){}
        void pushDraftVoiceMessage(long dialog,long topic,Object draft,String expectedPath){}
        boolean hasDifferentVoiceDraft(long dialog,long topic,String expectedPath){return false;}
    }
    void resetDraft(){@RESET@}
    void convertToText(){@TEXT@}
    TLRPC.TL_document audioToSend;
    Object videoToSendMessageObject;
    String audioToSendPath;
    @FILTER@
        if(false){
        @EVENTS@
        @DRAFT@
        }
    }
    Object getThreadMessage(){return null;}
    Object[] sendDraft(){
        if(audioToSend==null)return null;
        boolean notify=true;int scheduleDate=0,scheduleRepeatPeriod=0;
        if(false){
        @CLEAN@
        @PARAMS@
        return params.fields;
    }
    static void sessions(String scenario){
        voice=!scenario.equals("disabled");
        var center=NotificationCenter.center;
        var recorder=MediaController.instance;
        for(int n=0;n<6;n++){
            boolean resume=n==0||n==5;
            if(scenario.equals("pause")&&resume||scenario.equals("resume")&&!resume)continue;
            Probe a=center.a=new Probe(),b=center.b=new Probe();
            a.recordingGuid=11;a.dialog_id=100;a.recordingAudioVideo=false;
            b.recordingGuid=recorder.recordingGuid=12;b.dialog_id=200;
            var first=a.audioToSend=new TLRPC.TL_document();
            a.audioToSendPath="A.ogg";
            if(scenario.equals("send")){
                recorder.cleanups=0;
                Object[] p=a.sendDraft();
                assert p[0]==first&&p[2].equals("A.ogg")&&p[3].equals(100L);
                assert recorder.cleanups==0:"A cleaned B's recording";
                recorder.recordingGuid=11;a.sendDraft();assert recorder.cleanups==1;
                continue;
            }
            if(voice && (n==1||n==4)){
                recorder.paused=false;
                b.started(true);
                assert b.illgramReviewVoice() && recorder.paused && b.stopped==1;
            }
            recorder.notice(n);
            if(!voice){
                assert center.lastArgumentCount==1 && a.audioToSend==first;
                recorder.cleanups=0;a.sendDraft();assert recorder.cleanups==0;
            }
            if(!resume){
                var second=new TLRPC.TL_document();
                center.postNotificationName(NotificationCenter.audioDidSent,12,second,"B.ogg");
                assert b.audioToSend==second && !b.recordingAudioVideo;
            } else assert b.recordingAudioVideo && b.audioToSend==null;
            assert !a.recordingAudioVideo && a.audioToSend==first:"foreign event cleared A at "+n;
            int event=resume?NotificationCenter.recordResumed:NotificationCenter.recordPaused;
            a.didReceivedNotification(event,2,a.recordingGuid);
            assert a.audioToSend==first;
            a.destroyed=true;a.didReceivedNotification(event,1,a.recordingGuid);
            assert a.audioToSend==first;a.destroyed=false;
            Object[] p=a.sendDraft();
            assert p[0]==first&&p[2].equals("A.ogg")&&p[3].equals(100L);
        }
    }
    Runnable topupStart(boolean panel) {
        paused=locked=false; allowed=sticker=true;
        // 充值页只能替当前账号充值。气泡场景改为进入充值页之后，主窗口才切到另一个账号。
        UserConfig.selectedAccount=1;
        SendMessagesHelper.instance=new SendMessagesHelper();
        MediaDataController.recent=0;
        AlertsCreator.topup=true; AlertsCreator.whenPurchased=null; AlertsCreator.dismissedSheets=0;
        if(panel)onStickerSelected(chosen,"🙂",null,null,true,true,0,0);
        else suggest();
        Probe host=panel?parentFragment:this;
        assert host.shown!=null && host.shown.title.equals("发送这张贴纸？");
        host.shown.accept.run(null,1);
        assert AlertsCreator.whenPurchased==null;
        host.closePrompt();
        assert AlertsCreator.whenPurchased!=null;
        if(parentFragment.isInBubbleMode())UserConfig.selectedAccount=2;
        AlertsCreator.balanceUpdated(1,2);
        assert AlertsCreator.whenPurchased!=null && getSendMessagesHelper().stickers==0;
        return AlertsCreator.whenPurchased;
    }
    void assertSticker(boolean panel,String mode,int expected,int notices,ChatActivityEnterView input,String text) {
        var helper=getSendMessagesHelper();
        String state=(panel?"面板":"建议栏")+" "+mode+" 实际发送="+helper.stickers+" 提示="+warnings
            +" 最近="+(input.recent+MediaDataController.recent)+" 输入保留="+text.equals(input.text);
        assert helper.stickers==expected && warnings==notices:state;
        assert input.recent==(panel?0:expected) && MediaDataController.recent==(panel?expected:0):state;
        assert panelSends==(panel?expected:0) && text.equals(input.text):state;
        if(expected>0){
            var args=helper.last;
            assert args[0]==chosen && args[2].equals(42L) && args[3]==replyingMessageObject:state;
            assert args[6]==replyingQuote && args[14].equals(2L) && args[15].equals(3L):state;
        }
        if(notices>0)assert lastWarning!=null && lastWarning.contains("贴纸未发送"):state;
    }
    void topup(boolean panel,String mode) {
        if(mode.equals("payCancel") || mode.equals("stickerCancel")){
            sticker=AlertsCreator.topup=true;
            AlertsCreator.cancelPayment=mode.equals("payCancel");
            if(panel)onStickerSelected(chosen,"🙂",null,null,true,true,0,0);
            else suggest();
            if(AlertsCreator.cancelPayment)shown.accept.run(null,1);
            closePrompt();
            assert AlertsCreator.paymentPrompts==(AlertsCreator.cancelPayment?1:0);
            assert AlertsCreator.whenPurchased==null;
            paused=true;AlertsCreator.balanceUpdated(2,2);resumeSticker();
            assertSticker(panel,mode,0,0,chatActivityEnterView,"🙂");
            return;
        }
        if(mode.equals("changed")){
            List<String> failures=new ArrayList<>();
            for(String reason:List.of("account","selected","owner","dialog","topic","thread","subPeer",
                                      "text","input","reply","quote","mode","locked","permission","page","activity")){
                Probe p=new Probe();
                var field=p.chatActivityEnterView;
                p.topupStart(panel);
                paused=true;
                AlertsCreator.balanceUpdated(2,2);AndroidUtilities.drain();
                p.assertSticker(panel,reason,0,0,field,"🙂");
                switch(reason){
                    case "account" -> p.currentAccount++;
                    case "selected" -> UserConfig.selectedAccount++;
                    case "owner" -> p.config.owner++;
                    case "dialog" -> p.dialog_id++;
                    case "topic" -> p.topicId++;
                    case "thread" -> p.threadId++;
                    case "subPeer" -> p.subId++;
                    case "text" -> field.text="新文字";
                    case "input" -> p.chatActivityEnterView=new ChatActivityEnterView();
                    case "reply" -> p.replyingMessageObject=new MessageObject();
                    case "quote" -> p.replyingQuote.outdated=true;
                    case "mode" -> p.chatMode=MODE_SCHEDULED;
                    case "locked" -> locked=true;
                    case "permission" -> allowed=false;
                    case "page" -> p.lastFragment=false;
                    case "activity" -> p.activity=new Probe();
                }
                p.resumeSticker();p.resumeSticker();
                try {
                    p.assertSticker(panel,reason,0,1,field,reason.equals("text")?"新文字":"🙂");
                    assert AlertsCreator.picker==null:reason;
                } catch(AssertionError failure){ failures.add(failure.getMessage()); }
            }
            assert failures.isEmpty():failures;
            return;
        }
        var field=chatActivityEnterView;
        Runnable callback=topupStart(panel);
        paused=!mode.equals("active") && !mode.equals("duplicate");
        if(mode.equals("cancel")){
            AlertsCreator.whenPurchased=null;resumeSticker();
            assertSticker(panel,mode,0,0,field,"🙂");return;
        }
        if(mode.equals("late"))destroySticker();
        if(mode.equals("resumed"))resumeSticker();
        AlertsCreator.balanceUpdated(2,2);AndroidUtilities.drain();
        assert AlertsCreator.dismissedSheets==1 && AlertsCreator.whenPurchased==null;
        if(paused)assertSticker(panel,mode,0,0,field,"🙂");
        switch(mode){
            case "priceUp" -> MessagesController.instance.price=3;
            case "priceDown" -> MessagesController.instance.price=1;
            case "priceZero" -> MessagesController.instance.price=0;
            case "contact" -> {MessagesController.instance.price=0;MessagesController.instance.blocked=true;}
            case "lowBalance" -> StarsController.instance.amount=1;
            case "unknownBalance" -> StarsController.instance.available=false;
        }
        if(mode.equals("destroy"))destroySticker();
        if(mode.equals("duplicate") || mode.equals("paused"))callback.run();
        resumeSticker();resumeSticker();
        if(mode.startsWith("price") || mode.endsWith("Balance")){
            assertSticker(panel,mode,0,1,field,"🙂");
            assert AlertsCreator.paymentPrompts==1;
        }else if(mode.equals("destroy") || mode.equals("late")){
            callback.run();AndroidUtilities.drain();
            assertSticker(panel,mode,0,0,field,"🙂");
        }else{
            assertSticker(panel,mode,1,0,field,"");
            if(mode.equals("paused")){callback.run();AndroidUtilities.drain();assertSticker(panel,mode,1,0,field,"");}
        }
    }
    void topupSafety() {
        for(boolean panel:List.of(false,true)){
            // 用户已关确认，或付款回调给出零价。二者在暂停时均不得留下补发请求。
            for(boolean enabled:List.of(false,true)){
                Probe page=new Probe();
                paused=gif=locked=false; sticker=enabled; allowed=true;
                AlertsCreator.delayed=true;AlertsCreator.pending=null; AlertsCreator.topup=false;
                SendMessagesHelper.instance=new SendMessagesHelper();MediaDataController.recent=0;
                if(panel)page.onStickerSelected(chosen,"🙂",null,null,true,true,0,0);
                else page.suggest();
                if(enabled){page.shown.accept.run(null,1);page.closePrompt();}
                else assert page.shown==null;
                assert AlertsCreator.pending!=null;
                paused=true;
                AlertsCreator.pending.accept(enabled?0L:2L);
                page.resumeSticker();page.resumeSticker();
                page.assertSticker(panel,"未确认或零价",0,1,page.chatActivityEnterView,"🙂");
            }
            // 销毁后实例即使重新绑定，旧余额回调也不得命中新页面。
            Probe page=new Probe();
            Runnable stale=page.topupStart(panel);
            paused=true;page.destroySticker();
            page.isFinished=false;page.destroyed=false;
            page.resumeSticker(); stale.run(); AndroidUtilities.drain();
            page.assertSticker(panel,"销毁后重绑",0,0,page.chatActivityEnterView,"🙂");
        }
    }
    void race(boolean panel,String mode) {
        sticker=AlertsCreator.topup=true;
        ChatActivityEnterView input=chatActivityEnterView;
        if(mode.startsWith("bubble") || mode.startsWith("read") || mode.equals("balanceTimeout")){
            inBubbleMode=true;UserConfig.selectedAccount=2;
            boolean enough=mode.equals("bubbleEnough") || mode.equals("readEnough");
            boolean unknown=!(mode.equals("bubbleLow")||mode.equals("bubbleEnough"));
            var balance=StarsController.instance;
            balance.available=!unknown;
            balance.amount=AlertsCreator.initialBalance=unknown?0:enough?2:1;
            if(panel)onStickerSelected(chosen,"🙂",null,null,true,true,0,0);
            else suggest();
            if(shown!=null){shown.accept.run(null,1);closePrompt();}
            if(unknown){
                assert balance.reads==1 && AlertsCreator.paymentPrompts==0 && warnings==0:mode+" 读取次数="+balance.reads;
                assert AndroidUtilities.timeout!=null;
                if(mode.equals("balanceTimeout")){
                    AndroidUtilities.timeout.run();
                    balance.result(true,2);
                }else{
                    boolean success=!mode.equals("readFailure");
                    AlertsCreator.initialBalance=enough?2:mode.equals("bubbleUnknown")?0:1;
                    balance.result(success,AlertsCreator.initialBalance);
                    balance.loaded.run();
                }
                AndroidUtilities.drain();
            }
            assert AlertsCreator.paymentPrompts==(enough?1:0):mode+" 进入原生付款次数="+AlertsCreator.paymentPrompts;
            if(enough)assertSticker(panel,mode,1,0,input,"");
            else{
                assert getSendMessagesHelper().stickers==0 && input.text.equals("🙂") && warnings==1:mode;
                assert MediaDataController.recent==0 && input.recent==0 && panelSends==0;
                boolean failed=mode.equals("balanceTimeout")||mode.equals("readFailure");
                assert lastWarning.equals(failed?"暂时无法确认余额，未发送":"余额不足。请切换到该账号充值后再发送"):lastWarning;
                resumeSticker();assert getSendMessagesHelper().stickers==0;
            }
            return;
        }
        Runnable callback=topupStart(panel);
        assert AlertsCreator.observing;
        // 退场开始时订阅还在，直到 dismissInternal 才移除。余额回调体取自宿主。
        AlertsCreator.dismiss();
        if(mode.equals("unchanged") || mode.equals("unchangedPaused")){
            paused=mode.equals("unchangedPaused");
            AlertsCreator.deliverBalance();
            assert AlertsCreator.whenPurchased==null;
            AlertsCreator.dismissInternal();
            if(paused)assertSticker(panel,mode,0,0,input,"🙂");
            resumeSticker();callback.run();resumeSticker();
            assertSticker(panel,mode,1,0,input,"");
            return;
        }
        if(mode.equals("closed"))AlertsCreator.dismissInternal();
        if(mode.equals("newAction")){
            select();closePrompt();
        }
        paused=true;
        if(mode.equals("switchBack"))UserConfig.selectedAccount=2;
        AlertsCreator.deliverBalance();
        assert (AlertsCreator.whenPurchased==null)==!mode.equals("closed"):mode;
        AlertsCreator.dismissInternal();
        assertSticker(panel,mode,0,0,input,"🙂");
        if(mode.equals("closed")){
            resumeSticker();assertSticker(panel,mode,0,0,input,"🙂");return;
        }
        if(mode.equals("pendingNew")){
            paused=false;select();closePrompt();
        }
        if(mode.equals("switchBack"))UserConfig.selectedAccount=1;
        if(mode.equals("differentSticker"))chosen.id++;
        if(mode.equals("priceRetry"))MessagesController.instance.price=3;
        if(mode.equals("race"))dialog_id++;
        if(mode.equals("replace"))input.text="新操作";
        resumeSticker();resumeSticker();
        String text=mode.equals("replace")?"新操作":"🙂";
        assertSticker(panel,mode,0,1,input,text);
        if(mode.equals("priceRetry")){
            assert lastWarning.contains("重新确认");
            MessagesController.instance.price=2;
            callback.run();resumeSticker();
            assertSticker(panel,mode,0,1,input,text);
            if(panel)onStickerSelected(chosen,"🙂",null,null,true,true,0,0);
            else suggest();
            assert shown!=null && AlertsCreator.paymentPrompts==1;
            shown.accept.run(null,1);closePrompt();
            assert AlertsCreator.paymentPrompts==2;
            AlertsCreator.deliverBalance();
            assertSticker(panel,mode,1,1,input,"");
        }
    }
    void binding(String mode) {
        // 输入面板与聊天页分别持有账号、收件人和生命周期，不能只核对一侧。
        Probe panel=new Probe();inputPanel=panel;panel.parentFragment=this;
        panel.chatActivityEnterView=chatActivityEnterView;
        panel.replyingMessageObject=replyingMessageObject;panel.replyingQuote=replyingQuote;
        inBubbleMode=mode.startsWith("bubble");
        panel.topupStart(true);paused=true;
        AlertsCreator.balanceUpdated(2,2);AndroidUtilities.drain();
        assert getSendMessagesHelper().stickers==0;
        switch(mode){
            case "slot" -> panel.currentAccount++;
            case "peer" -> panel.dialog_id++;
            case "detached" -> inputPanel=new Probe();
            case "panelDestroyed" -> panel.destroyed=true;
            case "bubbleOwner" -> config.owner++;
        }
        resumeSticker();resumeSticker();
        int expected=mode.equals("bound")||mode.equals("bubble")?1:0;
        String state=mode+" 实际发送="+getSendMessagesHelper().stickers+" 提示="+warnings;
        assert getSendMessagesHelper().stickers==expected && warnings==1-expected:state;
        assert panel.panelSends==expected && MediaDataController.recent==expected:state;
        assert chatActivityEnterView.text.equals(expected==1?"":"🙂"):state;
        if(expected==1)assert getSendMessagesHelper().last[2].equals(42L):state;
        else assert lastWarning!=null && lastWarning.contains("贴纸未发送"):state;
    }
    void check(String scenario) throws Exception {
        if(scenario.startsWith("race:")){
            String[] parts=scenario.split(":");
            race(parts[1].equals("panel"),parts[2]);return;
        }
        if(scenario.startsWith("binding:")){binding(scenario.substring(8));return;}
        if(scenario.equals("topupSafety")){topupSafety();return;}
        if(scenario.startsWith("topup:")){
            String[] parts=scenario.split(":");
            topup(parts[1].equals("panel"),parts[2]);return;
        }
        if (scenario.equals("parse")) {
            JavaCompiler compiler=ToolProvider.getSystemJavaCompiler();
            DiagnosticCollector<JavaFileObject> problems=new DiagnosticCollector<>();
            try (var manager=compiler.getStandardFileManager(problems,null,java.nio.charset.StandardCharsets.UTF_8)){
                var files=manager.getJavaFileObjects("ChatActivity.java","ChatActivityEnterView.java","MediaController.java","InstantCameraView2.java");
                ((JavacTask)compiler.getTask(null,manager,problems,List.of("-proc:none"),null,files)).parse();
                for(var problem:problems.getDiagnostics()) assert problem.getKind()!=Diagnostic.Kind.ERROR : problem;
            }
        } else if (scenario.equals("round") || scenario.equals("roundOff")) {
            voice=scenario.equals("round");
            var center=NotificationCenter.center;
            Probe a=center.a=new Probe(), b=center.b=new Probe();
            a.recordingGuid=11; a.dialog_id=100; a.recordingAudioVideo=false;
            var draft=a.audioToSend=new TLRPC.TL_document();
            a.audioToSendPath="A.ogg";
            b.recordingGuid=12; b.dialog_id=200; b.recordingAudioVideo=false;
            b.videoMode=b.resumeNotificationPending=true; b.videoToSendMessageObject=new Object();
            b.roundResume();
            assert !b.resumeNotificationPending && b.recordingAudioVideo && b.videoToSendMessageObject==null;
            assert !b.illgramVoiceReady : "round video resumed as audio";
            if (voice) {
                assert !a.recordingAudioVideo && a.audioToSend==draft : "round resume cleared another input's voice draft";
                assert center.lastArgumentCount==1;
                Object[] p=a.sendDraft();
                assert p[0]==draft && p[2].equals("A.ogg") && p[3].equals(100L);
            } else {
                assert center.lastArgumentCount==0 && a.audioToSend==null && a.recordingAudioVideo;
            }
        } else if (scenario.equals("restored") || scenario.equals("resumed")) {
            voice=true;recordingAudioVideo=false;
            if(scenario.equals("restored"))restored();
            else didReceivedNotification(NotificationCenter.recordResumed,1,recordingGuid);
            assert illgramReviewVoice() && MediaController.instance.pauses==1:"review lost after "+scenario;
        } else if (List.of("continue","trim","paid").contains(scenario)) {
            voice=true;audioToSend=new TLRPC.TL_document();
            MediaController recorder=MediaController.instance;
            recorder.recordingGuid=8;
            recorder.paused=!scenario.equals("paid");
            controls(scenario);
            assert recorder.trims==0 && recorder.pauses==0 && stopped==0:scenario+" changed another recording";
            assert warnings==(scenario.equals("paid")?0:1);
            recorder.recordingGuid=recordingGuid;
            controls(scenario);
            assert recorder.pauses==1 && stopped==1 && recorder.trims==(scenario.equals("trim")?1:0);
            voice=false;recorder.recordingGuid=8;recorder.paused=false;
            controls(scenario);
            assert recorder.pauses==1 && stopped==1 : "关试听也不能控制另一输入框的录音";
            recorder.recordingGuid=recordingGuid;
            if(scenario.equals("trim")){
                controls(scenario);
                assert recorder.trims==1 && recorder.pauses==1 : "续录期间迟到的裁剪操作不应执行";
                recorder.paused=true;
            }
            controls(scenario);
            assert recorder.pauses==2 && stopped==2 && recorder.trims==(scenario.equals("trim")?2:0);
        } else if (scenario.equals("dismiss")) {
            voice=true;audioToSend=new TLRPC.TL_document();MediaController.instance.recordingGuid=8;
            resetDraft();convertToText();assert MediaController.instance.cleanups==0:"dismiss stopped another recording";
            MediaController.instance.recordingGuid=recordingGuid;
            resetDraft();convertToText();assert MediaController.instance.cleanups==4;
        } else if (List.of("pause","resume","send","disabled").contains(scenario)) {
            sessions(scenario);
        } else if (scenario.equals("voice")) {
            MediaController recorder=MediaController.instance;
            assert !illgramReviewVoice() && recorder.pauses==0;
            voice=true;
            assert illgramReviewVoice() && recorder.pauses==0;
            started(false);assert recorder.pauses==0;
            started(true);assert recorder.pauses==1 && stopped==1 && recorder.once && calledRecordRunnable;
            assert illgramReviewVoice() && recorder.pauses==1;
            illgramPauseRequested=false;recorder.paused=false;voiceOnce=false;
            assert illgramReviewVoice() && recorder.pauses==2 && !recorder.once;
            recorder.recordingGuid=8;recorder.paused=false;illgramPauseRequested=false;
            assert illgramReviewVoice() && recorder.pauses==2;
            parentFragment=null;assert !illgramReviewVoice();
        } else if (scenario.equals("sticker")) {
            select();assert sends==1 && shown==null;
            Locale.setDefault(Locale.ENGLISH);
            sticker=true;select();assert sends==1 && shown.title.equals("发送这张贴纸？") && shown.preview!=null;
            assert shown.text.equals("测试群") && shown.negative.equals("取消");
            closePrompt();assert sends==1;
            language=Locale.ENGLISH;Locale.setDefault(Locale.CHINESE);select();
            assert sends==1 && shown.title.equals("Send this sticker?") && shown.positive.equals("Send");
            shown.accept.run(null,1);shown.accept.run(null,1);
            assert sends==1:"确认框关闭前已发送";
            closePrompt();assert sends==2;
            gif=true;select();assert sends==3 && shown==null;
        } else if (scenario.equals("paidSticker")) {
            sticker=true;
            AlertsCreator.delayed=true;
            suggest();shown.accept.run(null,1);
            assert AlertsCreator.pending==null;
            closePrompt();
            var field=chatActivityEnterView;
            field.text="修改后";
            AlertsCreator.pending.accept(2L);
            assert warnings==1 && getSendMessagesHelper().stickers==0 && field.recent==0 && field.text.equals("修改后");
            suggest();shown.accept.run(null,1);closePrompt();
            AlertsCreator.pending.accept(2L);
            assert getSendMessagesHelper().stickers==1 && field.recent==1 && field.text.isEmpty();
        } else if (scenario.equals("schedule")) {
            sticker=true;chatMode=MODE_SCHEDULED;
            var field=chatActivityEnterView;
            for(int i=0;i<3;i++){
                suggest();shown.accept.run(null,1);closePrompt();
                assert AlertsCreator.picker!=null;
                assert field.text.equals("🙂") && field.recent==0:"尚未选定日期就清空输入或计入最近";
                if(i>0)AlertsCreator.choose.didSelectDate(false,123,42);
                assert getSendMessagesHelper().stickers==0:"日期面板关闭前已发送";
                if(i==1)field.text="新输入";
                AlertsCreator.closeDate();
                if(i==0)assert field.text.equals("🙂") && field.recent==0;
                if(i==1){assert field.text.equals("新输入") && field.recent==0 && warnings==1;field.text="🙂";}
                assert getSendMessagesHelper().stickers==(i==2?1:0);
            }
            assert field.recent==1 && field.text.isEmpty();
        } else if (scenario.equals("stale")) {
            sticker=true;
            for(boolean beforeClick:new boolean[]{true,false})for(int i=0;i<11;i++){
                Probe p=new Probe();paused=locked=false;allowed=true;p.select();
                if(!beforeClick)p.shown.accept.run(null,1);
                switch(i){
                    case 0 -> p.currentAccount++;
                    case 1 -> p.dialog_id++;
                    case 2 -> p.topicId++;
                    case 3 -> p.subId++;
                    case 4 -> p.replyingQuote.outdated=true;
                    case 5 -> locked=true;
                    case 6 -> allowed=false;
                    case 7 -> paused=true;
                    case 8 -> p.chatActivityEnterView=null;
                    case 9 -> p.threadId++;
                    case 10 -> p.chatActivityEnterView.text="修改后";
                }
                if(beforeClick)p.shown.accept.run(null,1);
                p.closePrompt();assert p.sends==0;
                if(i!=7)assert p.warnings==1;
            }
        } else throw new AssertionError();
    }
    public static void main(String[] args)throws Exception {new Probe().check(args[0]);}
}
"""
