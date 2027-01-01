// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Guard;

/** UI-thread rehearsal only. No external commands, transport or restorable grants. */
final class AgentSession {
  static final long TTL = 120_000;
  enum Tool {
    READ("读取一条预览"), SEARCH("搜索当前预览"), DRAFT("保存待审批草稿"),
    REPLY("模拟回复私信"), SEND("模拟发送一条消息"), BIO("模拟修改个人简介"), JOIN("模拟加入公开群或频道");
    final String label;
    Tool(String label) { this.label = label; }
    boolean message() { return this == REPLY || this == SEND; }
    boolean simulated() { return message() || personal(); }
    boolean personal() { return this == BIO || this == JOIN; }
  }

  static final class Plan {
    final long id, created, revision, owner;
    final int slot;
    final Desk.Chat target;
    final Tool tool;
    final String account, content;
    final Guard.Level level;

    private Plan(long id, long time, Desk desk, Desk.Chat c, Tool tool, String content) {
      this.id = id;
      this.created = time;
      this.revision = desk.accessRevision();
      this.owner = c.owner;
      this.slot = c.slot;
      this.account = c.account;
      // Profile and membership simulations must not capture a random chat's text or identity.
      this.target = tool.personal() ? null : c;
      this.level = target == null ? null : desk.level(c);
      this.tool = tool;
      this.content = content;
    }

    String summary() {
      String where = tool == Tool.BIO ? "本人简介" : tool == Tool.JOIN ? content
          : target.title + "  ·  ID " + target.dialog
          + (tool == Tool.REPLY ? "  ·  回复消息 " : "  ·  当前消息 ") + target.message;
      String scope = tool.personal() ? "仅此账号，不读取聊天"
          : level == Guard.Level.REVIEW ? "需审批" : "只读";
      return "示例账号  " + account + "  ·  " + owner + "\n目标  " + where
          + "\n操作  " + tool.label + "\n权限  " + scope
          + (tool == Tool.JOIN || tool == Tool.READ ? "" :
              (tool == Tool.SEARCH ? "\n关键词\n" : "\n内容\n") + content)
          + (tool.simulated() ? "\n\n只记录模拟结果，不连接 Telegram。" :
             tool == Tool.DRAFT ? "\n\n写入本机待办，不发送。" : "\n\n仅在本机显示。");
    }
  }

  // Only fixed labels enter the event stream. Replay never holds a plan or takes a callback.
  private static final class Event {
    final long id;
    final String line;
    Event(Plan plan, String outcome) {
      id = plan.id;
      String label = "工作".equals(plan.account) ? "工作" : "个人".equals(plan.account) ? "个人" : "示例";
      line = "#" + id + "  ·  " + label + "  ·  " + plan.tool.label + "  ·  " + outcome;
    }
  }

  // A desk has one active console. A replacement cannot reuse its predecessor's grants.
  private static final class Window {
    final Map<Long,Long> times = new HashMap<>();
    Object ticket;
  }
  private static final Map<Desk,Window> windows = new WeakHashMap<>();
  private final Window window;
  private final Object ticket = new Object();
  private final Desk desk;
  private final long owner;
  private final List<Event> history = new ArrayList<>();
  private long sequence, lastCheck;
  private Plan current, completed;
  private boolean granted;

  AgentSession(Desk desk, long owner) {
    this.desk = desk;
    this.owner = owner;
    if (!windows.containsKey(desk)) windows.put(desk,new Window());
    window = windows.get(desk);
    window.ticket = ticket;
  }

