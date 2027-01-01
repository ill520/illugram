# SPDX-License-Identifier: GPL-2.0-or-later
"""H-08：按交付顺序执行论坛菜单、切话题回填和跨聊天转发，不伪造隐藏动作的点击。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from b8_sources import PACKAGE, compile_run
from mercury_sources import LAYERS, patched_sources
from test_b8_menu import CHAT, HOST, draft_callbacks, release_menu_sources, section


class RepeatTopicTest(unittest.TestCase):
    def test_release_forum_draft_and_forward(self):
        chat, field, media = patched_sources(CHAT, PACKAGE + "Components/ChatActivityEnterView.java",
                "TMessagesProj/src/main/java/org/telegram/messenger/MediaDataController.java")
        with tempfile.TemporaryDirectory(prefix="repeat-topic-") as tmp:
            path = PACKAGE + "IllgramMenuOptions.java"
            subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + path,
                            *(LAYERS["LAYERS"] / (name + ".patch") for name in LAYERS["CORE"])],
                           cwd=tmp, check=True)
            menu = (Path(tmp) / path).read_text(encoding="utf-8")
            constants = re.findall(r"public final static int OPTION_(?:COPY|EDIT|TRANSLATE|REPLY|FORWARD|DELETE) = \d+;", chat)
            methods = section(chat, "private boolean illgramOrdinaryMessage(", "private void processSelectedOption(")
            gate = section(chat, "if (!suggestEdit && selectedObject != null && optionsView == null",
                           "if (options.isEmpty() && optionsView == null)")
            has_text = section(field, "public boolean hasText() {", "\n    }") + "\n    }"
            # 将通用单草稿替身换为宿主实际选择草稿的分支，话题 42 有稿，键 0 无稿。
            read = section(chat[chat.index("public void applyDraftMaybe(boolean canClear, boolean forceSet)"):],
                           "TLRPC.DraftMessage draftMessage = null;", "chatActivityEnterView.setRichDraftPreview(")
            template = "Long topicId=null;\n        TLRPC.DraftMessage draftMessage=incoming;"
            callbacks = draft_callbacks(chat, field, media)
            self.assertEqual(callbacks.count(template), 1)
            callbacks = callbacks.replace(template, read, 1)
            callbacks = callbacks.replace("thread==threadMessageId;return incoming;",
                                          "thread==threadMessageId;return thread==42 ? incoming : null;")
            switch = section(chat, "topicsTabs.setOnTopicSelected(", "topicsTabs.setOnDialogSelected(")
            save = section(switch, "saveDraft();", "startLoadFromMessageId =")
            restore = section(switch, "hideFieldPanel(true);", "if (chatActivityEnterView != null)")
            preview = section(chat, "if (request != null) {\n                        chatActivity.illgramShowForward(",
                              "if (chatActivity.getDialogId() == getDialogId()")
            probe = (HOST + "\n".join(constants) + methods + has_text + callbacks
                     + "void render() {" + gate + "}"
                     + "void allTopics() {" + save + "threadMessageId=0;" + restore + "}"
                     + "boolean forwardTo(ChatActivity chatActivity) { IllgramForward request=forwardRequest();"
                     + "if (request!=null && !illgramForwardValid(request,null)) return false;" + preview + "return true;}"
                     + CASES)
            compile_run(tmp, {**release_menu_sources(menu), "ChatActivity.java": probe}, "ChatActivity")


CASES = """
    record Pair<A,B>(A first,B second) {}
    int forumReads;
    boolean isForumInViewAsMessagesMode(){return currentChat!=null && threadMessageId==0;}
    Pair<Long,TLRPC.DraftMessage> getOneThreadDraft(long did){
        assert did==dialog_id;
        forumReads++;
        return incoming==null ? null : new Pair<>(42L,incoming);
    }
    void menu(){
        icons.clear(); items.clear(); options.clear();
        icons.add(1); items.add("转发"); options.add(OPTION_FORWARD);
        render();
        assert options.contains(OPTION_FORWARD) && options.contains(IllgramMenuOptions.WITHOUT_SENDER);
        assert !options.contains(IllgramMenuOptions.REPEAT) && !items.contains("复读");
        assert !preview && !illgramRepeating() && !illgramRepeatDeferred;
    }
    void openForum(){
        currentChat=new Object();
        menu();
        syncDraft("异端话题更新");
        assert getDraft(dialog_id,0)==null && forumReads==1;
        assert messageEditText.text.equals("异端话题更新") && clears==0 && writes==0;
        assert syncForwards==0 && forwardSends==0;
    }
    void forum(boolean anonymous){
        currentChat=new Object();
        threadMessageId=42;
        menu();
        syncDraft("话题草稿");
        TLRPC.DraftMessage original=incoming;
        assert messageEditText.text.equals(original.message) && forumReads==0;
        allTopics();
        assert getDraft(dialog_id,0)==null && forumReads==1 && messageEditText.text.equals(original.message);
        menu();
        ChatActivity target=new ChatActivity();
        target.dialog_id=19;
        target.selectedObject=selectedObject;
        fmessages.add(selectedObject);
        hideSenderFlag=anonymous;
        assert forwardTo(target) && target.preview && !target.illgramRepeating();
        assert anonymous==(target.messagePreviewParams!=null && target.messagePreviewParams.hideForwardSendersName);
        assert !target.hasText() && target.syncForwards==0 && target.forwardSends==0;
        assert incoming==original && writes==0 && clears==0 && syncForwards==0 && forwardSends==0;
        assert messageEditText.text.equals(original.message);
    }
    public static void main(String[] args){
        IllgramFeatures.enabled=true;
        new ChatActivity().openForum();
        for (boolean anonymous : new boolean[]{false,true}) new ChatActivity().forum(anonymous);
    }
}
"""
