# SPDX-License-Identifier: GPL-2.0-or-later
"""执行正式补丁链中的五个翻译监听。合成窗口分离关闭请求和脱离事件，不代替界面验收。"""
import re
import tempfile
import unittest

from b8_sources import PACKAGE, compile_run
from mercury_sources import patched_sources


class TranslateMenuTest(unittest.TestCase):
    def test_menu_timing(self):
        chat, = patched_sources(PACKAGE + "ChatActivity.java")
        section = chat[chat.index("final TL_iv.RichMessage richMessageToTranslate ="):
                       chat.index("if (selectedObject != null && selectedObject.messageOwner != null && selectedObject.messageOwner.video_processing_pending)")]
        listeners = re.findall(r"cell\.setOnClickListener\(e -> .*?^ {28}\}\)+;", section, re.M | re.S)
        self.assertEqual(len(listeners), 4)
        # 原生无语言检测库，检测成功和机器人帮助分支仅在合成前提下执行。
        bot = chat[chat.index("translateButton.setOnClickListener(e2 ->", chat.index("private void updateBotHelpCellClick")):]
        bot = bot[:bot.index("layout.addView(translateButton);")]
        shared = section[section.index("\n"):section.index("\n                        if (richMessageToTranslate != null)")]
        helpers = chat[chat.index("private boolean createMenu(View v, boolean single, boolean listView, float x, float y, boolean longpress)"):]
        helpers = helpers[helpers.index("\n    }") + 6:helpers.index("private void keepScrimPopupAboveKeyboard")]
        cases = "".join("case " + str(i) + ": { " + ("String[] fromLang={lang};" if i == 2 else "String fromLang=lang;")
                        + listener + "break; }\n" for i, listener in enumerate(listeners))
        probe = HOST + helpers + BIND + shared + "switch(branch){\n" + cases + "case 4: {" + bot + "}}}\n" + CASES
        with tempfile.TemporaryDirectory(prefix="translate-menu-") as tmp:
            compile_run(tmp, {"Probe.java": probe}, "Probe")


HOST = """
import java.util.*;
class Probe {
    static class View {
        interface OnAttachStateChangeListener {
            void onViewAttachedToWindow(View v);
            void onViewDetachedFromWindow(View v);
        }
        List<OnAttachStateChangeListener> listeners=new ArrayList<>();
        void addOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.add(l);}
        void removeOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.remove(l);}
        boolean attached=true;
        boolean isAttachedToWindow(){return attached;}
        View getContentView(){return this;}
        void detach(){attached=false;for(var l:List.copyOf(listeners))l.onViewDetachedFromWindow(this);}
        java.util.function.Consumer<View> click;
        void setOnClickListener(java.util.function.Consumer<View> c){click=c;}
    }
    interface IMessageCell { MessageObject getMessageObject(); }
    static class ChatMessageCell extends View implements IMessageCell {
        MessageObject item=new MessageObject();
        public MessageObject getMessageObject(){return item;}
        String getText(){return item.text;}
    }
    static class Activity {boolean isFinishing(){return false;} boolean isDestroyed(){return false;}}
    static class UserConfig {
        static int selectedAccount;
        static long uid=101;
        static UserConfig getInstance(int slot){return new UserConfig();}
        long getClientUserId(){return uid;}
        boolean isClientActivated(){return uid!=0;}
    }
    static class ConnectionsManager {
        static boolean test;
        static ConnectionsManager getInstance(int slot){return new ConnectionsManager();}
        boolean isTestBackend(){return test;}
    }
    static class org {static class fluxgram {static class ui {static class UiText {
        static String pick(String zh,String en){assert !zh.isBlank() && !en.isBlank();return zh;}
    }}}}
    static class BulletinFactory {static Probe of(Probe chat){return chat;}}
    Probe createErrorBulletin(String text){assert text.contains("翻译");return this;}
    void show(){warnings++;}
    int warnings;
    boolean bubble;
    boolean isInBubbleMode(){return bubble;}
    static class UserObject {static int VERIFY=99;}
    static class AndroidUtilities {
        static Queue<Runnable> tasks=new ArrayDeque<>();
        static void runOnUIThread(Runnable r){tasks.add(r);}
    }
    static class TextUtils {static boolean equals(CharSequence a,CharSequence b){return Objects.equals(a,b);}}
    static class Utilities {
        interface Callback<T>{void run(T t);}
        interface CallbackVoidReturn<T>{T run();}
    }
    static class TLRPC {static class MessageEntity {}}
    static class TL_iv {static class RichMessage {}}
    static class MessageObject {
        static class GroupedMessages {}
        static final int TYPE_PAID_MEDIA=9;
        int type,currentAccount;
        boolean summarized,deleted,noforwards,mgDeletedGhost,isRestrictedMessage,translated;
        String text="示例",mgVaultText;
        MessageObject messageOwner=this;
        TL_iv.RichMessage rich_message;
        ArrayList<TLRPC.MessageEntity> entities=new ArrayList<>();
        int getId(){return 7;}
        CharSequence getMessageTextToTranslate(GroupedMessages group,int[] ids){return text;}
    }
    static class MessagesController {
        static int hints;
        static MessagesController getNotificationsSettings(int n){return new MessagesController();}
        int getInt(String s,int fallback){return fallback;}
        MessagesController edit(){return this;}
        MessagesController putInt(String s,int n){assert n==4;return this;}
        void apply(){hints++;}
    }
    static class TranslateAlert2 {
        Runnable dismiss;
        boolean dim=true;
        void setDimBehind(boolean value){dim=value;}
        boolean isShowing(){return true;}
        static TranslateAlert2 showAlert(Object owner,Probe p,int n,Object peer,int id,boolean sum,
                String lang,String to,CharSequence t,Object entities,boolean protect,boolean encrypted,Object link,Runnable end){
            assert encrypted==(p.currentEncryptedChat!=null) && protect==p.protectedAtOpen && link==p.link;
            return p.show(end);
        }
        static TranslateAlert2 showAlert(Object owner,Probe p,int n,Object peer,int id,String lang,String to,
                TL_iv.RichMessage t,boolean protect,Object link,Runnable end){return p.show(end);}
        static TranslateAlert2 showAlert(Object owner,Probe p,int n,String lang,String to,
                CharSequence t,Object entities,boolean protect,Object link,Runnable end){return p.show(end);}
    }
    View popup=new View(),scrimPopupWindow=popup;
    ChatMessageCell source=new ChatMessageCell();
    View scrimView=source,contentView=source,chatListView=source;
    Object currentEncryptedChat,link=new Object();
    int currentAccount;
    long dialog_id=8;
    boolean paused,isFinished,closed,dim=true,protectedAtOpen;
    Activity activity=new Activity();
    Activity getParentActivity(){return activity;}
    Activity getContext(){return activity;}
    long getDialogId(){return dialog_id;}
    boolean isFinishing(){return false;}
    boolean isLastFragment(){return true;}
    boolean isPaused(){return paused;}
    boolean isPeerNoForwards(){return false;}
    MessageObject selectedObject=source.item;
    MessageObject.GroupedMessages getValidGroupedMessage(MessageObject m){return null;}
    void updateTopPanel(boolean v){}
    void dimBehindView(boolean value){dim=value;}
    void closeMenu(boolean clear){assert !clear;closed=true;scrimPopupWindow=null;}
    TranslateAlert2 shown;
    TranslateAlert2 getVisibleDialog(){return shown;}
    TranslateAlert2 show(Runnable end){
        assert !popup.attached && closed : "旧菜单脱离前已调用 showAlert";
        shown=new TranslateAlert2();shown.dismiss=end;return shown;
    }
"""

