# SPDX-License-Identifier: GPL-2.0-or-later
"""设备偏好、设置行及两种语言的搜索在同一轮配置下保持一致。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from b8_sources import added_java, compile_run, LAYERS, PACKAGE
from test_b8_base import STUBS
from test_b8_menu import WIDGETS

UI = Path(__file__).resolve().parents[2] / "android/src/org/fluxgram/ui"


def split_utilities(widgets):
    utilities = re.search(r"(?ms)^class\s+AndroidUtilities\s*\{(.*?)^}", widgets)
    if not utilities:
        raise ValueError("菜单测试输入缺少 AndroidUtilities 类")
    start, end = utilities.span(1)
    has_queue = bool(re.search(r"\bvoid\s+runOnUIThread\s*\(", utilities[1]))
    return widgets[:start], utilities[1], widgets[end:], has_queue


def with_ui_queue(widgets):
    # 聊天测试已有调度器时，设置回调必须排到同一个队列。
    prefix, body, suffix, has_queue = split_utilities(widgets)
    if has_queue:
        return widgets
    return prefix + """
    static final Queue<Runnable> queue = new ArrayDeque<>();
    static void runOnUIThread(Runnable task) {queue.add(task);}
""" + body + suffix


class FeatureMatrixTest(unittest.TestCase):
    def test_live_switch_matrix(self):
        self._run_matrix(WIDGETS)

    def test_alternate_widget_queue(self):
        # 保留上面的原始输入，另构造另一种菜单版本，两个版本跑同一组断言。
        prefix, body, suffix, has_queue = split_utilities(WIDGETS)
        if has_queue:
            body, removed = re.subn(
                r"(?m)^[ \t]*static\s+(?:(?:final\s+)?Queue<Runnable>\s+queue\b|"
                r"void\s+(?:runOnUIThread|drain)\s*\().*\n", "", body)
            self.assertEqual(removed, 3, "聊天队列定义有变，请核对互补样例")
        else:
            body = """
    static Queue<Runnable> queue=new ArrayDeque<>();
    static void runOnUIThread(Runnable task){queue.add(task);}
    static void drain(){while(!queue.isEmpty()) queue.remove().run();}
""" + body
        self._run_matrix(prefix + body + suffix)

    def _run_matrix(self, widgets):
        native = (UI / "NativeMenu.java").read_text(encoding="utf-8")
        integrated = native.split("public static boolean integrated(SettingsRegistry item) {", 1)[1].split("}", 1)[0]
        sources = {"NativeMenu.java": """package org.fluxgram.ui;
