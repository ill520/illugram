// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.qa;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

/** 仅在主机 JVM 运行。参数为专用测试输出目录，不打入测试 APK。 */
public final class FixtureOracleTest {
    private static final String RUN = "0123456789abcdef0123456789abcdef";
    private static final String APP = "org.illugram.client.beta";
    private static int rejected;

    private interface Attempt { void run() throws Exception; }

    public static final class Task {
        public long owner = 1, dialog = 2, created, due;
        public int message;
        public boolean done, notified;
    }

    private static void reject(Attempt attempt) throws Exception {
        try {
            attempt.run();
        } catch (IllegalStateException expected) {
            rejected++;
            return;
        }
        throw new AssertionError("未拒绝负例 " + (rejected + 1));
    }

    private static boolean permit(String phase, String run, String app, String hardware,
            boolean isolated, int airplane, long updated, long now) {
        return FixtureOracle.authorize(phase, run, app, hardware, isolated, airplane, 1000, updated, now);
    }

    public static void main(String[] args) throws Exception {
        FixtureOracle.require(permit("seed", RUN, APP, "ranchu", true, 1, 1000, 1200));
        FixtureOracle.require(!permit("check", RUN, APP, "goldfish", true, 1, 1200, 900000));
        reject(() -> permit("write", RUN, APP, "ranchu", true, 1, 1000, 1200));
        reject(() -> permit("seed", null, APP, "ranchu", true, 1, 1000, 1200));
        reject(() -> permit("seed", RUN + "x", APP, "ranchu", true, 1, 1000, 1200));
        reject(() -> permit("seed", RUN, APP + ".other", "ranchu", true, 1, 1000, 1200));
        reject(() -> permit("seed", RUN, APP, "phone", true, 1, 1000, 1200));
        reject(() -> permit("seed", RUN, APP, "ranchu", false, 1, 1000, 1200));
        reject(() -> permit("check", RUN, APP, "ranchu", true, 0, 1000, 1200));
        reject(() -> permit("seed", RUN, APP, "ranchu", true, 1, 1100, 1200));
        reject(() -> permit("seed", RUN, APP, "ranchu", true, 1, 1000, 601001));
        FixtureOracle.resume(true, RUN, RUN, 2, 1, 1000, 1000, 1100, 1200);
        reject(() -> FixtureOracle.resume(false, RUN, RUN, 2, 1, 1000, 1000, 1100, 1200));
        reject(() -> FixtureOracle.resume(true, RUN, null, 2, 1, 1000, 1000, 1100, 1200));
        reject(() -> FixtureOracle.resume(true, RUN, RUN, 1, 1, 1000, 1000, 1100, 1200));
        reject(() -> FixtureOracle.resume(true, RUN, RUN, 2, 1, 1001, 1000, 1100, 1200));
        reject(() -> FixtureOracle.resume(true, RUN, RUN, 2, 1, 1000, 1000, 1100, 86401100));
        for (String name : new String[] {"flux-drafts-v1", "flux-templates-v2", "illgram-recalls-v1"}) {
            File base = Files.createTempDirectory(new File(args[0]).toPath(), "empty-").toFile();
            FixtureOracle.blank(base);
            FixtureOracle.require(new File(base, name).mkdir());
            reject(() -> FixtureOracle.blank(base));
        }
        byte[] expected = FixtureOracle.templates(RUN);
        try (DataInputStream data = new DataInputStream(new ByteArrayInputStream(expected))) {
            FixtureOracle.require(data.readUnsignedByte() == 2 && data.readUTF().endsWith(RUN)
                    && data.readUTF().equals("合成模板二\n换行") && data.read() == -1);
        }
        FixtureOracle.checkTemplates(expected, expected.clone());
        reject(() -> FixtureOracle.checkTemplates(expected, null));
        reject(() -> FixtureOracle.checkTemplates(expected, Arrays.copyOf(expected, expected.length - 1)));
        byte[] badCount = expected.clone();
        badCount[0] = 1;
        reject(() -> FixtureOracle.checkTemplates(expected, badCount));
        Task task = new Task();
        FixtureOracle.migrated(Collections.singletonList(task), 1, 2);
        reject(() -> FixtureOracle.migrated(Collections.emptyList(), 1, 2));
        reject(() -> FixtureOracle.migrated(Arrays.asList(task, task), 1, 2));
        reject(() -> FixtureOracle.migrated(Collections.singletonList(task), 2, 1));
        task.message = 42;
        reject(() -> FixtureOracle.migrated(Collections.singletonList(task), 1, 2));
        task.message = 0;
        task.done = true;
        reject(() -> FixtureOracle.migrated(Collections.singletonList(task), 1, 2));
        FixtureOracle.require(FixtureOracle.slotCount(8, 8, 0, true) == 8);
        FixtureOracle.require(FixtureOracle.slotCount(50, 50, 8, false) == 50);
        FixtureOracle.require(FixtureOracle.slotCount(64, 64, 50, false) == 50);
        reject(() -> FixtureOracle.slotCount(50, 8, 8, false));
        reject(() -> FixtureOracle.slotCount(49, 49, 8, false));
        reject(() -> FixtureOracle.slotCount(8, 8, 50, false));
        reject(() -> FixtureOracle.slotCount(50, 50, -1, false));
        FixtureOracle.checkSlot(RUN, 7, RUN + "/7");
        reject(() -> FixtureOracle.checkSlot(RUN, 8, RUN + "/7"));
        reject(() -> FixtureOracle.checkSlot(RUN, 7, null));
        reject(() -> FixtureOracle.checkSlot(RUN, 49, "other/49"));
        System.out.println("主机检查通过，已拒绝 " + rejected + " 个负例。未启动 Android。");
    }
}
