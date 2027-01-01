// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.SparseArray;
import android.view.FrameMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.animation.Interpolator;
import android.view.animation.LinearInterpolator;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** QA1 专用离线环境。仅构造内存中的空会话，测真实宿主列表及聊天页绘制。 */
public final class PerformanceProbe extends Instrumentation {
    private static final String UI = "org.telegram.ui.";
    private static final String MSG = "org.telegram.messenger.";
    private static final String TL = "org.telegram.tgnet.TLRPC$";
    private static final int COUNT = 60, ROUNDS = 3;
    private static final long FIRST = 900000010000L;
    private static final Class<?>[] NONE = {};
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CountDownLatch resumed = new CountDownLatch(1);
    private String run, stage = "guard";
    private Context app;
    private Activity activity;
    private Object layout, home;
    private ViewGroup list;
    private Class<?> cell;

    @Override public void onCreate(Bundle args) {
        if (args != null) run = args.getString("run");
        start();
    }

    @Override public void callActivityOnResume(Activity target) {
        super.callActivityOnResume(target);
        if (activity == null && (UI + "LaunchActivity").equals(target.getClass().getName())
                && getTargetContext().getPackageName().equals(target.getPackageName())) {
            activity = target;
            resumed.countDown();
        }
    }

    private void stage(String name) {
        stage = name;
        Bundle status = new Bundle();
        status.putString("qa3_stage", name);
        sendStatus(1, status);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            stage("guard");
            app = getTargetContext();
            authorize();
            // 不等待主消息队列空闲。分别限定启动请求、目标 Activity 恢复及首屏就绪的等待。
            stage("launch");
            ui(() -> {
                app.startActivity(new Intent(Intent.ACTION_MAIN)
                        .setClassName(app, UI + "LaunchActivity").addCategory(Intent.CATEGORY_LAUNCHER)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return null;
            });
            stage("resume");
            require(resumed.await(10, TimeUnit.SECONDS));
            stage("initial");
            waitFor(() -> {
                layout = call(activity, "getActionBarLayout", NONE);
                if (layout == null || !settled()) return false;
                Object initial = call(layout, "getLastFragment", NONE);
                return type(UI + "IntroActivity").isInstance(initial)
                        || type(UI + "LoginActivity").isInstance(initial);
            });
            stage("fixture");
            ui(() -> {
                offline();
                populate();
                return null;
            });
            stage("home");
            waitFor(() -> settled() && onHome() && firstVisible() >= 0);
            SystemClock.sleep(400);
            ArrayList<Long> frames = new ArrayList<>(), counts = new ArrayList<>();
            ArrayList<Long> steps = new ArrayList<>(), chats = new ArrayList<>();
            HandlerThread collector = new HandlerThread("qa3-frames");
            collector.start();
            try {
                Handler handler = new Handler(collector.getLooper());
                for (int i = 0; i < ROUNDS; ++i) {
                    stage("scroll" + (i + 1));
                    int before = frames.size();
                    steps.add(scroll(handler, frames));
                    counts.add((long) frames.size() - before);
                }
            } finally {
                collector.quitSafely();
            }
            // 取滑动结束时确实可见的同一个合成会话，三次均打开全新的聊天页面。
            stage("peer");
            long peer = FIRST + ui(this::firstVisible);
            require(peer >= FIRST && peer < FIRST + COUNT);
            for (int i = 0; i < ROUNDS; ++i) {
                stage("chat" + (i + 1));
                chats.add(openChat(peer));
            }
            stage("finish");
            result.putString("scroll_ns", csv(frames));
            result.putString("scroll_counts", csv(counts));
            result.putString("scroll_steps", csv(steps));
            result.putString("chat_ns", csv(chats));
            result.putString(REPORT_KEY_STREAMRESULT, "PASS QA3 3/3");
            finish(Activity.RESULT_OK, result);
        } catch (Exception | LinkageError failure) {
            Bundle error = new Bundle();
            error.putString(REPORT_KEY_STREAMRESULT, "FAIL QA3 " + stage);
            finish(Activity.RESULT_CANCELED, error);
        }
    }

    private void authorize() throws Exception {
        require(Build.VERSION.SDK_INT >= 29);
        PackageInfo info = app.getPackageManager().getPackageInfo(
                app.getPackageName(), PackageManager.GET_META_DATA);
        Bundle meta = info.applicationInfo.metaData;
        FixtureOracle.authorize("check", run, app.getPackageName(), Build.HARDWARE,
                meta != null && meta.getBoolean("org.fluxgram.client.ISOLATED_TEST"),
                airplane(), info.firstInstallTime, info.lastUpdateTime, System.currentTimeMillis());
        SharedPreferences marker = app.getSharedPreferences("qa1-probe", Context.MODE_PRIVATE);
        File base = app.getNoBackupFilesDir();
        FixtureOracle.resume(base != null && new File(base, "qa1-reserved").isFile(),
                run, marker.getString("run", null), Process.getStartElapsedRealtime(),
                marker.getLong("process", Process.getStartElapsedRealtime()), info.firstInstallTime,
                marker.getLong("installed", -1), marker.getLong("created", 0), System.currentTimeMillis());
        require(app.getSystemService(ConnectivityManager.class).getActiveNetwork() == null);
    }

