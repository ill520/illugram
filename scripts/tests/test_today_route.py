# SPDX-License-Identifier: GPL-2.0-or-later
"""从原生菜单和设置进入「今天」，核验分组、点击与过期回调。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import SCRIPTS, jdk_bin, patched_sources


ROOT = SCRIPTS.parent
UI = ROOT / "android/src/org/fluxgram/ui"
HOST = ROOT / "hosts/mercurygram/src/org/telegram/ui"
SETTINGS = "TMessagesProj/src/main/java/it/belloworld/mercurygram/ui/MercurygramSettingsActivity.java"


def section(source, start, end):
    offset = source.index(start)
    return source[offset:source.index(end, offset)]


class TodayRouteTest(unittest.TestCase):
    def test_settings_and_home_enter_today(self):
        settings, = patched_sources(SETTINGS)
        self.assertTrue("IllgramTasks.showToday(this)" in settings, "设置缺少今天入口")
        route = section(settings, "protected boolean openLocalPage(", "\n    }")
        self.assertIn("NativeMenu.Target.REPORT", route)
        self.assertIn("IllgramTasks.showToday(this)", route)
        self.assertIn("NativeMenu.Target.TODO", route)
        self.assertIn("IllgramTasks.show(this)", route)
        tasks = (HOST / "IllgramTasks.java").read_text()
        home = section(tasks, "public static void home(", "\n  }")
        self.assertIn("showToday(parent)", home)
        self.assertIn("show(parent)", home)
        self.assertIn("TodayView.Actions", tasks)
        registry = (UI / "SettingsRegistry.java").read_text()
        self.assertRegex(registry, r'REPORT\([^\n]*"今日待回复汇总", "Today’s follow-ups"')
        self.assertIn("actionBar.setTitle((todayPage ? NativeMenu.Target.REPORT : NativeMenu.Target.TODO).displayLabel())", tasks)

    def test_original_view_invalidates_rows_and_menus(self):
        view = (UI / "TodayView.java").read_text()
        submit = section(view, "public void submit(", "\n  }")
        self.assertIn("closeMenu();", submit)
        self.assertIn("revision++;", submit)
        self.assertIn("TodayRules.select(owner, rows, now, zone)", submit)
        self.assertIn("isAttachedToWindow() && current == revision", view)
        self.assertIn("if (active(current)) actions.open(row);", view)
        self.assertIn("if (dialog != menu || !active(current)) return;", view)
        self.assertIn("if (index == 0) actions.later(row);", view)
        self.assertIn("else actions.ignore(row);", view)

    def test_today_callbacks_and_navigation(self):
        source = (HOST / "IllgramTasks.java").read_text()
        self.assertTrue("private final class TodayActions" in source, "尚未接入今天操作")
        callbacks = (section(source, "private final Runnable clock", "private IllgramTasks(")
                     + section(source, "private static boolean current(", "private static boolean allowed(")
                     + section(source, "public static void show(BaseFragment", "@Override public View createView")
                     + section(source, "@Override public void onResume()", "private static String peer(")
                     + section(source, "private static void jump(", "private static void toast("))
        create = section(source, "@Override public View createView", "list = new TaskListView(")
        callbacks += "View recreate(Context context) {" + create[create.index("if (todayPage)"):] + "return null;}"
        screen = (UI / "TodayView.java").read_text()
        view = section(screen, "public enum Group", "private final Actions")
        # 旧版没有查找方法，也要能跑到重试断言。
        if "public Row findTarget(" in screen:
            view += section(screen, "public Row findTarget(", "private int dp(")
        task = section((UI / "TaskListView.java").read_text(), "public static final class Row", "private enum Group")
        item = section((UI / "TaskStore.java").read_text(), "public static final class Item", "private ContentValues values()")
        choices = (UI / "TodayChoices.java").read_text()
        keys = section(choices, "public static String messageTarget", "public Set<String> hidden")
        save = section(choices, "public boolean save(", "@Override public void close()")
        defer = section((HOST / "IllgramToday.java").read_text(), "static boolean defer(", "private void start(")
        # IllgramToday 的 Row 导入来自 TodayView，IllgramTasks 的来自 TaskListView。
        defer = defer.replace("Context context, Row row,", "Context context, TodayView.Row row,")
        code = (PROBE.replace("@VIEW@", view).replace("@TASK@", task).replace("@ITEM@", item)
                .replace("@CHOICES@", keys + save).replace("@DEFER@", defer).replace("@CALLBACKS@", callbacks))
        with tempfile.TemporaryDirectory() as tmp:
            file = Path(tmp, "Probe.java")
            file.write_text(code, encoding="utf-8")
            subprocess.run([jdk_bin() / "javac", "--release", "17", "-proc:none", "-d", tmp,
                            file, UI / "TodayRules.java"], check=True, timeout=20)
            trial = subprocess.run([jdk_bin() / "java", "-ea", "-cp", tmp, "org.fluxgram.ui.Probe"],
                                   capture_output=True, text=True, timeout=20)
            self.assertEqual(trial.returncode, 0, trial.stderr)


PROBE = """
package org.fluxgram.ui;
import java.util.*;
import java.util.function.*;
import org.fluxgram.ui.TaskStore.Item;
import org.fluxgram.ui.TaskListView.Row;

