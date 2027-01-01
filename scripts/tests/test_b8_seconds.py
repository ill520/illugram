# SPDX-License-Identifier: GPL-2.0-or-later
"""离线运行固定宿主的气泡时间和复用判断，测试替身仅提供格式与合成消息。"""
import os
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


class SecondsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        layer = "b8-seconds"
        if os.getenv("ILLGRAM_SECONDS_BASELINE") == "1":
            layers["CORE"] = tuple(p for p in layers["CORE"] if p != layer)
        elif layer not in layers["CORE"]:
            layers["CORE"] += (layer,)
        cls.jdk = tools["jdk_bin"]()
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        cls.cell, locale = tools["patched_sources"](prefix + "ui/Cells/ChatMessageCell.java",
                                                    prefix + "messenger/LocaleController.java")
        start = cls.cell.index("public static String timeString(")
        end = cls.cell.index("void measureTime(", start)
        begin = cls.cell.index("boolean pollChanged = false;", cls.cell.index("private void setMessageContent("))
        after = cls.cell.index("if (!messageIdChanged && currentMessageObject != null)", begin)
        code = PROBE.replace("@FORMAT@", cls.cell[start:end]).replace("@REBIND@", cls.cell[begin:after])
        attach = cls.cell.index("if (messageObjectToSet != null) {\n            messageObjectToSet.animateComments")
        code = code.replace("@ATTACH@", cls.cell[attach:cls.cell.index("if (checkBox != null)", attach)])
        cls.locale = locale
        cls.tmp = tempfile.TemporaryDirectory(prefix="illgram-seconds-")
        cls.addClassCleanup(cls.tmp.cleanup)
        cls.root = Path(cls.tmp.name)
        java = cls.root / "Seconds.java"
        java.write_text(code, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-cp", cls.root, "-d", cls.root, java], check=True, timeout=30)

    def run_case(self, case):
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "org.telegram.ui.Seconds", case],
                       check=True, timeout=10)

    def test_sent_time_and_locale(self):
        self.assertIn('is24HourFormat ? "HH:mm:ss" : "h:mm:ss a"', self.locale)
        self.run_case("sent")

    def test_special_labels(self):
        self.run_case("special")

    def test_album_source_and_invalid_dates_keep_minutes(self):
        self.run_case("album")

    def test_cached_cell_reattaches_without_pending_message(self):
        self.run_case("attach")

    def test_rebind_and_measure(self):
        start = self.cell.index("void measureTime(")
        self.assertLess(self.cell.index("timeString = timeString(currentMessageObject,", start),
                        self.cell.index("Theme.chat_timePaint.measureText(currentTimeString,", start))
        self.run_case("rebind")


