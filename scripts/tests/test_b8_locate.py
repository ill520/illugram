# SPDX-License-Identifier: GPL-2.0-or-later
"""单独编译定位规则与本机备注。只用合成身份、临时密钥和内存存储。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from b8_sources import compile_run
from mercury_sources import SCRIPTS, jdk_bin, patched_sources

ROOT = SCRIPTS.parent
LAYER = "locate"


class LocateSettingsTest(unittest.TestCase):
    def test_logout_revokes_notes_before_account_reuse(self):
        folder = "TMessagesProj/src/main/java/org/telegram/messenger/"
        config, app = patched_sources(folder + "UserConfig.java", folder + "ApplicationLoader.java")
        clear = config.split("public void clearConfig() {", 1)[1].split("\n    }", 1)[0]
        notes = "IllgramLocalNotes.logout(currentAccount, getClientUserId());"
        self.assertEqual(1, clear.count(notes))
        for action in ("RecallSettings.logout(currentAccount);", "AccountRoute.logout(currentAccount);",
                       "clientUserId = 0;", "getPreferences().edit().clear().apply();"):
            self.assertLess(clear.index(notes), clear.index(action))
        self.assertEqual(1, app.count("IllgramLocalNotes.resumeCleanup();"))
        self.assertLess(app.index("RecallSettings.resumeCleanup();"), app.index("IllgramLocalNotes.resumeCleanup();"))

    def test_default_off_sections_independent_switches_and_bilingual_search(self):
        ui = ROOT / "android/src/org/fluxgram/ui"
        sources = {name: (ui / name).read_text(encoding="utf-8")
                   for name in ("SettingsRegistry.java", "SettingsHub.java")}
        sources["LocateSettings.java"] = r"""
package org.fluxgram.ui;
import java.util.*;
import static org.fluxgram.ui.SettingsHub.*;

