# SPDX-License-Identifier: GPL-2.0-or-later
"""离线重放编辑区触摸、BaseCell 长按定时及聊天页的菜单回调。时钟和布局为合成。"""
import tempfile
import unittest

from b8_sources import PACKAGE, compile_run
from mercury_sources import patched_sources


def section(source, begin, end):
    pos = source.index(begin)
    return source[pos:source.index(end, pos + len(begin))]


class InlineTouchTest(unittest.TestCase):
    def test_edit_history_and_message_menu(self):
        cell, base, chat = patched_sources(*(PACKAGE + name + ".java" for name in
                                             ("Cells/ChatMessageCell", "Cells/BaseCell", "ChatActivity")))
        press = section(cell, "protected boolean onLongPress()", "public void showHintButton(")
        # 普通文本消息，没有头像、侧边按钮、链接或投票响应。保留最终分派及其返回值。
        normal = section(press, "if (delegate != null) {\n            boolean handled = false;", "if (avatarPressed)")
        normal += press[press.index("if (!handled) {\n                delegate.didLongPress("):]
        parts = {
            "TIMER": section(base, "private final class CheckForTap", "public BaseCell(Context context)"),
            "START": section(base, "protected void startCheckLongPress()", "    @Override"),
            "DOWN": section(cell, "public boolean onTouchEvent(MotionEvent event)", "if (checkTextSelection(event))"),
            "COORDS": section(cell, "public float getEventX(MotionEvent event)", "    @Override"),
            "BIND": section(cell, "private org.telegram.ui.InlineEdits inlineOwner;", "public void refreshInlineEdits()"),
            "TOUCH": section(cell, "inlineLayout.draw(canvas,", "public int getAdditionalPaddingHeight()").split("\n    }", 1)[1],
            "LONG": section(press, "protected boolean onLongPress()", "if (currentMessageObject != null && currentMessageObject.richLayout") + normal,
            "MENU": section(chat, "public void didLongPress(ChatMessageCell cell, float x, float y)", "        @Override"),
        }
        source = PROBE
        for key, part in parts.items():
            source = source.replace("@" + key + "@", part)
        source = source.replace("org.telegram.ui.InlineEdits", "InlineEdits").replace("org.fluxgram.ui.EditPreview", "EditPreview")
        with tempfile.TemporaryDirectory(prefix="inline-touch-") as tmp:
            compile_run(tmp, {"ChatMessageCell.java": source}, "ChatMessageCell")


