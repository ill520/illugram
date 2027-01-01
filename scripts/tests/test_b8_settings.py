# SPDX-License-Identifier: GPL-2.0-or-later
"""在固定宿主上检查增强设置接线和系统文件选择器返回顺序。"""
from pathlib import Path
import runpy
import tempfile
import unittest

from b8_sources import added_java, compile_run, PACKAGE
from test_b8_backup import STUBS as BACKUP_STUBS


class FeatureSettingsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        if "b8-settings" not in layers["CORE"]:
            layers["CORE"] += ("b8-settings",)
        cls.home, cls.hub = tools["patched_sources"](
            PACKAGE + "SettingsActivity.java",
            "TMessagesProj/src/main/java/it/belloworld/mercurygram/ui/MercurygramSettingsActivity.java")

    def test_visibility_and_click(self):
        read, click = self.hub.split("private void onClick(UItem", 1)
        self.assertIn("if (entry.featureKey != null) return checked(IllgramFeatures.on(entry.featureKey));", read)
        self.assertIn("return sameOwner(getParentActivity());", read)
        self.assertLess(click.index("!sameOwner(getParentActivity())"), click.index("IllgramFeatureSettings.open("))
        self.assertLess(click.index("if (read(entry) == null) return;"), click.index("IllgramFeatureSettings.open("))
        self.assertIn("IllgramFeatureSettings.open(this, entry, chinese(), this::refreshList, this::featureOwner)", click)
        for key in ("MENU", "DOUBLE", "VOICE", "STICKER", "FOLD", "QUALITY", "SIZE", "DENSITY", "RADIUS", "BACKUP"):
            self.assertIn("case B8_" + key + ":", self.home)

    def test_picker_result_owner_and_resume(self):
        callback = self.hub.split("public void onActivityResultFragment(", 1)[1].split("private SettingsHub.State read", 1)[0]
        resume = self.hub.split("public void onResume() {", 1)[1].split("PrivateRecalls.observe", 1)[0]
        destroy = self.hub.split("public void onFragmentDestroy() {", 1)[1].split("PrivateRecalls.detach", 1)[0]
        java = (FIXTURE.replace("CALLBACK", callback).replace("RESUME", resume).replace("DESTROY", destroy))
        with tempfile.TemporaryDirectory() as folder:
            compile_run(folder, {"Proof.java": java}, "Proof")

    def test_backup_switch_waits_for_explicit_choice(self):
        with tempfile.TemporaryDirectory() as folder:
            # 仅截取设置入口的备份分支，迁移对话框和偏好逻辑使用完整补丁。
            source = added_java(folder, "settings", "IllgramFeatureSettings")
            opening = source[source.index("public static void open("):source.index("case B8_MENU:")]
            backup = source[source.index("case B8_BACKUP:"):source.index("private static AlertDialog.Builder newMenu")]
            files = {**BACKUP_STUBS, "Transfer.java": TRANSFER.replace("OPEN_BACKUP", opening + backup)}
            for name in ("IllgramFeatures", "IllgramBackup", "IllgramBackupFormat"):
                layer = "base" if name == "IllgramFeatures" else "backup"
                files[name + ".java"] = added_java(folder, layer, name)
            compile_run(folder, files, "org.telegram.ui.Transfer")

    def test_each_choice_is_guarded(self):
        with tempfile.TemporaryDirectory() as folder:
            src = added_java(folder, "settings", "IllgramFeatureSettings")
        self.assertIn("if (key == null || !current.getAsBoolean()) return;", src)
        self.assertEqual(src.count("IllgramMenuOptions.show(owner, zh, current, saved)"), 2)
        self.assertIn("IllgramBackup.show(owner, zh, refreshed, current)", src)
        self.assertIn("IllgramAppearance.preview(context, key, values[index])", src)
        self.assertIn("IllgramFeatures.choose(key, index)", src)
        self.assertIn("IllgramFeatures.enable(key, !enabled)", src)
        self.assertIn('{"回应", "回复", "复制", "编辑", "翻译", "无动作", "恢复原版"}', src)


