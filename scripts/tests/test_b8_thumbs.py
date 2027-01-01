# SPDX-License-Identifier: GPL-2.0-or-later
"""G03 · 从固定宿主抽取实际布局、绘制条件，JDK 17 下用合成列表行回放。"""
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest


CELL = "TMessagesProj/src/main/java/org/telegram/ui/Cells/DialogCell.java"
LAYER = "b8-thumbs"


def section(source, start, end):
    pos = source.index(start)
    return source[pos:source.index(end, pos)]


def probe(source, name):
    # 对照版与新版使用同样的入口及断言。保留原始缓存早退和缩略图占位语句。
    start = "private boolean shouldHideDialogThumbs()" if "private boolean shouldHideDialogThumbs()" in source else "public void buildLayout()"
    attach = section(source, "protected void onAttachedToWindow()", "animatedEmojiStack = AnimatedEmojiSpan.update")
    draw = re.search(r"if \((.*? && updateHelper.typingProgres != 1f)\) \{", source).group(1)
    width = re.search(r"messageWidth - dp\((12 \+ \([^\n]+?)\), TextUtils.TruncateAt.END", source).group(1)
    parts = {
        "CLASS": name,
        "FIELDS": section(source, "private int thumbsCount;", "private Paint thumbBackgroundPaint;"),
        "LAYOUT": section(source, start, "if (useForceThreeLines || SharedConfig.useThreeLinesLayout || true)"),
        "ATTACH": attach.split("resetPinnedArchiveState();", 1)[1],
        "APPLY": section(source, "private CharSequence applyThumbs(", "int topMessageTopicStartIndex;"),
        "DRAW": draw,
        "WIDTH": width,
    }
    code = HARNESS
    for key, body in parts.items():
        code = code.replace("@" + key + "@", body.replace("org.telegram.ui.", ""))
    return code


class DialogThumbsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        stack = layers["CORE"]
        layers["CORE"] = tuple(p for p in stack if p != LAYER)
        cls.before, = tools["patched_sources"](CELL)
        layers["CORE"] = stack if LAYER in stack else stack + (LAYER,)
        cls.after, = tools["patched_sources"](CELL)
        cls.jdk = tools["jdk_bin"]()
        tmp = tempfile.TemporaryDirectory(prefix="dialog-thumbs-")
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name)
        java = cls.root / "Thumbs.java"
        tabs = Path(__file__).resolve().parents[2] / "android/src/org/fluxgram/ui/HomeFilterTabs.java"
        java.write_text("import org.fluxgram.ui.HomeFilterTabs;\n" +
                        probe(cls.after, "Thumbs") + probe(cls.before, "Before"), encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-cp", cls.root, "-d", cls.root, tabs, java], check=True, timeout=30)

    def run_case(self, case, name="Thumbs"):
        return subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, name, case],
                              capture_output=True, text=True, timeout=10)

    def test_summary_scopes_and_negative_controls(self):
        result = self.run_case("scope")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_quick_tabs_and_adjacent_page_ids(self):
        for index, title in enumerate(("下界外", "未读", "提到我", "群组", "私聊", "未静音", "上界外")):
            with self.subTest(page=title):
                result = self.run_case("tab" + str(index))
                self.assertEqual(result.returncode, 0, result.stderr)

    def test_same_message_toggle_attach_and_reuse(self):
        result = self.run_case("toggle")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_pending_layout_on_cached_row_does_not_reveal_media(self):
        result = self.run_case("pending")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_removed_layer_exposes_image(self):
        old = self.run_case("toggle", "Before")
        self.assertNotEqual(old.returncode, 0)
        self.assertIn("AssertionError: thumbnail still visible", old.stderr)

    def test_no_change_to_media_loading_or_album_labels(self):
        def loading(s):
            return section(s, "public void updateMessageThumbs()", "public String getMessageNameString()")
        self.assertEqual(loading(self.before), loading(self.after))
        self.assertEqual(self.before.count("updateMessageThumbs();"), self.after.count("updateMessageThumbs();"))
        self.assertEqual(self.after.count("else if (thumbsCount > 1)"), 2)
        self.assertEqual(self.before.split("package ")[0], self.after.split("package ")[0])

    def test_text_slots_and_paint_share_one_layout_decision(self):
        s = self.after
        self.assertEqual(s.count('IllgramFeatures.on("thumbs")'), 1)
        layout = section(s, "public void buildLayout()", "private void updateThumbsPosition()")
        for following in ("if (!(messageString instanceof SpannableStringBuilder))",
                          "if (message.hasHighlightedWords() && !TextUtils.isEmpty(message.messageOwner.message))",
                          "messageWidth += dp((thumbsCount * (thumbSize + 2) - 2) + 5);"):
            self.assertIsNotNone(re.search(r"if \(visibleThumbCount\(\) > 0\) \{\s*" + re.escape(following), layout),
                                 following)
        self.assertIn("visibleThumbCount() > 0 && messageNameString != null", layout)
        self.assertIn("thumbLeft = avatarLeft - dp(11 + (visibleThumbCount()", layout)
        self.assertIn("if (visibleThumbCount() > 0)", section(s, "private void updateThumbsPosition()", "private CharSequence applyThumbs("))
        self.assertIn("if (visibleThumbCount() > 0 && updateHelper.typingProgres != 1f)", s)


