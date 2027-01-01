// SPDX-License-Identifier: GPL-2.0-or-later
import java.util.*;
import java.util.function.Consumer;

/** 测试只传合成标记。模拟系统窗口把退出动画和实际移除分开。 */
public class QrProbe {
    // 扫码类

    static final LoginActivity page = new LoginActivity();
    static final ConnectionsManager route = new ConnectionsManager();
    static final List<Request> requests = new ArrayList<>();
    static final ArrayList<Runnable> timers = new ArrayList<>();
    static long delay;
    static int now = 1000;
    static boolean failRender;
    static Bitmap displayed;
    static String notice;

    static AlertDialog click() {
        LinearLayout parent = new LinearLayout(page.activity);
        MgQrLogin.addButton(parent, page, 51);
        parent.button.click.accept(null);
        return (AlertDialog)page.visibleDialog;
    }
    static void update(int account) { MgQrLogin.onUpdate(new TL_update.TL_updateLoginToken(), account); }
    static Request last() { return requests.get(requests.size() - 1); }
    static void stop() throws Exception { MgQrLogin.class.getMethod("stop", LoginActivity.class).invoke(null, page); }
    static void passwordNeeded() { last().reply(null, new TLRPC.TL_error("SESSION_PASSWORD_NEEDED")); }
    static void tick() {
        assert timers.size() == 1;
        assert delay > 0;
        now += (int)(delay / 1000);
        timers.remove(0).run();
    }
    static long clock;
    /** 窗口等待二维码期间的检查，按虚拟时间推进。 */
    static void pass(int seconds) {
        for (int i = 0; i < seconds; i++) {
            clock += 1000;
            for (Runnable r : new ArrayList<>(TextView.watches.keySet())) {
                Long due = TextView.watches.get(r);
                if (due != null && due <= clock) { TextView.watches.remove(r); r.run(); }
            }
        }
    }
    static class android { static class os { static class SystemClock { static long elapsedRealtime() { return clock; } } } static class R { static class id { static final int copy = 1, cut = 2, paste = 3, shareText = 4; } } }
    static class EditText {
        int forwarded;
        public boolean onTextContextMenuItem(int id) { forwarded = id; return true; }
    }
    static class CodeNumberField extends EditText {
        // 验证码菜单
    }
    static boolean queued;
    static TLRPC.TL_auth_authorization repeated() {
        TLRPC.TL_auth_authorization auth = new TLRPC.TL_auth_authorization();
        auth.user.id = 17;
        return auth;
    }
    static void finishScan(AlertDialog dialog) {
        TLRPC.TL_auth_loginTokenSuccess ok = new TLRPC.TL_auth_loginTokenSuccess();
        ok.authorization = repeated();
        last().reply(ok, null);
        dialog.endAnimation();
    }
    static void dump(TLObject request, TLRPC.TL_error error) {
        // 调试过滤
        queued = true;
    }
    public static void main(String[] args) throws Exception {
        if ("wait".equals(args[0])) AccountRoute.ready = false;
        if ("missingPair".equals(args[0])) AccountRoute.pair = null;
        AccountRoute.requireCheck = "restored".equals(args[0]);
        AlertDialog dialog = click();
        switch (args[0]) {
            case "missingPair" -> {
                assert dialog == null && requests.isEmpty() && page.blocked == 1 : "没有登录环境标识不应申请二维码";
            }
            case "unreadableRefresh", "unreadableReply" -> {
                boolean refresh = "unreadableRefresh".equals(args[0]);
                if (refresh) last().reply(new TLRPC.TL_auth_loginToken(now + 30), null);
                AccountRoute.ready = false;
                AccountRoute.pair = null;
                if (refresh) tick();
                else last().reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                assert dialog.exiting && page.blocked == 0;
                dialog.endAnimation();
                assert page.blocked == 1 && page.success == 0 && page.password == 0;
                assert displayed == null && timers.isEmpty() && !last().notifiedServer;
                assert requests.size() == 1;
            }
            case "pairRefresh", "pairMigrate", "pairPassword", "pairReply" -> {
                if ("pairRefresh".equals(args[0])) last().reply(new TLRPC.TL_auth_loginToken(now + 30), null);
                AccountRoute.pair = AccountRoute.OTHER;
                switch (args[0]) {
                    case "pairRefresh" -> tick();
                    case "pairMigrate" -> last().reply(new TLRPC.TL_auth_loginTokenMigrateTo(), null);
                    case "pairPassword" -> passwordNeeded();
                    case "pairReply" -> last().reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                }
                assert dialog.exiting && displayed == null && timers.isEmpty();
                dialog.endAnimation();
                assert route.dc == 0 && requests.size() == 1 && !last().notifiedServer;
                assert page.success == 0 && page.password == 0;
            }
            case "pairAuth", "pairTwoStep" -> {
                boolean password = "pairTwoStep".equals(args[0]);
                if (password) {
                    passwordNeeded();
                    last().reply(new TL_account.Password(), null);
                } else {
                    last().reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                }
                assert dialog.exiting && page.success == 0 && page.password == 0;
                int sent = requests.size();
                switch (args[1]) {
                    case "changed" -> AccountRoute.pair = AccountRoute.OTHER;
                    case "removed" -> {
                        AccountRoute.ready = false;
                        AccountRoute.record = false;
                        AccountRoute.pair = null;
                    }
                    case "otherSlot" -> page.currentAccount = 17;
                    case "waitSame", "waitNew" -> AccountRoute.ready = false;
                }
                dialog.endAnimation();
                assert page.success == 0 && page.password == 0 : "环境未确认时不得交付旧结果";
                if ("waitNew".equals(args[1])) {
                    assert page.blocked == 1 && AccountRoute.hasLogin(51);
                    assert MgQrLogin.active != null && MgQrLogin.active.accepted && MgQrLogin.active.windowClosed;
                }
                page.onPause();
                page.currentAccount = 51;
                AccountRoute.record = true;
                AccountRoute.pair = "waitNew".equals(args[1]) ? AccountRoute.OTHER : new String(AccountRoute.ORIGINAL);
                AccountRoute.ready = true;
                page.onResume();
                page.onResume();
                assert MgQrLogin.active == null : "恢复后仍然保留旧结果";
                assert requests.size() == sent;
                boolean same = "waitSame".equals(args[1]);
                assert page.success == (same && !password ? 1 : 0);
                assert page.password == (same && password ? 1 : 0);
            }
            case "acceptedWait", "passwordWait", "acceptedStop", "acceptedExpired", "acceptedMoved", "acceptedBeforeClose" -> {
                boolean password = "passwordWait".equals(args[0]);
                if (password) {
                    passwordNeeded();
                    last().reply(new TL_account.Password(), null);
                } else {
                    last().reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                }
                assert dialog.exiting && timers.isEmpty();
                AccountRoute.ready = false;
                boolean foreground = "acceptedBeforeClose".equals(args[0]);
                if (!foreground) page.onPause();
                dialog.endAnimation();
                if (!foreground) page.onResume();
                assert page.success == 0 && page.password == 0 : "等待状态不得交付成功或跳到两步验证";
                assert page.blocked > 0 && page.visibleDialog == null;
                int sends = requests.size();
                switch (args[0]) {
                    case "acceptedStop" -> stop();
                    case "acceptedExpired" -> {
                        AccountRoute.record = false;
                        MgQrLogin.resume(page);
                    }
                    case "acceptedMoved" -> {
                        UserConfig.occupied = true;
                        MgQrLogin.resume(page);
                        UserConfig.occupied = false;
                    }
                }
                page.onPause();
                AccountRoute.ready = true;
                page.onResume();
                page.onResume();
                boolean invalid = args[0].matches("accepted(Stop|Expired|Moved)");
                assert page.success == (!password && !invalid ? 1 : 0);
                assert page.password == (password && !invalid ? 1 : 0);
                assert requests.size() == sends;
            }
            case "wait" -> {
                assert dialog == null && requests.isEmpty() && timers.isEmpty();
                assert page.blocked == 1 && AccountRoute.checks > 0;
                AccountRoute.ready = true;
                assert click() != null && requests.size() == 1;
            }
            case "lostQueued" -> {
                Request old = last();
                AccountRoute.ready = false;
                old.reply(null, new TLRPC.TL_error("LOGIN_ENVIRONMENT_UNAVAILABLE"));
                assert dialog.exiting && page.blocked == 0 && notice == null;
                dialog.endAnimation();
                assert page.blocked == 1 && page.visibleDialog == null && notice == null;
                assert requests.size() == 1 && timers.isEmpty() && displayed == null;
                AccountRoute.ready = true;
                assert click() != null && requests.size() == 2;
            }
            case "lostCancel" -> {
                Request old = last();
                AccountRoute.ready = false;
                dialog.dismiss();
                dialog.endAnimation();
                assert old.cancelled && !old.notifiedServer;
                old.reply(new TLRPC.TL_auth_loginToken(now + 30), null);
                assert requests.size() == 1 && displayed == null && timers.isEmpty();
            }
            case "lost", "lostToken", "lostMigrate", "lostPassword" -> {
                Request old = last();
                if ("lost".equals(args[0])) old.reply(new TLRPC.TL_auth_loginToken(now + 30), null);
                AccountRoute.ready = false;
                switch (args[0]) {
                    case "lost" -> tick();
                    case "lostToken" -> old.reply(new TLRPC.TL_auth_loginToken(now + 30), null);
                    case "lostMigrate" -> old.reply(new TLRPC.TL_auth_loginTokenMigrateTo(), null);
                    case "lostPassword" -> passwordNeeded();
                }
                assert page.blocked == 0 && dialog.exiting;
                assert requests.size() == 1 && timers.isEmpty() && displayed == null && route.dc == 0;
                dialog.endAnimation();
                assert page.blocked == 1 && page.visibleDialog == null;
                update(51);
                assert requests.size() == 1;
            }
            case "restored" -> {
                assert AccountRoute.firstChecked : "首次申请扫码前没有核对环境";
                String saved = last().environment;
                page.onPause();
                dialog.endAnimation();
                assert last().cancelled;
                AccountRoute.firstChecked = false;
                page.onResume();
                assert click() != null;
                assert AccountRoute.firstChecked && requests.size() == 2;
                assert saved.equals(last().environment) && saved.equals("51/pinned-A/model-A");
                assert AccountRoute.saved.get(17).equals("17/pinned-B/model-B");
            }
            case "environment" -> {
                Request old = last();
                old.reply(new TLRPC.TL_auth_loginToken(now + 35), null);
                assert displayed != null && timers.size() == 1;
                Runnable staleTick = timers.get(0);
                assert dialog.neutral != null : "扫码弹窗缺少登录环境入口";
                dialog.neutral.accept(dialog, -2);
                dialog.dismiss();
                assert page.settings == 0 && displayed == null && timers.isEmpty();
                update(51);
                staleTick.run();
                assert requests.size() == 1;
                dialog.endAnimation();
                assert page.settings == 1 && page.visibleDialog == null;
                page.onPause();
                page.onResume();
                dialog = click();
                assert requests.size() == 2 && last() != old;
                Request pending = last();
                dialog.neutral.accept(dialog, -2);
                dialog.dismiss();
                assert pending.cancelled && page.settings == 1;
                dialog.endAnimation();
                assert page.settings == 2;
                dialog = click();
                pending.reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                staleTick.run();
                assert page.success == 0 && requests.size() == 3 && displayed == null;
                last().reply(new TLRPC.TL_auth_loginToken(now + 40), null);
                assert displayed != null && timers.size() == 1;
                dialog.neutral.accept(dialog, -2);
                stop();
                dialog.endAnimation();
                assert page.settings == 2 && timers.isEmpty();
            }
            case "privacy" -> {
                CodeNumberField digit = new CodeNumberField();
                digit.onTextContextMenuItem(android.R.id.copy);
                assert digit.forwarded == 0 : "系统复制了验证码";
                digit.onTextContextMenuItem(android.R.id.cut);
                assert digit.forwarded == 0 : "系统剪切了验证码";
                digit.onTextContextMenuItem(android.R.id.shareText);
                assert digit.forwarded == 0 : "系统分享了验证码";
                assert digit.onTextContextMenuItem(android.R.id.paste) && digit.forwarded == android.R.id.paste;
                for (TLObject request : List.of(new TLRPC.TL_auth_exportLoginToken(),
                        new TLRPC.TL_auth_importLoginToken(), new TLRPC.TL_auth_signIn(),
                        new TL_account.getPassword(), new TL_account.verifyEmail(), new TL_account.sendVerifyEmailCode())) {
                    dump(request, null);
                    dump(request, new TLRPC.TL_error("SYNTHETIC"));
                    assert !queued : request.getClass();
                }
                dump(new TLObject(), null);
                assert queued;
            }
            case "entry" -> {
                assert page.starts == 1 : "按钮没有先退出旧流程";
                assert dialog.secureAtShow : "显示之前未禁止截屏";
                assert click() == dialog && requests.size() == 1;
                dialog.dismiss();
                dialog.endAnimation();
                page.parentLayout.transition = true;
                assert click() == null && requests.size() == 1;
                assert notice != null;
                page.parentLayout.transition = false;
                Dialog.refuseShow = true;
                assert click() == null && requests.size() == 1 : "未显示的窗口阻止了后续扫码";
                Dialog.refuseShow = false;
                assert click() != null && requests.size() == 2;
            }
            case "cancel" -> {
                Request pending = last();
                dialog.dismiss();
                assert pending.cancelled : "开始退出时未撤销请求";
                pending.reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                dialog.endAnimation();
                update(51);
                assert requests.size() == 1 && page.success == 0;
                dialog = click();
                last().reply(new TLRPC.TL_auth_loginToken(1020), null);
                assert displayed != null && !timers.isEmpty();
                dialog.dismiss();
                assert displayed == null && timers.isEmpty();
                dialog.endAnimation();
            }
            case "offlineWait" -> {
                route.state = ConnectionsManager.ConnectionStateWaitingForNetwork;
                pass(60);
                assert TextView.shown.contains("没有网络") || TextView.shown.contains("offline") : "断网时没有说明";
                assert requests.size() == 1 : "断网时重复请求";
                route.state = ConnectionsManager.ConnectionStateConnected;
                Request old = last();
                pass(12);
                assert requests.size() == 2 && old.cancelled : "联网后没有重新获取";
                old.reply(new TLRPC.TL_auth_loginToken(now + 30), null);
                assert displayed == null : "旧请求的迟到回包覆盖了新请求";
                last().reply(new TLRPC.TL_auth_loginToken(now + 30), null);
                assert displayed != null && TextView.watches.isEmpty();
                pass(60);
                assert requests.size() == 2 : "取到后仍在重试";
            }
            case "slowWait" -> {
                route.state = 1;
                pass(6);
                String early = TextView.shown;
                pass(6);
                assert !TextView.shown.equals(early) && requests.size() == 1 : "长时间没有回包却不说明";
                route.state = ConnectionsManager.ConnectionStateConnected;
                pass(3);
                last().reply(new TLRPC.TL_auth_loginToken(now + 30), null);
                assert displayed != null && requests.size() == 1 : "正常续上时不应重发";
                timers.clear();
                update(51);
                pass(29);
                assert requests.size() == 2;
                pass(4);
                assert requests.size() == 3 : "已连接但半分钟没有回包时没有重试";
                dialog.dismiss();
                assert last().cancelled && TextView.watches.isEmpty() : "关闭后仍在检查";
                pass(60);
                assert requests.size() == 3;
                dialog.endAnimation();
            }
            case "refresh" -> {
                last().reply(new TLRPC.TL_auth_loginToken(now - 1), null);
                assert displayed == null : "不能显示已过期二维码";
                tick();
                assert requests.size() == 2;
                last().reply(new TLRPC.TL_auth_loginToken(now + 3), null);
                assert displayed != null && delay <= 3000;
                tick();
                assert requests.size() == 3 && displayed == null;
                last().reply(new TLRPC.TL_auth_loginToken(now + 25), null);
                assert displayed != null;
                update(0);
                assert requests.size() == 3;
                update(51);
                assert timers.isEmpty() && requests.size() == 4;
            }
            case "migrate" -> {
                assert last().body instanceof TLRPC.TL_auth_exportLoginToken;
                assert ((TLRPC.TL_auth_exportLoginToken)last().body).except_ids.isEmpty() : "上传了本机账号编号";
                last().reply(new TLRPC.TL_auth_loginTokenMigrateTo(), null);
                assert route.dc == 3 && last().body instanceof TLRPC.TL_auth_importLoginToken;
                assert Arrays.equals(((TLRPC.TL_auth_importLoginToken)last().body).token, new byte[]{4});
                last().reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                assert page.success == 0 && dialog.exiting : "动画未完成就登录";
                update(51);
                dialog.endAnimation();
                assert page.success == 1 && requests.size() == 2;
            }
            case "password" -> {
                passwordNeeded();
                assert last().body instanceof TL_account.getPassword && dialog.isShowing();
                update(51);
                assert requests.size() == 2;
                dialog.dismiss();
                assert last().cancelled;
                last().reply(new TL_account.Password(), null);
                dialog.endAnimation();
                assert page.password == 0;
                dialog = click();
                passwordNeeded();
                last().reply(new TL_account.Password(), null);
                assert page.password == 0 && dialog.exiting;
                dialog.endAnimation();
                assert page.password == 1 && page.success == 0;
            }
            case "stop" -> {
                last().reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                assert page.success == 0;
                stop();
                dialog.endAnimation();
                assert page.success == 0;
                dialog = click();
                Request old = last();
                stop();
                dialog.endAnimation();
                click();
                old.reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                assert old.cancelled && page.success == 0 && !last().cancelled;
                last().reply(new TLRPC.TL_auth_loginToken(1010), null);
                page.isFinished = true;
                tick();
                assert requests.size() == 3 && displayed == null;
            }
            case "background" -> {
                last().reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                page.onPause();
                dialog.endAnimation();
                assert page.success == 0;
                page.onResume();
                page.onResume();
                assert page.success == 1 : "后台丢失成功或重复交付";
                dialog = click();
                last().reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                page.onPause();
                page.onResume();
                assert page.success == 1;
                dialog.endAnimation();
                assert page.success == 2;
            }
            case "abandon" -> {
                Request pending = last();
                page.onPause();
                assert pending.cancelled;
                pending.reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                dialog.endAnimation();
                page.onResume();
                dialog = click();
                last().reply(new TLRPC.TL_auth_loginTokenSuccess(), null);
                page.onPause();
                dialog.endAnimation();
                stop();
                page.onResume();
                assert page.success == 0;
            }
            case "duplicate", "logout", "relock", "exitLock" -> {
                finishScan(dialog);
                assert page.success == 0 && route.cleanups == 1 && page.clears == 1 : "重复写入登录槽";
                AlertDialog prompt = (AlertDialog)page.visibleDialog;
                assert prompt != null && prompt.positive != null && prompt.isShowing();
                page.onAuthSuccess(new TLRPC.TL_auth_authorization());
                assert page.success == 0 && route.cleanups == 1 && page.clears == 1 : "重复弹窗中回写登录数据";
                if ("logout".equals(args[0])) UserConfig.original = false;
                if ("relock".equals(args[0])) HiddenAccountHelper.locked = true;
                prompt.positive.accept(prompt, 1);
                prompt.dismiss();
                assert page.activity.switched == -1 : "弹窗关闭前切号";
                if ("exitLock".equals(args[0])) HiddenAccountHelper.locked = true;
                prompt.endAnimation();
                assert page.activity.switched == ("duplicate".equals(args[0]) ? 17 : -1);
            }
            case "locked" -> {
                passwordNeeded();
                last().reply(new TL_account.Password(), null);
                page.onPause();
                dialog.endAnimation();
                assert page.password == 0;
                page.onResume();
                assert page.password == 1;
                HiddenAccountHelper.locked = true;
                page.onAuthSuccess(repeated());
                assert page.success == 0 && route.cleanups == 1 : "两步验证后仍重复写入";
                AlertDialog prompt = (AlertDialog)page.visibleDialog;
                assert prompt != null && prompt.positive == null;
                prompt.dismiss();
                prompt.endAnimation();
                assert page.activity.switched == -1 && page.isFinished;
            }
            case "backend" -> {
                route.test = true;
                finishScan(dialog);
                assert page.success == 1 && route.cleanups == 0;
                route.test = false;
                UserConfig.occupied = true;
                page.onAuthSuccess(repeated());
                assert route.cleanups == 0 && page.success == 1 : "迟到回包覆盖了激活账号";
                assert page.clears == 0 : "迟到回包清除其他登录资料";
                UserConfig.occupied = false;
                page.loginSlot = null;
                page.onAuthSuccess(repeated());
                assert route.cleanups == 0 && page.clears == 0 && page.success == 1;
            }
            case "error" -> {
                failRender = true;
                last().reply(new TLRPC.TL_auth_loginToken(1030), null);
                assert timers.isEmpty() && notice == null;
                dialog.endAnimation();
                assert notice != null && !notice.contains("tg://");
                notice = null;
                dialog = click();
                last().reply(null, new TLRPC.TL_error("FLOOD_WAIT_27"));
                dialog.endAnimation();
                assert page.wait == 27 && notice.contains("27");
                assert click() == null && requests.size() == 2;
            }
            default -> throw new AssertionError(args[0]);
        }
    }