  private void log(Plan p, String outcome) {
    if (history.size() == 25) history.remove(history.size() - 1);
    history.add(0, new Event(p,outcome));
  }
  String audit() {
    if (window.ticket != ticket || history.isEmpty()) return "本次没有操作。";
    StringBuilder b = new StringBuilder();
    for (Event event : history) b.append(event.line).append("\n\n");
    return b.toString().trim();
  }
  List<String> replay() {
    List<String> steps = new ArrayList<>();
    if (window.ticket != ticket) return steps;
    for (Event event : history) {
      if (event.id != sequence) break;
      steps.add(0, event.line);
    }
    return steps;
  }
  void close() {
    revoke();
    history.clear();
    if (window.ticket == ticket) window.ticket = null;
  }
  void revoke() {
    if (current != null) log(current, "已撤销");
    current = completed = null;
    granted = false;
  }
  boolean allowed(Desk.Chat c, Tool t) {
    if (window.ticket != ticket || c == null || t == null || owner != c.owner || !c.available
        || !desk.inActiveAccount(c)) return false;
    if (t.personal()) return true;
    if (c.message <= 0) return false;
    if (t == Tool.READ || t == Tool.SEARCH) return desk.enabled(c);
    return (t != Tool.REPLY || c.dialog > 0) && desk.writable(c)
        && desk.level(c) == Guard.Level.REVIEW
        && (t != Tool.DRAFT || (!desk.storageError() && desk.pending(c) == null && !desk.storageError()));
  }
  Plan prepare(Desk.Chat c, Tool tool, String content, long now) {
    revoke();
    if (now < 0 || !allowed(c, tool)) throw new IllegalArgumentException("目标或权限不符。写操作需要「需审批」，已有草稿不会被覆盖。");
    String raw = tool == Tool.READ || content == null ? "" : content;
    String value = raw.trim();
    if (tool != Tool.READ && (value.isEmpty() || raw.length() > 512
        || raw.matches("(?s).*[\\p{Cf}\\p{Cs}\\x00-\\x09\\x0B-\\x1F\\x7F-\\x9F].*")))
      throw new IllegalArgumentException("请输入 1 至 512 个字符，去掉隐藏控制符。");
    if (tool == Tool.JOIN && !value.matches("@[A-Za-z][A-Za-z0-9_]{4,31}"))
      throw new IllegalArgumentException("只演练一个公开地址，如 @sample_group。");
    if (tool == Tool.BIO && value.length() > 70) throw new IllegalArgumentException("演练简介限 70 个字符。");
    lastCheck = now;
    current = new Plan(++sequence, now, desk, c, tool, value);
    log(current, "待核对");
    return current;
  }

  private boolean valid(Plan p,long now) {
    if (window.ticket != ticket || p.owner != owner || p.revision != desk.accessRevision()
        || now < lastCheck || now - p.created >= TTL) return false;
    lastCheck = now;
    if (!p.tool.personal()) return allowed(p.target,p.tool) && p.level == desk.level(p.target);
    for (Desk.Chat c : desk.chats())
      if (c.slot == p.slot && p.account.equals(c.account) && allowed(c,p.tool)) return true;
    return false;
  }
  private void reject(Plan p, long now) {
    log(p, now >= p.created && now - p.created >= TTL ? "已过期" : "已拒绝");
    current = null;
    granted = false;
  }
  boolean expire(Plan p, long now) {
    if (p == null || p != current || now < p.created || now - p.created < TTL) return false;
    reject(p, now);
    return true;
  }
  boolean authorize(Plan p, long now) {
    if (p == null || p != current) return false;
    if (!valid(p,now)) { reject(p,now); return false; }
    if (granted) return false;
    granted = true;
    log(p, "仅授权本次");
    return true;
  }
  long cooldownRemaining(long now) {
    Long last = window.times.get(owner);
    if (last == null) return 0;
    return now < last ? 3000 : Math.max(0,3000 - (now - last));
  }

  String run(Plan p, long now) {
    if (p == null || p != current) return "已失效或已处理，未执行。";
    current = null; // Consume even on failure; never retry an uncertain operation.
    boolean permitted = granted;
    granted = false;
    if (!permitted || !valid(p,now)) {
      reject(p,now);
      return "授权失效、过期或目标变化，未执行。";
    }
    if (cooldownRemaining(now) > 0) {
      log(p, "操作过快");
      return "请间隔 3 秒再创建新计划。";
    }
    window.times.put(owner,now);
    String result;
    Desk.Chat c = p.target;
    switch (p.tool) {
      case READ:
        result = c.preview; break;
      case SEARCH:
        result = c.preview.toLowerCase(Locale.ROOT).contains(p.content.toLowerCase(Locale.ROOT))
            ? c.preview : "这条预览中没有匹配项。"; break;
      case DRAFT:
        if (!desk.propose(c, p.content)) {
          log(p, "保存失败");
          return "保存结果未确认，请先重启应用，再到「待办」检查草稿和本机存储状态。";
        }
        result = "草稿已保存，可在「待办」继续审核。"; break;
      case REPLY: case SEND: case BIO: case JOIN:
        result = "模拟完成。没有发送消息或修改 Telegram。"; break;
      default: throw new IllegalStateException();
    }
    if (p.tool == Tool.READ || p.tool.message()) completed = p;
    log(p, p.tool.simulated() ? "仅模拟" : "本机完成");
    return result;
  }

  boolean hasFollowUp(Plan p) { return p != null && p == completed && window.ticket == ticket; }

  Desk.Chat takePreview(Plan p, long now) {
    if (!hasFollowUp(p) || p.tool != Tool.READ) return null;
    completed = null;
    return valid(p,now) ? p.target : null;
  }

  Plan prepareDraft(Plan p, long now) {
    if (!hasFollowUp(p) || !p.tool.message()) throw new IllegalArgumentException("请重新模拟消息。");
    completed = null;
    if (!valid(p,now)) throw new IllegalArgumentException("计划已过期，或目标与权限已变化。");
    return prepare(p.target, Tool.DRAFT, p.content, now);
  }
}