class UiText { static String pick(String a,String b) { return a; } }
class Context { Context getApplicationContext(){return this;} }
class TaskStore {
    @ITEM@ }
    TaskStore(Context app) {}
    static List<Item> records = new ArrayList<>();
    List<Item> all(){return new ArrayList<>(records);}
    boolean currentReminder(Item item){return false;}
}
class View { Context getContext(){return new Context();} }
class Theme { static boolean isCurrentThemeDark(){return false;} }
class TaskListView extends View {
    @TASK@
    int pauses, clears, refreshes;
    void submit(List<Row> rows){if(rows.isEmpty()) clears++; else refreshes++;}
    void pauseReschedule(){pauses++;}
    void invalidateMessages(long dialog,IntPredicate affected){assert dialog==42 && affected.test(1);}
}
class TodayView extends View {
    @VIEW@
    TodayView(){}
    TodayView(Context context,boolean dark,Actions actions){}
    long owner;
    static class Rows { List<Object> entries=new ArrayList<>(); }
    Rows adapter=new Rows();
    List<Row> shown = new ArrayList<>();
    Runnable alarm, midnight;
    void stopClock(){alarm=midnight=null;}
    void watchClock(Runnable clock,boolean loading){
        stopClock();
        if(loading)midnight=clock;
        else postDelayed(clock,60_000L);
    }
    void submit(long owner,List<Row> rows){
        this.owner=owner;
        shown=TodayRules.select(owner,rows,1000,TimeZone.getTimeZone("UTC"));
        adapter.entries.clear();
        for(Row row:shown){adapter.entries.add(row.group); adapter.entries.add(row);}
    }
    void removeCallbacks(Runnable r){if(alarm==r) alarm=null;}
    void postDelayed(Runnable r,long delay){assert delay>0 && delay<=60_000; alarm=r;}
}
class ContentValues extends HashMap<String,Object> {}
class SQLiteDatabase {
    static ContentValues last;
    static int attempts;
    static boolean failNext;
    boolean active;
    ContentValues pending;
    void beginTransaction(){assert !active; active=true;}
    void delete(String table,String where,String[] args){assert active;}
    void replaceOrThrow(String table,String ignored,ContentValues values){
        assert active;
        attempts++;
        if(failNext){failNext=false; throw new IllegalStateException("合成写入失败");}
        pending=values;
    }
    void setTransactionSuccessful(){assert active && pending!=null; last=pending;}
    void endTransaction(){assert active; active=false; pending=null;}
}
class TodayChoices implements AutoCloseable {
    private static final Object LOCK = new Object();
    TodayChoices(Context context){}
    SQLiteDatabase getWritableDatabase(){return new SQLiteDatabase();}
    public void close(){}
    @CHOICES@
}
class UserConfig { static int selectedAccount; }
class IllgramToday {
    static Queue<Consumer<List<TodayView.Row>>> loads = new ArrayDeque<>();
    static void load(int slot,long owner,List<Item> tasks,Consumer<List<TodayView.Row>> done){loads.add(done);}
    static class System { static long currentTimeMillis(){return 5000;} }
    @DEFER@
}
class Activity extends Context {
    boolean isFinishing(){return false;}
    boolean isDestroyed(){return false;}
}
class LaunchActivity extends Activity {
    static LaunchActivity instance = new LaunchActivity();
    static BaseFragment getLastFragmentIncludeMainTabs(){return null;}
}
class BaseFragment {
    BaseFragment next;
    boolean onTop=true;
    boolean isPaused(){return false;}
    View fragmentView;
    Activity getParentActivity(){return LaunchActivity.instance;}
    class Layout { BaseFragment getLastFragment(){return onTop ? BaseFragment.this : null;} }
    Layout getParentLayout(){return new Layout();}
    int getCurrentAccount(){return 0;}
    void presentFragment(BaseFragment target){next=target;}
    public void onResume(){}
    public void onPause(){}
    public void onFragmentDestroy(){}
    void finishFragment(){}
}
class Bundle extends HashMap<String,Number> {
    void putLong(String name,long id){put(name,id);}
    void putInt(String name,int id){put(name,id);}
}
class ChatActivity extends BaseFragment {
    Bundle args;
    ChatActivity(Bundle args){this.args=args;}
}
class MessagesController {
    static MessagesController getInstance(int slot){return new MessagesController();}
    boolean checkCanOpenChat(Bundle args,BaseFragment p){return true;}
}
class TLRPC { static class Message {} }
class IllgramTaskReceiver {
    static void restoreForAccount(Context app, Item item){throw new AssertionError("今天不应补发提醒");}
}
class MessagesStorage {
    static int reads;
    static MessagesStorage getInstance(int slot){return new MessagesStorage();}
    TLRPC.Message getMessage(long dialog,int message){reads++;return null;}
}
class IO {
    static boolean hold;
    static Runnable queued;
    static void execute(Runnable r){if(hold) queued=r; else r.run();}
}
class AndroidUtilities {
    static Queue<Runnable> ui = new ArrayDeque<>();
    static void runOnUIThread(Runnable r){ui.add(r);}
    static void flush(){while(!ui.isEmpty()) ui.remove().run();}
}
class IllgramTasks extends BaseFragment {
    int slot, failures, notices;
    Runnable savedRetry;
    long uid;
    boolean todayPage;
    TodayView today = new TodayView();
    TaskListView list;
    TodayView.Actions actions = new TodayActions();
    static class Updates {void watch(int slot,long owner){} void pause(){}}
    Updates updates = new Updates();
    IllgramTasks(int slot,long uid,boolean todayPage){
        this.slot=slot; this.uid=uid; this.todayPage=todayPage; fragmentView=today;
    }
    static long owner(int slot){return slot==UserConfig.selectedAccount ? 101 : 0;}
    void otherMessageChanged(){invalidateMessages(42, id -> id==1);}
    static void unavailable(BaseFragment page){}
    static void toast(BaseFragment page,String text){
        assert !text.isBlank();
        ((IllgramTasks)page).notices++;
    }
    static void failed(BaseFragment page,Runnable retry){
        ((IllgramTasks)page).failures++;
        ((IllgramTasks)page).savedRetry=retry;
    }
    static void withProfiles(int slot,long owner,List<Item> tasks,Consumer<Map<Long,Object>> ready){
        ready.accept(Collections.emptyMap());
    }
    static Row row(int slot,Item item,TLRPC.Message raw,Object profile){return new Row(item,"标题","姓名",30,true);}
    static void resolve(int slot,Item item,Consumer<Row> show){
        AndroidUtilities.runOnUIThread(() -> show.accept(row(slot,item,null,null)));
    }
    @CALLBACKS@
}
class Probe {
    static void retry(String scenario, TodayView.Row original, TodayView.Row refreshed, boolean expectSave){
        IllgramTasks page = new IllgramTasks(0,101,true);
        page.onResume(); AndroidUtilities.flush();
        IllgramToday.loads.remove().accept(List.of(original));
        assert page.today.shown.equals(List.of(original));
        SQLiteDatabase.last=null;
        SQLiteDatabase.attempts=0;
        SQLiteDatabase.failNext=true;
        boolean ignore=original.item!=null;
        if(ignore) page.actions.ignore(original); else page.actions.later(original);
        if(scenario.equals("写入回调前重建")){
            page.recreate(new Context()); page.onResume(); AndroidUtilities.flush();
            IllgramToday.loads.remove().accept(List.of(refreshed));
            assert page.failures==0 && page.savedRetry==null : "旧页保存失败不应在新页面弹出重试";
            assert SQLiteDatabase.attempts==1 && SQLiteDatabase.last==null;
            page.onPause();
            return;
        }
        if(scenario.equals("写入回调前刷新")) page.today.alarm.run();
        AndroidUtilities.flush();
        assert page.failures==1 && page.savedRetry!=null : scenario+"未提示保存失败";
        assert SQLiteDatabase.last==null && SQLiteDatabase.attempts==1;
        switch(scenario){
            case "直接重试": break;
            case "切页": page.onTop=false; break;
            case "切号": UserConfig.selectedAccount=1; break;
            case "暂停恢复": page.onPause(); page.onResume(); break;
            case "重建页面": page.recreate(new Context()); page.onResume(); break;
            case "排队后暂停": IO.hold=true; break;
            case "写入回调前刷新": break;
            default: page.today.alarm.run();
        }
        AndroidUtilities.flush();
        if(refreshed!=null) IllgramToday.loads.remove().accept(List.of(refreshed));
        page.savedRetry.run();
        if(IO.hold){
            IO.hold=false;
            page.onPause();
            IO.queued.run();
        }
        AndroidUtilities.flush();
        if(expectSave){
            assert SQLiteDatabase.attempts==2 : scenario+"后应再次写入，实际总次数 "+SQLiteDatabase.attempts;
            assert SQLiteDatabase.last.equals(Map.of("target",TodayChoices.target(original),
                "owner",101L,"until_ms",ignore ? Long.MAX_VALUE : 3605000L)) : scenario;
            IllgramToday.loads.remove().accept(List.of());
        } else {
            assert SQLiteDatabase.attempts==1 && SQLiteDatabase.last==null : scenario+"后旧操作仍写入";
            if(refreshed!=null) assert page.notices==1 : scenario+"未提示目标已失效";
        }
        assert IllgramToday.loads.isEmpty();
        page.onPause();
        UserConfig.selectedAccount=0;
    }

