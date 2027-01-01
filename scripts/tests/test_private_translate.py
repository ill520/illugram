# SPDX-License-Identifier: GPL-2.0-or-later
"""运行真实的第三方翻译发送类。对端是本机假翻译站，只统计收到几次合成原文。"""
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
import subprocess
import tempfile
import threading
import unittest

from mercury_sources import jdk_bin, patched_sources

ROOT = "TMessagesProj/src/main/java/it/belloworld/mercurygram/"
STUBS = {
    "android/net/Uri": "public class Uri{public static String encode(String s){return java.net.URLEncoder.encode(s,java.nio.charset.StandardCharsets.UTF_8);}}",
    "android/util/Log": "public class Log{public static int e(String a,String b){return 0;}}",
    "com/google/common/base/Charsets": "public class Charsets{public static final java.nio.charset.Charset UTF_8=java.nio.charset.StandardCharsets.UTF_8;}",
    "org/json/JSONObject": "public class JSONObject{String v;JSONObject(String s){v=s;}public String optString(String k,String d){return k.equals(\"translated-text\")?v:d;}}",
    "org/json/JSONTokener": "public class JSONTokener{String s;public JSONTokener(String v){s=v;}public Object nextValue(){return new JSONObject(s);}}",
    "org/telegram/messenger/AndroidUtilities": "public class AndroidUtilities{public static void runOnUIThread(Runnable r){r.run();}}",
    "org/telegram/messenger/LocaleController": "public class LocaleController{public static String getString(int id){return \"\";}}",
    "org/telegram/messenger/R": "public class R{public static class string{public static final int MercurygramTranslationAlternativeEngineGoogle=1,MercurygramTranslationAlternativeEngineYandex=2,MercurygramTranslationAlternativeEngineDuckDuckGo=3;}}",
    "org/telegram/messenger/TranslateController": "public class TranslateController{public static final String UNKNOWN_LANGUAGE=\"und\";}",
    "org/telegram/messenger/Utilities": "public class Utilities{public interface Callback2<A,B>{void run(A a,B b);}}",
    "org/telegram/ui/Components/TranslateAlert2": "public class TranslateAlert2{public static final String[] userAgents={\"test\"};}",
    "org/telegram/messenger/SharedConfig": """public class SharedConfig{
        public static final String MG_TRANSLATE_ALT_ENGINE_DUCKDUCKGO="duckduckgo",MG_TRANSLATE_ALT_ENGINE_GOOGLE="google",MG_TRANSLATE_ALT_ENGINE_YANDEX="yandex",
            MG_TRANSLATE_MODE_DEFAULT="default",MG_TRANSLATE_MODE_CLOUD="cloud",MG_TRANSLATE_MODE_ALTERNATIVE="alternative",MG_TRANSLATE_MODE_OFFLINE="offline";
        public static volatile String mg_translateMode=MG_TRANSLATE_MODE_DEFAULT,mg_translateAltEngine="duckduckgo";
        public static java.util.List<String> sites;
        public static java.util.List<String> getMgTranslateAltActiveInstances(){return sites;}}""",
    "Probe": """import it.belloworld.mercurygram.translate.MgMozhiClient;import org.telegram.messenger.SharedConfig;
        public class Probe{public static void main(String[] a)throws Exception{
            SharedConfig.sites=java.util.List.of(a[1]+"/one",a[1]+"/two");SharedConfig.mg_translateMode=a[0];
            var done=new java.util.concurrent.CountDownLatch(1);String[] out={"none"};
            String text=a[2].equals("long")?"测试原文。".repeat(600):"测试原文";
            if(a[2].equals("long"))new Thread(()->{try{new java.net.URI(a[1]+"/wait").toURL().openStream().readAllBytes();}catch(Exception e){}SharedConfig.mg_translateMode="offline";
                try{new java.net.URI(a[1]+"/go").toURL().openStream().readAllBytes();}catch(Exception e){}}).start();
            MgMozhiClient.translate(text,null,"en",(r,limited)->{out[0]=r==null?"failed":"ok";done.countDown();});
            if(!done.await(12,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("没有回调");
            System.out.print(out[0]);}}""",
}


