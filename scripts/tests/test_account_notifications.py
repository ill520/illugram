# SPDX-License-Identifier: GPL-2.0-or-later
"""离线执行划掉通知和重复提醒的真实入口，模拟进程重启、主线程排队和账号恢复。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def method(source, signature):
    start = source.index(signature)
    return source[start:source.index("\n    }", start) + 6]


class AccountNotifications(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        root = "TMessagesProj/src/main/java/org/telegram/messenger/"
        dismiss, repeat, config = patched_sources(*(root + name + ".java" for name in
            ("NotificationDismissReceiver", "NotificationRepeat", "UserConfig")))
        source = (PROBE.replace("@DISMISS@", method(dismiss, "public void onReceive("))
                  .replace("@REPEAT@", method(repeat, "protected void onHandleIntent("))
                  .replace("@VALID@", method(config, "public static boolean isValidAccount(")))
        tmp = tempfile.TemporaryDirectory(prefix="account-notifications-")
        cls.addClassCleanup(tmp.cleanup)
        cls.work = Path(tmp.name)
        cls.jdk = jdk_bin()
        java = cls.work / "NotificationProbe.java"
        java.write_text(source, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", tmp.name, java], cwd=tmp.name, check=True, timeout=30)

    def run_probe(self, case):
        result = subprocess.run([self.jdk / "java", "-ea", "-cp", self.work, "NotificationProbe", case],
                                cwd=self.work, text=True, capture_output=True, timeout=10)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_cold_dismiss_and_stories(self):
        self.run_probe("dismiss")

    def test_cold_repeat_on_ui_thread(self):
        self.run_probe("repeat")

    def test_invalid_and_logged_out_accounts(self):
        self.run_probe("invalid")


PROBE = r"""
import java.util.*;
class NotificationProbe {
    @DISMISS@
    @REPEAT@
    static class Context {}
    static class FileLog { static void d(String ignored) {} }
    record Intent(Object slot, String kind) {
        boolean hasExtra(String key) { return key.equals("currentAccount") ? slot != null : key.equals(kind); }
        int getIntExtra(String key, int fallback) {
            if (key.equals("messageDate")) return 123;
            assert key.equals("currentAccount");
            return slot instanceof Integer i ? i : fallback;
        }
        long getLongExtra(String key, long fallback) { return kind.equals("dialog") ? 37L : fallback; }
        boolean getBooleanExtra(String key, boolean fallback) { return key.equals(kind); }
    }
    static boolean restored, ui, loggedOut;
    static List<String> effects = new ArrayList<>();
    static List<Runnable> pending = new ArrayList<>();
    static class AndroidUtilities { static void runOnUIThread(Runnable action) { pending.add(action); } }
    static class ApplicationLoader {
        static void postInitApplication() {
            assert ui : "不能在重复提醒的后台线程首次初始化";
            if (restored) return;
            UserConfig.MAX_ACCOUNT_COUNT = 50;
            UserConfig.selectedAccount = 7;
            restored = true;
        }
    }
    record UserConfig(int slot) {
        static int MAX_ACCOUNT_COUNT, selectedAccount;
        @VALID@
        static UserConfig getInstance(int slot) {
            assert slot >= 0 && slot < MAX_ACCOUNT_COUNT;
            return new UserConfig(slot);
        }
        boolean isClientActivated() { return restored && !loggedOut && (slot == 0 || slot == 7 || slot == 49); }
    }
    record MessagesController(int slot) {
        static MessagesController getNotificationsSettings(int slot) { return new MessagesController(slot); }
        MessagesController edit() { return this; }
        MessagesController putInt(String key, int value) { effects.add(slot + "/" + key + "/" + value); return this; }
        boolean commit() { effects.add("commit"); return true; }
    }
    record NotificationsController(int slot) {
        static NotificationsController getInstance(int slot) { return new NotificationsController(slot); }
        void processIgnoreStories() { effects.add(slot + "/story"); }
        void processIgnoreStoryReactions() { effects.add(slot + "/reaction"); }
        void repeatNotificationMaybe() { assert ui; effects.add(slot + "/repeat"); }
    }
    static void check(Intent intent, boolean repeat, boolean logout, String... expected) {
        effects.clear();
        restored = loggedOut = false;
        UserConfig.MAX_ACCOUNT_COUNT = 1;
        UserConfig.selectedAccount = 0;
        ui = !repeat;
        NotificationProbe probe = new NotificationProbe();
        if (logout) { ui = true; ApplicationLoader.postInitApplication(); ui = false; }
        if (repeat) probe.onHandleIntent(intent);
        else probe.onReceive(new Context(), intent);
        if (intent == null) assert !restored && pending.isEmpty();
        ui = true;
        loggedOut = logout;
        pending.forEach(Runnable::run);
        pending.clear();
        assert effects.equals(List.of(expected)) : intent + " 预期 " + List.of(expected) + " 实际 " + effects;
    }
    public static void main(String[] args) {
        switch (args[0]) {
            case "dismiss" -> {
                check(new Intent(49, "dialog"), false, false, "49/dismissDate37/123", "commit");
                check(new Intent(0, ""), false, false, "0/dismissDate/123", "commit");
                check(new Intent(7, "story"), false, false, "7/story");
                check(new Intent(49, "storyReaction"), false, false, "49/reaction");
                check(new Intent(null, ""), false, false, "7/dismissDate/123", "commit");
            }
            case "repeat" -> {
                check(new Intent(49, ""), true, false, "49/repeat");
                check(new Intent(null, ""), true, false, "7/repeat");
            }
            case "invalid" -> {
                for (boolean repeat : new boolean[]{false, true}) {
                    check(null, repeat, false);
                    for (Object invalid : List.of(-1, 8, 50, Integer.MAX_VALUE, "49"))
                        check(new Intent(invalid, ""), repeat, false);
                }
                check(new Intent(49, ""), true, true);
            }
            default -> throw new AssertionError();
        }
    }
}
"""