PROBE = """
package org.telegram.ui;
import java.time.*;
import java.time.format.*;
import java.util.Locale;
class IllgramFeatures {
    static boolean enabled;
    static boolean on(String key) { return "seconds".equals(key) && enabled; }
}
class Seconds {
    static class R { static class string { static int EditedMessage; } }
    static String getString(int id) { return "edited"; }
    static class TLRPC { static class TL_messageMediaWidget {} }
    static class Meta {
        int date = 1700000007, saved_date;
        boolean video_processing_pending;
        Meta fwd_from;
    }
    static class MessageObject {
        boolean notime, scheduled, isRepostPreview, isSaved, sponsor, animateComments;
        int currentAccount, realDate;
        Meta messageOwner = new Meta();
        boolean isSponsored() { return sponsor; }
        boolean isQuickReply() { return false; }
        boolean isWelcomeMessage() { return false; }
        boolean isEditing() { return false; }
        static Object getMedia(Meta owner) { return null; }
    }
    static class AppGlobalConfig {
        static boolean primary;
        static AppGlobalConfig getInstance(int id) { return new AppGlobalConfig(); }
        AppGlobalConfig messagePrimaryEditedDate = this;
        boolean get() { return primary; }
    }
    static class ConnectionsManager {
        static ConnectionsManager getInstance(int id) { return new ConnectionsManager(); }
        int getCurrentTime() { throw new AssertionError(); }
    }
    static class Clock {
        final String pattern;
        Clock(String format) { pattern = format; }
        String format(long millis) {
            return DateTimeFormatter.ofPattern(pattern, Locale.US).withZone(ZoneOffset.UTC)
                .format(Instant.ofEpochMilli(millis));
        }
    }
    static class LocaleController {
        static boolean ampm;
        static LocaleController getInstance() { return new LocaleController(); }
        Clock getFormatterDay() { return new Clock(ampm ? "h:mm a" : "HH:mm"); }
        Clock getFormatterDayWithSeconds() { return new Clock(ampm ? "h:mm:ss a" : "HH:mm:ss"); }
        static String formatPmEditedDate(int when) { return "edit " + when; }
        static String formatSmallDateChat(int when) { return "day"; }
        static String formatSeenDate(int when) { return "seen " + when; }
    }
    @FORMAT@
    MessageObject messageObjectToSet, currentMessageObject;
    Object groupedMessagesToSet, currentMessagesGroup;
    boolean bottomNearToSet, topNearToSet, firstInChatToSet, lastInChatListToSet;
    boolean pinnedBottom, pinnedTop, firstInChat, lastInChatList;
    int binds;
    void setMessageContent(MessageObject msg, Object group, boolean bottom, boolean top, boolean first, boolean last) {
        assert msg != null;
        binds++;
        currentMessageObject = msg;
        rebind(false);
    }
    void attach() { @ATTACH@ }
    boolean rebind(boolean messageChanged) {
        @REBIND@
        return messageChanged;
    }
    public static void main(String[] args) {
        MessageObject a = new MessageObject(), b = new MessageObject();
        a.messageOwner.date -= 65;
        switch (args[0]) {
        case "sent":
            assert timeString(a,b,false,0).equals("22:13");
            IllgramFeatures.enabled = true;
            assert timeString(a,b,false,0).equals("22:13:27");
            assert timeString(a,b,true,0).equals("edited 22:13:27");
            LocaleController.ampm = true;
            assert timeString(a,b,false,0).equals("10:13:27 PM");
            IllgramFeatures.enabled = false;
            assert timeString(a,b,false,0).equals("10:13 PM");
            break;
        case "album":
            IllgramFeatures.enabled = true;
            b.scheduled = true;
            assert timeString(a,b,false,0).equals("22:13");
            b.scheduled = false;
            b.messageOwner.video_processing_pending = true;
            assert timeString(a,b,false,0).equals("22:13");
            b.messageOwner.video_processing_pending = false;
            for (int when : new int[]{0,-1,0x7ffffffe,0x7fffffff}) {
                b.messageOwner.date = when;
                assert timeString(a,b,false,0).equals(LocaleController.getInstance().getFormatterDay().format(when * 1000L));
            }
            b.messageOwner.date = 1700000007;
            assert timeString(a,b,false,0).equals("22:13:27") : "album seconds missing";
            break;
        case "special":
            IllgramFeatures.enabled = true;
            a.scheduled = true;
            assert timeString(a,b,false,0).equals("22:13");
            a.messageOwner.date = 0x7ffffffe;
            assert timeString(a,b,false,0).isEmpty();
            a.scheduled = false;
            a.messageOwner.video_processing_pending = true;
            assert timeString(a,b,false,0).equals("22:13");
            a.messageOwner.video_processing_pending = false;
            a.isRepostPreview = true;
            assert timeString(a,b,false,0).equals("day, 22:13");
            a.isRepostPreview = false;
            AppGlobalConfig.primary = true;
            assert timeString(a,b,true,333).equals("edit 333");
            a.isSaved = true;
            a.messageOwner.fwd_from = new Meta();
            a.messageOwner.fwd_from.saved_date = 777;
            assert timeString(a,b,false,0).equals("seen 777");
            a.sponsor = true;
            assert timeString(a,b,false,0).isEmpty();
            break;
        case "attach":
            Seconds cached = new Seconds();
            cached.currentMessageObject = a;
            cached.attach();
            assert cached.binds == 0;
            IllgramFeatures.enabled = true;
            cached.attach();
            assert cached.binds == 1 && cached.currentMessageObject == a;
            cached.attach();
            assert cached.binds == 1;
            IllgramFeatures.enabled = false;
            cached.messageObjectToSet = b;
            cached.attach();
            assert cached.binds == 2 && cached.currentMessageObject == b;
            break;
        case "rebind":
            Seconds row = new Seconds();
            assert !row.rebind(false);
            IllgramFeatures.enabled = true;
            assert row.rebind(false);
            assert !row.rebind(false);
            assert row.rebind(true);
            IllgramFeatures.enabled = false;
            assert row.rebind(false);
            break;
        default: throw new AssertionError();
        }
    }
}
"""
