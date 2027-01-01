# SPDX-License-Identifier: GPL-2.0-or-later
"""编译并执行登录宿主的存取、迁移与页面回退代码，偏好与账号完全在内存中合成。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def section(text, start, end):
    left = text.index(start)
    return text[left:text.index(end, left)]


class LoginStatePrivacy(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        login, = patched_sources("TMessagesProj/src/main/java/org/telegram/ui/LoginActivity.java")
        fields = section(login, "public final static int AUTH_TYPE_MESSAGE", "public final static int COUNTRY_STATE")
        fields += section(login, "private enum LoginAction", "private void releaseLoginVerification(")
        read = login.index("private static boolean isLoginSecretKey(")
        storage = login[read:login.index("    @Override", login.index("private void putBundleToEditor("))]
        storage += section(login, "private boolean loginAbandoned;", "private static boolean isLoginSecretKey(")
        save = section(login, "public void saveSelfArgs(Bundle outState)", "private void needFinishActivity(")
        source = JAVA.replace("/*页面编号*/", fields).replace("/*存取*/", storage).replace("/*保存*/", save)
        temp = tempfile.TemporaryDirectory(prefix="login-state-")
        cls.addClassCleanup(temp.cleanup)
        cls.root = Path(temp.name)
        cls.jdk = jdk_bin()
        probe = cls.root / "LoginActivity.java"
        probe.write_text(source, encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", cls.root, "-d", cls.root, probe], check=True, timeout=25)

    def run_case(self, case):
        run = subprocess.run([self.jdk / "java", "-ea", "-cp", self.root, "LoginActivity", case],
                             capture_output=True, text=True, timeout=10)
        self.assertEqual(0, run.returncode, run.stderr)

    def test_save_filters_codes_and_passwords_before_editor(self):
        self.run_case("save")

    def test_cleanup_only_legacy_secrets_in_requested_slot(self):
        self.run_case("cleanup")

    def test_sensitive_pages_fall_back_without_dropping_state(self):
        self.run_case("restore")

    def test_invalid_and_unreadable_state_cannot_wipe_other_accounts(self):
        self.run_case("errors")

    def test_all_verification_pages_expire_at_24_hours(self):
        self.run_case("expiry")

    def test_old_timestamps_and_missing_issue_date(self):
        self.run_case("legacy")

    def test_action_deadlines_survive_restart_per_slot(self):
        self.run_case("wait")

    def test_only_current_verification_page_and_its_prerequisites_saved(self):
        self.run_case("current")

    def test_abandon_one_login_preserves_other_slots(self):
        self.run_case("abandon")

    def test_expiry_notifies_only_inactive_slot_once(self):
        self.run_case("expiredRoute")

    def test_saved_progress_is_paired_with_current_slot(self):
        self.run_case("pairSave")

    def test_different_or_missing_environment_never_restores_old_progress(self):
        self.run_case("pairRestore")

    def test_unpaired_state_cannot_erase_a_new_environment(self):
        self.run_case("pairExpired")

    def test_missing_token_does_not_overwrite_saved_pair(self):
        self.run_case("pairMissing")


JAVA = r"""
import java.util.*;

