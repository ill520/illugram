// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.os.Handler;
import java.util.*;
import java.util.function.IntPredicate;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;

public final class FluxUpdatesTest {
  private static int count;

  private static void check(boolean ok) {
    if (!ok) throw new AssertionError("event #" + count);
    count++;
  }

  private static final class Changes implements FluxUpdates.ReferenceListener {
    final List<Integer> invalidated = new ArrayList<>();
    long owner, dialog;
    IntPredicate affected;

    public void invalidate(int slot, long owner, long dialog, IntPredicate affected) {
      invalidated.add(slot);
      this.owner = owner;
      this.dialog = dialog;
      this.affected = affected;
    }

    void fallback(NotificationCenter center, int event, Object... args) {
      int before = invalidated.size();
      center.event(event, 0, args);
      check(invalidated.size() == before + 1 && invalidated.get(before) == 0
          && owner == 100L && dialog == 0 && affected.test(41));
    }
  }

  private static void archiveAcrossQueuedLogout() {
    ArchiveImport<String> gate = new ArchiveImport<>();
    FluxUpdates events = new FluxUpdates(end -> {}, new Changes(), gate::loggedOut);
    NotificationCenter center = NotificationCenter.getInstance(0);
    events.watch(0, 101);
    check(gate.select(0, 101) && gate.beginPicker());
    Object old = gate.picked(true);
    center.event(NotificationCenter.appDidLogout, 0);
    check(!gate.busy() && gate.pendingSlot() == -1);
    events.pause();
    check(!Handler.drain() && center.size() == 0);
    gate.select(0, 101);
    check(!gate.complete(old, "late") && gate.take(true) == null);
    check(gate.beginPicker() && gate.picked(false) == null && !gate.busy());
    // During the picker only the original slot's logout observer may survive.
    events.watch(0, 101);
    events.watch(1, 202);
    check(gate.beginPicker());
    events.pause(gate.pendingSlot());
    check(center.size() == 1 && NotificationCenter.getInstance(1).size() == 0);
    center.event(NotificationCenter.messagesDeleted, 0);
    center.event(NotificationCenter.appDidLogout, 1);
    check(!Handler.drain() && gate.pendingSlot() == 0);
    center.event(NotificationCenter.appDidLogout, 0);
    check(!Handler.drain() && center.size() == 0 && gate.pendingSlot() == -1);
    check(gate.select(0, 101) && !gate.beginPicker());
    check(gate.picked(true) == null && !gate.busy());
    events.watch(0, 101);
    check(gate.beginPicker());
    Object read = gate.picked(true);
    events.pause(gate.pendingSlot());
    check(gate.complete(read, "deferred") && gate.take(false) == null);
    center.event(NotificationCenter.appDidLogout, 0);
    check(gate.select(0, 101) && gate.take(true) == null && !gate.busy());
    check(gate.beginPicker());
    events.pause(gate.pendingSlot());
    events.pause(gate.pendingSlot());
    check(center.size() == 1);
    events.watch(0, 101);
    check(center.size() == 12 && !gate.select(0, 101));
    Object fresh = gate.picked(true);
    check(gate.complete(fresh, "new") && "new".equals(gate.take(true)));
    events.pause(gate.pendingSlot());
    check(center.size() == 0);
    check(gate.beginPicker());
    events.pause(gate.pendingSlot());
    events.pause();
    check(center.size() == 0 && !Handler.drain());
  }

