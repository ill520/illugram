# SPDX-License-Identifier: GPL-2.0-or-later
"""执行实际 SAF 回调、格式校验和单次提交。文件与双账号、存储、线程队列均为离线替身。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from b8_sources import added_java, jdk_bin


class BackupTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory(prefix="b8-backup-")
        cls.addClassCleanup(temp.cleanup)
        cls.root = root = Path(temp.name)
        sources = dict(STUBS, **{"Proof.java": PROOF})
        for name in ("IllgramBackup", "IllgramBackupFormat", "IllgramFeatures"):
            sources[name + ".java"] = added_java(root, "base" if name == "IllgramFeatures" else "backup", name)
        files = []
        for name, body in sources.items():
            path = root / name
            path.write_text(body, encoding="utf-8")
            files.append(path)
        subprocess.run([jdk_bin() / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", root, "-d", root, *files], cwd=root, check=True, timeout=30)

    def run_case(self, name):
        subprocess.run([jdk_bin() / "java", "-ea", "-cp", self.root, "org.telegram.ui.Proof", name],
                       cwd=self.root, check=True, timeout=10)

    def test_allowlist_and_roundtrip(self):
        self.run_case("format")

    def test_invalid_or_oversized_documents(self):
        self.run_case("malformed")

    def test_local_picker_export_and_import(self):
        self.run_case("transfer")

    def test_picker_waits_for_menu_dismissal_and_rechecks_owner(self):
        self.run_case("dismiss")

    def test_slow_import_keeps_new_dialog(self):
        self.run_case("busy")

    def test_show_failure_reports_and_preserves_settings(self):
        self.run_case("refused")

    def test_failed_show_releases_only_its_own_dialog(self):
        self.run_case("retained")

    def test_sheet_takeover_closes_only_the_transfer_dialog(self):
        self.run_case("sheet")

    def test_old_confirmation_cannot_write_after_replacement(self):
        self.run_case("replaced")

    def test_import_invalidated_before_commit(self):
        self.run_case("beforeCommit")

    def test_import_success_survives_departure(self):
        self.run_case("depart")

    def test_import_failure_restores_settings_after_departure(self):
        self.run_case("departFailure")

    def test_import_confirmation_is_single_use(self):
        self.run_case("repeatApproval")

    def test_import_result_does_not_reach_next_picker(self):
        self.run_case("nextPicker")

    def test_abandon_and_disable(self):
        self.run_case("cancel")

    def test_account_owner_and_stale_results(self):
        self.run_case("accounts")

    def test_reject_non_content_and_bad_files(self):
        self.run_case("uri")

    def test_disk_and_provider_failures(self):
        self.run_case("failure")

    def test_picker_returns_before_activity_resumes(self):
        self.run_case("resume")

    def test_export_never_leaves_truncated_empty_backup(self):
        self.run_case("truncate")
        self.run_case("preserve")
        self.run_case("probe")
        self.run_case("damaged")
        self.run_case("snapshotFailure")


STUBS = {
    "SettingsRegistry.java": (Path(__file__).resolve().parents[2] /
        "android/src/org/fluxgram/ui/SettingsRegistry.java").read_text(encoding="utf-8"),
    "ApplicationLoader.java": """package org.telegram.messenger;
public class ApplicationLoader { public static android.content.Context applicationContext=new android.content.Context(); }""",
    "Context.java": """package android.content;
public class Context {
    public static final int MODE_PRIVATE=0;
    public SharedPreferences prefs = new SharedPreferences();
    public ContentResolver resolver = new ContentResolver();
    public ContentResolver getContentResolver() { return resolver; }
    public SharedPreferences getSharedPreferences(String name,int mode) {
        assert name.equals("illgram-features-v1") && mode==0; return prefs;
    }
}""",
    "SharedPreferences.java": """package android.content;
