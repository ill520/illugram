# SPDX-License-Identifier: GPL-2.0-or-later
"""执行折叠实现，账号、设置、消息和弹窗使用合成输入。"""
from pathlib import Path
import runpy
import tempfile
import unittest

from b8_sources import added_java, compile_run, PACKAGE


class FoldTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        if "b8-fold" not in layers["CORE"]:
            layers["CORE"] += ("b8-fold",)
        cls.chat, = tools["patched_sources"](PACKAGE + "ChatActivity.java")

    def test_fold_binding_preserves_read_path(self):
        for term in ["illgramFolds.show(ChatActivity.this, messages", "illgramFolds.reveal(",
                     "if (illgramFolds.folded(messages.get(position - messagesStartRow)))",
                     "((IllgramFolds.Row) view).message = message", "if (loadIllgramFolds())",
                     "headerItem.hideSubItem(IllgramFolds.MENU)", "new IllgramFolds.Row(mContext, themeDelegate)"]:
            self.assertIn(term, self.chat)
        self.assertIn("return holder.itemView instanceof IllgramFolds.Row;", self.chat)
        bind = self.chat.split("((IllgramFolds.Row) view).message = message;", 1)[1].split("return;", 1)[0]
        self.assertIn("view.setOnClickListener", bind)
        self.assertIn("illgramFolds.reveal(message);", bind)
        row = self.chat.index("messageObject = ((IllgramFolds.Row) view).message;")
        self.assertLess(row, self.chat.index("maxPositiveUnreadId = Math.max", row))
        self.assertLess(row, self.chat.index("getMessagesController().markDialogAsReadAuto(", row))
        self.assertIn("!DialogObject.isEncryptedDialog(dialog_id)", self.chat.split("boolean loadIllgramFolds()")[1].split("}")[0])
        self.assertIn("!it.belloworld.mercurygram.vault.MgVault.isVaultDialog", self.chat)

    def test_keep_input_after_validation_error(self):
        with tempfile.TemporaryDirectory() as root:
            source = added_java(root, "fold", "IllgramFolds")
            callback = source.split('.setPositiveButton(pick("保存", "Save"), (d, i) -> {', 1)[1].split('}).create());', 1)[0]
            parse = source[source.index("    static Set<String> parse("):source.index("    private void editWords(")]
            java = VALIDATION.replace("PARSE", parse).replace("ON_SAVE", callback)
            compile_run(root, {"Check.java": java}, "Check")

    def test_section_only_after_dismiss_and_while_current(self):
        with tempfile.TemporaryDirectory() as root:
            source = added_java(root, "fold", "IllgramFolds")
            code = source[source.index("final class IllgramFolds"):source.index("    static final class Row")]
            code += source[source.index("    private static long identity("):source.index("    static boolean eligible(")]
            code += source[source.index("    private boolean current("):source.index("    private void store(")]
            start = self.chat.index("if (id == IllgramFolds.MENU) {")
            clicked = self.chat[start:self.chat.index(" else if (id == mg_go_to_first_message)", start)]
            compile_run(root, {"Sections.java": FIXTURE + code + SECTIONS.replace("MENU_CLICK", clicked)}, "Sections")

    def test_scope_reveal_account_and_disable(self):
        with tempfile.TemporaryDirectory() as root:
            source = added_java(root, "fold", "IllgramFolds")
            self.assertNotIn("deleteMessages(", source)
            self.assertNotIn("sendRequest(", source)
            code = source[source.index("final class IllgramFolds"):source.index("    static final class Row")]
            code += source[source.index("    private String key("):source.index("    private boolean current(")]
            code += source[source.index("    private void store("):source.index("    private void editWords(")]
            compile_run(root, {"Proof.java": FIXTURE + code + TEST}, "Proof")


