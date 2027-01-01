# SPDX-License-Identifier: GPL-2.0-or-later
"""已送达的旧通知不能借当前账号关聊或打开另一账号的同名目标。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources
from test_entry_account_guard import JAVA as ENTRY


def notice_source(launch, config, notifications):
    def section(text, start, end, offset=0):
        begin = text.index(start, offset)
        return text[begin:text.index(end, begin)]

    # 与入口测试共享合成账号。切号前的有效性及隐藏状态判断取自宿主。
    setup = ENTRY[:ENTRY.index("    record Intent(")].replace("class EntryProbe", "class LaunchActivity")
    setup += section(ENTRY, "    int currentAccount = 2;", "    int route(")
    switch = launch.index("public void switchToAccount(int account, boolean removeAll, GenericProvider")
    guard = section(launch, "{", "switchingAccount = true;", switch)[1:]
    setup = (setup.replace("@GUARD@", guard)
             .replace("@LIMIT@", section(config, "public static volatile int MAX_ACCOUNT_COUNT =", ";") + ";")
             .replace("@VALID@", section(config, "public static boolean isValidAccount(", "\n    }") + "}"))

    # 对话通知含随机后缀和真实账号参数。跳过无关的登录授权和动态消息分支。
    end = notifications.index('FileLog.d("show extra notifications chatId ')
    start = notifications.rindex("Intent intent = new Intent(", 0, end)
    make = section(notifications, "Intent intent = new Intent(", "if (lastMessageObject", start)
    make += section(notifications, "if (DialogObject.isEncryptedDialog(dialogId))", "PendingIntent contentIntent", start)

    route = section(launch, "int flags = intent.getFlags();", "final boolean isVoipIntent =", launch.index("boolean taskIntent ="))
    parse = section(launch, 'if (intent.getAction().startsWith("com.tmessages.openchat"))', "if (oauth_url != null)")
    parse += "if (oauth_url != null || widgetId != 0) throw new AssertionError(); else {\n"
    parse += section(launch, "if (push_msg_id == 0)", " else if (intent.getAction().startsWith(OpenAttachedMenuBotReceiver.ACTION)",
                     launch.index('if (intent.getAction().startsWith("com.tmessages.openchat"))'))
    # 保留三种对话的关聊、可打开判断和创建页面，排除通话和异步加载话题。
    user = launch.index("if (push_user_id != 0) {", launch.index("openStories(push_story_dids, true);"))
    present = section(launch, "if (push_user_id != 0) {", "if (audioCallUser || videoCallUser)", user)
    present += "{\n" + section(launch, "Bundle args = new Bundle();", "if (push_topic_id > 0)", user)
    present += "assert push_topic_id == 0;\n"
    present += section(launch, "if (getActionBarLayout().presentFragment(new INavigationLayout.NavigationParams(fragment)",
                       " else if (showDialogsList)", launch.index("if (push_topic_id > 0)", user))
    finish = section(launch, "incomingIntent.setAction(null);", "\n    }", user)
    return ("import java.util.*;\n" + setup + HARNESS.replace("@MAKE@", make).replace("@ROUTE@", route)
            .replace("@PARSE@", parse).replace("@PRESENT@", present).replace("@FINISH@", finish))


class NotificationAccountTest(unittest.TestCase):
    def test_notification_open(self):
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        source = notice_source(*patched_sources(prefix + "ui/LaunchActivity.java", prefix + "messenger/UserConfig.java",
                                                prefix + "messenger/NotificationsController.java"))
        with tempfile.TemporaryDirectory(prefix="illgram-notice-") as tmp:
            java = Path(tmp, "LaunchActivity.java")
            java.write_text(source, encoding="utf-8")
            jdk = jdk_bin()
            subprocess.run([jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none", "-cp", tmp, java],
                           cwd=tmp, check=True, timeout=30)
            subprocess.run([jdk / "java", "-ea", "-cp", tmp, "LaunchActivity"], cwd=tmp, check=True, timeout=15)


HARNESS = r"""
    static class Intent {
        static final int FLAG_ACTIVITY_CLEAR_TOP=1, CATEGORY_LAUNCHER=2;
        String action;
        int flags;
        Map<String,Number> extras = new HashMap<>();
        Intent(Object context, Class<?> type) { assert type == LaunchActivity.class; }
        void setAction(String value) { action=value; }
        String getAction() { return action; }
        void setFlags(int value) { flags=value; }
        int getFlags() { return flags; }
        void addCategory(int value) {}
        void putExtra(String key,Number value) { extras.put(key,value); }
        int getIntExtra(String key,int fallback) { return extras.getOrDefault(key,fallback).intValue(); }
        long getLongExtra(String key,long fallback) { return extras.getOrDefault(key,fallback).longValue(); }
        String getStringExtra(String key) { return null; }
        long[] getLongArrayExtra(String key) { return null; }
    }
    static class ApplicationLoader {static Object applicationContext;}
    static class FileLog {static void d(String text) {}}
    static class DialogObject {
        static boolean isEncryptedDialog(long id) {return id==900;}
        static int getEncryptedChatId(long id) {return (int)id;}
        static boolean isUserDialog(long id) {return id>0;}
    }
    static Intent notification(int currentAccount,long dialogId) {
        long topicId=0;
        @MAKE@
        return intent;
    }
    static List<String> events=new ArrayList<>();
    record NotificationCenter(int account) {
        static final int closeChats=1;
        static NotificationCenter getInstance(int account) {return new NotificationCenter(account);}
        void postNotificationName(int id) {assert id==closeChats; events.add("关聊"+account);}
    }
    static class Bundle extends HashMap<String,Number> {
        void putLong(String key,long value) {put(key,value);}
        void putInt(String key,int value) {put(key,value);}
    }
    record MessagesController(int account) {
        static MessagesController getInstance(int account) {return new MessagesController(account);}
        boolean checkCanOpenChat(Bundle args,Object page) {
            events.add("核查"+account);
            return true;
        }
    }
    record ChatActivity(Bundle args) {
        ChatActivity {events.add("建页"+UserConfig.selectedAccount+args);}
    }
    interface INavigationLayout {
        record NavigationParams(ChatActivity page) {
            NavigationParams setNoAnimation(boolean value) {return this;}
        }
    }
    List<Object> mainFragmentsStack=List.of(new Object());
    LaunchActivity getActionBarLayout() {return this;}
    boolean presentFragment(INavigationLayout.NavigationParams params) {events.add("打开");return true;}
    static void dismissAllWeb() {}
    static class Toast {
        static final int LENGTH_SHORT=0;
        static Toast makeText(Object ctx,String message,int len) {assert !message.isBlank();return new Toast();}
        void show() {events.add("提示");}
    }
    static class org {static class fluxgram {static class ui {static class UiText {
        static String pick(String zh,String en) {assert !en.isBlank();return zh;}
    }}}}
    boolean handle(Intent intent) {
        Intent incomingIntent=intent;
        boolean taskIntent=false;
        @ROUTE@
        boolean pushOpened=false,showDialogsList=false;
        long push_user_id=0,push_chat_id=0,push_topic_id=0;
        long[] push_story_dids=null;
        int push_story_id=-1,push_enc_id=0,push_msg_id=0;
        @PARSE@
        if(UserConfig.getInstance(currentAccount).isClientActivated()) {
            @PRESENT@
        }
        @FINISH@
    }
    public static void main(String[] args) {
        UserConfig.MAX_ACCOUNT_COUNT = 200;
        int failures=0;
        for(long dialog:new long[]{71,-72,900}) {
            for(Integer requested:new Integer[]{4,3,-1,UserConfig.MAX_ACCOUNT_COUNT,5,1,2,null}) {
                events.clear();
                UserConfig.selectedAccount=2;
                Intent intent=notification(requested==null?2:requested,dialog);
                if(requested==null)intent.extras.remove("currentAccount");
                boolean reject=requested!=null && (requested==4 || requested==3 || requested<0 || requested>=UserConfig.MAX_ACCOUNT_COUNT);
                int expected=reject||requested==null?2:requested;
                boolean opened=new LaunchActivity().handle(intent);
                String target=dialog==900?"enc_id=900":dialog<0?"chat_id=72":"user_id=71";
                List<String> want=new ArrayList<>();
                if(reject) {
                    want.add("提示");
                }else{
                    want.add("关聊"+expected);
                    if(dialog!=900)want.add("核查"+expected);
                    want.add("建页"+expected+"{"+target+"}");
                    want.add("打开");
                }
                String label=target+" 请求="+requested;
                if(opened==reject || UserConfig.selectedAccount!=expected || !events.equals(want) || intent.getAction()!=null){
                    System.err.println("失败 "+label+" 实际="+events+" 期望="+want);
                    failures++;
                }else System.out.println("通过 "+label);
            }
        }
        assert failures==0 : failures+" 组通知路由错误";
    }
}
"""
