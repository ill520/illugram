# SPDX-License-Identifier: GPL-2.0-or-later
"""群服务时间。提取真实宿主分支，使用合成消息和最小富文本替身。"""
import os
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


class ServiceTimeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        layer = "b8-servicetime"
        if os.getenv("ILLGRAM_SERVICETIME_BASELINE") == "1":
            layers["CORE"] = tuple(x for x in layers["CORE"] if x != layer)
        elif layer not in layers["CORE"]:
            layers["CORE"] += (layer,)
        cls.source, = tools["patched_sources"](
            "TMessagesProj/src/main/java/org/telegram/ui/Cells/ChatActionCell.java")
        src = cls.source
        build = src.index("    private void buildLayout() {")
        before = src.index("    private ColoredImageSpan upgradeIconSpan;")
        helper = src[src.index("\n", before):build]
        start = src.index("        CharSequence text = null;", build)
        setup = src[start:src.index("        if (messageObject != null) {", start)]
        end = src.index("        } else {\n            text = customText;", start)
        ordinary = src[src.rindex("                    text = AnimatedEmojiSpan.cloneSpans(", start, end):end]
        ordinary = ordinary[:ordinary.index("\n                }")]
        java = HARNESS.replace("@HELPER@", helper).replace("@SETUP@", setup).replace("@ORDINARY@", ordinary)
        bind = src.index("&& walletSendState != messageObject.messageOwner.send_state;")
        guard = src[src.index("\n", bind):src.index("        if (BuildVars.DEBUG_PRIVATE_VERSION", bind)]
        attach = src.index("        setStarsPaused(false);", src.index("protected void onAttachedToWindow()"))
        check = src[src.index("\n", attach):src.index("        animatedEmojiStack =", attach)]
        java = java.replace("@GUARD@", guard).replace("@ATTACH@", check)
        work = tempfile.TemporaryDirectory(prefix="illgram-servicetime-")
        cls.addClassCleanup(work.cleanup)
        cls.root = Path(work.name)
        cls.jdk = tools["jdk_bin"]()
        probe = cls.root / "Probe.java"
        probe.write_text(java, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-cp", cls.root, "-d", cls.root, probe], check=True, timeout=25)

    def run_case(self, name):
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "org.telegram.ui.Probe", name],
                       check=True, timeout=10)

    def test_group_actions_and_locale(self):
        self.run_case("actions")

    def test_links_do_not_extend_to_time(self):
        self.run_case("links")
        self.assertIn("!illgramServiceTime || off < messageObject.messageText.length()", self.source)
        self.assertIn("text = textLayout.getText();", self.source)

    def test_off_then_on_and_recycled_layout(self):
        self.run_case("toggle")
        self.assertIn("previousWidth != width || illgramServiceTime != illgramShowServiceTime(", self.source)

    def test_unchanged_and_changed_bind(self):
        self.run_case("bind")

    def test_attach_without_bind(self):
        self.run_case("attach")

    def test_cached_date_and_group_scope_changed_while_detached(self):
        self.run_case("cache")

    def test_excluded_rows_and_dates(self):
        self.run_case("excluded")

    def test_no_duplicate_or_blank_time(self):
        self.run_case("blank")


