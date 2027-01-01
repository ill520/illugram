// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import android.app.Activity;
import android.os.SystemClock;
import android.text.InputFilter;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import org.fluxgram.core.Desk;

/** Account picker lives in the sample screen. Imported chats never enter this class. */
final class AgentConsole {
  private final PanelKit ui;
  private final AgentSession session;
  private final Desk desk;
  private final Runnable changed;
  AgentConsole(Activity a, Desk desk, long owner, String account, boolean dark, ExecutorService worker,
      Runnable changed) {
    this(a,desk,owner,account,dark,worker,changed,new PrivateVault(a));
  }
  AgentConsole(Activity a, Desk desk, long owner, String account, boolean dark, ExecutorService worker,
      Runnable changed, PrivateVault vault) {
    this.desk = desk;
    this.changed = changed;
    session = new AgentSession(desk,owner);
    ui = new PanelKit(a,owner,account,dark,worker,vault,this::home,session::close);
  }
  void dismiss() { ui.dismiss(); }

  void home() {
    session.revoke();
    ui.page("助手控制台");
    ui.text("离线演练  ·  本机规则\n仅使用示例账号。模型、外部插件和 Telegram 均未连接。");
    ui.button("新建单项计划", this::compose);
    ui.button("查看本次操作记录", () -> {
      ui.page("操作记录");
      ui.text("仅本次打开期间保留最近 25 个事件。关闭后清除，记录不含消息正文。");
      java.util.List<String> steps = session.replay();
      if (!steps.isEmpty()) ui.button("回放最近计划", () -> replay(steps,0));
      ui.text(session.audit());
    });
    ui.text("仅存本机  ·  按账号分开");
    ui.button("代理配置", () -> ProxyPanel.show(ui));
    ui.button("模型配置", () -> ModelPanel.show(ui));
    ui.button("插件权限", () -> PluginPanel.show(ui));
    ui.button("我的本地归档", this::archive);
  }

  private void replay(java.util.List<String> steps,int i) {
    ui.page("演练回放  " + (i+1) + " / " + steps.size());
    ui.text("只回看步骤，不显示正文，不会重新执行。");
    ui.text(steps.get(i));
    if (i+1 < steps.size()) ui.button("下一步", () -> replay(steps,i+1));
    if (i > 0) ui.button("上一步", () -> replay(steps,i-1));
    ui.button("结束回放", this::home);
  }

  private void compose() {
    session.revoke();
    ui.page("单项计划");
    ui.text("选择一项操作。读取、搜索和草稿在本机完成。其余操作仅模拟结果。");
    for (AgentSession.Tool choice : AgentSession.Tool.values())
      ui.button(choice.label, () -> edit(choice));
  }

  private void edit(AgentSession.Tool action) {
    ui.page(action.label);
    ArrayList<Desk.Chat> options = new ArrayList<>();
    ArrayList<String> names = new ArrayList<>();
    for (Desk.Chat c : desk.chats()) {
      if (!session.allowed(c,action)) continue;
      options.add(c);
      if (action.personal()) break;
      names.add(c.title + "  ·  " + c.dialog + "  ·  消息 " + c.message);
    }
    if (options.isEmpty()) {
      ui.text(action == AgentSession.Tool.READ || action == AgentSession.Tool.SEARCH
          ? "没有可用预览。请返回「权限」为相应聊天选择「只读」即可。"
          : "没有符合条件的目标。请返回「权限」为相应聊天选择「需审批」。私信须为个人聊天，已有草稿不会覆盖。");
      ui.button("换一个操作", this::compose);
      return;
    }
    Spinner target = action.personal() ? null : ui.choose("目标聊天", names.toArray(new String[0]));
    String hint;
    switch(action) {
      case SEARCH: hint = "预览中的关键词"; break;
      case JOIN: hint = "单个公开地址，如 @sample_group"; break;
      case BIO: hint = "示例简介，最多 70 个字符"; break;
      default: hint = "输入本次内容";
    }
    EditText field = action == AgentSession.Tool.READ ? null : ui.input(hint,false,512);
    TextView error = ui.text("");
    error.setVisibility(View.GONE);
    error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    ui.button("预览计划", () -> {
      int idx = target == null ? 0 : target.getSelectedItemPosition();
      if (idx<0 || idx>=options.size()) return;
      try {
        review(session.prepare(options.get(idx),action,field == null ? "" : field.getText().toString(),
            SystemClock.elapsedRealtime()));
      } catch (IllegalArgumentException e) {
        error.setVisibility(View.VISIBLE);
        error.setText(e.getMessage());
      }
    });
    ui.button("换一个操作", this::compose);
  }

