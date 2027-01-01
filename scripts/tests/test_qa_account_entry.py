# SPDX-License-Identifier: GPL-2.0-or-later
"""只对可信宿主执行账号菜单源码，所有账号、登录页、切换动作均为合成替身。

python3 scripts/tests/test_qa_account_entry.py --host <已套层宿主>
python3 scripts/tests/test_qa_account_entry.py --host ../../qa24/host --expect-legacy

普通 unittest discover 只自检提取器。未验证 Android 绘制、持久化或真实登录。
"""
import argparse
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin


def method(source, signature):
    """按宿主类成员的缩进提取，保留内部条件和回调。"""
    start = "    public " + signature
    if source.count(start) != 1:
        raise ValueError(f"无法唯一定位 {signature}，请核对宿主版本")
    pos = source.index(start)
    return source[pos:source.index("\n    }", pos) + 6]


def selector(source):
    body = method(source, "boolean openAccountSelector(")
    # 排除调试菜单和布局装饰，执行添加入口、账号列表构造和切换回调。
    add = body[:body.index("if (BuildConfig.DEBUG_PRIVATE_VERSION)")]
    rows = body[body.index("if (accountNumbers.size()"):body.index("o.setBlur(")]
    if "R.string.AddAccount" not in add or "o.addView(" not in rows:
        raise ValueError("账号菜单结构已变，请核对添加入口及账号行")
    return add + rows + "return true; }"


def fixture(host):
    java = host / "TMessagesProj/src/main/java"
    config = (java / "org/telegram/messenger/UserConfig.java").read_text(encoding="utf-8")
    tabs = (java / "org/telegram/ui/MainTabsActivity.java").read_text(encoding="utf-8")
    hidden = (java / "it/belloworld/mercurygram/HiddenAccountHelper.java").read_text(encoding="utf-8")
    limits = re.findall(r"public final static int MAX_ACCOUNT_(?:DEFAULT_)?COUNT = \d+;", config)
    dynamic = "public static volatile int MAX_ACCOUNT_COUNT = 1;" in config
    if dynamic:
        limits.append("static int MAX_ACCOUNT_COUNT = 8;")
    if len(limits) != 2:
        raise ValueError("未找到两个账号上限，请核对 UserConfig")
    methods = ["int getActivatedAccountsCount(", "int getMaxAccountCount(", "boolean isValidAccount("]
    if "public final static int MAX_ACCOUNT_COUNT = 8;" not in limits:
        methods += ["boolean canAddAccount(", "int nextLoginAccount("]
    config_code = limits + [method(config, "static " + name) for name in methods]
    if dynamic:
        config_code += [method(config, "static synchronized void includeSlot("), "int loginScreenCount;"]
    if "public static boolean canResumeLogin(" in config:
        config_code.append(method(config, "static boolean canResumeLogin("))
    visible = [method(hidden, "static " + signature) for signature in (
        "boolean isAccountHidden(", "boolean isVisibleActivatedAccount(",
        "void collectVisibleAccountNumbers(ArrayList<Integer> out)",
        "void collectVisibleAccountNumbers(ArrayList<Integer> out, int excludedAccount, Boolean testBackend)")]
    return (JAVA.replace("@CONFIG@", "\n".join(config_code))
            .replace("@VISIBLE@", "\n".join(visible)).replace("@SELECTOR@", selector(tabs)))


