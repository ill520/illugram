# SPDX-License-Identifier: GPL-2.0-or-later
"""真实 core 三类和补丁中的 Java 桥。只解析假订阅及固定地址，禁止连接网络。"""
import base64
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

from check import ROOT, jdk_bin, source

PROBE = r"""
package org.telegram.tgnet;
import java.io.*;
import java.net.InetAddress;
import org.fluxgram.core.AirportPool;

public final class PoolIntegration {
    public static void main(String[] args) throws Exception {
        String sub = new BufferedReader(new InputStreamReader(System.in, "US-ASCII")).readLine();
        AirportPool.ImportResult pool = AirportPool.parse(sub);
        if (pool.nodes.size() != 5 || !pool.rejected.isEmpty()) throw new AssertionError("入池数量");
        InetAddress ip = InetAddress.getByAddress(new byte[]{(byte)203,0,113,7});
        int port = 42100;
        for (AirportPool.Node node : pool.nodes) {
            System.out.println(AirportEngine.resolvedConfig(node,port++,"fake","sample",new InetAddress[]{ip}));
        }
    }
}
"""


def encode(s):
    return base64.b64encode(s.encode()).decode()


class RealPoolBridge(unittest.TestCase):
    def test_subscription_to_configs(self):
        uuid = "11111111-2222-4333-8444-555555555555"
        public = "A" * 43
        vmess = dict(v="2", id=uuid, add="demo.invalid", port=443, aid="0", net="ws",
                     tls="tls", host="stream.invalid", path="/demo")
        subscription = encode("\n".join([
            "ss://2022-blake3-aes-256-gcm:" + public + "@demo.invalid:443#HK-1",
            "vmess://" + encode(json.dumps(vmess)),
            f"vless://{uuid}@demo.invalid:443?security=reality&pbk={public}&sid=0011"
            "&sni=site.invalid&flow=xtls-rprx-vision",
            "trojan://fake%22%7D@demo.invalid:443?type=grpc&serviceName=link&authority=rpc.invalid",
            "hy2://test@demo.invalid:443?sni=hy.invalid",
        ]))
        sdk = Path(os.environ["ANDROID_HOME"]) / "platforms/android-36/android.jar"
        jdk = jdk_bin()
        src = ROOT / "core/src/org/fluxgram/core"
        core = [src / (name + ".java") for name in ("AirportConfig", "AirportParser", "AirportPool")]
        with tempfile.TemporaryDirectory(prefix="pool-integration-") as tmp:
            tree = Path(tmp)
            for name in ("AirportEngine", "AirportSubscription", "AirportVault"):
                body = source(name)
                self.assertTrue(body, "缺少宿主桥 " + name)
                (tree / (name + ".java")).write_text(body)
            (tree / "PoolIntegration.java").write_text(PROBE)
            subprocess.run([jdk / "javac", "--release", "8", "-proc:none", "-encoding", "UTF-8",
                            "-cp", sdk, "-sourcepath", tree, "-d", tree, *core, *sorted(tree.glob("*.java"))],
                           check=True, timeout=25)
            result = subprocess.run([jdk / "java", "-Xmx64m", "-cp", os.pathsep.join([tmp, str(sdk)]),
                                     "org.telegram.tgnet.PoolIntegration"], input=subscription + "\n",
                                    text=True, capture_output=True, timeout=15)
            self.assertEqual(result.returncode, 0, result.stderr[:250])
            data = [json.loads(line) for line in result.stdout.splitlines()]
        self.assertEqual(len(data), 5)
        outbound = []
        for i, config in enumerate(data):
            self.assertEqual(set(config), {"inbounds", "outbounds", "log"})
            self.assertEqual(config["log"], {"loglevel": "none"})
            self.assertEqual(config["inbounds"], [
                dict(listen="127.0.0.1", port=42100+i, protocol="socks",
                     settings={"auth": "password", "udp": False, "accounts": [{"user": "fake", "pass": "sample"}]})])
            self.assertEqual(len(config["outbounds"]), 1)
            out = config["outbounds"][0]
            self.assertEqual(set(out), {"protocol", "settings", "streamSettings"})
            self.assertEqual(out["settings"]["address"], "203.0.113.7")
            self.assertEqual(out["settings"]["port"], 443)
            self.assertNotIn("allowInsecure", json.dumps(out))
            outbound.append(out)
        self.assertEqual([o["protocol"] for o in outbound], ["shadowsocks","vmess","vless","trojan","hysteria"])
        ss, vm, vl, trojan, hy = outbound
        self.assertEqual(ss["settings"]["password"], public + "=")
        self.assertEqual(vm["streamSettings"]["wsSettings"], {"host":"stream.invalid","path":"/demo"})
        self.assertEqual(vm["streamSettings"]["tlsSettings"]["serverName"], "demo.invalid")
        self.assertEqual(vl["streamSettings"]["realitySettings"]["password"], public)
        self.assertEqual(vl["settings"]["flow"], "xtls-rprx-vision")
        self.assertEqual(trojan["settings"]["password"], 'fake"}')
        self.assertEqual(trojan["streamSettings"]["grpcSettings"], {"serviceName":"link","authority":"rpc.invalid"})
        self.assertEqual(hy["streamSettings"]["hysteriaSettings"], {"version":2,"auth":"test"})
        self.assertEqual(hy["streamSettings"]["tlsSettings"]["serverName"], "hy.invalid")


if __name__ == "__main__":
    unittest.main()
