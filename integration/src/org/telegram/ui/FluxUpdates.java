// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;

/**
 * Message observers run only in front. A pending system picker or file read keeps only its
 * account's logout observer while paused. No event arguments survive the notification.
 */
final class FluxUpdates implements NotificationCenter.NotificationCenterDelegate {
  private static final int[] EVENTS = {
    NotificationCenter.dialogsNeedReload, NotificationCenter.updateInterfaces,
    NotificationCenter.didReceiveNewMessages, NotificationCenter.messagesDeleted,
    NotificationCenter.replaceMessagesObjects, NotificationCenter.notificationsSettingsUpdated,
    NotificationCenter.userInfoDidLoad, NotificationCenter.chatInfoDidLoad,
    NotificationCenter.didUpdateConnectionState, NotificationCenter.appDidLogout,
    NotificationCenter.historyCleared, NotificationCenter.removeAllMessagesFromDialog
  };

  interface Listener {
    void reload(boolean invalidateSession);
  }

  private final Listener listener;
  interface ReferenceListener {
    // Zero dialog means the event cannot safely be narrowed to one peer.
    void invalidate(int slot, long owner, long dialog, IntPredicate affected);
  }

  private final ReferenceListener invalidateReferences;
  private final IntConsumer loggedOut;
  private int logoutOnly = -1;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final java.util.Map<Integer, Long> owners = new java.util.HashMap<>();
  private final Map<Integer, Map<Long, Integer>> clearedThrough = new HashMap<>();
  private boolean queued, invalidate, urgent;

  FluxUpdates(Listener listener) {
    this(listener, (slot, owner, dialog, affected) -> {});
  }

  FluxUpdates(Listener listener, ReferenceListener invalidateReferences) {
    this(listener, invalidateReferences, account -> {});
  }

  FluxUpdates(Listener listener, ReferenceListener invalidateReferences, IntConsumer loggedOut) {
    this.listener = listener;
    this.invalidateReferences = invalidateReferences;
    this.loggedOut = loggedOut;
  }

  void watch(int slot, long owner) {
    if (slot < 0 || slot >= UserConfig.MAX_ACCOUNT_COUNT) return;
    if (slot == logoutOnly) {
      NotificationCenter.getInstance(slot).updateObserver(false, this, NotificationCenter.appDidLogout);
      logoutOnly = -1;
    }
    if (owners.getOrDefault(slot, 0L) == owner) return;
    boolean observed = owners.getOrDefault(slot, 0L) != 0;
    owners.put(slot, owner);
    clearedThrough.remove(slot);
    if (observed == (owner != 0)) return;
    NotificationCenter center = NotificationCenter.getInstance(slot);
    for (int event : EVENTS) center.updateObserver(owner != 0, this, event);
  }

  boolean cleared(int slot, long owner, long dialog, int message) {
    if (slot < 0 || slot >= UserConfig.MAX_ACCOUNT_COUNT || owners.getOrDefault(slot, 0L) != owner || message <= 0) return false;
    Map<Long, Integer> limits = clearedThrough.get(slot);
    return limits != null && message <= limits.getOrDefault(dialog, 0);
  }

  private static boolean validDialog(Object value) {
    return value instanceof Long && (Long) value != 0 && (Long) value != Long.MIN_VALUE;
  }

