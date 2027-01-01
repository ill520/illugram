# SPDX-License-Identifier: GPL-2.0-or-later
"""用现有防撤回离线宿主、真实记录类和正式补丁顺序回放边界操作。"""
import subprocess
import tempfile
import unittest
from pathlib import Path

import test_recall
import test_recall_media
from mercury_sources import jdk_bin, patched_sources


class FeatureRecallTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        test_recall.RecallFlow.setUpClass.__func__(cls)

    probe = test_recall.RecallFlow.probe

    def test_logout_during_commit_keeps_other_scopes(self):
        self.probe("featureLogout")

    def test_migrated_history_does_not_hide_attachment(self):
        self.probe("featureMerged")

    def test_caption_readded_after_clear_keeps_both_versions(self):
        self.probe("featureCaption")

    def test_caption_revision_survives_unrelated_toggle(self):
        self.probe("featureCaptionToggle")

    def test_batch_of_33_complete_files(self):
        self.probe("feature33")

    def test_batch_of_65_complete_files(self):
        self.probe("feature65")

    def test_deferred_files_cleanup(self):
        for case in ("cancel", "logout", "revoke", "fail", "replace"):
            with self.subTest(case=case):
                self.probe(case)


class FeatureMediaTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        test_recall_media.Media.setUpClass.__func__(cls)

    def test_pin_reopens_deferred_files_and_releases_all_handles(self):
        source = """
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

class FeatureMedia extends RecallMediaProbe {
    public static void main(String[] args) throws Exception {
        assert cache.mkdirs() && docs.mkdirs();
        for (int count : new int[]{33, 65, 33}) {
            int start = Os.opens;
            List<RecallMedia.Pending> batch = new ArrayList<>();
            List<FileInputStream> eager = new ArrayList<>();
            for (int i = 0; i < count; ++i) {
                TLRPC.Message m = document();
                Row row = new Row(FILE);
                row.id = m.id = i == 31 ? 17 : 100 + i;
                m.media.document.id = 101 + i;
                FileLoader.name = "2_" + m.media.document.id + ".txt";
                Files.write(new File(docs, FileLoader.name).toPath(), body);
                RecallMedia.Pending p = RecallMedia.pin(state, row, m, System.nanoTime() + 1_000_000_000L);
                assert p != null && p.deferred() == (i >= 31) : i;
                if (!p.deferred()) eager.add(Os.in);
                batch.add(p);
            }
            assert Os.opens - start == 31;
            // 模拟另一个存储队列争抢最后一个名额。只有文件队列能使用它。
            CyclicBarrier startTogether = new CyclicBarrier(2);
            FutureTask<Boolean> prefetch = new FutureTask<>(() -> {
                startTogether.await(2, TimeUnit.SECONDS);
                RecallMedia.Pending other = batch.get(32);
                return other.prepare(true) && other.deferred();
            });
            new Thread(prefetch).start();
            startTogether.await(2, TimeUnit.SECONDS);
            assert batch.get(31).prepare(false);
            assert prefetch.get(2, TimeUnit.SECONDS) && Os.opens - start == 32;
            for (int i = 31; i < count; i++) {
                try (RecallMedia.Pending p = batch.get(i)) {
                    if (i == count - 1 && count == 65) {
                        Path path = p.file.toPath();
                        Files.move(path, path.resolveSibling("old"));
                        Files.write(path, body);
                        assert !p.originalFile() && !p.prepare(false);
                        continue;
                    }
                    assert p.prepare(false) && Os.path.equals(p.file.toPath());
                    if (i == 31) {
                        assert !batch.get(i + 1).prepare(false) : "超出 32 个句柄";
                        assert RecallMedia.save(state, new Row(FILE), p);
                        assert Arrays.equals(RecallAttachment.saved, body);
                    }
                }
                assert !Os.in.getChannel().isOpen();
            }
            assert Os.opens - start == (count == 65 ? 64 : count);
            for (int i = 0; i < eager.size(); ++i) {
                // 现有 Os 替身只有一个活动流，切回各预取文件核对关闭结果。
                Os.in = eager.get(i);
                batch.get(i).close();
                assert !Os.in.getChannel().isOpen();
            }
        }
    }
}
"""
        target = self.folder / "FeatureMedia.java"
        target.write_text(source, encoding="utf-8")
        subprocess.run([self.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", self.folder, target], cwd=self.folder, check=True, timeout=30)
        with tempfile.TemporaryDirectory(dir=self.folder) as work:
            subprocess.run([self.jdk / "java", "-ea", "-cp", self.folder, "FeatureMedia"],
                           cwd=work, check=True, timeout=20)


class FeatureLinksTest(unittest.TestCase):
    def test_domain_specific_parameters(self):
        host, = patched_sources("TMessagesProj/src/main/java/it/belloworld/mercurygram/MgUrlCleaner.java")
        rules = host[host.index("    private static final class Rules"):host.index("    public static Uri clean(")]
        source = """import java.util.*;
class Links {
    static class UserConfig {
        static int selectedAccount;
        static UserConfig getInstance(int slot) { return new UserConfig(); }
        UserConfig mg = this;
        boolean stripTrackingParams;
    }
""" + rules + """
    public static void main(String[] args) {
        for (String[] site : new String[][] {
                {"amazon", "tag", "amazon.co.uk"}, {"google", "ved", "google.de"}, {"ebay", "_from", "ebay.com.au"}}) {
            String key = site[1];
            for (String host : List.of(site[0] + ".example.org", "www." + site[0] + ".example.org",
                    site[2] + ".example.org", "not" + site[2], site[0] + ".org.example")) {
                assert !isTracking(key, rulesFor(host)) : host + " 的业务参数被移除";
                assert isTracking("utm_source", rulesFor(host));
            }
            for (String host : List.of(site[2], "m." + site[2], "WWW." + site[2].toUpperCase(Locale.ROOT),
                    site[0] + ".com")) {
                assert isTracking(key, rulesFor(host)) : host + " 的站点规则失效";
                assert !isTracking("sort", rulesFor(host));
            }
        }
        assert isTracking("si", rulesFor("m.youtube.com"));
        assert !isTracking("si", rulesFor("youtube.com.example.org"));
    }
}
"""
        with tempfile.TemporaryDirectory() as folder:
            target = Path(folder) / "Links.java"
            target.write_text(source, encoding="utf-8")
            subprocess.run([jdk_bin() / "java", "-ea", target], cwd=folder, check=True, timeout=35)
