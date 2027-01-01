# SPDX-License-Identifier: GPL-2.0-or-later
"""回放宿主切号、通知入口和通话确认。界面退场、时钟、权限及网络使用替身。"""
from pathlib import Path
import runpy
import subprocess
import unittest

from mercury_sources import patched_sources


def part(source, start, end):
    pos = source.index(start)
    return source[pos:source.index(end, pos)]


class CallForegroundTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        # 复用同一份打过补丁的确认类、弹窗和时钟，也兼容带确认偏好的版本。
        fixture = runpy.run_path(str(Path(__file__).with_name("test_review_consent.py")))["CallRouteConsentTests"]
        cls.addClassCleanup(fixture.doClassCleanups)
        fixture.setUpClass()
        cls.root, cls.jdk = fixture.root, fixture.jdk
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        launch, external, messages, service = patched_sources(*(prefix + name + ".java" for name in (
            "ui/LaunchActivity", "ui/ExternalActionActivity", "messenger/MessagesController",
            "messenger/voip/VoIPService")))
        save = "UserConfig.getInstance(0).saveConfig(false);"
        code = (JAVA.replace("@SWITCH@", part(launch, "if (account == UserConfig.selectedAccount ||", save))
                .replace("@EXTERNAL@", part(external, "if (account == UserConfig.selectedAccount)", save))
                .replace("@FALLBACK@", part(messages, "UserConfig.selectedAccount = account;", save))
                .replace("@NOTIFY@", part(service, "public void handleNotificationAction(", "\n\t}") + "}")
                .replace("@ANSWER@", part(service, "public void acceptIncomingCall()", "updateCurrentForegroundType();"))
                .replace("org.telegram.messenger.voip.CallRouteConsent.", "CallRouteConsent."))
        (cls.root / "ForegroundProbe.java").write_text(code, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "-J-Xmx96m", "-encoding", "UTF-8", "-proc:none",
                        "ForegroundProbe.java"], check=True, cwd=cls.root, timeout=30)

    def probe(self, mode):
        result = subprocess.run([self.jdk / "java", "-Xmx48m", "-ea", "ForegroundProbe", mode],
                                cwd=self.root, capture_output=True, text=True, timeout=10)
        self.assertEqual(0, result.returncode, result.stderr)

    def test_switch_invalidates_open_dialog(self):
        self.probe("switch")

    def test_switch_back_during_dismiss_invalidates_airport_dialog(self):
        self.probe("back")

    def test_external_switch_and_logout_fallback(self):
        for mode in ("external", "fallback"):
            with self.subTest(mode=mode):
                self.probe(mode)

    def test_same_or_rejected_selection_keeps_dialog(self):
        self.probe("unchanged")

    def test_account_change_takes_priority_over_route_change(self):
        for mode in ("direct", "proxy", "tor"):
            with self.subTest(mode=mode):
                self.probe(mode)

    def test_answer_from_other_account_while_foreground_or_waiting(self):
        for mode in ("notify", "wait"):
            with self.subTest(mode=mode):
                self.probe(mode)


JAVA = """
class ForegroundProbe extends Probe {
    static class UserConfig {
        static int selectedAccount=2;
        static boolean isValidAccount(int slot) { return slot==2 || slot==3; }
    }
    static class HiddenAccountHelper {
        static boolean isAccountHidden(int slot) { return false; }
        static boolean isUnlockedHiddenAccount(int slot) { return false; }
        static void clearUnlockedHiddenAccount() {}
    }
    static class IllgramLocalNotes { static void dismissAll() {} }
    static class ConnectionsManager {
        static ConnectionsManager getInstance(int slot) { return new ConnectionsManager(); }
        void setAppPaused(boolean paused,boolean screen) {}
    }
    static void select(int account) {
        int currentAccount=UserConfig.selectedAccount;
        boolean switchingAccount;
        @SWITCH@
    }
    static void external(int account) { @EXTERNAL@ }
    static void fallback(int account) { @FALLBACK@ }

    record Intent(int account,long call) {
        String getAction() { return "test.ANSWER_CALL"; }
        int getIntExtra(String name,int fallback) { assert name.equals("account"); return account; }
        long getLongExtra(String name,long fallback) { assert name.equals("call_id"); return call; }
    }
    int currentAccount=2, answers, DISCARD_REASON_LINE_BUSY=1;
    static class Call { long id=42; }
    Call privateCall=new Call();
    String getPackageName() { return "test"; }
    void stopForeground(boolean value) { throw new AssertionError(); }
    void hangUp() { throw new AssertionError(); }
    void declineIncomingCall(int reason,Runnable cb) { throw new AssertionError(); }
    @NOTIFY@
    void acceptIncomingCallFromNotification() { acceptIncomingCall(); }
    boolean blockUnreadyTorCall() { return false; }
    boolean allowCallRoute(boolean group,Runnable retry) {
        return gate.allow(currentAccount,group,retry,()->cancels++);
    }
    @ANSWER@
        assert currentAccount==2 && !AlertDialog.last.shown;
        answers++;
    }

    public static void main(String[] args) {
        AccountRoute.enabled=true;
        String mode=args[0];
        if (mode.equals("notify") || mode.equals("wait")) {
            var service=new ForegroundProbe();
            select(3);
            assert UserConfig.selectedAccount==3;
            LaunchActivity.isResumed=mode.equals("notify");
            service.handleNotificationAction(new Intent(3,42));
            assert AlertDialog.count==0 && AndroidUtilities.task==null;
            service.handleNotificationAction(new Intent(2,42));
            if (!LaunchActivity.isResumed) {
                assert AndroidUtilities.task!=null && AlertDialog.count==0;
                select(2);
                LaunchActivity.isResumed=true;
                AndroidUtilities.tick();
            }
            assert service.answers==0 && AlertDialog.count==1;
            yes();
            assert service.answers==1 && cancels==0;
            return;
        }
        if (mode.equals("back")) AirportRoutes.generation=7;
        open();
        var dialog=AlertDialog.last;
        switch (mode) {
            case "direct", "proxy", "tor" -> {
                dialog.choose(true);
                select(3);
                if (mode.equals("direct")) AccountRoute.enabled=false;
                if (mode.equals("proxy")) ProxySettings.key="other";
                if (mode.equals("tor")) SharedConfig.mg_useTor=true;
                dialog.finish();
                assert cancels==1 && retries==0 && AlertDialog.count==1 : mode+" 换号后旧确认没有取消";
                if (!mode.equals("direct")) {
                    open(); yes();
                    assert retries==1 && cancels==1;
                }
                return;
            }
            case "unchanged" -> {
                select(2); select(-1); yes();
                assert retries==1 && cancels==0;
                return;
            }
            case "switch" -> select(3);
            case "external" -> external(3);
            case "fallback" -> fallback(3);
            case "back" -> {
                dialog.choose(true);
                select(3); select(2);
                assert UserConfig.selectedAccount==2;
            }
            default -> throw new AssertionError();
        }
        if (!mode.equals("back")) {
            assert UserConfig.selectedAccount==3;
            dialog.choose(true);
        }
        dialog.finish(); dialog.finish();
        assert retries==0 && cancels==1 : mode+" 旧确认仍生效，重试="+retries+" 取消="+cancels;
        open();
        yes();
        assert retries==1 && cancels==1;
    }
}
"""