HARNESS = r"""
package org.telegram.ui;
import java.util.List;

class IllgramFeatures {
    static boolean enabled;
    public static boolean on(String key) { assert key.equals("servicetime"); return enabled; }
}

public class Probe {
    static class TLRPC {
        static class Message {
            int id=9, date=1800000000; boolean post;
            Object media; Peer peer_id=new TL_peerChat();
            MessageAction action=new TL_messageActionChatAddUser();
        }
        static class TL_messageService extends Message {}
        static class TL_messageMediaEmpty {}
        static class Peer { long chat_id, channel_id; }
        static class TL_peerChat extends Peer { TL_peerChat(){ chat_id=4; } }
        static class TL_peerChannel extends Peer { TL_peerChannel(){ channel_id=5; } }
        static class MessageAction {}
        static class TL_messageActionChatAddUser extends MessageAction {}
        static class TL_messageActionChatDeleteUser extends MessageAction {}
        static class TL_messageActionChatJoinedByLink extends MessageAction {}
        static class TL_messageActionChatJoinedByRequest extends MessageAction {}
        static class TL_messageActionChatEditTitle extends MessageAction {}
    }
    static class MessageObject {
        TLRPC.Message messageOwner=new TLRPC.TL_messageService();
        static final int TYPE_SUGGEST_PHOTO=99;
        int type;
        Object replyMessageObject;
        boolean forceUpdate;
        CharSequence messageText="小林加入了群聊";
        int currentAccount=2; long eventId; Object currentEvent;
        boolean isDateObject, notime, scheduled, preview, previewForward, sendPreview, isRepostPreview,
                isRepostVideoPreview, isSaved, paid, suggested;
        boolean isPaid(){ return paid; }
        boolean isPaidSuggestedPost(){ return suggested; }
    }
    static class ChatObject {
        static boolean isMegagroup(int account,long id){ return account==2 && id==5; }
    }
    static class LocaleController {
        static String clock="18:07";
        static LocaleController getInstance(){ return new LocaleController(); }
        LocaleController getFormatterDay(){ return this; }
        String format(long millis){
            if (millis==1800000060000L) return "18:08";
            assert millis==1800000000000L; return clock;
        }
    }
    static class TextUtils {
        static boolean isEmpty(CharSequence v){ return v==null || v.length()==0; }
        static boolean equals(CharSequence a,CharSequence b){
            return a==b || a!=null && b!=null && a.toString().contentEquals(b);
        }
        static int getTrimmedLength(CharSequence v){ return v.toString().trim().length(); }
        static boolean regionMatches(CharSequence a,int i,CharSequence b,int j,int n){
            return a.toString().regionMatches(i,b.toString(),j,n);
        }
    }
    static class AnimatedEmojiSpan { static CharSequence cloneSpans(CharSequence text){ return text; } }
    static class SpannableStringBuilder implements CharSequence {
        String s; Object link; int end;
        SpannableStringBuilder(String value){ s=value; }
        SpannableStringBuilder insert(int at,CharSequence prefix){
            assert at==0;
            if(prefix instanceof SpannableStringBuilder rich){ link=rich.link; end=rich.end; }
            s=prefix.toString()+s;
            return this;
        }
        public String toString(){return s;}
        public int length(){return s.length();}
        public char charAt(int i){return s.charAt(i);}
        public CharSequence subSequence(int a,int b){return s.subSequence(a,b);}
    }
    MessageObject currentMessageObject;
    CharSequence accessibilityText;
    record Layout(CharSequence text){ CharSequence getText(){ return text; } }
    Layout textLayout;
    int previousWidth=360, requests, layouts;
    void requestLayout(){ requests++; }
    void attach(){ @ATTACH@ }
    void rebind(MessageObject messageObject, boolean force){
        boolean walletStateChanged=false, hasReplyMessage=false;
        @GUARD@
        textLayout=new Layout(bind(messageObject));
        layouts++;
    }
    @HELPER@
    CharSequence bind(MessageObject value){
        currentMessageObject=value;
        @SETUP@
        @ORDINARY@
        return text;
    }
    public static void main(String[] args) throws Exception {
        Probe p=new Probe();
        MessageObject m=new MessageObject();
        assert p.bind(m)==m.messageText;
        IllgramFeatures.enabled=true;
        switch(args[0]){
          case "actions":
            for(TLRPC.MessageAction action: List.of(new TLRPC.TL_messageActionChatAddUser(),
                    new TLRPC.TL_messageActionChatDeleteUser(),new TLRPC.TL_messageActionChatJoinedByLink(),
                    new TLRPC.TL_messageActionChatJoinedByRequest(),new TLRPC.TL_messageActionChatEditTitle())){
                m.messageOwner.action=action;
                assert p.bind(m).toString().equals("小林加入了群聊 · 18:07");
            }
            m.messageOwner.peer_id=new TLRPC.TL_peerChannel();
            m.messageOwner.media=new TLRPC.TL_messageMediaEmpty();
            LocaleController.clock="6:07 PM";
            assert p.bind(m).toString().endsWith(" · 6:07 PM");
            break;
          case "links":
            SpannableStringBuilder name=new SpannableStringBuilder("来自小林");
            name.link=new Object(); name.end=name.length();
            m.messageText=name;
            CharSequence result=p.bind(m);
            assert result!=name && result.toString().equals("来自小林 · 18:07");
            assert result instanceof SpannableStringBuilder rich && rich.link==name.link && rich.end==4;
            assert m.messageText==name && name.toString().equals("来自小林");
            break;
          case "toggle":
            p.accessibilityText="旧文字";
            assert p.bind(m)!=m.messageText && p.accessibilityText==null;
            IllgramFeatures.enabled=false;
            assert p.bind(m)==m.messageText;
            break;
          case "bind":
            p.rebind(m,false);
            p.rebind(m,false);
            assert p.layouts==1:"repeated layout";
            m.messageText="群名已更改";
            p.rebind(m,false);
            assert p.layouts==2 && p.textLayout.text().toString().startsWith("群名已更改");
            LocaleController.clock="6:07 PM";
            p.rebind(m,false);
            assert p.layouts==3 && p.textLayout.text().toString().endsWith("6:07 PM");
            p.rebind(m,true);
            assert p.layouts==4;
            m.messageOwner.date+=60;
            p.rebind(m,false);
            assert p.layouts==5 && p.textLayout.text().toString().endsWith("18:08");
            IllgramFeatures.enabled=false;
            p.rebind(m,false); p.rebind(m,false);
            assert p.layouts==6 && p.textLayout.text()==m.messageText;
            m.messageText="新的群名";
            p.rebind(m,false);
            assert p.layouts==7;
            break;
          case "attach":
            IllgramFeatures.enabled=false;
            p.rebind(m,false);
            p.accessibilityText="旧文字";
            p.attach();
            assert p.requests==0 && p.accessibilityText!=null;
            IllgramFeatures.enabled=true;
            p.attach();
            assert p.requests==1 && p.previousWidth==0 && p.accessibilityText==null:"stale enabled";
            p.rebind(m,false); p.previousWidth=360;
            p.attach();
            assert p.requests==1;
            p.accessibilityText="旧时间";
            IllgramFeatures.enabled=false;
            p.attach();
            assert p.requests==2 && p.previousWidth==0 && p.accessibilityText==null:"stale disabled";
            break;
          case "cache":
            p.rebind(m,false);
            p.accessibilityText="旧时间";
            m.messageOwner.date+=60;
            p.attach();
            assert p.requests==1 && p.accessibilityText==null:"stale group time";
            p.rebind(m,false);
            assert p.textLayout.text().toString().endsWith("18:08");
            m.messageOwner.peer_id=new TLRPC.TL_peerChannel();
            m.currentAccount=1;
            p.attach();
            assert p.requests==2;
            p.rebind(m,false);
            assert p.textLayout.text()==m.messageText;
            break;
          case "excluded":
            for(String key:List.of("isDateObject","notime","scheduled","preview","previewForward","sendPreview",
                    "isRepostPreview","isRepostVideoPreview","isSaved","paid","suggested")){
                MessageObject other=new MessageObject();
                MessageObject.class.getDeclaredField(key).setBoolean(other,true);
                assert p.bind(other)==other.messageText:key;
            }
            for(int date:new int[]{0,-1,0x7ffffffe,0x7fffffff}){
                m.messageOwner.date=date; assert p.bind(m)==m.messageText;
            }
            m=new MessageObject();
            m.eventId=1; assert p.bind(m)==m.messageText;
            m.eventId=0; m.currentEvent=new Object(); assert p.bind(m)==m.messageText;
            m=new MessageObject();
            m.messageOwner.post=true; assert p.bind(m)==m.messageText;
            m.messageOwner.post=false; m.messageOwner.media=new Object(); assert p.bind(m)==m.messageText;
            m.messageOwner.media=null; m.messageOwner.id=0; assert p.bind(m)==m.messageText;
            m=new MessageObject();
            m.messageOwner.peer_id=new TLRPC.Peer(); assert p.bind(m)==m.messageText;
            m.messageOwner.peer_id=new TLRPC.TL_peerChannel(); m.currentAccount=1; assert p.bind(m)==m.messageText;
            m=new MessageObject();
            m.messageOwner.action=new TLRPC.MessageAction(); assert p.bind(m)==m.messageText;
            m.messageOwner.action=null; assert p.bind(m)==m.messageText;
            m.messageOwner=new TLRPC.Message(); assert p.bind(m)==m.messageText;
            m.messageOwner=null; assert p.bind(m)==m.messageText;
            break;
          case "blank":
            for(String v:new String[]{null,"","  ","已加入 · 18:07"}){
                m.messageText=v; assert p.bind(m)==v;
            }
            break;
          default: throw new AssertionError(args[0]);
        }
    }
}
"""
