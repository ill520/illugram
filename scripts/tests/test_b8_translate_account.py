# SPDX-License-Identifier: GPL-2.0-or-later
"""重放翻译面板的实际构造入口，在预览和翻译请求前记录账号。不加载界面或服务。"""
import tempfile
import unittest

from b8_sources import PACKAGE, compile_run
from mercury_sources import patched_sources


class TranslateAccountTest(unittest.TestCase):
    def test_account_before_translation(self):
        source, sheet = patched_sources(PACKAGE + "Components/TranslateAlert2.java",
                                        PACKAGE + "ActionBar/BottomSheet.java")
        initial = next(line for line in sheet.splitlines() if "protected int currentAccount =" in line)
        start = source.index("    public TranslateAlert2(")
        constructors = source[start:source.index("        backgroundPaddingLeft = 0;", start)]
        start = source.index("    public static TranslateAlert2 showAlert(")
        entries = source[start:source.index("    public static String getToLanguage()", start)]
        self.assertEqual(entries.count("new TranslateAlert2("), 3)
        probe = (HOST.replace("ACCOUNT_FIELD", initial) + constructors
                 + "        firstAccount = currentAccount;\n    }\n" + entries + CASES)
        with tempfile.TemporaryDirectory(prefix="translate-account-") as tmp:
            compile_run(tmp, {"TranslateAlert2.java": probe,
                              "org/telegram/messenger/UserConfig.java": CONFIG}, "TranslateAlert2")


CONFIG = """
package org.telegram.messenger;
public class UserConfig { public static int selectedAccount; }
"""

HOST = """
import java.util.ArrayList;
import org.telegram.messenger.UserConfig;

class Context {}
class Theme { interface ResourcesProvider {} }
class URLSpan {}
class Utilities { interface CallbackReturn<A, B> {} }
class TLRPC { static class InputPeer {} static class MessageEntity {} }
class TL_iv { static class RichMessage {} }
class BaseFragment {
    Context getParentActivity() { return new Context(); }
    void showDialog(BottomSheet sheet) {}
}
class BottomSheet {
    ACCOUNT_FIELD
    BottomSheet(Context context, boolean focus, Theme.ResourcesProvider resources) {}
    public void dismiss() {}
    public void show() {}
    void setNoforwards(boolean value) {}
}
class TranslateAlert2 extends BottomSheet {
    final int firstAccount;
    void setFragment(BaseFragment fragment) {}
    void setOnLinkPress(Utilities.CallbackReturn<URLSpan, Boolean> link) {}
"""

CASES = """
    static final ArrayList<String> failures = new ArrayList<>();
    static void check(String entry, int expected, TranslateAlert2 alert) {
        if (alert.firstAccount != expected) {
            failures.add(entry + " 首次构造应使用账号 " + expected + "，实际 " + alert.firstAccount);
        }
    }
    public static void main(String[] args) {
        Context context = new Context();
        BaseFragment fragment = new BaseFragment();
        TLRPC.InputPeer peer = new TLRPC.InputPeer();
        for (int page : new int[]{0, 1}) {
            int global = 1 - page;
            UserConfig.selectedAccount = global;
            check("普通文字", page, showAlert(context, fragment, page, peer, 7, false,
                    "en", "zh", "sample", null, false, false, null, null));
            check("富文本", page, showAlert(context, fragment, page, peer, 7,
                    "en", "zh", new TL_iv.RichMessage(), false, null, null));
            check("机器人帮助", page, showAlert(context, fragment, page,
                    "en", "zh", "help", null, false, null, null));
            check("旧公开入口", global, new TranslateAlert2(context, "en", "zh", "old", null, null));
            assert UserConfig.selectedAccount == global : "不得切换全局账号";
        }
        assert failures.isEmpty() : failures;
    }
}
"""