JAVA = r"""
package org.telegram.ui;
import java.util.*;
import java.util.function.Consumer;

class IllgramFeatures {
    static boolean enabled;
    static boolean on(String name) { assert name.equals("moreaccounts"); return enabled; }
}
class AccountInstance {
    static UserConfig getInstance(int i) { return UserConfig.getInstance(i); }
}
class AccountRoute {
    static int resumeSlot() { return -1; }
    static boolean hasLogin(int slot) { return false; }
    static boolean isAddingLogin(int slot) { return false; }
}
class UserConfig {
    @CONFIG@
    static boolean isDeferredSlot(int slot) { return false; }
    static final UserConfig[] accounts = new UserConfig[201];
    static UserConfig getInstance(int i) {
        if (accounts[i] == null) accounts[i] = new UserConfig();
        return accounts[i];
    }
    UserConfig getUserConfig() { return this; }
    long loginTime;
    boolean active, loginOpened;
    boolean isClientActivated() { return active; }
    static boolean hasPremiumOnAccounts() { return false; }
}
class ConnectionsManager {
    static ConnectionsManager getInstance(int i) { throw new AssertionError("不应查询网络"); }
    boolean isTestBackend() { return false; }
}
class HiddenAccountHelper {
    static boolean hasHiddenAccount(int i) { return false; }
    @VISIBLE@
}
class Entry {
    static class R {
        static class drawable { static int msg_addbot; }
        static class string { static int AddAccount; }
    }
    static class View {
        int slot;
        Runnable click;
        View(int i) { slot = i; }
        void setOnClickListener(Consumer<View> fn) { click = () -> fn.accept(this); }
    }
    static class LayoutHelper { static int createLinear(int w, int h) { return 0; } }
    static class LaunchActivity {
        static LaunchActivity instance = new LaunchActivity();
        int switched = -1;
        void switchToAccount(int slot, boolean close) { switched = slot; }
    }
    static class ItemOptions {
        Runnable add;
        Map<Integer, View> rows = new HashMap<>();
        static ItemOptions makeOptions(Entry e, View button) { return e.menu; }
        void add(int icon, String title, Runnable action) { assert add == null; add = action; }
        int getItemsCount() { return add == null ? 0 : 1; }
        void addView(View view, int layout) { assert rows.put(view.slot, view) == null; }
        void addGap() {}
        void dismiss() {}
    }
    record LoginActivity(int slot) {}
    record AccountProxyActivity(int slot, boolean adding) {
        static AccountProxyActivity addAccount(int slot) { return new AccountProxyActivity(slot, true); }
    }
    record LimitReachedBottomSheet(Object owner, Object context, int type, int slot, Object arg) {}
    final int currentAccount = 0, TYPE_ACCOUNTS = 1;
    final ItemOptions menu = new ItemOptions();
    int target = -1;
    String getString(int id) { return "添加账号"; }
    View accountView(int slot, boolean selected) { return new View(slot); }
    Object getContext() { return this; }
    void showDialog(Object dialog) { throw new AssertionError("错误弹出会员限制"); }
    void presentFragment(LoginActivity login) { assert target == -1; target = login.slot(); }
    void presentFragment(AccountProxyActivity page) { assert page.adding() && target == -1; target = page.slot(); }
    @SELECTOR@

    static Entry open(boolean enabled, boolean canAdd) {
        IllgramFeatures.enabled = enabled;
        Entry e = new Entry();
        e.openAccountSelector(new View(-1));
        assert e.target == -1 : "未点击即跳转";
        assert (e.menu.add != null) == canAdd : "添加入口异常，开关=" + enabled
                + "，已占用=" + UserConfig.getActivatedAccountsCount();
        return e;
    }
    void clickAdd(int slot) {
        menu.add.run();
        assert target == slot : "预期登录槽位 " + slot + "，实际 " + target;
    }
    public static void main(String[] args) {
        for (int i = 0; i < 7; ++i) UserConfig.getInstance(i).active = true;
        open(false, true).clickAdd(7);
        UserConfig.getInstance(7).active = true;
        if (UserConfig.getMaxAccountCount() == Integer.MAX_VALUE) {
            for (int i=8; i<200; ++i) {
                Entry menu = open(i % 2 == 0, true);
                IllgramFeatures.enabled = !IllgramFeatures.enabled;
                menu.clickAdd(i);
                UserConfig.getInstance(i).active = true;
            }
            Entry all = open(false, true);
            assert all.menu.rows.size() == 200;
            for (int slot : new int[]{8,49,50,199}) {
                all.menu.rows.get(slot).click.run();
                assert LaunchActivity.instance.switched == slot;
            }
            UserConfig.getInstance(7).active = false;
            open(false, true).clickAdd(7);
            System.out.println("连续添加至 200，旧开关不影响登录，高位可切换，空位可复用");
            return;
        }
        open(false, false);
        if (args.length > 0) {
            assert UserConfig.MAX_ACCOUNT_COUNT == 8 : "不是旧版";
            open(true, false);
            System.out.println("旧版反例成立，开关两种状态均无法添加第 9 个账号");
            return;
        }
        Entry stale = open(true, true);
        IllgramFeatures.enabled = false;
        stale.clickAdd(-1);
        open(true, true).clickAdd(8);
        for (int i = 8; i < 49; ++i) UserConfig.getInstance(i).active = true;
        open(true, true).clickAdd(49);
        UserConfig.getInstance(49).active = true;
        open(true, false);
        assert UserConfig.MAX_ACCOUNT_COUNT == 50;
        Entry off = open(false, false);
        assert off.menu.rows.size() == 50 : "关闭扩容后账号行丢失";
        for (int slot : new int[]{8, 49}) {
            off.menu.rows.get(slot).click.run();
            assert LaunchActivity.instance.switched == slot : "切换目标错误 " + slot;
        }
        for (int i = 7; i < 49; ++i) UserConfig.getInstance(i).active = false;
        assert open(false, false).menu.rows.containsKey(49) : "高位账号丢失";
        System.out.println("第 9 个账号随开关启用，旧菜单重检通过，49 可加、50 已满，关闭后高位账号可见可切换");
    }
}
"""


