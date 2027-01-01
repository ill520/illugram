# SPDX-License-Identifier: GPL-2.0-or-later
"""离线执行 LaunchActivity 入口分流与宿主切号校验，账号状态均为合成数据。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


class EntryAccountGuardTest(unittest.TestCase):
    def test_route_uses_selected_account(self):
        root = "TMessagesProj/src/main/java/org/telegram/"
        launch, config = patched_sources(root + "ui/LaunchActivity.java",
                                         root + "messenger/UserConfig.java")
        entry = launch.index("int flags = intent.getFlags();", launch.index("boolean taskIntent ="))
        route = launch[entry:launch.index("final boolean isVoipIntent =", entry)]
        switch = launch.index("public void switchToAccount(int account, boolean removeAll, GenericProvider")
        guard = launch[launch.index("{", switch) + 1:launch.index("switchingAccount = true;", switch)]
        valid = config.index("public static boolean isValidAccount(")
        limit = config.index("public static volatile int MAX_ACCOUNT_COUNT =")
        source = (JAVA.replace("@ROUTE@", route).replace("@GUARD@", guard)
                  .replace("@VALID@", config[valid:config.index("\n    }", valid) + 6])
                  .replace("@LIMIT@", config[limit:config.index(";", limit) + 1]))
        with tempfile.TemporaryDirectory() as tmp:
            probe = Path(tmp, "EntryProbe.java")
            probe.write_text(source, encoding="utf-8")
            subprocess.run([jdk_bin() / "javac", "--release", "17", "-d", tmp, str(probe)],
                           check=True, timeout=20)
            result = subprocess.run([jdk_bin() / "java", "-ea", "-cp", tmp, "EntryProbe"],
                                    capture_output=True, text=True, timeout=20)
            self.assertEqual(result.returncode, 0, result.stderr)


JAVA = """
class EntryProbe {
    static class UserConfig {
        @LIMIT@
        @VALID@
        static int selectedAccount;
        final int slot;
        UserConfig(int slot) { this.slot = slot; }
        static UserConfig getInstance(int slot) {
            assert slot >= 0 && slot < MAX_ACCOUNT_COUNT;
            return new UserConfig(slot);
        }
        boolean isClientActivated() { return slot != 3; }
    }
    static class HiddenAccountHelper {
        static boolean isAccountHidden(int slot) { return slot == 4 || slot == 5; }
        static boolean isUnlockedHiddenAccount(int slot) { return slot == 5; }
        static void clearUnlockedHiddenAccount() {}
    }
    record Intent(Integer requested) {
        int getFlags() { return 0; }
        String getAction() { return "com.tmessages.openchat"; }
        int getIntExtra(String key, int fallback) {
            assert key.equals("currentAccount");
            return requested == null ? fallback : requested;
        }
    }
    int currentAccount = 2;
    void switchToAccount(int account, boolean removeAll) {
        @GUARD@
        currentAccount = UserConfig.selectedAccount = account;
    }
    int route(Intent intent, boolean taskIntent) {
        @ROUTE@
        return intentAccount[0];
    }
    static final StringBuilder errors = new StringBuilder();
    static void check(Integer requested, int expected) {
        UserConfig.selectedAccount = 2;
        int routed = new EntryProbe().route(new Intent(requested), false);
        if (UserConfig.selectedAccount != expected || routed != expected) {
            errors.append("请求 " + requested + "，选中 " + UserConfig.selectedAccount + "，分流 " + routed + "\\n");
        }
    }
    public static void main(String[] args) {
        UserConfig.MAX_ACCOUNT_COUNT = 200;
        check(null, 2);
        check(4, 2); // 未解锁的隐藏账号
        check(3, 2); // 未登录
        check(-1, 2);
        check(UserConfig.MAX_ACCOUNT_COUNT, 2);
        check(5, 5); // 已解锁的隐藏账号
        check(UserConfig.MAX_ACCOUNT_COUNT - 1, UserConfig.MAX_ACCOUNT_COUNT - 1);
        assert errors.length() == 0 : errors;
    }
}
"""