// 只检查三个设备级开关，不装载无关的安卓菜单。
class NativeMenu { static boolean integrated(SettingsRegistry item) { return false; } }
class LocateSettings {
    public static void main(String[] args) {
        String[] keys = {"findsender","daystart","localnotes"};
        Map<String,SettingsRegistry> index = new HashMap<>();
        for (SettingsRegistry item : SettingsRegistry.values()) {
            if (Arrays.asList(keys).contains(item.featureKey)) {
                assert index.put(item.featureKey,item) == null : item.key;
            }
        }
        assert index.size() == 3 : "定位和本机备注开关未完整登记";
        Map<String,Boolean> values = new HashMap<>();
        SettingsHub hub = new SettingsHub(item -> index.containsKey(item.featureKey)
                ? checked(values.getOrDefault(item.key,item.defaultOn)) : null);
        for (int mask : new int[]{0,1,3,2,6,7,5,4,0}) {
            for (int i=0; i<keys.length; i++) {
                SettingsRegistry item = index.get(keys[i]);
                assert item.key.equals("on." + keys[i]) && !item.defaultOn;
                assert Section.of(item) == (i == 2 ? Section.CHATS : Section.MESSAGES);
                assert Card.of(item) == (i == 2 ? Card.CHAT_LIST : Card.GESTURES);
                boolean expected = (mask & (1 << i)) != 0;
                if (expected != values.getOrDefault(item.key,item.defaultOn)) values.put(item.key,expected);
            }
            for (int i=0; i<keys.length; i++) {
                SettingsRegistry item = index.get(keys[i]);
                for (boolean zh : new boolean[]{true,false}) {
                    String title = item.title(zh);
                    assert !title.trim().isEmpty() && !title.equals(item.title(!zh));
                    List<Row> rows = hub.rows(title);
                    assert rows.size() == 1 && rows.get(0).item == item : title;
                    assert rows.get(0).state.checked == ((mask & (1 << i)) != 0) : title;
                }
            }
        }
    }
}
"""
        with tempfile.TemporaryDirectory(prefix="locate-settings-") as tmp:
            compile_run(tmp, sources, "org.fluxgram.ui.LocateSettings")


class LocateTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.policy = ROOT / "core/src/org/fluxgram/core/LocatePolicy.java"
        cls.store = ROOT / "hosts/mercurygram/src/org/telegram/ui/IllgramNoteStore.java"
        tmp = tempfile.TemporaryDirectory(prefix=LAYER + "-")
        cls.addClassCleanup(tmp.cleanup)
        cls.work = Path(tmp.name)
        cls.jdk = jdk_bin()

    def run_case(self, target, case):
        self.assertTrue(target.is_file(), "缺少规则 " + target.name)
        main, source = ("LocateProbe", LOCATE) if target == self.policy else ("org.telegram.ui.NoteProbe", NOTES)
        if case in ("publish", "binding", "ownership"):
            main, source = "org.telegram.ui.CommitProbe", TRANSACTIONS
        if not (self.work / (main.replace(".", "/") + ".class")).is_file():
            file = self.work / (main.split(".")[-1] + ".java")
            file.write_text(source, encoding="utf-8")
            subprocess.run([self.jdk / "javac", "-proc:none", "--release", "8", "-encoding", "UTF-8",
                            "-cp", self.work, "-d", self.work, target, file], check=True, timeout=25)
        subprocess.run([self.jdk / "java", "-ea", f"-Djava.io.tmpdir={self.work}",
                        "-cp", self.work, main, case], check=True, timeout=15)

    def test_page_account_owner_dialog_and_topic(self):
        self.run_case(self.policy, "page")

    def test_sender_requires_group_permission_and_exact_identity(self):
        self.run_case(self.policy, "sender")

    def test_day_uses_local_midnight_across_dst_and_date_line(self):
        self.run_case(self.policy, "day")

    def test_first_instant_when_midnight_repeats_or_disappears(self):
        self.run_case(self.policy, "midnight")

    def test_notes_scope_and_access(self):
        self.run_case(self.store, "access")

    def test_encrypted_round_trip_owner_binding_and_logout(self):
        self.run_case(self.store, "isolation")

    def test_unreadable_corrupt_or_missing_key_never_replaces_data(self):
        self.run_case(self.store, "damage")

    def test_stale_write_and_permission_loss(self):
        self.run_case(self.store, "stale")

    def test_length_count_and_replacement_at_capacity(self):
        self.run_case(self.store, "limits")

    def test_failed_publish_and_failed_temp_cleanup_preserve_old_notes(self):
        self.run_case(self.store, "publish")

    def test_new_binding_failure_revokes_only_unbound_data(self):
        self.run_case(self.store, "binding")

    def test_logout_checks_binding_owner_slot_and_backend(self):
        self.run_case(self.store, "ownership")

    def test_real_vault_replace_handles_cleanup_and_binding_failures(self):
        # 执行正式文件替换与清理路径，只替换安卓密钥库、偏好、文件故障与排队接口。
        src = self.store.with_name("IllgramLocalNotes.java").read_text(encoding="utf-8")
        start = src.index("@Override public void replace(")
        methods = src[start:src.index("@Override public void erase(", start)]
        self.assertIn("private void discardNew()", methods)
        source = VAULT.replace("// 真实替换方法及未绑定库清理方法", methods)
        file = self.work / "Vault.java"
        file.write_text(source, encoding="utf-8")
        subprocess.run([self.jdk / "javac", "-proc:none", "--release", "8", "-encoding", "UTF-8",
                        "-cp", self.work, "-d", self.work, self.store, file], check=True, timeout=25)
        subprocess.run([self.jdk / "java", "-ea", f"-Djava.io.tmpdir={self.work}", "-cp", self.work,
                        "org.telegram.ui.Vault"], check=True, timeout=15)


VAULT = r"""
package org.telegram.ui;
import java.io.*;
import java.nio.file.*;
import javax.crypto.*;
interface Replacer { void replace(byte[] bytes) throws Exception; }
class Vault implements Replacer {
    final File root;
    final String KEY="test",id="fixture",binding="owner/fixture";
    final Vault editor=this,prefs=this;
    static final Object BIND=new Object();
    boolean fresh, generated, failDelete, failCommit, failRename, scheduled, bound, revoked;
    SecretKey secret;
    int erases;
    Vault(boolean newStore) throws Exception {
        root=Files.createTempDirectory("vault-fixture").toFile();
        secret=KeyGenerator.getInstance("AES").generateKey();
        fresh=generated=newStore;
        bound=!fresh;
        if (!fresh) Files.write(file(".bin").toPath(),new byte[]{1});
    }
    boolean active(){return !revoked;}
    Vault edit(){return this;}
    boolean contains(String k){return bound;}
    String getString(String k,String fallback){return bound ? binding : fallback;}
    Vault putString(String k,String b){assert binding.equals(b);bound=true;return this;}
    Vault remove(String k){bound=false;return this;}
    void apply(){}
    boolean commit(){return !failCommit;}
    void schedule(String id){scheduled=true;}
    void cleanupError(){throw new AssertionError("判断库归属失败");}
    void erase()throws Exception{
        erases++;
        secret=null;
        Files.deleteIfExists(file(".bin").toPath());
        Files.deleteIfExists(file(".tmp").toPath());
    }
    final Rename Os=new Rename();
    class Rename {
        void rename(String src,String dst)throws IOException{
            if(failRename)throw new IOException("发布失败");
            Files.move(Paths.get(src),Paths.get(dst),StandardCopyOption.REPLACE_EXISTING);
        }
    }
    File file(String suffix) {
        return new File(root,id+suffix) {
            @Override public boolean delete(){return !(failDelete && ".tmp".equals(suffix)) && super.delete();}
        };
    }
    // 真实替换方法及未绑定库清理方法
    void attempt()throws Exception {
        try { replace(new byte[]{2}); throw new AssertionError("预期失败"); }
        catch(IOException expected){discardNew();}
    }
    public static void main(String[] args)throws Exception{
        Vault old=new Vault(false);
        SecretKey original=old.secret;
        old.failDelete=old.failRename=true;
        old.attempt();
        assert Files.readAllBytes(old.file(".bin").toPath())[0]==1;
        assert !old.scheduled && old.secret==original && old.erases==0 && old.bound && old.file(".tmp").exists();

        Vault first=new Vault(true);
        first.failCommit=true;
        first.attempt();
        assert !first.file(".bin").exists() && first.secret==null && first.erases==1 && !first.bound && !first.scheduled;

        for(boolean fresh:new boolean[]{false,true}){
            Vault success=new Vault(fresh);
            success.replace(new byte[]{3});
            success.discardNew();
            assert !success.scheduled && !success.fresh && success.bound && success.erases==0 && success.secret!=null;
            assert Files.readAllBytes(success.file(".bin").toPath())[0]==3 && !success.file(".tmp").exists();
            Vault lost=new Vault(fresh);
            lost.revoked=true;
            lost.attempt();
            assert !lost.scheduled && lost.erases==(fresh?1:0) && lost.bound==!fresh;
        }

    }
}
"""


TRANSACTIONS = r"""
package org.telegram.ui;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import static org.telegram.ui.IllgramNoteStore.*;