FIXTURE = """
import java.util.*;
class ConnectionsManager {
    static boolean test;
    static ConnectionsManager getInstance(int account){return new ConnectionsManager();}
    boolean isTestBackend(){return test;}
}
class UserConfig {
    static int activeId = 101;
    static int selectedAccount;
    static UserConfig getInstance(int account) { return new UserConfig(); }
    int getClientUserId() { return activeId; }
    boolean isClientActivated() { return activeId!=0; }
}
class MessageObject {
    static final int TYPE_PAID_MEDIA = 9;
    int contentType, type, id = 42;
    long dialog = 7, sender = 9, group;
    boolean out, sponsored, ephemeral, secretMedia, secret, mgDeletedGhost;
    MessageObject messageOwner = this;
    String message = "Synthetic Example";
    Object action;
    int getId(){return id;}
    long getDialogId(){return dialog;}
    long getFromChatId(){return sender;}
    long getGroupId(){return group;}
    boolean isOut(){return out;}
    boolean isSponsored(){return sponsored;}
    boolean isEphemeral(){return ephemeral;}
    boolean isSecretMedia(){return secretMedia;}
    boolean isSecret(){return secret;}
}
class IllgramFeatures {
    static boolean enabled;
    static boolean on(String key) { assert key.equals("fold"); return enabled; }
}
class Toast {
    static int LENGTH_LONG;
    static Toast makeText(Object c,String s,int n) {return new Toast();}
    void show() {}
}
class Store extends HashMap<String,Set<String>> {
    Set<String> getStringSet(String key,Set<String> empty){return getOrDefault(key,empty);}
    Store edit(){return this;}
    Store putStringSet(String key,Set<String> items){put(key,items);return this;}
    void apply(){}
}
"""

