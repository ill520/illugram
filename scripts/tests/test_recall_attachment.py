# SPDX-License-Identifier: GPL-2.0-or-later
"""在临时目录对合成附件运行正式加密和清理代码，设备密钥库和 AtomicFile 使用离线替身。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / "android/src/org/fluxgram/ui"


class RecallAttachmentTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        work = tempfile.TemporaryDirectory(prefix="attachment-jvm-")
        cls.addClassCleanup(work.cleanup)
        cls.root = Path(work.name).resolve()
        cls.jdk = runpy.run_path(str(Path(__file__).with_name("mercury_sources.py")))["jdk_bin"]()
        fixtures = Path(__file__).with_name("RecallProbe.java").read_text(encoding="utf-8")
        provider = fixtures[fixtures.index("    static class KeyStore {"):fixtures.index("    static Deque<Runnable>")]
        classes = []
        for name in ("DraftFiles", "RecallAttachment", "RecallVault"):
            source = (UI / (name + ".java")).read_text(encoding="utf-8")
            classes.append("static " + source[source.index("public final class " + name):])
        java = cls.root / "AttachmentProbe.java"
        java.write_text(PROBE.replace("@CLASSES@", provider + "\n".join(classes)), encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", ".", "-d", ".", java, ROOT / "core/src/org/fluxgram/core/DraftBook.java"],
                       cwd=cls.root, check=True, timeout=35)

    def probe(self, case):
        with tempfile.TemporaryDirectory(dir=self.root) as work:
            subprocess.run([self.jdk / "java", "-ea", "-Xmx128m", "-cp", self.root,
                            "org.fluxgram.ui.AttachmentProbe", case], cwd=work, check=True, timeout=30)

    def test_encrypted_reopen_and_duplicate(self):
        self.probe("roundtrip")

    def test_size_limits_and_identifiers(self):
        self.probe("limits")

    def test_scope_peer_id_and_kind(self):
        self.probe("scope")

    def test_incomplete_and_invalid_files(self):
        self.probe("invalid")

    def test_lost_key_and_interrupted_write(self):
        self.probe("failure")

    def test_message_dialog_and_logout_cleanup(self):
        self.probe("cleanup")

    def test_reject_linked_storage(self):
        self.probe("links")


PROBE = r"""
package org.fluxgram.ui;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.fluxgram.core.DraftBook;

public final class AttachmentProbe {
    static class UiText { static String pick(String zh, String en) { return zh; } }
    static class Build { static class VERSION { static int SDK_INT = 34; } }
    static class Context { File getNoBackupFilesDir() { return new File("records"); } }
    @CLASSES@
    interface Action { void run() throws Exception; }
    static void io(Action action) throws Exception {
        try { action.run(); throw new AssertionError("expected storage failure"); }
        catch (IOException expected) {}
    }
    static void invalid(Action action) throws Exception {
        try { action.run(); throw new AssertionError("expected invalid argument"); }
        catch (IllegalArgumentException expected) {}
    }

    static final String epoch = UUID.randomUUID().toString(), owner = "synthetic-owner";
    static final long peer = -300;
    static final int id = 31, photo = RecallAttachment.PHOTO, file = RecallAttachment.FILE;
    static final Context context = new Context();
    static final File root = new File(context.getNoBackupFilesDir(), "illgram-recalls-v1");
    static final byte[] sample = "合成附件内容，仅用于离线回归测试。".getBytes(StandardCharsets.UTF_8);
    static Path path(String session, String account, long dialog, int number) {
        String scope = "illgram.local-recalls.v1." + session + "/" + account + "/" + dialog;
        return root.toPath().resolve(session)
            .resolve(UUID.nameUUIDFromBytes(scope.getBytes(StandardCharsets.UTF_8)).toString())
            .resolve(Integer.toString(number)).resolve("attachment.v1");
    }