class Bundle extends LinkedHashMap<String, Object> {
    void putString(String key, String value) { put(key, value); }
    void putInt(String key, int value) { put(key, value); }
    void putBoolean(String key, boolean value) { put(key, value); }
    void putBundle(String key, Bundle value) { put(key, value); }
    boolean getBoolean(String key) { return Boolean.TRUE.equals(get(key)); }
    Bundle getBundle(String key) { return get(key) instanceof Bundle b ? b : null; }
    int getInt(String key, int other) { return get(key) instanceof Integer i ? i : other; }
    int getInt(String key) { return getInt(key, 0); }
    String getString(String key) { return get(key) instanceof String s ? s : null; }
}
class SharedPreferences {
    final Map<String, Object> values = new LinkedHashMap<>();
    final Set<String> writes = new HashSet<>();
    int clears, commits;
    final List<Set<String>> batches = new ArrayList<>();
    boolean unreadable;
    boolean contains(String key) { return values.containsKey(key); }
    String getString(String key, String fallback) {
        return values.containsKey(key) ? (String) values.get(key) : fallback;
    }
    Map<String, ?> getAll() {
        if (unreadable) throw new IllegalStateException("合成读取失败");
        return new LinkedHashMap<>(values);
    }
    Editor edit() { return new Editor(); }
    class Editor {
        boolean clear;
        final Map<String, Object> changes = new LinkedHashMap<>();
        Editor clear() { clear = true; clears++; return this; }
        Editor remove(String key) { changes.put(key, null); return this; }
        Editor write(String key, Object value) {
            writes.add(key);
            changes.put(key, value);
            return this;
        }
        Editor putString(String key, String value) { return write(key, value); }
        Editor putInt(String key, int value) { return write(key, value); }
        Editor putBoolean(String key, boolean value) { return write(key, value); }
        boolean commit() {
            commits++;
            batches.add(Set.copyOf(changes.keySet()));
            if (clear) values.clear();
            changes.forEach((k,v) -> { if (v == null) values.remove(k); else values.put(k, v); });
            return true;
        }
        void apply() { commit(); }
    }
}
class Context {
    static final int MODE_PRIVATE = 0;
    final Map<String, SharedPreferences> stores = new HashMap<>();
    SharedPreferences getSharedPreferences(String name, int mode) {
        assert mode == MODE_PRIVATE;
        return stores.computeIfAbsent(name, k -> new SharedPreferences());
    }
}
class ApplicationLoader { static Context applicationContext = new Context(); }
class FileLog { static void e(Object ignored) {} }
class TextUtils {
    static boolean isEmpty(CharSequence s) { return s == null || s.length() == 0; }
    static boolean equals(CharSequence x, CharSequence y) { return Objects.equals(x,y); }
}
class SystemClock {
    static long monotonic = 1000000;
    static long elapsedRealtime() { return monotonic; }
}
class UserConfig {
    static final Map<Integer, UserConfig> slots = new HashMap<>();
    static UserConfig getInstance(int id) { return slots.computeIfAbsent(id, n -> new UserConfig()); }
    boolean active;
    boolean isClientActivated() { return active; }
    boolean hasLoginScreen() { return true; }
}
class AccountRoute {
    // 此探针只模拟验证码时间，环境到期由 LoginRecoveryTest 运行真实路由验证。
    static boolean expireLoginIfDue(int slot, boolean adding, Object saved) { return false; }
    static final Map<Integer,String> tokens = new HashMap<>();
    static String loginToken(int slot) { return tokens.getOrDefault(slot, String.format("%032x", slot + 1)); }
    static final List<Integer> abandoned = new ArrayList<>();
    static void abandonLogin(int slot, boolean codeExpired) {
        assert codeExpired : "验证码过期入口未标明原因";
        abandonLogin(slot);
    }
    static void abandonLogin(int slot) {
        assert !UserConfig.getInstance(slot).isClientActivated() : "不能放弃已登录账号";
        abandoned.add(slot);
    }
}
interface SlideView { void saveStateParams(Bundle bundle); }
public class LoginActivity {
    static class System {
        static long now = 2000000000000L;
        static long currentTimeMillis() { return now; }
    }
    /*页面编号*/
    int activityMode = MODE_LOGIN, currentViewNum = VIEW_CODE_EMAIL, currentAccount;
    boolean duplicateLogin, isFinished, newAccount, syncContacts = true;
    long loginStopRevision;
    Object pendingAuthorization;
    static class MgQrLogin { static void stop(LoginActivity login) {} }
    UserConfig loginSlot;
    SlideView[] views = new SlideView[VIEW_PAY + 1];
    /*存取*/
    /*保存*/

