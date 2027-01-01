# SPDX-License-Identifier: GPL-2.0-or-later
"""重放保护通知、已显示副本和转发至服务之前的宿主分支。只用合成账号。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


def section(source, start, stop):
    pos = source.index(start)
    return source[pos:source.index(stop, pos + len(start))]


class RecallProtection(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        for key in ("recall-history", "recall-media", "recall-protection"):
            if key not in layers["CORE"]:
                layers["CORE"] += (key,)
        prefix = "TMessagesProj/src/main/java/"
        chat, translate, ghost = tools["patched_sources"](
            prefix + "org/telegram/ui/ChatActivity.java",
            prefix + "org/telegram/messenger/TranslateController.java",
            prefix + "it/belloworld/mercurygram/ui/MgChatGhostController.java")
        ui = layers["LAYERS"] / "src/org/telegram/ui"
        media = (ui / "RecallMedia.java").read_text(encoding="utf-8")
        recalls = (ui / "PrivateRecalls.java").read_text(encoding="utf-8")
        settings = (ui / "RecallSettings.java").read_text(encoding="utf-8")
        guard = "private void checkRecallProtection("
        deleted = chat[chat.index("} else if (id == NotificationCenter.messagesDeleted) {"):]
        replaced = chat[chat.index("} else if (id == NotificationCenter.replaceMessagesObjects) {"):]
        cleared = chat[chat.index("} else if (id == NotificationCenter.removeAllMessagesFromDialog) {"):]
        start_history = "public void cancelHistory()" if "public void cancelHistory()" in ghost else "public void showHistory("
        parts = {
            "PREDICATES": section(translate, "public static boolean isSummarizable(",
                                  "// Mercurygram: dialog-kind-agnostic"),
            "AUTO": section(translate, "private void checkTranslation(MessageObject messageObject,",
                            "final long dialogId = messageObject.getDialogId();"),
            "MANUAL": section(chat, "private void processSelectedOption(int option)", "boolean preserveDim = false;"),
            "SUMMARY": section(chat, "public void didPressSummarize(ChatMessageCell cell,",
                               "msg.messageOwner.summarizedOpen ="),
            "LINK": section(chat, "public void didPressUrl(ChatMessageCell cell,", "if (!longPress && messageMetricsView"),
            "PROTECTION": section(chat, guard, "@Override") if guard in chat else "",
            "NOTICE": section(chat, "public void didReceivedNotification(int id, int account, final Object... args)",
                              "if (id == NotificationCenter.messagesDidLoad)"),
            "RESUME": section(chat[chat.index("public void onResume() {"):], "checkShowBlur(false);",
                              "// Mercurygram: the setting may have changed"),
            "REVISIONS": section(settings, "private static final int COUNT =", "static final class State {"),
            "CAPTIONS": section(recalls, "private static final class CaptionRestore {", "private static void collectEdits("),
            "REGISTRY": section(recalls, "public interface Listener {", "private static void invalidate(")
                        + section(recalls, "private static void invalidate(", "\n  }") + "\n  }",
            "RESET": section(ghost, "@Override public void reset(", "\n    }") + "\n    }",
            "HISTORY": section(ghost, start_history, "public void confirmRemove("),
            "DELETED": section(deleted, "boolean scheduled =", "boolean update ="),
            "REPLACED": section(replaced, "if (did != dialog_id && did != mergeDialogId)", "doOnIdle("),
            "CLEARED": section(cleared, "if (dialog_id == did) {", "setFilterMessages(false);"),
            "REMOVE": section(chat, "public void mgProcessDeletedMessages(", "\n    }") + "\n    }",
            "PREVIEW": section(media, "@Override public void reset(", "\n  }\n}"),
        }
        code = PROBE
        for name, body in parts.items():
            code = code.replace("@" + name + "@", body)
        temp = tempfile.TemporaryDirectory(prefix="recall-protection-")
        cls.addClassCleanup(temp.cleanup)
        cls.root = Path(temp.name)
        cls.jdk = tools["jdk_bin"]()
        java = cls.root / "Guard.java"
        java.write_text(code, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", cls.root, "-d", cls.root, java], check=True, timeout=30)

    def run_case(self, name):
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "Guard", name], check=True, timeout=10)

    def test_translation_and_summary(self):
        self.run_case("auto")

    def test_manual_actions(self):
        self.run_case("manual")

    def test_channel_protection_and_account_isolation(self):
        self.run_case("channel")

    def test_group_ttl_and_open_previews(self):
        self.run_case("ttl")

    def test_resume_and_private_ttl(self):
        self.run_case("resume")

    def test_local_cleanup_does_not_request_next_page(self):
        self.run_case("last")

    def test_open_history_delete(self):
        self.run_case("historyDelete")

    def test_open_history_replace(self):
        self.run_case("historyReplace")

    def test_open_history_clear(self):
        self.run_case("historyClear")

    def test_pending_history_replace(self):
        self.run_case("historyPending")

    def test_pending_history_protection(self):
        self.run_case("historyProtection")

    def test_history_unavailable_reports_failure(self):
        self.run_case("historyUnavailable")

    def test_history_matches_saved_caption(self):
        self.run_case("historyCaption")


PROBE = """
import java.util.*;
class Guard {
    static class UiText { static String pick(String zh, String en) { return zh; } }
    static class TLRPC {
        static class Chat { boolean noforwards, restricted, min; List<String> restriction_reason; }
        static class Dialog { int ttl_period; }
        static class ChatFull extends Dialog { long id; }
        static class UserFull extends Dialog { boolean blocked; }
        static class TL_messageMediaWidget {}
        static class TL_messageMediaPoll {}
    }
    static class DialogObject {
        static boolean isChatDialog(long id) { return id < 0; }
        static boolean isUserDialog(long id) { return id > 0; }
    }
    static class ChatObject {
        static boolean isChannel(TLRPC.Chat c) { return true; }
        static boolean isNotInChat(TLRPC.Chat c) { return false; }
        static boolean isKickedFromChat(TLRPC.Chat c) { return false; }
    }
    static class NotificationCenter { static int updateInterfaces=1, chatInfoDidLoad=2; }
    static class UserConfig {
        UserConfig mg=this; boolean disableAiSummary;
        static UserConfig getInstance(int id) { return new UserConfig(); }
    }
    static class TextUtils { static boolean isEmpty(String t) { return t == null || t.isEmpty(); } }
    static class MessageObject {
        static int TYPE_TEXT=0, TYPE_VIDEO, TYPE_PHOTO, TYPE_VOICE, TYPE_ROUND_VIDEO, TYPE_FILE, TYPE_MUSIC,
                   TYPE_POLL, TYPE_ARTICLE;
        int currentAccount, type, id, date;
        boolean scheduled;
        boolean isDateObject;
        int dateKeyInt=1; String dateKey="day";
        MessageObject messageOwner=this;
        Object from_id;
        static long getPeerId(Object from) { return 81; }
        boolean mgDeletedGhost, isRestrictedMessage, voiceTranscriptionOpen, voiceTranscriptionFinal;
        String summary_from_language="en", message="x".repeat(110), voiceTranscription, rich_message;
        MessageObject(boolean local) { mgDeletedGhost=local; id=local ? 9 : 10; }
        int getId() { return id; }
        boolean isOutOwner() { return false; }
        boolean isSponsored() { return false; }
        static Object getMedia(MessageObject msg) { return null; }
    }
    int currentAccount=3, dispatches;
    long dialog_id=-81;
    Guard getMessagesController() { return this; }
    Object getParentActivity() { return this; }
    TLRPC.Chat chat=new TLRPC.Chat();
    TLRPC.UserFull user=new TLRPC.UserFull();
    TLRPC.ChatFull full=new TLRPC.ChatFull();
    Map<Long,TLRPC.Dialog> dialogs_dict=new HashMap<>();
    TLRPC.Chat getChat(long id) { return chat; }
    TLRPC.ChatFull getChatFull(long id) { return full; }
    TLRPC.UserFull getUserFull(long id) { return user; }
    boolean isUserNoForwards(TLRPC.UserFull info) { return info.blocked; }
    MessageObject selectedObject;
    class ChatMessageCell { MessageObject getMessageObject(){return selectedObject;} }
    class CharacterStyle {}
    @PREDICATES@
    @AUTO@ dispatches++; }
    @MANUAL@ dispatches++; }
    @SUMMARY@ dispatches++; }
    @LINK@ dispatches++; }
    @PROTECTION@
    @NOTICE@ }
    void checkShowBlur(boolean ignored) {}
    void resume() { @RESUME@ }
    static class Row { int date,id; long received,peer,sender; String text; }
    static class RecallMedia {
        static int errors;
        static void openFailed(Ghost host,int slot,long peer,boolean media) { errors++; }
    }
    static class RecallSettings {
        @REVISIONS@
    }
    static class PrivateRecalls {
        @CAPTIONS@
        @REGISTRY@
        interface Loaded { boolean show(List<Row> rows); default void unavailable() {} }
        static Loaded waiting;
        static void history(int slot, long peer, int id, Loaded done) { waiting=done; }
    }
    static class AndroidUtilities { static void runOnUIThread(Runnable r) { r.run(); } }
    static class Popup {
        boolean open=true;
        boolean isShowing(){return open;}
        void dismiss(){open=false;}
    }
    static class AlertDialog extends Popup {
        static final int ALERT_TYPE_MESSAGE=0;
        AlertDialog(Object context, int type) {}
        void setTitle(String text) {}
        String body;
        void setMessage(String text) { body=text; }
        void setNegativeButton(String text, Object action) {}
    }
    class Ghost implements PrivateRecalls.Listener {
        boolean destroyed;
        int generation,historyId=9;
        Popup historyDialog=new Popup();
        Ghost host=this;
        List<Object> pending=new ArrayList<>(List.of("queued"));
        List<MessageObject> messages=new ArrayList<>(List.of(new MessageObject(true), new MessageObject(false)));
        int getCurrentAccount(){return currentAccount;}
        long getDialogId(){return dialog_id;}
        void prime(){}
        TLRPC.Chat currentChat=chat;
        Map<Integer,MessageObject>[] messagesDict=new Map[]{new HashMap<Integer,MessageObject>()};
        Map<String,ArrayList<MessageObject>> messagesByDays=new HashMap<>();
        Map<Integer,ArrayList<MessageObject>> messagesByDaysSorted=new HashMap<>();
        int pages, updates;
        void mgNotifyAdapter() {updates++;}
        void processDeletedMessages(ArrayList<Integer> ids, long channelId, boolean sent) {pages++;}
        @REMOVE@
        int historyTicket;
        boolean canShowHistory(MessageObject item){return true;}
        Object getParentActivity(){return this;}
        Object getVisibleDialog(){return null;}
        AlertDialog showDialog(AlertDialog d, java.util.function.Consumer<Object> listener) {shown++;return d;}
        @HISTORY@
        @RESET@
    }
    class Preview implements PrivateRecalls.Listener {
        int slot=currentAccount, id=9;
        long peer=dialog_id;
        boolean cancelled;
        Preview state=this;
        Popup dialog=new Popup();
        Object image=new Object(), text="synthetic";
        void fail(){close();}
        @PREVIEW@
    }
    int shown,chatMode,MODE_SCHEDULED=1;
    long mergeDialogId=-82;
    TLRPC.Chat currentChat=chat;
    Ghost mgGhost;
    void deleted(int account, Object... args) { @DELETED@ }
    void replaced(int account, long did, ArrayList<MessageObject> messageObjects) { @REPLACED@ }
    void cleared(int account, long did) { @CLEARED@ } }
    void run(String mode) {
        if (mode.equals("auto") || mode.equals("manual")) {
            for (boolean local : new boolean[]{true,false}) {
                selectedObject=new MessageObject(local);
                if (mode.equals("auto")) {
                    checkTranslation(selectedObject,true,false);
                    checkTranslation(selectedObject,true,true);
                    assert dispatches==(local ? 0 : 2) : "进入自动翻译或摘要分支 "+dispatches;
                    assert isTranslatable(selectedObject)!=local && isSummarizable(selectedObject)!=local;
                } else {
                    processSelectedOption(1);
                    didPressSummarize(new ChatMessageCell(), false);
                    didPressUrl(new ChatMessageCell(),new CharacterStyle(),false);
                    assert dispatches==(local ? 0 : 3) : "进入手动操作分支 "+dispatches;
                }
            }
            return;
        }
        if (mode.equals("resume")) dialog_id=81;
        Ghost g=new Ghost();
        if (mode.startsWith("history")) {
            mgGhost=g;
            g.historyDialog=null;
            g.historyId=0;
            MessageObject current=new MessageObject(false), other=new MessageObject(true);
            var ids=new ArrayList<>(List.of(current.id));
            var edits=new ArrayList<>(List.of(current));
            if (mode.equals("historyCaption")) {
                other.from_id=new Object();
                g.showHistory(other);
                Row saved=new Row(), wrong=new Row();
                saved.peer=wrong.peer=dialog_id;
                saved.id=wrong.id=other.id;
                saved.sender=81; wrong.sender=82;
                saved.text="旧说明"; wrong.text="不应显示";
                assert PrivateRecalls.waiting.show(List.of(saved,wrong));
                String body=((AlertDialog)g.historyDialog).body;
                assert body.contains(saved.text) && !body.contains(wrong.text);
                return;
            }
            g.showHistory(current);
            if (mode.equals("historyUnavailable")) {
                PrivateRecalls.waiting.unavailable();
                assert shown==0 && RecallMedia.errors==1 && g.historyId==0;
                return;
            }
            if (mode.equals("historyPending") || mode.equals("historyProtection")) {
                if (mode.equals("historyPending")) replaced(currentAccount,dialog_id,edits);
                else {
                    chat.noforwards=true;
                    didReceivedNotification(1,currentAccount,0);
                    chat.noforwards=false;
                }
                assert !PrivateRecalls.waiting.show(List.of()) && shown==0 : "失效后迟到的读取重新打开弹窗";
                return;
            }
            assert PrivateRecalls.waiting.show(List.of()) && shown==1;
            Popup open=g.historyDialog;
            deleted(currentAccount+1,ids,81L,false);
            deleted(currentAccount,ids,81L,true);
            deleted(currentAccount,ids,82L,false);
            deleted(currentAccount,ids,0L,false);
            deleted(currentAccount,new ArrayList<>(List.of(other.id)),81L,false);
            replaced(currentAccount+1,dialog_id,edits);
            replaced(currentAccount,mergeDialogId,edits);
            replaced(currentAccount,dialog_id,new ArrayList<>(List.of(other)));
            current.scheduled=true;
            replaced(currentAccount,dialog_id,edits);
            current.scheduled=false;
            cleared(currentAccount+1,dialog_id);
            cleared(currentAccount,mergeDialogId);
            assert open.open : "误关其他账号、会话、定时任务或其他消息";
            if (mode.equals("historyDelete")) deleted(currentAccount,ids,81L,false);
            if (mode.equals("historyReplace")) replaced(currentAccount,dialog_id,edits);
            if (mode.equals("historyClear")) cleared(currentAccount,dialog_id);
            assert !open.open : "原消息失效后编辑记录仍显示 "+mode;
            assert g.messages.size()==2 && g.pages==0 : "不应删除副本或触发宿主分页";
            return;
        }
        if (mode.equals("last")) {
            MessageObject local=g.messages.get(0), real=g.messages.remove(1);
            real.id=local.id;
            g.messagesDict[0].put(real.id,real);
            MessageObject header=new MessageObject(false);
            header.isDateObject=true; header.id=0;
            g.messages.add(header);
            ArrayList<MessageObject> day=new ArrayList<>(List.of(local));
            g.messagesByDays.put("day",day); g.messagesByDaysSorted.put(1,day);
            g.reset(currentAccount,dialog_id,null);
            assert g.pages==0 && g.updates==1 : "清除本机行触发原生删除流程";
            assert g.messages.isEmpty() && g.messagesByDays.isEmpty() && g.messagesByDaysSorted.isEmpty();
            assert g.messagesDict[0].get(real.id)==real;
            return;
        }
        Preview p=new Preview(), otherAccount=new Preview(), otherDialog=new Preview();
        otherAccount.slot++; otherDialog.peer++;
        for (var listener : List.of(g,p,otherAccount,otherDialog)) PrivateRecalls.observe(listener);
        Popup imageDialog=p.dialog;
        TLRPC.ChatFull changed=new TLRPC.ChatFull();
        changed.id=82; changed.ttl_period=60;
        didReceivedNotification(2,currentAccount,changed);
        assert g.generation==0 && imageDialog.open;
        if (mode.equals("channel")) {
            chat.noforwards=true;
            didReceivedNotification(1,currentAccount+1,0);
            assert g.generation==0 && imageDialog.open;
            didReceivedNotification(1,currentAccount,0);
        } else if (mode.equals("ttl")) {
            changed.id=81;
            didReceivedNotification(2,currentAccount,changed);
        } else {
            dialogs_dict.put(dialog_id,changed);
            resume();
        }
        assert g.generation==1 && g.pending.isEmpty() && g.messages.size()==1 : "仍有本机行或排队的副本";
        assert !g.messages.get(0).mgDeletedGhost && !g.historyDialog.open;
        assert !imageDialog.open && p.cancelled && p.text==null && p.image==null;
        assert otherAccount.dialog.open && otherDialog.dialog.open;
    }
    public static void main(String[] args) { new Guard().run(args[0]); }
}
"""


if __name__ == "__main__":
    unittest.main()