  private void review(AgentSession.Plan p) {
    ui.page("核对计划 #" + p.id);
    ui.text(p.summary());
    ui.text("仅授权这一项，仍需单独确认。从预览起两分钟后失效。关闭页面或撤销后不可执行。");
    Button grant = ui.button("仅授权这一次", () -> {
      if (!session.authorize(p,SystemClock.elapsedRealtime())) {
        ui.page("计划已失效");
        ui.text("计划已过期，或目标与权限已变化。未执行，请重新核对。")
            .setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.button("再建一个计划",this::compose);
        return;
      }
      ui.page("待确认 #" + p.id);
      ui.text(p.summary());
      ui.text("从预览起两分钟内有效。每个账号两次执行须间隔 3 秒。");
      String label = p.tool.simulated() ? "确认模拟一次" : "确认执行一次";
      Button confirm = ui.button(label, () -> {
        long now = SystemClock.elapsedRealtime();
        if (session.cooldownRemaining(now) > 0) return;
        String result = session.run(p,now);
        if (p.tool == AgentSession.Tool.DRAFT) changed.run();
        ui.page("本次结果");
        ui.text(result).setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if (session.hasFollowUp(p)) followUp(p);
        ui.button("再建一个计划",this::compose);
      });
      watchPlan(p, confirm, ui.button("撤销授权", this::home), true);
    });
    watchPlan(p, grant, ui.button("取消计划", this::home), false);
  }

  // Both approval steps share the original deadline. Never authorize or execute from a timer.
  private void watchPlan(AgentSession.Plan p, Button action, Button cancel, boolean confirmation) {
    String label = action.getText().toString();
    action.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    Runnable refresh = new Runnable() {
      @Override public void run() {
        long now = SystemClock.elapsedRealtime();
        long remaining = AgentSession.TTL - (now - p.created);
        if (remaining <= 0) {
          session.expire(p, now);
          action.setEnabled(false);
          action.setOnClickListener(null);
          action.setText("计划已过期，未执行。请新建计划");
          cancel.setText("返回助手控制台");
          return;
        }
        long wait = confirmation ? session.cooldownRemaining(now) : 0;
        action.setEnabled(wait == 0);
        action.setText(wait == 0 ? label : label + "（还需 " + ((wait + 999) / 1000) + " 秒）");
        action.postDelayed(this, wait == 0 ? remaining : Math.min(remaining, (wait - 1) % 1000 + 1));
      }
    };
    ui.releaseOnExit(() -> {
      action.removeCallbacks(refresh);
      action.setEnabled(false);
    });
    refresh.run();
  }

  private void followUp(AgentSession.Plan p) {
    if (p.tool == AgentSession.Tool.READ && ui.activity instanceof MainActivity) {
      ui.button("打开示例聊天", () -> {
        MainActivity activity = (MainActivity) ui.activity;
        Desk.Chat chat = session.takePreview(p,SystemClock.elapsedRealtime());
        if (chat != null && activity.hasConsole() && activity.open(chat,null)) {
          dismiss();
        } else {
          home();
          ui.toast("预览已失效，请重新读取。");
        }
      });
    } else if (p.tool.message()) {
      ui.text("如需保存到本机待办，请重新授权。草稿不会发送。");
      ui.button("转为待审批草稿", () -> {
        try {
          review(session.prepareDraft(p,SystemClock.elapsedRealtime()));
        } catch (IllegalArgumentException e) {
          home();
          ui.toast(e.getMessage());
        }
      });
    }
  }

  private void archive() {
    ui.page("我的本地归档");
    String slot = "archive-" + ui.owner;
    ui.text("范围  ·  仅此示例账号的一条本人笔记。不会同步或保存 Telegram 消息。移除会删除本机加密副本。");
    TextView status = ui.text("正在读取…");
    ui.read(slot, note -> {
      status.setText(note == null ? "尚无笔记" : "本人输入  ·  本机加密\n" + note);
      if (note == null) {
        final int limit = 2048;
        EditText own = ui.input("仅输入本人有权保留的内容",false,limit);
        // Reject an oversized edit as a whole. A clipped prefix could pass after trim().
        InputFilter[] existing = own.getFilters();
        InputFilter[] filters = new InputFilter[existing.length + 1];
        System.arraycopy(existing, 0, filters, 1, existing.length);
        filters[0] = (source,start,end,dest,from,to) -> {
          int remaining = limit - (dest.length() - (to - from));
          if (end - start <= remaining) return null;
          ui.toast("笔记最多 2048 个 UTF-16 单元，部分表情占两份。本次输入未添加，请缩短后重试。");
          return dest.subSequence(from,to);
        };
        own.setFilters(filters);
        ui.button("保存本人笔记", () -> {
          String value = own.getText().toString().trim();
          if (value.isEmpty() || own.length() > limit) { ui.toast("请输入 1 至 2048 个 UTF-16 单元的内容"); return; }
          ui.confirm("保存到本机？","确认这是本人的内容。仅授权保存这条笔记，可以随时删除。",
              () -> ui.save(slot,value,this::archive));
        });
      }
    }, () -> status.setText("记录不可读，仅可撤销并删除。"));
    ui.button("撤销并删除", () -> ui.confirm("删除本机笔记？","仅删除当前示例账号的本地归档，此操作不可恢复。",
        () -> ui.remove(slot,this::archive)));
  }
}
