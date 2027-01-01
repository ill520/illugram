# SPDX-License-Identifier: GPL-2.0-or-later
"""chat_modules 的手势接线。执行实际回调，记录最终转给宿主的动作。"""
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

from b8_sources import PACKAGE, compile_run
from mercury_sources import LAYERS, SCRIPTS, patched_sources

LAYER = "chat_modules"


class ChatSettingsTest(unittest.TestCase):
    def test_defaults_sections_search_and_independent_keys(self):
        ui = SCRIPTS.parent / "android/src/org/fluxgram/ui"
        sources = {name: (ui / name).read_text(encoding="utf-8")
                   for name in ("SettingsHub.java", "SettingsRegistry.java")}
        sources["ChatSettings.java"] = r"""
package org.fluxgram.ui;
import static org.fluxgram.ui.SettingsRegistry.*;
import static org.fluxgram.ui.SettingsHub.*;
import java.util.*;

// 本测试只检查设备级开关，排除依赖安卓界面的其他模块菜单。
class NativeMenu { static boolean integrated(SettingsRegistry item) { return false; } }
class ChatSettings {
    public static void main(String[] args) {
        SettingsRegistry edit = B8_SWIPEEDIT, saved = B8_QUICKSAVED;
        assert edit.key.equals("on.swipeedit") && saved.key.equals("on.quicksaved");
        assert !edit.defaultOn && !saved.defaultOn;
        assert Section.of(edit) == Section.MESSAGES && Card.of(edit) == Card.GESTURES;
        assert Section.of(saved) == Section.CHATS && Card.of(saved) == Card.CHAT_LIST;
        Map<String, Boolean> values = new HashMap<>();
        SettingsHub hub = new SettingsHub(item -> item == edit || item == saved
                ? checked(values.getOrDefault(item.key, item.defaultOn)) : null);
        for (int mask : new int[]{0, 1, 3, 2, 0}) {
            for (SettingsRegistry item : Arrays.asList(edit, saved)) {
                boolean expected = (mask & (item == edit ? 1 : 2)) != 0;
                if (expected != values.getOrDefault(item.key, item.defaultOn)) values.put(item.key, expected);
            }
            for (SettingsRegistry item : Arrays.asList(edit, saved)) {
                for (boolean zh : new boolean[]{true, false}) {
                    String title = item.title(zh);
                    assert !title.trim().isEmpty() && !title.equals(item.title(!zh));
                    List<Row> rows = hub.rows(title);
                    assert rows.size() == 1 && rows.get(0).item == item : title;
                    assert rows.get(0).state.checked == ((mask & (item == edit ? 1 : 2)) != 0);
                }
            }
        }
    }
}
"""
        with tempfile.TemporaryDirectory(prefix="chat-settings-") as tmp:
            compile_run(tmp, sources, "org.fluxgram.ui.ChatSettings")


def installed_home():
    """在隔离仓库重建发版时覆盖首页的最后一步，固定宿主只提供对象。"""
    host = Path(os.environ.get("FLUXGRAM_TEST_HOST") or SCRIPTS.parents[2] / "host").resolve()
    objects = subprocess.check_output(["git", "-C", host, "rev-parse", "--path-format=absolute",
                                       "--git-path", "objects"], text=True).strip()
    env = dict(GIT_NO_LAZY_FETCH="1", GIT_ALLOW_PROTOCOL="", GIT_TERMINAL_PROMPT="0",
               GIT_ALTERNATE_OBJECT_DIRECTORIES=os.pathsep.join(filter(None, (
                   objects, os.environ.get("GIT_ALTERNATE_OBJECT_DIRECTORIES")))))
    with tempfile.TemporaryDirectory(prefix="chat-home-") as tmp, patch.dict(os.environ, env), \
            patch.object(sys, "path", [str(SCRIPTS), *sys.path]):
        import prompt_overlay as overlay
        root = Path(tmp).resolve()
        for key in ("GIT_DIR", "GIT_WORK_TREE", "GIT_OBJECT_DIRECTORY", "GIT_INDEX_FILE"):
            os.environ.pop(key, None)
        subprocess.run(["git", "init", "-q"], cwd=root, check=True)
        subprocess.run(["git", "checkout", overlay.PIN, "--", *overlay.EXPECTED], cwd=root, check=True)
        return overlay.prepare(root, b"")[root / overlay.DIALOGS].decode()


class ChatModulesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.chat, = patched_sources(PACKAGE + "ChatActivity.java")
        cls.home = installed_home()

    def test_installed_home_keeps_account_slots(self):
        self.assertTrue("dialogsLoaded.get(currentAccount)" in self.home and
                        "dialogsLoaded.put(currentAccount, true)" in self.home and
                        "dialogsLoaded.put(currentAccount, false)" in self.home and
                        "dialogsLoaded[" not in self.home, "最终首页丢失按账号记录加载状态的改动")

    def test_installed_home_keeps_shortcut(self):
        self.assertIn(LAYER.replace("_", "-"), LAYERS["CORE"])
        self.assertEqual(self.home.count("private boolean openIllgramSavedMessages()"), 1)
        self.assertEqual(self.home.count('IllgramFeatures.on("quicksaved")'), 1)

    def test_swipe_release(self):
        start = self.chat.index("if (e != null && e.getAction() != MotionEvent.ACTION_CANCEL && Math.abs(getSlidingNonAnimationTranslationX(false))")
        end = self.chat.index("if (endTrackingX == 0)", start)
        with tempfile.TemporaryDirectory(prefix="chat-swipe-") as tmp:
            compile_run(tmp, {"ChatActivity.java": SWIPE.replace("// 松手", self.chat[start:end])}, "ChatActivity")

    def test_swipe_captures_the_pressed_message(self):
        start = self.chat.index("MessageObject message = getSlidingMessageObject();", self.chat.index("private void processTouchEvent("))
        end = self.chat.index("startedTrackingPointerId = e.getPointerId(0);", start)
        self.assertEqual(self.chat[start:end].count("illgramShowEdit = beginIllgramSwipeEdit(message);"), 1)

    def test_more_button_short_and_long_press(self):
        start = self.home.index("optionsItem.setOnClickListener(")
        end = self.home.index("});", self.home.index("optionsItem.setOnLongClickListener(", start))
        with tempfile.TemporaryDirectory(prefix="chat-saved-") as tmp:
            compile_run(tmp, {"DialogsActivity.java": SAVED.replace("// 绑定", self.home[start:end + 3])}, "DialogsActivity")