import java.util.*;
public class SharedPreferences {
    public Map<String,Object> data=new HashMap<>();
    public Runnable reading, afterWrite;
    public boolean contains(String k){return data.containsKey(k);}
    public boolean getBoolean(String k,boolean d){if(reading!=null && org.telegram.messenger.Utilities.worker)reading.run(); return (boolean)data.getOrDefault(k,d);}
    public int getInt(String k,int d){if(reading!=null && org.telegram.messenger.Utilities.worker)reading.run(); return (int)data.getOrDefault(k,d);}
    public Editor edit(){return new Editor();}
    public int commits, applies;
    public int failure;
    public class Editor {
        Map<String,Object> changes=new HashMap<>();
        public Editor putBoolean(String key,boolean b){changes.put(key,b); return this;}
        public Editor putInt(String key,int n){changes.put(key,n); return this;}
        public Editor remove(String key){changes.put(key,null); return this;}
        public void apply(){
            applies++;
            changes.forEach((k,v)->{if(v==null)data.remove(k); else data.put(k,v);});
        }
        public boolean commit(){
            assert org.telegram.messenger.Utilities.worker;
            commits++; apply(); int f=failure; failure=0;
            if(afterWrite!=null) afterWrite.run();
            if(f==2) throw new IllegalStateException();
            return f!=1;
        }
    }
}""",
    "Uri.java": """package android.net;
public class Uri {
    java.net.URI uri;
    public Uri(String text){uri=java.net.URI.create(text);}
    public String getScheme(){return uri.getScheme();} public String getAuthority(){return uri.getAuthority();}
    public String getPath(){return uri.getPath();}
}""",
    "Intent.java": """package android.content;
public class Intent {
    public static final String ACTION_OPEN_DOCUMENT="open", ACTION_CREATE_DOCUMENT="create",
        CATEGORY_OPENABLE="document", EXTRA_LOCAL_ONLY="local", EXTRA_TITLE="title";
    public String action,category,type,title; public boolean local; public android.net.Uri uri;
    public Intent(String a){action=a;}
    public Intent addCategory(String c){category=c;return this;}
    public Intent setType(String t){type=t;return this;}
    public Intent putExtra(String key,boolean v){assert key.equals("local"); local=v;return this;}
    public Intent putExtra(String key,String v){assert key.equals("title"); title=v;return this;}
    public android.net.Uri getData(){return uri;}
}""",
    "ContentResolver.java": """package android.content;
import java.io.*;
import android.net.Uri;
import org.telegram.messenger.Utilities;
public class ContentResolver {
    public byte[] data; public int opens; public int writes;
    public boolean fail,failRead; public Runnable opening;
    public int outputs,deletes;
    public boolean document=true,denyDelete,unknownSize;
    public String fault="";
    public Runnable probing;
    public InputStream openInputStream(Uri uri) throws IOException {
        assert Utilities.worker; opens++; if(failRead) throw new IOException();
        if(fault.equals("nullInput")) return null;
        if(fault.equals("verify") && writes>0) throw new IOException();
        InputStream input=new ByteArrayInputStream(data);
        if(probing!=null) probing.run();
        return input;
    }
    public android.os.ParcelFileDescriptor openFileDescriptor(Uri uri,String mode) throws IOException {
        assert Utilities.worker && mode.equals("rw"); opens++;
        if(fault.equals("open")) throw new IOException();
        return new android.os.ParcelFileDescriptor(this,output());
    }
    private OutputStream output(){
        outputs++;
        if(opening!=null) opening.run();
        return new OutputStream(){
            public void write(int value) { throw new AssertionError(); }
            public void write(byte[] value) throws IOException {
                if(fault.equals("short") || fault.equals("partial") || fault.equals("foreign")){
                    writes++;
                    data=fault.equals("foreign")?new byte[]{1,2,3}:java.util.Arrays.copyOf(value,value.length/2);
                    if(!fault.equals("short")) throw new IOException();
                    return;
                }
                if(fault.equals("runtime")) throw new IllegalArgumentException();
                writes++; if(fail) throw new IOException(); data=value;
            }
            public void close() throws IOException {if(fault.equals("close")) throw new IOException();}
        };
    }
}""",
    "ParcelFileDescriptor.java": """package android.os;
