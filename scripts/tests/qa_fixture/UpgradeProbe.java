// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** 只用于全新、离线、一次性的模拟器。独立测试包中不放任何产品类。 */
public final class UpgradeProbe extends Instrumentation {
    private static final String UI = "org.fluxgram.ui.";
    private static final String BOOK = "org.fluxgram.core.DraftBook";
    private static final long OWNER = 900000000001L, PEER = 900000000002L;
    private static final String CHAT = OWNER + "/" + PEER;
    private static final int MESSAGE = 31415;
    private Context app;
    private String phase, run, tasks, stage = "guard";
    private long created;
    private int slots;

    @Override public void onCreate(Bundle args) {
        if (args != null) {
            phase = args.getString("phase");
            run = args.getString("run");
        }
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            app = getTargetContext();
            verify();
            result.putString("tasks", tasks);
            result.putInt("slots", slots);
            result.putInt("recallScopes", 2);
            result.putLong("processStart", Process.getStartElapsedRealtime());
            result.putString(REPORT_KEY_STREAMRESULT, "PASS QA1 " + phase + " 5/5");
            finish(Activity.RESULT_OK, result);
        } catch (Exception | LinkageError failure) {
            // 不输出异常原文、标识符、记录、路径或堆栈。
            result.putString(REPORT_KEY_STREAMRESULT, "FAIL QA1 " + stage);
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void verify() throws Exception {
        PackageInfo info = app.getPackageManager().getPackageInfo(
                app.getPackageName(), PackageManager.GET_META_DATA);
        Bundle metadata = info.applicationInfo.metaData;
        boolean seed = FixtureOracle.authorize(phase, run, app.getPackageName(), Build.HARDWARE,
                metadata != null && metadata.getBoolean("org.fluxgram.client.ISOLATED_TEST"),
                Settings.Global.getInt(app.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0),
                info.firstInstallTime, info.lastUpdateTime, System.currentTimeMillis());
        FixtureOracle.require(app.getSystemService(ConnectivityManager.class).getActiveNetwork() == null);
        boolean migrate = hasTaskStore();
        File base = app.getNoBackupFilesDir();
        FixtureOracle.require(base != null);
        File lock = new File(base, "qa1-reserved");
        SharedPreferences marker = app.getSharedPreferences("qa1-probe", Context.MODE_PRIVATE);
        long start = Process.getStartElapsedRealtime();
        if (seed) {
            stage = "blank";
            FixtureOracle.require(!lock.exists() && !marker.contains("run"));
            FixtureOracle.blank(base);
            // 先检查文件是否存在，拒绝打开任何先前使用过的增强设置。
            File prefs = new File(app.getDataDir(), "shared_prefs");
            for (String name : new String[] {"fluxgram-v1.xml", "illgram-menu.xml"}) {
                FixtureOracle.require(!new File(prefs, name).exists()
                        && !new File(prefs, name + ".bak").exists());
            }
            FixtureOracle.require(lock.createNewFile());
            created = System.currentTimeMillis();
        } else {
            stage = "run";
            created = marker.getLong("created", 0);
            FixtureOracle.resume(lock.isFile(), run, marker.getString("run", null),
                    start, marker.getLong("process", start), info.firstInstallTime,
                    marker.getLong("installed", -1), created, System.currentTimeMillis());
        }

        stage = "settings";
        SharedPreferences menu = app.getSharedPreferences("illgram-menu", Context.MODE_PRIVATE);
        SharedPreferences grants = app.getSharedPreferences("fluxgram-v1", Context.MODE_PRIVATE);
        boolean fromStore = seed ? migrate : marker.getBoolean("fromStore", false);
        FixtureOracle.require(!fromStore || migrate);
        Object prefs;
        if (fromStore) {
            Object store = construct(UI + "TaskStore", new Class<?>[]{Context.class}, app);
            if (seed) FixtureOracle.require(((List<?>) call(store, "all", new Class<?>[0])).isEmpty());
            prefs = construct(UI + "Prefs", new Class<?>[]{SharedPreferences.class, int.class,
                    store.getClass()}, grants, 0, store);
        } else {
            prefs = construct(UI + "Prefs", new Class<?>[]{SharedPreferences.class, int.class}, grants, 0);
        }
        if (seed) {
            // 25a 只有读取入口，复用菜单监听器的存储键。
            FixtureOracle.require(menu.edit().putBoolean("hidePreviews", true).commit());
            call(prefs, "mode", new Class<?>[]{String.class, int.class}, CHAT, 2);
            call(prefs, "mark", new Class<?>[]{String.class, boolean.class}, CHAT, true);
            FixtureOracle.require(grants.edit().commit()); // 等待原类 apply 写盘
        }
        FixtureOracle.require(Boolean.TRUE.equals(call(type(UI + "NativeMenu"), "hidePreviews",
                new Class<?>[]{Context.class}, app))
                && Integer.valueOf(2).equals(call(prefs, "mode", new Class<?>[]{String.class}, CHAT)));
        stage = "todo";
        if (migrate) {
            // 新版以 SQLite 中的实值为准。重复从产品入口打开，不能补造消息号或生成重复项。
            migratedTasks(grants);
            migratedTasks(grants);
            tasks = "migrated";
        } else {
            verifyMarked(prefs);
            tasks = "legacy";
        }

        stage = "template";
        String key = (String) call(type(UI + "ReplyTemplates"), "key", new Class<?>[]{long.class}, OWNER);
        Object templates = construct(UI + "TemplateFiles", new Class<?>[]{Context.class, String.class}, app, key);
        byte[] expected = FixtureOracle.templates(run);
        if (seed) call(templates, "write", new Class<?>[]{String.class, byte[].class}, key, expected);
        FixtureOracle.checkTemplates(expected,
                (byte[]) call(templates, "read", new Class<?>[]{String.class}, key));

        stage = "draft";
        Object storage = construct(UI + "ApprovalStorage", new Class<?>[]{Context.class}, app);
        Class<?> clock = type(BOOK + "$Clock");
        Object now = Proxy.newProxyInstance(clock.getClassLoader(), new Class<?>[]{clock},
                (proxy, method, args) -> seed ? created : System.currentTimeMillis());
        Object book = construct(BOOK, new Class<?>[]{type(BOOK + "$Storage"), clock}, storage, now);
        String draftText = "合成待审稿\n" + run;
        String id;
        if (seed) {
            Object saved = call(book, "save",
                    new Class<?>[]{long.class, long.class, long.class, String.class, type(BOOK + "$Record")},
                    OWNER, PEER, 0L, draftText, null);
            id = (String) field(saved, "id");
        } else {
            id = marker.getString("draft", null);
        }
        Object draft = call(book, "read", new Class<?>[]{String.class}, "v1/" + CHAT + "/0");
        FixtureOracle.require(id != null && id.equals(field(draft, "id"))
                && draftText.equals(field(draft, "text")) && Long.valueOf(1).equals(field(draft, "revision"))
                && Long.valueOf(created).equals(field(draft, "createdAt"))
                && Long.valueOf(OWNER).equals(field(draft, "account"))
                && Long.valueOf(PEER).equals(field(draft, "dialog")) && Long.valueOf(0).equals(field(draft, "topic")));

        stage = "slots";
        checkSlots(seed, marker);
        stage = "recall";
        // 相同聊天号和消息号，两个槽位各自持有不同正文和副本标识。
        checkRecall(seed, 0);
        checkRecall(seed, 7);
        if (seed) {
            stage = "marker";
            FixtureOracle.require(marker.edit().putString("run", run).putLong("created", created)
                    .putLong("process", start).putLong("installed", info.firstInstallTime)
                    .putBoolean("fromStore", fromStore).putString("draft", id).commit());
        }
    }

    private SharedPreferences slotPreferences(int slot) throws Exception {
        Object config = call(type("org.telegram.messenger.UserConfig"), "getInstance",
                new Class<?>[]{int.class}, slot);
        FixtureOracle.require(Boolean.FALSE.equals(call(config, "isClientActivated", new Class<?>[0])));
        return (SharedPreferences) call(config, "getPreferences", new Class<?>[0]);
    }

    private void checkSlots(boolean seed, SharedPreferences marker) throws Exception {
        Class<?> config = type("org.telegram.messenger.UserConfig");
        int maximum = config.getField("MAX_ACCOUNT_COUNT").getInt(null);
        int prior = seed ? 0 : marker.getInt("slots", -1);
        int current = (Integer) call(config, "getMaxAccountCount", new Class<?>[0]);
        if (current == Integer.MAX_VALUE) {
            // 动态实现的遍历右边界随实际槽位增长，沿用五十个迁移标记。
            call(config, "includeSlot", new Class<?>[]{int.class}, 199);
            FixtureOracle.require(config.getField("MAX_ACCOUNT_COUNT").getInt(null) >= 200);
            maximum = current;
        } else {
            FixtureOracle.require(current == (prior == 50 ? maximum : 8));
        }
        if (current != Integer.MAX_VALUE && maximum >= 50) {
            Class<?> features = type("org.telegram.ui.IllgramFeatures");
            Class<?>[] toggle = {String.class, boolean.class};
            call(features, "enable", toggle, "moreaccounts", false);
            FixtureOracle.require(Integer.valueOf(8).equals(call(config, "getMaxAccountCount", new Class<?>[0])));
            call(features, "enable", toggle, "moreaccounts", true);
            SharedPreferences settings = (SharedPreferences) call(features, "preferences", new Class<?>[0]);
            FixtureOracle.require(settings.edit().commit());
        }
        int enabled = (Integer) call(config, "getMaxAccountCount", new Class<?>[0]);
        slots = FixtureOracle.slotCount(maximum, enabled, prior, seed);
        // 不写帐号、登录状态或会话。只给原生各槽的偏好文件放本批合成标记。
        String key = "qa1-slot";
        for (int slot = 0; slot < slots; slot++) {
            SharedPreferences prefs = slotPreferences(slot);
            if (slot >= prior) {
                FixtureOracle.require(!prefs.contains(key)
                        && prefs.edit().putString(key, run + "/" + slot).commit());
            }
        }
        for (int slot = 0; slot < slots; slot++) {
            FixtureOracle.checkSlot(run, slot, slotPreferences(slot).getString(key, null));
        }
        if (slots > prior) FixtureOracle.require(marker.edit().putInt("slots", slots).commit());
    }

    private void checkRecall(boolean seed, int slot) throws Exception {
        SharedPreferences prefs = slotPreferences(slot);
        String owner = uuid(slot + "/" + (OWNER + slot));
        String key = "illgram_recall_v1";
        String epoch = uuid("qa1/" + slot + "/" + run);
        String copy = owner + "/" + epoch;
        String optIn = copy + "/" + (created / 1000 - 20) + "/" + uuid("switch/" + slot + "/" + run);
        if (seed) {
            FixtureOracle.require(!prefs.contains(key) && !prefs.contains(key + "_vault")
                    && prefs.edit().putString(key, optIn).putString(key + "_vault", copy).commit());
        }
        String saved = prefs.getString(key + "_vault", null);
        FixtureOracle.require(copy.equals(saved) && optIn.equals(prefs.getString(key, null)));
        String[] mapping = saved.split("/", -1);
        Object vault = construct(UI + "RecallVault", new Class<?>[]{Context.class, String.class, String.class},
                app, mapping[1], mapping[0]);
        call(vault, "prepare", new Class<?>[]{boolean.class}, seed);
        String text = "合成防撤回副本 · " + slot + "/" + run;
        int date = (int) (created / 1000) - 10;
        if (seed) {
            Object row = construct(UI + "RecallVault$Row",
                    new Class<?>[]{long.class, int.class, int.class, long.class, String.class},
                    PEER, MESSAGE, date, created, text);
            call(vault, "put", new Class<?>[]{row.getClass()}, row);
        }
        Object recalled = call(vault, "get", new Class<?>[]{long.class, int.class}, PEER, MESSAGE);
        FixtureOracle.require(Collections.singletonList(MESSAGE).equals(
                call(vault, "ids", new Class<?>[]{long.class}, PEER))
                && text.equals(field(recalled, "text")) && Long.valueOf(PEER).equals(field(recalled, "peer"))
                && Integer.valueOf(MESSAGE).equals(field(recalled, "id"))
                && Integer.valueOf(date).equals(field(recalled, "date"))
                && Long.valueOf(created).equals(field(recalled, "received")));
    }

    private boolean hasTaskStore() {
        try {
            Class.forName(UI + "TaskStore", false, app.getClassLoader());
            return true;
        } catch (ClassNotFoundException legacy) {
            return false;
        }
    }

    private void migratedTasks(SharedPreferences grants) throws Exception {
        Object store = construct(UI + "TaskStore", new Class<?>[]{Context.class}, app);
        List<?> all = (List<?>) call(store, "all", new Class<?>[0]);
        FixtureOracle.migrated(all, OWNER, PEER);
        Object prefs = construct(UI + "Prefs",
                new Class<?>[]{SharedPreferences.class, int.class, store.getClass()}, grants, 0, store);
        verifyMarked(prefs);
    }

    private static void verifyMarked(Object prefs) throws Exception {
        FixtureOracle.require(Boolean.TRUE.equals(call(prefs, "marked", new Class<?>[]{String.class}, CHAT))
                && Boolean.FALSE.equals(call(prefs, "marked", new Class<?>[]{String.class}, CHAT + "0")));
    }

    private static String uuid(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)).toString();
    }

    // 只从已安装目标的加载器取类，避免把新版存储实现带进 25a。
    private Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(name, true, app.getClassLoader());
    }

    private Object construct(String name, Class<?>[] signature, Object... args) throws Exception {
        Constructor<?> constructor = type(name).getDeclaredConstructor(signature);
        constructor.setAccessible(true);
        return constructor.newInstance(args);
    }

    private static Object call(Object receiver, String name, Class<?>[] signature, Object... args)
            throws Exception {
        Class<?> type = receiver instanceof Class<?> ? (Class<?>) receiver : receiver.getClass();
        Method method = type.getDeclaredMethod(name, signature);
        method.setAccessible(true);
        return method.invoke(receiver instanceof Class<?> ? null : receiver, args);
    }

    private static Object field(Object record, String name) throws Exception {
        return record.getClass().getField(name).get(record);
    }
}

