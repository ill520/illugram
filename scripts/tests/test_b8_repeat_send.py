# SPDX-License-Identifier: GPL-2.0-or-later
"""按正式层重放长按菜单，验证其他发送回调无法带出复读预览。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from b8_sources import PACKAGE, compile_run
from mercury_sources import LAYERS, patched_sources
from test_b8_menu import CHAT, HOST, draft_callbacks, release_menu_sources, section


class RepeatSendTest(unittest.TestCase):
    def test_release_menu_cannot_start_repeat_before_other_send(self):
        chat, field, media = patched_sources(
            CHAT, PACKAGE + "Components/ChatActivityEnterView.java",
            "TMessagesProj/src/main/java/org/telegram/messenger/MediaDataController.java")
        constants = re.findall(r"public final static int OPTION_(?:COPY|EDIT|TRANSLATE|REPLY|FORWARD|DELETE) = \d+;", chat)
        self.assertEqual(len(constants), 6)
        gate = section(chat, "if (!suggestEdit && selectedObject != null && optionsView == null",
                       "if (options.isEmpty() && optionsView == null)")
        methods = section(chat, "private boolean illgramOrdinaryMessage(", "private void processSelectedOption(")
        action = section(chat, "case IllgramMenuOptions.REPEAT:", "case IllgramMenuOptions.WITHOUT_SENDER:")
        dispatch = section(chat, "if (selectedObject == null || i >= options.size()) {", "});")
        self.assertIn("processSelectedOption(options.get(i));", dispatch)
        has_text = section(field, "public boolean hasText() {", "\n    }") + "\n    }"
        probe = (HOST + "\n".join(constants) + has_text + methods + draft_callbacks(chat, field, media)
                 + "void render() {" + gate + "}\nvoid clickRow(int i) {" + dispatch + "}\n"
                 + "void processSelectedOption(int option) { switch (option) {" + action + "}}\n" + CASES)
        # 菜单类由补丁新增，需连同后续隐藏层一起应用。
        path = PACKAGE + "IllgramMenuOptions.java"
        patches = [LAYERS["LAYERS"] / (name + ".patch") for name in LAYERS["CORE"]]
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + path, *patches],
                           cwd=tmp, check=True)
            menu = (Path(tmp) / path).read_text(encoding="utf-8")
            compile_run(tmp, {**release_menu_sources(menu), "ChatActivity.java": probe}, "ChatActivity")


CASES = """
    void check(boolean callback) {
        options.add(OPTION_FORWARD);
        icons.add(123);
        items.add("Forward");
        assert illgramCanForwardSelection(true) : "样本消息本身必须允许复读";
        render();
        assert options.contains(IllgramMenuOptions.WITHOUT_SENDER) : "没有进入自定义菜单";
        int row=options.indexOf(IllgramMenuOptions.REPEAT);
        // 只点击实际可见的行，不能直接向私有处理器注入隐藏动作编号。
        if (row>=0) clickRow(row);
        boolean started=preview || illgramRepeating();
        syncDraft("异端新稿");
        TLRPC.DraftMessage latest=incoming;
        if (callback) onMessageSend(null,true,0,0,0);
        else hideFieldPanel(false);
        pause();
        assert forwardSends==0 && syncForwards==0 : "其他发送回调带出了复读";
        assert writes==0 && clears==0 && incoming==latest && messageEditText.text.equals("异端新稿");
        assert row<0 && !items.contains("复读") && !icons.contains(R.drawable.msg_retry) && !started;
    }
    public static void main(String[] args) {
        IllgramFeatures.enabled=true;
        for (int order : new int[]{0, 1775932, 3628799}) {
            IllgramFeatures.order=order;
            for (int hidden : new int[]{0, 8}) {
                IllgramFeatures.hidden=hidden;
                new ChatActivity().check(false);
                new ChatActivity().check(true);
            }
        }
    }
}
"""