    static class Base {
        boolean paused;
        void onPause() { paused = true; }
        void onResume() { paused = false; }
    }
    static class LoginActivity extends Base {
        static final int VIEW_PASSWORD = 8;
        static final int MODE_LOGIN = 0;
        int currentAccount = 51, activityMode, clears;
        UserConfig loginSlot = UserConfig.getInstance(51);
        boolean duplicateLogin;
        LaunchActivity activity = new LaunchActivity();
        Dialog visibleDialog;
        Layout parentLayout = new Layout();
        List<Sheet> sheetsStack;
        int starts, success, password, wait;
        int settings;
        int blocked;
        boolean loginNetworkReady() { return AccountRoute.loginReady(currentAccount); }
        void showLoginEnvironmentRequired() {
            assert visibleDialog == null && timers.isEmpty();
            blocked++;
        }
        void openLoginEnvironment(boolean reopen) {
            assert reopen && visibleDialog == null && displayed == null && timers.isEmpty();
            settings++;
        }
        boolean isFinished;
        boolean isPaused() { return paused; }
        public void onPause() {
            // 生命周期Pause
        }
        public void onResume() {
            // 生命周期Resume
        }
        void finishFragment() { isFinished = true; }
        void clearCurrentState() { clears++; }
        void discardDuplicateLogin() { duplicateLogin = true; clearCurrentState(); }
        Activity getParentActivity() { return activity; }
        int getCurrentAccount() { return currentAccount; }
        Dialog getVisibleDialog() { return visibleDialog; }
        void setVisibleDialog(Dialog dialog) { visibleDialog = dialog; }
        void onDialogDismiss(Dialog dialog) {}
        // 宿主挂接
        void startQrLogin() {
            starts++;
            try { MgQrLogin.class.getMethod("show", LoginActivity.class, int.class).invoke(null, this, 51); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }
        int rememberLoginWait(String error) {
            if ("FLOOD_WAIT_27".equals(error)) wait = 27;
            return wait;
        }
        boolean deferLoginAuthorization(TLRPC.TL_auth_authorization res, boolean afterSignup) { return false; }
        void onAuthSuccess(TLRPC.TL_auth_authorization res) {
            boolean afterSignup = false;
            // 写槽前查重
            success++;
        }
        void setPage(int p, boolean animated, Bundle b, boolean back) {
            assert p == VIEW_PASSWORD && b.present;
            password++;
        }
    }
    static class Layout {
        boolean transition;
        boolean isTransitionAnimationInProgress() { return transition; }
        boolean isSwipeInProgress() { return false; }
        boolean checkTransitionAnimation() { return false; }
    }
    interface Sheet { boolean isShown(); boolean showDialog(Dialog d); }
    static class Dialog {
        static boolean refuseShow;
        interface OnDismissListener { void onDismiss(Dialog d); }
        OnDismissListener listener;
        boolean showing, secureAtShow;
        Window window = new Window();
        Window getWindow() { return window; }
        void setCanceledOnTouchOutside(boolean enabled) {}
        void setOnDismissListener(OnDismissListener listener) { this.listener = listener; }
        void show() { showing = !refuseShow; secureAtShow = window.secure; }
        boolean isShowing() { return showing; }
        void dismiss() { if (!showing) return; showing = false; if (listener != null) listener.onDismiss(this); }
    }
    static class AlertDialog extends Dialog {
        java.util.function.BiConsumer<Dialog, Integer> positive;
        java.util.function.BiConsumer<Dialog, Integer> neutral;
        Utilities.Callback<Runnable> overridenDissmissListener;
        OnDismissListener onDismissListener;
        Dialog cancelDialog;
        Runnable exitTimeout, showRunnable;
        boolean exiting, exitAnimationEnded, exitKeyboardHidden;
        boolean startExitAnimation() { return exiting = showing; }
        void releaseBlurSnapshot() {}
        void endAnimation() {
            assert exiting;
            exitAnimationEnded = exitKeyboardHidden = true;
            finishExitIfDone();
            assert !showing;
        }
        // 宿主关闭
        static class Builder {
            AlertDialog dialog = new AlertDialog();
            Builder(Activity a) {}
            Builder setTitle(String title) { return this; }
            Builder setMessage(String text) { return this; }
            Builder setNeutralButton(String text, java.util.function.BiConsumer<Dialog, Integer> listener) {
                dialog.neutral = listener;
                return this;
            }
            Builder setPositiveButton(String label, java.util.function.BiConsumer<Dialog, Integer> listener) {
                dialog.positive = listener;
                return this;
            }
            Builder setView(Object view) { return this; }
            Builder setNegativeButton(String label, Object l) { return this; }
            Builder setOnPreDismissListener(OnDismissListener l) { dialog.onDismissListener = l; return this; }
            AlertDialog create() { return dialog; }
        }
    }
    static class WindowManager { static class LayoutParams { static final int FLAG_SECURE = 8192; } }
    static class Window {
        boolean secure;
        void addFlags(int flags) { secure = (flags & WindowManager.LayoutParams.FLAG_SECURE) != 0; }
    }
    static class AndroidUtilities {
        static void runOnUIThread(Runnable r) { r.run(); }
        static void runOnUIThread(Runnable r, long ms) { delay = ms; timers.add(r); }
        static void cancelRunOnUIThread(Runnable r) { timers.remove(r); }
    }
    static class NotificationCenter {
        static int emojiLoaded;
        static NotificationCenter getGlobalInstance() { return new NotificationCenter(); }
        void removeObserver(Object observer, int id) {}
    }

