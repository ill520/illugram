# SPDX-License-Identifier: GPL-2.0-or-later
"""只编译 web-route 新增的自有类，不加载安卓宿主或真实代理池。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin


HERE = Path(__file__).resolve().parent
PATCH = HERE.parents[1] / "hosts/mercurygram/web-route.patch"
TARGET = "TMessagesProj/src/main/java/org/telegram/tgnet/WebRoute.java"


def web_route():
    """逐行取新增文件，拒绝缺失行或修改既有文件的补丁。"""
    block = PATCH.read_text(encoding="utf-8").split("--- /dev/null\n+++ b/" + TARGET + "\n", 1)[1]
    lines = block.split("\ndiff --git ", 1)[0].splitlines()
    if lines[0] != f"@@ -0,0 +1,{len(lines) - 1} @@" or any(not row.startswith("+") for row in lines[1:]):
        raise AssertionError("请核实正式补丁中的 WebRoute 新文件")
    return "".join(row[1:] + "\n" for row in lines[1:])


class WebRouteTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory(prefix="web-route-")
        cls.addClassCleanup(tmp.cleanup)
        cls.out = Path(tmp.name)
        sources = {"WebRoute.java": web_route(), **STUBS}
        for path in (HERE / "web_route").glob("*.java.txt"):
            sources[path.stem] = path.read_text(encoding="utf-8")
        for name, text in sources.items():
            (cls.out / name).write_text(text, encoding="utf-8")
        jdk = jdk_bin()
        subprocess.run([jdk / "javac", "--release", "8", "-proc:none", "-encoding", "UTF-8",
                        "-cp", ".", "-d", ".", *sources], cwd=cls.out, check=True, timeout=20)
        # 合成解析器记录调用，JDK 自身也只可查空表。HTTP(S) 只经替身或回环监听。
        (cls.out / "empty.hosts").touch()
        cls.command = [jdk / "java", "-ea", "-Djdk.net.hosts.file=empty.hosts",
                       "-cp", ".", "org.telegram.tgnet.Probe"]

    def check(self, scenario):
        subprocess.run([*self.command, scenario], cwd=self.out, check=True, timeout=6)

    def test_unavailable_before_dns(self):
        self.check("blocked")

    def test_expired_login_before_dns(self):
        self.check("login")

    def test_direct_and_global(self):
        self.check("routes")

    def test_redirects_and_limits(self):
        self.check("redirects")

    def test_final_status(self):
        self.check("status")

    def test_switch_between_steps(self):
        self.check("switch")

    def test_invalidation_and_retry(self):
        self.check("retry")

    def test_invalidation_during_read(self):
        self.check("reader")

    def test_loopback_slow_stream(self):
        self.check("slow")

    def test_loopback_socks(self):
        self.check("socks")


STUBS = {
    "SharedConfig.java": """
package org.telegram.messenger;
public final class SharedConfig { public static boolean mg_useTor; }
""",
    "ApplicationLoader.java": """
package org.telegram.messenger;
public final class ApplicationLoader {
    public static final ApplicationLoader applicationContext = new ApplicationLoader();
    public Object getSharedPreferences(String name, int mode) { return this; }
}
""",
    "MgTorClient.java": """
package it.belloworld.mercurygram.tor;
public final class MgTorClient {
    public static int ready;
    public static int readyCallPort() { return ready; }
}
""",
    "ProxySettings.java": """
package org.telegram.utils.proxy;
public final class ProxySettings {
    public enum Type { SOCKS5, MTPROTO, WEB }
    public static ProxySettings global = new ProxySettings();
    public static ProxySettings fromSharedPreferences(Object prefs) { return global; }
    public Type type = Type.SOCKS5;
    public String host = "127.0.0.1";
    public int port = 1080;
    public boolean valid = true, auth;
    public boolean isValid() { return valid; }
    public Type getType() { return type; }
    public String getAddress() { return host; }
    public int getPort() { return port; }
    public String getUser() { return auth ? "synthetic" : ""; }
    public String getPassword() { return ""; }
}
""",
}
