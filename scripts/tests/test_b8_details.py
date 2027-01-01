# SPDX-License-Identifier: GPL-2.0-or-later
"""离线执行宿主菜单点击、详情分支与选中项清理。合成窗口只验证逻辑，不作界面验收。"""
import tempfile
import unittest

from b8_sources import compile_run
from mercury_sources import patched_sources
from test_b8_menu import CHAT, HOST, WIDGETS, section


class DetailsTest(unittest.TestCase):
    def test_details(self):
        chat, = patched_sources(CHAT)
        bind = section(chat[chat.index("scrimPopupWindowItems[a] = cell;"):],
                       "final int i = a;", "if (option == OPTION_TRANSLATE)")
        dispatch = chat[chat.index("private void processSelectedOption(int option)"):]
        click = (section(dispatch, "private void processSelectedOption(", "case OPTION_RETRY:")
                 + section(dispatch, "case IllgramMenuOptions.INFO:", "case IllgramMenuOptions.REPEAT:")
                 + "}\n" + section(dispatch, "selectedObject = null;\n        selectedObjectGroup = null;\n"
                                          "        selectedObjectToEditCaption = null;\n        closeMenu(!preserveDim);",
                                  "public void showSuggestionOfferForEditMessage("))
        source = (HOST[:HOST.index("class MessagePreviewParams")].replace(
                      "    MenuHost createErrorBulletin(String text){",
                      "    MenuHost createErrorBulletin(String text,Object theme){return createErrorBulletin(text);}\n"
                      "    MenuHost createErrorBulletin(String text){", 1)
                  + """class IllgramMenuOptions {
                      static final int DETAILS=708824, INFO=708825;
                      static boolean detailsVisible(){return IllgramFeatures.hidden == 0;}
                  }"""
                  + "class ChatActivity extends MenuHost {\n" + FIXTURE
                  + section(chat, "private void illgramMessageInfo(", "private static final class IllgramForward")
                  + section(chat, "private boolean illgramCurrentPage()", "    }\n") + "}\n"
                  + section(chat, "private boolean illgramOrdinaryMessage(", "private boolean illgramForwardable(")
                  + section(chat, "private void illgramDetails(", "private java.lang.ref.WeakReference<MessagePreviewParams>")
                  + click + BIND + bind + "}\n" + CASES)
        with tempfile.TemporaryDirectory(prefix="details-") as tmp:
            dialogs = WIDGETS.replace("Click save;", """Click save, item; CharSequence[] choices;
                Builder setItems(CharSequence[] rows,Click handler){choices=rows;item=handler;return this;}""")
            compile_run(tmp, {"ChatActivity.java": source, "Widgets.java": dialogs}, "ChatActivity")


FIXTURE = """
    int currentAccount, chatMode, MODE_DEFAULT;
    long dialog_id=8;
    MessageObject selectedObject=new MessageObject(), selectedObjectToEditCaption;
    Object selectedObjectGroup;
    boolean isSecretChat(){return false;}
    boolean isInPreviewMode(){return false;}
    boolean isInBubbleMode(){return false;}
    Object themeDelegate;
    boolean canSaveSelectedMessage(MessageObject item){return !item.locked;}
    static class R { static class string {static int OK=1,Cancel=2;} }
    boolean historyEnabled=true, combined;
    MessageObject opened;
    ChatActivity mgGhost=this;
    boolean canShowHistory(MessageObject item){return historyEnabled && item!=null;}
    void showHistory(MessageObject item){assert dialog==null && historyEnabled; opened=item;}
    void showDialog(AlertDialog picker, java.util.function.Consumer<AlertDialog> dismissed) {
        assert dialog==null;
        dialog=(AlertDialog.Builder)picker;
        dialog.onClosed=d -> { dialog=null; dismissed.accept(d); };
    }
    static class UserObject {static int VERIFY=12;}
    static class LocaleController {
        static String getString(int key){return "OK";}
        static String formatDateTime(int n,boolean b){return "time"+n;}
    }
    static class Cell {
        java.util.function.Consumer<Cell> listener;
        void setOnClickListener(java.util.function.Consumer<Cell> listener){this.listener=listener;}
        void click(){listener.accept(this);}
    }
    Cell cell=new Cell();
    View menu=new View();
    void closeMenu(boolean hideDim){assert scrimPopupWindow==menu; scrimPopupWindow=null;}
"""