    static final List<String> sensitive = List.of("smsview_code_1", "smsview_code_2", "smsview_code_11",
        "smsview_code_17", "catchedPhone", "passview_code", "emailcode_code", "recoveryview_code",
        "passview_params_|_code", "passview_params_|_password", "recoveryview_params_|_phoneCode",
        "recoveryview_params1_|_emailCode", "recoveryview_params2_|_new_password", "resetview_params_|_code",
        "registerview_params_|_code", "nested_|_passview_code");
    static final Map<String, Object> safe = Map.of("phoneview_code", "region", "phoneview_phone", "number",
        "smsview_params_2_|_phoneHash", "opaque", "emailcode_params_|_loginAvailable", "2000000022000",
        "emailcode_params_|_loginNext", "SMS", "time", 22000, "open", 123, "syncContacts", 1,
        "registerview_first", "sample", "emailcode_params_|_setup", true);
    static SharedPreferences pref(String key) {
        return ApplicationLoader.applicationContext.getSharedPreferences(key, Context.MODE_PRIVATE);
    }
    static void put(Bundle bundle, String key, Object value) {
        int split = key.indexOf("_|_");
        if (split < 0) bundle.put(key, value);
        else {
            String prefix = key.substring(0, split);
            Bundle inner = (Bundle) bundle.computeIfAbsent(prefix, k -> new Bundle());
            put(inner, key.substring(split + 3), value);
        }
    }
    static Object get(Bundle bundle, String key) {
        int split = key.indexOf("_|_");
        if (split < 0) return bundle.get(key);
        Bundle inner = bundle.getBundle(key.substring(0, split));
        return inner == null ? null : get(inner, key.substring(split + 3));
    }
    static void checkSafe(Bundle restored) {
        assert restored != null;
        safe.forEach((key, value) -> { assert value.equals(get(restored, key)) : "误删非敏感字段 " + key; });
        for (String key : sensitive) assert get(restored, key) == null : "恢复了旧敏感字段 " + key;
    }
    static String prefix(int page) {
        return switch (page) {
            case VIEW_ADD_EMAIL -> "emailsetup_params";
            case VIEW_CODE_EMAIL, VIEW_CODE_EMAIL_SETUP -> "emailcode_params";
            case VIEW_CODE_WORD, VIEW_CODE_PHRASE -> "recoveryview_word" + page;
            case VIEW_REGISTER -> "registerview_params";
            case VIEW_RESET_WAIT -> "resetview_params";
            default -> "smsview_params_" + page;
        };
    }
    static void seed(SharedPreferences store, int page, long age) {
        Map<String,Object> values = store.values;
        values.put("currentViewNum", page);
        values.put("phoneview_code", "region");
        values.put("phoneview_phone", "number");
        String k = prefix(page) + "_|_";
        values.put(k + "phoneFormated", "synthetic");
        values.put(k + "phoneHash", "opaque");
        values.put(k + "length", 6);
        values.put(k + "emailPattern", "a***@example.invalid");
        values.put(k + "timeout", 30000);
        if (page == VIEW_CODE_EMAIL_SETUP) {
            values.put(k + "email", "a@example.invalid");
            values.put(k + "setup", true);
        }
        values.put(k + "loginIssuedAt", Long.toString(System.now - age));
        values.put(k + "loginAvailable", Long.toString(System.now - age + 30000L));
        values.put(k + "loginNext", "SMS");
    }
    static void save(boolean adding, int slot) {
        LoginActivity page = new LoginActivity();
        page.newAccount = adding;
        page.currentAccount = slot;
        page.loginSlot = UserConfig.getInstance(slot);
        page.loginSessionToken = AccountRoute.loginToken(slot);
        Bundle source = new Bundle();
        safe.forEach((key, value) -> put(source, key, value));
        SharedPreferences sample = new SharedPreferences();
        seed(sample, VIEW_CODE_EMAIL, 8000);
        sample.values.forEach((key, value) -> put(source, key, value));
        for (String key : sensitive) put(source, key, "synthetic-secret");
        put(source, "outer_|_inner_|_new_password", "synthetic-secret");
        page.views[VIEW_CODE_EMAIL] = output -> output.putAll(source);
        page.saveSelfArgs(new Bundle());
        SharedPreferences file = pref(adding ? "logininfo2_" + slot : "logininfo2");
        for (String key : sensitive) {
            assert !file.writes.contains(key) : "敏感字段已传给偏好编辑器 " + key;
            assert "synthetic-secret".equals(get(source, key)) : "不应修改仍在登录的内存参数";
        }
        assert file.writes.stream().noneMatch(k -> k.endsWith("_|_new_password"));
        assert file.values.entrySet().containsAll(safe.entrySet());
        assert file.values.values().stream().noneMatch("synthetic-secret"::equals);
        checkSafe(loadCurrentState(adding, slot));
    }
    static void cleanup(boolean adding, int slot) {
        String name = adding ? "logininfo2_" + slot : "logininfo2";
        SharedPreferences file = pref(name);
        file.values.clear();
        file.values.putAll(safe);
        seed(file, VIEW_CODE_EMAIL, 8000);
        file.values.put("extension_flag", 9L);
        Map<String, Object> keep = Map.copyOf(file.values);
        for (String key : sensitive) file.values.put(key, "synthetic-secret");
        file.values.put("outer_|_inner_|_new_password", "synthetic");
        file.values.put("smsview_code_4", 10);
        SharedPreferences other = pref(adding ? "logininfo2" : "logininfo2_7");
        other.values.put("passview_code", "another-slot");
        Map<String,Object> before = Map.copyOf(other.values);
        Bundle restored = loadCurrentState(adding, slot);
        assert file.values.equals(keep) : "应只移除当前文件里的敏感键";
        assert file.clears == 0 && file.writes.isEmpty();
        assert other.values.equals(before) && other.clears == 0;
        checkSafe(restored);
        checkSafe(loadCurrentState(adding, slot));
    }
    static void currentPage() {
        LoginActivity login = new LoginActivity();
        login.loginSlot = UserConfig.getInstance(0);
        login.loginSessionToken = AccountRoute.loginToken(0);
        for (int active : new int[]{VIEW_CODE_SMS, VIEW_CODE_EMAIL_SETUP, VIEW_CODE_EMAIL, VIEW_CODE_PHRASE}) {
            login.currentViewNum = active;
            Set<Integer> visited = new LinkedHashSet<>();
            SharedPreferences sample = new SharedPreferences();
            seed(sample, active, 8000);
            sample.values.remove("currentViewNum");
            for (int i = 0; i < login.views.length; i++) {
                int page = i;
                login.views[i] = output -> {
                    visited.add(page);
                    if (page == VIEW_PHONE_INPUT) output.putString("phoneview_phone", "number");
                    if (page == active) sample.values.forEach((key, value) -> put(output, key, value));
                };
            }
            login.saveSelfArgs(new Bundle());
            Set<Integer> expected = new LinkedHashSet<>(List.of(VIEW_PHONE_INPUT, active));
            if (active == VIEW_CODE_EMAIL_SETUP) expected.add(VIEW_ADD_EMAIL);
            assert visited.equals(expected) : "保存了非当前验证步骤 " + visited;
            Bundle restored = loadCurrentState(false, 0);
            assert restored.getInt("currentViewNum") == active && restored.containsKey(prefix(active));
            assert "number".equals(restored.getString("phoneview_phone"));
            assert Long.toString(System.now - 8000L).equals(restored.getBundle(prefix(active)).getString("loginIssuedAt"));
        }
    }
    static void expiry() {
        SharedPreferences store = pref("logininfo2_49");
        for (int page : new int[]{VIEW_CODE_MESSAGE, VIEW_CODE_SMS, VIEW_CODE_FLASH_CALL, VIEW_CODE_CALL,
                VIEW_CODE_MISSED_CALL, VIEW_ADD_EMAIL, VIEW_CODE_EMAIL_SETUP, VIEW_CODE_EMAIL,
                VIEW_CODE_FRAGMENT_SMS, VIEW_CODE_WORD, VIEW_CODE_PHRASE}) {
            store.values.clear();
            seed(store, page, 86399000L);
            String key = prefix(page);
            store.values.put("loginWait_RESEND", Long.toString(System.now + 5000L));
            store.values.put("emailcode_code", "synthetic-secret");
            store.values.put("smsview_code_" + page, "synthetic-secret");
            store.values.put(key + "_|_code", "synthetic-secret");
            Bundle fresh = loadCurrentState(true, 49);
            assert fresh.getInt("currentViewNum") == page : "24 小时内丢失步骤 " + page;
            assert fresh.getBundle(key).getString("phoneFormated").equals("synthetic");
            assert !fresh.containsKey("emailcode_code") && !fresh.containsKey("smsview_code_" + page);
            assert !fresh.getBundle(key).containsKey("code");
            System.now += 1000;
            Bundle expired = loadCurrentState(true, 49);
            assert expired.getInt("currentViewNum") == VIEW_PHONE_INPUT : "整 24 小时未过期 " + page;
            assert !expired.containsKey(key) && !store.values.containsKey(key + "_|_phoneHash");
            assert "region".equals(expired.getString("phoneview_code"));
            assert "number".equals(expired.getString("phoneview_phone"));
            assert expired.containsKey("loginWait_RESEND") && store.clears == 0;
        }
    }
    static void legacy() {
        SharedPreferences store = pref("logininfo2");
        for (int page : new int[]{VIEW_CODE_SMS, VIEW_CODE_EMAIL, VIEW_CODE_EMAIL_SETUP, VIEW_CODE_PHRASE}) {
            store.values.clear();
            seed(store, page, 8000);
            String k = prefix(page) + "_|_";
            store.values.remove(k + "loginIssuedAt");
            if (page == VIEW_CODE_SMS) {
                store.values.remove(k + "loginAvailable");
                store.values.remove(k + "loginNext");
                store.values.put("open", (int)((System.now-8000L)/1000L));
            } else if (page == VIEW_CODE_EMAIL_SETUP) {
                store.values.remove(k + "timeout");
                store.values.put(k + "loginAvailable", Long.toString(System.now - 8000L));
            }
            Bundle old = loadCurrentState(false, 0);
            assert old.getInt("currentViewNum") == page;
            assert Long.toString(System.now - 8000L).equals(get(old, k + "loginIssuedAt")) : "旧版时间未还原 " + page;
            store.values.remove(k + "loginAvailable");
            store.values.remove(k + "loginNext");
            store.values.remove("open");
            Bundle unknown = loadCurrentState(false, 0);
            assert unknown.getInt("currentViewNum") == VIEW_PHONE_INPUT : "无法确定发码时间，不能从头计时";
            assert "number".equals(unknown.getString("phoneview_phone"));
            for (String invalid : new String[]{"bad-time", "-1", Long.toString(System.now + 1000L)}) {
                seed(store, page, 8000);
                store.values.put(k + "loginIssuedAt", invalid);
                assert loadCurrentState(false, 0).getInt("currentViewNum") == VIEW_PHONE_INPUT;
            }
            seed(store, page, 8000);
            store.values.remove(k + "phoneHash");
            assert loadCurrentState(false, 0).getInt("currentViewNum") == VIEW_PHONE_INPUT;
        }
    }
    static void waits() {
        LoginActivity login = new LoginActivity();
        login.currentViewNum = VIEW_PHONE_INPUT;
        login.currentAccount = 7;
        login.newAccount = true;
        login.loginSlot = UserConfig.getInstance(7);
        login.loginSessionToken = AccountRoute.loginToken(7);
        login.loginWaits[LoginAction.RESEND.ordinal()] = SystemClock.monotonic + 21000;
        login.loginWaits[LoginAction.CODE.ordinal()] = SystemClock.monotonic + 5000;
        login.saveSelfArgs(new Bundle());
        assert pref("logininfo2_7").values.containsKey("loginWait_RESEND") : "未保存操作等待截止时间";
        System.now += 8000;
        SystemClock.monotonic = 100;
        LoginActivity restored = new LoginActivity();
        restored.currentAccount = 7;
        restored.newAccount = true;
        restored.loginSlot = UserConfig.getInstance(7);
        restored.loginSessionToken = AccountRoute.loginToken(7);
        restored.restoreLoginWaits(loadCurrentState(true, 7));
        for (LoginAction action : LoginAction.values()) {
            long left = Math.max(0, restored.loginWaits[action.ordinal()] - SystemClock.monotonic);
            assert left == (action == LoginAction.RESEND ? 13000 : 0) : action;
        }
        assert !loadCurrentState(true, 49).containsKey("loginWait_RESEND");
        assert !loadCurrentState(false, 0).containsKey("loginWait_RESEND");
    }
    static void abandon() {
        SharedPreferences first = pref("logininfo2"), second = pref("logininfo2_7");
        seed(first, VIEW_CODE_SMS, 3000L);
        seed(second, VIEW_CODE_EMAIL, 8000L);
        Map<String, Object> before = Map.copyOf(first.values);
        Map<String, Object> other = Map.copyOf(second.values);
        LoginActivity login = new LoginActivity();
        login.currentAccount = 7;
        login.newAccount = true;
        login.loginSlot = UserConfig.getInstance(7);
        login.loginSessionToken = AccountRoute.loginToken(7);
        login.loginSlot.active = true;
        login.abandonLogin();
        login.loginSlot.active = false;
        login.duplicateLogin = true;
        login.abandonLogin();
        login.duplicateLogin = false;
        login.isFinished = true;
        login.abandonLogin();
        login.isFinished = false;
        login.activityMode = MODE_CHANGE_PHONE_NUMBER;
        login.abandonLogin();
        login.activityMode = MODE_LOGIN;
        login.loginSlot = UserConfig.getInstance(0);
        login.abandonLogin();
        assert second.values.equals(other) && first.values.equals(before);
        assert AccountRoute.abandoned.isEmpty();
        login.loginSlot = UserConfig.getInstance(7);
        login.abandonLogin();
        assert AccountRoute.abandoned.equals(List.of(7));
        login.abandonLogin();
        assert AccountRoute.abandoned.equals(List.of(7));
        login.saveSelfArgs(new Bundle());
        assert first.values.equals(before) && second.values.isEmpty();
        LoginActivity initial = new LoginActivity();
        initial.loginSlot = UserConfig.getInstance(0);
        initial.loginSessionToken = AccountRoute.loginToken(0);
        initial.abandonLogin();
        assert AccountRoute.abandoned.equals(List.of(7, 0));
        assert first.values.isEmpty();
    }
    static void expiredRoute() {
        SharedPreferences first = pref("logininfo2"), second = pref("logininfo2_7");
        seed(first, VIEW_CODE_SMS, 3000L);
        seed(second, VIEW_CODE_EMAIL, 86399000L);
        Map<String, Object> before = Map.copyOf(first.values);
        assert loadCurrentState(true, 7).getInt("currentViewNum") == VIEW_CODE_EMAIL;
        assert AccountRoute.abandoned.isEmpty();
        System.now += 1000L;
        assert loadCurrentState(true, 7).getInt("currentViewNum") == VIEW_PHONE_INPUT;
        assert loadCurrentState(true, 7).getInt("currentViewNum") == VIEW_PHONE_INPUT;
        assert AccountRoute.abandoned.equals(List.of(7));
        assert first.values.equals(before);
        UserConfig.getInstance(0).active = true;
        SharedPreferences user = pref("userconfig");
        SharedPreferences routes = pref("mainconfig");
        SharedPreferences otherLogin = pref("logininfo2_0");
        user.values.put("user", "signed-in");
        routes.values.put("illgram.accountRoute.0", "saved-route");
        seed(otherLogin, VIEW_CODE_EMAIL, 5000L);
        Map<String,Object> otherBefore = Map.copyOf(otherLogin.values);
        System.now += 86400000L;
        loadCurrentState(false, 0);
        assert AccountRoute.abandoned.equals(List.of(7));
        assert UserConfig.getInstance(0).isClientActivated();
        assert user.values.equals(Map.of("user", "signed-in")) && user.clears == 0;
        assert routes.values.equals(Map.of("illgram.accountRoute.0", "saved-route")) && routes.clears == 0;
        assert otherLogin.values.equals(otherBefore) && otherLogin.clears == 0;
        LoginActivity foreground = new LoginActivity();
        foreground.loginSlot = UserConfig.getInstance(0);
        foreground.loginSessionToken = AccountRoute.loginToken(0);
        foreground.expireLoginEnvironment();
        assert AccountRoute.abandoned.equals(List.of(7));
        foreground.loginSlot.active = false;
        foreground.expireLoginEnvironment();
        assert AccountRoute.abandoned.equals(List.of(7, 0));
    }
    static void pairSave() {
        for (int slot : new int[]{0, 7, 49}) {
            boolean adding = slot != 0;
            String original = String.format("%032x", slot + 42);
            AccountRoute.tokens.put(slot, original);
            save(adding, slot);
            SharedPreferences state = pref(adding ? "logininfo2_" + slot : "logininfo2");
            assert original.equals(state.values.get("illgram_login")) : "保存进度漏记当前槽环境标识";
            assert state.commits == 1 && state.batches.get(0).containsAll(List.of("illgram_login",
                    "currentViewNum", "emailcode_params_|_loginIssuedAt")) : "环境标识与页面必须同次提交";
            assert loginProgressMatches(adding, slot);
            assert loadCurrentState(adding, slot).getInt("currentViewNum") == VIEW_CODE_EMAIL;
        }
    }
    static void pairRestore(boolean expired) {
        for (int slot : new int[]{0, 7, 49}) {
            boolean adding = slot != 0;
            SharedPreferences file = pref(adding ? "logininfo2_" + slot : "logininfo2");
            SharedPreferences other = pref(adding ? "logininfo2" : "logininfo2_7");
            other.values.put("illgram_login", "b".repeat(32));
            other.values.put("phoneview_phone", "other-number");
            Map<String, Object> before = Map.copyOf(other.values);
            for (String current : new String[]{"c".repeat(32), null, ""}) {
                file.values.clear();
                seed(file, VIEW_CODE_EMAIL, expired ? 86400000L : 8000L);
                file.values.put("illgram_login", "a".repeat(32));
                file.values.put("loginWait_RESEND", Long.toString(System.now + 23000L));
                Map<String, Object> keep = Map.copyOf(file.values);
                file.values.put("emailcode_code", "synthetic-secret");
                file.values.put("passview_params_|_password", "synthetic-secret");
                AccountRoute.tokens.put(slot, current);
                assert !loginProgressMatches(adding, slot);
                Bundle restored = loadCurrentState(adding, slot);
                assert restored.getInt("currentViewNum") == -1 && restored.getBoolean("loginEnvironmentMismatch")
                        : "错配或缺失环境仍继续旧进度";
                assert !restored.containsKey("phoneview_phone") && !restored.containsKey("emailcode_params");
                assert !restored.containsKey("loginWait_RESEND") && !restored.containsKey("emailcode_code");
                assert file.values.equals(keep) && file.clears == 0 : "错配时只应清除旧凭据";
                assert other.values.equals(before) && other.clears == 0;
                assert AccountRoute.abandoned.isEmpty() : "过期但不匹配的旧记录误清了当前环境";
            }
            if (!expired) {
                for (String invalid : new String[]{"", "A".repeat(32), "g".repeat(32), "a".repeat(31), "b".repeat(33)}) {
                    file.values.put("illgram_login", invalid);
                    AccountRoute.tokens.put(slot, invalid);
                    assert !loginProgressMatches(adding, slot) : "格式错误即使两边相同也不能继续登录";
                    assert loadCurrentState(adding, slot).getBoolean("loginEnvironmentMismatch");
                }
                file.values.put("illgram_login", "a".repeat(32));
                AccountRoute.tokens.put(slot, "a".repeat(32));
                assert loadCurrentState(adding, slot).getInt("currentViewNum") == VIEW_CODE_EMAIL;
                file.values.remove("illgram_login");
                AccountRoute.tokens.put(slot, null);
                assert loginProgressMatches(adding, slot);
                assert loadCurrentState(adding, slot).getInt("currentViewNum") == VIEW_CODE_EMAIL : "旧版无标识应兼容";
            }
        }
    }
    static void pairMissing() {
        SharedPreferences file = pref("logininfo2_7");
        seed(file, VIEW_CODE_SMS, 8000L);
        file.values.put("illgram_login", "a".repeat(32));
        Map<String,Object> previous = Map.copyOf(file.values);
        LoginActivity login = new LoginActivity();
        login.currentAccount = 7;
        login.newAccount = true;
        login.loginSlot = UserConfig.getInstance(7);
        login.loginSessionToken = "a".repeat(32);
        for (String missing : new String[]{null, "", "c".repeat(32)}) {
            AccountRoute.tokens.put(7, missing);
            login.saveSelfArgs(new Bundle());
            assert file.values.equals(previous) && file.clears == 0 : "缺失或已更换标识时覆盖了原配对";
        }
        login.loginSlot.active = true;
        AccountRoute.tokens.put(7, "c".repeat(32));
        login.saveSelfArgs(new Bundle());
        loadCurrentState(true, 7);
        assert login.loginSlot.active && file.values.equals(previous) && AccountRoute.abandoned.isEmpty();
        login.loginSlot.active = false;
        file.values.clear();
        for (String replacement : new String[]{null, "c".repeat(32)}) {
            AccountRoute.tokens.put(7, replacement);
            login.saveSelfArgs(new Bundle());
            login.expireLoginEnvironment();
            login.abandonLogin();
            assert file.values.isEmpty() && file.clears == 0 : "已过期旧页面不能给新环境写回原步骤";
            assert AccountRoute.abandoned.isEmpty() : "旧页不能弃用当前环境";
        }
    }
    public static void main(String[] args) {
        SharedPreferences unrelated = pref("userconfig7");
        unrelated.values.put("password", "outside");
        switch (args[0]) {
            case "save" -> { save(false, 0); save(true, 0); save(true, 7); save(true, 49); }
            case "cleanup" -> { cleanup(false, 0); cleanup(true, 7); cleanup(true, 49); }
            case "expiry" -> expiry();
            case "legacy" -> legacy();
            case "wait" -> waits();
            case "current" -> currentPage();
            case "pairSave" -> pairSave();
            case "pairRestore" -> pairRestore(false);
            case "pairExpired" -> pairRestore(true);
            case "pairMissing" -> pairMissing();
            case "abandon" -> abandon();
            case "expiredRoute" -> expiredRoute();
            case "restore" -> {
                SharedPreferences file = pref("logininfo2");
                for (int page : new int[]{VIEW_PASSWORD, VIEW_RECOVER, VIEW_RESET_WAIT, VIEW_REGISTER,
                        VIEW_NEW_PASSWORD_STAGE_1, VIEW_NEW_PASSWORD_STAGE_2, VIEW_PHONE_INPUT}) {
                    file.values.putAll(safe);
                    file.values.put("currentViewNum", page);
                    boolean needsSecret = page == VIEW_PASSWORD || page == VIEW_RECOVER || page == VIEW_RESET_WAIT
                            || page == VIEW_REGISTER || page == VIEW_NEW_PASSWORD_STAGE_1 || page == VIEW_NEW_PASSWORD_STAGE_2;
                    Bundle state = loadCurrentState(false, 0);
                    assert state.getInt("currentViewNum") == (needsSecret ? VIEW_PHONE_INPUT : page) : "恢复页 " + page;
                    assert file.values.get("currentViewNum").equals(page) && file.clears == 0;
                    checkSafe(state);
                }
                seed(file, VIEW_REGISTER, 0);
                file.values.put("registerview_params_|_code", "synthetic-secret");
                Bundle registration = loadCurrentState(false, 0);
                assert registration.getInt("currentViewNum") == VIEW_REGISTER;
                assert !registration.getBundle("registerview_params").containsKey("code");
                file.values.remove("registerview_params_|_phoneHash");
                assert loadCurrentState(false, 0).getInt("currentViewNum") == VIEW_PHONE_INPUT;
                seed(file, VIEW_RESET_WAIT, 0);
                file.values.put("resetview_params_|_startTime", 123);
                file.values.put("resetview_params_|_waitTime", 456);
                assert loadCurrentState(false, 0).getInt("currentViewNum") == VIEW_RESET_WAIT;
            }
            case "errors" -> {
                SharedPreferences file = pref("logininfo2_7");
                file.values.put("phoneview_code", "region");
                file.values.put("currentViewNum", Integer.MAX_VALUE);
                Map<String, Object> before = Map.copyOf(file.values);
                file.unreadable = true;
                Bundle failure = loadCurrentState(true, 7);
                assert failure != null && failure.isEmpty();
                assert file.values.equals(before) && file.clears == 0;
                file.unreadable = false;
                LoginActivity stale = new LoginActivity();
                stale.newAccount = true;
                stale.currentAccount = 7;
                stale.loginSlot = UserConfig.getInstance(7);
                stale.loginSlot.active = true;
                stale.saveSelfArgs(new Bundle());
                assert file.values.equals(before) && file.clears == 0;
                stale.loginSlot.active = false;
                stale.activityMode = MODE_CHANGE_PHONE_NUMBER;
                stale.saveSelfArgs(new Bundle());
                assert file.values.equals(before) && file.clears == 0;
                Bundle invalid = loadCurrentState(true, 7);
                assert invalid.getInt("currentViewNum") == VIEW_PHONE_INPUT : "非法恢复页未回退";
                assert file.values.equals(before);
            }
        }
        assert unrelated.values.equals(Map.of("password", "outside")) && unrelated.clears == 0;
    }
}
"""
