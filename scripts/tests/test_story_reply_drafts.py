# SPDX-License-Identifier: GPL-2.0-or-later
"""在合成账号中重放宿主动态回复读写，不启动客户端。"""
import subprocess
import tempfile
import unittest
from pathlib import Path

from mercury_sources import jdk_bin, patched_sources


def block(source, start, end):
    offset = source.index(start)
    return source[offset:source.index(end, offset)]


class StoryReplyDrafts(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        path = "TMessagesProj/src/main/java/org/telegram/ui/Stories/"
        viewer, cls.peer = patched_sources(path + "StoryViewer.java", path + "PeerStoriesView.java")
        fields = block(viewer, "    private static final LongSparseArray<CharSequence> replyDrafts", ";") + ";" if (
            "LongSparseArray<CharSequence> replyDrafts" in viewer
        ) else block(viewer, "    // 动态回复按账号", "    public void saveDraft(")
        methods = block(viewer, "    public void saveDraft(", "    public void onResume()")
        cls.temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.temp.cleanup)
        cls.path = Path(cls.temp.name)
        source = """
import java.util.*;
public class Probe {
    static class LongSparseArray<T> extends HashMap<Long,T> {
        T get(long k, T fallback) { return getOrDefault(k, fallback); }
    }
    static class UserConfig {
        static final long[] owners = {11, 22};
        int slot;
        static UserConfig getInstance(int i) { UserConfig c = new UserConfig(); c.slot = i; return c; }
        long getClientUserId() { return owners[slot]; }
    }
    static class TextUtils {
        static boolean isEmpty(CharSequence s) { return s == null || s.length() == 0; }
        static CharSequence stringOrSpannedString(CharSequence s) { return s.toString(); }
    }
    static class TL_stories {
        static class StoryItem {
            int id; long dialogId;
            StoryItem(long d, int n) { dialogId = d; id = n; }
        }
    }
    int currentAccount;
    %s
    %s
    public static void main(String[] args) {
        Probe a = new Probe(), b = new Probe();
        b.currentAccount = 1;
        TL_stories.StoryItem x = new TL_stories.StoryItem(1, 2);
        TL_stories.StoryItem y = new TL_stories.StoryItem(65536, 1);
        StringBuilder draft = new StringBuilder("甲");
        a.saveDraft(1, x, draft);
        assert "甲".contentEquals(a.getDraft(1,x));
        switch (args[0]) {
            case "账号":
                assert b.getDraft(1,x).length() == 0;
                b.saveDraft(1,x,"乙");
                a.clearDraft(1,x);
                assert "乙".contentEquals(b.getDraft(1,x));
                UserConfig.owners[1] = 33;
                assert b.getDraft(1,x).length() == 0;
                break;
            case "同号":
                assert a.getDraft(65536,y).length() == 0;
                a.saveDraft(65536,y,"乙");
                a.clearDraft(1,x);
                assert "乙".contentEquals(a.getDraft(65536,y));
                break;
            case "快照":
                draft.append("乙");
                assert "甲".contentEquals(a.getDraft(1,x));
                a.saveDraft(1,x,"");
                assert a.getDraft(1,x).length() == 0;
                break;
            case "归属":
                a.saveDraft(23,x,"错误目标");
                assert a.getDraft(23,new TL_stories.StoryItem(23,2)).length() == 0;
                UserConfig.owners[0] = 0;
                assert a.getDraft(1,x).length() == 0;
                break;
        }
    }
}
""" % (fields, methods)
        (cls.path / "Probe.java").write_text(source, encoding="utf-8")
        subprocess.run([jdk_bin() / "javac", "-encoding", "UTF-8", "Probe.java"],
                       cwd=cls.path, check=True, timeout=30)

    def test_identity_and_snapshot(self):
        for case in ("账号", "同号", "快照", "归属"):
            with self.subTest(case=case):
                subprocess.run([jdk_bin() / "java", "-ea", "Probe", case],
                               cwd=self.path, check=True, timeout=15)

    def test_target_change(self):
        switch = block(self.peer, "    private void updatePosition(boolean preload)", "storyCaptionView.captionTextview.setText(")
        self.assertIn("oldStoryItem.dialogId == dialogId", switch)
        self.assertIn("oldStoryItem.id == currentStory.storyItem.id", switch)
        delayed = block(self.peer, "public void onMessageSend(CharSequence", "public void needSendTyping()")
        self.assertIn("sentStory == currentStory.storyItem", delayed)
        self.assertIn("sentDialog == dialogId", delayed)
        self.assertIn("sentAccount == currentAccount", delayed)
        self.assertIn("saveReplyBeforeSwitch", self.peer)
