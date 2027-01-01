# SPDX-License-Identifier: GPL-2.0-or-later
"""开源模块接入后的行为检查。逻辑取自打完补丁的正式宿主代码，只替换系统和网络边界。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import SCRIPTS, jdk_bin, patched_sources

LAYER = "b8-modules"
LAYERS = SCRIPTS.parent / "hosts/mercurygram"
JAVA = "TMessagesProj/src/main/java/"
CHAT, BUBBLE, PROXY, PROXIES, MEDIA, PAINT, CELL, SHARED = (JAVA + p for p in (
    "org/telegram/ui/ChatActivity.java", "org/telegram/ui/BubbleActivity.java",
    "org/telegram/messenger/ProxyRotationController.java", "org/telegram/ui/ProxyListActivity.java",
    "org/telegram/messenger/MediaController.java",
    "org/telegram/ui/Components/Paint/Views/LPhotoPaintView.java",
    "org/telegram/ui/Cells/ChatMessageLinkPreview.java", "org/telegram/ui/Components/SharedMediaLayout.java"))


def cut(source, start, end):
    assert source.count(start) == 1, (source.count(start), start)
    begin = source.index(start)
    return source[begin:source.index(end, begin + len(start))]


class ModulesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        (cls.chat, cls.bubble, cls.proxy, cls.proxies, cls.media, cls.paint, cls.cell,
         cls.shared) = patched_sources(CHAT, BUBBLE, PROXY, PROXIES, MEDIA, PAINT, CELL, SHARED)
        cls.jdk = jdk_bin()

    def run_java(self, name, source):
        with tempfile.TemporaryDirectory(prefix="modules-") as tmp:
            path = Path(tmp, name + ".java")
            path.write_text(source, encoding="utf-8")
            subprocess.run([self.jdk / "javac", "-nowarn", "--release", "17", "-encoding", "UTF-8", "-d", tmp, path],
                           check=True, timeout=30)
            subprocess.run([self.jdk / "java", "-ea", "-cp", tmp, name], check=True, timeout=30)

    def test_proxy_rotation(self):
        body = self.proxy[self.proxy.index("public class ProxyRotationController"):].replace("public class", "static class", 1)
        self.run_java("ProxyProbe", PROXY_PROBE.replace("// CONTROLLER", body.replace("org.telegram.tgnet.AccountRoute", "AccountRoute")))
        # 关掉自动切换时须立即撤下已排队的检查。
        self.assertIn("ProxyRotationController.onRotationDisabled();", self.proxies)

    def test_bubble_releases_network(self):
        methods = "".join(cut(self.bubble, start, "\n    }") + "\n    }\n" for start in (
            "    private void resumeNetwork() {", "    private void pauseNetwork() {"))
        self.run_java("BubbleProbe", BUBBLE_PROBE.replace("// METHODS", methods))
        pause = cut(self.bubble, "    protected void onPause() {", "\n    }")
        destroy = cut(self.bubble, "    protected void onDestroy() {", "\n    }")
        self.assertLess(pause.index("isResumed = false;"), pause.index("pauseNetwork();"))
        self.assertIn("pauseNetwork();", destroy)
        # 除成对方法外不再直接恢复网络。
        self.assertEqual(self.bubble.count("setAppPaused(false, false)"), 1)

    def test_reaction_badge(self):
        reset = cut(self.chat, "    private void resetReactionsTapState() {", "\n    private void onSideControlButtonOnClick")
        tap = cut(self.chat, "            // One lookup at a time: a second tap", "        } else if (buttonId == ChatActivitySideControlsButtonsLayout.BUTTON_POLL_VOTES)")
        self.run_java("ReactionProbe", REACTION_PROBE.replace("// RESET", reset).replace("// TAP", tap))
        # 每处整体替换计数的地方都要作废旧请求。
        replaced = self.chat.count("reactionsMentionCount = topic != null") + self.chat.count("reactionsMentionCount = (int) args[2];")
        self.assertEqual(replaced, 3)
        self.assertEqual(self.chat.count("resetReactionsTapState();"), replaced + 1)
        self.assertEqual(self.chat.count("if (!reactionsCountedByTap.remove(messageObject.getId())) {"), 2)

    def test_voice_queue_skips_own(self):
        patch = (LAYERS / (LAYER + ".patch")).read_text(encoding="utf-8")
        added = patch.split("+++ b/" + JAVA + "org/telegram/messenger/IllgramVoiceQueue.java\n", 1)[1].split("\ndiff --git", 1)[0]
        source = "\n".join(line[1:] for line in added.splitlines() if line.startswith("+"))
        helper = "static " + source[source.index("final class IllgramVoiceQueue"):]
        advance = cut(self.media, "                        voiceMessagesPlaylist.remove(index);\n                        voiceMessagesPlaylistMap.remove(lastFile.getId());",
                      "                        if (voiceMessagesPlaylist.isEmpty())")
        self.run_java("VoiceProbe", VOICE_PROBE.replace("// HELPER", helper).replace("// ADVANCE", advance))
        self.assertEqual(self.media.count("IllgramVoiceQueue.nextIndex("), 3)

    def test_preview_image_goes_before_link(self):
        branch = cut(self.cell, "                    } else if (cell.delegate != null && cell.drawPhotoImage && cell.photoImage.isInsideImage(x, y) && (!cell.drawInstantView",
                     "                    } else if (cell.drawInstantView ||")
        for guard in ("!cell.currentMessageObject.preview", "cell.currentMessageObject.currentEvent == null",
                      "MgLinkPreview.opensInViewer(", "didPressImage(cell, x, y, false)"):
            self.assertIn(guard, branch)

    def test_back_closes_panel_before_recording(self):
        back = cut(self.chat, "chatActivityEnterView.isRecordLocked() && chatActivityEnterView.isPopupShowing()", "checkRecordLocked(invoked, false)")
        self.assertIn("if (invoked) chatActivityEnterView.hidePopup(true);", back)

    def test_paint_uses_canvas_position(self):
        line = cut(self.paint, "        float renderCenterY = ", "float y2")
        self.assertIn("renderView.getTop() + renderView.getMeasuredHeight() / 2f", line)
        self.assertNotIn("getMeasuredHeight() / 2f + dp(32)", self.paint)

    def test_shared_media_returns_to_open_chat(self):
        jump = cut(self.chat, "    public int getSharedMediaJumpLoadIndex(", "\n    public void scrollToMessageId(")
        self.run_java("JumpProbe", JUMP_PROBE.replace("// JUMP", jump))
        self.assertIn("chatActivity.setCurrentAccount(profileActivity.getCurrentAccount());", self.shared)


PROXY_PROBE = r'''
import java.util.*;
class ProxyProbe {
    static class SharedPreferences { static class Editor { Editor putBoolean(String k, boolean v) { return this; } void apply() {} } Editor edit() { return new Editor(); } }
    static class SystemClock { static long now = 1_000_000; static long elapsedRealtime() { return now; } }
    static class NotificationCenter {
        interface NotificationCenterDelegate { void didReceivedNotification(int id, int account, Object... args); }
        static int didUpdateConnectionState = 1, proxyCheckDone = 2, proxySettingsChanged = 3, proxyChangedByRotation = 4;
        static final NotificationCenter all = new NotificationCenter();
        static NotificationCenterDelegate target;
        static int rotated;
        static NotificationCenter getInstance(int i) { return all; }
        static NotificationCenter getGlobalInstance() { return all; }
        final Map<Integer, List<NotificationCenterDelegate>> observers = new HashMap<>();
        boolean hasObserver(NotificationCenterDelegate d, int id) {
            return observers.getOrDefault(id, List.of()).contains(d);
        }
        void addObserver(NotificationCenterDelegate d, int id) {
            observers.computeIfAbsent(id, key -> new ArrayList<>()).add(d);
            target = d;
        }
        void postNotificationName(int id, Object... args) { if (id == proxyChangedByRotation) rotated++; else target.didReceivedNotification(id, 0, args); }
    }
    static class UserConfig { static int MAX_ACCOUNT_COUNT = 1, selectedAccount = 0; static boolean isAccountSlotInUse(int i) { return i == 0; } }
    // 唯一的测试账号已完成恢复，可自动绑定连接状态通知。
    static class ApplicationLoader {
        static boolean canAutoAttach(int slot) { return UserConfig.isAccountSlotInUse(slot); }
    }
    static class AccountRoute { static boolean follow = true; static boolean follows(int i) { return follow; } }
    static class MessagesController { static SharedPreferences getGlobalMainSettings() { return new SharedPreferences(); } }
    static class Settings { void toSharedPreferences(SharedPreferences.Editor e) {} }
    static class SharedConfig {
        static class ProxyInfo { boolean checking, available, mgInternal; long ping, availableCheckTime = -1_000_000; Settings settings = new Settings(); }
        static List<ProxyInfo> proxyList = new ArrayList<>();
        static ProxyInfo currentProxy;
        static boolean enabled = true, proxyRotationEnabled = true, mg_useTor;
        static int proxyRotationTimeout = 0;
        static boolean isProxyEnabled() { return enabled; }
    }
    interface Time { void run(long time); }
    static class ConnectionsManager {
        static int ConnectionStateConnectingToProxy = 4, state = 4;
        static final ConnectionsManager one = new ConnectionsManager();
        static Map<Settings, Time> checks = new LinkedHashMap<>();
        static ConnectionsManager getInstance(int a) { return one; }
        int getConnectionState() { return state; }
        void checkProxy(Settings s, Time t) { checks.put(s, t); }
        static void setProxySettings(boolean on, Settings s) {}
    }
    static class AndroidUtilities {
        static List<Runnable> delayed = new ArrayList<>();
        static void runOnUIThread(Runnable r) { r.run(); }
        static void runOnUIThread(Runnable r, long delay) { delayed.add(r); }
        static void cancelRunOnUIThread(Runnable r) { delayed.remove(r); }
    }
    // CONTROLLER

    static SharedConfig.ProxyInfo[] reset(int count) {
        SharedConfig.enabled = SharedConfig.proxyRotationEnabled = true; SharedConfig.mg_useTor = false;
        ProxyRotationController.onRotationDisabled();
        ConnectionsManager.checks.clear(); AndroidUtilities.delayed.clear(); NotificationCenter.rotated = 0;
        SharedConfig.proxyList.clear();
        SharedConfig.ProxyInfo[] all = new SharedConfig.ProxyInfo[count];
        for (int i = 0; i < count; i++) SharedConfig.proxyList.add(all[i] = new SharedConfig.ProxyInfo());
        SharedConfig.currentProxy = all[0];
        return all;
    }
    static void connecting() { NotificationCenter.target.didReceivedNotification(NotificationCenter.didUpdateConnectionState, 0); }
    static void fire() { assert AndroidUtilities.delayed.size() == 1 : AndroidUtilities.delayed.size(); AndroidUtilities.delayed.remove(0).run(); }
    static void answer(SharedConfig.ProxyInfo p, long time) { ConnectionsManager.checks.remove(p.settings).run(time); }
    public static void main(String[] args) {
        ProxyRotationController.init();
        NotificationCenter center = NotificationCenter.getInstance(0);
        int connection = NotificationCenter.didUpdateConnectionState;
        assert center.hasObserver(NotificationCenter.target, connection);
        ProxyRotationController.attachAccount(0);
        assert center.observers.get(connection).size() == 1 : "重复绑定了连接状态通知";
        // 第一个备用不通时，后面才返回的健康代理仍要用上。
        SharedConfig.ProxyInfo[] p = reset(3);
        connecting(); connecting();
        fire();
        answer(p[1], -1);
        assert SharedConfig.currentProxy == p[0];
        answer(p[2], 80);
        assert SharedConfig.currentProxy == p[2] && NotificationCenter.rotated == 1 : "健康代理被丢弃";
        // 全部不通后还能再次安排。
        p = reset(2); connecting(); fire(); answer(p[0], -1); answer(p[1], -1);
        assert SharedConfig.currentProxy == p[0]; connecting(); assert AndroidUtilities.delayed.size() == 1;
        // 关闭轮换、关闭代理、已连上时都不再切换。
        p = reset(2); connecting(); SharedConfig.proxyRotationEnabled = false; ProxyRotationController.onRotationDisabled();
        assert AndroidUtilities.delayed.isEmpty();
        p = reset(2); connecting(); fire(); SharedConfig.enabled = false; answer(p[1], 50); assert SharedConfig.currentProxy == p[0];
        p = reset(2); connecting(); ConnectionsManager.state = 3; connecting(); assert AndroidUtilities.delayed.isEmpty(); ConnectionsManager.state = 4;
        // 使用 Tor 时绝不切到普通代理，也不探测它们。
        p = reset(3); AccountRoute.follow = false; connecting(); assert AndroidUtilities.delayed.isEmpty();
        AccountRoute.follow = true;
        p = reset(3); SharedConfig.mg_useTor = true; connecting(); assert AndroidUtilities.delayed.isEmpty();
        p = reset(3); connecting(); fire(); SharedConfig.mg_useTor = true; answer(p[1], 10); assert SharedConfig.currentProxy == p[0];
        // 内部代理条目不参与挑选。
        p = reset(3); p[1].mgInternal = true; connecting(); fire(); answer(p[1], 5);
        assert SharedConfig.currentProxy == p[0]; answer(p[2], 90); assert SharedConfig.currentProxy == p[2];
    }
}
'''

BUBBLE_PROBE = r'''
import java.util.*;
class BubbleProbe {
    static int[] held = new int[4];
    static class ConnectionsManager { int a; void setAppPaused(boolean paused, boolean by) { held[a] += paused ? -1 : 1; } }
    static class AccountInstance { int a; static AccountInstance getInstance(int a) { AccountInstance i = new AccountInstance(); i.a = a; return i; }
        ConnectionsManager getConnectionsManager() { ConnectionsManager c = new ConnectionsManager(); c.a = a; return c; } }
    static class UserConfig { static boolean isValidAccount(int a) { return a >= 0 && a < 4; } }
    int networkResumedAccount = -1, currentAccount = -1;
    // METHODS
    public static void main(String[] args) {
        BubbleProbe b = new BubbleProbe();
        b.resumeNetwork(); assert b.networkResumedAccount == -1 : "未知账号不占用网络";
        b.currentAccount = 1; b.resumeNetwork(); b.resumeNetwork(); assert held[1] == 1 : "重复恢复只占一次";
        b.currentAccount = 2; b.pauseNetwork(); assert held[1] == 0 && held[2] == 0 : "释放原账号";
        b.pauseNetwork(); assert held[1] == 0 : "不多释放";
        b.resumeNetwork(); b.pauseNetwork(); assert held[2] == 0;
    }
}
'''

REACTION_PROBE = r'''
import java.util.*;
import java.util.function.IntConsumer;
class ReactionProbe {
    HashSet<Integer> reactionsCountedByTap = new HashSet<>();
    int reactionsTapGeneration, reactionsMentionCount, read, updated;
    boolean reactionsTapPending;
    long dialog_id = 1;
    List<Integer> scrolled = new ArrayList<>();
    List<IntConsumer> lookups = new ArrayList<>();
    class Controller {
        void getNextReactionMention(long d, long t, int count, IntConsumer done) { lookups.add(done); }
        void markReactionsAsRead(long d, long t) { read++; }
    }
    Controller getMessagesController() { return new Controller(); }
    long getTopicId() { return 0; }
    void updateReactionsMentionButton(boolean a) { updated++; }
    void scrollToMessageId(int id, int from, boolean select, int load, boolean force, int pinned) { scrolled.add(id); }
    // RESET
    void tap() {
        // TAP
    }
    void seen(int id) { if (!reactionsCountedByTap.remove(id)) reactionsMentionCount--; }
    public static void main(String[] args) {
        ReactionProbe p = new ReactionProbe();
        p.reactionsMentionCount = 2;
        p.tap(); p.tap();
        assert p.lookups.size() == 1 : "连点只查一次";
        p.lookups.remove(0).accept(7);
        assert p.reactionsMentionCount == 1 && p.scrolled.equals(List.of(7)) && p.read == 0;
        p.seen(7); assert p.reactionsMentionCount == 1 : "同一条不减两次";
        p.tap(); p.lookups.remove(0).accept(8);
        assert p.reactionsMentionCount == 0 && p.read == 1 : "最后一条看完即清零";
        p.reactionsMentionCount = 3; p.tap(); p.reactionsMentionCount = 5; p.resetReactionsTapState();
        p.lookups.remove(0).accept(9);
        assert p.reactionsMentionCount == 5 && !p.scrolled.contains(9) : "旧结果不改新计数";
        p.tap(); p.lookups.remove(0).accept(0);
        assert p.reactionsMentionCount == 0 && !p.reactionsTapPending;
    }
}
'''

VOICE_PROBE = r'''
import java.util.*;
class VoiceProbe {
    static class IllgramFeatures { static boolean on; static boolean on(String key) { assert key.equals("skipown"); return on; } }
    static class Owner { Object fwd_from; }
    static class MessageObject { int id; boolean out; Owner messageOwner = new Owner();
        MessageObject(int id, boolean out, boolean forwarded) { this.id = id; this.out = out; if (forwarded) messageOwner.fwd_from = this; }
        boolean isOut() { return out; } int getId() { return id; } }
    // HELPER
    static ArrayList<MessageObject> voiceMessagesPlaylist;
    static Map<Integer, MessageObject> voiceMessagesPlaylistMap;
    static int after(MessageObject lastFile) {
        int index = voiceMessagesPlaylist.indexOf(lastFile);
        // ADVANCE
        assert voiceMessagesPlaylist.size() == voiceMessagesPlaylistMap.size();
        return index < voiceMessagesPlaylist.size() ? voiceMessagesPlaylist.get(index).id : 0;
    }
    static MessageObject[] list(boolean[]... spec) {
        voiceMessagesPlaylist = new ArrayList<>(); voiceMessagesPlaylistMap = new HashMap<>();
        MessageObject[] all = new MessageObject[spec.length];
        for (int i = 0; i < spec.length; i++) { all[i] = new MessageObject(i + 1, spec[i][0], spec[i][1]); voiceMessagesPlaylist.add(all[i]); voiceMessagesPlaylistMap.put(i + 1, all[i]); }
        return all;
    }
    static final boolean[] THEIRS = {false, false}, MINE = {true, false}, FORWARDED = {true, true};
    public static void main(String[] args) {
        assert after(list(THEIRS, MINE, THEIRS)[0]) == 2 : "默认顺序不变";
        IllgramFeatures.on = true;
        assert after(list(THEIRS, MINE, MINE, THEIRS)[0]) == 4 : "跳过自己的";
        assert after(list(THEIRS, FORWARDED, THEIRS)[0]) == 2 : "转发的照常播放";
        assert after(list(MINE, MINE, THEIRS)[0]) == 2 : "从自己的开始听时不跳过";
        assert after(list(THEIRS, MINE)[0]) == 0 : "后面只有自己的就停";
    }
}
'''

JUMP_PROBE = r'''
class JumpProbe {
    static final int MODE_DEFAULT = 0;
    static class Adapter { boolean isFiltered; }
    int currentAccount = 1, chatMode; long dialog_id = 10, mergeDialogId = 20, topic;
    boolean finishing, preview, waitingForGetDifference; Adapter chatAdapter = new Adapter();
    boolean isFinishing() { return finishing; } boolean isRemovingFromStack() { return false; }
    boolean isInPreviewMode() { return preview; } boolean isReport() { return false; }
    long getTopicId() { return topic; } boolean isThreadChat() { return topic != 0; }
    // JUMP
    public static void main(String[] args) {
        JumpProbe p = new JumpProbe();
        assert p.getSharedMediaJumpLoadIndex(1, 10, 10, 0) == 0;
        assert p.getSharedMediaJumpLoadIndex(1, 10, 20, 0) == 1 : "升级前的旧群消息";
        assert p.getSharedMediaJumpLoadIndex(2, 10, 10, 0) == -1 : "其他账号的同名聊天不复用";
        assert p.getSharedMediaJumpLoadIndex(1, 11, 11, 0) == -1;
        assert p.getSharedMediaJumpLoadIndex(1, 10, 10, 5) == -1 : "话题不同";
        p.preview = true; assert p.getSharedMediaJumpLoadIndex(1, 10, 10, 0) == -1; p.preview = false;
        p.chatAdapter.isFiltered = true; assert p.getSharedMediaJumpLoadIndex(1, 10, 10, 0) == -1;
    }
}
'''

if __name__ == "__main__":
    unittest.main()
