# SPDX-License-Identifier: GPL-2.0-or-later
"""在本机编译宿主启动、队列与缓冲代码。替换 Linux 事件调用、虚拟机及实际联网循环。"""
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest

HERE = Path(__file__).resolve().parent
TOOLS = runpy.run_path(str(HERE / "mercury_sources.py"))


def method(source, signature, indent=""):
    start = source.index(signature)
    return source[start:source.index("\n" + indent + "}", start) + len(indent) + 2]


class NativeScaleTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        paths = ["TMessagesProj/jni/tgnet/" + name for name in (
            "ConnectionsManager.cpp", "ConnectionsManager.h", "ConnectionSocket.cpp", "Defines.h")]
        paths += ["TMessagesProj/jni/TgNetWrapper.cpp",
                  "TMessagesProj/src/main/java/org/telegram/tgnet/ConnectionsManager.java"]
        cm, header, cls.socket, defines, cls.wrapper, cls.java = TOOLS["patched_sources"](*paths)
        cls.cm = cm
        tmp = tempfile.TemporaryDirectory(prefix="scale-net-")
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name)
        cls.exe = cls.root / "network"
        start = cm.index("ConnectionsManager::ConnectionsManager(")
        data = cm[start:cm.index("ConnectionsManager& ConnectionsManager::getInstance(")]
        data += "\n".join(method(cm, sig) for sig in (
            "void ConnectionsManager::scheduleTask(", "void ConnectionsManager::checkPendingTasks(",
            "void ConnectionsManager::wakeup(", "void *ConnectionsManager::ThreadProc(",
            "void ConnectionsManager::setPushConnectionEnabled("))
        fields = header[header.index("    pthread_t networkThread;"):header.index("    timespec timeSpec;")]
        fields += header[header.index("    int epolFd"):header.index("    requestsList waitingLoginRequests;")]
        init = method(cm, "void ConnectionsManager::init(")
        code = (HERE / "scale_native" / "network.cpp.txt").read_text()
        code = code.replace("@SIZE@", re.search(r"#define READ_BUFFER_SIZE .*", defines)[0])
        code = code.replace("@FIELDS@", fields).replace("@METHODS@", data)
        code = code.replace("@INIT@", init[init.index("    if (!needLoadConfig &&"):].split("\n    }", 1)[1][:-1])
        code = code.replace("@RETRY@", str(int("ConnectionsManager::startNetwork(" in cm)))
        subprocess.run(["c++", "-std=c++17", "-pthread", "-x", "c++", "-", "-o", cls.exe],
                       input=code, text=True, check=True, cwd=cls.root, timeout=40)

    def probe(self, *args):
        result = subprocess.run([self.exe, *args], timeout=10, cwd=self.root, capture_output=True, text=True)
        self.assertEqual(0, result.returncode, (args, result.stdout, result.stderr))
        return result.stdout.strip()

    def test_cold_slots_and_socket_buffer(self):
        rows = [self.probe("cold", str(n)) for n in (1, 8, 50, 200)]
        print("合成槽数、构造后缓冲字节、模拟描述符数", *rows, sep="\n", flush=True)
        self.assertEqual(rows, [f"{n} 0 0" for n in (1, 8, 50, 200)])
        self.assertEqual(2, self.socket.count(".getNetworkBuffer()"))
        self.probe("buffer")

    def test_event_failures_recover_without_lost_tasks(self):
        for kind in ("epoll", "pipe", "flags", "add", "fallback"):
            with self.subTest(kind=kind):
                self.probe(kind)

    def test_thread_retry_and_account_isolation(self):
        for kind in ("pthread", "attach", "parallel"):
            with self.subTest(kind=kind):
                self.probe(kind)

    def test_push_switch_before_attachments(self):
        self.probe("push")

    def test_retry_dispatch_per_account(self):
        self.assertIn('{"native_startNetwork", "(I)I", (void *) startNetwork}', self.wrapper)
        self.assertIn("startNetwork(", method(self.java, "private void init(", "    "))
        self.run_retry("退避")

    def test_retry_waits_for_explicit_login_and_environment(self):
        for case in ("初次等待", "恢复"):
            with self.subTest(case=case):
                self.run_retry(case)

    def run_retry(self, case):
        # AccountRoute 由补丁新增，不能从固定宿主直接读取。
        path = "TMessagesProj/src/main/java/org/telegram/tgnet/AccountRoute.java"
        layers = TOOLS["LAYERS"]
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all", "--include=" + path,
                            *(layers["LAYERS"] / (name + ".patch") for name in layers["CORE"])],
                           cwd=tmp, check=True, timeout=20)
            route = (Path(tmp) / path).read_text()
        self.run_retry_source(case, route)

    def run_retry_source(self, case, route):
        body = method(self.java, "private void startNetwork(", "    ")
        check = "public static synchronized boolean canAutoStart("
        guard = method(route, check, "    ") if check in route else ""
        source = (HERE / "scale_native" / "Retry.java.txt").read_text().replace("@BODY@", body)
        source = source.replace("@CHECK@", guard)
        (self.root / "Retry.java").write_text(source)
        jdk = TOOLS["jdk_bin"]()
        subprocess.run([jdk / "javac", "-proc:none", "-encoding", "UTF-8", "Retry.java"],
                       cwd=self.root, check=True, timeout=25)
        subprocess.run([jdk / "java", "-ea", "-cp", ".", "Retry", case], cwd=self.root, check=True, timeout=10)

    def test_network_tables_live_for_process(self):
        for code, pattern in ((self.cm, "new AccountTable<JNIEnv *>"),
                              (self.wrapper, "new AccountTable<Delegate>"),
                              (self.cm, "new std::map<int32_t, ConnectionsManager *>"),
                              (self.cm, "new std::mutex")):
            self.assertIn(pattern, code[:code.index("int ConnectionsManager::callEvents")] if code is self.cm else
                          method(code, "void init("))
