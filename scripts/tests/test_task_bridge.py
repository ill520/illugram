# SPDX-License-Identifier: GPL-2.0-or-later
"""编译待办的真实分支和宿主取页函数。聊天、磁盘、通知及主线程回调均为合成数据。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import SCRIPTS, jdk_bin, patched_sources


class TaskBridgeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        ui = "TMessagesProj/src/main/java/org/telegram/ui/"
        launch, pager, layout, chat = patched_sources(
            ui + "LaunchActivity.java", ui + "ViewPagerActivity.java",
            ui + "ActionBar/ActionBarLayout.java", ui + "ChatActivity.java")
        cls.launch, cls.pager, cls.layout, cls.chat = launch, pager, layout, chat
        path = SCRIPTS.parent / "hosts/mercurygram/src/org/telegram/ui/IllgramTasks.java"
        src = path.read_text(encoding="utf-8")
        logic = (src[src.index("  static long owner("):src.index("  private static void failed(")]
                 + src[src.index("  private static String peer("):src.index("  private static void toast(")])
        start = src.index("ArrayList<TLRPC.Message> records")
        task_list = src[start:src.index("\n    });\n  }", start)]
        start = launch.index("public static BaseFragment getLastFragmentIncludeMainTabs()")
        visible = launch[start:launch.index("public static BaseFragment getLastFragment()", start)]
        folder = tempfile.TemporaryDirectory()
        cls.addClassCleanup(folder.cleanup)
        cls.root = Path(folder.name)
        java = cls.root / "Probe.java"
        view = (SCRIPTS.parent / "android/src/org/fluxgram/ui/TaskListView.java").read_text(encoding="utf-8")
        start = view.index("public static final class Row")
        row = view[start:view.index("private enum Group", start)].replace("TaskStore.Item", "Item")
        java.write_text(PROBE.replace("@VISIBLE@", visible).replace("@LOGIC@", logic)
                        .replace("@ROW@", row).replace("@LIST@", task_list), encoding="utf-8")
        subprocess.run([jdk_bin() / "javac", "-proc:none", "-encoding", "UTF-8", java],
                       check=True, timeout=25)

    def test_real_host_connections(self):
        self.assertIn("fragment.setParentLayout(getParentLayout());", self.pager)
        top = self.layout.split("public BaseFragment getLastFragment() {", 1)[1].split("\n    }", 1)[0]
        self.assertIn("return fragmentsStack.get(fragmentsStack.size() - 1);", top)
        self.assertIn("IllgramTasks.openReminder(this, item);", self.launch)
        self.assertIn("IllgramTasks.add(this, selectedObject);", self.chat)
        self.assertIn('startLoadFromMessageId = arguments.getInt("message_id", 0);', self.chat)

    def probe(self, case):
        subprocess.run([jdk_bin() / "java", "-ea", "-cp", self.root, "Probe", case],
                       check=True, timeout=12)

    def test_add_rechecks_selected_message_and_retries(self):
        self.probe("add")

    def test_notification_on_main_tab_and_legacy_task(self):
        self.probe("tabs")

    def test_unavailable_and_private_messages(self):
        self.probe("privacy")

    def test_account_lock_and_navigation_change_during_lookup(self):
        self.probe("navigation")

    def test_cold_private_task(self):
        for case in ("localProfile", "missingProfile", "wrongProfile", "queueStopped", "protectedProfile",
                     "newRestriction", "lockDuringProfile", "expiredDuringProfile"):
            with self.subTest(case=case):
                self.probe(case)

    def test_restore_when_reminder_cannot_be_delivered(self):
        for case in ("switch", "lock", "leave", "background", "pausedHost", "missingPage", "locked",
                     "alreadyPaused", "coldDialog", "coldUserFull"):
            with self.subTest(case=case):
                self.probe(case)

    def test_wrong_account_and_pending_callbacks(self):
        for case in ("otherAccount", "superseded", "paused"):
            with self.subTest(case=case):
                self.probe(case)

    def test_reminder_changes_while_reading_message(self):
        for case in ("complete", "reschedule", "delete"):
            with self.subTest(case=case):
                self.probe(case)


PROBE = """
import java.util.*;
import java.util.function.Consumer;