    private int airplane() {
        return Settings.Global.getInt(app.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0);
    }

    private void offline() throws Exception {
        // 只核对激活数量，既不查询账号内容，也不改变登录状态。
        require(airplane() == 1 && app.getSystemService(ConnectivityManager.class).getActiveNetwork() == null
                && Integer.valueOf(0).equals(call(type(MSG + "UserConfig"), "getActivatedAccountsCount", NONE)));
    }

    @SuppressWarnings("unchecked")
    private void populate() throws Exception {
        Object controller = call(type(MSG + "MessagesController"), "getInstance",
                new Class<?>[]{int.class}, 0);
        SparseArray<ArrayList<Object>> folders = (SparseArray<ArrayList<Object>>)
                controller.getClass().getField("dialogsByFolder").get(controller);
        Object index = controller.getClass().getField("dialogs_dict").get(controller);
        require((folders.get(0) == null || folders.get(0).isEmpty())
                && Integer.valueOf(0).equals(call(index, "size", NONE)));
        ArrayList<Object> dialogs = new ArrayList<>(COUNT);
        Class<?> userType = type(TL + "User");
        int now = (int) (System.currentTimeMillis() / 1000);
        for (int i = 0; i < COUNT; ++i) {
            long id = FIRST + i;
            Object user = create("TL_user"), peer = create("TL_peerUser"), dialog = create("TL_dialog");
            set(user, "id", id);
            set(user, "first_name", "合成会话 " + (i + 1));
            set(user, "last_name", "");
            set(user, "flags", 2);
            call(controller, "putUser", new Class<?>[]{userType, boolean.class}, user, true);
            set(peer, "user_id", id);
            set(dialog, "peer", peer);
            set(dialog, "id", id);
            set(dialog, "last_message_date", now - i * 60);
            set(dialog, "notify_settings", create("TL_peerNotifySettings"));
            dialogs.add(dialog);
            call(index, "put", new Class<?>[]{long.class, Object.class}, id, dialog);
        }
        folders.put(0, dialogs);
        List<Object> all = (List<Object>) call(controller, "getAllDialogs", NONE);
        require(all.isEmpty() && all != dialogs);
        all.addAll(dialogs);
        require(Integer.valueOf(COUNT).equals(call(index, "size", NONE)));
        cell = type(UI + "Cells.DialogCell");
        home = type(UI + "DialogsActivity").getConstructor(Bundle.class).newInstance(new Bundle());
        require(Boolean.TRUE.equals(call(home, "isMainDialogList", NONE)));
        present(home);
        Method getList = home.getClass().getDeclaredMethod("getListView");
        getList.setAccessible(true);
        list = (ViewGroup) getList.invoke(home);
        require(list != null);
    }

    private void present(Object fragment) throws Exception {
        require(Boolean.TRUE.equals(call(layout, "presentFragment",
                new Class<?>[]{type(UI + "ActionBar.BaseFragment")}, fragment)));
    }

    private boolean settled() throws Exception {
        return activity.hasWindowFocus() && activity.getWindow().getDecorView().isHardwareAccelerated()
                && Boolean.FALSE.equals(call(layout, "isTransitionAnimationInProgress", NONE));
    }

    private boolean onHome() throws Exception {
        return call(layout, "getLastFragment", NONE) == home && visible(list);
    }

    private static boolean visible(View view) {
        if (view == null || !view.isShown() || !view.getGlobalVisibleRect(new Rect())) return false;
        for (View v = view; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            if (v.getAlpha() <= 0) return false;
        }
        return true;
    }

    private int firstVisible() throws Exception {
        int first = COUNT, found = 0;
        for (int i = 0; i < list.getChildCount(); ++i) {
            View row = list.getChildAt(i);
            if (!cell.isInstance(row) || !visible(row)) continue;
            long id = (Long) call(row, "getDialogId", NONE);
            require(id >= FIRST && id < FIRST + COUNT);
            first = Math.min(first, (int) (id - FIRST));
            ++found;
        }
        return found >= 2 ? first : -1;
    }

