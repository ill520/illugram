# SPDX-License-Identifier: GPL-2.0-or-later
"""离线运行补丁后宿主的正式方法，文件和进度用合成数据。"""
import tempfile
import unittest

from b8_sources import PACKAGE, compile_run
from mercury_sources import patched_sources


def method(source, signature, indent=4):
    start = source.index(signature)
    stop = "\n" + " " * indent + "}"
    return source[start:source.index(stop, start) + len(stop)] + "\n"


def probe(body, key):
    switch = """
package org.telegram.ui;
public class IllgramFeatures {
    public static boolean enabled;
    public static boolean on(String name) {
        assert name.equals("KEY") : name;
        return enabled;
    }
}
"""
    with tempfile.TemporaryDirectory(prefix="media") as tmp:
        compile_run(tmp, {"Probe.java": body, "IllgramFeatures.java": switch.replace("KEY", key)}, "Probe")


class MediaModulesTest(unittest.TestCase):
    def test_cached_row_refreshes_read_state_on_attach(self):
        source, = patched_sources(PACKAGE + "Cells/DialogCell.java")
        attach = method(source, "protected void onAttachedToWindow()")
        block = attach[attach.index("refreshIllgramHighlights();"):attach.index("avatarImage.onAttachedToWindow();")]
        probe(CACHED_ROW.replace("// ATTACH", block), "unreadhighlight")

    def test_hide_recent_files(self):
        source, = patched_sources(PACKAGE + "Components/ChatAttachAlertDocumentLayout.java")
        adapter = source[source.index("private class ListAdapter extends"):]
        methods = "".join(method(adapter, signature, 8) for signature in (
            "public int getItemCount()", "public ListItem getItem(int position)",
            "public int getItemViewType(int position)"))
        search = method(source, "public void search(final String query, boolean reset)", 8)
        copy = search[search.index("final ArrayList<ListItem> copy ="):search.index("boolean hasFilters =")]
        self.assertIn("listAdapter.recentItems", copy)
        show = method(source, "private boolean shouldHideRecentFiles()") + method(source, "public void onShow(")
        probe(FILES.replace("// ADAPTER", methods).replace("// SEARCH", copy)
              .replace("// SHOW", show), "hiderecentfiles")

    def test_download_percent(self):
        source, = patched_sources(PACKAGE + "Cells/SharedDocumentCell.java")
        methods = "".join(method(source, signature) for signature in (
            "private void updateDateView()", "public void onProgressDownload(",
            "public void onSuccessDownload(", "public void onFailedDownload("))
        self.assertIn("updateDateView();", methods)
        probe(DOWNLOAD.replace("// METHODS", methods), "downloadpercent")

    def test_reused_document_progress(self):
        source, = patched_sources(PACKAGE + "Cells/SharedDocumentCell.java")
        bind = method(source, "public void setDocument(MessageObject messageObject, boolean divider)")
        probe(REUSE.replace("// BIND", bind[:bind.index("TLRPC.Document document =")] + "}"),
              "downloadpercent")

    def test_double_tap_video(self):
        source, = patched_sources(PACKAGE + "PhotoViewer.java")
        helper = "private int illgramSeekStepMs()"
        methods = method(source, helper) if helper in source else ""
        methods += method(source, "private boolean canDoubleTapSeekVideo(")
        methods += method(source, "public boolean onDoubleTap(MotionEvent e)")
        probe(VIDEO.replace("// METHODS", methods), "seekfive")


CACHED_ROW = r"""
import org.telegram.ui.IllgramFeatures;
class Probe {
    static class MessagesController { static int UPDATE_MASK_READ_DIALOG_MESSAGE = 256; }
    boolean illgramUnreadHighlight, home = true;
    long currentDialogId = 17;
    int updates, unreadCount = 1;
    boolean illgramHomeRow() { return home; }
    void refreshIllgramHighlights() { illgramUnreadHighlight = IllgramFeatures.on("unreadhighlight"); }
    void update(int mask, boolean animated) {
        assert mask == MessagesController.UPDATE_MASK_READ_DIALOG_MESSAGE && !animated;
        updates++;
        unreadCount = 0;
    }
    void attach() {
        // ATTACH
    }
    public static void main(String[] args) {
        Probe row = new Probe();
        row.attach();
        assert row.updates == 0;
        IllgramFeatures.enabled = true;
        row.attach();
        assert row.updates == 1 && row.unreadCount == 0 : "重挂仍保留离屏时的未读状态";
        row.home = false;
        row.attach();
        row.home = true;
        row.currentDialogId = 0;
        row.attach();
        assert row.updates == 1;
    }
}
"""


