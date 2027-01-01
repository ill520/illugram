# SPDX-License-Identifier: GPL-2.0-or-later
"""轻量离线验证下载重排、上传排队及连续确认断点，网络和调度均由替身提供。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources
from test_b8_upload_owner import program as owner_program


def part(source, start, end):
    i = source.index(start)
    return source[i:source.index(end, i + len(start))]


def program(loader, priority, stall, upload):
    # 沿用归属测试中的内存偏好和启动读取分支，另接入真实确认逻辑。
    owner = owner_program(upload).split("    static FileUploadOperation open(")[0]
    pieces = {
        "OWNER": owner,
        "OFFSET": part(upload, "final long currentRequestBytesOffset =", "final int requestSize ="),
        "CONFIRM": part(upload, "if (saveInfoTimes >= 4)", "\n                    }\n                    startUploadRequests();"),
        "FIELDS": part(loader, "private final LinkedList<FileUploadOperation> uploadOperationQueue", "private final ConcurrentHashMap<String, FileLoadOperation>"),
        "CANCEL": part(loader, "public void cancelFileUpload(", "public void checkUploadNewDataAvailable("),
        "UPLOAD": part(loader, "public void uploadFile(final String location,", "public void setForceStreamLoadingFile("),
        "DELEGATE": part(upload, "public interface FileUploadOperationDelegate", "public FileUploadOperation("),
        "STOP": part(upload, "public void cancel() {", "private void cleanup()"),
        "PRIORITY": priority[priority.index("public class FileLoaderPriorityQueue"):].replace("it.belloworld.mercurygram.", ""),
        "STALL": stall[stall.index("public final class MgDownloadStall"):],
        "RANK": part(loader, "private int getPriorityValue(", "public DispatchQueue2 getFileLoaderQueue("),
        "CHECK": part(loader, "private void checkDownloadQueue(", "public void setDelegate(FileLoaderDelegate"),
    }
    text = Path(__file__).with_name("FeatureTransfer.java.txt").read_text(encoding="utf-8")
    for key, code in pieces.items():
        text = text.replace("@" + key + "@", code)
    return text


class FeatureTransferTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        root = "TMessagesProj/src/main/java/"
        m = root + "org/telegram/messenger/"
        src = patched_sources(m + "FileLoader.java", m + "FileLoaderPriorityQueue.java",
                              root + "it/belloworld/mercurygram/MgDownloadStall.java", m + "FileUploadOperation.java")
        cls.jdk = jdk_bin()
        tmp = tempfile.TemporaryDirectory(prefix="feature-transfer-")
        cls.addClassCleanup(tmp.cleanup)
        cls.folder = Path(tmp.name)
        file = cls.folder / "Transfer.java"
        file.write_text(program(*src), encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-d", cls.folder, file], check=True, timeout=30)

    def case(self, name):
        p = subprocess.run([self.jdk / "java", "-ea", "-cp", self.folder, "Transfer", name],
                           capture_output=True, text=True, timeout=10)
        self.assertEqual(p.returncode, 0, p.stderr)

    def test_download_cancel_resumes_waiter(self):
        self.case("download")

    def test_large_upload_contiguous_bytes(self):
        self.case("large")

    def test_small_upload_contiguous_bytes(self):
        self.case("small")

    def test_out_of_order_gap_then_resume(self):
        self.case("gap")

    def test_old_misaligned_or_changed_chunk_restarts(self):
        self.case("invalid")

    def test_cancel_waiting_upload(self):
        self.case("waiting")

    def test_cancel_running_upload_late_callback(self):
        self.case("running")

    def test_same_path_different_upload_modes(self):
        self.case("modes")
