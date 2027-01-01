// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;
import android.content.pm.ServiceInfo;
import android.app.Activity;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.TextView;
import android.view.View;
import android.view.ViewGroup;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
@LooperMode(LooperMode.Mode.PAUSED)
public final class LocalToolTest {
  @Test public void manifestIsClosedAndAllBuiltInCountsMatch() {
    assertFalse(LocalTool.permitted(0,1,1));
    assertFalse(LocalTool.permitted(1,2,1));
    assertFalse(LocalTool.permitted(1,1,0));
    assertFalse(LocalTool.permitted(1,1,4));
    for (int i=1;i<=3;i++) {
      String text = LocalTool.example(i);
      LocalTool.Permit p = new LocalTool.Permit(i, 150);
      assertEquals(i,p.dispatch(150));
      assertTrue(p.accept(150,2,i,text.codePointCount(0,text.length()),true));
      assertFalse(p.accept(151,2,i,text.codePointCount(0,text.length()),true));
    }
  }
  @Test public void rejectForgedOrSameProcessOutputAndConsumeOnFailure() {
    for (int count : new int[]{-1,0,1,4,6,Integer.MAX_VALUE}) {
      LocalTool.Permit p = new LocalTool.Permit(2,0);
      p.dispatch(10);
      assertFalse(p.accept(11,2,2,count,true));
      assertFalse(p.accept(12,2,2,5,true));
    }
    for (int i=0;i<3;i++) {
      LocalTool.Permit p = new LocalTool.Permit(1,0);
      p.dispatch(1);
      assertFalse(p.accept(1,i==0 ? 1:2,i==1 ? 2:1,4,i!=2));
    }
  }
  @Test public void rejectReplayedCancelledPrematureOrLateReplies() {
    LocalTool.Permit p = new LocalTool.Permit(1,20);
    assertFalse(p.accept(21,2,1,4,true));
    assertEquals(0,p.dispatch(22));
    p = new LocalTool.Permit(1,20);
    p.close();
    assertEquals(0,p.dispatch(21));
    p = new LocalTool.Permit(1,20);
    assertEquals(1,p.dispatch(25));
    assertEquals(0,p.dispatch(26));
    assertFalse(p.accept(27,2,1,4,true));
    p = new LocalTool.Permit(1,20);
    assertEquals(0,p.dispatch(19));
    p = new LocalTool.Permit(1,20);
    p.dispatch(20);
    assertFalse(p.accept(15020,2,1,4,true));
  }
  @Test public void serviceMustBePrivateIsolatedEnabledAndPartOfThisApplication() {
    ServiceInfo s = new ServiceInfo();
    s.enabled=true;
    s.packageName="org.fluxgram.preview";
    s.name=SampleToolService.class.getName();
    assertFalse(PluginPanel.eligible(s));
    s.flags=ServiceInfo.FLAG_ISOLATED_PROCESS;
    assertTrue(PluginPanel.eligible(s));
    s.exported=true;
    assertFalse(PluginPanel.eligible(s));
    s.exported=false; s.enabled=false;
    assertFalse(PluginPanel.eligible(s));
    s.enabled=true; s.packageName="elsewhere";
    assertFalse(PluginPanel.eligible(s));
    s.packageName="org.fluxgram.preview"; s.name="different";
    assertFalse(PluginPanel.eligible(s));
  }

  private static <T extends View> T find(View v, Class<T> type, String text) {
    if (type.isInstance(v) && (text==null || (v instanceof TextView &&
        ((TextView)v).getText().toString().contains(text)))) return type.cast(v);
    if (v instanceof ViewGroup) {
      ViewGroup g=(ViewGroup)v;
      for (int i=0;i<g.getChildCount();i++) {
        T child=find(g.getChildAt(i),type,text);
        if (child!=null) return child;
      }
    }
    return null;
  }
  @Test public void cancelInvalidatesDetachedConfirmationAndMissingServiceHasNoFallback() {
    ExecutorService worker=Executors.newSingleThreadExecutor();
    try (org.robolectric.android.controller.ActivityController<Activity> controller =
             Robolectric.buildActivity(Activity.class).setup()) {
      Activity a=controller.get();
      PanelKit ui=new PanelKit(a,1,"工作",false,worker,new PrivateVault(a),()->{},()->{});
      PluginPanel.show(ui);
      View window=ui.dialog.getWindow().getDecorView();
      find(window,Spinner.class,null).setSelection(2);
      find(window,Button.class,"查看本次权限").performClick();
      Button old=find(window,Button.class,"仅允许并运行一次");
      assertNotNull(old);
      find(window,Button.class,"撤销请求").performClick();
      old.performClick();
      assertNotNull(find(window,Button.class,"查看本次权限"));
      find(window,Spinner.class,null).setSelection(1);
      find(window,Button.class,"查看本次权限").performClick();
      find(window,Button.class,"仅允许并运行一次").performClick();
      ShadowLooper.idleMainLooper();
      assertNotNull(find(window,TextView.class,"不会在主进程重试"));
      assertNull(find(window,TextView.class,"隔离运行完成"));
      ui.dismiss();
    } finally { worker.shutdownNow(); }
  }
}
