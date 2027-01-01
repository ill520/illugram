# SPDX-License-Identifier: GPL-2.0-or-later
"""从其他账号的通知气泡付费、翻译和添加附件时，都使用气泡自己的账号。界面与网络为合成对象。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources

UI = "TMessagesProj/src/main/java/org/telegram/ui/"


def method(source, signature):
    start = source.index(signature)
    return source[start:source.index("\n    }", start) + 6] + "\n"


def part(source, start, end):
    pos = source.index(start)
    return source[pos:source.index(end, pos)]


class PageAccountTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        names = ("Components/AlertsCreator", "ChatActivity", "Cells/ChatActionCell", "Stars/StarsController",
                 "Stars/StarReactionsOverlay", "Stars/MessageSuggestionOfferSheet", "Components/EditTextCaption",
                 "Components/TranslateAlert3", "Components/ChatActivityEnterView", "Components/ChatAttachAlert",
                 "Components/ChatAttachAlertContactsLayout")
        cls.source = dict(zip(names, patched_sources(*(UI + name + ".java" for name in names))))

    def test_top_up_and_translation_follow_page(self):
        alerts, caption = self.source["Components/AlertsCreator"], self.source["Components/EditTextCaption"]
        alert3, attach = self.source["Components/TranslateAlert3"], self.source["Components/ChatAttachAlert"]
        java = JAVA
        for key, body in {
            "PAID": method(alerts, "public static boolean illgramTopUpElsewhere(int account)")
                    + method(alerts, "public static boolean ensurePaidMessageConfirmation(int currentAccount, long dialogId, "
                                     "int count, Utilities.Callback<Long> confirmedPrice, long stars)"),
            "WINDOW": method(alerts, "private static boolean illgramNoPayWindow(Activity activity)")
                      + part(alerts, "public static void showPayForMessageAlert(", "        String chatName =") + "asked++; }",
            "ERROR": part(alerts, 'if ("BALANCE_TOO_LOW".equalsIgnoreCase(error.text)) {',
                          ' else if (error.text.equals("JOIN_GUARD_TIMEOUT"))'),
            "TRANSLATE": method(caption, "public void translateSelected()"),
            "ACCOUNT": method(alert3, "public TranslateAlert3 setAccount(int account)"),
            "ATTACH": re.search(r"\n +(currentAccount = parentFragment [^\n]+)", attach).group(1),
        }.items():
            java = java.replace("@" + key + "@", body)
        with tempfile.TemporaryDirectory(prefix="illgram-page-account-") as tmp:
            toast = Path(tmp, "Toast.java")
            toast.write_text("""package android.widget;