PROBE = """
import java.util.*;
class ViewConfiguration {
    static int getLongPressTimeout(){return 500;}
    static int getTapTimeout(){return 100;}
    static ViewConfiguration get(Object context){return new ViewConfiguration();}
    int getScaledTouchSlop(){return 8;}
}
class HapticFeedbackConstants {static final int LONG_PRESS=0;}
record MotionEvent(long down,long time,int action,float x,float y,int pointers){
    static final int ACTION_DOWN=0,ACTION_UP=1,ACTION_MOVE=2,ACTION_CANCEL=3,ACTION_POINTER_DOWN=5,ACTION_POINTER_UP=6;
    static MotionEvent obtain(long down,long time,int action,float x,float y,int meta){
        return new MotionEvent(down,time,action,x,y,1);
    }
    int getActionMasked(){return action;} int getAction(){return action;}
    long getDownTime(){return down;} long getEventTime(){return time;}
    float getX(){return x;} float getY(){return y;}
    int getPointerCount(){return pointers;} void recycle(){}
}
abstract class BaseCell {
    @TIMER@
    @START@
    abstract boolean onLongPress();
    boolean onTouchEvent(MotionEvent e){return false;}
    Object getParent(){return this;} Object getContext(){return this;}
    void performHapticFeedback(int code){haptics++;}
    long now=1000;
    int haptics;
    Map<Runnable,Long> tasks=new LinkedHashMap<>();
    void postDelayed(Runnable task,long delay){tasks.put(task,now+delay);}
    void removeCallbacks(Runnable task){tasks.remove(task);}
    void advance(long delta){
        long until=now+delta;
        while(!tasks.isEmpty()){
            var first=Collections.min(tasks.entrySet(),Map.Entry.comparingByValue());
            if(first.getValue()>until)break;
            now=tasks.remove(first.getKey());
            first.getKey().run();
        }
        now=until;
    }
}
class ChatMessageCell extends BaseCell {
    static class MessageObject {Object richLayout;boolean preview;}
    static class EditPreview {int width=150,height=42;static class Data {}}
    class InlineEdits {
        void open(MessageObject item){assert item==currentMessageObject;history++;}
    }
    class ChatActivity {
        boolean canPerformActions(){return true;}
        ChatActivity chatListView=this;
        int getChildAdapterPosition(ChatMessageCell cell){assert cell==ChatMessageCell.this;return 7;}
        void startMultiselect(int position){assert position==7;select++;}
        void createMenu(ChatMessageCell cell,boolean a,boolean b,float x,float y,boolean c){
            assert cell==ChatMessageCell.this && !a && !b && !c;
            assert x==54 && y==38 : "长按位置错误 "+x+","+y;
            menus++;
        }
        @MENU@
    }
    ChatActivity delegate=new ChatActivity();
    MessageObject currentMessageObject=new MessageObject();
    int history,menus,select,pressedSideButton;
    int starsPriceTopPadding=3,topicSeparatorTopPadding=5,suggestionOfferTopPadding=4;
    boolean animationRunning,sideButtonPressed;
    float lastTouchX,lastTouchY;
    long lastTouchDownTime;
    void invalidate(){} void requestLayout(){}
    boolean checkReplyTouchEvent(MotionEvent e){return false;}
    boolean checkTextSelection(MotionEvent e){return false;}
    void checkRichLayoutMotionEvent(MotionEvent e){throw new AssertionError();}
    @BIND@
    @COORDS@
    @TOUCH@
    @LONG@
    @DOWN@
        return false;
    }
    boolean touch(int action,float x,int pointers){
        return onTouchEvent(new MotionEvent(1000,now,action,x,50,pointers));
    }
    void check(String name){
        inlineOwner=new InlineEdits();
        inlineData=new EditPreview.Data();
        inlineLayout=new EditPreview();
        inlineX=30;inlineY=20;
        assert touch(MotionEvent.ACTION_DOWN,54,1);
        advance(120);
        switch(name){
            case "短按" -> touch(MotionEvent.ACTION_MOVE,56,1);
            case "长按" -> {
                advance(379);
                assert menus==0 && history==0;
                advance(1);
                assert menus==1 && history==0 : "长按到期未调用宿主菜单";
            }
            case "延迟抬手" -> now+=450;
            case "区域内拖动" -> touch(MotionEvent.ACTION_MOVE,94,1);
            case "移出再移入" -> {touch(MotionEvent.ACTION_MOVE,210,1);touch(MotionEvent.ACTION_MOVE,54,1);}
            case "多指" -> {touch(MotionEvent.ACTION_POINTER_DOWN,54,2);touch(MotionEvent.ACTION_POINTER_UP,54,2);}
            case "取消" -> touch(MotionEvent.ACTION_CANCEL,54,1);
            case "清除" -> clearInlineEdits();
            default -> throw new AssertionError(name);
        }
        if(!name.equals("短按") && !name.equals("延迟抬手"))advance(520);
        touch(MotionEvent.ACTION_UP,54,1);
        advance(600);
        int expected=name.equals("长按")?1:0;
        assert menus==expected && select==expected && haptics==expected
                && history==(name.equals("短按")?1:0) && tasks.isEmpty()
                : name+" 菜单="+menus+" 编辑记录="+history+" 多选="+select+" 触感="+haptics;
    }
    public static void main(String[] args){
        var failures=new AssertionError("编辑区触摸回归");
        for(String name:List.of("短按","长按","延迟抬手","区域内拖动","移出再移入","多指","取消","清除")){
            try{new ChatMessageCell().check(name);}
            catch(AssertionError error){failures.addSuppressed(error);}
        }
        if(failures.getSuppressed().length>0)throw failures;
    }
}
"""
