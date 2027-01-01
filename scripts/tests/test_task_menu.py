# SPDX-License-Identifier: GPL-2.0-or-later
"""从重放后的 ChatActivity 抽取真实菜单和分发片段，模拟消息与待办入口。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET

from mercury_sources import jdk_bin, patched_sources


class TaskMenuTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        base = "TMessagesProj/src/main/"
        cls.chat, cls.icon = patched_sources(base + "java/org/telegram/ui/ChatActivity.java",
                                            base + "res/drawable/iv_todo.xml")

    def test_own_option_leaves_native_checklist_intact(self):
        self.assertEqual(re.findall(r"\b(OPTION_\w+)\s*=\s*20741\s*;", self.chat),
                         ["OPTION_ILLGRAM_TASK"])
        self.assertIn("OPTION_ADD_TO_TODO = 110;", self.chat)
        self.assertIn("options.add(OPTION_ADD_TO_TODO);", self.chat)
        self.assertIn("case OPTION_ADD_TO_TODO:", self.chat)
        self.assertIn("processSelectedOption(options.get(i));", self.chat)
        self.assertEqual(self.chat.count("case OPTION_ILLGRAM_TASK:"), 1)
        self.assertEqual(self.chat.count("options.add(OPTION_ILLGRAM_TASK);"), 1)
        icon = ET.fromstring(self.icon)
        for size in ("width", "height"):
            self.assertEqual(icon.get("{http://schemas.android.com/apk/res/android}" + size), "24dp")

    def test_selected_message_reaches_the_handler(self):
        s = self.chat
        start = s.index("public void fillMessageMenu(")
        end = s.index("if (showWelcomeMessageRevertOption(primaryMessage))", start)
        menu = s.index("if (IllgramTasks.canAdd(this, selectedObject))", start, end)
        block = s[menu:s.index("\n        }", menu, end) + len("\n        }")]
        start = s.index("private void processSelectedOption(int option)")
        switch = s.index("switch (option)", start)
        case = s.index("case OPTION_ILLGRAM_TASK:", switch, s.index("case OPTION_WELCOME_REVERT:", switch))
        action = s[case:s.index("case ", case + 5)]
        option = re.search(r"public final static int OPTION_ILLGRAM_TASK = \d+;", s).group()
        probe = PROBE.replace("@OPTION@", option).replace("@MENU@", block).replace("@ACTION@", action)
        with tempfile.TemporaryDirectory() as tmp:
            java = Path(tmp) / "ChatActivity.java"
            java.write_text(probe, encoding="utf-8")
            subprocess.run([jdk_bin() / "javac", "-proc:none", "-encoding", "UTF-8", java],
                           check=True, timeout=25)
            subprocess.run([jdk_bin() / "java", "-ea", "-cp", tmp, "ChatActivity"], check=True, timeout=15)


PROBE = """
import java.util.*;
class ChatActivity {
    @OPTION@
    static class R { static class drawable { static int iv_todo = 91; } }
    static class IllgramTasks {
        static boolean allowed;
        static int calls;
        static boolean canAdd(ChatActivity chat, Object selected) {
            assert selected == chat.selectedObject;
            return allowed;
        }
        static String addLabel() { return "加入待办"; }
        static void add(ChatActivity chat, Object selected) {
            assert selected == chat.selectedObject;
            calls++;
        }
    }
    final Object selectedObject = new Object();
    final List<Integer> options = new ArrayList<>(), icons = new ArrayList<>();
    final List<CharSequence> items = new ArrayList<>();
    void fill(Object primaryMessage) { @MENU@ }
    void click(int option) {
        switch (option) {
            @ACTION@
            default: throw new AssertionError();
        }
    }
    public static void main(String[] args) {
        ChatActivity chat = new ChatActivity();
        chat.fill(new Object());
        assert chat.items.isEmpty() && chat.options.isEmpty() && chat.icons.isEmpty();
        IllgramTasks.allowed = true;
        chat.fill(new Object());
        assert chat.items.equals(Collections.singletonList("加入待办"));
        assert chat.options.equals(Collections.singletonList(20741));
        assert chat.icons.equals(Collections.singletonList(R.drawable.iv_todo));
        assert IllgramTasks.calls == 0;
        chat.click(chat.options.get(0));
        assert IllgramTasks.calls == 1;
    }
}
"""