class CommitProbe implements IllgramNoteStore.Transaction {
    boolean staged, published, bound, tempFailed, revoked;
    int cleanTemp, cleanNew;
    String failure = "";
    final Path tmp, target;
    CommitProbe(boolean fresh) throws IOException {
        Path dir = Files.createTempDirectory("locate-commit-");
        tmp = dir.resolve("notes.tmp");
        target = dir.resolve("notes.bin");
        if (!fresh) Files.write(target,new byte[]{1});
    }
    public void stage() throws Exception {
        Files.write(tmp,new byte[]{2});
        staged = true;
        if ("stage".equals(failure)) throw new IOException();
    }
    public void publish() throws Exception {
        assert staged && !revoked;
        if ("publish".equals(failure)) throw new IOException();
        Files.move(tmp,target,StandardCopyOption.REPLACE_EXISTING);
        published = true;
    }
    public void bind() throws Exception {
        assert published;
        if ("bind".equals(failure)) throw new IOException();
        bound = true;
    }
    public void discardTemp() throws Exception {
        cleanTemp++;
        if (tempFailed) throw new IOException();
        Files.deleteIfExists(tmp);
    }
    public void discardNew() throws IOException {
        cleanNew++;
        Files.deleteIfExists(target);
    }
    void reject(boolean fresh) throws IOException {
        try {
            commit(this, fresh, () -> !(revoked && staged));
            throw new AssertionError("预期写入失败");
        } catch (Exception expected) {
            assert !bound;
            if (!fresh) assert cleanNew == 0 && Files.readAllBytes(target)[0] == 1 : "旧库不能进入整库删除队列";
            else assert cleanNew == 1 && !Files.exists(target) : "只清理未绑定的新库";
        }
    }
    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "publish":
                for (String failure : new String[]{"stage","publish","revoked"}) {
                    CommitProbe old = new CommitProbe(false);
                    old.failure = failure;
                    old.revoked = "revoked".equals(failure);
                    old.tempFailed = true;
                    old.reject(false);
                    assert old.staged && !old.published && old.cleanTemp == 1;
                }
                break;
            case "binding":
                for (String failure : new String[]{"stage","publish","revoked","bind"}) {
                    CommitProbe first = new CommitProbe(true);
                    first.failure = failure;
                    first.revoked = "revoked".equals(failure);
                    first.tempFailed = true;
                    first.reject(true);
                    assert first.published == "bind".equals(failure);
                }
                for (boolean fresh : new boolean[]{false,true}) {
                    CommitProbe good = new CommitProbe(fresh);
                    commit(good, fresh, () -> true);
                    assert good.published && good.bound == fresh && good.cleanNew == 0 && Files.readAllBytes(good.target)[0] == 2;
                }
                break;
            case "ownership":
                long owner = 5000000001L;
                String id = UUID.randomUUID().toString();
                for (boolean test : new boolean[]{false,true}) {
                    String prefix = UUID.nameUUIDFromBytes(("199/" + (test ? -owner : owner))
                            .getBytes(StandardCharsets.UTF_8)).toString();
                    String binding = prefix + "/" + id;
                    assert owns(binding,199,owner,test);
                    assert !vaultId(binding).equals(vaultId(prefix(199,owner+1,test) + id));
                    assert !vaultId(binding).equals(vaultId(prefix(199,owner,!test) + id));
                    assert !owns(binding,0,owner,test) && !owns(binding,199,owner+1,test);
                    assert !owns(binding,199,owner,!test) && !owns(binding,199,0,test);
                    assert !owns(null,199,owner,test) && !owns(prefix + "/bad",199,owner,test);
                    assert !owns(prefix + "/other/" + id,199,owner,test);
                }
                break;
            default: throw new AssertionError(args[0]);
        }
    }
}
"""


LOCATE = r"""
import java.util.TimeZone;
import java.time.Instant;
import static org.fluxgram.core.LocatePolicy.*;
class LocateProbe {
    static int seconds(String utc) { return Math.toIntExact(Instant.parse(utc).getEpochSecond()); }
    static void checkDay(String utc, String zone, String expected) {
        int start = day(true, true, seconds(utc), TimeZone.getTimeZone(zone));
        assert start == seconds(expected) : zone + " " + utc + " → " + Instant.ofEpochSecond(start) + "，应为 " + expected;
    }
    public static void main(String[] args) {
        long owner = 5000000001L, chat = -6000000001L;
        switch (args[0]) {
            case "page":
                assert samePage(199,owner,chat,7,199,owner,chat,7);
                assert samePage(0,owner,123,0,0,owner,123,0);
                assert !samePage(0,owner,chat,7,1,owner,chat,7);
                assert !samePage(0,owner,chat,7,0,owner+1,chat,7);
                assert !samePage(0,owner,chat,7,0,owner,chat+1,7);
                assert !samePage(0,owner,chat,7,0,owner,chat,8);
                assert !samePage(0,owner,chat,7,0,owner,chat,0);
                assert !samePage(-1,owner,chat,0,-1,owner,chat,0);
                assert !samePage(0,0,chat,0,0,0,chat,0);
                assert !samePage(0,owner,0,0,0,owner,0,0);
                assert !samePage(0,owner,chat,-1,0,owner,chat,-1);
                break;
            case "sender":
                assert sender(true,true,true,owner,owner) == owner;
                assert sender(false,true,true,owner,owner) == 0;
                assert sender(true,false,true,owner,owner) == 0;
                assert sender(true,true,false,owner,owner) == 0;
                assert sender(true,true,true,owner,owner+1) == 0;
                assert sender(true,true,true,owner,0) == 0;
                assert sender(true,true,true,0,0) == 0;
                assert sender(true,true,true,chat,chat) == 0;
                break;
            case "day":
                TimeZone utc = TimeZone.getTimeZone("UTC");
                int date = seconds("2026-12-31T23:30:00Z");
                assert day(false,true,date,utc) == 0 && day(true,false,date,utc) == 0;
                assert day(true,true,0,utc) == 0 && day(true,true,-1,utc) == 0;
                assert day(true,true,date,null) == 0;
                assert day(true,true,date,new java.util.SimpleTimeZone(0,"Unknown/City")) == 0;
                checkDay("2026-12-31T23:30:00Z","Asia/Shanghai","2026-12-31T16:00:00Z");
                checkDay("2026-12-31T23:30:00Z","America/Los_Angeles","2026-12-31T08:00:00Z");
                checkDay("2024-03-10T19:00:00Z","America/New_York","2024-03-10T05:00:00Z");
                checkDay("2024-11-03T19:00:00Z","America/New_York","2024-11-03T04:00:00Z");
                checkDay("2024-02-29T00:00:00Z","UTC","2024-02-29T00:00:00Z");
                break;
            case "midnight":
                checkDay("2018-11-04T12:00:00Z","America/Sao_Paulo","2018-11-04T03:00:00Z");
                checkDay("2024-11-03T05:30:00Z","America/Havana","2024-11-03T04:00:00Z");
                checkDay("2024-11-03T04:30:00Z","America/Havana","2024-11-03T04:00:00Z");
                break;
            default: throw new AssertionError(args[0]);
        }
    }
}
"""

NOTES = r"""
package org.telegram.ui;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import static org.telegram.ui.IllgramNoteStore.*;

