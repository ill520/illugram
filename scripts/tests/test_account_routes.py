# SPDX-License-Identifier: GPL-2.0-or-later
"""离线核对真实宿主的账号入口、网络入口和分槽，不读用户数据。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import LAYERS, patched_sources, jdk_bin


class AccountRoutes(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        base = "TMessagesProj/src/main/java/org/telegram/"
        (cls.config, cls.app, cls.net, cls.login, cls.info, cls.pool, cls.editor,
         cls.image, cls.rotation, cls.native) = patched_sources(
             *(base + name + ".java" for name in (
                 "messenger/UserConfig", "messenger/ApplicationLoader", "tgnet/ConnectionsManager",
                 "ui/LoginActivity", "ui/UserInfoActivity", "ui/ProxyListActivity",
                 "ui/ProxySettingsActivity", "messenger/ImageLoader", "messenger/ProxyRotationController")),
             "TMessagesProj/jni/tgnet/ConnectionsManager.cpp")
        # 三个类都是补丁新增的，固定宿主里没有原文件。按登记顺序重放到最终层。
        paths = [base + name + ".java" for name in (
            "ui/AccountProxyActivity", "tgnet/AccountRoute", "tgnet/DevicePrivacy")]
        layers = LAYERS["CORE"]
        split = layers.index("account-fixes")
        with tempfile.TemporaryDirectory() as tmp:
            for batch in (layers[layers.index("account-routes"):split], layers[split:]):
                patches = [LAYERS["LAYERS"] / (name + ".patch") for name in batch]
                subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all",
                                *("--include=" + path for path in paths), *patches], cwd=tmp, check=True)
                if batch[-1] == "login-environment":
                    cls.original_page = (Path(tmp) / paths[0]).read_text(encoding="utf-8")
            cls.page, cls.route, cls.privacy = ((Path(tmp) / path).read_text(encoding="utf-8") for path in paths)

    def assert_order(self, source, *calls):
        previous = -1
        for call in calls:
            position = source.find(call)
            self.assertGreater(position, previous, f"缺少调用或顺序不符：{call}")
            previous = position

    def test_unlimited_by_default(self):
        self.assertNotIn('on("moreaccounts")', self.config)
        self.assertNotIn("AddAccountInfo1", self.info)
        for name in ("SettingsRegistry", "SettingsHub"):
            self.assertNotIn("B8_MOREACCOUNTS", (Path(__file__).resolve().parents[2] /
                ("android/src/org/fluxgram/ui/" + name + ".java")).read_text())

    def test_proxy_before_network(self):
        self.assertIn("AccountRoute.initialize(currentAccount)", self.net)
        self.assertLess(self.net.index("AccountRoute.initialize(currentAccount)"), self.net.index("native_init(currentAccount"))
        self.assertIn("proxyStarted = true", self.native)
        self.assertLess(self.native.index("proxyStarted = true"), self.native.index("    initEngine();"))
        early = self.native.split("if (!proxyStarted) {")[1].split("return;")[0]
        for field in ("proxyAddress", "proxyPort", "proxyUser", "proxyPassword", "proxySecret"):
            self.assertIn(field + " =", early)

    def test_rotation_and_delete_guards(self):
        self.assertIn("AccountRoute.follows", self.rotation)
        self.assertIn("AccountRoute.applyOverride(a)", self.net)
        self.assertEqual(self.pool.count("AccountProxyActivity.protect("), 2)
        self.assertLess(self.editor.index("if (poolOnly)"), self.editor.index("SharedConfig.currentProxy = currentProxyInfo"))

    def test_account_menu_and_download(self):
        self.assertIn("new AccountProxyActivity(currentAccount, false)", self.info)
        original = added_class("ui/LoginActivity")
        self.assertIn("new AccountProxyActivity(currentAccount, false)", original)
        self.assertIn("AccountRoute.cancel", original)
        # 合并层先接通原槽入口，登录层再按页面模式与槽位归属分流。
        self.assertIn("proxyButtonView.setOnClickListener(v -> presentFragment(AccountProxyActivity.forLogin(currentAccount)))",
                      added_class("ui/LoginActivity", "account-fixes"))
        click = self.login.split("proxyButtonView.setOnClickListener(v -> {", 1)[1].split("});", 1)[0]
        self.assert_order(click, "if (activityMode == MODE_LOGIN) openLoginEnvironment(false);",
                          "else presentFragment(new AccountProxyActivity(currentAccount, false));")
        opening = self.login.split("public void openLoginEnvironment(boolean reopenQr)", 1)[1].split("\n    }", 1)[0]
        self.assert_order(opening, "!canEditLoginEnvironment()", "presentFragment(AccountProxyActivity.forLogin(currentAccount))")
        self.assertIn("if (UserConfig.getInstance(slot).isClientActivated()) return new AccountProxyActivity(slot, false)", self.page)
        self.assertNotIn("AccountRoute.cancel(currentAccount)", self.login)
        destroy = self.login.split("public void onFragmentDestroy()", 1)[1].split("\n    }", 1)[0]
        self.assertIn("loginSlot.releaseLoginSlot()", destroy)
        for forbidden in ("AccountRoute.cancel(", "abandonLogin(", "clearCurrentState("):
            self.assertNotIn(forbidden, destroy)
        back = self.login.split("public boolean onBackPressed(boolean invoked)", 1)[1].split("\n    }", 1)[0]
        self.assertIn("if (invoked) abandonLogin();", back.split("if (emailChangeIsSuggestion", 1)[0])
        self.assert_order(back.split("if (emailChangeIsSuggestion", 1)[1],
                          "currentViewNum == VIEW_PHONE_INPUT", "if (invoked)", "abandonLogin();")
        stop = self.login.split("private void onDoneButtonPressed(boolean progressOnly)", 1)[1].split("\n    }", 1)[0]
        self.assert_order(stop, "setNegativeButton(", "phone.finishSubmission(true)", "abandonLogin();",
                          "if (newAccount) finishFragment()", "step.view.onCancelPressed()")
        self.assert_order(stop.split("step.view.onCancelPressed()", 1)[1],
                          "abandonLogin();", "if (newAccount)", "finishFragment()")
        abandon = self.login.split("private void abandonLogin()", 1)[1].split("\n    }", 1)[0]
        self.assert_order(abandon, "loginSlot != UserConfig.getInstance(currentAccount)", "loginSlot.isClientActivated()",
                          "clearCurrentState()", "AccountRoute.abandonLogin(currentAccount)")
        # 保留旧层三个接入点的检查，再逐个验证新增层接管后没有旁路。
        before = Path(__file__).resolve().parents[2] / "hosts/mercurygram/account-routes.patch"
        self.assertEqual(sum(line.startswith("+") and "AccountRoute.open(" in line
                             for line in before.read_text().splitlines()), 3)
        self.assertNotIn("AccountRoute.open(", self.image)
        self.assertEqual(self.image.count("WebRoute.capture(currentAccount)"), 3)
        tasks = self.image.split("private abstract class WebTask", 1)[1].split("private class ThumbGenerateTask", 1)[0]
        self.assertNotIn(".openConnection(", tasks)
        self.assertNotIn("isSafeHttpUrl(", tasks)
        self.assertEqual(tasks.count("ticket.open("), 2)
        self.assertEqual(tasks.count("ticket.input("), 2)
        self.assertEqual(tasks.count("ticket.release("), 2)
        for name, path in (("HttpFileTask", "download(url, finalFile"),
                           ("HttpImageTask", "download(overrideUrl"),
                           ("ArtworkLoadTask", "ticket.open(location")):
            with self.subTest(task=name):
                body = tasks.split("class " + name + " extends WebTask", 1)[1].split("\n    }", 1)[0]
                self.assertIn(path, body)
                self.assertIn("WebRoute.Ticket ticket", body)
                self.assertIn("ticket.cancel()", body)
        self.assertIn("new HttpFileTask(url, oldTask.ext, account, oldTask.ticket)", self.image)
        self.assertIn("new HttpImageTask(cacheImage, imageSize, overrideUrl, ticket)", tasks)
        self.assertIn("new ArtworkLoadTask(cacheImage, ticket)", tasks)
        self.assertIn("new HttpImageTask(cacheImage, 0, result, ticket)", tasks)
        self.assertIn("webTicket == null ? url : webTaskKey(currentAccount, url)", self.image)
        self.assertEqual(self.image.count("imageLoadingByUrl.put(pendingKey, img)"), 2)
        self.assertEqual(tasks.count("imageLoadingByUrl.get(cacheImage.webKey) == cacheImage"), 2)
        self.assertIn("fileDidLoadedOnQueue(cacheImage.webKey, file,", tasks)
        self.assertIn("httpFileLoadTasksByKeys.put(pendingKey, next)", self.image)
        self.assertIn("retryHttpsTasks.put(pendingKey, retry)", self.image)

    def test_login_environment_defaults(self):
        # 保留对账号代理层自身默认值的检查，最终页面另测。
        page = added_class("ui/AccountProxyActivity")
        self.assertIn('text("登录环境设置", "Login environment")', page)
        self.assertIn("private boolean expanded;", page)
        self.assertIn("if (!expanded) return;", page)
        self.assertIn("expanded ? chosen : AccountRoute.FOLLOW", page)
        self.assertLess(page.index("AccountRoute.select("), page.index("new LoginActivity(slot)"))
        self.assertIn("SharedConfig.mg_useTor", page)
        self.assertIn("AccountRoute.globalEnabled()", page)
        self.assertIn("if (!expanded) chosen = AccountRoute.FOLLOW;", page)

    def test_final_login_environment_controls(self):
        self.assert_order(self.page, "LoginPolicy.Environment environment = LoginPolicy.start()",
                          'text("登录环境设置", "Login environment")', "AccountRoute.preview(environment,",
                          "if (!environment.enabled) return;", "UItem.asCheck(RANDOM_PHONE,",
                          'text("使用随机手机信息", "Use random phone information")', ".setChecked(environment.random)",
                          'text("选择代理", "Choose proxy")')
        self.assert_order(self.page, "LoginPolicy.environment(!environment.enabled, environment.choice, environment.random)",
                          "if (!environment.enabled) pinnedKey = null;", "if (adding && !environment.enabled) return;",
                          "if (adding && item.id == RANDOM_PHONE)", "LoginPolicy.environment(true, environment.choice, !environment.random)",
                          "LoginPolicy.environment(true, AccountRoute.mode(key), environment.random)")

    def test_shared_login_policies(self):
        self.assert_order(self.config, "LoginPolicy.nextSlot(reverse,", "if (slot >= 0) includeSlot(slot)")
        self.assertIn("return env.route(SharedConfig.mg_useTor, enabled,", self.route)
        self.assertIn("LoginPolicy.environment(true, choice, false).route(", self.route)
        self.assertIn("LoginPolicy.start().route(SharedConfig.mg_useTor, enabled, p.isValid(), false)", self.route)
        for call in ("new DevicePolicy(", "policy.enabled(slot)", "policy.get(slot)",
                     "policy.choose(slot, enabled)", "policy.clear(slot, logout)"):
            self.assertIn(call, self.privacy)

    def test_login_preparation_before_network(self):
        self.assert_order(self.original_page, "boolean prepareLogin()", "if (!LoginPolicy.available(",
                          "if (!DevicePrivacy.setRandomBeforeLogin(slot, environment.random))",
                          "AccountRoute.select(slot, key, true)")
        self.assert_order(self.original_page, "if (adding && item.id == CONTINUE)", "if (!prepareLogin()) return;",
                          ".attachAccount(slot)", "if (!presentFragment(new LoginActivity(slot), true))",
                          "AccountRoute.cancel(slot)", "cancelProfile(slot)")
        self.assertIn("private final AccountRoute.LoginEdit loginEdit;", self.page)
        # 只看这个方法本身，文件前部的代理行刷新也会读取同一项选择。
        login = self.page.split("AccountProxyActivity forLogin(int slot)", 1)[1].split("return page;", 1)[0]
        self.assert_order(login, "new AccountProxyActivity(slot, true, AccountRoute.editLogin(slot))",
                          "String key = AccountRoute.choice(slot)")
        prepare = self.page.split("boolean prepareLogin()", 1)[1].split("public static void cancelProfile", 1)[0]
        self.assertNotIn("AccountRoute.isAddingLogin(slot)", prepare)
        self.assertNotIn("AccountRoute.saveLogin(", prepare)
        self.assert_order(prepare, "if (!adding || opening || choosingPool || waitingForPool) return false;", "if (editingLogin)",
                          "AccountRoute.saveEdit(loginEdit, key, environment.random)",
                          "if (result == AccountRoute.EditResult.ENDED)", "opening = true;", "loginEdit.adding",
                          "请重新添加账号", "finishFragment();\n                return false;",
                          "saved = result == AccountRoute.EditResult.SAVED;",
                          "if (!LoginPolicy.available(",
                          "boolean readable = AccountRoute.loginStorageReady()",
                          "if (readable && AccountRoute.hasLogin(slot))",
                          "saved = readable && AccountRoute.startNewLogin(slot, key, environment.random)",
                          "if (!saved)", "无法保存手机信息设置", "return true;")
        save = self.route.split("boolean saveLogin(", 1)[1].split("boolean beginLogin(", 1)[0]
        self.assert_order(save, "if (!DevicePrivacy.updateLogin(slot, fields, random, false))",
                          "if (!restore(slot, read(slot))) return false;", "ConnectionsManager.resumeLoginInit(slot)")
        self.assert_order(self.page, "if (opening || choosingPool) return;", "if (adding && item.id == CONTINUE)", "if (!prepareLogin()) return;",
                          "if (editingLogin) {", "if (!presentFragment(new LoginActivity(slot), true))",
                          "无法打开登录页")
        self.assert_order(self.page, "BaseFragment addAccount(int slot)", "if (AccountRoute.isAddingLogin(slot))",
                          "return new LoginActivity(slot)", "return new AccountProxyActivity(slot, true)")
        self.assert_order(self.login, "AccountRoute.beginLogin(currentAccount, newAccount)", "loginSlot.retainLoginSlot()",
                          "if (ready)", "ApplicationLoader.attachAccount(currentAccount)", "loginAttached = true",
                          "AccountRoute.signedIn(currentAccount)", "setCurrentUser(res.user)")
        self.assert_order(self.net, "AccountRoute.initialize(currentAccount)", "DevicePrivacy.profile(currentAccount)",
                          "native_init(currentAccount, version, layer, apiId, profile.model, profile.system,",
                          "DevicePrivacy.initialized(currentAccount, profile)")

    def test_sparse_discovery_and_growth(self):
        self.assertIn("AccountSlots.discover", self.app)
        resume = self.route.split("int resumeSlot()", 1)[1].split("void abandonLogin(", 1)[0]
        self.assert_order(resume, "if (!UserConfig.canResumeLogin(slot) || active(slot)) continue;",
                          "Login login = read(slot);", "selected = slot;")
        self.assert_order(self.config, "int resume = AccountRoute.resumeSlot();",
                          "if (canResumeLogin(resume)", "includeSlot(resume);")
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            table = path / "AccountSlots.java"
            table.write_text(added_class("messenger/AccountSlots"))
            probe = path / "Probe.java"
            probe.write_text(PROBE)
            jdk = jdk_bin()
            subprocess.run([jdk / "javac", "-d", path, table, probe], check=True, timeout=30)
            subprocess.run([jdk / "java", "-ea", "-cp", path, "org.telegram.messenger.Probe"],
                           check=True, timeout=20)


def added_class(name, layer="account-routes"):
    path = Path(__file__).resolve().parents[2] / "hosts/mercurygram" / (layer + ".patch")
    body = path.read_text().split("+++ b/TMessagesProj/src/main/java/org/telegram/" + name + ".java\n")[1]
    return "\n".join(line[1:] for line in body.split("diff --git ", 1)[0].splitlines() if line.startswith("+"))


PROBE = """
package org.telegram.messenger;
import java.util.*;
class Probe {
    public static void main(String[] args) throws Exception {
        assert AccountSlots.discover(new String[]{"userconfig49.xml", "userconfig7.xml.bak",
            "userconfig0.xml", "userconfig-2.xml", "userconfig2147483647.xml", "other.xml",
            "userconfig7.xml", "userconfig999999999999.xml"}).equals(new TreeSet<>(List.of(0, 7, 49)));
        AccountSlots<Integer> slots = new AccountSlots<>(-1);
        Thread[] workers = new Thread[8];
        for (int i=0; i<workers.length; i++) {
            final int worker = i;
            workers[i] = new Thread(() -> {
                for (int j=worker; j<200; j+=8) slots.put(j, j);
            });
            workers[i].start();
        }
        for (Thread t : workers) t.join();
        for (int i=0; i<200; i++) assert slots.get(i)==i;
        assert slots.get(10000000)==-1;
        assert slots.lock(51)==slots.lock(51) && slots.lock(51)!=slots.lock(50);
    }
}
"""