import java.io.*;
import android.content.ContentResolver;
public class ParcelFileDescriptor implements Closeable {
    private final ContentResolver resolver;
    private final OutputStream stream;
    public ParcelFileDescriptor(ContentResolver r,OutputStream s){resolver=r; stream=s;}
    public long getStatSize(){return resolver.unknownSize?-1:resolver.data.length;}
    public void close() throws IOException {stream.close();}
    public static class AutoCloseOutputStream extends OutputStream {
        private final ParcelFileDescriptor fd;
        public AutoCloseOutputStream(ParcelFileDescriptor fd){this.fd=fd;}
        public void write(int b) throws IOException {fd.stream.write(b);}
        public void write(byte[] data) throws IOException {fd.stream.write(data);}
        public void close() throws IOException {fd.close();}
    }
}""",
    "DocumentsContract.java": """package android.provider;
import android.content.*;
import android.net.Uri;
public class DocumentsContract {
    public static boolean isDocumentUri(Context c,Uri u){return c.resolver.document;}
    public static boolean deleteDocument(ContentResolver r,Uri u) throws java.io.FileNotFoundException {
        assert org.telegram.messenger.Utilities.worker;
        r.deletes++;
        if(r.denyDelete) throw new SecurityException();
        r.data=null; return true;
    }
}""",
    "Activity.java": """package android.app;
public class Activity extends android.content.Context {
    public static final int RESULT_OK=-1;
    public boolean destroyed;
    public boolean isDestroyed(){return destroyed;} public boolean isFinishing(){return false;}
}""",
    "Toast.java": """package android.widget;
public class Toast {
    public static final int LENGTH_LONG=1; public static String text;
    public static Toast makeText(android.content.Context context,String value,int length) {
        assert !org.telegram.messenger.Utilities.worker; text=value;return new Toast();
    }
    public void show(){}
}""",
    "AlertDialog.java": """package org.telegram.ui.ActionBar;
public class AlertDialog {
    public interface Click {void click(AlertDialog d,int index);}
    public String title,message,cancelText; public String[] labels; public Click items,positive,negative;
    public java.util.function.Consumer<AlertDialog> onDismiss;
    public boolean showing;
    public boolean isShowing(){return showing;}
    public void dismiss(){showing=false; if(onDismiss!=null) onDismiss.accept(this);}
    public static class Builder {
        AlertDialog dialog=new AlertDialog();
        public Builder(android.app.Activity activity){assert activity!=null;}
        public void setItems(String[] labels,Click listener){
            assert labels.length==(org.telegram.ui.IllgramFeatures.on("backup")?3:2):"关闭时仅应显示导出与导入";
            dialog.labels=labels; dialog.items=listener;
        }
        public void setTitle(String title){dialog.title=title;}
        public void setMessage(String message){dialog.message=message;}
        public void setNegativeButton(String text,Click listener){dialog.cancelText=text;dialog.negative=listener;}
        public void setPositiveButton(String text,Click listener){dialog.positive=listener;}
        public AlertDialog create(){return dialog;}
    }
}""",
    "BaseFragment.java": """package org.telegram.ui.ActionBar;
public class BaseFragment {
    public boolean paused; public boolean isPaused(){return paused;}
    public int account=1,request; public android.content.Intent picker; public boolean isFinished;
    public android.app.Activity activity = new android.app.Activity(); public AlertDialog dialog;
    public int getCurrentAccount(){assert !org.telegram.messenger.Utilities.worker;return account;}
    public android.app.Activity getParentActivity(){return activity;}
    public boolean pickerUnavailable,refuseDialog;
    public String showFault="";
    public AlertDialog attempted,cover;
    public int launches;
    public void startActivityForResult(android.content.Intent i,int n){
        launches++;
        if(pickerUnavailable) throw new IllegalStateException();
        picker=i; request=n;
    }
    public AlertDialog getVisibleDialog(){return dialog;}
    public void setVisibleDialog(AlertDialog value){dialog=value;}
    public AlertDialog showDialog(AlertDialog d){return showDialog(d,null);}
    public AlertDialog showDialog(AlertDialog d,java.util.function.Consumer<AlertDialog> dismissed){
        assert !org.telegram.messenger.Utilities.worker;
        attempted=d;
        if(refuseDialog) return null;
        if(showFault.equals("retained")){dialog=d; return null;}
        d.showing=true;
        if(showFault.equals("sheet")){dialog=cover; return d;}
        d.onDismiss=dismissed; return dialog=d;
    }
    public void finishDismiss(){
        AlertDialog old=dialog;
        // 宿主先通知退场，再清除当前弹窗引用。
        old.dismiss();
        if(dialog==old) dialog=null;
    }
    public void choose(int index){
        dialog.items.click(dialog,index);
        finishDismiss();
        org.telegram.messenger.Utilities.drainUI();
    }
}""",
    "AndroidUtilities.java": """package org.telegram.messenger;
