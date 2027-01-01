# SPDX-License-Identifier: GPL-2.0-or-later
"""单击撤回的照片或文件直接打开预览。执行宿主菜单入口的真实分支，页面与气泡为合成对象。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


class RecallTapTest(unittest.TestCase):
    def test_single_tap_opens_preview(self):
        chat, = patched_sources("TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java")
        start = chat.index("    private boolean createMenu(View v, boolean single, boolean listView, float x, float y, "
                           "boolean searchGroup, boolean longpress, boolean suggestEdit) {")
        entry = chat[start:chat.index("        if (!single && TlUtils.isInstance(", start)]
        # 列表单击始终走 single=true、longpress=false，长按相反。
        self.assertIn("            createMenu(view, true, false, x, y, false);", chat)
        with tempfile.TemporaryDirectory(prefix="illgram-recall-tap-") as tmp:
            java = Path(tmp, "Probe.java")
            java.write_text(JAVA.replace("@ENTRY@", entry + "        return false;\n    }\n"), encoding="utf-8")
            jdk = jdk_bin()
            subprocess.run([jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none", "-d", tmp, java],
                           check=True, timeout=30)
            subprocess.run([jdk / "java", "-ea", "-cp", tmp, "org.fluxgram.ui.Probe"], check=True, timeout=15)


JAVA = r"""
package org.fluxgram.ui;
class RecallAttachment {static final int PHOTO=1,FILE=2;}
public class Probe {
    static class View {}
    static class MessageObject {boolean mgDeletedGhost=true;int illgramRecallKind;}
    static class ChatMessageCell extends View {
        MessageObject item=new MessageObject();boolean inside=true;
        MessageObject getMessageObject(){return item;} MessageObject getPrimaryMessageObject(){return item;}
        boolean isInsideBackground(float x,float y){return inside;}
    }
    static class ChatActionCell extends View {
        MessageObject item=new MessageObject();
        MessageObject getMessageObject(){return item;}
    }
    static class RecallMedia {
        static int opened;static MessageObject last;
        static void preview(Probe page,MessageObject item){opened++;last=item;}
    }
    class Bar {boolean isActionModeShowed(){return selecting;}}
    class Ghost {void confirmRemove(MessageObject item){menus++;}}
    Bar actionBar=new Bar();Ghost mgGhost=new Ghost();
    static class Field {void hideHints(){}}
    Field chatActivityEnterView;
    boolean selecting;int menus;
    boolean isReport(){return false;}
@ENTRY@
    public static void main(String[] args){
        for(int kind=0;kind<=2;kind++){
            Probe page=new Probe();ChatMessageCell cell=new ChatMessageCell();cell.item.illgramRecallKind=kind;
            RecallMedia.opened=0;
            assert page.createMenu(cell,true,false,5,5,true,false,false);
            assert RecallMedia.opened==(kind==0?0:1) && page.menus==0 : "单击撤回附件没有打开预览 "+kind;
            if(kind>0)assert RecallMedia.last==cell.item;
            assert page.createMenu(cell,false,true,5,5,true,true,false);
            assert page.menus==1 && RecallMedia.opened==(kind==0?0:1) : "长按仍应弹出菜单";
            // 点在气泡外、双击入口和多选状态都不能误开。
            RecallMedia.opened=0;
            cell.inside=false;page.createMenu(cell,true,false,5,5,true,false,false);
            cell.inside=true;page.createMenu(cell,false,false,5,5,true,false,false);
            page.selecting=true;assert !page.createMenu(cell,true,false,5,5,true,false,false);
            assert RecallMedia.opened==0 && page.menus==1;
        }
        Probe page=new Probe();ChatActionCell action=new ChatActionCell();action.item.illgramRecallKind=1;
        RecallMedia.opened=0;page.createMenu(action,true,false,5,5,true,false,false);
        assert RecallMedia.opened==0;
        ChatMessageCell live=new ChatMessageCell();live.item.mgDeletedGhost=false;live.item.illgramRecallKind=1;
        assert !page.createMenu(live,true,false,5,5,true,false,false) && RecallMedia.opened==0 : "正常消息不走本机预览";
    }
}
"""
