# SPDX-License-Identifier: GPL-2.0-or-later
"""B8.5 已有入口。执行叠加后 ChatActivity 的原方法，消息、界面和取回请求均为离线替身。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def section(source, start, end):
    pos = source.index(start) + len(start)
    return source[pos:source.index(end, pos)]


class NavigationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source, = patched_sources("TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java")
        source = cls.source
        first = section(source, "else if (id == mg_go_to_first_message) {", "} else if")
        calendar = section(source, "searchCalendarButton.setOnClickListener(view -> {", "searchCalendarButton.setContentDescription")
        callback = section(calendar, "public void run(int param) {", "}")
        click = section(source, "searchUserButton.setOnClickListener(view -> {", "\n            });")
        choices = section(source, "mentionContainer.getListView().setOnItemClickListener(mentionsOnItemClickListener = ",
                          " else if (object instanceof MentionsAdapter.EphemeralCommand)")
        choices = choices[choices.index("if (object instanceof TLRPC.Chat)"):]
        sender = section(source, "private void searchUserMessages(", "private void updateTranslateItemVisibility(")
        jump = section(source, "public void jumpToDate(", "private boolean approved;")
        gate = source.split(") {\n            searchUserButton = new ImageView", 1)[0].rsplit("if (", 1)[1]
        code = HARNESS.replace("@FIRST@", first).replace("@DATE@", callback).replace("@JUMP@", jump)
        code = code.replace("@SENDER@", sender).replace("@GATE@", gate)
        code = code.replace("@CLICK@", click).replace("@CHOICES@", choices)
        temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temp.cleanup)
        cls.folder = Path(temp.name)
        java = cls.folder / "Navigation.java"
        java.write_text(code, encoding="utf-8")
        subprocess.run([jdk_bin() / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-cp", cls.folder, java], check=True, timeout=30)

    def run_case(self, name):
        subprocess.run([jdk_bin() / "java", "-ea", "-cp", self.folder, "Navigation", name],
                       check=True, timeout=10)

    def test_entry_points(self):
        self.assertIn("if (!DialogObject.isEncryptedDialog(dialog_id)) {\n"
                      "                headerItem.lazilyAddSubItem(mg_go_to_first_message,", self.source)
        self.assertIn("searchCalendarButton.setContentDescription(LocaleController.getString(R.string.JumpToDate))", self.source)
        self.assertIn("searchUserButton.setOnClickListener(view -> {", self.source)
        self.assertIn("searchUserMessages(user, null);", self.source)
        self.assertIn("searchUserMessages(null, chat);", self.source)

    def test_oldest_and_local_date(self):
        self.run_case("local")

    def test_empty_history_secret_and_remote_scope(self):
        self.run_case("remote")

    def test_first_message_on_empty_chat_gives_feedback(self):
        self.run_case("empty")

    def test_incomplete_day_needs_history_before_first_loaded_message(self):
        self.run_case("partial")

    def test_local_day_boundaries_and_secret_chat(self):
        self.run_case("covered")

    def test_search_by_member_or_chat(self):
        self.run_case("sender")

    def test_click_then_select_sender(self):
        self.run_case("pick")

    def test_sender_availability(self):
        self.run_case("gate")


HARNESS = """
import java.util.*;
class Navigation {
    static class TLRPC {
        static class Message { int date; }
        static class User { long id; String first_name, last_name; }
        static class Chat { String title; boolean channel, megagroup, mono; }
    }
    static class MessageObject {
        TLRPC.Message messageOwner = new TLRPC.Message();
        int id, dialog;
        boolean isDateObject;
        MessageObject(int id, int date, int dialog) {
            this.id=id; this.dialog=dialog; messageOwner.date=date; isDateObject=id==0;
        }
        int getId() { return id; }
        int getDialogId() { return dialog; }
    }
    static class DialogObject { static boolean isEncryptedDialog(int id) { return id == 99; } }
    static class ChatObject {
        static String getPublicUsername(TLRPC.Chat chat) { return chat.title; }
        static boolean isChannel(TLRPC.Chat chat) { return chat.channel; }
        static boolean isMonoForum(TLRPC.Chat chat) { return chat.mono; }
    }
    static class RecyclerAnimationScrollHelper {
        static final int SCROLL_DIRECTION_UNSET=0, SCROLL_DIRECTION_DOWN=1, SCROLL_DIRECTION_UP=2;
    }
    static class AlertDialog {
        static final int ALERT_TYPE_SPINNER=1;
        AlertDialog(Object... args) {}
        void dismiss() {} void setOnCancelListener(Object listener) {} void showDelayed(int delay) {}
    }
    static class BulletinFactory {
        static Navigation of(Navigation chat) { return chat; }
    }
    String feedback;
    int shown;
    Navigation createErrorBulletin(String text) { feedback=text; return this; }
    void show() { shown++; }
    static class TextUtils { static boolean isEmpty(String s) { return s==null || s.isEmpty(); } }
    static class R { static class string { static int SearchFrom, SearchMembers; } }
    static class View {
        static final int VISIBLE=0, GONE=8;
        int visibility=VISIBLE;
        int getVisibility() { return visibility; }
        void setVisibility(int value) { visibility=value; }
    }
    static class AndroidUtilities { static void showKeyboard(Object field) {} }
    static class UserObject {
        static String getPublicUsername(TLRPC.User user) { return user.first_name; }
        static String getFirstName(TLRPC.User user, boolean shortName) { return user.first_name; }
    }
    static class URLSpanUserMention { URLSpanUserMention(String id, int type) {} }
    static class LocaleController { static String getString(int id) { return "From"; } }
    static class Theme { static int key_actionBarDefaultSubtitle; }
    static class ForegroundColorSpanThemable { ForegroundColorSpanThemable(Object... args) {} }
    static class Spanned { static int SPAN_EXCLUSIVE_EXCLUSIVE; }
    static class Spannable {
        int length() { return 0; }
        void setSpan(Object... args) {}
    }
    static class SpannableString extends Spannable { SpannableString(String value) {} }
    ArrayList<MessageObject> messages = new ArrayList<>();
    ArrayList<Integer> waitingForLoad = new ArrayList<>();
    boolean[] endReached = {false};
    int dialog_id=18, mergeDialogId=17, classGuid=27, chatMode=1, threadMessageId=45, replyMaxReadId=53;
    int messagesStartRow=0, messagesEndRow=1, lastLoadIndex=8, postponedScrollMessageId, postponedScrollToLastMessageQueryIndex;
    boolean fakePostponedScroll, postponedScrollIsCanceled, isTopic=true, searchingForUser;
    static final int MODE_SEARCH=4;
    float floatingTopicViewAlpha;
    Object themeDelegate, postponedScrollCancelListener, searchingReaction=new Object();
    String searchingQuery;
    AlertDialog progressDialog;
    Navigation chatLayoutManager=this, chatAdapter=this, chatScrollHelper=this, floatingDateView=this,
               floatingTopicSeparator=this, mentionContainer=this, searchItem=this;
    TLRPC.Chat searchingChatMessages, currentChat;
    TLRPC.User searchingUserMessages;
    View searchContainer=new View(), searchUserButton=new View(), searchCalendarButton=new View();
    Navigation chatActivityEnterView=this;
    int mentions;
    void replaceWithText(Object... args) { mentions++; }
    void setReversed(boolean reversed) {} void setSearchingMentions(boolean enabled) {}
    void checkUi_botMenuPosition() {} Object getSearchField() { return this; }
    void clickSender() { @CLICK@ }
    void selectSender(Object object) {
        int start=0, len=0;
        @CHOICES@
    }
    Object[] load, search;
    int target=-1, merged=-1;
    void scrollToMessageId(int id, int offset, boolean a, int index, boolean b, int c) { target=id; merged=index; }
    int findLastVisibleItemPosition() { return 0; } int findFirstVisibleItemPosition() { return 0; }
    boolean isSecretChat() { return DialogObject.isEncryptedDialog(dialog_id); }
    void setScrollDirection(int dir) {} void updatePinnedListButton(boolean b) {}
    Object getParentActivity() { return this; } Object getResourceProvider() { return null; }
    void setAlpha(float a) {} void setTag(Object tag) {} void updateFloatingTopicView() {}
    Navigation getMessagesController() { return this; } Navigation getMediaDataController() { return this; }
    Navigation getAdapter() { return this; } void searchUsernameOrHashtag(Object... args) {}
    void setSearchFieldCaption(Object s) {} void setSearchFieldHint(Object hint) {} void clearSearchText() {}
    void loadMessages(Object... args) { load=args; }
    void searchMessagesInChat(Object... args) { search=args; }
    void first() { @FIRST@ }
    void selectDay(int param) { @DATE@ }
    boolean canPickSender() { return @GATE@; }
    public void jumpToDate(@JUMP@
    private void searchUserMessages(@SENDER@
    public static void main(String[] args) { new Navigation().check(args[0]); }
    void check(String name) {
        if (name.equals("empty") || name.equals("partial") || name.equals("covered")) {
            mergeDialogId=chatMode=threadMessageId=replyMaxReadId=0;
            isTopic=false;
        }
        first();
        assert target==-1 && load==null;
        if (name.equals("empty")) {
            assert shown==1 && feedback!=null && feedback.contains("消息") : "空聊天点击首条消息没有提示";
            return;
        }
        if (name.equals("partial") || name.equals("covered")) {
            int midnight=1600041600;
            messages.add(new MessageObject(32,midnight+18*3600,18));
            messages.add(new MessageObject(31,midnight+12*3600,18));
            messages.add(new MessageObject(0,midnight,18));
            if (name.equals("partial")) {
                selectDay(midnight);
                assert target==-1 && load!=null : "零点日期行被当作当天历史已加载完整";
                assert Arrays.equals(load,new Object[]{18,0,false,30,0,midnight,true,0,27,4,0,0,0,0,8,false});
                return;
            }
            selectDay(midnight+12*3600);
            assert target==31 && load==null;
            target=-1;
            endReached[0]=true;
            selectDay(midnight);
            assert target==31 && load==null;
            endReached[0]=false;
            target=-1;
            messages.add(new MessageObject(30,midnight-60,18));
            messages.add(new MessageObject(0,midnight-86400,18));
            selectDay(midnight);
            assert target==31 && load==null : "已跨日覆盖的历史不应再次取回";
            messages.subList(3,5).clear();
            messages.add(2,new MessageObject(29,midnight,18));
            selectDay(midnight);
            assert target==29 && load==null : "真实零点消息必须参与定位";
            messages.remove(2);
            dialog_id=99;
            for (MessageObject message : messages) message.dialog=99;
            selectDay(midnight);
            assert target==31 && load==null : "密聊应保持本地定位";
            return;
        }
        int base=1600000000;
        messages.add(new MessageObject(11,base+300,18));
        messages.add(new MessageObject(10,base+100,18));
        messages.add(new MessageObject(9,base,17));
        messages.add(new MessageObject(0,base,17));
        switch (name) {
            case "local":
                endReached[0]=true;
                first(); assert target==9 && merged==1;
                selectDay(base+80); assert target==10 && merged==0 && load==null;
                selectDay(base+300); assert target==11;
                break;
            case "remote":
                dialog_id=99; selectDay(base-100); assert load==null && target==-1;
                dialog_id=18; first();
                assert Arrays.equals(load,new Object[]{18,17,false,30,0,1375350800,true,0,27,4,0,1,45,53,8,true});
                selectDay(base-100);
                assert load[5].equals(base-100) && load[12].equals(45) && lastLoadIndex==10;
                break;
            case "sender":
                TLRPC.User u=new TLRPC.User(); u.last_name="Alice";
                TLRPC.Chat c=new TLRPC.Chat(); c.title="Example";
                searchUserMessages(null,null); assert search==null;
                searchUserMessages(u,null);
                assert Arrays.equals(search,new Object[]{"",18,17,27,0,45,u,null,searchingReaction});
                searchUserMessages(null,c);
                assert Arrays.equals(search,new Object[]{"",18,17,27,0,45,null,c,searchingReaction});
                break;
            case "pick": {
                currentChat=new TLRPC.Chat(); assert canPickSender();
                TLRPC.User user=new TLRPC.User(); user.first_name="Alice";
                TLRPC.Chat chat=new TLRPC.Chat(); chat.title="Example";
                selectSender(user); assert search==null && mentions==1;
                clickSender();
                assert searchingForUser && search==null : "成员按钮未进入选人状态";
                selectSender(user);
                assert !searchingForUser && mentions==1;
                assert Arrays.equals(search,new Object[]{"",18,17,27,0,45,user,null,searchingReaction});
                search=null;
                clickSender();
                assert searchingForUser && searchingUserMessages==null && searchingChatMessages==null;
                searchContainer.setVisibility(View.GONE);
                selectSender(chat); assert search==null && mentions==2;
                searchContainer.setVisibility(View.VISIBLE);
                selectSender(chat);
                assert !searchingForUser && mentions==2;
                assert Arrays.equals(search,new Object[]{"",18,17,27,0,45,null,chat,searchingReaction});
                break;
            }
            case "gate":
                assert !canPickSender();
                currentChat=new TLRPC.Chat(); assert canPickSender();
                currentChat.channel=true; assert !canPickSender();
                currentChat.megagroup=true; assert canPickSender();
                currentChat.mono=true; assert !canPickSender();
                currentChat.mono=false; chatMode=MODE_SEARCH; assert !canPickSender();
                break;
            default: throw new AssertionError(name);
        }
    }
}
class org { static class fluxgram { static class ui { static class UiText {
    static String pick(String zh,String en) { assert !en.isBlank(); return zh; }
}}}}
"""
