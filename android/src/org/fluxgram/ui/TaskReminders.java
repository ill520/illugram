// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.fluxgram.ui.TaskStore.Item;

/** 所有操作由宿主在同一个后台队列串行执行。期限是绝对时间，时区只改变显示。 */
public abstract class TaskReminders {
  protected abstract boolean visible(Item item);
  protected abstract Set<String> tags();
  protected abstract String ticket(String tag);
  protected abstract boolean post(String tag, String ticket);
  protected abstract boolean withdraw(String tag);
  protected abstract boolean enabled();

  private static boolean active(Item item) {
    // 旧聊天标记没有消息号，照常提醒。
    return item.owner != 0 && item.dialog != 0 && item.message >= 0 && !item.done && item.due > 0;
  }

  // 不把账号、聊天号或消息号交给系统通知栏。改期或删除后重建均视为另一条提醒。
  private static String tag(Item item) {
    String key = item.key() + ":" + item.created + ":" + item.due;
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
      StringBuilder id = new StringBuilder("illgram.task.");
      for (byte b : digest) id.append(Integer.toHexString(256 + (b & 255)), 1, 3);
      return id.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new AssertionError(e);
    }
  }

  public final void cancel(Item item) {
    withdraw(tag(item));
  }

  /** 点错账号后补回已领取的提醒。保留已提醒状态，不恢复旧票据，也不重复投递。 */
  public final boolean restore(TaskStore store, Item item) {
    if (!active(item) || !item.notified || !visible(item) || !store.currentReminder(item)) return false;
    String id = tag(item);
    if (ticket(id) != null) return true;
    if (!enabled()) return false;
    if (post(id, UUID.randomUUID().toString())) return true;
    withdraw(id);
    return false;
  }

  /** 返回下一次要唤醒的时间，0 表示无需闹钟。通知被关闭时保留未提醒状态。 */
  public final long sync(TaskStore store, long now) {
    Set<String> obsolete = new HashSet<>(tags());
    long next = Long.MAX_VALUE;
    Boolean allowed = null;
    for (Item item : store.all()) {
      if (item.notified && obsolete.isEmpty()) continue;
      if (!active(item) || !visible(item)) continue;
      if (item.notified) {
        obsolete.remove(tag(item));
      } else if (item.due > now) {
        next = Math.min(next, item.due);
      } else {
        // 同批到期共用权限和通知通道检查，避免逐条跨进程查询。
        if (allowed == null) allowed = enabled();
        if (!allowed) continue;
        String id = tag(item);
        obsolete.remove(id);
        if (!post(id, UUID.randomUUID().toString()) || !store.notified(item)) {
          withdraw(id);
          next = Math.min(next, now + 15 * 60_000L);
        }
      }
    }
    for (String id : obsolete) withdraw(id);
    return next == Long.MAX_VALUE ? 0 : next;
  }

  /** 票据只用一次。对象、期限、完成状态或账号可见性变化都不能沿用旧通知。 */
  public final Item consume(TaskStore store, String token) {
    if (token == null || token.length() != 36) return null;
    for (Item item : store.all()) {
      if (!active(item) || !item.notified) continue;
      String id = tag(item);
      if (token.equals(ticket(id))) {
        return withdraw(id) && visible(item) ? item : null;
      }
    }
    return null;
  }
}