SECTIONS = """
    Set<String> rules(long scope,boolean sender){return Set.of();}
    String pick(String a,String b){return a;}
    void editWords(ChatActivity c,long scope,String title,Runnable changed){c.open(scope,title,false);}
    void editSenders(ChatActivity c,long scope,String title,List<MessageObject> ms,Runnable changed){c.open(scope,title,true);}
}
// 仅模拟宿主事件顺序。点击回调先执行，窗口退出结束后才分发关闭通知，随后清除可见弹窗。
class AlertDialog {
    interface Click { void run(AlertDialog d,int i); }
    Click click;
    boolean showing=true;
    boolean isShowing(){return showing;}
    void tap(int index){click.run(this,index); showing=false;}
    static class Builder {
        AlertDialog d=new AlertDialog();
        Builder(Object a,Object r){}
        Builder setTitle(String t){return this;}
        Builder setItems(String[] t,Click click){assert t.length==4; d.click=click; return this;}
        AlertDialog create(){return d;}
    }
}
class AndroidUtilities {
    static Queue<Runnable> queue=new ArrayDeque<>();
    static void runOnUIThread(Runnable task){queue.add(task);}
    static void drain(){while(!queue.isEmpty())queue.remove().run();}
}
class View {
    static final int GONE=8;
    View parent;
    int visibility;
    boolean attached=true;
    interface OnAttachStateChangeListener {
        void onViewAttachedToWindow(View v);
        void onViewDetachedFromWindow(View v);
    }
    List<OnAttachStateChangeListener> listeners=new ArrayList<>();
    void addOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.add(l);}
    void removeOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.remove(l);}
    View getParent(){return parent;}
    int getVisibility(){return visibility;}
    boolean isAttachedToWindow(){return attached;}
    void detach(){
        for(var l:List.copyOf(listeners)) l.onViewDetachedFromWindow(this);
        attached=false;
        assert listeners.isEmpty();
    }
}
class SimpleActionBarMenuOverlay extends View {}
class Activity {
    boolean isFinishing(){return false;}
    boolean isDestroyed(){return false;}
}
class ChatActivity {
    Activity owner=new Activity();
    boolean bubble;
    boolean isInBubbleMode(){return bubble;}
    static class org {static class fluxgram {static class ui {static class UiText {
        static String pick(String zh,String en){assert !zh.isBlank() && !en.isBlank();return zh;}
    }}}}
    static class BulletinFactory {static ChatActivity of(ChatActivity c){return c;}}
    int warnings;
    ChatActivity createErrorBulletin(String text){assert text.contains("折叠");return this;}
    void show(){warnings++;}
    IllgramFolds illgramFolds=new IllgramFolds();
    View popup=new View(),illgramFoldSidebar;
    ChatActivity headerItem=this,chatAdapter=this;
    List<MessageObject> messages=List.of();
    boolean last=true,showing;
    int currentAccount,shown;
    View getPopupLayout(){return popup;}
    boolean isSubMenuShowing(){return showing;}
    boolean isLastFragment(){return last;}
    void notifyDataSetChanged(){}
    void onItemClick(int id){MENU_CLICK}
    AlertDialog visible;
    java.util.function.Consumer<AlertDialog> dismissed;
    boolean paused,isFinished;
    long dialog=7;
    int opens;
    int getCurrentAccount(){return currentAccount;}
    Activity getParentActivity(){return owner;}
    Object getResourceProvider(){return this;}
    long getDialogId(){return dialog;}
    boolean isFinishing(){return false;}
    boolean isDestroyed(){return false;}
    boolean isPaused(){return paused;}
    AlertDialog getVisibleDialog(){return visible;}
    void showDialog(AlertDialog d){showDialog(d,null);}
    void showDialog(AlertDialog d,java.util.function.Consumer<AlertDialog> callback){shown++; visible=d; dismissed=callback;}
    void finishExit(AlertDialog menu){
        menu.showing=false;
        if(dismissed!=null)dismissed.accept(menu);
        if(visible==menu)visible=null;
    }
    void open(long scope,String title,boolean sender){
        assert visible==null : "旧弹窗未关闭就打开了二级弹窗";
        assert title.equals((scope==7 ? "此聊天" : "所有聊天")+" · "+(sender ? "发送者" : "关键词"));
        opens++;
        visible=new AlertDialog();
        selected=title;
    }
    String selected;
}
class Sections {
    static void bubbleMenu(){
        IllgramFeatures.enabled=true;
        for(String action:List.of("气泡","普通","换登录身份","注销","换槽","换环境","退出气泡")){
            UserConfig.selectedAccount=1;
            UserConfig.activeId=101;
            ConnectionsManager.test=false;
            ChatActivity c=new ChatActivity();
            c.bubble=!action.equals("普通");
            c.illgramFolds.reload(0,7,true);
            c.illgramFolds.menuOpened();
            c.onItemClick(IllgramFolds.MENU);
            c.illgramFolds.menuHidden();
            assert c.shown==0;
            switch(action){
                case "换登录身份" -> UserConfig.activeId=102;
                case "注销" -> UserConfig.activeId=0;
                case "换槽" -> c.currentAccount=1;
                case "换环境" -> ConnectionsManager.test=true;
                case "退出气泡" -> c.bubble=false;
            }
            c.popup.detach();
            AndroidUtilities.drain();
            boolean ok=action.equals("气泡");
            assert c.shown==(ok?1:0) : "折叠菜单分派错误 "+action;
            assert c.warnings==(ok?0:1) : "失效折叠操作必须提示一次 "+action;
        }
        UserConfig.selectedAccount=0; UserConfig.activeId=101; ConnectionsManager.test=false;
    }
    static void topMenu(){
        IllgramFeatures.enabled=true;
        for(String action:List.of("正常","无动画","侧栏","重开菜单","重挂","暂停","换页","换窗口","换聊天",
                "重新进入","切换账号","其他弹窗","其他菜单","退场中禁用")){
            ChatActivity c=new ChatActivity();
            c.illgramFolds.reload(0,7,true);
            c.illgramFolds.menuOpened();
            View old=action.equals("侧栏") ? new View() : c.popup;
            if(action.equals("侧栏")) c.illgramFoldSidebar=old;
            if(action.equals("无动画")) old.detach();
            c.onItemClick(IllgramFolds.MENU);
            c.illgramFoldSidebar=null;
            if(old.attached){
                c.illgramFolds.menuHidden();
                AndroidUtilities.drain();
                assert c.shown==0 : "旧菜单还在窗口内 "+action;
                old.detach();
            }
            assert c.shown==0 : "必须等退出回调返回";
            switch(action){
                case "重开菜单" -> c.illgramFolds.menuOpened();
                case "重挂" -> old.attached=true;
                case "暂停" -> c.paused=true;
                case "换页" -> c.last=false;
                case "换窗口" -> c.owner=new Activity();
                case "换聊天" -> c.dialog=8;
                case "重新进入" -> c.illgramFolds.reload(0,7,true);
                case "切换账号" -> UserConfig.selectedAccount=1;
                case "其他弹窗" -> c.visible=new AlertDialog();
                case "其他菜单" -> c.showing=true;
                case "退场中禁用" -> IllgramFeatures.enabled=false;
            }
            AlertDialog other=c.visible;
            AndroidUtilities.drain();
            if(List.of("正常","无动画","侧栏").contains(action)){
                assert c.shown==1 && c.visible!=null : action;
                c.finishExit(c.visible);
                AndroidUtilities.drain();
                assert c.visible==null && c.opens==0 : "撤销后误开";
            }else{
                assert c.shown==0 && c.visible==other : action;
            }
            UserConfig.selectedAccount=0;
            IllgramFeatures.enabled=true;
        }
        for(String action:List.of("动画","无动画","重开菜单")){
            ChatActivity c=new ChatActivity();
            c.illgramFolds.reload(0,7,true);
            c.illgramFolds.menuOpened();
            View overlay=c.popup.parent=new SimpleActionBarMenuOverlay();
            if(action.equals("无动画")){
                overlay.visibility=View.GONE;
                c.illgramFolds.menuHidden();
            }
            c.onItemClick(IllgramFolds.MENU);
            if(overlay.visibility!=View.GONE){
                AndroidUtilities.drain();
                assert c.shown==0;
                if(action.equals("重开菜单")) c.illgramFolds.menuOpened();
                overlay.visibility=View.GONE;
                c.illgramFolds.menuHidden();
            }
            assert c.shown==0;
            AndroidUtilities.drain();
            assert c.popup.attached && c.shown==(action.equals("重开菜单") ? 0 : 1) : action;
        }
    }
    public static void main(String[] args){
        topMenu();
        bubbleMenu();
        String[] titles={"此聊天 · 关键词","此聊天 · 发送者","所有聊天 · 关键词","所有聊天 · 发送者"};
        for(int i=0;i<4;i++){
            for(String action:List.of("选择","返回","暂停","切换聊天","切换账号","重新进入","其他弹窗","禁用")){
                ChatActivity c=new ChatActivity();
                IllgramFeatures.enabled=true;
                UserConfig.activeId=101;
                IllgramFolds f=new IllgramFolds();
                f.reload(0,7,true);
                f.show(c,List.of(),()->{});
                AlertDialog menu=c.visible;
                assert menu!=null;
                if(!action.equals("返回")){
                    menu.tap(i);
                    menu.tap((i+1)%4);
                }
                AndroidUtilities.drain();
                assert c.opens==0 && c.visible==menu;
                c.finishExit(menu);
                assert c.opens==0 : "未等宿主清理可见弹窗";
                switch(action){
                    case "暂停" -> c.paused=true;
                    case "切换聊天" -> c.dialog=8;
                    case "切换账号" -> UserConfig.activeId=102;
                    case "重新进入" -> f.reload(0,7,true);
                    case "其他弹窗" -> c.visible=new AlertDialog();
                    case "禁用" -> IllgramFeatures.enabled=false;
                }
                AlertDialog other=c.visible;
                AndroidUtilities.drain();
                if(action.equals("选择")){
                    assert c.opens==1 && titles[i].equals(c.selected) : titles[i];
                }else{
                    assert c.opens==0 && c.visible==other : action;
                }
            }
        }
    }
}
"""

