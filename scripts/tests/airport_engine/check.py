# SPDX-License-Identifier: GPL-2.0-or-later
"""离线验证。Java 由调用者指定独立目录，默认直接从补丁取新增文件。"""
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
import tempfile
import unittest

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
TOOLS = ROOT / "tools/airport-engine"
sys.path.insert(0, str(HERE.parent))
from mercury_sources import jdk_bin


def source(name):
    if os.getenv("AIRPORT_JAVA"):
        path = Path(os.environ["AIRPORT_JAVA"]) / "org/telegram/tgnet" / (name + ".java")
        return path.read_text() if path.exists() else ""
    patch = ROOT / "hosts/mercurygram/airport-pool.patch"
    if not patch.exists():
        return ""
    match = re.search(r"^\+\+\+ [^\n]*/tgnet/" + name + r"\.java\n(.*?)(?=^diff --git |\Z)",
                      patch.read_text(), re.M | re.S)
    if not match:
        return ""
    data = "".join(s[1:] + "\n" for s in match[1].splitlines() if s.startswith("+"))
    # 新增类的初始层不含后续修改，按正式登记顺序重放同一文件。
    import runpy
    layers = runpy.run_path(str(ROOT / "scripts/mg_layers.py"))
    stack = layers["CORE"]
    relative = "TMessagesProj/src/main/java/org/telegram/tgnet/" + name + ".java"
    with tempfile.TemporaryDirectory(prefix="airport-source-") as folder:
        dest = Path(folder) / relative
        dest.parent.mkdir(parents=True)
        dest.write_text(data, encoding="utf-8")
        for layer in stack[stack.index("airport-pool") + 1:]:
            update = layers["LAYERS"] / (layer + ".patch")
            if relative.encode() in update.read_bytes():
                subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all",
                                "--include=" + relative, update], cwd=folder, check=True,
                               env=dict(os.environ, GIT_CEILING_DIRECTORIES=str(Path(folder).resolve().parent)))
        return dest.read_text(encoding="utf-8")


def script(name):
    return (TOOLS / name).read_text() if (TOOLS / name).exists() else ""


