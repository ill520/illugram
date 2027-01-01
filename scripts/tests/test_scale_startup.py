# SPDX-License-Identifier: GPL-2.0-or-later
"""离线抽取启动代码，注入合成账号与线程故障。不测真机内存或通知送达率。"""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from mercury_sources import LAYERS, jdk_bin, patched_sources


def added_source(path):
    """AccountRoute 和 AccountSlots 在固定宿主中不存在，从新增层起重放。"""
    layers = LAYERS["CORE"]
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all", "--include=" + path,
                        *(LAYERS["LAYERS"] / (name + ".patch") for name in layers[layers.index("account-routes"):])],
                       cwd=tmp, check=True, timeout=20)
        return (Path(tmp) / path).read_text()


def local_names(src):
    return src.replace("org.telegram.tgnet.", "").replace("it.belloworld.mercurygram.folders.", "")


def method(src, signature):
    begin = src.index(signature)
    return src[begin:src.index("\n    }", begin) + 6]


def startup_parts(app):
    """保留旧循环供同一组桩做修改前后对照。"""
    begin = app.index("MgTorClient.preInit();") + len("MgTorClient.preInit();")
    actions = app[begin:app.index("// After per-account loadConfig:", begin)]
    if "startAccountNow(" not in app:
        contacts = app.rindex("for (int a : savedSlots)")
        return local_names(actions + app[contacts:app.index("\n        }", contacts) + 10]), ""
    scheduler = app[app.index("private static final java.util.LinkedHashMap<Integer,"):app.index(
        "public static void postInitApplication()")]
    return local_names(actions), local_names(scheduler)