class Site(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, body=b"translated", code=200):
        self.send_response(code)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path == "/wait":
            self.server.first.wait(8)
        else:
            self.server.changed.set()
        self.reply()

    def do_POST(self):
        self.rfile.read(int(self.headers["Content-Length"]))
        self.server.received += 1
        self.server.first.set()
        if self.server.hold:
            self.server.changed.wait(8)
        self.reply(code=self.server.code)


class Server(HTTPServer):
    def process_request(self, request, address):
        threading.Thread(target=self.handle_one, args=(request, address), daemon=True).start()

    def handle_one(self, request, address):
        try:
            self.finish_request(request, address)
        finally:
            self.shutdown_request(request)


class PrivateTranslateTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        source, cls.settings = patched_sources(ROOT + "translate/MgMozhiClient.java",
                                               ROOT + "ui/MercurygramTranslationSettingsActivity.java")
        temp = tempfile.TemporaryDirectory(prefix="private-translate-")
        cls.addClassCleanup(temp.cleanup)
        cls.base = Path(temp.name)
        files = []
        for name, code in {**STUBS, "it/belloworld/mercurygram/translate/MgMozhiClient": source}.items():
            path = cls.base / (name + ".java")
            path.parent.mkdir(parents=True, exist_ok=True)
            package = "" if "/" not in name or code is source else "package " + name.rsplit("/", 1)[0].replace("/", ".") + ";\n"
            path.write_text(package + code, encoding="utf-8")
            files.append(str(path))
        subprocess.run([jdk_bin() / "javac", "--release", "17", "-encoding", "UTF-8", *files], check=True, timeout=40)

    def send(self, mode, kind="short", code=200):
        server = Server(("127.0.0.1", 0), Site)
        server.received, server.code, server.hold = 0, code, kind == "long"
        server.first, server.changed = threading.Event(), threading.Event()
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            run = subprocess.run([jdk_bin() / "java", "-cp", self.base, "Probe", mode,
                                  "http://127.0.0.1:%d" % server.server_port, kind],
                                 capture_output=True, text=True, timeout=25)
            self.assertEqual(run.returncode, 0, run.stderr)
            return run.stdout, server.received
        finally:
            server.shutdown()
            server.server_close()

    def test_text_never_leaves_without_explicit_choice(self):
        """默认、Telegram 云端和离线模式下，任何调用方都不能把原文交给第三方。"""
        for mode in ("default", "cloud", "offline"):
            with self.subTest(mode=mode):
                self.assertEqual(self.send(mode), ("failed", 0))

    def test_chosen_service_still_works(self):
        self.assertEqual(self.send("alternative"), ("ok", 1))

    def test_switching_away_stops_remaining_text(self):
        """长文分段发送时切走，剩余段落不再发送。"""
        result, received = self.send("alternative", "long")
        self.assertEqual((result, received), ("failed", 1))

    def test_switching_away_stops_next_site(self):
        """一个站点失败后切走，不再换下一个站点。"""
        result, received = self.send("alternative", "long", 500)
        self.assertEqual((result, received), ("failed", 1))

    def test_choice_needs_confirmation(self):
        """先说明原文和网络地址会给谁，确认后才切换。"""
        source = self.settings
        ask = source[source.index("private void confirmAlternative("):]
        ask = ask[:ask.index("\n    }")]
        self.assertLess(ask.index("setMessage("), ask.index("setMgTranslateMode("))
        self.assertIn("网络地址", ask)
        self.assertEqual(source.count("SharedConfig.setMgTranslateMode("), 2)
        pick = source[source.index("private void showModePicker()"):source.index("private void showEnginePicker()")]
        self.assertIn("MG_TRANSLATE_MODE_ALTERNATIVE.equals(v)", pick)


if __name__ == "__main__":
    unittest.main()
