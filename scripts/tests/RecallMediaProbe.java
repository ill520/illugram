// SPDX-License-Identifier: GPL-2.0-or-later
// Synthetic JVM fixtures. test_recall_media.py inserts the production class and message checks.
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

public class RecallMediaProbe {
  static final int PHOTO = 1, FILE = 2, MAX_BYTES = 8 * 1024 * 1024;
  static final Context app = new Context();
  static final State state = new State();
  static final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
  static final Thread ui = Thread.currentThread();
  static final File cache = new File("cache").getAbsoluteFile();
  static final File external = new File("files").getAbsoluteFile();
  static final File photos = new File(external, "Telegram/Telegram Images");
  static final File docs = new File(external, "Telegram/Telegram Documents");
  static final File named = new File(external, "Telegram/Telegram Files");
  static final byte[] body = "仅本机查看的合成测试".getBytes(StandardCharsets.UTF_8);
  static final File doc = new File(docs,"2_101.txt");
  static final File photo = new File(photos,"-102_120.jpg");
  static final String ghost = "合成标记";

  // PRODUCTION
  static class UiText { static String pick(String a, String b) {return a;} }
  static class Build { static class VERSION { static int SDK_INT=34; } }
  static class Manifest { static class permission {static String WRITE_EXTERNAL_STORAGE="WRITE";} }
  static class PackageManager {static int PERMISSION_GRANTED=0;}
  static class Context {
    int permission=-1, requests;
    Context getApplicationContext() {return this;}
    int checkSelfPermission(String name) {assert Thread.currentThread()==ui;return permission;}
    void requestPermissions(String[] permissions,int code) {
      assert code==4 && Arrays.equals(permissions,new String[]{"WRITE"});
      requests++;
    }
    File getCacheDir() {return cache;}
    File[] getExternalCacheDirs() {return new File[]{null};}
    File[] getExternalFilesDirs(String type) {return new File[]{external};}
    boolean isFinishing() {return false;} boolean isDestroyed() {return false;}
  }
  static class ApplicationLoader {static Context applicationContext = app;}
  static class Toast {
    static String last;
    static final int LENGTH_SHORT=0;
    static int shown;
    static Toast makeText(Context context,String hint,int duration) {
      assert !hint.contains(ghost) && Thread.currentThread()==ui;
      last=hint;
      return new Toast();
    }
    void show(){shown++;}
  }
  static class Row {
    String fileName="原件.zip";
    int kind, id = 17, date = 200;
    long received = 400, peer = 10, sender = 10;
    Row(int kind) {this.kind = kind;}
  }
  static class State {
    int slot = 0, photos = 100, filesSince = 100;
    long uid = 11;
    String epoch = "epoch", owner = "owner";
    Row row;
    int floor;
    int floor(long peer){return floor;}
    boolean active = true, valid = true;
    boolean current(){return valid;} boolean enabled(){return active;}
    boolean sameVault(State now){return now!=null && epoch.equals(now.epoch) && owner.equals(now.owner);}
    State live(){State now=RecallSettings.active(slot);return sameVault(now)?now:null;}
    boolean permits(State now,int scope){
      assert scope==(row.kind==PHOTO?4:5);
      return now!=null && (scope==4?photos>0 && photos==now.photos:filesSince>0 && filesSince==now.filesSince);
    }
    State files(){return this;}
    Row get(long peer,int id){return row;}
  }
  static class RecallSettings {
    static Executor IO=job->queue.add(()->runReader(job));
    static State status(int slot){return slot==state.slot?state:null;}
    static State active(int slot){return slot == state.slot && state.active ? state : null;}
    static int errors;
    static void failure(State s){errors++;}
  }
  static class RecallAttachment {
    static int writes, reads, kind;
    static byte[] saved;
    RecallAttachment(Context c,String epoch,String owner){assert c == app && epoch.equals("epoch") && owner.equals("owner");}
    void put(long peer,int id,int k,byte[] data){
      assert peer == 10 && id == 17;
      kind = k; saved = data.clone(); writes++;
    }
    byte[] get(long peer,int id,int k){
      assert peer == 10 && id == 17 && k == kind;
      reads++; return saved == null ? null : saved.clone();
    }
  }
  static class RecallExport {
    static Runnable interrupt;
    static int calls, published;
    static byte[] data;
    static String save(Context context,boolean photo,String name,byte[] bytes,Callable<Boolean> allowed) throws Exception {
      calls++;
      assert Thread.currentThread()!=ui && context==app && photo==(state.row.kind==PHOTO);
      assert name.equals(state.row.fileName) && Arrays.equals(bytes,RecallAttachment.saved);
      data=bytes;
      assert allowed.call();
      if (interrupt!=null) AndroidUtilities.runOnUIThread(interrupt);
      if (!allowed.call()) throw new IOException();
      published++;
      return "saved";
    }
  }
  static class DialogObject {
    static boolean isUserDialog(long p){return p > 0 && p < (1L << 61);}
    static boolean isChatDialog(long p){return p < 0;}
  }
  static class UserObject {
    static final long VERIFY = 490001, OAUTH = 490002;
    static boolean isService(long p){return p == 777000;}
  }
  static class MgVaultCrypto {static boolean isVaultMessage(String text){return text.startsWith("vault:");}}
  static class TLRPC {
    static class Peer {long user_id, chat_id, channel_id;}
    static class TL_peerUser extends Peer {TL_peerUser(long id){user_id=id;}}
    static class TL_peerChannel extends Peer {}
    static class TL_peerChat extends Peer {}
    static class MessageEntity {}
    static class TL_messageEntitySpoiler extends MessageEntity {}
    static class Message {
      int id=17, date=200, send_state, ttl_period, ttl, destroyTime, expire_date, quick_reply_shortcut_id;
      long dialog_id=10, destroyTimeMillis, grouped_id, via_bot_id, via_business_bot_id, paid_message_stars;
      boolean out, post, noforwards, from_scheduled, offline, paid_suggested_post_stars, paid_suggested_post_ton;
      int edit_date, report_delivery_until_date, schedule_repeat_period;
      Object suggested_post, action, fwd_from, reply_markup, rich_message;
      Peer from_id=new TL_peerUser(10), peer_id=new TL_peerUser(10), saved_peer_id, guestchat_via_from;
      MessageMedia media;
      String message="";
      List<Object> restriction_reason=new ArrayList<>();
      List<MessageEntity> entities=new ArrayList<>();
    }
    static class TL_message extends Message {}
    static class TL_message_secret extends TL_message {}
    static class MessageMedia {
      int flags=1, ttl_seconds, video_timestamp;
      long stars_amount;
      boolean nopremium, live_photo, video, voice, round, spoiler;
      String attachPath;
      Photo photo, video_cover;
      Document document;
      List<Object> extended_media=new ArrayList<>(), alt_documents=new ArrayList<>();
    }
    static class TL_messageMediaPhoto extends MessageMedia {TL_messageMediaPhoto(){photo=new TL_photo();}}
    static class TL_messageMediaDocument extends MessageMedia {TL_messageMediaDocument(){document=new TL_document();}}
    static class DocumentAttribute {}
    static class TL_documentAttributeFilename extends DocumentAttribute {String file_name="记录.txt";}
    static class Document {
      long id=101, size=body.length;
      int dc_id=2;
      String mime_type="text/plain", localPath;
      byte[] key, iv;
      List<DocumentAttribute> attributes=new ArrayList<>(List.of(new TL_documentAttributeFilename()));
      List<Object> video_thumbs=new ArrayList<>();
    }
    static class TL_document extends Document {}
    static class Photo {
      long id=102;
      int dc_id=2;
      ArrayList<PhotoSize> sizes=new ArrayList<>(List.of(new TL_photoSizeProgressive()));
      List<Object> video_sizes=new ArrayList<>();
    }
    static class TL_photo extends Photo {}
    static class PhotoSize {
      int size=300, w=16, h=12;
      String type="x";
      FileLocation location=new TL_fileLocationToBeDeprecated();
    }
    static class TL_photoSize extends PhotoSize {}
    static class TL_photoSizeProgressive extends PhotoSize {}
    static class FileLocation {long volume_id=-102;int local_id='x';byte[] key,iv;}
    static class TL_fileLocationToBeDeprecated extends FileLocation {}
  }
  static class MessageObject {
    static final int TYPE_FILE = 9;
    TLRPC.Message messageOwner=new TLRPC.TL_message();
    boolean mgDeletedGhost=true, scheduled, isRestrictedMessage;
    String mgVaultText;
    int currentAccount, illgramRecallKind=FILE;
    long illgramRecallTime=400;
    int getId(){return messageOwner.id;} long getDialogId(){return messageOwner.dialog_id;}
    static long getPeerId(TLRPC.Peer p){return p.user_id-p.channel_id-p.chat_id;}
    static boolean isEphemeral(TLRPC.Message m){return m.expire_date!=0;}
  }
  static class PrivateRecalls {
    // PREDICATES
    static boolean storage=true, ui=true;
    interface Listener {void reset(int slot,long peer,Set<Integer> ids);}
    static Listener listener;
    static void observe(Listener l){listener=l;}
    static void detach(Listener l){if(listener==l)listener=null;}
    static boolean allowedNow(State s,long peer){return ui && (peer==10 || peer==-8);}
    static boolean eligible(State s,long peer,MessagesStorage db){return storage && (peer==10 || peer==-8);}
  }
  static class UserConfig {static int selectedAccount;}
  static class MessagesStorage {
    static MessagesStorage getInstance(int slot){return new MessagesStorage();}
    MessagesStorage getStorageQueue(){return this;}
    static boolean reject;
    boolean postRunnable(Runnable r){return !reject && queue.add(r);}
  }
  static class AndroidUtilities {
    static int getPhotoSize(boolean high){return high ? 2560 : 1280;}
    static int getPhotoSize(){return 1280;}
    static int dp(int px){return px;}
    static void runOnUIThread(Runnable r){queue.add(r);}
  }
  static class FilePathDatabase {
    static class FileMeta {long dialogId;int messageId, messageType;}
    static File registered;
    static int mid=17, type=MessageObject.TYPE_FILE;
    static long peer=10;
    FilePathDatabase getQueue(){return this;}
    boolean postRunnable(Runnable task){task.run();return true;}
    void ensureDatabaseCreated(){}
    String getPath(long id,int dc,int kind,boolean queued){
      assert id==101 && dc==2 && kind==FileLoader.MEDIA_DIR_DOCUMENT;
      return registered==null ? null : registered.getPath();
    }
    FileMeta getFileDialogId(File file, FileMeta meta){
      assert registered.equals(file);
      meta.dialogId=peer;meta.messageId=mid;meta.messageType=type;return meta;
    }
  }
  static class FileLoader {
    static final int MEDIA_DIR_CACHE=4, MEDIA_DIR_IMAGE=0, MEDIA_DIR_DOCUMENT=3, MEDIA_DIR_FILES=5;
    FilePathDatabase getFileDatabase(){return new FilePathDatabase();}
    static File folder=docs;
    static String name="2_101.txt";
    static boolean loading;
    static FileLoader getInstance(int slot){assert slot==0;return new FileLoader();}
    static File checkDirectory(int type){return type==4 ? cache : type==0 ? photos : type==5 ? named : folder;}
    boolean isLoadingFile(String key){return loading;}
    static String getAttachFileName(TLRPC.Document d){return name;}
    static String getAttachFileName(TLRPC.PhotoSize s){return s.location.volume_id+"_"+s.location.local_id+".jpg";}
    static TLRPC.PhotoSize getClosestPhotoSizeWithSize(ArrayList<TLRPC.PhotoSize> sizes,int side,
        boolean small,Object ignore,boolean ignoreStripped){
      assert ignoreStripped;
      TLRPC.PhotoSize best=null;
      for(TLRPC.PhotoSize candidate:sizes)if(best==null || Math.max(candidate.w,candidate.h)<=side
          && Math.max(candidate.w,candidate.h)>Math.max(best.w,best.h))best=candidate;
      return best;
    }
  }
  static class OsConstants {
    static int O_RDONLY=0, O_CLOEXEC=1, O_NOFOLLOW=2, O_NONBLOCK=4, ENOENT=2;
    static boolean S_ISREG(int mode){return mode==1;}
  }
  static class ErrnoException extends Exception {int errno;}
  static class StructStat {
    long st_ino, st_nlink, st_size, st_ctime, st_mtime, st_dev;
    int st_mode;
    StructStat(Path file) throws IOException {
      Map<String,Object> m = Files.readAttributes(file, "unix:ino,nlink,size,dev", LinkOption.NOFOLLOW_LINKS);
      st_ino=((Number)m.get("ino")).longValue(); st_nlink=((Number)m.get("nlink")).longValue();
      st_size=((Number)m.get("size")).longValue();st_dev=((Number)m.get("dev")).longValue();
      st_mode=Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ? 1 : 0;
    }
  }
  static class Os {
    static int opens, stats;
    static boolean replaced, hideDuringRead;
    static FileInputStream in;
    static Path path;
    static StructStat unlinked;
    static StructStat lstat(String name) throws IOException,ErrnoException{return new StructStat(Path.of(name));}
    static FileDescriptor open(String name,int flags,int mode) throws IOException {
      assert flags==7; opens++; stats=0; path=Path.of(name);
      in=new FileInputStream(name);return in.getFD();
    }
    static StructStat fstat(FileDescriptor fd) throws IOException {
      StructStat s=unlinked==null ? new StructStat(path) : unlinked;
      if (++stats==2 && replaced) s.st_ino++;
      return s;
    }
    static int read(FileDescriptor fd,byte[] bytes,int offset,int count) throws IOException {
      if(hideDuringRead)state.floor=17;
      return in.read(bytes,offset,Math.min(7,count));
    }
    static void close(FileDescriptor fd) throws ErrnoException{
      try { in.close(); } catch (IOException e) { throw new ErrnoException(); }
    }
  }
  static class Bitmap {}
  static class BitmapFactory {
    static class Options {int outWidth,outHeight,inSampleSize;boolean inJustDecodeBounds;String outMimeType;}
    static Bitmap decodeByteArray(byte[] bytes,int off,int length,Options options){
      try {
        BufferedImage pic=ImageIO.read(new ByteArrayInputStream(bytes));
        if(pic==null)return null;
        options.outMimeType="image/jpeg";options.outWidth=pic.getWidth();options.outHeight=pic.getHeight();
        return options.inJustDecodeBounds ? null : new Bitmap();
      } catch(IOException bad){return null;}
    }
  }
  static class ImageView {
    Bitmap image;
    ImageView(Context c){} void setAdjustViewBounds(boolean b){} void setMaxHeight(int h){}
    void setContentDescription(String label){} void setImageBitmap(Bitmap b){image=b;}
  }
  // 默认是开关关闭、没有密码锁，旧用例沿用原来的保护要求。
  static class IllgramFeatures {static boolean on(String key){assert key.equals("screenshots");return Boolean.getBoolean("capture");}}
  static class SharedConfig {
    static String passcodeHash=Boolean.getBoolean("locked")?"hash":"";
    static boolean allowScreenCapture=Boolean.getBoolean("lockCapture");
  }
  static boolean guarded(){return !Boolean.getBoolean("capture") || Boolean.getBoolean("locked") && !Boolean.getBoolean("lockCapture");}
  static class WindowManager {static class LayoutParams {static final int FLAG_SECURE=8192;}}
  static class AlertDialog {
    static int ALERT_TYPE_MESSAGE;
    AlertDialog(){}
    AlertDialog(Context c,int type){}
    interface Action {void onClick(AlertDialog source,int which);}
    Action positive,neutral;
    void setTitle(String label){}
    void setMessage(String text){message=text;}
    void setNegativeButton(String text,Object callback){}
    void setPositiveButton(String text,Action callback){positive=callback;}
    boolean showing, secure;
    String message; ImageView picture;
    Runnable closed;
    boolean isShowing(){return showing;}
    void dismiss(){showing=false;closed.run();}
    AlertDialog getWindow(){return this;}
    void addFlags(int value){secure=value==8192;}
    static class Builder {
      AlertDialog box=new AlertDialog();
      Builder(Context c){} void setTitle(String label){} void setNegativeButton(String label,Object v){}
      void setNeutralButton(String label,Action callback){box.neutral=callback;}
      void setView(ImageView v){box.picture=v;}
      void setMessageTextViewClickable(boolean value){assert !value;}
      void setMessage(String text){box.message=text;}
      AlertDialog create(){return box;}
    }
  }
  static class ChatActivity {
    static final int MODE_DEFAULT=0;
    MessageObject item=new MessageObject();
    AlertDialog box;
    boolean isTopic, paused, reject, detached;
    Context getParentActivity(){assert Thread.currentThread()==ui;return detached?null:app;}
    int getCurrentAccount(){return 0;} long getDialogId(){return item.getDialogId();} int getChatMode(){return 0;}
    boolean isInPreviewMode(){return false;} boolean isThreadChat(){return false;}
    boolean mgAdapterUsable(){return !detached;} boolean isPaused(){return paused;}
    Map<Integer,MessageObject> mgMessagesDict0(){return detached?Map.of():Map.of(17,item);}
    AlertDialog getVisibleDialog(){return box;}
    AlertDialog showDialog(AlertDialog d, java.util.function.Consumer<AlertDialog> closed){
      if(reject)return null;
      assert d.secure==guarded():"副本弹窗的截图保护与开关不一致";box=d;d.showing=true;d.closed=()->{closed.accept(d);box=null;};return d;
    }
  }

