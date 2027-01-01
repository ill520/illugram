# SPDX-License-Identifier: GPL-2.0-or-later
"""离线提醒策略、通知接点和实际宿主清单，无设备、账号或会话。"""
from pathlib import Path
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET

from mercury_sources import SCRIPTS, jdk_bin, patched_sources


ROOT = SCRIPTS.parent
POLICY = ROOT / "android/src/org/fluxgram/ui/TaskReminders.java"
RECEIVER = ROOT / "hosts/mercurygram/src/org/telegram/ui/IllgramTaskReceiver.java"


class TaskReminderTest(unittest.TestCase):
    def test_private_receiver_and_clock_changes(self):
        xml, = patched_sources("TMessagesProj/src/main/AndroidManifest.xml")
        manifest = ET.fromstring(xml)
        a = "{http://schemas.android.com/apk/res/android}"
        receiver = manifest.find(f"application/receiver[@{a}name='org.telegram.ui.IllgramTaskReceiver']")
        self.assertIsNotNone(receiver)
        self.assertEqual("false", receiver.get(a + "exported"))
        self.assertEqual({x.get(a + "name").split(".")[-1] for x in receiver.findall("intent-filter/action")},
                         {"BOOT_COMPLETED", "MY_PACKAGE_REPLACED", "TIME_SET", "TIMEZONE_CHANGED"})
        permissions = {x.get(a + "name") for x in manifest.findall("uses-permission")}
        self.assertIn("android.permission.RECEIVE_BOOT_COMPLETED", permissions)
        self.assertFalse({"android.permission.SCHEDULE_EXACT_ALARM", "android.permission.USE_EXACT_ALARM"}
                         & permissions)

    def test_notification_boundary(self):
        source = RECEIVER.read_text(encoding="utf-8")
        self.assertIn("alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tick)", source)
        self.assertIn("alarms.cancel(tick)", source)
        self.assertIn("PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT", source)
        self.assertIn("new Intent(app, LaunchActivity.class)", source)
        self.assertIn("manager.areNotificationsEnabled()", source)
        self.assertIn("NotificationManager.IMPORTANCE_NONE", source)
        self.assertIn("FluxHost.account(slot)", source)
        self.assertIn("isTestBackend()) uid = -uid", source)
        self.assertIn("uid == item.owner && FluxHost.dialog(slot, item.dialog)", source)
        self.assertEqual(source.count(".putExtra("), 1)
        self.assertIn(".putExtra(TICKET, ticket)", source)
        self.assertNotIn('"currentAccount"', source)
        self.assertIn("new Notifications(app, true).restore(", source)
        self.assertIn("builder.setGroup(tag).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)", source)
        self.assertIn("builder.setDefaults(0).setSound(null).setVibrate(null)", source)

    def test_offline_delivery(self):
        with tempfile.TemporaryDirectory() as tmp:
            fixture = Path(tmp, "Probe.java")
            src = RECEIVER.read_text(encoding="utf-8")
            deferred = src[src.index("private static final Set<String> DEFERRED"):
                           src.index("  /** 由 LaunchActivity")]
            fixture.write_text(PROBE.replace("/* DEFERRED */", deferred), encoding="utf-8")
            subprocess.run([jdk_bin() / "javac", "--release", "8", "-Xlint:-options", "-d", tmp,
                            str(POLICY), str(fixture)], check=True, timeout=20)
            subprocess.run([jdk_bin() / "java", "-ea", "-cp", tmp, "org.fluxgram.ui.Probe"],
                           check=True, timeout=20)


