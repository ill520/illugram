# SPDX-License-Identifier: GPL-2.0-or-later
"""只在新建 ARM64 模拟器验证真实引擎。外层按团队排队规则取锁。"""
import argparse
import base64
import contextlib
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import socket
import subprocess as sp
import sys
import tempfile
import time
import uuid

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from check import ROOT, source
from qa_upgrade import Device, require


def fixtures(folder, sdk):
    java = Path(os.environ["JAVA_HOME"]) / "bin"
    android = sdk / "platforms/android-36/android.jar"
    core = ROOT / "core/src/org/fluxgram/core"
    src = [core / (name + ".java") for name in ("AirportConfig", "AirportParser", "AirportPool")]
    for name in ("AirportEngine", "AirportSubscription", "AirportVault"):
        path = folder / (name + ".java")
        path.write_text(source(name))
        src.append(path)
    probe = folder / "Arm64Loop.java"
    probe.write_bytes((HERE / "Arm64Loop.txt").read_bytes())
    sp.run([java / "javac", "--release", "8", "-proc:none", "-encoding", "UTF-8", "-cp",
            android, "-d", folder, *src, probe], timeout=25, check=True, capture_output=True)
    sp.run([java / "java", "-Xmx384m", "-XX:ActiveProcessorCount=2", "-cp",
            sdk / "build-tools/36.0.0/lib/d8.jar", "com.android.tools.r8.D8", "--lib", android,
            "--min-api", "34", "--output", folder, *sorted(folder.rglob("*.class"))],
           timeout=25, check=True, capture_output=True)
    sp.run(["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256",
            "-nodes", "-days", "1", "-subj", "/CN=node.invalid", "-addext",
            "subjectAltName=DNS:node.invalid", "-keyout", "key.pem", "-out", "cert.pem"],
           cwd=folder, timeout=10, check=True, capture_output=True)
    uid, password = str(uuid.uuid4()), secrets.token_hex(20)
    vmess = dict(v="2", id=uid, add="node.invalid", port=42601, aid="0", net="tcp")
    (folder / "nodes").write_text("\n".join([
        "vmess://" + base64.b64encode(json.dumps(vmess).encode()).decode(),
        f"vless://{uid}@node.invalid:42602?security=tls",
        f"trojan://{password}@node.invalid:42603",
        f"hy2://{password}@node.invalid:42604",
        f"ss://aes-128-gcm:{password}@node.invalid:42605",
    ]))


@contextlib.contextmanager
def emulator(folder, sdk):
    d = Device(folder, sdk)
    d.env.update(ADB_USB="0", ADB_MDNS="0", ADB_LOCAL_TRANSPORT_MAX_PORT="5554")
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", int(d.server)))
    sp.run([*d.command, "--one-device", d.serial, "start-server"], env=d.env,
           timeout=10, check=True, capture_output=True)
    try:
        with sp.Popen([sdk / "emulator/emulator", "-avd", d.avd, "-port", d.port, "-no-window",
                       "-no-snapshot", "-no-audio", "-no-boot-anim", "-gpu", "swiftshader_indirect",
                       "-camera-back", "none", "-camera-front", "none", "-no-sim", "-no-metrics",
                       "-crash-report-mode", "disabled", "-network-user-mode-options", "restrict=on",
                       "-wifi-user-mode-options", "restrict=on"], env=d.env,
                      stdout=sp.DEVNULL, stderr=sp.DEVNULL) as d.process:
            try:
                d.adb("wait-for-device", timeout=70)
                d.ready()
                require(d.shell("getprop", "ro.product.cpu.abi") == "arm64-v8a", "模拟器架构异常")
                d.adb("shell", "until [ x$(getprop sys.boot_completed) = x1 ]; do sleep 1; done",
                      timeout=65)
                d.shell("svc", "data", "disable")
                d.shell("cmd", "connectivity", "airplane-mode", "enable")
                d.shell("svc", "wifi", "disable")
                require(d.shell("settings", "get", "global", "airplane_mode_on") == "1" and
                        d.shell("settings", "get", "global", "wifi_on") == "0" and
                        not d.shell("pm", "list", "packages", "org.fluxgram."), "未确认离线空白模拟器")
                print("ARM64 API 34 空白模拟器已进入飞行模式", flush=True)
                yield d
            finally:
                if d.process.poll() is None:
                    d.process.terminate()
                    try:
                        d.process.wait(timeout=12)
                    except sp.TimeoutExpired:
                        d.process.kill()
    finally:
        sp.run([*d.command, "kill-server"], env=d.env, timeout=10, check=True, capture_output=True)


