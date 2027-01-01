# SPDX-License-Identifier: GPL-2.0-or-later
"""用宿主来电分支、预通知回调和启动检查重放等待用户确认时的来电。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import jdk_bin, patched_sources


def source(m, v, p, h):
    def part(src, start, end, offset=0):
        i = src.index(start, offset)
        return src[i:src.index(end, i)]

    # 旧版没有登记方法，保留其原来的实例等待位。
    owner = ("private boolean pendingRouteStart; static TL_phone.PhoneCall callIShouldHavePutIntoIntent;" if "// 来电登记开始" not in v
             else part(v, "// 来电登记开始", "// 来电登记结束"))
    pieces = {
        "OWNER": owner,
        "UPDATE": part(m, "if (svc != null ||", "\n                    } else if (baseUpdate instanceof TL_update.TL_updateDialogUnreadMark)",
                       m.index('FileLog.e("updatePhoneCall: svc="')),
        "START": part(v, "public int onStartCommand(", "classGuid = ConnectionsManager.generateClassGuid();"),
        "TAKE": (part(v, "privateCall = callIShouldHavePutIntoIntent;", "if (instantAccept)")
                 if "// 来电登记开始" not in v else ""),
        "EVENT": part(v, "public void onCallUpdated(", "if (privateCall == null)"),
        "PRE": part(p, "public static TL_phone.PhoneCall pendingCall;", "public static boolean isVideo()"),
        "HANG": part(p, "public static void dismiss(Context context, boolean answered)",
                     "AndroidUtilities.runOnUIThread(", p.index("public static void dismiss(Context context, boolean answered)")),
        "NEXT": part(h, "VoIPService.callIShouldHavePutIntoIntent == null", ") {"),
    }
    code = JAVA
    for key, snippet in pieces.items():
        code = code.replace("@" + key + "@", snippet)
    return code


class IncomingCallTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        paths = ("messenger/MessagesController", "messenger/voip/VoIPService",
                 "messenger/voip/VoIPPreNotificationService", "ui/Components/voip/VoIPHelper")
        code = source(*patched_sources(*(prefix + path + ".java" for path in paths)))
        tmp = tempfile.TemporaryDirectory(prefix="illgram-incoming-")
        cls.addClassCleanup(tmp.cleanup)
        cls.out = Path(tmp.name)
        java = cls.out / "Probe.java"
        java.write_text(code, encoding="utf-8")
        cls.jdk = jdk_bin()
        subprocess.run([cls.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", cls.out, java], cwd=cls.out, check=True, timeout=25)

    def check_events(self, *cases):
        for case in cases:
            with self.subTest(case=case):
                result = subprocess.run([self.jdk / "java", "-ea", "-cp", self.out, "Probe", case],
                                        cwd=self.out, text=True, capture_output=True, timeout=10)
                self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_pending_dial_busy_before_registration(self):
        self.check_events("25", "26", "31", "32", "33", "cross")

    def test_discard_matches_account_and_call(self):
        self.check_events("account", "number", "update")

    def test_late_pre_notification_result(self):
        self.check_events("late", "error", "dismissed")

    def test_failure_releases_only_owner(self):
        self.check_events("failed-start", "failed-ack", "other-slot", "failed-open")

    def test_incoming_first_and_service_handoff(self):
        self.check_events("reverse", "handoff", "active", "self")


JAVA = r"""
import java.util.*;
class Probe {
    static class BuildVars { static boolean LOGS_ENABLED=false; }
    static class Build { static class VERSION { static int SDK_INT=33; } static class VERSION_CODES { static int O=26; } }
    static class FileLog { static void e(Object s){} static void d(Object s){} static void w(Object s){} }
    static class Intent {
        Map<String,Object> extras=new HashMap<>();
        Intent(Context c,Class<?> type){}
        Intent putExtra(String k,Object v){ extras.put(k,v);return this; }
        boolean hasExtra(String k){return extras.containsKey(k);}
        int getIntExtra(String k,int d){return (int)extras.getOrDefault(k,d);}
        long getLongExtra(String k,long d){return (long)extras.getOrDefault(k,d);}
        boolean getBooleanExtra(String k,boolean d){return (boolean)extras.getOrDefault(k,d);}
    }
    static class ApplicationLoader {
        static Context applicationContext=new Context();
        static boolean mainInterfacePaused=false,isScreenOn=true;
    }
    static class Context {
        static int NOTIFICATION_SERVICE=1,KEYGUARD_SERVICE=2;
        Object getSystemService(int k){return new NotificationManager();}
        void startForegroundService(Intent i){events.add("前台启动");startService(i);}
        void startService(Intent i){if(failStart) throw new IllegalStateException();
            if(deferStart) queued=i;
            else service.onStartCommand(i,0,2);}
    }
    static class NotificationManager { void cancel(int id) {} void notify(int id,Object o){events.add("预通知响铃");} }
    static class KeyguardManager { boolean inKeyguardRestrictedInputMode(){return false;} }
    static class XiaomiUtilities { static int OP_SHOW_WHEN_LOCKED;static boolean isMIUI(){return false;} static boolean isCustomPermissionGranted(int v){return true;} }
    static class AndroidUtilities { static void runOnUIThread(Runnable r){r.run();} }
    static class TLRPC {
        static class TL_inputPhoneCall {long access_hash,id;}
        static class TL_phoneCallDiscardReasonBusy {}
        static class Updates {}
    }
    static class TL_phone {
        static class PhoneCall {long id,access_hash,admin_id=91,participant_id=17;boolean video;}
        static class TL_phoneCallDiscarded extends PhoneCall {}
        static class receivedCall { TLRPC.TL_inputPhoneCall peer; }
        static class discardCall extends receivedCall { TLRPC.TL_phoneCallDiscardReasonBusy reason; }
    }
    static class MessagesController {
        static Map<Integer,MessagesController> accounts=new HashMap<>();
        boolean ignoreSetOnline;
        static MessagesController getInstance(int slot) {return accounts.computeIfAbsent(slot, k->new MessagesController());}
    }
    static class UserConfig { static int selectedAccount=2, MAX_ACCOUNT_COUNT=200;
        static boolean isAccountSlotInUse(int slot){return slot==199 || slot==2;} long getClientUserId(){return 17;} }
    static class User {long id;}
    static class State { State(int a,long u,TL_phone.PhoneCall c){} void destroy(){} }
    static class VoIPPreNotificationService {
        static Object makeNotification(Context c,int a,long u,long id,boolean v){return new Object();}
        static void startRinging(Context c,int a,long u){}
        @PRE@
        static void stopRinging(){}
        @HANG@
            }
        }
    }
    interface Reply { void run(Object response,Object error); }
    static class ConnectionsManager {
        int account;
        static final int RequestFlagFailOnServerErrors=1;
        static ConnectionsManager getInstance(int account){var cm=new ConnectionsManager();cm.account=account;return cm;}
        void sendRequest(TL_phone.receivedCall r,Reply cb,int f){ack=cb;events.add("预通知等待"+account+"/"+r.peer.id);}
        void sendRequest(TL_phone.discardCall r,Reply cb){events.add("回忙"+account+"/"+r.peer.id);}
    }
    static class VoIPService {
        static int ID_INCOMING_CALL_PRENOTIFICATION=1,START_NOT_STICKY=2;
        static VoIPService sharedInstance;
        @OWNER@
        int currentAccount; boolean routeClosed; User user;
        TL_phone.PhoneCall privateCall;
        boolean videoCall,isVideoAvailable,isBtHeadsetConnected,isHeadsetPlugged;
        void setAudioOutput(int value) {}
        void stopSelf(int startId) {}
        void stopSelf() {}
        static VoIPService getSharedInstance(){return sharedInstance;}
        User getUser(){return user;} int getAccount(){return currentAccount;}
        boolean blockUnreadyTorCall(){return false;} boolean watchingRtmpOnly(long chat){return false;}
        boolean allowCallRoute(boolean group,Runnable r){if(approved)return true; retry=r;return false;}
        @START@
            sharedInstance=this;
            if (intent.getBooleanExtra("is_outgoing",false)) events.add("群通话已启动");
            else {
                @TAKE@
                events.add("来电已接管");
            }
            return START_NOT_STICKY;
        }
        @EVENT@
            events.add("处理私聊更新");
        }
    }
    static VoIPService service=new VoIPService();
    static boolean approved,failStart,deferStart;
    static Intent queued;
    static Runnable retry;
    static Reply ack;
    static List<String> events=new ArrayList<>();
    int currentAccount;
    boolean ignoreSetOnline,notificationsDisabled=false,callStateIsIdle=true;
    UserConfig getUserConfig(){return new UserConfig();}
    ConnectionsManager getConnectionsManager(){return ConnectionsManager.getInstance(currentAccount);}
    void processUpdates(TLRPC.Updates v,boolean b){}
    void update(int account,long number,boolean requested){
        update(account,number,requested,!requested);
    }
    void update(int account,long number,boolean requested,boolean ended){
        currentAccount=account;
        TL_phone.PhoneCall call=ended?new TL_phone.TL_phoneCallDiscarded():new TL_phone.PhoneCall();
        call.id=number;
        VoIPService svc=VoIPService.getSharedInstance();
        do {
          if(requested){
              @UPDATE@
        } while(false);
    }
    static void outgoing(){
        Intent intent=new Intent(ApplicationLoader.applicationContext,VoIPService.class);
        service.onStartCommand(intent.putExtra("account",2).putExtra("is_outgoing",true).putExtra("chat_id",88L),0,1);
    }
    static boolean canCall(){return VoIPService.getSharedInstance()==null && @NEXT@;}
    static long pending(){var p=VoIPService.callIShouldHavePutIntoIntent;return p==null?-1:p.id;}
    static long pre(){var p=VoIPPreNotificationService.pendingCall;return p==null?-1:p.id;}
    static void report(){System.out.println(events+" 待接="+pending()+" 预通知="+pre()+" 可重拨="+canCall());}
    public static void main(String[] args) {
        Probe p=new Probe(); String test=args[0];long id=7000000009L;
        if(test.equals("active")||test.equals("self")){
            VoIPService.sharedInstance=service;
            service.currentAccount=2;
            service.user=new User();
            service.user.id=test.equals("self")?17:91;
            p.update(199,id,true);
            assert pending()==-1 && pre()==-1;
            assert events.contains("回忙199/"+id)==test.equals("active") : "同机呼叫例外已改变";
        }else if(test.equals("handoff")||test.equals("failed-open")){
            p.update(2,id,true);ack.run(null,null);
            assert pre()==id;
            failStart=test.equals("failed-open");deferStart=true;
            boolean opened=VoIPPreNotificationService.open(ApplicationLoader.applicationContext);
            if(failStart){assert !opened && canCall() && pre()==-1;return;}
            assert opened && pre()==-1 && pending()==id && queued.getLongExtra("call_id",0)==id;
            service.onStartCommand(queued,0,2);
            assert pending()==-1 && service.privateCall.id==id && service.currentAccount==2;
        }else if(test.equals("other-slot")||test.equals("failed-ack")||test.equals("dismissed")){
            p.update(2,id,true);
            MessagesController.getInstance(2).ignoreSetOnline=true;
            MessagesController.getInstance(199).ignoreSetOnline=true;
            if(test.equals("failed-ack"))ack.run(null,new Object());
            else p.update(2,id,false);
            if(test.equals("dismissed")) ack.run(null,null);
            assert canCall() && pre()==-1 : "错误或已结束的预通知残留";
            assert !MessagesController.getInstance(2).ignoreSetOnline;
            assert MessagesController.getInstance(199).ignoreSetOnline : "其他账号的状态被清理";
        }else if(test.equals("update")){
            p.update(2,id,true);
            var owned=VoIPService.callIShouldHavePutIntoIntent;
            p.update(199,id,false,false);
            assert VoIPService.callIShouldHavePutIntoIntent==owned : "相同编号的其他账号来电覆盖待接";
            p.update(2,id+1,false,false);
            assert VoIPService.callIShouldHavePutIntoIntent==owned : "相同账号的其他来电覆盖待接";
            p.update(2,id,false,false);
            assert VoIPService.callIShouldHavePutIntoIntent!=owned && pending()==id : "当前来电未更新";
        }else if(Character.isDigit(test.charAt(0))||test.equals("cross")){
            Build.VERSION.SDK_INT=test.equals("cross")?31:Integer.parseInt(test);
            int slot=test.equals("cross")?199:2;
            outgoing();assert retry!=null && VoIPService.sharedInstance==null;
            p.update(slot,id,true);
            boolean registered=pending()!=-1 || pre()!=-1;
            approved=true;retry.run();
            p.update(slot,id,false);
            VoIPService.sharedInstance=null;
            report();
            assert canCall() : "入群时挂断的来电残留，阻止再次拨号";
            assert !registered : "等待拨号时错误登记了新来电";
            assert events.contains("回忙"+slot+"/"+id) : "等待确认时未给来电回忙";
        }else if(test.equals("failed-start")){
            Build.VERSION.SDK_INT=31;failStart=true;
            p.update(2,id,true);report();assert canCall() : "启动异常后仍占用待接";
        }else if(test.equals("reverse")){
            p.update(2,id,true);outgoing();report();assert retry==null : "预通知已登记，后到外拨仍进入等待";
        }else{
            p.update(2,id,true);Reply old=ack;
            if(test.equals("account")||test.equals("number")){
                p.update(test.equals("account")?199:2,test.equals("account")?id:id+1,false);
                report();assert pending()==id && pre()==id : "其他账号或其他通话的挂断清理了当前来电";
            }else{
                p.update(2,id,false);p.update(199,id+1,true);
                old.run(null,test.equals("error")?new Object():null);
                report();assert pre()==id+1 && pending()==id+1 : "迟到的确认回调覆盖新预通知";
            }
        }
    }
}
"""