SWIPE = r"""
class ChatActivity {
    static class MotionEvent {
        static final int ACTION_CANCEL = 3, ACTION_UP = 1;
        int action;
        MotionEvent(int action) { this.action = action; }
        int getAction() { return action; }
    }
    static class AndroidUtilities { static int dp(int value) { return value; } }
    static class View { static final int VISIBLE = 0; int getVisibility() { return VISIBLE; } }
    static class ChatObject {
        boolean megagroup;
        static boolean isNotInChat(ChatObject c) { return false; }
        static boolean isChannel(ChatObject c) { return false; }
        static boolean canPost(ChatObject c) { return true; }
        static boolean canSendMessages(ChatObject c) { return true; }
    }
    static class MessageObject {
        boolean wasJustSent;
        long getGroupId() { return 0; }
        static class GroupedMessages { MessageObject captionMessage; }
    }
    static class Bundle {
        void putBoolean(String key, boolean value) {}
        void putInt(String key, int value) {}
    }
    static class DialogsActivity {
        static final int DIALOGS_TYPE_FORWARD = 1;
        DialogsActivity(Bundle args) {}
        void setDelegate(Object delegate) {}
    }
    View bottomChannelButtonsLayout;
    ChatObject currentChat;
    boolean bottomOverlayChatWaitsReply, enabled, illgramShowEdit;
    MessageObject target = new MessageObject(), replyingMessageObject, illgramSwipeTarget;
    int replies, edits, distance, endTrackingX;
    int slidingViewGetOffsetX() { return -distance; }
    int getSlidingNonAnimationTranslationX(boolean ignored) { return -distance; }
    MessageObject getSlidingMessageObject() { return target; }
    boolean canSendMessageToTopic(MessageObject message) { return true; }
    boolean isThreadChat() { return false; }
    MessageObject.GroupedMessages getGroup(long id) { throw new AssertionError(); }
    void putReplyToArgs(Bundle args, MessageObject message) {}
    void presentFragment(DialogsActivity fragment) { throw new AssertionError(); }
    void showFieldPanelForReply(MessageObject message) { assert message == target; replies++; }
    boolean tryIllgramSwipeEdit(MessageObject message) {
        if (!enabled) return false;
        assert message == target;
        edits++;
        return true;
    }
    void release(MotionEvent e) {
        // 松手
    }
    public static void main(String[] args) {
        ChatActivity chat = new ChatActivity();
        MotionEvent up = new MotionEvent(MotionEvent.ACTION_UP);
        chat.distance = 50;
        chat.release(up);
        assert chat.replies == 1 && chat.edits == 0 : "关闭时仍回复";
        chat.enabled = true;
        chat.illgramSwipeTarget = chat.target;
        chat.release(new MotionEvent(MotionEvent.ACTION_CANCEL));
        assert chat.illgramSwipeTarget == null : "取消后清除候选消息";
        chat.illgramSwipeTarget = chat.target;
        chat.release(null);
        assert chat.illgramSwipeTarget == null : "手势被打断后清除候选消息";
        chat.illgramSwipeTarget = chat.target;
        chat.distance = 49;
        chat.release(up);
        assert chat.illgramSwipeTarget == null : "距离不足后清除候选消息";
        assert chat.replies == 1 && chat.edits == 0 : "取消或距离不足";
        chat.distance = 50;
        chat.illgramSwipeTarget = chat.target;
        chat.release(up);
        assert chat.edits == 1 && chat.replies == 1 : "已开启且满足条件时，松手应该编辑自己的消息";
    }
}
"""

SAVED = r"""
class DialogsActivity {
    interface Tap { void run(Object v); }
    interface Hold { boolean run(Object v); }
    Tap tap;
    Hold hold;
    DialogsActivity optionsItem = this;
    int menus, loads, opened;
    boolean success;
    void setOnClickListener(Tap listener) { tap = listener; }
    void setOnLongClickListener(Hold listener) { hold = listener; }
    DialogsActivity getContactsController() { return this; }
    void loadGlobalPrivacySetting() { loads++; }
    void showItemOptions() { menus++; }
    boolean openIllgramSavedMessages() { if (success) opened++; return success; }
    void bind() {
        // 绑定
    }
    public static void main(String[] args) {
        DialogsActivity home = new DialogsActivity();
        home.bind();
        assert home.hold.run(home);
        assert home.menus == 1 && home.loads == 1 && home.opened == 0 : "未打开收藏夹时回到原菜单";
        home.success = true;
        home.tap.run(home);
        assert home.menus == 2 && home.loads == 2 && home.opened == 0 : "短按保持原菜单";
        assert home.hold.run(home);
        assert home.opened == 1 && home.menus == 2 && home.loads == 2 : "长按成功只打开收藏夹";
    }
}
"""