    public static void main(String[] args) {
        BaseFragment parent = new BaseFragment();
        IllgramTasks.show(parent);
        assert !((IllgramTasks)parent.next).todayPage;
        IllgramTasks tasks = (IllgramTasks)parent.next;
        tasks.today=null;
        tasks.fragmentView=tasks.list=new TaskListView();
        TaskStore.records.add(new Item(101,7,0,1,500,false));
        tasks.onResume();
        tasks.onPause();
        AndroidUtilities.flush();
        assert tasks.list.pauses==1 && tasks.list.refreshes==0 : "暂停后的旧回调不能恢复选择器";
        tasks.onResume();
        tasks.otherMessageChanged();
        AndroidUtilities.flush();
        assert tasks.list.refreshes==0 : "消息变更后淘汰旧读取";
        tasks.onResume(); AndroidUtilities.flush();
        assert tasks.list.refreshes==1;
        tasks.onTop=false;
        tasks.onPause();
        assert tasks.list.pauses==1 && tasks.list.clears==1 : "离页不能挂起改期";
        tasks.onTop=true;
        UserConfig.selectedAccount=1;
        tasks.onResume();
        assert tasks.list.clears==2 : "换号必须清除改期";
        UserConfig.selectedAccount=0;
        TaskStore.records.clear();
        IllgramTasks.showToday(parent);
        IllgramTasks page = (IllgramTasks)parent.next;
        assert page.todayPage;
        TodayView.Row reply = TodayView.Row.message(101,7,21,"等我回","甲",100,true,true,true,false,false);
        TodayView.Row mention = TodayView.Row.message(101,7,21,"同一条","甲",100,true,true,false,false,true);
        TodayView.Row other = TodayView.Row.message(102,7,21,"他人账号","乙",100,true,true,true,false,false);
        TodayView.Row group = TodayView.Row.message(101,-9,77,"群提及","乙",100,true,false,false,false,true);
        TodayView.Row due = TodayView.Row.task(new Row(new Item(101,7,21,1,500,false),"到期","甲",100,true),true);
        TodayView.Row legacy = TodayView.Row.task(new Row(new Item(101,-8,0,0,500,false),"旧标记","甲",0,true),true);
        retry("直接重试",reply,null,true);
        retry("同一消息刷新",reply,mention,true);
        retry("写入回调前刷新",reply,mention,true);
        retry("同一待办刷新",due,TodayView.Row.task(new Row(new Item(101,7,21,1,500,false),"新标题","甲",100,true),true),true);
        retry("只剩同位置待办",reply,due,false);
        retry("其他账号同一消息",reply,other,false);
        retry("待办改期",due,TodayView.Row.task(new Row(new Item(101,7,21,1,600,false),"改期","甲",100,true),true),false);
        retry("待办已完成",due,TodayView.Row.task(new Row(new Item(101,7,21,1,500,true),"完成","甲",100,true),true),false);
        retry("暂停恢复",reply,reply,false);
        retry("重建页面",reply,reply,false);
        retry("写入回调前重建",reply,reply,false);
        retry("排队后暂停",reply,null,false);
        retry("切页",reply,null,false);
        retry("切号",reply,null,false);
        for (int i = 1; i <= 2000; i++)
            TaskStore.records.add(new Item(101,-8,i,1,Long.MAX_VALUE,false));
        for (int i = 2001; i <= 2502; i++)
            TaskStore.records.add(new Item(101,-8,i,1,500,false));
        page.onResume(); AndroidUtilities.flush();
        assert MessagesStorage.reads == 0 : "读取隐藏项前已查询原消息 " + MessagesStorage.reads + " 次";
        Consumer<List<TodayView.Row>> old = IllgramToday.loads.remove();
        page.onPause(); page.onResume(); AndroidUtilities.flush();
        IllgramToday.loads.remove().accept(List.of(mention,due,reply,other,group));
        old.accept(List.of(legacy));
        assert page.today.shown.equals(List.of(reply,due,group)) : "过期回调或重复消息";
        assert page.today.alarm != null;
        page.today.alarm.run(); AndroidUtilities.flush();
        assert MessagesStorage.reads == 0 : "定时刷新重复预取了原消息";
        TaskStore.records.clear();
        assert page.today.alarm==null && IllgramToday.loads.size()==1;
        IllgramToday.loads.remove().accept(List.of(reply,due,group));
        assert page.today.alarm!=null;
        page.actions.open(reply); AndroidUtilities.flush();
        assert ((ChatActivity)page.next).args.equals(Map.of("user_id",7L,"message_id",21));
        page.actions.open(group); AndroidUtilities.flush();
        assert ((ChatActivity)page.next).args.equals(Map.of("chat_id",9L,"message_id",77));
        page.actions.open(legacy); AndroidUtilities.flush();
        assert ((ChatActivity)page.next).args.equals(Map.of("chat_id",8L));
        page.next=null;
        page.actions.open(other); AndroidUtilities.flush();
        assert page.next==null;
        page.actions.later(reply);
        ContentValues later=SQLiteDatabase.last;
        assert later.equals(Map.of("target",TodayChoices.target(mention),"owner",101L,"until_ms",3605000L));
        page.onPause(); AndroidUtilities.flush();
        assert page.today.alarm==null && page.today.shown.isEmpty() && IllgramToday.loads.isEmpty();
        page.onResume(); AndroidUtilities.flush();
        IllgramToday.loads.remove().accept(List.of(due));
        page.actions.ignore(due); AndroidUtilities.flush();
        assert !later.get("target").equals(SQLiteDatabase.last.get("target"));
        assert SQLiteDatabase.last.get("until_ms").equals(Long.MAX_VALUE);
        IllgramToday.loads.remove().accept(List.of(reply));
        page.actions.open(reply); page.onPause(); AndroidUtilities.flush();
        assert page.next==null : "页面暂停后旧定位回调不应打开聊天";
        page.onResume(); AndroidUtilities.flush();
        IllgramToday.loads.remove().accept(List.of(group));
        page.actions.open(group); page.onPause(); page.onResume(); AndroidUtilities.flush();
        assert page.next==null : "页面恢复后旧定位回调不应重新生效";
        IllgramToday.loads.remove().accept(List.of(due));
        page.actions.open(due); page.today.alarm.run(); AndroidUtilities.flush();
        assert page.next==null : "刷新后不应继续打开上一批待办";
        IllgramToday.loads.remove().accept(List.of(group));
        page.actions.open(group); AndroidUtilities.flush();
        assert ((ChatActivity)page.next).args.equals(Map.of("chat_id",9L,"message_id",77));
        page.next=null;
        page.today.alarm.run(); AndroidUtilities.flush();
        assert page.today.shown.equals(List.of(group));
        UserConfig.selectedAccount=1;
        IllgramToday.loads.remove().accept(List.of(reply));
        assert page.today.shown.isEmpty() : "切号后不能保留上一轮的内容";
        page.actions.open(reply); AndroidUtilities.flush();
        assert page.today.shown.isEmpty() && page.next==null;
    }
}
"""