HARNESS = """
class @CLASS@ {
    @FIELDS@
    boolean isDialogCell = true, isTopic, isSavedDialog, isSavedDialogCell, inPreviewMode, isShareToStoryCell;
    boolean insideCommunityList, insideCommunityListNoDialog, isTransitionSupport, updateLayout;
    int currentDialogFolderId, currentDialogCommunityId, folderId, dialogsType, thumbSize = 18, layouts;
    Object customDialog, encryptedChat;
    boolean[] thumbImageSeen = new boolean[3];
    DialogsActivity parentFragment = new DialogsActivity();
    static class DialogsActivity {
        static final int DIALOGS_TYPE_DEFAULT=0, DIALOGS_TYPE_FOLDER1=7, DIALOGS_TYPE_FOLDER2=8;
        boolean picker, archive, community, search;
        boolean isMainDialogList() { return !search; }
        boolean isArchive() { return archive; }
        boolean isCommunity() { return community; }
        DialogsActivity getArguments() { return this; }
        boolean getBoolean(String key, boolean fallback) { assert key.equals("onlySelect"); return picker; }
    }
    static class IllgramFeatures {
        static boolean on;
        static int reads;
        static boolean on(String key) { assert key.equals("thumbs"); reads++; return on; }
    }
    static class Update {
        boolean dirty = true;
        float typingProgres;
        boolean update() { boolean value = dirty; dirty = false; return value; }
    }
    Update updateHelper = new Update();
    int dp(int n) { return n; }
    int getMeasuredWidth() { return 360; }
    void invalidate() {}
    void attach() { @ATTACH@ }
    @LAYOUT@
        layouts++;
    }
    static class FixedWidthSpan { int width; FixedWidthSpan(int w) { width=w; } }
    static class Spanned { static int SPAN_EXCLUSIVE_EXCLUSIVE=1; }
    static class SpannableStringBuilder implements CharSequence {
        String text;
        int width;
        static SpannableStringBuilder valueOf(CharSequence s) {
            var b = new SpannableStringBuilder(); b.text=s.toString(); return b;
        }
        public CharSequence subSequence(int a, int b) { return text.substring(a,b); }
        public char charAt(int i) { return text.charAt(i); }
        public int length() { return text.length(); }
        void insert(int pos, String s) { assert pos==0; text=s+text; }
        void setSpan(FixedWidthSpan span, int a, int b, int flags) { width=span.width; }
    }
    @APPLY@
    boolean draws() { return @DRAW@; }
    int reserved() { return @WIDTH@; }
    void check(boolean hidden) {
        buildLayout();
        assert draws() == !hidden : "thumbnail still visible";
        CharSequence text = applyThumbs("caption");
        if (hidden) {
            assert text.equals("caption") && reserved() == 15;
            for (boolean seen : thumbImageSeen) assert !seen;
        } else {
            assert ((SpannableStringBuilder)text).width == 63 && reserved() == 75;
        }
        assert thumbsCount == 3 && hasVideoThumb;
    }
    void run(String test) {
        thumbsCount=3; hasVideoThumb=true;
        check(false);
        java.util.Arrays.fill(thumbImageSeen, true);
        IllgramFeatures.on=true;
        if (test.startsWith("tab")) {
            int[] pages = {HomeFilterTabs.UNREAD - 1, HomeFilterTabs.UNREAD, HomeFilterTabs.MENTIONS,
                    HomeFilterTabs.GROUPS, HomeFilterTabs.PRIVATE, HomeFilterTabs.UNMUTED, HomeFilterTabs.UNMUTED + 1};
            int index = Integer.parseInt(test.substring(3));
            dialogsType = pages[index];
            check(index > 0 && index < pages.length - 1);
            IllgramFeatures.on = false;
            check(false);
        } else if (test.equals("pending")) {
            updateLayout = true;
            attach();
            assert !draws() : "cached image exposed before layout";
            for (boolean seen : thumbImageSeen) assert !seen;
            check(true);
            IllgramFeatures.on=false;
            attach();
            assert draws();
        } else if (test.equals("toggle")) {
            check(true);
            check(true);
            assert layouts == 2;
            int reads = IllgramFeatures.reads;
            for (int frame=0; frame<60; frame++) assert !draws();
            assert reads == IllgramFeatures.reads;
            IllgramFeatures.on=false;
            attach();
            assert layouts == 3 && draws();
            updateHelper.typingProgres=1;
            assert !draws();
            updateHelper.typingProgres=0;
            check(false);
            thumbsCount=0;
            assert !draws() && applyThumbs("text").equals("text");
        } else {
            for (int type : new int[]{0,7,8,2,16}) { dialogsType=type; check(type==0||type==7||type==8); }
            dialogsType=0;
            parentFragment.picker=true; check(false); parentFragment.picker=false;
            parentFragment.community=true; check(false); parentFragment.community=false;
            parentFragment.archive=true; check(false); parentFragment.archive=false;
            parentFragment.search=true; check(false); parentFragment.search=false;
            isSavedDialogCell=true; check(false); isSavedDialogCell=false;
            isTopic=true; check(false); isTopic=false;
            inPreviewMode=true; check(false); inPreviewMode=false;
            customDialog=this; check(false); customDialog=null;
            currentDialogFolderId=1; check(false); currentDialogFolderId=0;
            currentDialogCommunityId=1; check(false); currentDialogCommunityId=0;
            check(true);
            parentFragment=null; isDialogCell=false; check(false);
        }
    }
    public static void main(String[] args) { new @CLASS@().run(args[0]); }
}
"""