REUSE = r"""
import org.telegram.ui.IllgramFeatures;
class Probe {
    record MessageObject(int getId) {}
    MessageObject message = new MessageObject(7);
    boolean needDivider, loaded, loading;
    long downloadedSize = 42;
    // BIND
    public static void main(String[] args) {
        Probe p = new Probe();
        p.setDocument(new MessageObject(8), true);
        assert p.downloadedSize == 42;
        IllgramFeatures.enabled = true;
        p.setDocument(new MessageObject(9), true);
        assert p.downloadedSize == 0 : "换文件后仍显示前一个文件的 " + p.downloadedSize + " 字节";
    }
}
"""


VIDEO = r"""
import org.telegram.ui.IllgramFeatures;
class Probe {
    record MotionEvent(float getX, float getY) {}
    static class C { static final long TIME_UNSET = Long.MIN_VALUE + 1; }
    static class AndroidUtilities {
        static int statusBarHeight;
        static class displaySize { static int x, y; }
    }
    Probe videoPlayer = this, photoViewerWebView, videoForwardDrawable = this;
    Probe containerView = this, videoPlayerSeekbar = this, videoPlayerSeekbarView = this;
    Probe[] photoProgressViews = new Probe[1];
    int PROGRESS_NONE, backgroundState, animationStartTime, animationInProgress;
    boolean videoPlayerControlVisible = true, canZoom = true, doubleTap, left, controllable;
    float scale = 1, translationX, translationY, minX, maxX, minY, maxY, progress;
    long position, duration, seek, delta;
    int getContainerViewWidth() { return 300; }
    int getContainerViewHeight() { return 200; }
    long getCurrentVideoPosition() { return position; }
    long getVideoDuration() { return duration; }
    boolean isControllable() { return controllable; }
    boolean isVisible() { return false; }
    void setOneShootAnimation(boolean v) {}
    void setLeftSide(boolean v) { left = v; }
    void addTime(long ms) { delta += ms; }
    void seekVideoOrWebTo(long ms) { seek = ms; }
    void invalidate() {}
    void setProgress(float value, boolean animated) { progress = value; }
    int dp(int x) { return x; }
    void updateMinMax(float value) {}
    void animateTo(float value, float x, float y, boolean animated) { scale = value; }
    void hidePressedDrawables() {}
    // METHODS
    void tap(int x, long start, long total, long expected, long animation) {
        position = start; duration = total; seek = -1; delta = 0; scale = 1; doubleTap = false;
        onDoubleTap(new MotionEvent(x, 100));
        assert seek == expected : "预期跳到 " + expected + " 毫秒，实际 " + seek;
        assert delta == animation : "动画 " + delta;
        if (seek >= 0) {
            assert left == (x < 100);
            assert progress == seek / (float) total && !doubleTap;
        }
    }
    public static void main(String[] args) {
        Probe p = new Probe();
        p.tap(200, 12000, 30000, 22000, 10000);
        p.tap(99, 12000, 30000, 2000, 10000);
        p.tap(200, 20000, 30000, -1, 0);
        IllgramFeatures.enabled = true;
        p.tap(200, 12000, 30000, 17000, 5000);
        p.tap(99, 12000, 30000, 7000, 5000);
        p.tap(99, 999, 30000, -1, 0);
        p.tap(99, 1000, 30000, 0, 5000);
        p.tap(200, 24999, 30000, 29999, 5000);
        p.tap(200, 25000, 30000, -1, 0);
        p.tap(200, 2000, 15000, -1, 0);
        p.tap(200, 2000, 15001, 7000, 5000);
        p.tap(99, C.TIME_UNSET, 30000, -1, 0);
        p.tap(100, 12000, 30000, -1, 0);
        assert p.doubleTap && p.scale == 3;
        p.tap(199, 12000, 30000, -1, 0);
        p.videoPlayer = null; p.photoViewerWebView = p;
        p.tap(200, 12000, 30000, -1, 0);
        p.controllable = true;
        p.tap(200, 12000, 30000, 17000, 5000);
        p.videoPlayerControlVisible = false;
        p.tap(200, 12000, 30000, -1, 0);
    }
}
"""


