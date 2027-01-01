# SPDX-License-Identifier: GPL-2.0-or-later
"""用 25a 的固定 v1 格式验证私聊副本迁移。只用合成账号与临时密钥。

python3 scripts/tests/test_qa_recall_migration.py --project <待测 Fluxgram 目录>
不传参数时验证当前项目。复用待测本地工程的 RecallFlow 回归及 Android 替身，
不涵盖 APK 覆盖安装、真机密钥库、数据库和聊天界面。
"""
import argparse
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, add_help=False)
    parser.add_argument("--project", type=Path, default=Path(__file__).resolve().parents[2])
    args, rest = parser.parse_known_args()
    project = args.project.resolve()
    tests = project / "scripts/tests"
    if not (project / "hosts/mercurygram/src/org/telegram/ui/PrivateRecalls.java").is_file():
        parser.error("--project 请指向包含 hosts/mercurygram 源码的 Fluxgram 目录")
    if not (tests / "test_recall.py").is_file() or not (tests / "RecallProbe.java").is_file():
        parser.error("待测工程缺少配套的 test_recall.py 或 RecallProbe.java，请使用完整的本地工程。")
    # 组装附件类及宿主方法也由夹具负责，不能只替换 Java 模板的路径。
    sys.path.insert(0, str(tests))

import test_recall as fixture

if __name__ == "__main__" and fixture.ROOT != project:
    parser.error("防撤回夹具与待测工程不一致，请检查脚本目录。")

# 25a (9207c14) 的偏好、目录、记录及加密格式固定在此。不能使用候选版
# RecallVault.put 或设置开关写入样本，否则读写同时改版会掩盖旧副本丢失。
PROBE = r"""
package org.fluxgram.ui;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.crypto.Cipher;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.fluxgram.ui.RecallProbe.*;

public final class MigrationProbe {
    static final String KEY = "illgram_recall_v1";
    static String uuid(String s) { return UUID.nameUUIDFromBytes(s.getBytes(UTF_8)).toString(); }
    static long uid(int slot) { return 900000000001L + slot; }
    static String owner(int slot) { return uuid(slot + "/" + uid(slot)); }
    static String epoch(int slot) { return uuid("25a/epoch/" + slot); }
    static String text(int slot) { return "25a 合成私聊 · " + slot + " 🌙"; }

    static void seed(int slot) throws Exception {
        String epoch = epoch(slot), owner = owner(slot), copy = owner + "/" + epoch;
        UserConfig user = new UserConfig(uid(slot));
        user.prefs.values.put(KEY, copy + "/100/" + uuid("25a/opt-in/" + slot));
        user.prefs.values.put(KEY + "_vault", copy);
        UserConfig.owners[slot] = user;

        String alias = "illgram.local-recalls.v1." + epoch;
        String peer = alias + "/" + owner + "/" + PEER;
        String label = peer + "/7";
        Path dir = Path.of("records", "illgram-recalls-v1", epoch, uuid(peer), "7");
        Files.createDirectories(dir);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (DataOutputStream plain = new DataOutputStream(buffer)) {
            plain.writeByte(1);
            plain.writeInt(120 + slot);
            plain.writeLong(150000L + slot);
            plain.writeUTF(text(slot));
        }
        var generator = javax.crypto.KeyGenerator.getInstance("AES");
        generator.init(256);
        var key = generator.generateKey();
        KeyStore.keys.put(alias, key);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(label.getBytes(UTF_8));
        byte[] encrypted = cipher.doFinal(buffer.toByteArray());
        try (var out = new DataOutputStream(Files.newOutputStream(dir.resolve(uuid(label) + ".data")))) {
            out.writeByte(1);
            out.write(cipher.getIV());
            out.writeInt(encrypted.length);
            out.write(encrypted);
        }
    }

    static List<RecallVault.Row> load(int slot) {
        List<RecallVault.Row> result = new ArrayList<>();
        PrivateRecalls.load(slot, PEER, 1, 10, Set.of(), rows -> result.addAll(rows));
        drain();
        return result;
    }

    static void verify(int slot) {
        var state = RecallSettings.active(slot);
        ok(state != null && state.slot == slot && state.uid == uid(slot) && state.since == 100
                && owner(slot).equals(state.owner) && epoch(slot).equals(state.epoch),
                "旧开关或归属未识别，槽位 " + slot);
        var result = load(slot);
        ok(result.size() == 1, "旧副本未唯一读回，槽位 " + slot);
        var row = result.get(0);
        ok(row.peer == PEER && row.id == 7 && row.date == 120 + slot
                && row.received == 150000L + slot && text(slot).equals(row.text),
                "同一聊天与消息编号的副本串号或内容变化，槽位 " + slot);
    }

    public static void main(String[] args) throws Exception {
        UserConfig.owners = new UserConfig[8];
        seed(0);
        seed(7);
        UserConfig.selectedAccount = 7;
        verify(0);
        verify(7);
        UserConfig.owners[0].uid = uid(7);
        ok(RecallSettings.active(0) == null && load(0).isEmpty(), "换登录后误读旧副本");
        UserConfig.owners[0].uid = uid(0);
        String saved = UserConfig.owners[0].prefs.values.remove(KEY);
        ok(RecallSettings.active(0) == null && load(0).isEmpty(), "旧开关关闭后仍展示");
        verify(7);
        UserConfig.owners[0].prefs.values.put(KEY, saved);
        verify(0);
    }
}
"""


class RecallMigration(fixture.RecallFlow):
    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        source = cls.root / "MigrationProbe.java"
        source.write_text(PROBE, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", ".", "-d", ".", source], cwd=cls.root, check=True, timeout=45)

    def test_25a_private_text_v1(self):
        with tempfile.TemporaryDirectory(dir=self.root) as work:
            subprocess.run([self.jdk / "java", "-cp", self.root, "org.fluxgram.ui.MigrationProbe"],
                           cwd=work, check=True, timeout=45)


if __name__ == "__main__":
    unittest.main(argv=[__file__, *rest])