public class AndroidUtilities {
    public static boolean workerCheck;
    public static void runOnUIThread(Runnable task){
        if(task instanceof java.util.concurrent.FutureTask) {
            assert Utilities.worker; Utilities.worker=false; workerCheck=true;
            try { task.run(); } finally { workerCheck=false; Utilities.worker=true; }
        } else Utilities.ui.add(task);
    }
}""",
    "Utilities.java": """package org.telegram.messenger;
import java.util.*;
public class Utilities {
    public static boolean worker;
    public static Utilities globalQueue=new Utilities();
    public static Queue<Runnable> io=new ArrayDeque<>(),ui=new ArrayDeque<>();
    public boolean postRunnable(Runnable task){io.add(task);return true;}
    public static void drain() {
        worker=true; while(!io.isEmpty()) io.remove().run();
        worker=false; drainUI();
    }
    public static void drainUI(){assert !worker; while(!ui.isEmpty()) ui.remove().run();}
}"""
}

PROOF = """package org.telegram.ui;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.CRC32;
import android.content.*;
import android.widget.Toast;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.messenger.ApplicationLoader;
import static org.telegram.messenger.Utilities.*;
import static org.telegram.ui.IllgramBackupFormat.*;
class Proof {
    BaseFragment a=new BaseFragment(),b=new BaseFragment();
    SharedPreferences prefs=ApplicationLoader.applicationContext.prefs;
    ContentResolver files=ApplicationLoader.applicationContext.resolver;
    boolean current=true,failStillCurrent,chinese; int refreshes;
    Intent picked=new Intent("result");
    void open(int index){
        a.dialog=null;
        IllgramBackup.show(a,true,()->refreshes++,()->current);
        assert a.dialog.title.contains("设置"); a.choose(index);
        if(index<2) {
            assert a.picker.local && a.picker.category.equals("document") && a.picker.type.equals("text/plain");
            assert a.picker.action.equals(index==0?"create":"open");
            assert index!=0 || a.picker.title.equals("illgram-settings.txt");
        }
    }
    boolean returned(BaseFragment owner,int request,int result){
        return IllgramBackup.result(owner,request,result,picked,chinese,()->refreshes++,()->{
            if(failStillCurrent && org.telegram.messenger.AndroidUtilities.workerCheck)
                throw new IllegalStateException("stillCurrent timeout");
            return current && !owner.paused;
        });
    }
    void pick(int index){
        open(index); assert returned(a,a.request,-1);
        assert !returned(a,a.request,-1); drain();
    }
    void approve(){assert a.dialog.message.contains("all accounts"); a.dialog.positive.click(a.dialog,0);}
    static Map<String,Object> values(){
        Map<String,Object> v=defaults();
        v.put("on.menu",true); v.put("on.quality",true); v.put("value.menu_order",3628799);
        v.put("value.menu_hidden",1023); v.put("value.double",5); v.put("value.size",90);
        v.put("value.density",12); v.put("value.radius",18); return v;
    }
    static void reject(byte[] bytes) throws Exception {
        try { read(new ByteArrayInputStream(bytes)); throw new AssertionError("accepted invalid input"); }
        catch (IllegalArgumentException expected) {}
    }
    static byte[] bytes(String text){return text.getBytes(StandardCharsets.US_ASCII);}
    static byte[] signed(String body){
        CRC32 crc=new CRC32(); crc.update(bytes(body));
        return bytes(body+"crc32="+Long.toHexString(crc.getValue())+"\\n");
    }
    public static void main(String[] args) throws Exception {new Proof().run(args[0]);}
    void run(String test) throws Exception {
        b.account=2; picked.uri=new android.net.Uri("content://docs/local.txt");
        IllgramFeatures.enable("backup",true); IllgramFeatures.enable("fold",true);
        prefs.data.put("free_text","synthetic"); prefs.data.put("account",123456);
        prefs.data.put("on.quality",false); prefs.data.put("value.size",60);
        Map<String,Object> old=new HashMap<>(prefs.data);
        files.data=encode(values());
        String file=new String(files.data,StandardCharsets.US_ASCII);
        String body=file.substring(0,file.indexOf("crc32="));
        switch(test) {
        case "retained":
        case "sheet":
            for(boolean confirmation:new boolean[]{false,true}){
                for(boolean hasCover:new boolean[]{false,true}){
                    if(hasCover && test.equals("retained")) continue;
                    a=new BaseFragment(); Toast.text=null;
                    if(confirmation){open(1); assert returned(a,a.request,-1);}
                    a.showFault=test;
                    if(hasCover){a.cover=new org.telegram.ui.ActionBar.AlertDialog(); a.cover.showing=true;}
                    if(confirmation) drain(); else IllgramBackup.show(a,true,()->refreshes++,()->current);
                    assert a.dialog==a.cover:"显示失败时未正确清理弹窗引用";
                    assert !a.attempted.isShowing():"被覆盖层接管的迁移弹窗未关闭";
                    assert !hasCover || a.cover.isShowing():"误关其他弹窗";
                    assert Toast.text!=null && Toast.text.contains(confirmation?"try again":"重试");
                    assert a.launches==(confirmation?1:0) && prefs.commits==0 && prefs.data.equals(old);
                }
            }
            break;
        case "replaced":
            pick(1);
            var previous=a.dialog;
            previous.showing=false;
            previous.positive.click(previous,0); drain();
            assert prefs.commits==0 && prefs.data.equals(old):"已进入退场的确认框仍能导入";
            previous.showing=true;
            var replacement=new org.telegram.ui.ActionBar.AlertDialog();
            a.showDialog(replacement);
            previous.positive.click(previous,0); drain();
            assert prefs.commits==0 && prefs.data.equals(old):"失去弹窗后仍能导入";
            assert a.dialog==replacement && replacement.isShowing();
            break;
        case "dismiss":
            for(String event:List.of("account","page","busy","ok")){
                a=new BaseFragment(); current=true; Toast.text=null;
                IllgramBackup.show(a,true,()->refreshes++,()->current);
                a.dialog.items.click(a.dialog,1);
                drainUI();
                assert a.launches==0:"迁移弹窗尚未关闭就启动选择器";
                a.finishDismiss();
                assert a.launches==0:"退场回调尚未返回就启动选择器";
                if(event.equals("account")) a.account++;
                if(event.equals("page")) current=false;
                if(event.equals("busy")) a.dialog=new org.telegram.ui.ActionBar.AlertDialog();
                drainUI();
                assert a.launches==(event.equals("ok")?1:0):event;
                if(event.equals("busy")) assert a.dialog!=null && Toast.text.contains("重试");
                assert prefs.data.equals(old) && files.opens==0 && refreshes==0;
            }
            break;
        case "busy":
            for(boolean zh:new boolean[]{false,true}){
                chinese=zh; Toast.text=null;
                open(1); assert returned(a,a.request,-1);
                var newer=new org.telegram.ui.ActionBar.AlertDialog();
                a.showDialog(newer); drain();
                assert a.dialog==newer:"后台导入挤掉了新的弹窗";
                assert Toast.text!=null && Toast.text.contains(zh?"重试":"try again");
                assert prefs.commits==0 && prefs.data.equals(old);
            }
            break;
        case "refused":
            a.refuseDialog=true;
            IllgramBackup.show(a,true,()->refreshes++,()->current);
            assert a.dialog==null && Toast.text!=null && Toast.text.contains("重试"):"打开迁移菜单失败无提示";
            Toast.text=null; a.refuseDialog=false;
            open(1); a.refuseDialog=true; assert returned(a,a.request,-1); drain();
            assert a.dialog==null && Toast.text!=null && Toast.text.contains("try again");
            assert prefs.commits==0 && prefs.data.equals(old);
            break;
        case "format":
            assert read(new ByteArrayInputStream(files.data)).equals(values());
            assert defaults().size()==14 && !file.contains("backup") && !file.contains("fold");
            for(String name:List.of("menu","double","voice","sticker","size","density","radius","quality"))
                assert defaults().get("on."+name).equals(false);
            for(String name:List.of("menu_order","menu_hidden","double","size","density","radius"))
                assert defaults().get("value."+name) instanceof Integer;
            for(Object bad:List.of(1,"true",false)){
                Map<String,Object> v=values();
                if(bad instanceof Boolean) v.put("on.fold",bad); else v.put("on.menu",bad);
                try { encode(v); throw new AssertionError(); } catch(IllegalArgumentException ok){}
            }
            break;
        case "malformed":
            reject(new byte[0]); reject(new byte[513]); reject(bytes(file+"x")); reject(bytes(file.replace("=90","=60")));
            for(String invalid:List.of("on.menu=1","on.menu=True","on.menu=true\\non.menu=true","on.backup=true","unknown=true",
                    "value.menu_order=3628800","value.menu_hidden=1024","value.double=6","value.double=-1","value.double=05",
                    "value.size=100","value.size=9223372036854775807","value.radius=0","value.density=9")) {
                String key=invalid.substring(0,invalid.indexOf('='));
                if(!values().containsKey(key)) key="on.menu";
                reject(signed(body.replace(key+"="+values().get(key),invalid)));
            }
            reject(signed(body.replace("v1","v2"))); reject(signed(body.replace("on.voice=false\\n","")));
            break;
        case "transfer":
            files.data=new byte[0];
            pick(0); assert files.writes==1 && Toast.text.contains("exported");
            String exported=new String(files.data,StandardCharsets.US_ASCII);
            assert !exported.contains("synthetic") && !exported.contains("account") && !exported.contains("fold");
            assert read(new ByteArrayInputStream(files.data)).get("value.size").equals(60);
            files.data=encode(values()); pick(1);
            assert prefs.data.equals(old) && prefs.commits==0;
            approve(); assert prefs.data.equals(old); drain();
            old.putAll(values());
            assert prefs.data.equals(old) && prefs.commits==1 && refreshes==1 && Toast.text.contains("imported");
            break;
        case "beforeCommit":
            pick(1); prefs.reading=()->current=false;
            approve(); drain();
            assert !current && prefs.commits==0 && prefs.data.equals(old);
            assert Toast.text==null && refreshes==0;
            break;
        case "depart":
            pick(1);
            prefs.afterWrite=()->{
                if(prefs.commits==1){
                    assert prefs.data.get("value.size").equals(90);
                    current=false;
                }
            };
            approve(); drain();
            old.putAll(values());
            assert !current && prefs.commits==1 && prefs.data.equals(old)
                : "离页后提交次数="+prefs.commits+"，字号="+prefs.data.get("value.size");
            assert Toast.text==null && refreshes==0;
            break;
        case "departFailure":
            prefs.afterWrite=()->current=false;
            for(int failure:new int[]{1,2}){
                current=true; pick(1); prefs.failure=failure;
                approve(); drain();
                assert !current && prefs.data.equals(old) && prefs.commits==2*failure;
                assert Toast.text==null && refreshes==0;
            }
            break;
        case "repeatApproval":
            pick(1); approve(); approve(); drain();
            prefs.data.put("value.size",60);
            approve(); drain();
            assert prefs.commits==1 && prefs.data.get("value.size").equals(60)
                : "重复确认提交次数="+prefs.commits;
            assert refreshes==1 && Toast.text.contains("imported");
            break;
        case "nextPicker":
            pick(1); prefs.afterWrite=()->ui.add(()->open(1));
            approve(); drain();
            old.putAll(values());
            assert IllgramBackup.accepts(a,a.request) && prefs.commits==1 && prefs.data.equals(old);
            assert Toast.text==null && refreshes==0;
            break;
        case "cancel":
            open(0); assert returned(a,a.request,0); drain(); assert files.opens==0;
            pick(1); assert prefs.data.equals(old) && prefs.commits==0;
            open(1); assert returned(a,a.request,-1); open(2); drain();
            old.put("on.backup",false); assert prefs.data.equals(old) && files.opens==1 && refreshes==1;
            a.dialog=null; IllgramBackup.show(a,false,()->{},()->true); assert a.dialog==null;
            break;
        case "accounts":
            open(0); assert !returned(b,a.request,-1); int oldRequest=a.request;
            open(1); assert !returned(a,oldRequest,-1);
            a.account=2; assert returned(a,a.request,-1); drain(); assert files.opens==0;
            a.account=1; pick(1); approve(); current=false; drain(); assert prefs.data.equals(old);
            current=true; pick(1); a.isFinished=true; approve(); drain(); assert prefs.commits==0;
            byte[] backup=files.data.clone(); int opensBefore=files.opens;
            a.isFinished=false; prefs.reading=()->a.account=2; pick(0);
            assert files.opens==opensBefore && files.writes==0 && Arrays.equals(files.data,backup);
            prefs.reading=null; a.account=1; Toast.text=null;
            files.data=new byte[0];
            files.opening=()->a.account=2; pick(0);
            assert files.writes==1 && files.data.length>0 && read(new ByteArrayInputStream(files.data)).get("value.size").equals(60);
            assert Toast.text==null;
            files.opening=null; opensBefore=files.opens; int writesBefore=files.writes;
            a.account=1; open(0); a.activity.destroyed=true; assert returned(a,a.request,-1); drain();
            assert files.opens==opensBefore && files.writes==writesBefore && prefs.data.equals(old);
            break;
        case "uri":
            for(String uri:List.of("file:///document","https://example.invalid/invalid","content:///path","content://docs")){
                picked.uri=new android.net.Uri(uri); pick(0); assert files.opens==0;
            }
            picked.uri=null; pick(1); assert files.opens==0;
            picked.uri=new android.net.Uri("content://docs/test");
            files.data=new byte[1000]; pick(1); assert Toast.text.contains("Invalid") && prefs.data.equals(old);
            assert a.dialog==null; break;
        case "resume":
            files.data=new byte[0];
            open(0); a.paused=true;
            assert IllgramBackup.accepts(a,a.request) && !IllgramBackup.accepts(b,a.request);
            assert !IllgramBackup.accepts(a,a.request+1) && files.opens==0;
            Runnable pending=()->{assert returned(a,a.request,-1);};
            a.paused=false; pending.run(); drain();
            assert !IllgramBackup.accepts(a,a.request) && files.writes==1;
            open(1); a.paused=true; assert IllgramBackup.accepts(a,a.request);
            a.account=2; a.paused=false; pending.run(); drain();
            assert files.opens==3 && files.outputs==1 && prefs.data.equals(old);
            break;
        case "failure":
            files.data=new byte[0];
            files.fail=true; pick(0); assert Toast.text.contains("Export failed");
            files.failRead=true; pick(1); assert Toast.text.contains("Cannot read"); files.failRead=false;
            files.data=encode(values());
            for(int failure:new int[]{1,2}){
                prefs.failure=failure; pick(1); approve(); drain();
                assert prefs.data.equals(old) && !Toast.text.contains("imported");
            }
            assert prefs.commits==4; break;
        case "preserve":
            for(byte[] original:List.of(encode(values()),new byte[]{0},new byte[1000])){
                files.data=original.clone(); Toast.text=null;
                files.opening=()->a.account=2; files.fail=true; pick(0);
                assert Arrays.equals(files.data,original) && files.outputs==0 && files.writes==0 && files.deletes==0;
                assert Toast.text.contains(chinese?"新文件":"new file");
                chinese=!chinese;
            }
            files.failRead=true; Toast.text=null; pick(0);
            assert files.outputs==0 && files.writes==0 && files.deletes==0 && Toast.text!=null;
            files.failRead=false; files.fault="nullInput"; Toast.text=null; pick(0);
            assert files.outputs==0 && files.writes==0 && files.deletes==0 && Toast.text!=null;
            break;
        case "probe":
            files.data=new byte[0]; files.probing=()->a.account=2; pick(0);
            assert files.outputs==0 && files.writes==0 && files.deletes==0;
            assert Toast.text!=null && Toast.text.contains("empty file");
            a.account=1; Toast.text=null; open(0); a.account=2;
            assert returned(a,a.request,-1); drain();
            assert files.opens==1 && files.outputs==0 && files.deletes==0 && Toast.text.contains("empty file");
            files.probing=null; a.account=1; Toast.text=null;
            byte[] changed=encode(values());
            files.opening=()->files.data=changed.clone(); pick(0);
            assert Arrays.equals(files.data,changed) && files.writes==0 && files.deletes==0;
            assert Toast.text.contains("new file");
            files.data=new byte[0]; files.opening=null; files.unknownSize=true; Toast.text=null; pick(0);
            assert files.writes==0 && files.deletes==0 && Toast.text!=null;
            break;
        case "snapshotFailure":
            files.data=new byte[0];
            for(Object bad : List.of("invalid", 999)) {
                a.account=1; Toast.text=null;
                prefs.reading=()->a.account=2;
                prefs.data.put("value.size",bad);
                pick(0);
                assert files.opens==0 && files.writes==0 && files.deletes==0;
                assert Toast.text!=null && Toast.text.contains("Export failed") : "快照失败后切号仍需提示检查空文件";
            }
            break;
        case "damaged":
            for(String fault:List.of("fail","partial","short","runtime","foreign","close","verify","denied","unknown","open")){
                files.fail=fault.equals("fail"); files.denyDelete=fault.equals("denied");
                files.document=!fault.equals("unknown"); files.deletes=0; files.writes=0;
                files.fault=(files.denyDelete || !files.document)?"partial":fault;
                files.data=new byte[0]; files.opening=()->a.account=2; a.account=1; Toast.text=null; pick(0);
                assert Toast.text!=null && Toast.text.contains(chinese?"导出失败":"Export failed"):fault;
                if(List.of("fail","partial","short","runtime").contains(fault)){
                    assert files.deletes==1 && files.data==null:fault;
                } else {
                    assert files.deletes==(files.denyDelete?1:0) && files.data!=null:fault;
                    if(fault.equals("foreign")) assert Arrays.equals(files.data,new byte[]{1,2,3});
                    if(fault.equals("close") || fault.equals("verify"))
                        assert read(new ByteArrayInputStream(files.data)).get("value.size").equals(60);
                    assert Toast.text.contains(chinese?"检查":"Check"):fault;
                }
                chinese=!chinese;
            }
            break;
        case "truncate":
            byte[] existing=encode(values());
            files.data=existing.clone(); prefs.reading=()->current=false; pick(0);
            assert files.opens==0 && files.writes==0 && Arrays.equals(files.data,existing);
            prefs.reading=null; current=true; Toast.text=null;
            files.data=new byte[0]; files.opening=()->current=false; pick(0);
            assert files.opens==3 && files.outputs==1 && files.writes==1 && files.data.length>0;
            assert read(new ByteArrayInputStream(files.data)).get("value.size").equals(60);
            assert Toast.text==null;
            current=true; a.account=1; Toast.text=null;
            files.data=new byte[0]; files.opening=()->a.account=2; pick(0);
            assert files.opens==6 && files.outputs==2 && files.writes==2 && files.data.length>0;
            assert read(new ByteArrayInputStream(files.data)).get("value.size").equals(60);
            assert Toast.text==null;
            files.opening=null; a.account=1; Toast.text=null;
            files.data=existing.clone(); prefs.reading=()->failStillCurrent=true; pick(0);
            assert files.opens==6 && files.outputs==2 && files.writes==2 && Arrays.equals(files.data,existing);
            assert Toast.text.contains("Could not confirm");
            prefs.reading=null; failStillCurrent=false; Toast.text=null;
            files.data=new byte[0]; files.opening=()->failStillCurrent=true; pick(0);
            assert files.opens==9 && files.outputs==3 && files.writes==3 && files.data.length>0;
            assert read(new ByteArrayInputStream(files.data)).get("value.size").equals(60);
            assert Toast.text.contains("exported");
            break;
        default: throw new AssertionError(test);
        }
    }
}
"""