FILES = r"""
import java.util.*;
import org.telegram.ui.IllgramFeatures;
class Probe {
    static class ChatAttachAlert { static class AttachAlertLayout {} }
    static class ListItem {}
    class Adapter {
        ArrayList<ListItem> items = new ArrayList<>(), recentItems = new ArrayList<>(), history = new ArrayList<>();
        // ADAPTER
    }
    Adapter listAdapter = new Adapter();
    boolean isSoundPicker, allowMusic, hideRecentFiles;
    ArrayList<Object> selectedFiles = new ArrayList<>(), selectedMessages = new ArrayList<>(),
            selectedFilesOrder = new ArrayList<>(), currentSearchFilters = new ArrayList<>();
    Probe layoutManager = this, searchAdapter = this;
    static class R { static class string { static int SelectFile; } }
    static class LocaleController { static String getString(int id) { return ""; } }
    void listRoots() {}
    void updateSearchButton() {}
    void updateEmptyView() {}
    void setHeaderTitle(String text) {}
    void scrollToPositionWithOffset(int row, int offset) {}
    // SHOW
    List<ListItem> searchItems() {
        // SEARCH
        return copy;
    }
    public static void main(String[] args) { new Probe().check(); }
    void check() {
        Adapter a = listAdapter;
        ListItem folder = new ListItem(), first = new ListItem(), second = new ListItem();
        a.items.add(folder);
        a.recentItems.addAll(List.of(first, second));
        onShow(null);
        assert a.getItemCount() == 6 && a.getItem(3) == first && a.getItem(4) == second;
        assert a.getItemViewType(1) == 2 && a.getItemViewType(2) == 0;
        IllgramFeatures.enabled = true;
        onShow(null);
        assert a.getItemCount() == 2 : "隐藏后仍有最近分区，含底部占位共 " + a.getItemCount() + " 行";
        assert a.getItem(0) == folder && a.getItemViewType(1) == 3;
        assert a.getItem(3) == null && a.getItem(4) == null;
        assert searchItems().equals(List.of(first, second, folder));
        a.history.add(folder);
        assert a.getItemCount() == 2 && searchItems().equals(List.of(folder));
        isSoundPicker = true;
        onShow(null);
        assert a.getItemCount() == 6 && a.getItem(3) == first;
        isSoundPicker = false;
        allowMusic = true;
        onShow(null);
        assert a.getItemCount() == 6 && a.getItem(4) == second;
        allowMusic = false;
        onShow(null);
        assert a.getItemCount() == 2;
        IllgramFeatures.enabled = false;
        onShow(null);
        assert a.getItemCount() == 6 && a.getItem(3) == first;
        a.recentItems.clear();
        assert a.getItemCount() == 2;
    }
}
"""


DOWNLOAD = r"""
import java.util.*;
import java.math.BigInteger;
import org.telegram.ui.IllgramFeatures;
class Probe {
    long downloadedSize, size = 400;
    int viewType, date, VISIBLE, VIEW_TYPE_GLOBAL_SEARCH = 1;
    String dotSpan = "·", text;
    Probe message = this, messageOwner = this, dateTextView = this, progressView = this;
    Probe rightDateTextView;
    Probe getDocument() { return this; }
    int getVisibility() { return VISIBLE; }
    void setProgress(float p, boolean animate) {}
    void updateFileExistIcon(boolean animate) {}
    void setText(Object value) { text = value.toString(); }
    Object getPaint() { return null; }
    static class R { static class string { static int formatDateAtTime; } }
    static class LocaleController {
        static LocaleController getInstance() { return new LocaleController(); }
        LocaleController getFormatterYear() { return this; }
        LocaleController getFormatterDay() { return this; }
        String format(Date date) { return ""; }
        static String formatString(Object... args) { return "时间"; }
        static String stringForMessageListDate(int date) { return "日期"; }
    }
    static class AndroidUtilities { static String formatFileSize(long n) { return n + "B"; } }
    static class SpannableStringBuilder { StringBuilder append(String s) { return new StringBuilder(s); } }
    static class FilteredSearchView { static String createFromInfoString(Object... args) { return "来源"; } }
    // METHODS
    public static void main(String[] args) { new Probe().check(); }
    void check() {
        rightDateTextView = new Probe();
        onProgressDownload("sample", 100, 400);
        assert text.equals("100B / 400B, 时间") : text;
        IllgramFeatures.enabled = true;
        onProgressDownload("sample", 100, 400);
        assert text.equals("25% 100B / 400B, 时间") : text;
        onFailedDownload("sample", true);
        assert text.equals("400B, 时间") : text;
        onProgressDownload("sample", 399, 400);
        assert text.startsWith("99% ") : text;
        onSuccessDownload("sample");
        assert text.equals("400B, 时间") : text;
        viewType = VIEW_TYPE_GLOBAL_SEARCH;
        onProgressDownload("sample", 1, 400);
        assert text.equals("0% 1B / 400B · 来源") && rightDateTextView.text.equals("日期") : text;
        size = Long.MAX_VALUE;
        onProgressDownload("sample", size - 1, size);
        assert text.startsWith("99% ") : text;
        onProgressDownload("sample", size / 2, size);
        assert text.startsWith("49% ") : text;
        for (long[] pair : new long[][] {{1, 0}, {1, -1}, {-1, 400}, {0, 400}, {400, 400}, {401, 400}}) {
            size = pair[1];
            onProgressDownload("sample", pair[0], size);
            assert !text.contains("%") : text;
        }
    }
}
"""
