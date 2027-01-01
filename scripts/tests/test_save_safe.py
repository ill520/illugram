# SPDX-License-Identifier: GPL-2.0-or-later
"""用临时文件与合成的 Android 接口验证正式 SaveTarget，覆盖并发与写入失败。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import LAYERS, jdk_bin, patched_sources


class SaveEntryTest(unittest.TestCase):
    """未启动安卓时也可核对入口的权限顺序与宿主拒收路径。"""
    @classmethod
    def setUpClass(cls):
        base = "TMessagesProj/src/main/java/org/telegram/"
        cls.media, cls.chat, cls.viewer = patched_sources(*(base + name + ".java" for name in (
            "messenger/MediaController", "ui/ChatActivity", "ui/PhotoViewer")))

    def test_permission_precedes_selection_clear_and_quality_save(self):
        selection = self.chat.split("else if (id == save_to) {", 1)[1].split("selectedMessagesIds[a].clear()", 1)[0]
        quality = self.viewer.split("chooseDownloadQualityLayout = new ChooseDownloadQualityLayout", 1)[1]
        for entry in (selection, quality.split("MediaController.saveFile(", 1)[0]):
            self.assertIn("requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 4)", entry)
            self.assertIn("Build.VERSION.SDK_INT <= 28", entry)

    def test_never_wait_for_a_rejected_download(self):
        method = self.media.split("private File download(String name", 1)[1].split("pending = load;", 1)[0]
        self.assertIn('name.startsWith("0_0")', method)
        self.assertIn("Integer.MIN_VALUE", method)
        self.assertIn("if (location == null)", self.media.split("private Uri saveLivePhoto(", 1)[1].split("private File download(", 1)[0])

    def test_single_and_batch_keep_non_download_paths(self):
        batch = self.media.split("private static class MediaLoader ", 1)[1].split("private static void saveOne(", 1)[0]
        self.assertIn("illgramBatchFolder(downloadFolder, type == 3, quality != null)", batch)
        self.assertIn('saveToStorage(type, item.file, item.liveVideo, null, null, "Telegram", cancelled)', batch)
        self.assertIn('saveToStorage(2, cover, video, null, "image/jpeg", "Telegram", cancelled)', batch)
        single = self.media.split("private static void saveOne(", 1)[1].split("private static Uri saveToStorage(", 1)[0]
        self.assertLess(single.index("illgramMonthFolder(type, System.currentTimeMillis(), illgramDownloadZone(type))"),
                        single.index("new Thread("))
        self.assertIn("saveToStorage(type, new File(path), liveVideo, name, mime, folder, cancelled)", single)

    def test_batch_callbacks_and_gallery_are_connected(self):
        for page, count in ((self.chat, 5), (self.viewer, 1)):
            self.assertEqual(count, page.count("MediaController.saveFilesWithResult("))
            self.assertEqual(1, page.count("MediaController.saveGallery("))
            self.assertNotIn("MediaController.saveFilesFromMessages(", page)
            self.assertGreaterEqual(page.count("result.text()"), count + 1)


class SaveTargetTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory(prefix="save-safe-")
        cls.addClassCleanup(temp.cleanup)
        cls.work = Path(temp.name)
        cls.jdk = jdk_bin()
        path = "TMessagesProj/src/main/java/org/telegram/messenger/SaveTarget.java"
        patch = LAYERS["LAYERS"] / "save-safe.patch"
        subprocess.run(["git", "apply", "--whitespace=error-all", "--include=" + path, patch],
                       cwd=cls.work, check=True, timeout=15)
        fixtures = Path(__file__).with_name("save_safe")
        sources = [cls.work / path]
        for name, content in ANDROID.items():
            path = cls.work / name
            path.write_text(content, encoding="utf-8")
            sources.append(path)
        for fixture in sorted(fixtures.glob("*.java.txt")):
            path = cls.work / fixture.stem
            path.write_bytes(fixture.read_bytes())
            sources.append(path)
        subprocess.run([cls.jdk / "javac", "--release", "8", "-proc:none", "-encoding", "UTF-8",
                        "-cp", cls.work, "-d", cls.work, *sources], cwd=cls.work, check=True, timeout=25)

    def run_case(self, name):
        with tempfile.TemporaryDirectory(dir=self.work) as directory:
            subprocess.run([self.jdk / "java", "-ea", "-Djava.io.tmpdir=" + directory,
                            "-cp", self.work, "org.telegram.messenger.SaveTargetProbe", name],
                           cwd=directory, check=True, timeout=15)

    def test_legacy_all_eleven_names_occupied(self):
        self.run_case("occupied")

    def test_legacy_invalid_names_and_directory(self):
        self.run_case("invalid")

    def test_legacy_concurrent_distinct_files(self):
        self.run_case("concurrent")

    def test_legacy_cancel_and_write_failure(self):
        self.run_case("interrupted")

    def test_legacy_cleanup_leaves_replacement_intact(self):
        self.run_case("replacement")

    def test_insert_publishes_only_after_close(self):
        self.run_case("published")

    def test_insert_null_uri_and_stream_open_failure(self):
        self.run_case("open")

    def test_insert_cancel_before_during_and_at_close(self):
        self.run_case("cancel")

    def test_insert_partial_write_and_close_failure(self):
        self.run_case("write")

    def test_insert_publish_failure(self):
        self.run_case("publish")


ANDROID = {
    "Uri.java": "package android.net; public final class Uri {}",
    "MediaStore.java": """
package android.provider;
public class MediaStore {
    public interface MediaColumns { String IS_PENDING = "is_pending"; }
}
""",
    "ContentValues.java": """
package android.content;
public final class ContentValues extends java.util.HashMap<String, Integer> {
    public ContentValues() {}
    public ContentValues(ContentValues values) { super(values); }
}
""",
    "ContentResolver.java": """
package android.content;
import android.net.Uri;
public abstract class ContentResolver {
    public abstract Uri insert(Uri collection, ContentValues values);
    public abstract java.io.OutputStream openOutputStream(Uri uri) throws java.io.FileNotFoundException;
    public abstract int update(Uri uri, ContentValues values, String where, String[] args);
    public abstract int delete(Uri uri, String where, String[] args);
}
""",
    "OsConstants.java": """
package android.system;
public final class OsConstants {
    public static final int O_WRONLY=1, O_CREAT=64, O_EXCL=128, O_NOFOLLOW=131072, O_CLOEXEC=524288;
    public static final int EEXIST=17;
}
""",
    "ErrnoException.java": """
package android.system;
public class ErrnoException extends Exception {
    public final int errno;
    ErrnoException(int code, Throwable cause) { super(cause); errno = code; }
}
""",
    "StructStat.java": """
package android.system;
public class StructStat {
    public final long st_dev, st_ino;
    StructStat(long device, long inode) { st_dev = device; st_ino = inode; }
}
""",
}

if __name__ == "__main__":
    unittest.main()