class ScaleStartup(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        (cls.app, cls.queue, cls.storage, cls.paths, cls.config, cls.launch,
         cls.push, cls.msg, cls.location, cls.notices, cls.cleanup, cls.net) = patched_sources(*(
            prefix + name + ".java" for name in (
                "messenger/ApplicationLoader", "messenger/DispatchQueue2", "messenger/MessagesStorage",
                "messenger/FilePathDatabase", "messenger/UserConfig", "ui/LaunchActivity",
                "messenger/PushListenerController", "messenger/MessagesController",
                "messenger/LocationController", "messenger/NotificationsController",
                "messenger/AutoDeleteMediaTask", "tgnet/ConnectionsManager")))
        cls.route = added_source(prefix + "tgnet/AccountRoute.java")

    def probe(self, name, body):
        with tempfile.TemporaryDirectory() as tmp:
            java = Path(tmp, name + ".java")
            java.write_text(body, encoding="utf-8")
            jdk = jdk_bin()
            subprocess.run([jdk / "javac", "-proc:none", "--release", "17", "-d", tmp, java],
                           check=True, timeout=25)
            subprocess.run([jdk / "java", "-ea", "-cp", tmp, "org.telegram.messenger." + name],
                           check=True, timeout=12)

    def start_probe(self):
        actions, scheduler = startup_parts(self.app)
        probe = (Path(__file__).with_name("scale_startup") / "StartProbe.java.txt").read_text()
        # 模拟后台恢复配置时主线程立即调用会员回调，任何一号都不应提前执行。
        load = """whenAccountStarted(id, () -> {
            assert onUi && started.contains(id) && resumed.add(id);
        });""" if scheduler else "resumed.add(id);"
        guard = (Path(__file__).with_name("scale_startup") / "RouteProbe.java.txt").read_text()
        rules = [method(self.route, sig) for sig in (
            "private static boolean active(", "private static boolean restore(", "private static boolean wrongEntry(",
            "private static boolean waitForChoice(", "public static synchronized void initialize(",
            "public static synchronized boolean isAddingLogin(", "private static boolean orphanedAddition(",
            "private static boolean paired(", "private static boolean restoreActive(",
            "static synchronized void profileUnavailable(", "public static boolean activationPending(")]
        if "boolean loginRouteExpired(" in self.route:
            rules.append('private static final String RESELECT = "reselect.", IDLE = "reselect-idle.";')
            self.assertIn(rules[-1], self.route)
            rules += [method(self.route, sig) for sig in ("private static boolean reselect(", "public static boolean loginRouteExpired(")]
        if "boolean canAutoStart(" in self.route:
            rules.append(method(self.route, "public static synchronized boolean canAutoStart("))
        if "boolean prepareAutoStart(" in self.route:
            rules.append(method(self.route, "public static synchronized boolean prepareAutoStart("))
        init = method(self.net, "private void init(int version, int layer, int apiId, String appVersion,")
        retry = method(self.net, "private void startNetwork(") if "private void startNetwork(" in self.net else ""
        storage = self.net[self.net.index("private static final class StorageRetry"):
                           self.net.index("// 兼容旧调用", self.net.index("private static final class StorageRetry"))]
        storage = storage.replace("android.os.", "").replace("org.telegram.ui.", "")
        guard = guard.replace("@STORAGE@", storage)
        guard = guard.replace("@RULES@", "\n".join(rules)).replace("@INIT@", init).replace("@RETRY@", retry)
        return (probe.replace("@START@", actions).replace("@SCHEDULER@", scheduler).replace("@LOAD@", load)
                .replace("@ROUTE@", guard)
                .replace("@IN_USE@", method(self.config, "public static boolean isAccountSlotInUse(")))

    def test_selected_first_then_complete_and_priority(self):
        self.probe("StartProbe", self.start_probe())

    def test_mixed_200_blocked_slots_stay_offline(self):
        source = self.push_probe().split("    public static void main(")[0]
        mixed = (Path(__file__).with_name("scale_startup") / "MixedProbe.java.txt").read_text()
        self.probe("StartProbe", source + mixed)

    def test_active_storage_backoff_isolates_stagger_push_and_native_retry(self):
        source = self.push_probe().split("    public static void main(")[0]
        storage = (Path(__file__).with_name("scale_startup") / "StorageProbe.java.txt").read_text()
        self.probe("StartProbe", source + storage)

    def test_storage_retry_preserves_pending_and_worker(self):
        probe = (Path(__file__).with_name("scale_startup") / "QueueProbe.java.txt").read_text()
        queue = self.queue[self.queue.index("public class DispatchQueue2"):].replace(
            "public class DispatchQueue2", "class DispatchQueue2")
        creation = re.search(r"storageQueue = (.*);", self.storage).group(1)
        if "final Runnable prewarm =" in self.storage:
            begin = self.storage.index("        try {", self.storage.index("        };", self.storage.index(
                "final Runnable prewarm =")))
            start = self.storage[begin:self.storage.index("        return true;", begin)]
        else:
            begin = self.storage.index('}, "deferredIndexPrewarm_" + currentAccount);')
            start = "Thread thread = new Thread();" + self.storage[
                self.storage.index("\n", begin):self.storage.index("        return true;", begin)]
        self.probe("QueueProbe", probe.replace("@CREATE@", creation).replace("@PREWARM@", start) + queue)
        self.assertIn("!storageQueue.isCurrentThread()", self.storage)
        self.assertIn("dispatchQueue.isCurrentThread()", self.paths)

    def push_probe(self):
        simple, = patched_sources("TMessagesProj/src/main/java/it/belloworld/mercurygram/"
                                  "push/UnifiedPushListenerServiceProvider.java")
        dispatch = self.push[self.push.index("long accountUserId;"):self.push.index("switch (loc_key)")]
        reg = self.push[self.push.index("final int currentAccount = a;"):self.push.index(
            "public static void processRemoteMessage(")]
        # 跳过独立统计请求，仅运行账号识别、注册和唤醒分支。
        reg = reg[:reg.index("if (sendStat")] + reg[reg.index("AndroidUtilities.runOnUIThread("):]
        reg = reg[:reg.index("\n                }")]
        simple = simple[simple.index("final int currentAccount = a;", simple.index(
            "public static void sendSimplePushRegistration(")):]
        simple = simple[:simple.index("\n                }")]
        root = Path(__file__).with_name("scale_startup")
        probe = self.start_probe().split("    public static void main(")[0]
        probe += (root / "PushProbe.java.txt").read_text()
        probe = probe.replace("@DISPATCH@", dispatch).replace("@REGISTER@", reg).replace("@SIMPLE@", simple)
        return local_names(probe)

    def test_push_target_and_stale_registration(self):
        self.probe("StartProbe", self.push_probe())

    def test_switch_push_and_background_entry_points(self):
        for body, token in (
            (self.launch, "ApplicationLoader.startAccountNow("),
            (self.push, "ApplicationLoader.startAccountNow(accountFinal)"),
            (self.push, "ApplicationLoader.whenAccountStarted("),
            (self.config, "ApplicationLoader.whenAccountStarted("),
            (self.location, "ApplicationLoader.isAccountPending("),
            (self.notices, "ApplicationLoader.isAccountPending("),
            (self.cleanup, "ApplicationLoader.hasPendingAccounts()"),
            (self.app, "if (isAccountPending(a)) continue;"),
        ):
            self.assertTrue(token in body, token)
        self.assertNotIn("MgFolderSync.startAll()", self.app)
        self.assertNotIn("return getInstance(0).mainPreferences;", self.msg)