  public static void main(String[] args) {
    List<Boolean> calls = new ArrayList<>();
    Changes changes = new Changes();
    List<Integer> invalidated = changes.invalidated;
    FluxUpdates updates = new FluxUpdates(calls::add, changes);
    NotificationCenter a = NotificationCenter.getInstance(0), b = NotificationCenter.getInstance(1);
    updates.watch(-1, 100L);
    updates.watch(2, 200L);
    check(a.size() == 0 && b.size() == 0);
    updates.watch(0, 100L);
    updates.watch(0, 100L);
    check(a.size() == 12 && b.size() == 0);
    updates.didReceivedNotification(1, 1);
    updates.didReceivedNotification(1, -1);
    updates.didReceivedNotification(1, 2);
    check(!Handler.drain());
    updates.watch(1, 200L);
    for (int j = 0; j < 100; j++) {
      a.event(NotificationCenter.dialogsNeedReload, 0);
      b.event(NotificationCenter.updateInterfaces, 1);
    }
    check(Handler.posts == 1 && Handler.delay == 320);
    check(Handler.drain() && calls.equals(Arrays.asList(false)));
    check(!Handler.drain());
    b.event(NotificationCenter.didReceiveNewMessages, 1);
    check(invalidated.isEmpty());
    a.event(NotificationCenter.messagesDeleted, 0);
    check(invalidated.equals(Arrays.asList(0)));
    check(Handler.delay == 0 && Handler.posts == 3);
    b.event(NotificationCenter.didUpdateConnectionState, 1);
    check(Handler.posts == 3);
    check(Handler.drain() && calls.equals(Arrays.asList(false, false)));
    b.event(NotificationCenter.messagesDeleted, 1);
    a.event(NotificationCenter.appDidLogout, 0);
    check(invalidated.equals(Arrays.asList(0, 1, 0)));
    check(Handler.posts == 4 && Handler.delay == 0);
    check(Handler.drain() && calls.equals(Arrays.asList(false, false, true)));
    updates.watch(0, 0);
    updates.watch(0, 0);
    check(a.size() == 0 && b.size() == 12);
    a.event(NotificationCenter.didReceiveNewMessages, 0);
    check(!Handler.drain());
    b.event(NotificationCenter.userInfoDidLoad, 1);
    updates.pause();
    updates.pause();
    check(!Handler.drain() && calls.size() == 3);
    check(a.size() == 0 && b.size() == 0);
    updates.watch(1, 200L);
    b.event(NotificationCenter.notificationsSettingsUpdated, 1);
    check(Handler.drain() && !calls.get(3));
    a.event(NotificationCenter.historyCleared, 0);
    check(!Handler.drain());
    b.event(NotificationCenter.updateInterfaces, 1);
    check(Handler.delay == 320);
    b.event(NotificationCenter.historyCleared, 1);
    b.event(NotificationCenter.messagesDeleted, 1);
    check(Handler.delay == 0);
    check(Handler.drain() && calls.size() == 5 && !calls.get(4));
    check(!Handler.drain());
    b.event(NotificationCenter.historyCleared, 1);
    updates.pause();
    check(!Handler.drain());
    check(b.size() == 0);
    long channel = 4294967299L;
    updates.watch(0, 100L);
    updates.watch(1, 200L);
    updates.didReceivedNotification(NotificationCenter.historyCleared, 0, channel, 42);
    updates.didReceivedNotification(NotificationCenter.historyCleared, 0, channel, 2);
    check(changes.owner == 100 && changes.dialog == -channel && changes.affected.test(42)
        && !changes.affected.test(43));
    check(updates.cleared(0, 100L, -channel, 42));
    check(updates.cleared(0, 100L, -channel, 1));
    check(!updates.cleared(0, 100L, -channel, 43));
    check(!updates.cleared(0, 100L, -channel, 0));
    check(!updates.cleared(0, 100L, channel, 42));
    check(!updates.cleared(0, 100L, -3L, 42));
    check(!updates.cleared(1, 200L, -channel, 42));
    check(!updates.cleared(0, -100L, -channel, 42));
    updates.watch(0, 100L);
    check(updates.cleared(0, 100L, -channel, 42));
    updates.didReceivedNotification(NotificationCenter.historyCleared, 1, -channel, 12);
    check(updates.cleared(1, 200L, -channel, 12));
    updates.watch(0, -100L);
    check(!updates.cleared(0, -100L, -channel, 42));
    check(a.size() == 12);
    b.event(NotificationCenter.appDidLogout, 1);
    check(!updates.cleared(1, 200L, -channel, 12));
    check(Handler.drain() && calls.get(5));
    updates.didReceivedNotification(NotificationCenter.historyCleared, 0, channel, 30);
    updates.pause();
    updates.watch(0, -100L);
    check(!updates.cleared(0, -100L, -channel, 30));
    updates.pause();
    check(!Handler.drain() && a.size() == 0 && b.size() == 0);
    invalidated.clear();
    updates.watch(0, 100L);
    b.event(NotificationCenter.historyCleared, 1);
    check(invalidated.isEmpty());
    a.event(NotificationCenter.historyCleared, 0);
    a.event(NotificationCenter.replaceMessagesObjects, 0);
    check(invalidated.equals(Arrays.asList(0, 0)));
    updates.pause();
    check(!Handler.drain());
    // A whole-dialog clear follows dialogsNeedReload on the host, or can arrive alone.
    invalidated.clear();
    calls.clear();
    updates.watch(0, 100L);
    updates.watch(1, 200L);
    a.event(NotificationCenter.dialogsNeedReload, 0);
    check(Handler.delay == 320);
    a.event(NotificationCenter.removeAllMessagesFromDialog, 0, -channel, false, null);
    check(changes.owner == 100 && changes.dialog == -channel && changes.affected.test(1)
        && changes.affected.test(100));
    check(invalidated.equals(Arrays.asList(0)) && calls.isEmpty());
    check(Handler.delay == 0 && !updates.cleared(0, 100L, -channel, 43));
    int posted = Handler.posts;
    b.event(NotificationCenter.removeAllMessagesFromDialog, 1, 123L, false, null);
    check(changes.owner == 200 && changes.dialog == 123 && changes.affected.test(42));
    check(invalidated.equals(Arrays.asList(0, 1)) && Handler.posts == posted);
    check(Handler.drain() && calls.equals(Arrays.asList(false)) && !Handler.drain());
    a.event(NotificationCenter.removeAllMessagesFromDialog, 0, 123L, false, null);
    check(invalidated.equals(Arrays.asList(0, 1, 0)) && Handler.delay == 0);
    check(Handler.drain() && calls.equals(Arrays.asList(false, false)));
    updates.pause();
    a.event(NotificationCenter.removeAllMessagesFromDialog, 0, 123L, false, null);
    check(invalidated.size() == 3 && !Handler.drain() && a.size() == 0 && b.size() == 0);
    updates.watch(0, 100L);
    int deletion = NotificationCenter.messagesDeleted;
    int edit = NotificationCenter.replaceMessagesObjects;
    int whole = NotificationCenter.removeAllMessagesFromDialog;
    ArrayList<Integer> ids = new ArrayList<>(Arrays.asList(41, 43));
    a.event(deletion, 0, ids, channel, false, false, false, 0);
    check(changes.owner == 100 && changes.dialog == -channel && changes.affected.test(41)
        && changes.affected.test(43) && !changes.affected.test(42));
    ids.clear();
    check(changes.affected.test(41)); // The host may reuse or mutate the event list.
    ids.add(42);
    a.event(deletion, 0, ids, channel, false);
    check(changes.dialog == -channel && changes.affected.test(42) && !changes.affected.test(43));
    check(!updates.cleared(0, 100L, -channel, 41));
    MessageObject first = new MessageObject(0, -channel, 41);
    MessageObject second = new MessageObject(0, -channel, 43);
    ArrayList<MessageObject> edits = new ArrayList<>(Arrays.asList(first, second));
    a.event(edit, 0, -channel, edits, false);
    check(changes.dialog == -channel && changes.affected.test(41)
        && changes.affected.test(43) && !changes.affected.test(42));
    a.event(edit, 0, 123L, new ArrayList<>(Arrays.asList(new MessageObject(0, 123L, 42))));
    check(changes.dialog == 123 && changes.affected.test(42) && !changes.affected.test(43));
    changes.fallback(a, edit, -channel, new ArrayList<>(Arrays.asList(first, null)));
    changes.fallback(a, edit, -channel, new ArrayList<>(Arrays.asList(first,
        new MessageObject(1, -channel, 41))));
    changes.fallback(a, edit, 123L, edits);
    first.scheduled = true;
    changes.fallback(a, edit, -channel, edits);
    first.scheduled = false;
    first.messageOwner = null;
    changes.fallback(a, edit, -channel, edits);
    changes.fallback(a, deletion, ids, 0L, false);
    changes.fallback(a, deletion, ids, -channel, false);
    changes.fallback(a, deletion, ids, channel, true);
    changes.fallback(a, deletion, ids, channel);
    changes.fallback(a, deletion, ids, channel, false, "unknown");
    changes.fallback(a, deletion, new ArrayList<>(), channel, false);
    changes.fallback(a, deletion, new ArrayList<>(Arrays.asList(42, 0)), channel, false);
    changes.fallback(a, whole, -channel);
    changes.fallback(a, whole, -channel, true, null);
    changes.fallback(a, whole, 0L, false, null);
    changes.fallback(a, NotificationCenter.historyCleared, Long.MIN_VALUE, 12);
    changes.fallback(a, NotificationCenter.historyCleared, channel, 0);
    changes.fallback(a, NotificationCenter.appDidLogout);
    check(Handler.drain() && calls.get(calls.size() - 1) && !Handler.drain());
    updates.pause();
    archiveAcrossQueuedLogout();
    System.out.println(
        "Event subscriptions & coalescing OK (" + count + " checks, simulated host)");
  }
}