  private boolean invalidateKnown(int event, int slot, Object[] args) {
    if (args == null || args.length < 2) return false;
    long owner = owners.getOrDefault(slot, 0L);
    if (event == NotificationCenter.removeAllMessagesFromDialog) {
      // The host emits (signed dialog, false, null) without a topic or a numeric cutoff.
      if (args.length != 3 || !validDialog(args[0]) || !Boolean.FALSE.equals(args[1])
          || args[2] != null) return false;
      invalidateReferences.invalidate(slot, owner, (Long) args[0], id -> true);
    } else if (event == NotificationCenter.historyCleared) {
      if (args.length != 2 || !validDialog(args[0]) || !(args[1] instanceof Integer)
          || (Integer) args[1] <= 0) return false;
      // Channel history uses a channel id, not the same-numbered private dialog.
      long dialog = -Math.abs((Long) args[0]);
      Map<Long, Integer> limits = clearedThrough.computeIfAbsent(slot, k -> new HashMap<>());
      int cutoff = limits.merge(dialog, (Integer) args[1], Math::max);
      invalidateReferences.invalidate(slot, owner, dialog, id -> id <= cutoff);
    } else if (event == NotificationCenter.messagesDeleted) {
      // Non-channel deletes can be aggregated under zero across several dialogs.
      if (!(args.length == 3 || (args.length == 6 && Boolean.FALSE.equals(args[3])
              && args[4] instanceof Boolean && args[5] instanceof Integer))
          || !(args[0] instanceof ArrayList<?>) || !(args[1] instanceof Long)
          || (Long) args[1] <= 0 || !Boolean.FALSE.equals(args[2])) return false;
      Set<Integer> ids = new HashSet<>();
      for (Object value : (ArrayList<?>) args[0]) {
        if (!(value instanceof Integer) || (Integer) value <= 0) return false;
        ids.add((Integer) value);
      }
      if (ids.isEmpty()) return false;
      invalidateReferences.invalidate(slot, owner, -(Long) args[1], ids::contains);
    } else if (event == NotificationCenter.replaceMessagesObjects) {
      if (!validDialog(args[0]) || !(args[1] instanceof ArrayList<?>)
          || !(args.length == 2 || (args.length == 3 && Boolean.FALSE.equals(args[2])))) return false;
      long dialog = (Long) args[0];
      Set<Integer> ids = new HashSet<>();
      for (Object value : (ArrayList<?>) args[1]) {
        if (!(value instanceof MessageObject)) return false;
        MessageObject message = (MessageObject) value;
        if (message.messageOwner == null || message.currentAccount != slot || message.scheduled
            || message.getDialogId() != dialog || message.getId() <= 0) return false;
        ids.add(message.getId());
      }
      if (ids.isEmpty()) return false;
      invalidateReferences.invalidate(slot, owner, dialog, ids::contains);
    } else return false;
    return true;
  }

  private final Runnable dispatch = this::deliver;

  private void deliver() {
    if (!queued) return;
    boolean clear = invalidate;
    queued = urgent = invalidate = false;
    listener.reload(clear);
  }

  @Override
  public void didReceivedNotification(int id, int account, Object... args) {
    if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) return;
    boolean logout = id == NotificationCenter.appDidLogout;
    // A queued refresh may be removed by onPause, or arrive after a file completion.
    if (logout && (owners.getOrDefault(account, 0L) != 0 || account == logoutOnly)) {
      loggedOut.accept(account);
      if (account == logoutOnly) watch(account, 0);
    }
    if (owners.getOrDefault(account, 0L) == 0) return;
    if (logout) clearedThrough.remove(account);
    boolean urgentChange =
        logout
            || id == NotificationCenter.messagesDeleted
            || id == NotificationCenter.historyCleared
            || id == NotificationCenter.removeAllMessagesFromDialog;
    // Drop the actionable reference before a queued refresh, even if the host cache lags.
    if ((urgentChange || id == NotificationCenter.replaceMessagesObjects)
        && !invalidateKnown(id, account, args))
      invalidateReferences.invalidate(account, owners.getOrDefault(account, 0L), 0, message -> true);
    invalidate |= logout;
    // A burst of notifications must not defer refresh forever. Deletion and logout get priority
    // on the very next UI turn after the host has finished updating its own cache.
    if (queued && (!urgentChange || urgent)) return;
    if (queued) handler.removeCallbacks(dispatch);
    queued = true;
    urgent = urgentChange;
    handler.postDelayed(dispatch, urgentChange ? 0 : 320);
  }

  void pause() {
    pause(-1);
  }

  void pause(int pendingSlot) {
    handler.removeCallbacks(dispatch);
    queued = urgent = invalidate = false;
    for (int slot = 0; slot < UserConfig.MAX_ACCOUNT_COUNT; slot++) watch(slot, 0);
    if (pendingSlot >= 0 && pendingSlot < UserConfig.MAX_ACCOUNT_COUNT) {
      logoutOnly = pendingSlot;
      NotificationCenter.getInstance(pendingSlot)
          .updateObserver(true, this, NotificationCenter.appDidLogout);
    }
  }
}