/** 不依赖 Android 的检查，同一实现可在本地 JVM 做误用负例。 */
final class FixtureOracle {
    static void require(boolean ok) {
        if (!ok) throw new IllegalStateException();
    }

    static boolean authorize(String phase, String run, String target, String hardware,
            boolean isolated, int airplane, long installed, long updated, long now) {
        boolean seed = "seed".equals(phase);
        require((seed || "check".equals(phase)) && run != null && run.matches("[0-9a-f]{32}")
                && "org.illugram.client.beta".equals(target) && isolated && airplane == 1
                && ("ranchu".equals(hardware) || "goldfish".equals(hardware))
                && installed > 0 && installed <= now
                && (!seed || (installed == updated && now - installed <= 600000)));
        return seed;
    }

    static void blank(File base) {
        String[] names = base.list();
        require(names != null);
        for (String name : names) {
            require(!name.startsWith("flux-drafts-") && !name.startsWith("flux-templates-")
                    && !name.startsWith("illgram-"));
        }
    }

    static void resume(boolean reserved, String run, String previous, long start, long priorStart,
            long installed, long priorInstall, long created, long now) {
        require(reserved && run.equals(previous) && start != priorStart && installed == priorInstall
                && created > 0 && created <= now && now - created < 86400000L);
    }