CHECK = """
set -e
cd /data/local/tmp/ill-air
chmod 700 libillairport.so
chmod 400 classes.dex
CLASSPATH="$PWD/classes.dex" app_process /system/bin org.telegram.tgnet.Arm64Loop &
job=$!
for phase in 0 1 2 3 4; do
    while [ ! -f ready$phase ] && kill -0 "$job" 2>/dev/null; do sleep 0.2; done
    if [ ! -f ready$phase ]; then wait "$job"; exit 1; fi
    dumpsys battery unplug
    input keyevent KEYCODE_SLEEP
    cmd deviceidle force-idle deep
    test "$(cmd deviceidle get deep)" = IDLE
    sleep 3
    cmd deviceidle unforce
    dumpsys battery reset
    input keyevent KEYCODE_WAKEUP
    touch awake$phase
done
while [ ! -f ownerReady ] && kill -0 "$job" 2>/dev/null; do sleep 0.2; done
if [ ! -f ownerReady ]; then wait "$job"; exit 1; fi
children=$(pgrep -f '^/data/local/tmp/ill-air/libillairport[.]so run ')
test "$(echo "$children" | wc -l)" -eq 5
touch ownerSeen
wait "$job"
for pid in $children; do test ! -e "/proc/$pid"; done
"""


def run(build):
    sdk = Path(os.environ["ANDROID_HOME"]).resolve()
    require(not os.getenv("AIRPORT_JAVA"), "请清除外部测试替身配置")
    binary = build / "jniLibs/arm64-v8a/libillairport.so"
    digest = hashlib.sha256(binary.read_bytes()).hexdigest()
    proof = json.loads((build / "build-proof.json").read_text())
    require(digest == proof["contents"]["lib/arm64-v8a/libillairport.so"], "引擎文件摘要不符")
    print("引擎 SHA256", digest, flush=True)
    with tempfile.TemporaryDirectory(dir=ROOT / "build", prefix="air-loop-") as temp:
        folder = Path(temp)
        fixtures(folder, sdk)
        print("独立 DEX 已生成", flush=True)
        with emulator(folder, sdk) as d:
            target = "/data/local/tmp/ill-air"
            d.ready()
            d.shell("mkdir", target)
            for path in [binary, *(folder / x for x in ("key.pem", "cert.pem", "nodes", "classes.dex"))]:
                d.adb("push", str(path), target + "/")
            require(d.shell("sha256sum", target + "/" + binary.name).split()[0] == digest,
                    "模拟器内引擎摘要不符")
            print("模拟器内引擎摘要一致", flush=True)
            result = sp.run([*d.command, "shell", CHECK], env=d.env, timeout=70,
                            capture_output=True, text=True)
            items = re.findall(r"^AIR_OK (\w+)\s*$", result.stdout, re.M)
            print("已完成", ", ".join(items), flush=True)
            error = re.search(r"^AIR_FAIL (\w+ \w+)", result.stdout, re.M)
            if error:
                raise ValueError("实跑失败 " + error[1])
            if result.returncode:
                kinds = re.findall(r"\b\w+(?:Exception|Error)\b", result.stdout + result.stderr)
                raise ValueError("模拟器探针退出码 %d %s" % (result.returncode, ", ".join(kinds[:2])))
            matrix = [p + "_" + case for p in ("vmess", "vless", "trojan", "ss", "hysteria2")
                      for case in ("traffic", "badCredential", "switchLease", "sharedNode",
                                   "outage", "restart", "resume", "close", "remove")]
            require(sorted(items) == sorted(matrix + ["parentDeath", "staleLogin", "complete"]),
                "模拟器回环结果不完整，请检查模拟器与测试进程")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build", type=Path, required=True)
    try:
        run(parser.parse_args().build.resolve())
    except (ValueError, OSError, KeyError, sp.SubprocessError) as error:
        if isinstance(error, (sp.CalledProcessError, sp.TimeoutExpired)):
            stderr = error.stderr or b""
            if isinstance(stderr, bytes):
                stderr = stderr.decode(errors="ignore")
            print(Path(error.cmd[0]).name, re.findall(r"\w+\.java:\d+: error: [\w ]+", stderr)[:2])
        sys.exit(str(error) if isinstance(error, ValueError) else "模拟器或工具链运行失败 " + type(error).__name__)
