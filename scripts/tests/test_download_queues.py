# SPDX-License-Identifier: GPL-2.0-or-later
"""Compile the patched download decisions with local queues and a synthetic clock."""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


HERE = Path(__file__).resolve().parent
JAVA = "TMessagesProj/src/main/java/org/telegram/"
NATIVE = "TMessagesProj/jni/tgnet/"


def section(source, start, end):
    pos = source.index(start)
    return source[pos:source.index(end, pos + len(start))]


def render(template, **sections):
    source = (HERE / template).read_text(encoding="utf-8")
    for key, body in sections.items():
        marker = "/*" + key + "*/"
        if source.count(marker) != 1 or not body.strip():
            raise ValueError(key)
        source = source.replace(marker, body)
    return source


def run(root, *args):
    result = subprocess.run(args, cwd=root, capture_output=True, text=True, timeout=45)
    if result.returncode:
        raise AssertionError(result.stdout + result.stderr)


class DownloadQueues(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory(prefix="download-queues-")
        cls.addClassCleanup(tmp.cleanup)
        root = cls.root = Path(tmp.name).resolve()
        paths = (JAVA + "messenger/FileLoadOperation.java", JAVA + "tgnet/ConnectionsManager.java",
                 NATIVE + "ConnectionsManager.cpp", NATIVE + "ConnectionsManagerEngine.cpp",
                 NATIVE + "DownloadRequestBudget.h", NATIVE + "Defines.h")
        op, manager, legacy, engine, budget, defines = patched_sources(*paths)
        (root / "DownloadRequestBudget.h").write_text(budget, encoding="utf-8")

        constants = re.findall(r"public final static int (?:ConnectionTypeDownload|DownloadConnectionsCount|"
                               r"FileTypeFile|RequestFlag(?:ForceDownload|SmallDownload|DownloadByteBudget)) = (?:0x)?\d+;", manager)
        src = render("DownloadOperation.java.txt",
                     constants="\n".join(constants),
                     finish_codes=section(op, "private final static int FINISH_CODE_DEFAULT", "public boolean preFinished"),
                     finish=section(op, "private void onFinishLoadingFile(", "notifyStreamListeners();"),
                     empty_chunk=section(op, "if (bytes == null || bytes.limit() == 0)", "int currentBytesSize ="),
                     offset_error=section(op, 'if (error.text.contains("OFFSET_INVALID"))',
                                          '} else if (error.text.contains("RETRY_LIMIT"))') + "}",
                     defaults=section(op, "private final static int stateIdle", "private String fileName;"),
                     pool=section(op, "private int downloadConnectionsCount", "private boolean paceDocumentRequests"),
                     ranges=section(op, "public static class Range", "private static final Object lockObject"),
                     restore=section(op, "private void removePart(", "long totalTime;"),
                     params=section(op, "private void updateParams()", "\n    }\n") + "\n    }",
                     policy=section(op, "private void updateDownloadByteBudget()", "// Same branch"),
                     start=section(op, "updateParams();\n        if (currentDownloadChunkSize", "if (stream != null)"),
                     limits=section(op, "if (state == stateCancelling) {\n            state = stateDownloading;",
                                    "if (downloadRequestPacer != null)"),
                     end_of_file=section(op, "if (totalBytesCount > 0 && downloadOffset > 0",
                                         "if (!isPreloadVideoOperation && notRequestedBytesRanges != null)"),
                     flags=section(op, "int connectionType;\n            if (useConnectionType", "if (isCdn)"),
                     # 字节预算在入队锁之前算完，另外检查锁内仍然使用这份预算。
                     size=section(manager, "int downloadSize = 0;", "synchronized (AccountRoute.dispatchLock(currentAccount))"),
                     pause=section(op, "public void pause()", "public boolean start()"),
                     cancelled=section(op, "if (error.code == -2000)", "else if (FileRefController"),
                     cancel=section(op, "public void cancel()", "private void cleanup()"),
                     threshold=section(op, "private int getMaxCancelledBytesPerConnection()", "\n}"))
        (root / "DownloadOperation.java").write_text(src, encoding="utf-8")
        jdk = jdk_bin()
        run(root, jdk / "javac", "-encoding", "UTF-8", "DownloadOperation.java")
        cls.java = jdk / "java"

        for name, source in (("legacy", legacy), ("engine", engine)):
            cases = source[source.index("downloadRunningRequestCount.clear();" if name == "legacy"
                                        else "std::map<uint32_t, uint32_t> downloadRunning;"):]
            count, admit = re.findall(r"case ConnectionTypeDownload: \{.*?\n            \}", cases, re.S)[:2]
            src = render("DownloadQueues.cpp.txt",
                         defines="\n".join(line for line in defines.splitlines() if line.startswith(
                             ("#define MAX_DOWNLOAD_REQUESTS", "#define DOWNLOAD_CONNECTIONS_COUNT"))),
                         size=section(source, "static uint32_t getDownloadSize" if name == "legacy"
                                      else "static inline uint32_t engineDownloadSize", "\n}") + "\n}",
                         count=count, admit=admit,
                         snapshot=section(cases, "DownloadRequestBudget downloadBudget;", "\n\n"),
                         wait=section(legacy, "int32_t waitTime = 2;\n                    static std::string floodWait",
                                      "if (isPremiumFloodWait && delegate"),
                         retry=section(legacy, "bool forceThisRequest =", "if (!forceThisRequest &&"),
                         engine_gate=section(engine, "if (request->engineRequestId != 0 || request->awaitingIntegrityCheck",
                                             "// The error policy"))
            (root / (name + ".cpp")).write_text(src, encoding="utf-8")
            run(root, "c++", "-std=c++17", name + ".cpp", "-o", name)

    def test_dispatch_rechecks_pool_before_sending_budget(self):
        manager, = patched_sources(JAVA + "tgnet/ConnectionsManager.java")
        dispatch = section(manager, "synchronized (AccountRoute.dispatchLock(currentAccount))", "buffer.reuse();")
        self.assertRegex(dispatch, r"if \(!AccountRoute\.poolHeld\(currentAccount\)\) \{\s*"
                         r"native_sendRequest\(currentAccount, [^;]+, requestToken, downloadSize\);\s*return;\s*\}")
        self.assertIn("requestCallbacks.remove(requestToken);", dispatch)

    def test_java(self):
        for case in ("budget", "fallback", "pause", "resume", "cancel", "empty", "switch",
                     "empty-chunk", "bad-offset", "missing-range", "empty-range", "finish-boundaries"):
            with self.subTest(case=case):
                run(self.root, self.java, "-ea", "-cp", ".", "DownloadOperation", case)

    def test_native(self):
        for queue in ("legacy", "engine"):
            for case in ("bytes", "count", "cancel", "offline"):
                with self.subTest(queue=queue, case=case):
                    run(self.root, self.root / queue, case)

    def test_server_wait(self):
        run(self.root, self.root / "legacy", "wait")