    private long scroll(Handler handler, List<Long> frames) throws Exception {
        ArrayList<long[]> samples = new ArrayList<>();
        Window window = activity.getWindow();
        Window.OnFrameMetricsAvailableListener listener = (w, metrics, dropped) -> {
            synchronized (samples) {
                samples.add(new long[]{metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
                        metrics.getMetric(FrameMetrics.TOTAL_DURATION), dropped});
            }
        };
        long[] timing = new long[2];
        int start = ui(() -> {
            offline();
            require(onHome() && settled() && idle());
            int first = firstVisible();
            require(first >= 0);
            window.addOnFrameMetricsAvailableListener(listener, handler);
            timing[0] = System.nanoTime();
            call(list, "smoothScrollBy", new Class<?>[]{int.class, int.class, int.class, Interpolator.class},
                    0, list.getHeight() * 3 / 4, 450, new LinearInterpolator());
            require(!idle());
            return first;
        });
        int end;
        try {
            waitFor(() -> {
                if (!idle()) return false;
                timing[1] = System.nanoTime();
                return true;
            });
            end = ui(() -> {
                require(settled() && onHome());
                return firstVisible();
            });
            // 给异步帧回调留出排空时间，样本仍按滚动窗口内的预定垂直同步时间筛选。
            SystemClock.sleep(180);
        } finally {
            ui(() -> { window.removeOnFrameMetricsAvailableListener(listener); return null; });
        }
        require(end > start);
        int initial = frames.size();
        synchronized (samples) {
            for (long[] sample : samples) {
                if (sample[0] < timing[0] || sample[0] > timing[1]) continue;
                require(sample[1] > 0 && sample[2] == 0);
                frames.add(sample[1]);
            }
        }
        require(frames.size() - initial >= 3);
        return end - start;
    }

    private boolean idle() throws Exception {
        return Integer.valueOf(0).equals(call(list, "getScrollState", NONE));
    }

    private long openChat(long peer) throws Exception {
        CountDownLatch committed = new CountDownLatch(1);
        long[] elapsed = new long[1];
        Object chat = ui(() -> {
            offline();
            require(settled() && onHome());
            Bundle args = new Bundle();
            args.putLong("user_id", peer);
            Object target = type(UI + "ChatActivity").getConstructor(Bundle.class).newInstance(args);
            long start = System.nanoTime();
            present(target);
            require(call(layout, "getLastFragment", NONE) == target
                    && Long.valueOf(peer).equals(call(target, "getDialogId", NONE)));
            View root = (View) call(target, "getFragmentView", NONE);
            View messages = (View) call(target, "getChatListView", NONE);
            require(root != null && messages != null);
            root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    if (!visible(root) || !messages.isAttachedToWindow()) return true;
                    ViewTreeObserver observer = root.getViewTreeObserver();
                    observer.removeOnPreDrawListener(this);
                    observer.registerFrameCommitCallback(() -> {
                        elapsed[0] = System.nanoTime() - start;
                        committed.countDown();
                    });
                    return true;
                }
            });
            root.invalidate();
            return target;
        });
        require(committed.await(8, TimeUnit.SECONDS) && elapsed[0] > 0);
        waitFor(() -> settled() && call(layout, "getLastFragment", NONE) == chat);
        ui(() -> {
            require(visible((View) call(chat, "getFragmentView", NONE))
                    && Long.valueOf(peer).equals(call(chat, "getDialogId", NONE)));
            call(layout, "closeLastFragment", new Class<?>[]{boolean.class}, true);
            return null;
        });
        waitFor(() -> settled() && onHome() && firstVisible() >= 0);
        return elapsed[0];
    }

    private <T> T ui(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        require(main.post(task));
        return task.get(10, TimeUnit.SECONDS);
    }

    private void waitFor(Callable<Boolean> condition) throws Exception {
        long limit = SystemClock.elapsedRealtime() + 8000;
        while (!ui(condition)) {
            require(SystemClock.elapsedRealtime() < limit);
            SystemClock.sleep(20);
        }
    }

    private Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(name, true, app.getClassLoader());
    }

    private Object create(String name) throws Exception {
        return type(TL + name).getConstructor().newInstance();
    }

    private static void set(Object object, String name, Object value) throws Exception {
        object.getClass().getField(name).set(object, value);
    }

    private static Object call(Object receiver, String name, Class<?>[] signature, Object... args)
            throws Exception {
        Class<?> type = receiver instanceof Class<?> ? (Class<?>) receiver : receiver.getClass();
        Method method = type.getMethod(name, signature);
        method.setAccessible(true);
        return method.invoke(receiver instanceof Class<?> ? null : receiver, args);
    }

    private static String csv(List<Long> values) {
        StringBuilder result = new StringBuilder();
        for (long value : values) {
            require(value > 0);
            if (result.length() > 0) result.append(',');
            result.append(value);
        }
        return result.toString();
    }

    private static void require(boolean ok) {
        if (!ok) throw new IllegalStateException();
    }
}