TEST = """
    static final Store memory = new Store();
    static Store prefs(){return memory;}
    String pick(String a,String b){return a;}
    boolean current(ChatActivity owner){return this.owner==(ConnectionsManager.test ? -UserConfig.activeId : UserConfig.activeId) && active && IllgramFeatures.enabled;}
    static int updates;
    void run(){
        MessageObject m=new MessageObject();
        ChatActivity c=new ChatActivity();
        Runnable changed=()->updates++;
        assert !reload(0,7,true) && !folded(m);
        IllgramFeatures.enabled=true;
        assert reload(0,7,true) && active() && !folded(m);
        store(c,7,false,parse("  eXaMpLe \\n\\n eXaMpLe \\n价格"),changed);
        assert updates==1 && memory.size()==1 && memory.get("101/7/words").size()==2;
        assert folded(m);
        reveal(m); assert !folded(m);
        m.id++; assert folded(m);
        m.dialog=8; reload(0,8,true); assert !folded(m);
        store(c,0,true,Set.of("9"),changed); m.message=null; assert folded(m);
        m.dialog=7; reload(0,7,true); assert folded(m);
        m.sender=10; assert !folded(m);
        store(c,0,false,parse("价格\\n.*"),changed);
        m.message="unrelated"; assert !folded(m);
        m.message="本周价格"; assert folded(m);
        for(int i=0;i<12;i++){
            MessageObject x=new MessageObject();
            switch(i) {
            case 0:x.out=true;break;case 1:x.secret=true;break;case 2:x.sponsored=true;break;
            case 3:x.secretMedia=true;break;case 4:x.mgDeletedGhost=true;break;case 5:x.ephemeral=true;break;
            case 6:x.type=9;break;case 7:x.group=1;break;case 8:x.id=0;break;
            case 9:x.contentType=1;break;case 10:x.action=new Object();break;case 11:x.messageOwner=null;break;
            }
            assert !folded(x);
        }
        UserConfig.activeId=202;
        store(c,0,true,Set.of("10"),changed); assert updates==3;
        reload(0,7,true); assert !folded(m);
        store(c,7,true,Set.of("10"),changed); assert folded(m);
        reload(0,7,false); assert !active() && !folded(m);
        reload(0,7,true); assert folded(m);
        IllgramFeatures.enabled=false; assert reload(0,7,true) && !folded(m);
        IllgramFeatures.enabled=true; reload(0,7,true);
        store(c,7,true,Set.of(),changed); assert !folded(m);
        UserConfig.activeId=101; reload(0,7,true); assert folded(m);
        assert memory.get("101/0/senders").equals(Set.of("9"));
        assert m.message.equals("本周价格");
        ConnectionsManager.test=true; reload(0,7,true); assert !folded(m);
        store(c,7,false,Set.of("仅测试环境"),changed);
        assert memory.get("-101/7/words").equals(Set.of("仅测试环境"));
        ConnectionsManager.test=false; reload(0,7,true); assert folded(m);
        m.message="仅测试环境"; assert !folded(m);
    }
}
class ChatActivity { int getCurrentAccount(){return 0;} Object getParentActivity(){return this;} }
class Proof {public static void main(String[] args){new IllgramFolds().run();}}
"""


