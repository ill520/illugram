# SPDX-License-Identifier: GPL-2.0-or-later
"""26g 首装分流。保留实际文件操作，只替换系统包信息、私有目录和版本。"""
from pathlib import Path
import tempfile
import unittest

from b8_sources import compile_run
from mercury_sources import SCRIPTS, patched_sources


class RecallDefaultsTest(unittest.TestCase):
    def test_startup_and_registration_hooks(self):
        base = "TMessagesProj/src/main/java/org/telegram/"
        app, login, launch = patched_sources(*(base + name + ".java" for name in
            ("messenger/ApplicationLoader", "ui/LoginActivity", "ui/LaunchActivity")))
        self.assertIn("if (isApprovalMainProcess(base)) {\n"
                      "            org.telegram.ui.RecallInstall.initialize(base);", app)
        self.assertLess(app.index("RecallInstall.initialize(base);"), app.index("public void onCreate()"))
        self.assertEqual(login.count("RecallSettings.newLogin("), 1)
        self.assertRegex(login, r"if \(afterSignup\) \{[^{}]+RecallSettings.newLogin\(currentAccount\);\s*\}")
        self.assertIn("RecallSettings.foreground(currentAccount);", login)
        self.assertIn("RecallSettings.foreground(account);", launch)
        self.assertIn("NotificationCenter.passcodeDismissed", launch)
        self.assertGreaterEqual(launch.count("RecallSettings.foreground(UserConfig.selectedAccount);"), 2)

    def test_first_install_requires_empty_storage_and_known_install_time(self):
        product = SCRIPTS.parent / "hosts/mercurygram/src/org/telegram/ui/RecallInstall.java"
        with tempfile.TemporaryDirectory() as root:
            compile_run(root, {
                "RecallInstall.java": product.read_text(encoding="utf-8"),
                "Build.java": "package android.os; public class Build { public static class VERSION { public static int SDK_INT=34; } }",
                "ApplicationInfo.java": "package android.content.pm; public class ApplicationInfo { public String dataDir; }",
                "PackageInfo.java": "package android.content.pm; public class PackageInfo { public long firstInstallTime,lastUpdateTime; }",
                "PackageManager.java": """package android.content.pm;
public class PackageManager {
    public static class NameNotFoundException extends Exception {}
    public PackageInfo info = new PackageInfo();
    public int calls;
    public PackageInfo getPackageInfo(String name, int flags) throws NameNotFoundException {
        calls++;
        if (info == null) throw new NameNotFoundException();
        return info;
    }
}""",
                "Context.java": """package android.content;
import android.content.pm.*;
import java.io.File;
public class Context {
    public final ApplicationInfo app = new ApplicationInfo();
    public final PackageManager pm = new PackageManager();
    public String getPackageName() { return "test"; }
    public PackageManager getPackageManager() { return pm; }
    public ApplicationInfo getApplicationInfo() { return app; }
    public File getNoBackupFilesDir() { return new File(app.dataDir,"no_backup"); }
}""",
                "InstallTest.java": INSTALL,
            }, "org.telegram.ui.InstallTest", root)


INSTALL = """
package org.telegram.ui;
import android.content.Context;
import java.nio.file.*;

class InstallTest {
    static void restart(Context context) throws Exception {
        for (String field : new String[]{"fresh", "checked"}) {
            var flag = RecallInstall.class.getDeclaredField(field);
            flag.setAccessible(true);
            flag.setBoolean(null, false);
        }
        RecallInstall.initialize(context);
    }

    public static void main(String[] args) throws Exception {
        for (String test : new String[]{"new", "upgrade", "unknown", "error", "restored", "database", "files", "previous"}) {
            Context context = new Context();
            Path root = Files.createDirectory(Path.of(args[0], test));
            context.app.dataDir = root.toString();
            Files.createDirectory(root.resolve("no_backup"));
            Files.createDirectory(root.resolve("cache"));
            var info = context.pm.info;
            info.firstInstallTime = info.lastUpdateTime = 42;
            switch (test) {
                case "upgrade" -> info.lastUpdateTime++;
                case "unknown" -> info.firstInstallTime = info.lastUpdateTime = 0;
                case "error" -> context.pm.info = null;
                case "restored" -> Files.createFile(Files.createDirectory(root.resolve("shared_prefs")).resolve("old.xml"));
                case "database" -> Files.createFile(Files.createDirectory(root.resolve("databases")).resolve("test.db"));
                case "files" -> Files.createDirectory(Files.createDirectory(root.resolve("files")).resolve("old"));
                case "previous" -> Files.createFile(root.resolve("no_backup/old"));
            }
            restart(context);
            boolean fresh = test.equals("new");
            assert RecallInstall.fresh() == fresh : test;
            context.pm.info = info;
            info.firstInstallTime = 42;
            info.lastUpdateTime = fresh ? 46 : 42;
            restart(context);
            assert RecallInstall.fresh() == fresh && context.pm.calls == 1 : "不得重新判定 " + test;
        }
    }
}
"""