    interface Delegate { void accept(TLObject response, TLRPC.TL_error error); }
    static class Request {
        String environment = AccountRoute.saved.get(51);
        TLObject body;
        Delegate callback;
        boolean cancelled, notifiedServer;
        Request(TLObject b, Delegate c) { body = b; callback = c; }
        void reply(TLObject r, TLRPC.TL_error e) { callback.accept(r, e); }
    }
    static class AccountRoute {
        static final String ORIGINAL = "a".repeat(32), OTHER = "b".repeat(32);
        static String pair = ORIGINAL;
        static String loginToken(int slot) { assert slot == 51; return pair; }
        static boolean record = true;
        static boolean hasLogin(int slot) { return record && slot == 51; }
        static boolean ready = true, firstChecked, requireCheck;
        static int checks;
        static final Map<Integer,String> saved = Map.of(51,"51/pinned-A/model-A",17,"17/pinned-B/model-B");
        static boolean loginReady(int slot) {
            assert slot == 51;
            checks++;
            firstChecked = true;
            return ready;
        }
    }
    static class ConnectionsManager {
        static final int ConnectionStateConnected = 3, ConnectionStateUpdating = 5, ConnectionStateWaitingForNetwork = 2;
        int state = ConnectionStateConnected;
        int getConnectionState() { return state; }
        int dc;
        static final int RequestFlagFailOnServerErrors = 2, RequestFlagWithoutLogin = 8, RequestFlagDoNotWaitFloodWait = 1024;
        static final ConnectionsManager original = new ConnectionsManager();
        int cleanups;
        boolean test;
        static ConnectionsManager getInstance(int slot) {
            if (slot == 51 && !AccountRoute.ready) throw new AssertionError("等待状态访问了连接");
            if (slot == 51 && AccountRoute.requireCheck)
                assert AccountRoute.firstChecked : "先取了连接才核对恢复环境";
            assert slot == 51 || slot == 17 : "访问无关账号";
            return slot == 51 ? route : original;
        }
        boolean isTestBackend() { return test; }
        void cleanup(boolean keys) { assert keys && this == route && !UserConfig.occupied; cleanups++; }
        int getCurrentTime() { return now; }
        void setDefaultDatacenterId(int id) { dc = id; }
        int sendRequest(TLObject b, Delegate c, int flags) {
            assert this == route : "请求跨账号";
            assert AccountRoute.ready : "登录环境不可用时仍发请求";
            assert (flags & RequestFlagWithoutLogin) != 0;
            requests.add(new Request(b, c));
            return requests.size();
        }
        void cancelRequest(int id, boolean server) {
            Request old = requests.get(id - 1);
            old.cancelled = true;
            old.notifiedServer = server;
        }
    }
    static class UserConfig {
        static boolean occupied, original = true;
        static int selectedAccount = 4;
        static int MAX_ACCOUNT_COUNT = 52;
        int slot;
        static final Map<Integer, UserConfig> slots = new HashMap<>();
        static UserConfig getInstance(int slot) { return slots.computeIfAbsent(slot, key -> {
            UserConfig u = new UserConfig(); u.slot = key; return u;
        }); }
        boolean isClientActivated() { return slot == 17 && original || slot == 51 && occupied; }
        boolean hasLoginScreen() { return slot == 51; }
        long getClientUserId() { return slot; }
    }
    static class HiddenAccountHelper {
        static boolean locked;
        static boolean isVisibleActivatedAccount(int slot) { return !locked && UserConfig.getInstance(slot).isClientActivated(); }
        static boolean isUnlockedHiddenAccount(int slot) { return false; }
    }
    static class TLObject {}
    static class TLRPC {
        static class Update extends TLObject {}
        static class TL_error { String text; TL_error(String t) { text = t; } }
        static class TL_auth_exportLoginToken extends TLObject {
            int api_id; String api_hash;
            ArrayList<Long> except_ids = new ArrayList<>();
        }
        static class TL_auth_loginToken extends TLObject {
            int expires;
            byte[] token = {1};
            TL_auth_loginToken(int exp) { expires = exp; }
        }
        static class TL_auth_loginTokenMigrateTo extends TLObject { int dc_id = 3; byte[] token = {4}; }
        static class TL_auth_importLoginToken extends TLObject { byte[] token; }
        static class TL_auth_loginTokenSuccess extends TLObject { auth_Authorization authorization = new TL_auth_authorization(); }
        static class TL_auth_signIn extends TLObject {}
        static class auth_Authorization extends TLObject {}
        static class User { long id = 88; }
        static class TL_auth_authorization extends auth_Authorization { User user = new User(); }
    }
    static class TL_update { static class TL_updateLoginToken extends TLRPC.Update {} }
    static class TL_account {
        static class verifyEmail extends TLObject {}
        static class sendVerifyEmailCode extends TLObject {}
        static class getPassword extends TLObject {}
        static class Password extends TLObject {
            int getObjectSize() { return 1; }
            void serializeToStream(SerializedData s) {}
        }
    }
    static class TwoStepVerificationActivity { static boolean canHandleCurrentPassword(Object p, boolean v) { return true; } }
    static class Bundle { boolean present; void putString(String k, String v) { present = k.equals("password"); } }
    static class SerializedData { SerializedData(int size) {} byte[] toByteArray() { return new byte[]{0}; } }
    static class Utilities { interface Callback<T> { void run(T value); } static String bytesToHex(byte[] b) { return ""; } }
    static class BuildVars { static int APP_ID; static String APP_HASH; }
    static class BulletinFactory {
        static BulletinFactory of(LoginActivity f) { return new BulletinFactory(); }
        BulletinFactory createErrorBulletin(String text) { notice = text; return this; }
        void show() {}
        void showForError(Object error) { throw new AssertionError("直接展示服务端错误"); }
    }
    static class AlertsCreator { static void showUpdateAppAlert(Activity a, String m, boolean yes) {} }
    static class FileLog { static void e(Exception e) { throw new AssertionError("异常不应写入日志"); } }
    static class Base64 {
        static int URL_SAFE, NO_WRAP, NO_PADDING;
        static String encodeToString(byte[] value, int flags) { return "synthetic"; }
    }
    static class TelegramQRCodeWriter {
        Bitmap encode(String link, int w, int h, Object hints, Bitmap reuse) throws Exception {
            if (failRender) throw new Exception();
            return new Bitmap();
        }
    }
    static class Bitmap {}
    enum EncodeHintType { ERROR_CORRECTION, MARGIN }
    enum ErrorCorrectionLevel { M }
    static class Activity { boolean isFinishing() { return false; } boolean isDestroyed() { return false; } }
    static class LaunchActivity extends Activity {
        int switched = -1;
        void switchToAccount(int slot, boolean removeAll) {
            assert slot == 17 && UserConfig.original && !HiddenAccountHelper.locked;
            switched = slot;
        }
    }
    static class TextView {
        static final Map<Runnable, Long> watches = new LinkedHashMap<>();
        static String shown;
        Consumer<Object> click;
        boolean postDelayed(Runnable r, long ms) { watches.put(r, clock + ms); return true; }
        boolean removeCallbacks(Runnable r) { watches.remove(r); return true; }
        TextView(Activity a) {}
        void setOnClickListener(Consumer<Object> l) { click = l; }
        void setText(String s) { shown = s; }
        void setTextSize(int unit, int size) {}
        void setTextColor(int color) {}
        void setPadding(int... p) {}
        void setGravity(int g) {}
    }
    static class ImageView {
        enum ScaleType { FIT_CENTER }
        ImageView(Activity a) {}
        void setScaleType(ScaleType type) {}
        void setImageBitmap(Bitmap b) { displayed = b; }
    }
    static class LinearLayout {
        static int VERTICAL;
        TextView button;
        Activity activity;
        LinearLayout(Activity a) { activity = a; }
        Activity getContext() { return activity; }
        void setOrientation(int dir) {}
        void addView(Object view, Object params) { if (view instanceof TextView t) button = t; }
    }
    static class Theme { static int key_windowBackgroundWhiteGrayText = 0, key_windowBackgroundWhiteBlueText4, key_dialogTextBlack; static int getColor(int id) { return id; } }
    static class LayoutHelper { static int WRAP_CONTENT, MATCH_PARENT; static Object createLinear(int... args) { return null; } }
    static class TypedValue { static int COMPLEX_UNIT_DIP; }
    static class Gravity { static int CENTER_HORIZONTAL, CENTER; }
    static class R { static class string { static int MercurygramQrLogin, MercurygramQrLoginInfo, IllgramUiCancel, IllgramUiUpdateAppAlert, AppName, AccountSwitch, AccountAlreadyLoggedIn, OK; } }
    static class UiText { static String pick(String zh, String en) { return zh; } }
    static String getString(int id) { return ""; }
    static int dp(int n) { return n; }
}