class Probe {
  static final LaunchActivity activity = new LaunchActivity();
  static final MainTabsActivity tabs = new MainTabsActivity();
  static BaseFragment top = tabs;
  static Bundle opened;
  static Runnable pending, retry;
  static String notice;
  static boolean fail, hidden, blocked, noForwards, restricted, expired, canOpen = true;
  static boolean coldDialog, coldUserFull;
  static boolean storageQueue, queueStopped;
  static int profileReads;
  static TLRPC.UserFull localProfile, liveProfile = new TLRPC.UserFull(7);
  static Runnable duringProfile;
  static Row resolved;
  static int alerts, writes, reads;
  static Item saved;
  static Item restored;
  static final Item exact = new Item(101, 7, 11, 1, 10, false);
  static Item currentTask = exact;
  static Runnable duringRead;
  static TLRPC.Message raw = new TLRPC.Message();
  static class Activity {
    boolean isFinishing(){return false;}
    boolean isDestroyed(){return false;}
    Context getApplicationContext(){return new Context();}
  }
  static class Context {}
  static class LaunchActivity extends Activity {
    static LaunchActivity instance = activity;
    static BaseFragment getLastFragment(){return top;}
    @VISIBLE@
  }
  static class Layout { BaseFragment getLastFragment(){return top;} }
  static class BaseFragment {
    boolean paused;
    boolean isPaused(){return paused;}
    int getCurrentAccount(){return 0;}
    Activity getParentActivity(){return activity;}
    Layout getParentLayout(){return new Layout();}
    void presentFragment(ChatActivity page){opened = page.target;}
  }
  static class MainTabsActivity extends BaseFragment {
    BaseFragment visible = new BaseFragment();
    BaseFragment getCurrentVisibleFragment(){return visible;}
  }
  static class Bundle extends HashMap<String, Number> {
    void putLong(String k, long v){put(k,v);}
    void putInt(String k, int v){put(k,v);}
  }
  static class ChatActivity extends BaseFragment {
    Bundle target;
    ChatActivity(Bundle args){target = args;}
    long getDialogId(){return 7;}
  }
  static class UserConfig {
    static int selectedAccount;
    static long uid = 101;
    static UserConfig getInstance(int s){return new UserConfig();}
    long getClientUserId(){return uid;}
  }
  static class SharedConfig { static boolean appLocked, isWaitingForPasscodeEnter; }
  static class ApplicationLoader { static boolean mainInterfacePaused; }
  static class ConnectionsManager {
    static boolean test;
    static ConnectionsManager getInstance(int s){return new ConnectionsManager();}
    boolean isTestBackend(){return test;}
  }
  static class FluxHost {
    static boolean account(int slot){return slot == 0;}
    static boolean dialog(int slot, long dialog){return !blocked;}
    static boolean preview(MessageObject msg){return !msg.deleted;}
  }
  static class FluxPolicy {
    static boolean visible(Object user, Object chat){return true;}
    static boolean restricted(long dialog, Object d, TLRPC.UserFull user, Object chat){
      return restricted || user != null && user.ttl_period != 0;
    }
    static boolean preview(long dialog, MessageObject msg){return !msg.raw.protectedText;}
  }
  static class DialogObject {
    static long makeEncryptedDialogId(long id) { throw new AssertionError("待办提醒不应进入密聊快捷方式"); }
    static boolean isEncryptedDialog(long id){return false;}
    static boolean isChatDialog(long id){return id < 0;}
    static boolean isUserDialog(long id){return id > 0;}
    static String getDialogTitle(Object peer){return "合成来源";}
  }
  static class TLRPC {
    static class Dialog {}
    static class TL_dialog extends Dialog {}
    static class User {}
    static class UserFull {
      long id;
      int ttl_period;
      UserFull(long id){this.id=id;}
    }
    static class Chat {}
    static class Message {
      int id = 11, date = 1700000000;
      long dialog = 7;
      boolean protectedText;
      String message = "合成消息";
    }
  }
  static class MessageObject {
    int currentAccount;
    boolean scheduled, deleted;
    TLRPC.Message raw;
    MessageObject(int slot, TLRPC.Message source, boolean a, boolean b){currentAccount=slot; raw=source;}
    long getSenderId(){return 7;}
    long getDialogId(){return raw.dialog;}
    int getId(){return raw.id;}
  }
  static class MessagesController {
    static MessagesController getInstance(int slot){return new MessagesController();}
    TLRPC.Dialog getDialog(long id){return coldDialog ? null : new TLRPC.TL_dialog();}
    TLRPC.User getUser(long id){return new TLRPC.User();}
    TLRPC.Chat getChat(long id){return new TLRPC.Chat();}
    TLRPC.UserFull getUserFull(long id){return coldUserFull ? null : liveProfile;}
    Object getChatFull(long id){return new Object();}
    boolean isClearingDialog(long id){return false;}
    boolean isPeerNoForwards(long id){return noForwards;}
    boolean checkCanOpenChat(Bundle args, BaseFragment parent){return canOpen;}
  }
  static class MessagesStorage {
    static MessagesStorage getInstance(int slot){return new MessagesStorage();}
    MessagesStorage getStorageQueue(){return this;}
    boolean postRunnable(Runnable action){
      if (queueStopped) return false;
      storageQueue = true;
      try { action.run(); } finally { storageQueue = false; }
      return true;
    }
    ArrayList<TLRPC.UserFull> loadUserInfos(HashSet<Long> ids){
      assert storageQueue && ids.equals(Set.of(7L));
      profileReads++;
      if (duringProfile != null) duringProfile.run();
      ArrayList<TLRPC.UserFull> result = new ArrayList<>();
      if (localProfile != null) result.add(localProfile);
      return result;
    }
    TLRPC.Message getMessage(long dialog, int id){
      assert !storageQueue : "宿主 getMessage 会阻塞等待存储队列，不能在队列内部调用";
      assert dialog == 7 && id == 11;
      reads++;
      if (duringRead != null) duringRead.run();
      return raw;
    }
  }
  record Item(long owner, long dialog, int message, long created, long due, boolean done) {}
  @ROW@
  static class TaskStore {
    TaskStore(Context c){}
    boolean currentReminder(Item i){return !expired && (i != exact || i.equals(currentTask));}
    boolean add(Item i){writes++; if (fail) return false; saved = i; return true;}
  }
  static class IllgramTaskReceiver {
    static void restoreForAccount(Context c, Item i){assert restored == null; restored = i;}
    static void cancel(Context c, Item i){assert i == saved;}
    static void refresh(Context c){alerts++;}
  }
  static class NativeMenu { static boolean hidePreviews(Activity a){return hidden;} }
  static class UiText { static String pick(String zh, String en){return zh;} }
  static class IO { static void execute(Runnable command){command.run();} }
  static class AndroidUtilities {
    static void runOnUIThread(Runnable r){assert pending == null; pending = r;}
  }
  static void flush(){while(pending != null){Runnable action = pending; pending = null; action.run();}}
  static Row displayed(Item item){
    resolved = null;
    resolve(0, item, result -> resolved = result);
    flush();
    return resolved;
  }
  static class ListView {
    List<Row> rows;
    void submit(List<Row> result){rows=result;}
  }
  static boolean checkActive(int request){return request == 1;}
  static List<Row> reloadTasks() {
    int slot=0, request=1;
    long uid=101;
    ListView list = new ListView();
    List<Item> tasks = List.of(exact, exact, new Item(202,8,11,1,10,false),
                               new Item(101,9,0,1,10,false));
    @LIST@
    flush();
    assert list.rows.size() == 3 && list.rows.get(2).available;
    return list.rows;
  }
  static void toast(BaseFragment page, String text){notice=text;}
  static void unavailable(BaseFragment page){notice="无法访问";}
  static void failed(BaseFragment page, Runnable action){retry=action;}
  @LOGIC@