BIND = """
    void bind(){
        MessageObject message=selectedObject;
        int a=0;
        Integer option=combined ? IllgramMenuOptions.INFO : IllgramMenuOptions.DETAILS;
        ArrayList<Integer> options=new ArrayList<>(List.of(option));
        scrimPopupWindow=menu;
"""

CASES = """
    void exerciseInfo(String action) {
        UserConfig.selectedAccount=0;
        IllgramFeatures.enabled=true;
        IllgramFeatures.hidden=0;
        MessageObject item=selectedObject;
        messagesDict[0].put(item.getId(),item);
        combined=true;
        bind();
        cell.click();
        assert selectedObject==null && dialog==null && opened==null;
        menu.detach();
        AndroidUtilities.drain();
        assert dialog.title.equals("消息信息");
        assert Arrays.equals(dialog.choices,new String[]{"消息详情","本机编辑记录"});
        AlertDialog.Builder picker=dialog;
        if(!action.equals("取消")) picker.item.click(picker,action.startsWith("详情") ? 0 : 1);
        AndroidUtilities.drain();
        assert picker==dialog && opened==null : "二级菜单尚未退场";
        switch(action) {
            case "详情隐藏": IllgramFeatures.hidden=64; break;
            case "关闭记录": historyEnabled=false; break;
            case "切号": UserConfig.selectedAccount=1; break;
            case "离页": last=false; break;
            case "被替换": messagesDict[0].put(item.getId(),new MessageObject()); break;
            case "受保护": item.locked=true; break;
        }
        picker.close();
        AndroidUtilities.drain();
        if(action.equals("详情")) assert dialog!=null && dialog.message.contains("53") && opened==null;
        else if(action.equals("记录")) assert opened==item && dialog==null;
        else assert opened==null && dialog==null : action;
    }

    void exercise(String action){
        IllgramFeatures.enabled=true;
        UserConfig.selectedAccount=0;
        MessageObject item=selectedObject;
        messagesDict[0].put(item.getId(),item);
        bind();
        if(action.equals("点击前失效")) item.locked=true;
        cell.click();
        assert selectedObject==null && scrimPopupWindow==null;
        assert dialog==null : "菜单关闭前已弹出详情";
        switch(action){
            case "已删除": item.deleted=true; break;
            case "被替换": messagesDict[0].put(item.getId(),new MessageObject()); break;
            case "被移除": messagesDict[0].clear(); break;
            case "变为受保护": item.locked=true; break;
            case "关闭配置": IllgramFeatures.enabled=false; break;
            case "搜索": filtered=true; messagesDict[0].clear(); filteredMessagesDict.put(item.getId(),item); break;
            case "暂停": paused=true; break;
            case "切换账号": UserConfig.selectedAccount=1; break;
            case "切换会话": dialog_id=9; break;
            case "其他弹窗": busy=true; break;
            case "其他菜单": scrimPopupWindow=new View(); break;
            case "页面已关": last=false; break;
        }
        menu.detach();
        AndroidUtilities.drain();
        assert menu.listeners.isEmpty();
        switch(action){
            case "普通": case "搜索":
                assert dialog!=null && dialog.title.equals("消息详情") && dialog.message.contains("53")
                        && dialog.message.contains("time2") && !dialog.message.contains(item.message);
                assert warning==null;
                break;
            case "暂停": case "切换账号": case "切换会话": case "页面已关": case "其他弹窗": case "其他菜单":
                assert dialog==null && warning==null; break;
            default: assert dialog==null && warning!=null : "失效消息缺少提示";
        }
    }
    public static void main(String[] args){
        ArrayList<String> failures=new ArrayList<>();
        for(String action:List.of("普通","搜索","点击前失效","已删除","被替换","被移除","变为受保护","关闭配置",
                                  "暂停","切换账号","切换会话","页面已关","其他弹窗","其他菜单")){
            try {new ChatActivity().exercise(action);}
            catch(AssertionError error){failures.add(action+" "+error.getMessage());}
        }
        assert failures.isEmpty() : failures;
        for(String action:List.of("详情","记录","取消","详情隐藏","关闭记录","切号","离页","被替换","受保护"))
            new ChatActivity().exerciseInfo(action);
    }
}
"""