    public static void main(String[] args) throws Exception {
        RecallVault vault = new RecallVault(context, epoch, owner);
        RecallAttachment a = new RecallAttachment(context, epoch, owner);
        Path saved = path(epoch, owner, peer, id);
        assert a.get(peer, id, photo) == null;
        io(() -> a.put(peer, id, photo, sample));
        assert KeyStore.keys.isEmpty() && !root.exists();
        vault.prepare(true);
        assert KeyStore.keys.size() == 1;
        switch (args[0]) {
          case "roundtrip":
            a.put(peer, id, photo, sample);
            byte[] disk = Files.readAllBytes(saved);
            assert disk.length == sample.length + 29;
            assert !new String(disk, StandardCharsets.UTF_8).contains("合成附件内容");
            assert Arrays.equals(sample, new RecallAttachment(context, epoch, owner).get(peer, id, photo));
            a.put(peer, id, photo, sample);
            io(() -> a.put(peer, id, photo, new byte[]{1}));
            assert Arrays.equals(disk, Files.readAllBytes(saved));
            a.remove(peer, id);
            a.put(peer, id, photo, sample);
            assert !Arrays.equals(disk, Files.readAllBytes(saved));
            assert KeyStore.keys.size() == 1;
            break;
          case "limits":
            invalid(() -> a.put(peer, id, 0, sample));
            invalid(() -> a.put(peer, id, file, null));
            invalid(() -> a.put(peer, id, file, new byte[0]));
            invalid(() -> a.put(peer, id, file, new byte[RecallAttachment.MAX_BYTES+1]));
            invalid(() -> a.get(0, id, file));
            invalid(() -> a.get(Long.MIN_VALUE, id, file));
            invalid(() -> a.remove(peer, 0));
            assert !root.exists();
            byte[] big = new byte[RecallAttachment.MAX_BYTES];
            big[0] = 1; big[big.length-1] = -1;
            a.put(peer, id, file, big);
            assert Arrays.equals(big, a.get(peer, id, file));
            break;
          case "scope":
            a.put(peer, id, photo, sample);
            io(() -> a.get(peer, id, file));
            for (String field : List.of("owner", "epoch", "peer", "id")) {
                String session = field.equals("epoch") ? UUID.randomUUID().toString() : epoch;
                String account = field.equals("owner") ? "other" : owner;
                long dialog = field.equals("peer") ? 301 : peer;
                int number = field.equals("id") ? 32 : id;
                // 使用同一把合成密钥，单独验证附加认证数据的绑定。
                RecallAttachment other = new RecallAttachment(root, session, account,
                        () -> KeyStore.keys.values().iterator().next());
                assert other.get(dialog, number, photo) == null;
                Path target = path(session, account, dialog, number);
                Files.createDirectories(target.getParent());
                Files.copy(saved, target);
                io(() -> other.get(dialog, number, photo));
            }
            assert Arrays.equals(sample, a.get(peer, id, photo));
            break;
          case "invalid":
            a.put(peer, id, file, sample);
            byte[] bytes = Files.readAllBytes(saved);
            for (int i : new int[]{0, 1, 13, bytes.length-1}) {
                byte[] bad = bytes.clone(); bad[i] ^= 1;
                Files.write(saved, bad);
                io(() -> a.get(peer, id, file));
                io(() -> a.put(peer, id, file, sample));
                assert Arrays.equals(bad, Files.readAllBytes(saved));
            }
            for (int n : new int[]{0, 13, 29, bytes.length-1, bytes.length+1, RecallAttachment.MAX_BYTES+30}) {
                Files.write(saved, Arrays.copyOf(bytes, n));
                io(() -> a.get(peer, id, file));
            }
            break;
          case "failure":
            AtomicFile.rejectCommit = true;
            io(() -> a.put(peer, id, photo, sample));
            assert !Files.exists(saved) && !Files.exists(Path.of(saved+".new"));
            AtomicFile.rejectCommit = false;
            a.put(peer, id, photo, sample);
            KeyStore.keys.clear();
            io(() -> a.get(peer, id, photo));
            io(() -> a.put(peer, id+1, file, sample));
            assert KeyStore.keys.isEmpty() && Files.exists(saved);
            a.remove(peer, id);
            assert !Files.exists(saved);
            break;
          case "cleanup":
            vault.put(new RecallVault.Row(peer, id, 100, 101, "合成说明"));
            a.put(peer, id, photo, sample);
            assert vault.get(peer, id).text.equals("合成说明");
            Files.copy(saved, Path.of(saved+".new"));
            Files.copy(saved, Path.of(saved+".bak"));
            a.put(peer, id+1, file, sample);
            a.put(300, id, file, sample);
            vault.remove(peer, id);
            assert !Files.exists(saved.getParent()) && vault.get(peer, id) == null;
            assert Arrays.equals(sample, a.get(peer, id+1, file));
            vault.clearDialog(peer);
            assert a.get(peer, id+1, file) == null && vault.ids(peer).isEmpty();
            assert Arrays.equals(sample, a.get(300, id, file));
            vault.erase();
            assert KeyStore.keys.isEmpty() && !new File(root, epoch).exists();
            io(() -> a.put(peer, id, file, sample));
            break;
          case "links":
            Path outside = Path.of("outside").toAbsolutePath();
            Files.createDirectories(saved.getParent());
            for (String suffix : new String[]{"", ".bak", ".new"}) {
                Path part = Path.of(saved+suffix);
                Files.createSymbolicLink(part, outside);
                io(() -> a.put(peer, id, file, sample));
                assert !Files.exists(outside);
                Files.write(outside, new byte[]{7});
                io(() -> a.get(peer, id, file));
                io(() -> a.remove(peer, id));
                assert Files.readAllBytes(outside)[0] == 7;
                Files.delete(part);
                Files.delete(outside);
            }
            Files.delete(saved.getParent());
            Files.createDirectory(outside);
            Files.createSymbolicLink(saved.getParent(), outside);
            io(() -> a.put(peer, id, file, sample));
            assert outside.toFile().list().length == 0;
            break;
          default: throw new AssertionError();
        }
    }
}
"""
