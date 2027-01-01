# SPDX-License-Identifier: GPL-2.0-or-later
"""在临时目录执行宿主的下载调度与服务生命周期。网络和安卓系统均由本地队列替代。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def fragment(src, start, end):
    pos = src.index(start)
    return src[pos:src.index(end, pos)]


def assemble(image, send, importing, music):
    template = Path(__file__).with_name("scale_events") / "Events.java.txt"
    # 保留任务构造、回调及排队逻辑，下载完成由各场景写入不同内容后触发。
    task = fragment(image, "private abstract class WebTask", "private class ArtworkLoadTask")
    # 保留正式任务的进度、取消、文件归属和最终交付。只替换联网与读流。
    task = task.replace(fragment(task, "final void failed(", "final void reportProgress("), "")
    allocate = fragment(task, "partial = File.createTempFile(", ";") + ";"
    task = task.replace(fragment(task, "final boolean download(", "\n    }"), """
        File prepare(File target, String suffix) throws IOException {
            if (partial == null) { """ + allocate + """ }
            return partial;
        }""")
    task = task.replace(fragment(task, "@Override\n        protected Boolean doInBackground", "@Override\n        protected void onPostExecute"), "")
    methods = [
        fragment(image, "private LinkedList<HttpFileTask>", "private String ignoreRemoval"),
        task,
        fragment(image, "public Float getFileProgress", "public String getReplacedKey"),
        fragment(image, "private static String webTaskKey", "public static boolean isHttpUrl"),
        fragment(image, "public void loadHttpFile", "public static boolean shouldSendImageAsDocument"),
    ]
    # 省略系统播放器、耳机和安卓通知栏的初始化和销毁。
    importing = importing[importing.index("public class ImportingService"):].replace("public class", "class", 1)
    importing = importing.replace(fragment(importing, "if (builder == null)", "return Service.START_NOT_STICKY;"), "")
    importing = importing.replace("private NotificationCompat.Builder builder;", "")
    importing = importing.replace(fragment(importing, "NotificationManagerCompat.from", "\n"), "")
    create = fragment(music, "public void onCreate()", "imageReceiver = new ImageReceiver")
    start = fragment(music, "public int onStartCommand", "private Bitmap loadArtworkFromUrl")
    start = start.replace(fragment(start, "if (supportLockScreenControls)", "createNotification(messageObject"), "")
    destroy = fragment(music, "public void onDestroy()", "public void didReceivedNotification")
    end = "        for (int " if "        for (int " in destroy else "\n    }"
    destroy = destroy.replace(fragment(destroy, "unregisterReceiver(headsetPlugReceiver)", end), "")
    music_methods = [
        fragment(music, "private int observedAccount", "@Override") if "private int observedAccount" in music else "",
        create + "}", start, destroy, music[music.index("public void didReceivedNotification"):],
    ]
    helper = fragment(send, "static Iterable<SendMessagesHelper>", "public boolean isImportingStickers") \
        if "static Iterable<SendMessagesHelper>" in send else ""
    cancel = fragment(send, "ImageLoader.getInstance().cancelLoadHttpFile(", ";")
    result = fragment(send, "if (fileType == 0) {", "Utilities.globalQueue.postRunnable").split("{", 1)[1]
    cached = 'findHttpFile(account, name)' if 'public static File findHttpFile' in image else 'new File(".", name)'
    progress = ('getFileProgress(URL, account)' if 'getFileProgress(String location, int account)' in image
                else 'getFileProgress(URL)')
    return (template.read_text().replace("// 下载调度", "\n".join(methods))
            .replace("// 发送取消", cancel + ";")
            .replace("// 完成文件", result)
            .replace("/* 缓存查询 */", cached)
            .replace("/* 指定账号进度 */", progress)
            .replace("// 已创建账号", helper)
            .replace("// 导入服务", importing)
            .replace("// 播放服务", "\n".join(music_methods)))


class ScaleEvents(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        names = ("ImageLoader", "SendMessagesHelper", "ImportingService", "MusicPlayerService")
        sources = patched_sources(*("TMessagesProj/src/main/java/org/telegram/messenger/" + n + ".java" for n in names))
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name)
        (cls.root / "Events.java").write_text(assemble(*sources))
        cls.jdk = jdk_bin()
        subprocess.run([cls.jdk / "javac", "-encoding", "UTF-8", "Events.java"],
                       cwd=cls.root, check=True, timeout=30)

    def check_case(self, case):
        folder = self.root / case
        folder.mkdir()
        result = subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "Events", case], cwd=folder,
                                timeout=15, text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_parallel_download(self):
        self.check_case("parallel")

    def test_cancel_other_account(self):
        self.check_case("cancel")

    def test_cancel_and_resend(self):
        self.check_case("resend")

    def test_retry_ownership(self):
        self.check_case("retry")

    def test_switch_during_retry_keeps_other_slot(self):
        self.check_case("switch")

    def test_progress_and_queue(self):
        self.check_case("queue")

    def test_import_new_slot(self):
        self.check_case("stickers")

    def test_import_history_pending(self):
        self.check_case("history")

    def test_music_switch(self):
        self.check_case("music")