public class Toast {
    public static int LENGTH_LONG, shown;
    public static String last;
    public static Toast makeText(Object c, CharSequence text, int time) { last = text.toString(); return new Toast(); }
    public void show() { shown++; }
}
""", encoding="utf-8")
            path = Path(tmp, "Probe.java")
            path.write_text(java, encoding="utf-8")
            jdk = jdk_bin()
            subprocess.run([jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none", "-d", tmp, toast, path],
                           check=True, timeout=30)
            subprocess.run([jdk / "java", "-ea", "-cp", tmp, "org.fluxgram.ui.Probe"], check=True, timeout=15)

    def test_every_chat_top_up_entry_checks_account(self):
        for name, count in {"Components/AlertsCreator": 3, "ChatActivity": 3, "Cells/ChatActionCell": 1,
                            "Stars/MessageSuggestionOfferSheet": 1, "Stars/StarReactionsOverlay": 1}.items():
            lines = self.source[name].split("\n")
            entries = [i for i, line in enumerate(lines) if "new StarsIntroActivity.StarsNeededSheet(" in line]
            self.assertEqual(count, len(entries), name)
            for i in entries:
                self.assertIn("illgramTopUpElsewhere(", "\n".join(lines[max(0, i - 7):i + 1]), f"{name}:{i + 1}")
        stars = [line for line in self.source["Stars/StarsController"].split("\n")
                 if "StarsNeededSheet.TYPE_REACTIONS" in line]
        self.assertEqual(4, len(stars))
        self.assertTrue(all("illgramTopUpElsewhere(currentAccount)" in line for line in stars))

    def test_paid_confirmation_never_skipped_without_window(self):
        alerts = self.source["Components/AlertsCreator"]
        for name in ("showPayForMessageAlert(", "ensurePaidMessagesMultiConfirmation("):
            body = part(alerts, "public static " + ("void " if name.startswith("show") else "boolean ") + name,
                        "showAlertWithCheckboxWithBalance(")
            self.assertIn("if (illgramNoPayWindow(activity)) return", body, name)

    def test_input_and_attach_panels_use_page_account(self):
        field = self.source["Components/ChatActivityEnterView"]
        self.assertIn("return currentAccount;", method(field, "protected int selectionTranslateAccount()").replace("\n", " "))
        contacts = self.source["Components/ChatAttachAlertContactsLayout"]
        self.assertEqual(2, contacts.count("int currentAccount = parentAlert.currentAccount;"))


JAVA = r"""
package org.fluxgram.ui;
import java.util.*;
class UiText {static String pick(String zh,String en){return zh;}}
public class Probe {
    static class UserConfig {static int selectedAccount=1;}
    static class ApplicationLoader {static Object applicationContext=new Object();}
    static class Utilities {interface Callback<T>{void run(T value);}}
    static class Activity {}
    static class Theme {static class ResourcesProvider {}}
    static class DarkThemeResourceProvider extends Theme.ResourcesProvider {}
    static class BaseFragment {
        int account=1;
        int getCurrentAccount(){return account;}
        boolean hasShownSheet(){return false;} Theme.ResourcesProvider getResourceProvider(){return null;}
    }
    static class LaunchActivity {static BaseFragment getSafeLastFragment(){return new BaseFragment();}}
    static class PhotoViewer {static PhotoViewer getInstance(){return new PhotoViewer();} boolean isVisible(){return false;}}
    static class AndroidUtilities {static Activity window=new Activity();static Activity getActivity(){return window;}}
    static class DialogObject {
        static String getShortName(int account,long id){return "合成会话";}
        static long getMessagesStarsPrice(Object blocked){return 0;}
    }
    static class MessagesController {
        static MessagesController getInstance(int account){return new MessagesController();}
        long getSendPaidMessagesStars(long id){return 10;} Object isUserContactBlocked(long id){return null;}
        Prefs getMainSettings(){return new Prefs();}
    }
    static class Balance {long amount;}
    static class StarsController {
        static Map<Integer,StarsController> all=new HashMap<>();
        static StarsController getInstance(int account){return all.computeIfAbsent(account,a->new StarsController());}
        static long getAllowedPaidStars(Object request){return 10;} static long getPeer(Object request){return 5;}
        Map<Long,Integer> sendingMessagesCount=new HashMap<>();
        Balance balance=new Balance();
        Balance getBalance(){return balance;} boolean balanceAvailable(){return true;}
        void invalidateBalance(Runnable done){done.run();}
        void getBalance(boolean force,Runnable done,boolean now){done.run();}
    }
    static class StarsIntroActivity {static class StarsNeededSheet {
        static final int TYPE_PRIVATE_MESSAGE=1;static int shown;
        StarsNeededSheet(Object c,Object r,long price,int type,String name,Runnable done,long id){}
        void show(){shown++;}
    }}
    static int asked;
    static class Prefs {static long agreed=10;long getLong(String key,long value){return agreed;}}
    @WINDOW@
    @PAID@
    static class Err {String text="BALANCE_TOO_LOW";}
    static void processError(int currentAccount,Err error,Object request){
        @ERROR@
    }
    static class TranslateAlert3 {
        static TranslateAlert3 last;int currentAccount=UserConfig.selectedAccount;boolean shown;
        TranslateAlert3(Object c,Object r){last=this;}
        @ACCOUNT@
        TranslateAlert3 setText(CharSequence s){return this;} TranslateAlert3 setSecret(boolean b){return this;}
        TranslateAlert3 setOnUse(Utilities.Callback<CharSequence> use){return this;} void show(){shown=true;}
    }
    static class Text {
        CharSequence subSequence(int a,int b){return "选中";} void replace(int a,int b,CharSequence s){}
    }
    static class Input {
        int selectionStart=0,selectionEnd=2,account;
        Object getContext(){return null;} Text getText(){return new Text();}
        int getSelectionStart(){return 0;} int getSelectionEnd(){return 2;} void setSelection(int a,int b){}
        boolean isSelectionTranslateSecret(){return false;} int selectionTranslateAccount(){return account;}
        @TRANSLATE@
    }
    static int attach(BaseFragment parentFragment){int currentAccount;@ATTACH@ return currentAccount;}
    public static void main(String[] args){
        for(int account:new int[]{1,2})for(boolean enough:new boolean[]{true,false}){
            android.widget.Toast.shown=StarsIntroActivity.StarsNeededSheet.shown=0;
            StarsController.getInstance(account).balance.amount=enough?100:3;
            List<Long> paid=new ArrayList<>();
            assert ensurePaidMessageConfirmation(account,5,1,paid::add,0);
            assert paid.size()==(enough?1:0);
            boolean sheet=!enough && account==1,notice=!enough && account==2;
            assert StarsIntroActivity.StarsNeededSheet.shown==(sheet?1:0) : "气泡账号打开了别的账号的充值页";
            assert android.widget.Toast.shown==(notice?1:0) && (!notice || android.widget.Toast.last.contains("切换到该账号"));
        }
        // 价格未经用户同意时必须弹出确认。没有窗口可弹时不能当成已经同意。
        Prefs.agreed=0;StarsController.getInstance(1).balance.amount=100;
        for(boolean window:new boolean[]{true,false}){
            AndroidUtilities.window=window?new Activity():null;
            android.widget.Toast.shown=asked=0;
            List<Long> paid=new ArrayList<>();
            assert ensurePaidMessageConfirmation(1,5,1,paid::add,0);
            assert paid.isEmpty() && asked==(window?1:0) && android.widget.Toast.shown==(window?0:1) : "没有确认就付费";
        }
        AndroidUtilities.window=new Activity();Prefs.agreed=10;
        for(int account:new int[]{1,2}){
            android.widget.Toast.shown=StarsIntroActivity.StarsNeededSheet.shown=0;
            processError(account,new Err(),null);
            assert StarsIntroActivity.StarsNeededSheet.shown==(account==1?1:0) && android.widget.Toast.shown==(account==2?1:0);
            Input input=new Input();input.account=account;input.translateSelected();
            assert TranslateAlert3.last.shown && TranslateAlert3.last.currentAccount==account : "翻译使用了错误的账号";
            BaseFragment page=new BaseFragment();page.account=account;
            assert attach(page)==account && attach(null)==1;
        }
    }
}
"""


if __name__ == "__main__":
    unittest.main()
