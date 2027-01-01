# SPDX-License-Identifier: GPL-2.0-or-later
"""提取首页点击、页面构建、偏好与切页代码。窗口脱离及主线程队列为合成替身。"""
import tempfile
import unittest

from b8_sources import compile_run
from test_today_route import HOST, UI, section


class HomeActionsTest(unittest.TestCase):
    def test_menu_close_and_tabs(self):
        tasks = (HOST / "IllgramTasks.java").read_text()
        methods = section(tasks, "public static void home(", "@Override public void onResume()")
        methods += section(tasks, "private static boolean current(", "private static boolean allowed(")
        target = section((UI / "NativeMenu.java").read_text(), "public enum Target {", "public interface Open<")
        probe = PROBE.replace("@TARGET@", target).replace("@CODE@", methods)
        with tempfile.TemporaryDirectory(prefix="ux-home-") as tmp:
            compile_run(tmp, {"IllgramTasks.java": probe,
                              "SettingsRegistry.java": (UI / "SettingsRegistry.java").read_text()}, "IllgramTasks")


PROBE = """
import java.util.*;
import java.util.function.Consumer;
import org.fluxgram.ui.SettingsRegistry;

class NativeMenu { @TARGET@ }

class Context {
    Context getResources(){return this;}
    Context getDisplayMetrics(){return this;}
    float density=1;
}
class Activity extends Context {
    boolean isFinishing(){return false;}
    boolean isDestroyed(){return false;}
}
class LaunchActivity {
    static Activity instance=new Activity();
    static BaseFragment getLastFragmentIncludeMainTabs(){return null;}
}
class View {
    interface OnAttachStateChangeListener {
        void onViewAttachedToWindow(View v);
        void onViewDetachedFromWindow(View v);
    }
    OnAttachStateChangeListener listener;
    void addOnAttachStateChangeListener(OnAttachStateChangeListener l){listener=l;}
    void removeOnAttachStateChangeListener(OnAttachStateChangeListener l){assert l==listener; listener=null;}
}
class TextView extends View {
    boolean enabled=true, attached=true;
    String text;
    Consumer<View> click;
    TextView(Activity a){}
    void setPaddingRelative(int l,int t,int r,int b){}
    void setGravity(int g){}
    void setMinHeight(int n){}
    void setTextSize(int n){}
    void setTextColor(int color){}
    void setText(String s){text=s;}
    void setOnClickListener(Consumer<View> c){click=c;}
    boolean isEnabled(){return enabled;}
    boolean isAttachedToWindow(){return attached;}
    void setEnabled(boolean b){enabled=b;}
    void tap(){click.accept(this);}
}
class ItemOptions {
    TextView row;
    boolean closing, shown=true;
    void addView(TextView v){assert row==null : "首页出现重复入口"; row=v;}
    boolean isShown(){return shown;}
    void dismiss(){assert !closing; closing=true;}
    void detached(){row.attached=false; row.listener.onViewDetachedFromWindow(row); shown=false;}
}
class BaseFragment {
    Activity activity=LaunchActivity.instance;
    View fragmentView;
    IllgramTasks next;
    boolean last=true;
    ActionBar actionBar=new ActionBar();
    int getCurrentAccount(){return 0;}
    Activity getParentActivity(){return activity;}
    BaseFragment getParentLayout(){return this;}
    BaseFragment getLastFragment(){return last ? this : null;}
    boolean isFinished;
    boolean isRemovingFromStack(){return false;}
    boolean isPaused(){return false;}
    Object getVisibleDialog(){return null;}
    void presentFragment(IllgramTasks page){assert next==null; next=page;}
    void finishFragment(){}
    public View createView(Context context){return null;}
}
class DialogsActivity extends BaseFragment {}
class Gravity {static int CENTER_VERTICAL,START;}
class R {static class drawable {static int ic_ab_back;}}
class ActionBar {
    static class ActionBarMenuOnItemClick {public void onItemClick(int id){}}
    String title;
    void setTitle(String s){title=s;}
    void setBackButtonImage(int n){}
    void setBackButtonContentDescription(String s){}
    void setActionBarMenuOnItemClick(ActionBarMenuOnItemClick handler){}
}
class UiText {static String pick(String a,String b){return a;}}
class Theme {static boolean isCurrentThemeDark(){return false;}}
class TaskTabsView extends View {
    Consumer<Boolean> tap;
    View body;
    TaskTabsView(Context c,boolean d){}
    void setOnSelect(Consumer<Boolean> action){tap=action;}
    void display(boolean today,View v){assert today==(v instanceof TodayView);body=v;}
}
class TodayView extends View {TodayView(Context c,boolean d,Object a){}}
class TaskListView extends View {TaskListView(Context c,boolean d,Object a){}}
class MessagesController {
    static final MessagesController prefs=new MessagesController();
    final Map<String,Boolean> values=new HashMap<>();
    static MessagesController getMainSettings(int slot){return prefs;}
    MessagesController edit(){return this;}
    MessagesController putBoolean(String key,boolean value){values.put(key,value);return this;}
    boolean getBoolean(String key,boolean fallback){return values.getOrDefault(key,fallback);}
    void apply(){}
}
class Item {
    long owner; boolean done;
    Item(long id,boolean complete){owner=id;done=complete;}
}
class TaskStore {
    static boolean fail;
    TaskStore(Activity a){}
    List<Item> all(){
        if(fail)throw new IllegalStateException();
        return List.of(new Item(7,false),new Item(7,true),new Item(8,false));
    }
}
class IO {static void execute(Runnable r){r.run();}}
class AndroidUtilities {
    static Queue<Runnable> queue=new ArrayDeque<>();
    static void runOnUIThread(Runnable r){queue.add(r);}
    static void flush(){while(!queue.isEmpty())queue.remove().run();}
}
class IllgramTasks extends BaseFragment {
    int slot,clears,loads;
    static long active=7;
    long uid;
    boolean todayPage,resumed=true;
    TodayView today;
    TaskListView list;
    class TodayActions {}
    IllgramTasks(int slot,long owner,boolean daily){this.slot=slot;uid=owner;todayPage=daily;}
    static long owner(int slot){return active;}
    void clear(){assert (today==null)!=(list==null);clears++;}
    void reload(){assert (today==null)!=(list==null);loads++;}
    @CODE@
    static IllgramTasks open(String scenario){
        DialogsActivity parent=new DialogsActivity();
        ItemOptions options=new ItemOptions();
        home(parent,options);
        AndroidUtilities.flush();
        assert options.row.text.startsWith("今天与待办");
        if(TaskStore.fail) assert options.row.text.contains("重试");
        else assert options.row.text.endsWith("1");
        options.row.tap(); options.row.tap();
        AndroidUtilities.flush();
        assert options.closing && parent.next==null;
        options.detached();
        if(scenario.equals("离页")) parent.last=false;
        if(scenario.equals("换号")) active=8;
        AndroidUtilities.flush();
        assert options.row.listener==null;
        return parent.next;
    }
    public static void main(String[] args){
        IllgramTasks first=open("");
        assert first.todayPage;
        TaskTabsView tabs=(TaskTabsView)first.createView(new Context());
        assert tabs.body==first.today;
        assert SettingsRegistry.REPORT.title(true).equals(first.actionBar.title);
        tabs.tap.accept(false);
        assert SettingsRegistry.TODO.title(true).equals(first.actionBar.title);
        assert !first.todayPage && first.today==null && tabs.body==first.list && first.clears==1 && first.loads==1;
        assert !open("").todayPage;
        first.onTopForTest(false);
        tabs.tap.accept(true);
        assert !first.todayPage && first.clears==1;
        assert open("离页")==null && open("换号")==null;
        assert open("").todayPage;
        active=7;
        TaskStore.fail=true;
        assert !open("").todayPage;
        first.onTopForTest(true);
        tabs.tap.accept(true);
        assert first.todayPage && first.list==null && tabs.body==first.today && first.clears==2 && first.loads==2;
        assert SettingsRegistry.REPORT.title(true).equals(first.actionBar.title);
        assert open("").todayPage;
        BaseFragment settings=new BaseFragment();
        show(settings);
        assert !settings.next.todayPage;
        settings.next=null;
        showToday(settings);
        assert settings.next.todayPage;
    }
    void onTopForTest(boolean top){last=top;}
}
"""
