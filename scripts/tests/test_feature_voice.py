# SPDX-License-Identifier: GPL-2.0-or-later
"""复用正式宿主的语音队列与转写通知分支，只替换播放、下载和界面。"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from mercury_sources import LAYERS, jdk_bin, patched_sources


def part(source, start, stop):
    i = source.index(start)
    return source[i:source.index(stop, i + len(start))]


def program(media, chat):
    layer = (LAYERS["LAYERS"] / "b8-modules.patch").read_text(encoding="utf-8")
    helper = part(layer, "+final class IllgramVoiceQueue", "\ndiff --git")
    helper = "\n".join(line[1:] for line in helper.splitlines())
    decision = part(chat, "} else if (id == NotificationCenter.voiceTranscriptionUpdate) {",
                    "int index = messages.indexOf(messageObject);")
    selection = part(decision, "final ArrayList<MessageObject> messages;", "messages = ChatActivity.this.messages;")
    decision = decision[decision.index("MessageObject messageObject = "):]
    decision = decision.replace(selection + "messages = ChatActivity.this.messages;\n                }", "")
    resolver = "static MessageObject findVoiceTranscriptionMessage("
    lookup = part(chat, resolver, "private void didReceivedNotification5(") if resolver in chat else ""

    def event(name, next_name):
        start = "} else if (id == NotificationCenter." + name + ") {"
        return part(media, start, "} else if (id == NotificationCenter." + next_name + ") {")[len(start):]
    return (PROBE.replace("@HELPER@", helper)
            .replace("@SAME@", part(media, "private boolean isSamePlayingMessage(", "public boolean seekToProgress("))
            .replace("@SET@", part(media, "public void setVoiceMessagesPlaylist(", "private void checkAudioFocus("))
            .replace("@PRELOAD@", part(media, "private void checkIsNextVoiceFileDownloaded(", "private void checkIsNextMusicFileDownloaded("))
            .replace("@RECEIVE@", event("didReceiveNewMessages", "playerDidStartPlaying"))
            .replace("@DELETE@", event("messagesDeleted", "removeAllMessagesFromDialog"))
            .replace("@CLEAR@", event("removeAllMessagesFromDialog", "musicDidLoad"))
            .replace("@FINISH@", part(media[media.index("MessageObject lastFile = playingMessageObject;"):],
                                      "int index = -1;", "playingNext = true;"))
            .replace("@LOOKUP@", lookup).replace("@UPDATE@", decision))


class FeatureVoiceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        base = "TMessagesProj/src/main/java/org/telegram/"
        media, chat = patched_sources(base + "messenger/MediaController.java", base + "ui/ChatActivity.java")
        cls.jdk = jdk_bin()
        work = tempfile.TemporaryDirectory(prefix="feature-voice-")
        cls.addClassCleanup(work.cleanup)
        cls.folder = Path(work.name)
        file = cls.folder / "Voice.java"
        file.write_text(program(media, chat), encoding="utf-8")
        subprocess.run([cls.jdk / "javac", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-d", cls.folder, file], check=True, timeout=30)

    def run_case(self, name):
        p = subprocess.run([self.jdk / "java", "-ea", "-cp", self.folder, "Voice", name],
                           capture_output=True, text=True, timeout=10)
        self.assertEqual(p.returncode, 0, p.stderr)

    def test_new_voice_is_scoped_to_playback(self):
        self.run_case("receive")

    def test_same_ids_in_another_account_and_delete(self):
        self.run_case("identity")

    def test_search_results_and_preload(self):
        self.run_case("search")

    def test_validate_before_auto_advance(self):
        self.run_case("advance")

    def test_unread_and_single_voice(self):
        self.run_case("native")

    def test_offline_transcription_zero_and_negative(self):
        self.run_case("offline")

    def test_transcription_equal_ids_and_rebound_row(self):
        self.run_case("rebind")

    def test_server_transcription_without_object(self):
        self.run_case("server")


PROBE = """
import java.util.*;
@SuppressWarnings("unchecked")
class Voice {
    static class IllgramFeatures {static boolean on(String k){return true;}}
    static @HELPER@
    static class MessageObject {
        int id, currentAccount;
        long dialog, eventId, channel_id, voiceTranscriptionId;
        boolean out, once, unread=true, voiceTranscriptionOpen, voiceTranscriptionFinal;
        MessageObject messageOwner=this, peer_id=this;
        String attachPath, voiceTranscription;
        Object fwd_from;
        MessageObject(int a,long d,int i){currentAccount=a; dialog=d; id=i;}
        int getId(){return id;}
        long getDialogId(){return dialog;}
        boolean isVoice(){return true;}
        boolean isRoundVideo(){return false;}
        boolean isVoiceOnce(){return once;}
        boolean isRoundOnce(){return false;}
        boolean isContentUnread(){return unread;}
        boolean isOut(){return out;}
        Object getDocument(){return this;}
        boolean shouldEncryptPhotoOrVideo(){return false;}
    }
    static class File {File(String p){} boolean exists(){return false;}}
    static class FileLoader {
        static final int PRIORITY_LOW=0;
        static FileLoader getInstance(int a){return new FileLoader();}
        File getPathToMessage(MessageObject m){return new File("");}
        void loadFile(Object doc, MessageObject msg, int p, int type){loaded=msg;}
    }
    static class SparseArray<T> extends HashMap<Integer,T>{}
    static MessageObject loaded;
    boolean voiceMessagesPlaylistUnread;
    ArrayList<MessageObject> voiceMessagesPlaylist;
    SparseArray<MessageObject> voiceMessagesPlaylistMap;
    MessageObject playingMessageObject, played;
    int currentAccount=1;
    @SAME@
    @SET@
    @PRELOAD@
    void receive(int account,Object... args){@RECEIVE@}
    void delete(int account,Object... args){@DELETE@}
    void clear(int account,Object... args){@CLEAR@}
    void cleanupPlayer(boolean a, boolean b){playingMessageObject=null;}
    void finish(MessageObject lastFile){
        playingMessageObject=null;
        boolean byVoiceEnd=true, mgAutoAdvancing=false;
        @FINISH@
        }
    }
    void playMessage(MessageObject m){played=m;}
    @LOOKUP@
    void update(int account,ArrayList<MessageObject> messages,Object... args){
        @UPDATE@
        }
    }
    static ArrayList<MessageObject> list(MessageObject... ms){return new ArrayList<>(Arrays.asList(ms));}
    void check(String name){
        MessageObject a=new MessageObject(1,11,5), next=new MessageObject(1,11,6);
        MessageObject other=new MessageObject(2,11,5), wrong=new MessageObject(1,22,5);
        MessageObject foreign=new MessageObject(2,11,6), mine=new MessageObject(1,11,7);
        mine.out=true;
        playingMessageObject=a;
        setVoiceMessagesPlaylist(list(a),false);
        switch(name){
        case "receive":
            receive(2,11L,list(foreign),false);
            receive(1,11L,list(other,wrong,mine,next),false);
            assert voiceMessagesPlaylist.size()==3 : "混入其他账号或会话";
            assert voiceMessagesPlaylistMap.get(5)==a && voiceMessagesPlaylistMap.get(6)==next;
            finish(a); assert played==next : "未跳过自己的语音";
            break;
        case "identity":
            assert !isSamePlayingMessage(other) : "跨号相同编号";
            assert !isSamePlayingMessage(wrong) && isSamePlayingMessage(new MessageObject(1,11,5));
            setVoiceMessagesPlaylist(list(a,next),false);
            delete(2,new ArrayList<>(List.of(5,6)),0L,false); clear(2,11L);
            assert playingMessageObject==a && voiceMessagesPlaylist.size()==2 : "另一账号影响播放";
            delete(1,new ArrayList<>(List.of(6)),0L,false);
            assert voiceMessagesPlaylist.size()==1 && voiceMessagesPlaylistMap.get(6)==null;
            clear(1,11L); assert playingMessageObject==null;
            break;
        case "search":
            setVoiceMessagesPlaylist(list(wrong,a,foreign,mine,next),false);
            assert loaded==next : "预取目标错误";
            assert voiceMessagesPlaylistMap.get(5)==a && voiceMessagesPlaylistMap.get(6)==next;
            finish(a); assert played==next;
            break;
        case "advance":
            voiceMessagesPlaylist.add(foreign);
            finish(a); assert played==null : "不应跨账号连播";
            break;
        case "native":
            setVoiceMessagesPlaylist(null,false);
            receive(1,11L,list(next),false); finish(a); assert played==null;
            playingMessageObject=a; setVoiceMessagesPlaylist(list(a),true);
            next.unread=false; receive(1,11L,list(next),false);
            next.unread=true; next.once=true; receive(1,11L,list(next),false);
            next.once=false; receive(1,11L,list(next),true);
            assert voiceMessagesPlaylist.size()==1;
            receive(1,11L,list(next),false); finish(a); assert played==next;
            break;
        case "offline":
            for(long id : new long[]{0,-8}){
                wrong.voiceTranscriptionId=id;
                update(1,list(wrong),a,id,"甲",true,true);
                assert wrong.voiceTranscription==null && !wrong.voiceTranscriptionOpen : "离线编号串聊天";
                update(1,list(wrong),null,id,"乙",true,true);
                assert wrong.voiceTranscription==null;
            }
            break;
        case "rebind":
            MessageObject rebound=new MessageObject(1,11,5);
            wrong.voiceTranscriptionId=19;
            update(1,list(wrong,rebound),a,19L,"甲",true,true);
            assert "甲".equals(rebound.voiceTranscription) && wrong.voiceTranscription==null : "原消息优先";
            update(1,list(next,rebound),a,0L,"乙",true,false);
            assert "乙".equals(rebound.voiceTranscription) && !rebound.voiceTranscriptionFinal;
            update(1,list(rebound),other,0L,"丙",true,true);
            update(2,list(rebound),a,0L,"丁",true,true);
            assert "乙".equals(rebound.voiceTranscription);
            break;
        case "server":
            next.voiceTranscriptionId=31;
            update(1,list(a,next),null,31L,"完成",true,true);
            assert next.voiceTranscriptionFinal && "完成".equals(next.voiceTranscription);
            assert a.voiceTranscription==null;
            break;
        default: throw new AssertionError(name);
        }
    }
    public static void main(String[] args){new Voice().check(args[0]);}
}
"""
