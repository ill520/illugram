// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Layout;
import android.text.TextWatcher;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;

/** A different APK and UID from the offline app. No external input, binders or account access. */
public final class CheckActivity extends Activity {
  private static final int PAGE_SIZE=12;
  private static final String STOPPED="检查已停止，已发出的请求无法撤回。";
  private static final String CLEARED="结果已清除";
  private int blue=0xff146a9d, ink=0xff132c41, sub=0xff506678;
  private boolean dark;
  private final ExecutorService worker=Executors.newSingleThreadExecutor();
  private final Handler main=new Handler(Looper.getMainLooper());
  private final List<Button> sources=new ArrayList<>();
  private LinearLayout body,output;
  private ScrollView scroll;
  private AlertDialog confirm;
  private Probe active;
  private boolean stopped;
  private boolean showingResult;
  private String notice="尚未请求";
  private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
  private TextView label(LinearLayout parent,String value,int size,int color,boolean bold) {
    TextView t=new TextView(this);
    t.setText(value);
    t.setTextSize(size);
    t.setTextColor(color);
    if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setLineSpacing(dp(2),1f);
    t.setPadding(dp(18),dp(7),dp(18),dp(7));
    parent.addView(t,-1,-2);
    return t;
  }
  private Button button(LinearLayout parent,String caption,Runnable action) {
    Button b=new Button(this);
    b.setText(caption);
    b.setAllCaps(false);
    b.setMinHeight(dp(54));
    b.setTextSize(16);
    b.setTextColor(blue);
    b.setSingleLine(false);
    b.setEllipsize(null);
    b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
    b.setPadding(dp(18),dp(10),dp(18),dp(10));
    b.setBackgroundResource(android.R.drawable.list_selector_background);
    b.setOnClickListener(v->action.run());
    parent.addView(b,-1,-2);
    return b;
  }
  private LinearLayout card(LinearLayout parent) {
    LinearLayout p=new LinearLayout(this);
    p.setOrientation(LinearLayout.VERTICAL);
    GradientDrawable bg=new GradientDrawable();
    bg.setColor(dark?0xff1b2b38:Color.WHITE);
    bg.setCornerRadius(dp(14));
    p.setBackground(bg);
    p.setPadding(0,dp(6),0,dp(6));
    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
    lp.setMargins(dp(12),dp(6),dp(12),dp(6));
    parent.addView(p,lp);
    return p;
  }
  @Override protected void onCreate(Bundle b) {
    dark=(getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
        ==Configuration.UI_MODE_NIGHT_YES;
    if (dark) {
      blue=0xff8bd3ff;
      ink=0xfff1f7fc;
      sub=0xffc0d1dd;
    }
    super.onCreate(b);
    LinearLayout outer=new LinearLayout(this);
    outer.setOrientation(LinearLayout.VERTICAL);
    outer.setBackgroundColor(dark?0xff182431:0xffeef3f7);
    TextView title=label(outer,"illugram   联网诊断",20,Color.WHITE,true);
    title.setPadding(dp(20),dp(16),dp(20),dp(16));
    title.setBackgroundColor(dark?0xff23415c:0xff206c9c);
    if (Build.VERSION.SDK_INT>=28) title.setAccessibilityHeading(true);
    outer.setOnApplyWindowInsetsListener((v,i)->{
      v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
          i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
      return i;
    });
    scroll=new ScrollView(this);
    body=new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    scroll.addView(body,-1,-2);
    outer.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
    label(body,"选择一个目标",16,blue,true).setPadding(dp(20),dp(20),dp(16),dp(4));
    label(body,"逐次确认后才会联网。仅发送不带凭据的 HTTPS 请求，不读取账号、聊天或密钥。",15,ink,false);
    LinearLayout endpoints=card(body);
    for (Probe.Site site:Probe.Site.values()) {
      if (!sources.isEmpty()) {
        View divider=new View(this);
        divider.setBackgroundColor(dark?0xff394d5c:0xffe2eaf0);
        endpoints.addView(divider,-1,dp(1));
      }
      sources.add(button(endpoints,site.label,()->ask(site)));
    }
    output=card(body);
    idle(b==null ? notice : b.getString("notice",notice));
    label(body,"0.7.0  ·  独立诊断版  ·  仅申请网络权限\n结果仅本次可见。公开模型可直接查看，其他接口仅检查访问状态。",13,sub,false);
    setContentView(outer);
  }

  private void idle(String detail) {
    showingResult=false;
    notice=detail;
    output.removeAllViews();
    label(output,detail,16,ink,true).setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    label(output,"连接服务会暴露出口 IP 和请求时间。官网可访问不代表 Telegram 客户端可用。",14,sub,false);
  }
  private void ask(Probe.Site site) {
    if (active!=null || stopped || confirm!=null) return;
    String purpose=site==Probe.Site.ROUTER?"只读取公开模型 ID，选中后仅在此显示。":
        site==Probe.Site.TELEGRAM?"只检查官方网页，不建立 Telegram 会话。":
        "只检查匿名访问状态，可能返回 401。不会尝试认证。";
    confirm=new AlertDialog.Builder(this).setTitle(site.label)
        .setMessage("GET  "+site.address+"\n\n"+purpose+"\n\n目标服务和网络中间方可能看到出口 IP、请求路径和时间。拒绝重定向，不附带聊天、Cookie 或密钥。")
        .setNegativeButton("取消",null)
        .setPositiveButton("仅检查一次",(d,i)->{
          if (d==confirm && confirm.isShowing() && !stopped && active==null) begin(site);
        }).create();
    confirm.setOnDismissListener(d->{ if (confirm==d) confirm=null; });
    confirm.show();
  }
  private void begin(Probe.Site site) {
    Probe req=new Probe();
    active=req;
    for (Button b:sources) b.setEnabled(false);
    output.removeAllViews();
    label(output,site.label+"  ·  正在检查",16,blue,true)
        .setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    button(output,"停止本次检查",()->stop(req,STOPPED));
    scroll.post(()->scroll.smoothScrollTo(0,output.getTop()));
    main.postDelayed(()->stop(req,"超过 25 秒，已停止检查。"),25000L);
    worker.execute(()->{
      Probe.Result report=req.run(site);
      List<String> ids=Collections.emptyList();
      if (report.outcome==Probe.Outcome.READY) {
        try { ids=Catalog.parse(report.payload); }
        catch (IOException | RuntimeException e) { report.end(Probe.Outcome.INVALID_CONTENT); }
        finally {
          if (report.payload!=null) Arrays.fill(report.payload,(byte)0);
          report.payload=null;
        }
      }
      List<String> parsed=ids;
      main.post(()->complete(req,report,parsed));
    });
  }
  void complete(Probe req,Probe.Result report,List<String> ids) {
    if (stopped || req==null || active!=req) return;
    reset();
    display(report,ids);
  }
  private void reset() {
    main.removeCallbacksAndMessages(null);
    active=null;
    for (Button b:sources) b.setEnabled(true);
  }
  private void stop(Probe req,String reason) {
    if (active!=req) return;
    req.cancel();
    reset();
    idle(reason);
  }
  private static boolean negotiated(String cipher) {
    if (cipher==null || cipher.isEmpty() || cipher.contains("_NULL_")
        || cipher.contains("_anon_") || cipher.endsWith("_SCSV")) return false;
    return Arrays.asList(HttpsURLConnection.getDefaultSSLSocketFactory()
        .getSupportedCipherSuites()).contains(cipher);
  }
  void display(Probe.Result r,List<String> ids) {
    showingResult=true;
    output.removeAllViews();
    label(output,r.site.label,16,ink,true);
    String dns=r.resolved?"DNS 已解析":"本机 DNS 未确认";
    boolean validStatus=r.status>=100 && r.status<=599;
    boolean handshake=validStatus && negotiated(r.cipher)
        && (r.tlsReason==Probe.TlsReason.NONE || r.tlsReason==Probe.TlsReason.OTHER);
    String tls=handshake?"TLS 握手已完成":"TLS 握手未确认";
    String http=validStatus?"HTTP "+r.status:r.status==0?"HTTP 未确认":"HTTP 状态码无效";
    label(output,dns+"  ·  "+tls+"  ·  "+http,14,sub,false);
    boolean catalogResponse=handshake && r.status==200 && r.site==Probe.Site.ROUTER;
    boolean success=handshake && r.status==200 && r.tlsReason==Probe.TlsReason.NONE;
    boolean catalog=success && r.site==Probe.Site.ROUTER && r.outcome==Probe.Outcome.READY;
    String unconfirmed="未完成检查，无法确认服务可用。";
    String message;
    switch(r.outcome) {
      case WEBSITE: message=success?"已收到网页响应头。未测试协议、登录和收发。":unconfirmed;break;
      case READY: message=catalog?"已读取 "+ids.size()+" 个公开模型":unconfirmed;break;
      case STATUS_ONLY: message=success?"收到响应，仅检查状态，未读取目录。":unconfirmed;break;
      case AUTH_REQUIRED: message="需要身份验证，未获取模型。";break;
      case REFUSED: message="访问被拒绝，未继续请求。";break;
      case LIMITED: message="收到 HTTP 429，未自动重试。";break;
      case NOT_MODIFIED: message="服务报告内容未修改，本次没有获取新内容。";break;
      case REDIRECT_BLOCKED: message="重定向已拦截，未访问新地址。";break;
      case TLS_FAILED:
        if (catalogResponse) {
          message="收到响应后发生 TLS 错误，未确认目录读取完成。";
          break;
        }
        String reason=r.tlsReason==Probe.TlsReason.NONE ? "TLS 错误" : r.tlsReason.label;
        message=reason+"，已停止。请检查设备日期和网络环境。";
        break;
      case TIMEOUT: message=catalogResponse?"收到响应后超时，未确认目录读取完成。":"检查超时。";break;
      case NETWORK_FAILED: message=catalogResponse?"收到响应后发生错误，未确认目录读取完成。":unconfirmed;break;
      case CANCELLED: message=STOPPED;break;
      case POLICY: message="当前环境不符合匿名请求条件，已停止。";break;
      case INVALID_CONTENT: case TOO_LARGE: message="响应格式或大小不符合要求，已丢弃。";break;
      default: message=unconfirmed;
    }
    TextView status=label(output,message,16,blue,true);
    status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    button(output,"清除结果",()->{
      if (!stopped && active==null && status.getParent()==output) idle(CLEARED);
    });
    if (catalog && !ids.isEmpty()) showCatalog(ids);
    scroll.post(()->scroll.smoothScrollTo(0,output.getTop()));
  }

  // Only page through the already validated response. No cursor or new request.
  private void showCatalog(List<String> ids) {
    TextView title=label(output,"本地筛选模型 ID",16,ink,true);
    if (Build.VERSION.SDK_INT>=28) title.setAccessibilityHeading(true);
    EditText query=new EditText(this);
    query.setId(View.generateViewId());
    title.setLabelFor(query.getId());
    query.setHint("输入厂商或模型名称");
    query.setHintTextColor(sub);
    query.setTextColor(ink);
    query.setSingleLine(true);
    query.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    query.setFilters(new InputFilter[]{new InputFilter.LengthFilter(128)});
    query.setSaveEnabled(false);
    if (Build.VERSION.SDK_INT>=26) {
      query.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
      query.setImeOptions(EditorInfo.IME_ACTION_DONE|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    }
    query.setMinimumHeight(dp(54));
    LinearLayout.LayoutParams field=new LinearLayout.LayoutParams(-1,-2);
    field.setMargins(dp(16),0,dp(16),0);
    output.addView(query,field);
    Button clear=button(output,"清空筛选",()->query.setText(""));
    label(output,"筛选和选择仅在本页显示，不会调用模型或授予助手权限。",14,sub,false);
    TextView summary=label(output,"",15,ink,true);
    summary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    LinearLayout nav=new LinearLayout(this);
    output.addView(nav,-1,-2);
    TextView selection=label(output,"",15,ink,false);
    selection.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    LinearLayout rows=new LinearLayout(this);
    rows.setOrientation(LinearLayout.VERTICAL);
    output.addView(rows,-1,-2);

    class Pages implements TextWatcher {
      final List<String> matches=new ArrayList<>();
      final Button prev=button(nav,"上一页",()->showPage(-1));
      final Button next=button(nav,"下一页",()->showPage(1));
      int start;
      Pages() {
        prev.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        next.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
      }
      public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
      public void afterTextChanged(Editable s) {}
      public void onTextChanged(CharSequence s,int a,int b,int c) {
        clear.setVisibility(s.length()==0?View.GONE:View.VISIBLE);
        String key=s.toString().trim().toLowerCase(Locale.ROOT);
        matches.clear();
        for (String id:ids) {
          if (key.isEmpty() || id.toLowerCase(Locale.ROOT).contains(key)) matches.add(id);
        }
        start=0;
        showPage(0);
      }
      void showPage(int delta) {
        int target=start+delta*PAGE_SIZE;
        if (target<0 || (target>0 && target>=matches.size())) return;
        start=target;
        int count=matches.size(), end=Math.min(start+PAGE_SIZE,count);
        summary.setText(count==0?"没有匹配的模型，请更换关键词。":
            "共 "+count+" 个匹配，显示第 "+(start+1)+" 至 "+end+" 个");
        nav.setVisibility(count>PAGE_SIZE?View.VISIBLE:View.GONE);
        prev.setEnabled(start>0);
        next.setEnabled(end<count);
        prev.setTextColor(prev.isEnabled()?blue:sub);
        next.setTextColor(next.isEnabled()?blue:sub);
        selection.setVisibility(View.GONE);
        selection.setText("");
        rows.removeAllViews();
        for (int i=start;i<end;i++) {
          String id=matches.get(i);
          Button row=button(rows,id,()->{
            selection.setVisibility(View.VISIBLE);
            selection.setText("完整模型 ID\n"+id);
            scroll.post(()->{
              if (selection.isAttachedToWindow()) scroll.smoothScrollTo(0,output.getTop()+selection.getTop());
            });
          });
          row.setTextDirection(View.TEXT_DIRECTION_LTR);
          row.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        }
      }
    }
    Pages pages=new Pages();
    query.addTextChangedListener(pages);
    pages.onTextChanged("",0,0,0);
  }
  @Override protected void onStart() { super.onStart(); stopped=false; }
  @Override protected void onSaveInstanceState(Bundle state) {
    // Preserve only the notice, never the result, filter, target or consent.
    state.putString("notice",active!=null?STOPPED:showingResult?CLEARED:notice);
    super.onSaveInstanceState(state);
  }
  @Override protected void onStop() {
    stopped=true;
    if(confirm!=null) { confirm.dismiss(); confirm=null; }
    if (active!=null) stop(active,STOPPED);
    else if (showingResult) idle(CLEARED);
    super.onStop();
  }
  @Override protected void onDestroy() {
    main.removeCallbacksAndMessages(null);
    worker.shutdownNow();
    super.onDestroy();
  }
}
