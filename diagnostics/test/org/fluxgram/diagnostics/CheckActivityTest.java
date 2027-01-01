// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import javax.net.ssl.HttpsURLConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.util.ReflectionHelpers;

/** No network worker. Only synthetic results and stale dialog callbacks are exercised. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=34)
public final class CheckActivityTest {
  private ActivityController<CheckActivity> controller;
  private View root;

  @Before public void start() {
    controller=Robolectric.buildActivity(CheckActivity.class).setup();
    // Fail closed even if a stale click unexpectedly passes the production guard.
    ExecutorService worker=ReflectionHelpers.getField(controller.get(),"worker");
    worker.shutdownNow();
    assertTrue(worker.isShutdown());
    root=controller.get().findViewById(android.R.id.content);
  }
  @After public void finish() {
    controller.pause().stop().destroy();
  }
  private Probe.Result response(Probe.Outcome outcome) {
    Probe.Result r=new Probe.Result(Probe.Site.ROUTER).end(outcome);
    r.status=200;
    r.cipher="TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256";
    return r;
  }
  private void display(List<String> ids) {
    controller.get().display(response(Probe.Outcome.READY),ids);
  }
  private TextView find(View v,String text) {
    if (v.getVisibility()!=View.VISIBLE) return null;
    if (v instanceof TextView && text.contentEquals(((TextView)v).getText())) return (TextView)v;
    if (v instanceof ViewGroup) {
      ViewGroup group=(ViewGroup)v;
      for (int i=0;i<group.getChildCount();i++) {
        TextView match=find(group.getChildAt(i),text);
        if (match!=null) return match;
      }
    }
    return null;
  }
  private TextView shown(String text) {
    TextView v=find(root,text);
    assertNotNull(text,v);
    return v;
  }
  private EditText search() {
    int id=shown("本地筛选模型 ID").getLabelFor();
    assertNotEquals(View.NO_ID,id);
    return root.findViewById(id);
  }

  private AlertDialog ask(Probe.Site site) {
    assertTrue(shown(site.label).performClick());
    shadowOf(Looper.getMainLooper()).idle();
    AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(dialog);
    assertTrue(dialog.isShowing());
    return dialog;
  }
  private void replayExpiredClick(View expired) {
    assertTrue(expired.performClick());
    shadowOf(Looper.getMainLooper()).idle();
    shown("尚未请求");
    assertNull(find(root,"停止本次检查"));
    for (Probe.Site site:Probe.Site.values()) assertTrue(shown(site.label).isEnabled());
  }
  @Test public void cancelInvalidatesConfirmationEvenWhenAnotherPromptIsOpen() {
    AlertDialog first=ask(Probe.Site.ROUTER);
    View expired=first.getButton(DialogInterface.BUTTON_POSITIVE);
    first.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
    shadowOf(Looper.getMainLooper()).idle();
    assertFalse(first.isShowing());
    replayExpiredClick(expired);
    AlertDialog second=ask(Probe.Site.TELEGRAM);
    assertNotSame(first,second);
    replayExpiredClick(expired);
    assertTrue(second.isShowing());
    second.cancel();
    shadowOf(Looper.getMainLooper()).idle();
  }
  @Test public void backgroundDismissesPromptAndResumeDoesNotRestoreItsConsent() {
    AlertDialog first=ask(Probe.Site.OPENAI);
    View expired=first.getButton(DialogInterface.BUTTON_POSITIVE);
    controller.pause().stop().restart().start().resume();
    shadowOf(Looper.getMainLooper()).idle();
    assertFalse(first.isShowing());
    replayExpiredClick(expired);
    AlertDialog fresh=ask(Probe.Site.OPENAI);
    assertNotSame(first,fresh);
    fresh.cancel();
    shadowOf(Looper.getMainLooper()).idle();
  }
  @Test public void detachedClearCannotEraseReplacementCatalog() {
    display(Collections.singletonList("old-model"));
    TextView staleClear=shown("清除结果");
    display(Collections.singletonList("new-model"));
    assertTrue(staleClear.performClick());
    shown("new-model");
    assertNull(find(root,"old-model"));
    shown("清除结果").performClick();
    shown("结果已清除");
    controller.pause().stop().restart().start().resume();
    shown("结果已清除");
  }

  private Probe pending() {
    Probe request=new Probe(new Probe.Link() {
      public boolean resolve(URL ignored) { throw new AssertionError("Unexpected DNS"); }
      public HttpsURLConnection open(URL ignored) { throw new AssertionError("Unexpected connection"); }
    });
    ReflectionHelpers.setField(controller.get(),"active",request);
    return request;
  }
  @Test public void lateCompletionCannotReplaceNewerPendingOrFinishedCheck() {
    CheckActivity activity=controller.get();
    Probe old=pending();
    controller.pause().stop().restart().start().resume();
    assertTrue(ReflectionHelpers.<Boolean>getField(old,"cancelled"));
    assertNull(ReflectionHelpers.getField(activity,"active"));
    Probe current=pending();
    Probe.Result late=response(Probe.Outcome.READY);
    activity.complete(old,late,Collections.singletonList("old-model"));
    assertSame(current,ReflectionHelpers.getField(activity,"active"));
    shown("检查已停止，已发出的请求无法撤回。");
    Probe.Result fresh=response(Probe.Outcome.READY);
    activity.complete(current,fresh,Collections.singletonList("new-model"));
    assertNull(ReflectionHelpers.getField(activity,"active"));
    shown("new-model");
    activity.complete(old,late,Collections.singletonList("old-model"));
    shown("new-model");
    assertNull(find(root,"old-model"));
  }
  @Test public void certificatePathFailureShowsSpecificAdviceAndClearsTheCatalog() {
    display(Collections.singletonList("old-model"));
    Probe.Result failed=new Probe.Result(Probe.Site.ROUTER).end(Probe.Outcome.TLS_FAILED);
    failed.tlsReason=Probe.TlsReason.CERT_PATH;
    controller.get().display(failed,Collections.emptyList());
    shown("证书链验证失败，已停止。请检查设备日期和网络环境。");
    assertNull(find(root,"old-model"));
    assertNull(find(root,"本地筛选模型 ID"));
  }
  @Test public void failedReadsKeepHandshakeAndHttpSeparateFromCatalogAvailability() {
    Probe.Result failed=response(Probe.Outcome.TLS_FAILED);
    failed.tlsReason=Probe.TlsReason.OTHER;
    controller.get().display(failed,Collections.singletonList("incomplete"));
    shown("本机 DNS 未确认  ·  TLS 握手已完成  ·  HTTP 200");
    shown("收到响应后发生 TLS 错误，未确认目录读取完成。");
    assertNull(find(root,"incomplete"));
    controller.get().display(response(Probe.Outcome.NETWORK_FAILED),Collections.emptyList());
    shown("收到响应后发生错误，未确认目录读取完成。");
    controller.get().display(response(Probe.Outcome.TIMEOUT),Collections.emptyList());
    shown("收到响应后超时，未确认目录读取完成。");
  }
  @Test public void invalidHttpOrUnnegotiatedTlsNeverDisplaysSuccessOrCatalog() {
    for (int code:new int[]{-1,0,99,600}) {
      Probe.Result r=response(Probe.Outcome.READY);
      r.status=code;
      controller.get().display(r,Collections.singletonList("unverified"));
      shown("本机 DNS 未确认  ·  TLS 握手未确认  ·  "+(code==0?"HTTP 未确认":"HTTP 状态码无效"));
      shown("未完成检查，无法确认服务可用。");
      assertNull(find(root,"本地筛选模型 ID"));
    }
    for (String cipher:new String[]{null,""," ","SSL_NULL_WITH_NULL_NULL",
        "TLS_EMPTY_RENEGOTIATION_INFO_SCSV","TLS_UNKNOWN"}) {
      Probe.Result r=response(Probe.Outcome.READY);
      r.cipher=cipher;
      controller.get().display(r,Collections.singletonList("unverified"));
      shown("本机 DNS 未确认  ·  TLS 握手未确认  ·  HTTP 200");
      shown("未完成检查，无法确认服务可用。");
      assertNull(find(root,"本地筛选模型 ID"));
    }
  }
  @Test public void recreationRetainsOnlyTheNoticeForStoppedOrClearedChecks() {
    Probe req=pending();
    controller.recreate();
    root=controller.get().findViewById(android.R.id.content);
    assertTrue(ReflectionHelpers.<Boolean>getField(req,"cancelled"));
    shown("检查已停止，已发出的请求无法撤回。");
    display(Collections.singletonList("example-model"));
    search().setText("example");
    controller.recreate();
    root=controller.get().findViewById(android.R.id.content);
    shown("结果已清除");
    assertNull(find(root,"本地筛选模型 ID"));
    assertNull(find(root,"example-model"));
  }

  @Test public void largeCatalogFiltersAllPagesAndResetsSelection() {
    List<String> ids=new ArrayList<>();
    for (int i=0;i<2048;i++) ids.add("Vendor/Model-"+i);
    display(ids);
    assertFalse(shown("上一页").isEnabled());
    shown("Vendor/Model-11");
    assertNull(find(root,"Vendor/Model-12"));
    shown("下一页").performClick();
    shown("Vendor/Model-12").performClick();
    shown("完整模型 ID\nVendor/Model-12");
    EditText query=search();
    query.setText("  MODEL-2047 ");
    assertNull(find(root,"完整模型 ID\nVendor/Model-12"));
    assertNull(find(root,"下一页"));
    shown("Vendor/Model-2047");
    query.setText("absent");
    shown("没有匹配的模型，请更换关键词。");
    assertNull(find(root,"Vendor/Model-2047"));
    shown("清空筛选").performClick();
    shown("Vendor/Model-0");
    assertFalse(shown("上一页").isEnabled());
    shown("清除结果").performClick();
    shown("结果已清除");
    assertNull(find(root,"本地筛选模型 ID"));
  }

  @Test public void lastPartialPageAndStopDiscardVisibleResults() {
    List<String> ids=new ArrayList<>();
    for (int i=0;i<13;i++) ids.add("sample-"+i);
    display(ids);
    shown("下一页").performClick();
    assertFalse(shown("下一页").isEnabled());
    shown("sample-12");
    assertNull(find(root,"sample-11"));
    shown("上一页").performClick();
    shown("sample-0");
    search().setText("sample-5");
    controller.pause().stop().restart().start().resume();
    shown("结果已清除");
    assertNull(find(root,"本地筛选模型 ID"));
    assertNull(find(root,"sample-5"));
  }

  @Test @Config(qualifiers="zh-rCN-w320dp-h590dp-night-mdpi")
  public void darkNarrowScreenKeepsLongIdAndAccessibleLocalSearch() {
    String id=String.join("",Collections.nCopies(128,"x"));
    display(Collections.singletonList(id));
    EditText query=search();
    assertFalse(query.isSaveEnabled());
    assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO,query.getImportantForAutofill());
    assertTrue(shown("本地筛选模型 ID").isAccessibilityHeading());
    GradientDrawable card=(GradientDrawable)((View)query.getParent()).getBackground();
    assertEquals(0xff1b2b38,card.getColor().getDefaultColor());
    TextView row=shown(id);
    assertEquals(0xff8bd3ff,row.getCurrentTextColor());
    assertNull(row.getEllipsize());
    assertTrue(row.getMaxLines()!=1);
    row.performClick();
    assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE,
        shown("完整模型 ID\n"+id).getAccessibilityLiveRegion());
  }
}
