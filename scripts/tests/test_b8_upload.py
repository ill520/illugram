# SPDX-License-Identifier: GPL-2.0-or-later
"""对固定宿主实际分片、限额与选路代码做离线测试。"""
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest


def section(source, first, last):
    pos = source.index(first)
    return source[pos:source.index(last, pos)]


class UploadTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))
        layers = tools["LAYERS"]
        if "b8-upload" not in layers["CORE"]:
            layers["CORE"] += ("b8-upload",)
        java = "TMessagesProj/src/main/java/org/telegram/"
        source, manager, native = tools["patched_sources"](
            java + "messenger/FileUploadOperation.java", java + "tgnet/ConnectionsManager.java",
            "TMessagesProj/jni/tgnet/Defines.h")
        parts = {
            "POOL": "\n".join(re.findall(r"public final static int (?:ConnectionTypeUpload|"
                                         r"UploadConnectionsCountPremium) = \d+;", manager)),
            "NATIVE": re.search(r"#define UPLOAD_CONNECTIONS_COUNT (\d+)", native)[1],
            "FIELDS": section(source, "private static final int minUploadChunkSize", "private ArrayList<byte[]>"),
            "CONFIG": section(source, "long maxUploadParts =", "if (isEncrypted)"),
            "ROUTE": section(source, "int connectionType;\n        if (slowNetwork)", "long time ="),
        }
        code = PROBE
        for name, body in parts.items():
            code = code.replace("@" + name + "@", body)
        folder = tempfile.TemporaryDirectory(prefix="illgram-upload-")
        cls.addClassCleanup(folder.cleanup)
        cls.root = Path(folder.name)
        cls.jdk = tools["jdk_bin"]()
        program = cls.root / "Upload.java"
        program.write_text(code, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", cls.root, "-d", cls.root, program], check=True, timeout=30)

    def run_case(self, case):
        subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "Upload", case],
                       check=True, timeout=10)

    def test_normal_network_routes_and_frees_slots(self):
        self.run_case("pool")

    def test_slow_and_premium_routes(self):
        self.run_case("slow")

    def test_parts_and_memory_unchanged(self):
        self.run_case("parts")


PROBE = """
class Upload {
    static class ConnectionsManager { @POOL@ }
    static class IllgramFeatures {
        static boolean enabled;
        static boolean on(String key) { return enabled && "fastupload".equals(key); }
    }
    static class AccountInstance {
        static boolean premium;
        static AccountInstance getInstance(int id) { return new AccountInstance(); }
        AccountInstance getUserConfig() { return this; }
        boolean isPremium() { return premium; }
    }
    static class MessagesController {
        static MessagesController getInstance(int id) { return new MessagesController(); }
        MessagesController config = this;
        record Limit(int get) {}
        Limit uploadMaxFileParts = new Limit(4000), uploadMaxFilePartsPremium = new Limit(8000);
    }
    static class FileLoader { static final long DEFAULT_MAX_FILE_SIZE = 2000L << 20; }
    int currentAccount;
    @FIELDS@
    long configure(boolean enabled, boolean premium, boolean slow, long totalFileSize) {
        IllgramFeatures.enabled = enabled;
        AccountInstance.premium = premium;
        slowNetwork = slow;
        boolean isBigFile = totalFileSize > 10 * 1024 * 1024;
        @CONFIG@
        return maxUploadParts;
    }
    int route(int requestNumFinal) {
        @ROUTE@
        assert requestConnectionNum < @NATIVE@;
        return requestConnectionNum;
    }
    public static void main(String[] args) {
        Upload u = new Upload();
        switch (args[0]) {
            case "pool" -> {
                u.configure(false, false, false, 24L << 20);
                for (int i = 0; i < 8; i++) assert u.route(i) == i % 4;
                u = new Upload();
                u.configure(true, false, false, 24L << 20);
                for (int i = 0; i < 8; i++) assert u.route(i) == i : "未分配到第 " + (i + 1) + " 路";
                u.uploadRequestsPerConnection[6]--;
                assert u.route(8) == 6;
            }
            case "slow" -> {
                for (boolean enabled : new boolean[]{false, true}) {
                    for (boolean premium : new boolean[]{false, true}) {
                        u = new Upload();
                        u.configure(enabled, premium, true, 1L << 20);
                        assert u.maxRequestsCount == 1;
                        for (int i = 0; i < 8; i++) assert u.route(i) == 0;
                    }
                    u = new Upload();
                    u.configure(enabled, true, false, 24L << 20);
                    for (int i = 0; i < 8; i++) assert u.route(i) == i;
                }
            }
            case "parts" -> {
                for (boolean enabled : new boolean[]{false, true}) {
                    assert u.configure(enabled, false, false, 2100L << 20) == 4000;
                    assert u.configure(enabled, true, false, 2100L << 20) == 8000;
                    assert u.configure(enabled, false, false, 24L << 20) == 4000;
                    assert u.uploadChunkSize == 512 && u.maxRequestsCount == 16;
                    u.configure(enabled, false, false, 1L << 20);
                    assert u.uploadChunkSize == 128 && u.maxRequestsCount == 64;
                }
            }
        }
    }
}
"""


if __name__ == "__main__":
    unittest.main()