  public static void main(String[] args) {
    LaunchActivity.instance = activity;
    switch (args[0]) {
      case "add":
        ChatActivity page = new ChatActivity(null);
        top = page;
        MessageObject msg = new MessageObject(0, raw, false, false);
        assert canAdd(page, msg);
        msg.scheduled = true;
        assert !canAdd(page, msg);
        msg.scheduled = false;
        msg.deleted = true;
        add(page, msg);
        assert writes == 0;
        msg.deleted = false;
        noForwards = true;
        assert !canAdd(page, msg);
        noForwards = false;
        fail=true; add(page,msg); flush();
        assert saved == null && retry != null && alerts == 0;
        fail=false; retry.run(); flush();
        assert writes == 2 && alerts == 1;
        assert saved.owner == 101 && saved.dialog == 7 && saved.message == 11;
        assert !saved.done && saved.due == 0;
        break;
      case "tabs":
        Row legacy = displayed(new Item(101,-8,0,0,1,false));
        assert legacy.available && legacy.sentAtMillis == 0 && legacy.title.equals("旧版标记，没有记录具体消息");
        openReminder(activity, exact); flush();
        assert opened != null : "从聊天标签点通知必须能到达原消息";
        assert opened.get("message_id").equals(11) && opened.get("user_id").equals(7L);
        opened = null;
        openReminder(activity, new Item(101,-8,0,0,1,false)); flush();
        assert opened != null && opened.get("chat_id").equals(8L);
        assert !opened.containsKey("message_id") && reads == 1;
        opened = null;
        expired = true;
        openReminder(activity, exact); flush();
        assert opened == null && reads == 1 && notice != null;
        break;
      case "privacy":
        top = new BaseFragment();
        assert displayed(exact).sentAtMillis == 1700000000000L;
        hidden=true;
        assert displayed(exact).title.equals("已隐藏消息预览");
        hidden=false;
        raw.id=12;
        assert !displayed(exact).available;
        raw.id=11; raw.dialog=8;
        assert !displayed(exact).available;
        raw.dialog=7; raw.protectedText=true;
        assert !displayed(exact).available;
        raw.protectedText=false; restricted=true;
        assert !displayed(exact).available;
        restricted=false; blocked=true;
        assert !displayed(exact).available;
        blocked=false; canOpen=false;
        openReminder(activity,exact); flush();
        assert opened == null;
        raw=null; canOpen=true;
        openReminder(activity,exact); flush();
        assert opened == null && "无法访问".equals(notice);
        break;
      case "otherAccount":
        Item other = new Item(202,7,11,1,10,false);
        openReminder(activity,other);
        assert opened == null && reads == 0 && notice != null && restored == other;
        assert UserConfig.selectedAccount == 0 && UserConfig.uid == 101;
        break;
      case "superseded":
        openReminder(activity,exact);
        openReminder(activity,new Item(202,7,11,1,10,false));
        assert restored != null && restored.owner == 202;
        restored = null;
        flush();
        assert opened == null : "旧定位不能抢在新提醒后跳转";
        assert restored == exact : "被后一次点击替代的有效提醒必须补回";
        break;
      case "complete":
      case "reschedule":
      case "delete":
        duringRead = () -> currentTask = args[0].equals("delete") ? null :
            new Item(101,7,11,1,args[0].equals("reschedule") ? 20 : 10,args[0].equals("complete"));
        openReminder(activity,exact);
        flush();
        assert reads == 1 && opened == null && restored == null : "读取期间变更的待办不能跳转或补回";
        assert "这条待办已失效".equals(notice);
        break;
      case "paused":
        openReminder(activity,exact);
        tabs.visible.paused = true;
        flush();
        assert opened == null : "暂停后不能跳转";
        break;
      case "switch":
      case "lock":
      case "leave":
      case "background":
      case "pausedHost":
        duringRead = () -> {
          switch (args[0]) {
            case "switch": UserConfig.uid = 202; break;
            case "lock": SharedConfig.appLocked = true; break;
            case "leave": top = new BaseFragment(); break;
            case "pausedHost": ApplicationLoader.mainInterfacePaused = true; break;
            default: tabs.visible.paused = true;
          }
        };
        openReminder(activity,exact); flush();
        assert reads == 1 && opened == null && notice == null;
        assert restored == exact : "读取期间页面失效后应补回提醒 " + args[0];
        break;
      case "missingPage":
      case "locked":
      case "alreadyPaused":
        if (args[0].equals("missingPage")) top = null;
        if (args[0].equals("locked")) SharedConfig.appLocked = true;
        if (args[0].equals("alreadyPaused")) tabs.visible.paused = true;
        openReminder(activity,exact); flush();
        assert reads == 0 && opened == null;
        assert restored == exact && notice == null : "尚不能展示时应静默补回 " + args[0];
        break;
      case "localProfile":
        coldUserFull = true;
        localProfile = new TLRPC.UserFull(7);
        openReminder(activity,exact); flush();
        assert opened != null && opened.get("message_id").equals(11)
            && opened.get("user_id").equals(7L) : "重启后本地有资料，应直接定位原私聊消息";
        assert restored == null && profileReads == 1;
        assert displayed(exact).title.equals("合成消息");
        assert reloadTasks().get(0).available && profileReads == 3 : "列表中的同一私聊应批量查询一次";
        break;
      case "missingProfile":
      case "wrongProfile":
      case "queueStopped":
        coldUserFull = true;
        queueStopped = args[0].equals("queueStopped");
        if (args[0].equals("wrongProfile")) localProfile = new TLRPC.UserFull(8);
        resolved = reloadTasks().get(0);
        assert !resolved.available && resolved.title.contains("资料") && !resolved.title.contains("删除")
            && resolved.sender.isEmpty() && resolved.sentAtMillis == 0 : "资料缺失不能误报原消息已删除";
        openReminder(activity,exact); flush();
        assert opened == null && restored == exact && notice != null && notice.contains("资料");
        break;
      case "protectedProfile":
      case "newRestriction":
      case "lockDuringProfile":
      case "expiredDuringProfile":
        coldUserFull = true;
        localProfile = new TLRPC.UserFull(7);
        switch (args[0]) {
          case "protectedProfile": localProfile.ttl_period = 60; break;
          case "newRestriction": duringProfile = () -> {coldUserFull=false; liveProfile.ttl_period=60;}; break;
          case "lockDuringProfile": duringProfile = () -> SharedConfig.appLocked = true; break;
          default: duringProfile = () -> expired = true;
        }
        openReminder(activity,exact); flush();
        assert profileReads == 1 && opened == null;
        if (SharedConfig.appLocked) assert restored == exact && notice == null;
        else if (expired) assert restored == null && "这条待办已失效".equals(notice);
        else assert "无法访问".equals(notice);
        break;
      case "coldDialog":
      case "coldUserFull":
        coldDialog = args[0].equals("coldDialog");
        coldUserFull = !coldDialog;
        openReminder(activity,exact); flush();
        assert opened == null && restored == exact : "缓存尚未就绪，应补回提醒 " + args[0];
        assert !"无法访问".equals(notice);
        coldDialog = coldUserFull = false;
        openReminder(activity,exact); flush();
        assert opened != null && opened.get("message_id").equals(11);
        break;
      case "navigation":
        top = new BaseFragment();
        ConnectionsManager.test = true;
        openReminder(activity,exact); flush();
        assert reads == 0 && opened == null && notice != null;
        restored = null;
        ConnectionsManager.test = false;
        openReminder(activity,exact); UserConfig.uid = 202; flush();
        assert opened == null;
        restored = null;
        UserConfig.uid = 101;
        openReminder(activity,exact); SharedConfig.appLocked = true; flush();
        assert opened == null;
        restored = null;
        SharedConfig.appLocked = false;
        openReminder(activity,exact); top = new BaseFragment(); flush();
        assert reads == 3 && opened == null;
        break;
      default: throw new AssertionError();
    }
  }
}
"""
