# SPDX-License-Identifier: GPL-2.0-or-later
"""编译正式补丁后的浏览器分流和两个 WebView 回调，离线观察实际调用顺序。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def section(source, start, end):
    left = source.index(start)
    return source[left:source.index(end, left)]


def probe_source(browser, web, utilities):
    template = Path(__file__).with_name("HttpExternalProbe.java.txt").read_text(encoding="utf-8")
    client = section(web, "setWebViewClient(new WebViewClient()", "private final Runnable resetErrorRunnable")
    parts = {
        "HOST": section(utilities, "private static Pattern uriParse;", "public static String getHostAuthority(Uri"),
        "NORMALIZE": section(browser, "String scheme = uri.getScheme() != null",
                             "String host = AndroidUtilities.getHostAuthority(uri.toString().toLowerCase()"),
        "ROUTE": section(browser, "final boolean inappBrowser =", "public static boolean openAsInternalIntent("),
        "EXTERNAL": section(browser, "public static boolean openInExternalBrowser(", "private static Pattern domainPattern"),
        "CALLBACKS": client[client.index("public boolean shouldOverrideUrlLoading("):],
    }
    for key, code in parts.items():
        template = template.replace("@" + key + "@", code)
    return template


class HttpExternalTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        sources = patched_sources(prefix + "messenger/browser/Browser.java",
                                  prefix + "ui/web/BotWebViewContainer.java",
                                  prefix + "messenger/AndroidUtilities.java")
        tmp = tempfile.TemporaryDirectory(prefix="http-route-")
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name)
        source = cls.root / "HttpExternalProbe.java"
        source.write_text(probe_source(*sources), encoding="utf-8")
        jdk = jdk_bin()
        subprocess.run([jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", tmp.name, source], cwd=tmp.name, timeout=30, check=True)
        cls.command = [jdk / "java", "-cp", tmp.name, "HttpExternalProbe"]

    def check_route(self, url, mode, *events):
        result = subprocess.run([*self.command, url, *mode.split()], cwd=self.root, timeout=5,
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.splitlines(), list(events), (url, mode))

    def test_open_http(self):
        for scheme in ("http", "HTTP"):
            with self.subTest(scheme=scheme):
                self.check_route(scheme + "://example.invalid/Ab?q=X#Y", "direct",
                                 "external http://example.invalid/Ab?q=X#Y")

    def test_https_and_ton(self):
        for url in ("https://example.invalid", "http://demo.ton/a", "http://demo.adnl/b",
                    "tonsite://example.invalid/c"):
            with self.subTest(url=url):
                self.check_route(url, "direct", "internal " + url)
                self.check_route(url, "web", "page " + url, "handled false")

    def test_main_frame(self):
        self.check_route("http://example.invalid", "web", "external http://example.invalid", "handled true")
        self.check_route("HTTP://example.invalid/A", "web empty",
                         "external http://example.invalid/A", "close", "handled true")
        self.check_route("http://example.invalid", "web empty back",
                         "external http://example.invalid", "handled true")

    def test_frame_and_bot(self):
        for url in ("http://example.invalid", "HTTP://example.invalid"):
            with self.subTest(mode="frame", url=url):
                self.check_route(url, "web frame app", "handled false")
            for mode in ("web bot", "web bot frame"):
                with self.subTest(mode=mode, url=url):
                    self.check_route(url, mode, "page " + url, "handled false")

    def test_unavailable_browser(self):
        for url in ("http://example.invalid", "HTTP://example.invalid"):
            with self.subTest(url=url, entry="direct"):
                self.check_route(url, "direct unavailable", "external http://example.invalid",
                                 "internal http://example.invalid")
            with self.subTest(url=url, entry="web"):
                self.check_route(url, "web empty unavailable", "external http://example.invalid",
                                 "page " + url, "handled false")

    def test_external_only_does_not_force_in_app_fallback(self):
        self.check_route("http://example.invalid", "direct outside unavailable",
                         "external http://example.invalid")

    def test_original_app_handler_still_runs_on_failure(self):
        url = "http://example.invalid"
        self.check_route(url, "direct unavailable app", "external " + url, "app " + url)
        self.check_route(url, "web unavailable app", "external " + url, "app " + url, "handled true")