def check(source, legacy=False):
    jdk = jdk_bin()
    with tempfile.TemporaryDirectory(prefix="qa-account-entry-") as tmp:
        (Path(tmp) / "Entry.java").write_text(source, encoding="utf-8")
        result = subprocess.run([jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                                 "-sourcepath", Path(__file__).resolve().parents[2] / "core/src",
                                 "-cp", ".", "-d", ".", "Entry.java"], cwd=tmp, timeout=30,
                                capture_output=True, text=True)
        if result.returncode:
            raise ValueError("账号菜单替身编译失败，请核对源码依赖和 JDK 17\n" + result.stderr[:500])
        cmd = [jdk / "java", "-ea", "-cp", ".", "org.telegram.ui.Entry"]
        result = subprocess.run(cmd + (["legacy"] if legacy else []), cwd=tmp, timeout=10,
                                capture_output=True, text=True)
        if result.returncode:
            raise AssertionError("账号入口检查失败\n" + result.stderr[:500])
        return result.stdout.strip()


class EntryProbeTest(unittest.TestCase):
    def test_selector_preserves_callback_and_rows(self):
        sample = """    public boolean openAccountSelector(View button) {
        if (ok) {
            o.add(icon, getString(R.string.AddAccount), () -> { action(); });
        }
        if (BuildConfig.DEBUG_PRIVATE_VERSION) { debug(); }
        if (accountNumbers.size() > 0) { o.addView(btn, layout); }
        o.setBlur(true);
    }"""
        part = selector(sample)
        self.assertIn("action();", part)
        self.assertIn("o.addView(btn, layout)", part)
        self.assertNotIn("debug();", part)
        with self.assertRaises(ValueError):
            selector(sample + sample)
        with self.assertRaises(ValueError):
            selector(sample.replace("R.string.AddAccount", "other"))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--host", required=True, type=Path)
    parser.add_argument("--expect-legacy", action="store_true", help="只接受旧版 8 账号上限反例")
    args = parser.parse_args()
    try:
        print(check(fixture(args.host), args.expect_legacy))
    except AssertionError as error:
        parser.exit(1, f"{error}\n")
    except (OSError, ValueError, RuntimeError, subprocess.TimeoutExpired) as error:
        parser.exit(2, f"无法检查账号入口，请核对宿主路径、源码和 JDK。{error}\n")
