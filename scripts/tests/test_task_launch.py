# SPDX-License-Identifier: GPL-2.0-or-later
"""重放 LaunchActivity 真实补丁，离线执行通知分流、密码锁和回调。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


class TaskLaunchTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source, = patched_sources("TMessagesProj/src/main/java/org/telegram/ui/LaunchActivity.java")

    def test_refresh_and_resume_hooks(self):
        src = self.source
        check = src.split("private void checkCurrentAccount() {", 1)[1].split("\n    }", 1)[0]
        self.assertIn("IllgramTaskReceiver.refresh(this);", check)
        self.assertLess(check.index("currentAccount = UserConfig.selectedAccount;"),
                        check.index("IllgramTaskReceiver.refresh(this);"))
        for start in ("protected void onCreate(", "public void switchToAccount(int account, boolean removeAll, GenericProvider"):
            self.assertIn("checkCurrentAccount();", src.split(start, 1)[1].split("\n    }", 1)[0])
        resume = src.split("protected void onResume() {", 1)[1].split("\n    }", 1)[0]
        self.assertIn("IllgramTaskReceiver.refresh(this);", resume)
        self.assertLess(resume.index("onPasscodeResume();"), resume.index("showIllgramReminder();"))
        unlock = src.split("SharedConfig.isWaitingForPasscodeEnter = false;", 1)[1].split("};", 1)[0]
        self.assertLess(unlock.index("handleIntent(passcodeSaveIntent,"), unlock.index("showIllgramReminder();"))
        logout = src.split("if (id == NotificationCenter.appDidLogout) {", 1)[1].split("} else", 1)[0]
        self.assertIn("++illgramReminderRequest;", logout)
        self.assertIn("illgramReminder = null;", logout)
        self.assertIn("IllgramTaskReceiver.refresh(this);", logout)

    def test_lock_and_untrusted_intents(self):
        src = self.source
        self.assertTrue("private int illgramReminderRequest;" in src, "缺少待办通知回调校验")
        start = src.index("private int illgramReminderRequest;")
        handler = src.index("private boolean handleIntent(", start)
        end = src.index("return pushOpened;", src.index("incomingIntent.setAction(null);", handler))
        self.assertLess(src.index("passcodeSaveIntent = incomingIntent;", handler),
                        src.index("readIllgramReminder(incomingIntent);", handler))
        # 保留原生密码锁和账号分流，略过无关的礼物、相册和通话等路由。
        methods = (src[start:src.index("@SuppressLint", start)]
                   + src[src.index("private void onFinish() {"):src.index("if (observersGroup != null)", src.index("private void onFinish() {"))] + "}\n"
                   + src[handler:src.index("if (GiftInfoBottomSheet.", handler)]
                   + src[src.index("int flags = intent.getFlags();", handler):
                         src.index("boolean pushOpened = false;", handler)]
                   + src[src.index("if (taskIntent && !restore", handler):end] + "return false; }")
        with tempfile.TemporaryDirectory() as tmp:
            fixture = Path(tmp, "Probe.java")
            fixture.write_text(PROBE.replace("/* HOST */", methods), encoding="utf-8")
            subprocess.run([jdk_bin() / "javac", "--release", "17", "-d", tmp, str(fixture)],
                           check=True, timeout=20)
            for case in ("original", "destroyed", "waiting", "lockedPair"):
                with self.subTest(case=case):
                    subprocess.run([jdk_bin() / "java", "-ea", "-cp", tmp, "org.fluxgram.ui.Probe", case],
                                   check=True, timeout=20)


PROBE = """
package org.fluxgram.ui;
class UiText { static String pick(String a, String b) { return a; } }
class Probe {
    static class Intent {
        static final int FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY = 1;
        static final String ACTION_MAIN = "main";
        static final String ACTION_SEND = "send";
        String action;
        int flags, forced = -1;
        Intent(String a) { action = a; }
        Intent(Intent other) { action = other.action; flags = other.flags; forced = other.forced; }
        boolean hasExtra(String key) { return "currentAccount".equals(key) && forced >= 0; }
        Intent putExtra(String key, int value) { forced = value; return this; }
        void removeExtra(String key) { if ("currentAccount".equals(key)) forced = -1; }
        long getLongExtra(String key, long def) { return def; }
        String getStringExtra(String key) { return null; }
        int getIntExtra(String key, int def) { return forced < 0 ? def : forced; }
        int getFlags() { return flags; }
        String getAction() { return action; }
        void setAction(String a) { action = a; }
    }
    static class ShortcutManagerCompat { static final String EXTRA_SHORTCUT_ID = "shortcut"; }
    static class OpenAttachedMenuBotReceiver { static final String ACTION = "com.tmessages.openshortcutbot"; }
    static class DialogObject {
        static long makeEncryptedDialogId(long id) { throw new AssertionError("待办不应进入密聊快捷方式"); }
    }
    static class MediaDataController {
        static boolean canOpenShortcut(int slot, String owner) { throw new AssertionError("待办不应打开快捷方式"); }
        static int findPinnedAccount(Intent i) { throw new AssertionError("待办不应打开固定图标"); }
    }
    static class Browser { static class Progress {} }
    static class UserConfig {
        static int selectedAccount = 2;
        static boolean isValidAccount(int i) { return i >= 0; }
        static UserConfig getInstance(int i) { return new UserConfig(); }
        void saveConfig(boolean force) {}
    }
    static class SharedConfig { static boolean appLocked, isWaitingForPasscodeEnter; }
    static class ApplicationLoader { static boolean mainInterfacePaused; }
    Runnable lockRunnable;
    static class AndroidUtilities {
        static boolean needShowPasscode(boolean reset) { return SharedConfig.appLocked; }
        static void cancelRunOnUIThread(Runnable r) {}
    }
    static class Toast {
        static int LENGTH_SHORT, shown;
        static Toast makeText(Probe p, String text, int length) { return new Toast(); }
        void show() { shown++; }
    }
    static class IllgramTaskReceiver {
        static java.util.function.Consumer<String> reply;
        static java.util.List<String> restored = new java.util.ArrayList<>();
        static void restoreForAccount(Probe p, String item) { restored.add(item); }
        static boolean isTaskIntent(Intent i) { return i != null && "task".equals(i.action); }
        static java.util.List<Intent> waiting = new java.util.ArrayList<>();
        static void deferLocked(Intent i) { assert isTaskIntent(i); waiting.add(i); }
        static void restoreDeferred(Probe p) {
            assert !SharedConfig.appLocked && !SharedConfig.isWaitingForPasscodeEnter;
            for (Intent i : waiting) restored.add("task" + i.forced);
            waiting.clear();
        }
        static void consume(Probe p, Intent i, java.util.function.Consumer<String> callback) {
            assert isTaskIntent(i);
            reply = callback;
        }
    }
    static class IllgramTasks {
        static String last;
        static int lookups;
        static void supersedeReminderLookup() { lookups++; }
        static void openReminder(Probe p, String item) { last = item; }
    }
    Probe instance = this;
    boolean isResumed, finished, passcodeSaveIntentIsNew, passcodeSaveIntentIsRestore, voipLaunchedInBackground;
    Intent passcodeSaveIntent;
    int currentAccount = 2;
    boolean isFinishing() { return false; }
    boolean isDestroyed() { return false; }
    void switchToAccount(int slot, boolean remove) { currentAccount = slot; }
    void showPasscodeActivity(boolean a, boolean b, int c, int d, Object e, Object f) {}
    /* HOST */
    void launch(Intent intent, boolean restore, boolean unlocked) {
        handleIntent(intent, false, restore, unlocked, null, true, true);
    }
    public static void main(String[] args) {
        Probe p = new Probe();
        if (args[0].equals("destroyed") || args[0].equals("waiting")) {
            p.launch(new Intent("task"), false, false);
            if (args[0].equals("destroyed")) p.onFinish();
            IllgramTaskReceiver.reply.accept("valid");
            p.onFinish();
            assert IllgramTasks.last == null && Toast.shown == 0;
            assert IllgramTaskReceiver.restored.equals(java.util.List.of("valid")) : "销毁时未补回 " + args[0];
            return;
        }
        if (args[0].equals("lockedPair")) {
            p.isResumed = true;
            SharedConfig.appLocked = true;
            Intent first = new Intent("task"), second = new Intent("task");
            first.forced = 1; second.forced = 2;
            p.launch(first, false, false);
            p.launch(second, false, false);
            p.showIllgramReminder();
            assert IllgramTaskReceiver.reply == null && IllgramTaskReceiver.restored.isEmpty();
            assert p.passcodeSaveIntent == second;
            SharedConfig.appLocked = false;
            p.launch(p.passcodeSaveIntent, false, true);
            p.passcodeSaveIntent = null;
            p.showIllgramReminder();
            IllgramTaskReceiver.reply.accept("task2");
            assert "task2".equals(IllgramTasks.last) && p.currentAccount == 2;
            assert IllgramTaskReceiver.restored.equals(java.util.List.of("task1")) : "锁屏首条被覆盖";
            return;
        }
        Intent spoof = new Intent("task");
        spoof.forced = 9;
        SharedConfig.appLocked = true;
        p.launch(spoof, false, false);
        assert p.currentAccount == 2 && p.passcodeSaveIntent == spoof && IllgramTaskReceiver.reply == null;
        SharedConfig.appLocked = false;
        p.launch(p.passcodeSaveIntent, false, true);
        assert p.currentAccount == 2 && spoof.action == null;
        IllgramTaskReceiver.reply.accept(null);
        assert Toast.shown == 0 && IllgramTasks.last == null;
        p.isResumed = true; p.showIllgramReminder();
        assert Toast.shown == 1 && IllgramTasks.last == null;
        IllgramTaskReceiver.reply = null;
        Intent history = new Intent("task");
        history.flags = 1;
        p.launch(history, false, false); p.launch(new Intent("task"), true, false);
        assert IllgramTaskReceiver.reply == null;
        p.launch(new Intent("task"), false, false);
        java.util.function.Consumer<String> old = IllgramTaskReceiver.reply;
        p.launch(new Intent("task"), false, false);
        old.accept("stale");
        assert IllgramTasks.last == null;
        assert IllgramTaskReceiver.restored.equals(java.util.List.of("stale")) : "已领取的旧提醒丢失";
        SharedConfig.isWaitingForPasscodeEnter = true;
        IllgramTaskReceiver.reply.accept("fresh");
        assert IllgramTasks.last == null;
        SharedConfig.isWaitingForPasscodeEnter = false;
        p.showIllgramReminder();
        assert "fresh".equals(IllgramTasks.last) && p.currentAccount == 2;
        IllgramTasks.last = null;
        p.isResumed = false;
        p.launch(new Intent("task"), false, false);
        IllgramTaskReceiver.reply.accept("deferred");
        int count = IllgramTasks.lookups;
        p.launch(new Intent("task"), false, false);
        assert IllgramTasks.lookups == count + 1;
        assert IllgramTaskReceiver.restored.equals(java.util.List.of("stale", "deferred"));
        IllgramTaskReceiver.reply.accept("latest");
        assert IllgramTasks.last == null;
        p.isResumed = true;
        p.showIllgramReminder();
        assert "latest".equals(IllgramTasks.last) && p.currentAccount == 2;
        IllgramTasks.last = null;
        p.showIllgramReminder();
        assert IllgramTasks.last == null;
        Intent ordinary = new Intent("native");
        ordinary.forced = 1;
        p.launch(ordinary, false, false);
        assert p.currentAccount == 1;
        p.launch(new Intent("task"), false, false);
        p.finished = true;
        IllgramTaskReceiver.reply.accept("stale");
        assert IllgramTasks.last == null;
    }
}
"""