TRANSFER = """
package org.telegram.ui;
import java.util.function.BooleanSupplier;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.AlertDialog;

class Transfer {
    enum SettingsRegistry { B8_BACKUP; final String featureKey="backup"; }
    OPEN_BACKUP
    static int refreshes;
    static boolean current=true;
    static BaseFragment open(boolean zh) {
        BaseFragment owner=new BaseFragment();
        open(owner, SettingsRegistry.B8_BACKUP, zh, ()->refreshes++, ()->current);
        assert owner.dialog!=null && owner.dialog.cancelText.equals(zh ? "取消" : "Cancel");
        String[] labels=zh ? new String[]{"导出设置","导入设置","关闭迁移功能"}
                           : new String[]{"Export settings","Import settings","Turn off transfers"};
        assert java.util.Arrays.equals(owner.dialog.labels,
            java.util.Arrays.copyOf(labels,IllgramFeatures.on("backup")?3:2));
        return owner;
    }
    public static void main(String[] args) {
        var prefs=ApplicationLoader.applicationContext.prefs;
        for (boolean zh : new boolean[]{true,false}) {
            for (boolean initial : new boolean[]{false,true}) {
                IllgramFeatures.enable("backup",initial);
                int writes=prefs.applies, before=refreshes;
                for (String exit : new String[]{"cancel","back","outside"}) {
                    BaseFragment owner=open(zh);
                    AlertDialog dialog=owner.dialog;
                    if (exit.equals("cancel") && dialog.negative!=null) dialog.negative.click(dialog,-2);
                    // 返回和点外部只关闭对话框，不触发任何条目回调。
                    owner.finishDismiss();
                    org.telegram.messenger.Utilities.drainUI();
                    assert IllgramFeatures.on("backup")==initial : exit+" changed backup from "+initial;
                    assert prefs.applies==writes && refreshes==before && owner.picker==null;
                }
                BaseFragment stale=open(zh);
                current=false;
                stale.choose(0);
                current=true;
                assert prefs.applies==writes && refreshes==before && stale.picker==null;
                stale=open(zh);
                stale.account++;
                stale.choose(1);
                assert prefs.applies==writes && refreshes==before && stale.picker==null;
                BaseFragment failed=open(zh);
                failed.pickerUnavailable=true;
                android.widget.Toast.text=null;
                failed.choose(0);
                assert failed.launches==1 && android.widget.Toast.text.contains(zh?"文件选择器":"Files app");
                assert prefs.applies==writes && refreshes==before && failed.picker==null;
                assert IllgramFeatures.on("backup")==initial;
            }
            for (int index : new int[]{0,1}) {
                IllgramFeatures.enable("backup",false);
                int writes=prefs.applies, before=refreshes;
                BaseFragment owner=open(zh);
                assert !IllgramFeatures.on("backup") && writes==prefs.applies && refreshes==before;
                owner.dialog.items.click(owner.dialog,index);
                assert owner.launches==0 && !IllgramFeatures.on("backup");
                owner.finishDismiss();
                assert owner.launches==0 && !IllgramFeatures.on("backup");
                org.telegram.messenger.Utilities.drainUI();
                assert owner.launches==1;
                assert owner.picker.action.equals(index==0 ? "create" : "open");
                assert IllgramFeatures.on("backup") && prefs.applies==writes+1 && refreshes==before+1;
                assert IllgramBackup.accepts(owner,owner.request);
                BaseFragment off=open(zh);
                off.choose(2);
                assert off.picker==null && !IllgramFeatures.on("backup");
                assert prefs.applies==writes+2 && refreshes==before+2;
                assert !IllgramBackup.accepts(owner,owner.request);
            }
        }
    }
}
"""


FIXTURE = """
import java.util.function.BooleanSupplier;
class android { static class content { static class Intent {} } }
class Screen {
    int other;
    boolean paused;
    public void onActivityResultFragment(int request, int code, android.content.Intent d) { other++; }
    public void onResume() { paused = false; }
}
class IllgramBackup {
    static boolean accepts(Proof p, int id) { return id==7; }
    static boolean result(Proof p,int id,int code,android.content.Intent d,boolean zh,Runnable refresh,BooleanSupplier ok) {
        if(ok.getAsBoolean()) refresh.run();
        return true;
    }
}
class Proof extends Screen {
    int refreshed;
    boolean owner=true;
    Runnable pendingFeatureResult;
    boolean chinese(){return true;}
    boolean isPaused(){return paused;}
    boolean featureOwner(){return owner && !paused;}
    void refreshList(){refreshed++;}
    public void onActivityResultFragment(CALLBACK
    public void onResume(){RESUME}
    public void onFragmentDestroy(){DESTROY}
    public static void main(String[] args) {
        Proof p=new Proof();
        p.onActivityResultFragment(9,0,null);
        assert p.other==1 && p.refreshed==0;
        p.paused=true;
        p.onActivityResultFragment(7,1,null);
        assert p.pendingFeatureResult!=null && p.refreshed==0;
        p.onResume(); p.onResume();
        assert p.pendingFeatureResult==null && p.refreshed==1;
        p.paused=true; p.onActivityResultFragment(7,1,null); p.owner=false;
        p.onResume(); assert p.refreshed==1;
        p.owner=true; p.onActivityResultFragment(7,1,null);
        assert p.refreshed==2 && p.other==1;
        p.paused=true; p.onActivityResultFragment(7,1,null); p.onFragmentDestroy();
        assert p.pendingFeatureResult==null;
    }
}
"""