VALIDATION = """
import java.util.*;
class Check {
    PARSE
    static final int LENGTH_LONG=1;
    static class Toast {
        static int LENGTH_LONG=1;
        static Toast makeText(Object c,String t,int n){return new Toast();}
        void show(){}
    }
    boolean dismiss = true;
    String text, error;
    Check field=this,d=this,chat=this;
    int scope;
    Runnable changed;
    int writes;
    void setDismissDialogByButtons(boolean v){dismiss=v;}
    String pick(String a,String b){return a;}
    void setError(String value){error=value;}
    int length(){return text.length();}
    String getText(){return text;}
    Object getContext(){return this;}
    void store(Object c, int scope, boolean sender, Set<String> items, Runnable callback){
        assert items.size()<=40; writes++;
    }
    void onSave(){ ON_SAVE }
    void run(){
        StringBuilder list=new StringBuilder();
        for(int i=0;i<40;i++) list.append("word").append(i).append((char)10);
        for(String invalid : new String[]{"字".repeat(2049),list+"extra"}) {
            text=invalid; error=null; onSave();
            assert !dismiss && invalid.equals(text) && error!=null && writes==0;
        }
        text=list.toString(); onSave(); assert dismiss && writes==1;
        text="字".repeat(2048); onSave(); assert dismiss && writes==2;
        text=""; onSave(); assert dismiss && writes==3;
    }
    public static void main(String[] args) {new Check().run();}
}
"""