class Rules(unittest.TestCase):
    def test_node_resolution(self):
        s = source("AirportEngine")
        self.assertIn("InetAddress.getAllByName(node.host)", s)
        self.assertNotIn("getAllByName(TARGET)", s)
        self.assertIn("AirportSubscription.allowed(", s)
        self.assertIn("resolvedConfig(", s)
        self.assertIn("!HttpsURLConnection.getDefaultHostnameVerifier().verify(", source("AirportSubscription"))

    def test_closure(self):
        rows = script("modules.tsv").splitlines()
        self.assertEqual(len(rows), 43)
        for row in rows:
            self.assertNotRegex(row.lower(), "juju|gpl")
            self.assertRegex(row, r"\th1:[A-Za-z0-9+/]{43}=\t")
        self.assertIn("MIT+BSD-3-Clause", next(r for r in rows if r.startswith("github.com/ghodss/yaml")))

    def test_source_lock(self):
        for part in ("c6c373d92051568858de78c78982f272e08d86ca8c6cffdeadaf6dc50e4e7e28",
                     "3430f4d39e2419dc94a383903f243762f0afda533517a6d308438c7fe00b96bd",
                     "go1.27.5", "27.2.12479018", "-trimpath", "-buildvcs=false",
                     "-mod=readonly", "GOPROXY", "go.sum", "license", "arm64-v8a"):
            self.assertIn(part, script("build.py"))

    def test_lifecycle_and_pruning(self):
        for part in ("juju/ratelimit", "LimitFallbackUpload", "LimitFallbackDownload",
                     "RatelimitedConn", "uConn.Verified", "os.Getppid", "firstbyte[0] != 5"):
            self.assertIn(part, script("build.py"))

    def test_integration(self):
        for part in ("illAirportDir", "jniLibs", "assets", "libillairport.so"):
            self.assertIn(part, script("attach.gradle"))

    def test_candidate(self):
        s = (ROOT / "scripts/build-candidate.sh").read_text().split("./gradlew", 1)[0]
        for part in ("tools/airport-engine/build.py", "tools/airport-engine/attach.gradle",
                     "--output", "-PillAirportDir=", "$output/airport-engine"):
            self.assertIn(part, s)

    def test_authenticated_only(self):
        s = source("AirportEngine")
        for part in ("SecureRandom", "127.0.0.1", "ServerSocket", "nativeLibraryDir",
                     "stdin:", "environment().clear()", "onExit(", "destroy()", "isAlive("):
            self.assertIn(part, s)
        self.assertNotRegex(s, "Runtime.getRuntime|FileLog|Log\\.|printStackTrace|System.out")

    def test_telegram(self):
        s = source("AirportEngine")
        for part in ("api.telegram.org", "443", "startHandshake", "setEndpointIdentificationAlgorithm"):
            self.assertIn(part, s + source("AirportSubscription"))
        self.assertIn("probe(", s)

    def test_sealed_storage(self):
        s = source("AirportVault")
        for part in ("AndroidKeyStore", "AES/GCM/NoPadding", "getNoBackupFilesDir", "AtomicFile",
                     "failWrite", "finishWrite", "GCMParameterSpec", "updateAAD"):
            self.assertIn(part, s)
        self.assertNotRegex(s, "SharedPreferences|FileLog|Log\\.|printStackTrace|System.out")

    def test_download(self):
        s = source("AirportSubscription")
        for part in ("https", "getRawUserInfo", "getRawFragment", "getAllByName", "isLoopbackAddress",
                     "setSoTimeout", "subscription-userinfo", "setEndpointIdentificationAlgorithm"):
            self.assertIn(part, s)
        self.assertNotRegex(s, "User-Agent|Build\\.|CookieHandler|FileLog|Log\\.|printStackTrace|System.out")

    def test_deadlines(self):
        engine = source("AirportEngine")
        self.assertIn("new SynchronousQueue<", engine)
        self.assertIn("bounded(OPEN_MS,", engine)
        self.assertIn("bounded(PROBE_MS,", engine)
        self.assertIn("AirportEngine.bounded(FETCH_MS,", source("AirportSubscription"))
        jar = Path(os.environ["ANDROID_HOME"]) / "platforms/android-36/android.jar"
        jdk = jdk_bin()
        with tempfile.TemporaryDirectory(prefix="pool-budget-") as tmp:
            work = Path(tmp)
            for name in ("AirportEngine", "AirportSubscription"):
                (work / (name + ".java")).write_text(source(name))
            for name in ("AirportPool.java.txt", "TimeoutProbe.txt"):
                (work / (name.split(".")[0] + ".java")).write_text((HERE / name).read_text())
            subprocess.run([jdk/"javac", "-proc:none", "--release", "8", "-encoding", "UTF-8", "-cp", jar,
                            "-d", work, *work.glob("*.java")], check=True, timeout=15)
            subprocess.run([jdk/"java", "-ea", "-cp", os.pathsep.join((tmp, str(jar))),
                            "org.telegram.tgnet.TimeoutProbe"], check=True, timeout=10)

    def test_runtime(self):
        jdk = jdk_bin()
        jar = Path(os.environ["ANDROID_HOME"]) / "platforms/android-36/android.jar"
        with tempfile.TemporaryDirectory(prefix="ill-engine-") as tmp:
            root = Path(tmp)
            for name in ("AirportEngine", "AirportSubscription", "AirportVault"):
                text = source(name)
                self.assertTrue(text, name)
                (root / (name + ".java")).write_text(text)
            for fixture in HERE.glob("*.java.txt"):
                (root / fixture.stem).write_text(fixture.read_text())
            subprocess.run([jdk/"javac", "-proc:none", "--release", "8", "-encoding", "UTF-8", "-cp", jar,
                            "-d", root, *root.glob("*.java")], check=True, timeout=45)
            env = dict(os.environ, FAKE_PASS=secrets.token_urlsafe(24))
            subprocess.run([jdk/"keytool", "-genkeypair", "-keyalg", "EC", "-groupname", "secp256r1",
                            "-dname", "CN=wrong.invalid", "-ext", "SAN=dns:wrong.invalid",
                            "-validity", "1", "-storetype", "PKCS12", "-keystore", "fake.p12",
                            "-storepass:env", "FAKE_PASS", "-noprompt"], check=True, capture_output=True,
                           cwd=tmp, env=env, timeout=15)
            run = subprocess.run([jdk/"java", "-ea", "-cp", os.pathsep.join((tmp, str(jar))),
                                  "org.telegram.tgnet.Check"], cwd=tmp, env=env, capture_output=True,
                                 text=True, timeout=25)
            self.assertEqual(run.returncode, 0, run.stderr[:500])
            configs = [json.loads(row) for row in run.stdout.splitlines()]
            self.assertEqual([c["outbounds"][0]["protocol"] for c in configs],
                             ["shadowsocks", "vmess", "vless", "trojan", "hysteria"])
            for c in configs:
                self.assertEqual(set(c), {"inbounds", "outbounds", "log"})
                self.assertEqual(c["log"]["loglevel"], "none")
                self.assertEqual(len(c["outbounds"]), 1)
                self.assertEqual(len(c["inbounds"]), 1)
                inbound, outbound = c["inbounds"][0], c["outbounds"][0]
                self.assertEqual((inbound["listen"], inbound["port"], inbound["protocol"]),
                                 ("127.0.0.1", 35555, "socks"))
                self.assertEqual(inbound["settings"]["auth"], "password")
                self.assertFalse(inbound["settings"]["udp"])
                self.assertEqual(inbound["settings"]["accounts"], [{"user": "test", "pass": "mock"}])
                self.assertEqual(outbound["settings"]["address"], "node.example")
                self.assertNotIn("servers", outbound["settings"])
                self.assertNotIn("vnext", outbound["settings"])
                self.assertNotIn("allowInsecure", json.dumps(c))
            self.assertEqual(configs[2]["outbounds"][0]["streamSettings"]["security"], "reality")
            self.assertEqual(configs[4]["outbounds"][0]["streamSettings"]["hysteriaSettings"]["version"], 2)


if __name__ == "__main__":
    unittest.main()