    static void checkTemplates(byte[] expected, byte[] actual) {
        require(Arrays.equals(expected, actual));
    }

    static int slotCount(int maximum, int enabled, int prior, boolean seed) {
        require(enabled == maximum && (enabled == 8 || enabled >= 50));
        int count = Math.min(enabled, 50);
        require(seed ? prior == 0 : (prior == 8 || prior == 50) && count >= prior);
        return count;
    }

    static void checkSlot(String run, int slot, String saved) {
        require((run + "/" + slot).equals(saved));
    }

    static void migrated(List<?> tasks, long owner, long peer) throws ReflectiveOperationException {
        require(tasks.size() == 1);
        Object item = tasks.get(0);
        Class<?> type = item.getClass();
        require(type.getField("owner").getLong(item) == owner
                && type.getField("dialog").getLong(item) == peer
                && type.getField("message").getInt(item) == 0
                && type.getField("created").getLong(item) == 0
                && type.getField("due").getLong(item) == 0
                && !type.getField("done").getBoolean(item)
                && !type.getField("notified").getBoolean(item));
    }

    // 25a ReplyTemplates.commit 为私有界面逻辑，按其格式构造两条，逐字节核对条数和顺序。
    static byte[] templates(String run) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(2);
            out.writeUTF("合成模板一 · " + run);
            out.writeUTF("合成模板二\n换行");
        }
        return bytes.toByteArray();
    }
}