class NoteProbe {
    static final BooleanSupplier YES = () -> true, NO = () -> false;
    static final long USER = 6000000001L, GROUP = -12L, CHANNEL = -6000000001L;
    static final String NOTE = "合成测试内容甲";
    interface Op { void run() throws Exception; }
    static class Memory implements IllgramNoteStore.Backend {
        byte[] data;
        SecretKey secret;
        int writes, reads;
        boolean unreadable;
        public byte[] read() throws Exception {
            reads++;
            if (unreadable) throw new java.io.IOException("读取失败");
            return data == null ? null : data.clone();
        }
        public SecretKey key(boolean create) throws Exception {
            if (secret == null && create) secret = KeyGenerator.getInstance("AES").generateKey();
            return secret;
        }
        public void replace(byte[] bytes) { writes++; data = bytes.clone(); }
        public void erase() { writes++; data = null; secret = null; }
        void reject(Op action) {
            int before = writes;
            byte[] saved = data == null ? null : data.clone();
            try { action.run(); throw new AssertionError("应拒绝操作"); }
            catch (Exception expected) {
                assert writes == before && Arrays.equals(saved, data) : "拒绝后仍改动了存储";
                assert expected.getMessage() == null || !expected.getMessage().contains(NOTE) : "异常暴露备注正文";
            }
        }
    }
    public static void main(String[] args) throws Exception {
        Memory a = new Memory(), b = new Memory();
        IllgramNoteStore first = new IllgramNoteStore("101-a", a);
        IllgramNoteStore second = new IllgramNoteStore("102-b", b);
        switch (args[0]) {
            case "access":
                for (long peer : new long[]{USER,GROUP,CHANNEL}) assert eligible(peer,false,false);
                assert !eligible(0,false,false) && !eligible(USER,true,false) && !eligible(USER,false,true);
                assert active(199,199,USER,USER,true,true);
                assert !active(0,1,USER,USER,true,true) && !active(0,0,USER,USER+1,true,true);
                assert !active(0,0,0,0,true,true) && !active(-1,-1,USER,USER,true,true);
                assert !active(0,0,USER,USER,false,true) && !active(0,0,USER,USER,true,false);
                a.reject(() -> first.read(USER,NO));
                a.reject(() -> first.save(USER,"",NOTE,NO));
                break;
            case "isolation":
                first.save(USER,"",NOTE,YES);
                first.save(GROUP,"","群组",YES);
                first.save(CHANNEL,"","频道",YES);
                second.save(USER,"","另一个账号",YES);
                assert !new String(a.data,"UTF-8").contains(NOTE);
                assert NOTE.equals(new IllgramNoteStore("101-a",a).read(USER,YES));
                assert "群组".equals(first.read(GROUP,YES)) && "频道".equals(first.read(CHANNEL,YES));
                a.reject(() -> new IllgramNoteStore("102-b",a).read(USER,YES));
                first.erase();
                assert a.data == null && "".equals(first.read(USER,YES));
                assert "另一个账号".equals(second.read(USER,YES));
                break;
            case "damage":
                first.save(USER,"",NOTE,YES);
                a.unreadable = true;
                a.reject(() -> first.read(USER,YES));
                a.reject(() -> first.save(GROUP,"","群组",YES));
                a.unreadable = false;
                byte[] good = a.data.clone();
                a.data[a.data.length-1] ^= 1;
                a.reject(() -> first.read(USER,YES));
                a.reject(() -> first.save(USER,"","覆盖",YES));
                a.data = good;
                SecretKey original = a.secret;
                a.secret = null;
                a.reject(() -> first.save(GROUP,"","覆盖",YES));
                assert a.secret == null : "缺密钥时不可重建并覆盖";
                a.secret = original;
                assert NOTE.equals(first.read(USER,YES));
                break;
            case "stale":
                first.save(USER,"",NOTE,YES);
                first.save(USER,NOTE,"新值",YES);
                a.reject(() -> first.save(USER,NOTE,"过期写入",YES));
                a.reject(() -> first.save(USER,NOTE,"",YES));
                int beforeRead = a.reads;
                a.reject(() -> first.read(USER,() -> a.reads == beforeRead));
                int beforeSave = a.reads;
                a.reject(() -> first.save(USER,"新值","切号",() -> a.reads == beforeSave));
                assert "新值".equals(first.read(USER,YES));
                break;
            case "limits":
                assert MAX_LENGTH == 500 && MAX_COUNT == 500;
                String text = new String(new char[MAX_LENGTH-2]).replace('\0','字') + "🙂";
                first.save(USER,"",text,YES);
                a.reject(() -> first.save(USER,text,text + "字",YES));
                for (int id=1; id<MAX_COUNT; id++) first.save(id,"","备注",YES);
                a.reject(() -> first.save(CHANNEL,"","超限",YES));
                first.save(USER,text,NOTE,YES);
                assert NOTE.equals(first.read(USER,YES));
                first.save(USER,NOTE,"",YES);
                first.save(CHANNEL,"","腾出一条",YES);
                assert "腾出一条".equals(first.read(CHANNEL,YES));
                break;
            default: throw new AssertionError(args[0]);
        }
    }
}
"""