  static void drain(){while(!queue.isEmpty())queue.remove().run();}
  // 保留原有可控时序，读取时只处理后台正在等待的策略复核，展示回调留给下一步。
  static void runReader(Runnable job) {
    FutureTask<Void> reader=new FutureTask<>(job,null);
    Thread thread=new Thread(reader);
    thread.start();
    try {
      long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
      while(!reader.isDone()){
        assert System.nanoTime()<end : "读取超时";
        if(queue.peek() instanceof FutureTask<?>)queue.remove().run();
        else thread.join(2);
      }
      reader.get();
    }catch(Exception e){
      throw new AssertionError(e);
    }
  }

  static void protectedBeforeRead(boolean save,boolean db) throws Exception {
    Files.write(doc.toPath(),body);
    state.row=new Row(FILE);assert saveCached(state,state.row,document());
    ChatActivity host=new ChatActivity();
    if(save){
      RecallMedia.confirmSave(host,host.item);
      host.box.positive.onClick(host.box,1);
      queue.remove().run();
    }else RecallMedia.preview(host,host.item);
    queue.remove().run();
    queue.remove().run();
    assert !queue.isEmpty() && RecallAttachment.reads==0 && PrivateRecalls.listener!=null;
    if(db)PrivateRecalls.storage=false;
    else PrivateRecalls.ui=false;
    drain();
    assert RecallAttachment.reads==0 : "策略变化后仍然读取了附件";
    assert RecallExport.calls==0 && host.box==null && PrivateRecalls.listener==null;
    assert Toast.shown==1 && Toast.last.contains(save?"未能保存":"无法预览");
  }
  static TLRPC.Message document(){
    TLRPC.Message m=new TLRPC.TL_message();m.media=new TLRPC.TL_messageMediaDocument();return m;
  }
  static boolean saveCached(State s,Row row,TLRPC.Message m) throws IOException {
    try (RecallMedia.Pending source=RecallMedia.pin(s,row,m,System.nanoTime()+1_000_000_000L)) {
      return source!=null && RecallMedia.save(s,row,source);
    }
  }
  static void forbidden() throws Exception {
    Row row=new Row(FILE);
    assert RecallMedia.kind(state,10,document())==FILE;
    state.photos=0; assert RecallMedia.kind(state,10,document())==FILE;
    state.filesSince=0; assert RecallMedia.kind(state,10,document())==0;
    state.filesSince=100;
    for (java.util.function.Consumer<TLRPC.Message> corrupt : List.<java.util.function.Consumer<TLRPC.Message>>of(
        m->m.out=true,m->m.date=100,m->m.ttl=1,m->m.ttl_period=1,m->m.noforwards=true,
        m->m.media.ttl_seconds=1,m->m.media.flags|=4,m->m.media.spoiler=true,m->m.expire_date=1,
        m->m.media.document.key=new byte[1],m->m.media.document.size=MAX_BYTES+1,
        m->m.media.document.size=0,m->m.media.document.localPath=doc.getPath(),
        m->m.media.attachPath=doc.getPath(),m->m.media.voice=true,m->m.media.round=true,
        m->m.media.video=true,m->m.media.live_photo=true,m->m.media.stars_amount=1,
        m->m.media.document.attributes.add(new TLRPC.DocumentAttribute()),m->m.media.document.mime_type="audio/ogg",
        m->m.message="vault:sample",m->m.media.alt_documents.add(new Object()),m->m.from_id.user_id=11,
        m->m.entities.add(new TLRPC.TL_messageEntitySpoiler()),m->m.grouped_id=77,m->m.fwd_from=new Object())) {
      TLRPC.Message m=document();corrupt.accept(m);
      assert !saveCached(state,row,m);
    }
    TLRPC.Message secret=new TLRPC.TL_message_secret(); secret.media=document().media;
    assert !saveCached(state,row,secret);
    assert RecallMedia.kind(state,1L<<62,document())==0;
    TLRPC.Message m=document();m.dialog_id=-8;m.peer_id=new TLRPC.TL_peerChat();m.peer_id.chat_id=8;
    assert RecallMedia.kind(state,-8,m)==FILE;
    m.post=true;m.from_id=null;m.peer_id=new TLRPC.TL_peerChannel();m.peer_id.channel_id=8;
    assert RecallMedia.kind(state,-8,m)==FILE;
    m.noforwards=true;assert RecallMedia.kind(state,-8,m)==0;
    assert Os.opens==0 && RecallAttachment.writes==0;
  }
  static void paths() throws Exception {
    Row row=new Row(FILE); TLRPC.Message m=document();
    assert !saveCached(state,row,m);
    Files.write(doc.toPath(),Arrays.copyOf(body,body.length-1));
    assert !saveCached(state,row,m);
    Files.write(doc.toPath(),body);
    FileLoader.loading=true; assert !saveCached(state,row,m); FileLoader.loading=false;
    for(String name: List.of("../2_101.txt","2_101.temp","2_101.txt.enc","2_102.txt",doc.getPath())){
      FileLoader.name=name;assert !saveCached(state,row,m);
    }
    FileLoader.name="2_101.txt";
    FileLoader.folder=Files.createDirectories(Path.of("public")).toFile().getAbsoluteFile();
    Path outside=new File(FileLoader.folder,FileLoader.name).toPath();Files.write(outside,body);
    assert !saveCached(state,row,m);
    FileLoader.folder=docs;
    Files.delete(doc.toPath());Files.createSymbolicLink(doc.toPath(),outside);
    assert !saveCached(state,row,m);
    Files.delete(doc.toPath());Files.createLink(doc.toPath(),outside);
    assert !saveCached(state,row,m);
    Files.delete(doc.toPath());Files.write(doc.toPath(),body);
    assert Os.opens==0;
    TLRPC.Message group=document();group.dialog_id=-8;group.peer_id=new TLRPC.TL_peerChat();group.peer_id.chat_id=8;
    Row groupRow=new Row(FILE);groupRow.peer=-8;
    state.floor=17;assert !saveCached(state,groupRow,group) && Os.opens==0;
    state.floor=16;Os.hideDuringRead=true;
    assert !saveCached(state,groupRow,group) && Os.opens==1;
    Os.hideDuringRead=false;state.floor=0;
    Os.replaced=true;assert !saveCached(state,row,m);Os.replaced=false;
    assert RecallAttachment.writes==0;
    Files.move(doc.toPath(),new File(cache,FileLoader.name).toPath());
    assert saveCached(state,row,m) && Arrays.equals(RecallAttachment.saved,body);
  }
  static void unlink() throws Exception {
    Files.write(doc.toPath(),body);
    Row row=new Row(FILE);
    int free=RecallMedia.slots.availablePermits();
    try (RecallMedia.Pending source=RecallMedia.pin(state,row,document(),System.nanoTime())) {
      assert source!=null && Os.in.getChannel().position()==0 && RecallAttachment.writes==0;
      // Keep the real stream open. Only the OS-specific fstat result needs a fixture.
      Os.unlinked=new StructStat(doc.toPath());
      Files.delete(doc.toPath());Os.unlinked.st_nlink=0;Os.unlinked.st_ctime++;
      assert RecallMedia.save(state,row,source) && Arrays.equals(RecallAttachment.saved,body);
    }
    assert !Os.in.getChannel().isOpen() && RecallMedia.slots.availablePermits()==free;
    Os.unlinked=null;
    Files.write(doc.toPath(),body);
    try (RecallMedia.Pending source=RecallMedia.pin(state,row,document(),System.nanoTime())) {
      Os.unlinked=new StructStat(doc.toPath());
      Files.delete(doc.toPath());Os.unlinked.st_nlink=0;
      Files.write(doc.toPath(),new byte[body.length]);
      assert !RecallMedia.save(state,row,source) && RecallAttachment.writes==1;
    }
    assert !Os.in.getChannel().isOpen() && RecallMedia.slots.availablePermits()==free;
  }
  static void namedDocument() throws Exception {
    assert named.mkdirs();
    File actual=new File(named,"记录 (1).txt");
    Files.write(actual.toPath(),body);
    Row row=new Row(FILE); TLRPC.Message m=document();
    assert !saveCached(state,row,m);
    FilePathDatabase.registered=actual; FilePathDatabase.peer=20;
    assert !saveCached(state,row,m);
    FilePathDatabase.peer=10; FilePathDatabase.mid=18;
    assert !saveCached(state,row,m);
    FilePathDatabase.mid=17; FilePathDatabase.type=0;
    assert !saveCached(state,row,m);
    FilePathDatabase.type=MessageObject.TYPE_FILE;
    File outside=new File(external,"other.txt");Files.write(outside.toPath(),body);
    FilePathDatabase.registered=outside;assert !saveCached(state,row,m);
    File link=new File(named,"link.txt");Files.createSymbolicLink(link.toPath(),outside.toPath());
    FilePathDatabase.registered=link;assert !saveCached(state,row,m);
    assert Os.opens==0;
    FilePathDatabase.registered=actual;
    assert RecallMedia.pin(state,row,m,System.nanoTime()-1)==null && Os.opens==0;
    assert saveCached(state,row,m) && Arrays.equals(RecallAttachment.saved,body) : "registered document lost";
  }
  static void sizes() throws Exception {
    ImageIO.setUseCache(false);
    TLRPC.Message m=new TLRPC.TL_message();m.media=new TLRPC.TL_messageMediaPhoto();
    TLRPC.PhotoSize small=m.media.photo.sizes.get(0), big=new TLRPC.TL_photoSizeProgressive();
    small.type="y";small.location.local_id='y';small.w=1280;small.h=960;
    big.type="w";big.location.local_id='w';big.w=2560;big.h=1920;
    m.media.photo.sizes.add(big);
    File local=new File(photos,"-102_121.jpg");
    ImageIO.write(new BufferedImage(small.w,small.h,BufferedImage.TYPE_INT_RGB),"jpg",local);
    byte[] jpeg=Files.readAllBytes(local.toPath());small.size=jpeg.length;
    Row row=new Row(PHOTO);
    assert saveCached(state,row,m) && Arrays.equals(RecallAttachment.saved,jpeg) : "1280 download lost";
    small.size++;assert !saveCached(state,row,m);
    small.size--;small.type="s";small.location.local_id='s';
    Files.move(local.toPath(),new File(photos,"-102_115.jpg").toPath());
    assert !saveCached(state,row,m);
  }
  static void photo() throws Exception {
    ImageIO.setUseCache(false);
    ImageIO.write(new BufferedImage(16,12,BufferedImage.TYPE_INT_RGB),"jpg",photo);
    byte[] jpeg=Files.readAllBytes(photo.toPath());
    Row row=state.row=new Row(PHOTO);
    TLRPC.Message m=new TLRPC.TL_message();m.media=new TLRPC.TL_messageMediaPhoto();
    assert RecallMedia.captionPhoto(m.media);
    m.media.live_photo=true;assert !RecallMedia.captionPhoto(m.media);m.media.live_photo=false;
    m.media.stars_amount=1;assert !RecallMedia.captionPhoto(m.media);m.media.stars_amount=0;
    assert !RecallMedia.captionPhoto(document().media);
    TLRPC.PhotoSize size=m.media.photo.sizes.get(0);size.size=jpeg.length;
    state.filesSince=0;state.photos=0;assert !saveCached(state,row,m);state.photos=100;
    size.location.local_id=10;assert !saveCached(state,row,m);size.location.local_id='x';
    size.w=128;assert !saveCached(state,row,m);size.w=16;
    byte[] broken=jpeg.clone();broken[broken.length-1]=0;
    Files.write(photo.toPath(),broken);assert !saveCached(state,row,m);
    Files.write(photo.toPath(),jpeg);assert saveCached(state,row,m);
    assert Arrays.equals(RecallAttachment.saved,jpeg);
    ChatActivity host=new ChatActivity();host.item.illgramRecallKind=PHOTO;
    RecallMedia.preview(host,host.item);drain();
    assert host.box.isShowing() && host.box.picture.image!=null && host.box.message==null;
    AlertDialog picture=host.box;
    PrivateRecalls.listener.reset(0,10,Set.of(17));
    assert !picture.showing && host.box==null && PrivateRecalls.listener==null;
  }
  static void preview() throws Exception {
    Files.write(doc.toPath(),body);
    state.row=new Row(FILE);assert saveCached(state,state.row,document());
    for(int step=0;step<17;step++){
      ChatActivity host=new ChatActivity();int reads=RecallAttachment.reads;
      int shown=Toast.shown;
      if(step==9)state.row.peer=host.item.messageOwner.dialog_id=-8;
      if(step==10)state.active=false;
      if(step==11)host.item.currentAccount=1;
      if(step==12)host.reject=true;
      MessagesStorage.reject=step==16;
      RecallMedia.preview(host,host.item);
      if(step<=3){queue.remove().run();queue.remove().run();queue.remove().run();}
      switch(step){
        case 0:PrivateRecalls.ui=false;break;
        case 1:PrivateRecalls.storage=false;break;
        case 2:UserConfig.selectedAccount=1;break;
        case 3:host.item=new MessageObject();break;
        case 4:state.valid=false;break;
        case 5:state.filesSince=0;break;
        case 6:state.row.kind=PHOTO;break;
        case 7:PrivateRecalls.storage=false;break;
        case 8:PrivateRecalls.ui=false;break;
        case 9:state.floor=17;break;
        case 13:PrivateRecalls.listener.reset(0,10,Set.of(17));break;
        case 14:host.paused=true;break;
        case 15:host.item.messageOwner.dialog_id=11;break;
      }
      drain();assert host.box==null && PrivateRecalls.listener==null:step;
      assert Toast.shown==shown+(step==2 || step==14 || step==15 ? 0 : 1):step;
      if(Toast.shown!=shown)assert Toast.last.contains("无法预览"):step;
      assert RecallAttachment.reads==reads+(step<=3 || step==12?1:0);
      state.active=true;
      MessagesStorage.reject=false;
      PrivateRecalls.storage=PrivateRecalls.ui=state.valid=true; UserConfig.selectedAccount=0;
      state.filesSince=100;state.row.kind=FILE;state.row.peer=10;state.floor=0;
    }
    ChatActivity host=new ChatActivity();RecallMedia.preview(host,host.item);drain();
    assert host.box.isShowing() && host.box.message.contains(new String(body,StandardCharsets.UTF_8));
    assert RecallMedia.filePreview("%PDF-1.4".getBytes(StandardCharsets.UTF_8)).contains("仅文件信息");
    assert RecallMedia.filePreview(new byte[]{0,1,2}).startsWith("二进制");
    assert RecallMedia.filePreview("原文".repeat(6000).getBytes(StandardCharsets.UTF_8)).contains("仅显示开头");
    host.box.dismiss();assert PrivateRecalls.listener==null;
  }
  // 读取完成前连点只打开一份预览，关闭后仍可再次打开。
  static void doubleTap() throws Exception {
    Files.write(doc.toPath(),body);
    state.row=new Row(FILE);assert saveCached(state,state.row,document());
    ChatActivity host=new ChatActivity();
    for(int round=1;round<=2;round++){
      RecallMedia.preview(host,host.item);RecallMedia.preview(host,host.item);
      drain();
      assert host.box!=null && host.box.isShowing() && RecallAttachment.reads==round && Toast.shown==0
          : "连点误报或重复读取，读取="+RecallAttachment.reads+" 提示="+Toast.shown;
      host.box.dismiss();assert host.box==null && PrivateRecalls.listener==null;
    }
  }
  // 分别模拟确认框关闭后和写入完成前离页，保留原消息、账号、策略与字节的独立断言。
  static void export(String mode) throws Exception {
    Files.write(doc.toPath(),body);
    state.row=new Row(FILE);assert saveCached(state,state.row,document());
    ChatActivity host=new ChatActivity();
    if(mode.startsWith("legacy"))Build.VERSION.SDK_INT=28;
    if(mode.equals("legacyGranted"))app.permission=PackageManager.PERMISSION_GRANTED;
    if(mode.equals("switch"))RecallExport.interrupt=()->UserConfig.selectedAccount=1;
    if(mode.equals("protect"))RecallExport.interrupt=()->PrivateRecalls.storage=false;
    if(mode.equals("page"))RecallExport.interrupt=()->host.item=new MessageObject();
    if(mode.equals("pausePublish"))RecallExport.interrupt=()->host.paused=true;
    if(mode.equals("detachPublish") || mode.equals("legacyDetach") || mode.equals("detachDenied")){
      if(mode.equals("legacyDetach"))app.permission=PackageManager.PERMISSION_GRANTED;
      RecallExport.interrupt=()->{
        host.paused=host.detached=true;
        if(mode.equals("detachDenied"))PrivateRecalls.ui=false;
      };
    }
    if(mode.equals("clear"))RecallExport.interrupt=()->PrivateRecalls.listener.reset(0,10,Set.of(17));
    if(mode.equals("legacyRevoke")){
      app.permission=PackageManager.PERMISSION_GRANTED;
      RecallExport.interrupt=()->app.permission=-1;
    }
    ExecutorService io=Executors.newSingleThreadExecutor();
    List<Future<?>> jobs=new ArrayList<>();
    RecallSettings.IO=r->jobs.add(io.submit(r));
    try {
      RecallMedia.confirmSave(host,host.item);
      AlertDialog warning=host.box;
      assert warning.secure==guarded() && warning.message.contains("不再加密") && warning.message.contains("下载目录");
      assert RecallExport.calls==0 && RecallAttachment.reads==0;
      if(mode.equals("cancelWarning")){
        warning.dismiss();
        host.paused=host.detached=true;
        drain();
        assert !warning.showing && host.box==null && PrivateRecalls.listener==null;
        assert jobs.isEmpty() && RecallExport.calls==0 && RecallAttachment.reads==0;
        return;
      }
      warning.positive.onClick(warning,1);
      assert !warning.showing && host.box==null;
      if(mode.equals("pauseConfirmed"))host.paused=true;
      if(mode.equals("detachConfirmed"))host.paused=host.detached=true;
      long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
      while(PrivateRecalls.listener!=null || jobs.stream().anyMatch(job->!job.isDone())){
        assert System.nanoTime()<end : "等待保存超时";
        Runnable action=queue.poll(100,TimeUnit.MILLISECONDS);
        if(action!=null)action.run();
        for(Future<?> job:jobs)if(job.isDone())job.get();
      }
      for(Future<?> job:jobs)job.get(1,TimeUnit.SECONDS);
      drain();
      if(mode.equals("legacyDenied")){
        assert app.requests==1 && Toast.last.contains("存储权限");
        assert RecallExport.calls==0 && RecallAttachment.reads==0;
        return;
      }
      assert app.requests==0 && RecallExport.calls==1 && RecallAttachment.reads==1
          : mode+" 确认后读取="+RecallAttachment.reads+" 保存="+RecallExport.calls+" 提示="+Toast.shown;
      assert Arrays.equals(RecallExport.data,new byte[body.length]);
      if(mode.equals("legacyGranted") || mode.equals("modern") || mode.equals("pauseConfirmed")
          || mode.equals("detachConfirmed") || mode.equals("pausePublish") || mode.equals("detachPublish")
          || mode.equals("legacyDetach")){
        assert RecallExport.published==1 && Toast.shown==1 && Toast.last.contains("已保存到下载目录")
            : mode+" 发布="+RecallExport.published+" 提示="+Toast.shown;
      }else{
        assert RecallExport.published==0;
        if(mode.equals("switch"))assert Toast.shown==0;
        else assert Toast.shown==1 && Toast.last.contains("未能保存");
      }
    } finally {
      io.shutdownNow();
    }
  }
  public static void main(String[] args) throws Exception {
    assert cache.mkdirs() && docs.mkdirs() && photos.mkdirs();
    switch(args[0]){
      case "forbidden":forbidden();break;
      case "paths":paths();break;
      case "named":namedDocument();break;
      case "unlink":unlink();break;
      case "sizes":sizes();break;
      case "photo":photo();break;
      case "preview":preview();break;
      case "doubleTap":doubleTap();break;
      case "previewDb":case "previewUi":case "saveDb":case "saveUi":
        protectedBeforeRead(args[0].startsWith("save"),args[0].endsWith("Db"));break;
      case "modern":case "legacyDenied":case "legacyGranted":case "legacyRevoke":
      case "cancelWarning":case "pauseConfirmed":case "detachConfirmed":
      case "pausePublish":case "detachPublish":case "legacyDetach":case "detachDenied":
      case "switch":case "protect":case "page":case "clear":export(args[0]);break;
      default:throw new AssertionError();
    }
  }
}