class NativeMenu { static boolean integrated(SettingsRegistry item) {""" + integrated + "}}"}
        for name in ("SettingsRegistry.java", "SettingsHub.java"):
            sources[name] = (UI / name).read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as tmp:
            sources["IllgramFeatures.java"] = added_java(tmp, "base", "IllgramFeatures")
            added_java(tmp, "menu", "IllgramMenuOptions")
            subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + PACKAGE + "Illgram*.java",
                            LAYERS["LAYERS"] / "b8-settings.patch"], cwd=tmp, check=True, timeout=15)
            for name in ("IllgramMenuOptions", "IllgramFeatureSettings"):
                body = (Path(tmp) / PACKAGE / (name + ".java")).read_text(encoding="utf-8")
                sources[name + ".java"] = IMPORTS + body[body.index("public final class "):]
            # 沿用菜单测试的界面替身，执行设置编辑器和保存回调的真实代码。
            widgets = widgets[widgets.index("class Context {}"):]
            widgets = widgets[:widgets.index("class BaseFragment {")] + DIALOG_HOST + widgets[widgets.index("class AlertDialog {"):]
            widgets = with_ui_queue(widgets)
            widgets = widgets.replace("static class Builder {", "static class Builder extends AlertDialog {")
            widgets = widgets.replace("class AlertDialog {", "class AlertDialog {\n"
                    "    interface OnDismissListener {void onDismiss(AlertDialog d);}\n"
                    "    boolean showing; boolean isShowing() {return showing;} void dismiss() {showing=false;}")
            sources["Widgets.java"] = (IMPORTS + widgets.replace("Click save;", "Click save, choose;\n"
                    "        Builder setItems(String[] items, Click l) {choose=l;return this;}")
                    + CONTROLS)
            compile_run(tmp, {**STUBS, **sources, "Matrix.java": MATRIX}, "org.telegram.ui.Matrix")


IMPORTS = """package org.telegram.ui;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.fluxgram.ui.SettingsRegistry;
import static org.telegram.ui.AndroidUtilities.dp;
"""

DIALOG_HOST = """
class BaseFragment {
    AlertDialog.Builder dialog;
    AlertDialog.OnDismissListener dismissed;
    boolean reject, intercept;
    AlertDialog.Builder replacement;
    AlertDialog intercepted;
    Context getParentActivity() {return new Context();}
    Theme.ResourcesProvider getResourceProvider() {return null;}
    AlertDialog.Builder getVisibleDialog() {return dialog;}
    void setVisibleDialog(AlertDialog.Builder value) {dialog=value;}
    AlertDialog showDialog(AlertDialog d) {return showDialog(d,null);}
    AlertDialog showDialog(AlertDialog d, AlertDialog.OnDismissListener callback) {
        if (intercept) {
            intercepted=d;
            dialog=replacement;
            d.showing=true;
            return d;
        }
        dialog=(AlertDialog.Builder)d;
        dismissed=callback;
        if (reject) return null;
        d.showing=true;
        return d;
    }
    // 模拟宿主先执行条目回调，退出动画结束后才分发关闭通知，最后清空引用。
    void finishChoice(int index) {
        AlertDialog.Builder old=dialog;
        if (index>=0) old.choose.click(old,index);
        assert dialog==old : "选择回调在旧弹窗退场前打开了下一框";
        old.showing=false;
        if (dismissed!=null) dismissed.onDismiss(old);
        assert dialog==old : "关闭通知还未释放旧弹窗";
        dialog=null;
        dismissed=null;
    }
}
class Toast {
    static int LENGTH_SHORT;
    static final List<String> messages=new ArrayList<>();
    String text;
    static Toast makeText(Context c,String text,int duration) {
        Toast t=new Toast(); t.text=text; return t;
    }
    void show() {messages.add(text);}
}
"""

CONTROLS = """
class View {
    static int NO_ID=-1, next;
    static int generateViewId(){return ++next;}
}
class FrameLayout extends LinearLayout {
    FrameLayout(Context c){super(c);}
    void removeAllViews(){rows.clear();}
}
class RadioButton extends CheckBox {
    private int id;
    RadioButton(Context c){super(c);}
    void setId(int n){id=n;} int getId(){return id;}
}
class RadioGroup extends LinearLayout {
    interface Listener {void changed(RadioGroup group,int id);}
    Listener listener;
    int selected;
    RadioGroup(Context c){super(c);}
    void setOnCheckedChangeListener(Listener l){listener=l;}
    void check(int id){selected=id;listener.changed(this,id);}
    int getCheckedRadioButtonId(){return selected;}
    TextView findViewById(int id){
        for(TextView v:rows) if(((RadioButton)v).getId()==id)return v;
        return null;
    }
    int indexOfChild(TextView v){return rows.indexOf(v);}
}
class ChatActivity {
    static final int OPTION_REPLY=1, OPTION_COPY=2, OPTION_FORWARD=3, OPTION_EDIT=4,
        OPTION_TRANSLATE=5, OPTION_DELETE=6;
}
class IllgramAppearance {
    static int last;
    static TextView preview(Context c, String key, int value){last=value;return new TextView(c);}
}
class IllgramBackup {
    static Runnable confirm;
    static void show(BaseFragment owner, boolean zh, Runnable refreshed, BooleanSupplier current){
        assert current.getAsBoolean() && IllgramFeatures.on("backup");
        confirm=()->{IllgramFeatures.enable("backup",false); refreshed.run();};
    }
    static void show(BaseFragment owner, boolean zh, Runnable refreshed, BooleanSupplier current, Runnable enable){
        assert current.getAsBoolean() && !IllgramFeatures.on("backup");
        confirm=enable;
    }
}
"""


MATRIX = """
package org.telegram.ui;
import java.util.*;
import android.content.Context;
import org.telegram.messenger.ApplicationLoader;
import org.fluxgram.ui.*;

class Matrix {
    static final List<SettingsRegistry> added = new ArrayList<>();
    static final SettingsHub live = new SettingsHub(entry -> {
        if (entry.featureKey != null) return SettingsHub.checked(IllgramFeatures.on(entry.featureKey));
        return entry.defaultOn==null ? SettingsHub.action() : SettingsHub.checked(entry.defaultOn);
    });
    static int scenarios;
    static final BaseFragment owner = new BaseFragment();
    static boolean current=true;
    static int refreshes;
    static void open(SettingsRegistry entry) {
        owner.dialog=null;
        IllgramFeatureSettings.open(owner,entry,true,()->refreshes++,()->current);
    }
    static void toggle(SettingsRegistry entry,boolean enable) {
        int before=refreshes;
        open(entry);
        switch(entry) {
            case B8_MENU:
                if(enable) owner.dialog.save.click(null,0);
                else owner.finishChoice(1);
                break;
            case B8_DOUBLE:
                owner.dialog.choose.click(null,enable ? 4 : 6);
                assert IllgramFeatures.value("double",-1)==4;
                break;
            case B8_SIZE: case B8_RADIUS: case B8_DENSITY:
                RadioGroup group=(RadioGroup)owner.dialog.list.rows.get(1);
                group.check(((RadioButton)group.rows.get(enable ? 2 : 0)).getId());
                assert (IllgramAppearance.last!=0)==enable;
                owner.dialog.save.click(null,0);
                break;
            case B8_BACKUP:
                // 实际弹窗和选择器另由 test_b8_settings 和 test_b8_backup 走完整回调。
                assert refreshes==before && IllgramFeatures.on("backup")!=enable;
                IllgramBackup.confirm.run();
                IllgramBackup.confirm=null;
                break;
        }
        assert refreshes==before+1 : entry;
        assert IllgramFeatures.on(entry.featureKey)==enable : entry;
    }
    static void cancelAndSwitchAccount() {
        open(SettingsRegistry.B8_MENU);
        assert owner.dialog.save!=null;
        assert !IllgramFeatures.on("menu") && refreshes==0 : "menu enabled before save";
        open(SettingsRegistry.B8_MENU);
        ((LinearLayout)owner.dialog.list.rows.get(1)).rows.get(0).click();
        current=false;
        owner.dialog.save.click(null,0);
        assert !IllgramFeatures.on("menu") && refreshes==0;
        assert IllgramFeatures.value("menu_hidden",-1)==-1;
        for(SettingsRegistry entry:added) {
            open(entry);
            assert owner.dialog==null && !IllgramFeatures.on(entry.featureKey);
        }
        current=true;
    }
    static void editMenu() {
        SettingsRegistry menu=SettingsRegistry.B8_MENU;
        int before=refreshes;
        open(menu);
        owner.finishChoice(-1);
        assert AndroidUtilities.queue.isEmpty() && refreshes==before;
        open(menu);
        Runnable first=()->{assert owner.dialog==null;};
        AndroidUtilities.runOnUIThread(first);
        owner.finishChoice(0);
        assert owner.dialog==null && AndroidUtilities.queue.size()==2;
        assert AndroidUtilities.queue.peek()==first : "设置回调插队";
        AndroidUtilities.queue.remove().run();
        assert AndroidUtilities.queue.size()==1;
        AndroidUtilities.queue.remove().run();
        assert owner.dialog!=null && owner.dialog.save!=null;
        ((LinearLayout)owner.dialog.list.rows.get(0)).rows.get(0).click();
        owner.dialog.save.click(owner.dialog,0);
        assert refreshes==before+1 && IllgramFeatures.value("menu_hidden",0)!=0;
        open(menu);
        owner.finishChoice(0);
        current=false;
        AndroidUtilities.queue.remove().run();
        assert owner.dialog==null;
        current=true;
        open(menu);
        owner.finishChoice(0);
        open(SettingsRegistry.B8_DOUBLE);
        AlertDialog.Builder other=owner.dialog;
        AndroidUtilities.queue.remove().run();
        assert owner.dialog==other && Toast.messages.isEmpty();
        open(menu);
        owner.finishChoice(0);
        owner.reject=true;
        AndroidUtilities.queue.remove().run();
        assert Toast.messages.size()==1 && owner.dialog==null;
        open(menu);
        assert Toast.messages.size()==2 && owner.dialog==null;
        owner.reject=false;
        owner.intercept=true;
        open(menu);
        assert !owner.intercepted.isShowing() && owner.dialog==null && Toast.messages.size()==3
            : "宿主接管的选择框没有清理";
        owner.intercept=false;
        open(menu);
        owner.finishChoice(0);
        owner.intercept=true;
        owner.replacement=other;
        other.showing=false;
        AndroidUtilities.queue.remove().run();
        assert !owner.intercepted.isShowing() && owner.dialog==other && Toast.messages.size()==4
            : "编辑器打开失败时误清理了其他弹窗";
        owner.intercept=false;
        assert refreshes==before+1 && IllgramFeatures.on("menu");
    }
    static void verify(boolean enabled, SettingsRegistry except) {
        Map<SettingsRegistry,Boolean> rows = new EnumMap<>(SettingsRegistry.class);
        for (SettingsHub.Row row : live.rows("")) {
            if (row.item.featureKey == null) continue;
            assert rows.put(row.item,row.state.checked)==null : row.item;
        }
        assert rows.size()==added.size();
        for (SettingsRegistry entry : added) {
            boolean expected = enabled && entry!=except;
            assert rows.get(entry)==expected : entry;
            assert IllgramFeatures.on(entry.featureKey)==expected : entry;
            assert entry.key.equals("on."+entry.featureKey);
            assert entry.behaviorTest.startsWith("scripts/tests/test_b8_");
            assert entry.dependency().isEmpty();
            for (boolean zh : new boolean[]{true,false}) {
                int found=0;
                for (SettingsHub.Row match : live.rows(entry.title(zh))) {
                    if (match.item==entry) {
                        assert match.state.checked==expected;
                        found++;
                    }
                }
                assert found==1 : entry;
            }
        }
        scenarios++;
    }
    public static void main(String[] args) {
        ApplicationLoader.applicationContext=new Context();
        Set<String> keys = new HashSet<>();
        for (SettingsRegistry entry : SettingsRegistry.values()) {
            if (entry.featureKey==null) continue;
            assert keys.add(entry.featureKey);
            boolean initial = Set.of("recipient", "servicetime", "recent", "keepphotos", "keepburned", "screenshots", "resend").contains(entry.featureKey);
            assert entry.defaultOn == initial : entry;
            assert IllgramFeatures.on(entry.featureKey) == initial : entry;
            added.add(entry);
        }
        // 从真实首次状态出发，先明确关闭三个显示项，再跑原全关、全开和逐项反转矩阵。
        for (SettingsRegistry entry : added) {
            if (entry.defaultOn) IllgramFeatures.enable(entry.featureKey,false);
        }
        assert keys.containsAll(Set.of("menu","double","voice","sticker","fold","quality","size","density","radius","backup"));
        verify(false,null);
        cancelAndSwitchAccount();
        for (SettingsRegistry entry : added) toggle(entry,true);
        verify(true,null);
        editMenu();
        for (SettingsRegistry entry : added) {
            toggle(entry,false);
            verify(true,entry);
            toggle(entry,true);
        }
        for (SettingsRegistry entry : added) toggle(entry,false);
        verify(false,null);
        assert AndroidUtilities.queue.isEmpty();
        assert scenarios==added.size()+3;
    }
}
"""