PROBE = """
package org.fluxgram.ui;
import java.util.*;
import org.fluxgram.ui.TaskStore.Item;

class Context {
  final TaskStore store = new TaskStore();
  final Map<String,String> tickets = new HashMap<>();
  Context getApplicationContext() { return this; }
}

class TaskStore {
  static class Item {
    long owner, dialog = 77, created = 1, due;
    int message;
    boolean done, notified;
    Item(long owner, int message, long due) {
      this.owner = owner; this.message = message; this.due = due;
    }
    String key() { return owner + "/" + dialog + "/" + message; }
  }
  final List<Item> items = new ArrayList<>();
  TaskStore() {}
  TaskStore(Context context) { items.addAll(context.store.items); }
  boolean writable = true;
  List<Item> all() { return items; }
  boolean currentReminder(Item item) {
    return items.stream().anyMatch(i -> i.key().equals(item.key()) && i.notified && !i.done
        && i.created == item.created && i.due == item.due && i.due > 0);
  }
  boolean notified(Item item) {
    if (!writable) return false;
    item.notified = true;
    return true;
  }
}

class Probe extends TaskReminders {
  final Map<String, String> alerts = new HashMap<>();
  boolean permission = true, posting = true, hidden;
  int posts, permissionChecks;
  protected boolean enabled() { permissionChecks++; return permission; }
  protected boolean visible(Item item) { return item.owner == 5 && !hidden; }
  protected Set<String> tags() { return alerts.keySet(); }
  protected String ticket(String id) { return alerts.get(id); }
  protected boolean post(String id, String token) {
    alerts.put(id, token);
    posts++;
    return posting;
  }
  protected boolean withdraw(String id) { return alerts.remove(id) != null; }
  String single() {
    assert alerts.size() == 1;
    return alerts.values().iterator().next();
  }
  public static void main(String[] args) {
    Receiver.checkDeferred();
    Probe p = new Probe();
    TaskStore store = new TaskStore();
    Item legacy = new Item(5, 0, 50), later = new Item(5, 2, 100);
    Item done = new Item(5, 4, 10);
    done.done = true;
    Collections.addAll(store.items, later, legacy, done, new Item(5, 1, 0), new Item(-5, 0, 12));
    assert p.sync(store, 20) == 50 && p.posts == 0;
    TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
    assert p.sync(store, 30) == 50;
    p.permission = false;
    assert p.sync(store, 50) == 100 && !legacy.notified && p.posts == 0;
    p.permission = true;
    assert p.sync(store, 55) == 100 && legacy.notified;
    String token = p.single();
    // 重启后保留已投递票据和持久状态，不能再发一次。
    Probe restarted = new Probe();
    restarted.alerts.putAll(p.alerts);
    p = restarted;
    assert p.sync(store, 60) == 100 && p.posts == 0;
    assert p.consume(store, UUID.randomUUID().toString()) == null;
    assert p.consume(store, token) == legacy && p.consume(store, token) == null;
    // 在其他账号点过的通知必须能再点一次，但不可重复补发或复用旧票据。
    assert p.restore(store, legacy);
    String replacement = p.single();
    assert !replacement.equals(token) && p.consume(store, token) == null;
    assert p.restore(store, legacy) && p.posts == 1;
    assert p.sync(store, 65) == 100 && p.posts == 1;
    assert p.consume(store, replacement) == legacy && p.alerts.isEmpty();
    p.hidden = true;
    assert !p.restore(store, legacy);
    p.hidden = false;
    TaskStore.Item snapshot = new Item(5, 0, 50);
    snapshot.notified = true;
    legacy.due = 51;
    assert !p.restore(store, snapshot);
    legacy.due = 50;
    assert p.alerts.isEmpty();
    assert p.sync(store, 105) == 0 && later.notified;
    token = p.single();
    later.due = 120; later.notified = false;
    assert p.consume(store, token) == null;
    assert p.sync(store, 110) == 120 && p.alerts.isEmpty();
    store.writable = false;
    assert p.sync(store, 120) > 120 && !later.notified && p.alerts.isEmpty();
    store.writable = true; p.posting = false;
    assert p.sync(store, 140) > 140 && !later.notified && p.alerts.isEmpty();
    p.posting = true;
    assert p.sync(store, 150) == 0 && later.notified;
    token = p.single(); p.hidden = true;
    assert p.consume(store, token) == null && p.alerts.isEmpty();
    p.hidden = false;
    Item a = new Item(5, 7, 200), b = new Item(5, 8, 200);
    Collections.addAll(store.items, a, b);
    int checks = p.permissionChecks;
    assert p.sync(store, 210) == 0 && p.alerts.size() == 2;
    assert p.permissionChecks == checks + 1;
    assert new HashSet<>(p.alerts.values()).size() == 2;
    p.cancel(a);
    token = p.single();
    b.done = true;
    assert p.consume(store, token) == null;
    assert p.sync(store, 220) == 0 && p.alerts.isEmpty();
    Item removed = new Item(5, 10, 230);
    store.items.add(removed); p.sync(store, 240);
    token = p.single();
    store.items.clear();
    assert p.consume(store, token) == null;
    assert p.sync(store, 250) == 0 && p.alerts.isEmpty();
    Item hidden = new Item(5, 11, 260);
    store.items.add(hidden); p.sync(store, 270);
    token = p.single();
    p.hidden = true;
    assert p.sync(store, 280) == 0 && p.alerts.isEmpty();
    p.hidden = false;
    assert p.consume(store, token) == null;
  }
}

class Receiver {
  static final String TICKET = "ticket";
  static class Intent {
    final String value;
    Intent(String value) { this.value = value; }
    String getStringExtra(String key) { assert key.equals(TICKET); return value; }
  }
  static class Log { static void w(String tag,String message) { throw new AssertionError(message); } }
  static class WORK { static void execute(Runnable job) { job.run(); } }
  static class Notifications extends Probe {
    final Notifications tickets = this;
    final Context app;
    Notifications(Context app, boolean silent) {
      assert silent;
      this.app = app;
      alerts.putAll(app.tickets);
    }
    Map<String,String> getAll() { return new HashMap<>(alerts); }
    @Override protected boolean post(String id, String token) {
      app.tickets.put(id, token);
      return super.post(id, token);
    }
    @Override protected boolean withdraw(String id) {
      app.tickets.remove(id);
      return super.withdraw(id);
    }
  }
  /* DEFERRED */
  static void checkDeferred() {
    Context app = new Context();
    Notifications n = new Notifications(app, true);
    Item a = new Item(5, 1, 10), b = new Item(5, 2, 10);
    app.store.items.add(a);
    n.sync(app.store, 20);
    String original = n.single();
    deferLocked(new Intent(original));
    deferLocked(new Intent(original));
    deferLocked(new Intent(UUID.randomUUID().toString()));
    assert app.tickets.containsValue(original);
    app.store.items.add(b);
    n.sync(app.store, 20);
    String stale = app.tickets.values().stream().filter(t -> !original.equals(t)).findFirst().get();
    deferLocked(new Intent(stale));
    b.done = true;
    restoreDeferred(app);
    assert app.tickets.size() == 2 && app.tickets.containsValue(stale);
    assert !app.tickets.containsValue(original) && DEFERRED.isEmpty();
    Map<String,String> once = new HashMap<>(app.tickets);
    restoreDeferred(app);
    assert app.tickets.equals(once);
    Notifications fresh = new Notifications(app, true);
    fresh.sync(app.store, 20);
    assert fresh.consume(app.store, fresh.single()) == a;
  }
}
"""