BIND = """
    void click(int branch){
        UserConfig.selectedAccount=0;
        MessagesController.hints=0;
        if(branch==4) scrimPopupWindow=null;
        if(branch==3) currentEncryptedChat=new Object();
        if(branch==1) protectedAtOpen=selectedObject.noforwards=true;
        ChatMessageCell cell=source,translateButton=source;
        View layout=popup,v=source;
        Runnable[] dismiss={()->closed=true};
        int i=0;
        List<Integer> options=List.of(9);
        MessageObject message=selectedObject;
        MessageObject.GroupedMessages groupedMessages=null;
        Object inputPeer=new Object(),onLinkPress=link;
        boolean encrypted=currentEncryptedChat!=null,noforwardsOrPaidMedia=protectedAtOpen;
        String lang="fr",toLang="zh",toLangDefault="zh";
        String text=source.getText(),finalMessageText=text;
        int[] messageIdToTranslate={7};
        TL_iv.RichMessage richMessageToTranslate=message.rich_message=branch==0?new TL_iv.RichMessage():null;
"""

CASES = """
    void accountCase(int branch,int change){
        UserConfig.uid=101; ConnectionsManager.test=false;
        bubble=change!=1;
        click(branch);
        UserConfig.selectedAccount=2;
        source.click.accept(source);
        assert closed && shown==null;
        switch(change){
            case 2:UserConfig.uid=102;break;
            case 3:UserConfig.uid=0;break;
            case 4:currentAccount=2;break;
            case 5:ConnectionsManager.test=true;break;
            case 6:bubble=false;break;
        }
        popup.detach();
        while(!AndroidUtilities.tasks.isEmpty()) AndroidUtilities.tasks.remove().run();
        assert (shown!=null)==(change==0) : "气泡翻译分派错误 "+branch+"/"+change;
        assert warnings==(change==0?0:1) : "失效翻译必须提示一次 "+branch+"/"+change;
        if(change!=0)assert MessagesController.hints==0 && (branch==4 || !dim);
    }
    void exercise(int branch,int change){
        click(branch);
        source.click.accept(source);
        assert closed && shown==null;
        switch(change){
            case 1:paused=true;break;
            case 2:UserConfig.selectedAccount=2;break;
            case 3:dialog_id++;break;
            case 4:source.attached=false;break;
            case 5:source.item.text="已编辑";source.item.rich_message=null;break;
            case 6:selectedObject.deleted=true;break;
            case 7:source.item=new MessageObject();break;
            case 8:selectedObject.noforwards=true;break;
        }
        popup.detach();
        while(!AndroidUtilities.tasks.isEmpty()) AndroidUtilities.tasks.remove().run();
        assert popup.listeners.isEmpty();
        if(change==0){
            assert shown!=null;
            if(branch!=4){
                assert dim && !shown.dim && MessagesController.hints==1;
                shown.dismiss.run();assert !dim;
            }
        } else {
            assert shown==null && MessagesController.hints==0;
            if(branch!=4)assert !dim : "失效时遮罩未释放";
        }
    }
    public static void main(String[] args){
        List<String> failures=new ArrayList<>();
        for(int branch=0;branch<5;branch++){
            for(int change=0;change<=(branch==4?5:8);change++){
                if(branch==1 && change==8) continue;
                try{new Probe().exercise(branch,change);}
                catch(AssertionError e){failures.add(branch+"/"+change+" "+e.getMessage());break;}
            }
        }
        for(int branch=0;branch<5;branch++){
            for(int change=0;change<=6;change++){
                try{new Probe().accountCase(branch,change);}
                catch(AssertionError e){failures.add(e.getMessage()+"");}
            }
        }
        assert failures.isEmpty():failures;
    }
}
"""
