# SPDX-License-Identifier: GPL-2.0-or-later
"""在内存偏好中对照执行新旧宿主实际的语音草稿存取和序列化逻辑。"""
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import unittest


def storage(source):
    start = source.index("public LongSparseArray<DraftVoice> draftVoices")
    return source[source.rindex("\n    }\n", 0, start) + 7:source.index("    public static class SearchStickersKey", start)]


def voice_target(field, input_class, page_class):
    """使用宿主的录制身份快照、绑定和复核方法，名称由合成界面提供。"""
    source = (field[field.index("    private static final class IllgramVoiceTarget {"):
                    field.index("    private long illgramVoiceEpoch;")]
              + field[field.index("    private void illgramBeginVoice()"):
                      field.index("    private boolean illgramVoiceSendAllowed()")])
    return re.sub(r"\bChatActivity\b", page_class, re.sub(r"\bChatActivityEnterView\b", input_class, source))


def live_recording_probe(chat, field, tabs):
    """保留标签点击、切换到目标赋值为止的回调、录音锁和语音发送参数，省略绘制及联网。"""
    def part(source, begin, end):
        pos = source.index(begin)
        return source[pos:source.index(end, pos)]

    def method(source, signature, indent=4):
        return part(source, signature, "\n" + " " * indent + "}") + "\n}"

    topic = part(chat, "topicsTabs.setOnTopicSelected(", "            if (chatAdapter != null)")
    mono = part(chat, "topicsTabs.setOnDialogSelected(", "            firstLoadMessages();")
    notifications = field.split("public void didReceivedNotification(int id, int account, Object... args) {", 1)[1]
    return (LIVE.replace("@CLICK@", method(tabs, "private void onTabClick(") + method(tabs, "public void selectTopic("))
            .replace("@TARGET@", voice_target(field, "Input", "LiveChat"))
            .replace("@RESTORE_TARGET@", part(field, "public void setVoiceDraft(", "        voiceOnce = draft.once;")
                     .replace("MediaDataController.DraftVoice", "DraftVoice") + "}")
            .replace("@TOPIC@", topic + "});")
            .replace("@MONO@", mono + "});")
            .replace("@THREAD@", part(chat, "public void setThreadMessages(", "        updatePinnedTopicStarterMessage();") + "}")
            .replace("@CHAT_GETTERS@", "\n".join(method(chat, name) for name in (
                "public long getSavedDialogId()", "public void setSavedDialog(", "public MessageObject getThreadMessage()",
                "public long getSendMonoForumPeerId()")))
            .replace("@INPUT_GETTERS@", "\n".join(method(field, name) for name in (
                "private MessageObject getThreadMessage()", "public long getSendMonoForumPeerId()")))
            .replace("@LOCK@", method(field, "public int setLockTranslation(", 8)
                     + method(field, "public boolean isSendButtonVisible()", 8)
                     + method(field, "public boolean isRecordLocked()"))
            .replace("@START@", part(field.split("MediaController.getInstance().startRecording(", 1)[1],
                                     "recordingAudioVideo = true;", "                if (recordTimerView"))
            .replace("@VIDEO@", part(field.split("delegate.needStartRecordVideo(0,", 1)[1],
                                     "if (!recordingAudioVideo) {", "                    if (recordCircle != null)") + "}")
            .replace("@DICT@", part(field.split("private void startDictRecording() {", 1)[1],
                                    "recordingAudioVideo = true;", "        dictPinRecordPanel();"))
            .replace("@MODES@", method(field, "private boolean dictHold()") + method(field, "public boolean isInVideoMode()"))
            .replace("@CANCEL@", method(field, "public void cancelRecordingAudioVideo()")
                     + method(field, "public void onCancelButtonPressed()", 8))
            .replace("@BACK_CHECK@", part(chat, "public boolean checkRecordLocked(", "            if (invoked) {")
                     + method(chat, "public boolean checkRecordLocked(").split("showDialog(builder.create());", 1)[1].split("}", 1)[1])
            .replace("@DISCARD@", part(chat.split("public boolean checkRecordLocked(", 1)[1],
                                       "if (forceCloseOnDiscard)", "                });").rsplit("}", 1)[0])
            .replace("@WAIT@", part(field, "private long pausePreviewPendingUntil;", "    public void checkSendButton(boolean animated)"))
            .replace("@NOTICE_GATE@", notifications.split("        if (id == NotificationCenter.aiChatStyleUpdated)", 1)[0])
            .replace("@SAVE_ERROR@", part(notifications.split("id == NotificationCenter.recordStartError ||", 1)[1],
                                          "int guid = (Integer) args[0];", "            pausePreviewPendingUntil = 0;"))
            .replace("@AUDIO_READY@", part(notifications.split("id == NotificationCenter.recordStarted) {", 1)[1],
                                           "if (audio) {", "        } else if (id == NotificationCenter.recordPaused)"))
            .replace("@PAUSE_REQUEST@", method(field, "private void illgramPauseForReview()"))
            .replace("@PAUSE@", part(field.split("id == NotificationCenter.recordPaused) {", 1)[1],
                                     "recordingAudioVideo = false;", "        } else if (id == NotificationCenter.recordResumed)"))
            .replace("@RECEIVE@", part(field.split("id == NotificationCenter.audioDidSent) {", 1)[1],
                                       "int guid = (Integer) args[0];", "            if (audio instanceof VideoEditedInfo)")
                     + part(field, "audioToSend = (TLRPC.TL_document) args[1];", "                boolean fromDraft"))
            .replace("@PARAMS@", part(field, "SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(audioToSend,",
                                      "                params.suggestionParams =")))


class VoiceKeyTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tools_file = Path(__file__).with_name("mercury_sources.py")
        if not tools_file.is_file():
            tools_file = Path("scripts/tests/mercury_sources.py")
        tools = runpy.run_path(str(tools_file))
        layers = tools["LAYERS"]
        original = layers["CORE"]
        layers["CORE"] = tuple(layer for layer in layers["CORE"] if layer != "b8-voicekey")
        if "b8-input" not in layers["CORE"]:
            layers["CORE"] += ("b8-input",)
        prefix = "TMessagesProj/src/main/java/org/telegram/"
        data = prefix + "messenger/MediaDataController.java"
        old, = tools["patched_sources"](data)
        layers["CORE"] = original
        new, cls.media, cls.field, cls.chat, tabs = tools["patched_sources"](
            data, prefix + "messenger/MediaController.java", prefix + "ui/Components/ChatActivityEnterView.java",
            prefix + "ui/ChatActivity.java", prefix + "ui/Components/TopicsTabsView.java")
        temp = tempfile.TemporaryDirectory(prefix="illgram-voice-key-")
        cls.addClassCleanup(temp.cleanup)
        root = Path(temp.name)
        preview = cls.field.partition("    private void saveVoiceDraftRegion()")[2].partition(
            "    public void setVoiceDraft(")[0]
        if preview:
            preview = "    private void saveVoiceDraftRegion()" + preview
        else:
            # 旧版切换话题时没有清预览的步骤。
            preview = "void saveVoiceDraftRegion() {} void detachVoiceDraftForTopic(int guid) {}"
        probe = PROBE.replace("@OLD@", storage(old)).replace("@NEW@", storage(new))
        probe = probe.replace("@LIVE@", live_recording_probe(cls.chat, cls.field, tabs))
        switch = cls.field[cls.field.index("    private Runnable illgramPendingVoiceSwitch;"):
                           cls.field.index("    private void saveVoiceDraftRegion()")]
        probe = probe.replace("@SWITCH@", switch).replace("@PREVIEW@", preview)
        probe = probe.replace("@RESET_SWITCH@", switch[:switch.index("    private void illgramVoiceSaveError()")])
        # 实际执行聊天页的串号计算、恢复入口以及输入框传给录音器的最后一个参数。
        topics = []
        for getter in ("getTopicId", "getThreadId"):
            start = cls.chat.index("    public long " + getter + "()")
            topics.append(cls.chat[start:cls.chat.index("\n    }", start) + 6])
        restore = re.search(r"voiceDraft = (MediaDataController\.getInstance\(currentAccount\)\.getDraftVoice\([^;]+);", cls.chat)
        record = re.search(r"MediaController\.getInstance\(\)\.startRecording\([^;]+, ([^,;]+)\);", cls.field)
        probe = probe.replace("@TOPICS@", "\n".join(topics)).replace("@RESTORE@", restore[1]).replace("@RECORD@", record[1])
        # 从点击侧栏一直执行到修改子对话，验证清理时仍使用旧话题号。
        start = cls.chat.index("    private void openSavedDialogFromSidebar(")
        end = cls.chat.index("        if (chatMode == MODE_SAVED)", start)
        probe = probe.replace("@SIDEBAR@", cls.chat[start:end] + "    }")
        # 重放文件删除、录音器释放和索引清理整段，保留两个输入框的真实归属判断。
        for marker, start, end in (("@RESET@", "    private void resetRecordedState()", "        millisecondsRecorded = 0;"),
                                   ("@TEXT@", "    private void sendVoiceAsText(", "        cancelVoiceTranscription();")):
            body = cls.field.split(start, 1)[1].split(end, 1)[0]
            probe = probe.replace(marker, body.split("cleanupPlayer(true, true);", 1)[1].split("\n        }\n", 1)[1])
        probe = probe.replace("@OWNER@", cls.field[cls.field.index("    private boolean illgramOwnsVoiceRecorder()"):
                                                  cls.field.index("    private boolean illgramCanResumeVoice()")])
        send = cls.field.split("    protected boolean sendMessageInternal(", 1)[1]
        probe = probe.replace("@SEND_GATE@", send.split(") {", 1)[1].split("        final boolean allowConfirmFinal", 1)[0])
        probe = probe.replace("@RECORDER@", cls.media[cls.media.index("    public int getRecordingGuid()"):
                                                     cls.media.index("    private boolean isNearToSensor(")])
        probe = probe.replace("org.telegram.ui.IllgramFeatures", "IllgramFeatures")
        # 直接调用输入框的四条清理语句和三条单次收听语句，重放同一话题 A/B 交错。
        writes = re.findall(r"MediaDataController\.getInstance\(currentAccount\)\."
                            r"(?:pushDraftVoiceMessage|toggleDraftVoiceOnce)\(dialog_id,[^;]+;", cls.field)
        if len(writes) != 7:
            raise AssertionError("语音草稿的写入口有变化，请逐个复核")
        probe = probe.replace("@INPUT_WRITES@", "\n".join(
            f"case {i}: {call} break;" for i, call in enumerate(writes)))
        started = cls.media.split("public void onPreviewReady(long durationMs, File file, byte[] waveform) {", 1)[1]
        ready = started.split("NotificationCenter.getInstance(", 1)[0]
        finish = cls.media.split("private void completeAudioRecordingV2(", 1)[1]
        clear = re.search(r"MediaDataController.getInstance\(recordingCurrentAccount\).pushDraftVoiceMessage\([^;]+;", finish)
        probe = probe.replace("@CLEAR@", clear.group()).replace("@TRACK@", "\n".join(
            line for line in ready.splitlines() if "recordingDraftPath =" in line))
        legacy = cls.media.split("private void stopRecordingInternal(", 1)[1]
        captured = re.search(r"final String draftPath = [^;]+;", legacy)
        remove = re.search(r"MediaDataController.getInstance\(draftAccount\).pushDraftVoiceMessage\([^;]+;", legacy)
        probe = probe.replace("@LEGACY_FINISH@", (captured.group() + remove.group())
                              if captured and remove else "throw new AssertionError();")
        (root / "Drafts.java").write_text(probe, encoding="utf-8")
        jdk = tools["jdk_bin"]()
        subprocess.run([jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none", "-cp", root,
                        "Drafts.java"], cwd=root, check=True, timeout=30)
        cls.java = [jdk / "java", "-ea", "-cp", root, "Drafts"]
        cls.root = root
        cls.data = new
        cls.jdk = jdk
        cls.switch = switch

    def scenario(self, case):
        result = subprocess.run([*self.java, case], cwd=self.root, timeout=10, text=True, capture_output=True)
        self.assertEqual(0, result.returncode, result.stderr)

    def test_disk_failure_retry_and_late_queues(self):
        """用真实临时文件验证存稿前后的旧稿、合并失败和回调顺序，替代录音硬件及编码器。"""
        folder = self.root / "disk"
        folder.mkdir()
        start = self.media.index("    private static final class IllgramTake {")
        methods = self.media[start:self.media.index("    public void setReplyingMessage(", start)]
        common = PROBE.split("class MediaController {")[0].replace(
            "class FileLog {", "class FileLog {static void e(String msg){} ")
        base = PROBE[PROBE.index("class Base {"):PROBE.index("class Legacy extends Base")]
        source = "import java.nio.file.*;\n" + common + base + DISK
        # 同进程销毁、重开和手动恢复。只替代系统录音器、界面和通知，执行真实移交与入队方法。
        engine = self.media[self.media.index("    private void illgramDetachVoiceEngine("):start]
        reset = self.media.split("    private void resetAudioRecorderV2State() {", 1)[1].split("\n    }", 1)[0]
        closing = self.field.split("    public void onDestroy() {", 1)[1].split("        aiAlwaysCancel(false);", 1)[0]
        source = source.replace("@MC@", engine + methods + RECOVERY.replace("@RESET_ENGINE@", reset))
        source = source.replace("   void choose(){", "   Object illgramRecoveryPrompt; void close() {" + closing
                                + " destroyed=true; }\n   void choose(){")
        region = self.field[self.field.index("    private void saveVoiceDraftRegion()"):
                            self.field.index("        if (audioToSend == null) return;", self.field.index(
                                "    public void detachVoiceDraftForTopic("))] + "}"
        owner = self.field[self.field.index("    private boolean illgramStaleVoicePreview()"):
                           self.field.index("    private boolean illgramCanResumeVoice()")]
        stale = self.media.split("public boolean isVoiceDraftUsedByOtherInput(", 1)[1].split("\n    }", 1)[0]
        source = source.replace("   void choose(){", region + owner + """
            Object videoToSendMessageObject;
            Field audioTimelineView=this;
            float getAudioLeft(){return .14f;}
            float getAudioRight(){return .73f;}
            void choose(){""").replace(" static MediaController current;", "public boolean isVoiceDraftUsedByOtherInput("
                                      + stale + "}\n static MediaController current;")
        source = source.replace('if(args[0].startsWith("manual-")){',
                                'if(args[0].startsWith("life-"))new MediaController().life(args[0]);'
                                'else if(args[0].startsWith("manual-")){')
        source = source.replace("@DATA@", storage(self.data)).replace("@MC@", methods).replace("@SWITCH@", self.switch)
        source = source.replace("@TARGET@", voice_target(self.field, "Field", "Field"))
        pause = self.field.split("id == NotificationCenter.recordPaused) {", 1)[1]
        source = source.replace("@PAUSE@", pause[pause.index("recordingAudioVideo = false;"):
                                                  pause.index("            videoToSendMessageObject = null;")])
        (folder / "MediaController.java").write_text(source, encoding="utf-8")
        subprocess.run([self.jdk / "javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", folder, "MediaController.java"], cwd=folder, check=True, timeout=30)
        windows = [f"{when}-{mode}-{race}" for when in ("beforeUI", "beforeSwitch")
                   for mode in ("copy", "copyOld", "first", "join") for race in ("retry", "newer")]
        windows.extend(f"beforePreview-{mode}-retry" for mode in ("copy", "copyOld", "first", "join"))
        faults = ("commitFalse", "noMemoryChange", "throwBefore")
        windows.extend(f"{when}-{mode}-{fault}" for when in ("beforeUI", "beforeSwitch")
                       for mode in ("copy", "copyOld", "first", "join") for fault in faults)
        windows.extend(f"beforeSwitch-{mode}-{fault}-persist" for mode in ("first", "join") for fault in faults)
        windows.extend(f"beforeSwitch-join-{fault}-{race}" for fault in faults
                       for race in ("newOwner", "samePath", "lateWorker", "lateUI"))
        windows.extend(f"manual-{mode}-{action}" for mode in ("copy", "copyOld", "first", "join")
                       for action in ("normal", "manualLoss", "manualRepeat", "gap", "gapLoss", "activeRepeat", "activeBackLoss"))
        # 直接调用宿主带路径的编辑方法，切页时机由探针控制，不代表所有聊天都有单次收听按钮。
        windows.extend(f"manual-{mode}-{step}Edit{edit}Loss" for mode in ("copy", "copyOld", "first", "join")
                       for step in ("manual", "activeBack") for edit in ("Once", "Trim", "Both", "Newer", "External"))
        windows.extend(f"life-{mode}-{when}" for mode in ("copy", "copyOld", "first", "join")
                       for when in ("ok", "destroyLoss", "switchLoss", "write", "early", "late", "newer",
                                    "retryWrite", "replaced", "account", "lostAgain"))
        windows.extend(f"life-{mode}-open{when}" for mode in ("copy", "copyOld", "first", "join")
                       for when in ("Before", "Worker", "UI", "Original", "Preexisting", "Missing", "Empty", "Cache"))
        windows.extend(f"manual-{mode}-detach{writer}" for mode in ("copy", "copyOld", "first", "join")
                       for writer in ("Normal", "Same", "External", "LateSame", "LateExternal", "User"))
        for case in ("merge", "index", "copyFail", "copy", "oldWorker", "oldUI", "reverseUI", *windows):
            with self.subTest(case=case):
                (folder / case).mkdir()
                subprocess.run([self.jdk / "java", "-ea", "-cp", folder, "MediaController", case],
                               cwd=folder / case, check=True, timeout=10, stdout=subprocess.PIPE)

    def test_known_collision_and_restart(self):
        self.scenario("collision")

    def test_trim_and_single_play_stay_with_their_drafts(self):
        self.scenario("edits")

    def test_send_and_discard_remove_only_the_matching_record(self):
        self.scenario("remove")

    def test_old_unattributed_drafts_and_downgrade(self):
        self.scenario("legacy")

    def test_comments_and_main_chat_keep_separate_drafts(self):
        self.scenario("comments")

    def test_ambiguous_group_draft_is_never_reassigned_or_overwritten(self):
        self.scenario("legacy-group")

    def test_slot_reuse_and_test_backend(self):
        self.scenario("identity")

    def test_full_signed_long_dialog_and_topic(self):
        self.scenario("topic")

    def test_switch_detaches_only_the_old_preview(self):
        self.scenario("switch")
        detach = "chatActivityEnterView.detachVoiceDraftForTopic(classGuid);"
        self.assertEqual(2, self.chat[self.chat.index("topicsTabs.setOnTopicSelected("):].count(detach))
        self.assertEqual(3, self.chat.count(detach))
        for marker in ("topicsTabs.setOnTopicSelected(", "topicsTabs.setOnDialogSelected("):
            callback = self.chat.partition(marker)[2].partition("applyDraftMaybe(true, true);")[0]
            self.assertLess(callback.index("detachVoiceDraftForTopic(classGuid)"), callback.index("saveDraft();"))
        self.assertLess(self.field.index("saveVoiceDraftRegion();"), self.field.index("audioTimelineView.destroy();"))

    def test_saved_sidebar_detaches_preview_before_changing_dialog(self):
        for target in ("32", "0"):
            with self.subTest(target=target):
                self.scenario("sidebar-" + target)

    def test_locked_recording_keeps_original_destination(self):
        for route in ("topic", "mono", "saved"):
            for review in ("on", "off"):
                with self.subTest(route=route, review=review):
                    self.scenario("locked-" + route + "-" + review)

    def test_normal_switches_and_late_voice_preview(self):
        for route in ("topic", "mono", "saved"):
            for state in ("idle", "paused", "video", "dictation", "pending", "discard", "cancel"):
                with self.subTest(route=route, state=state):
                    self.scenario("control-" + route + "-" + state)

    def test_voice_switch_waits_for_saved_draft(self):
        for route in ("topic", "mono", "saved"):
            for review in ("on", "off"):
                with self.subTest(route=route, review=review):
                    self.scenario(f"defer-{route}-{review}")

    def test_commit_rollback_and_owner_mismatch(self):
        self.scenario("commit")

    def test_stale_input_does_not_edit_newer_recording(self):
        for index, name in enumerate(("单次收听", "删除", "转文字", "还原单次", "发送", "重设单次", "取消", "退场剪裁")):
            with self.subTest(action=name):
                self.scenario(f"stale{index}")

    def test_shared_preview_discard_preserves_other_input_file_and_index(self):
        for action in ("reset", "text"):
            for review in ("on", "off"):
                with self.subTest(action=action, review=review):
                    self.scenario(f"shared-{action}-{review}")

    def test_shared_preview_only_current_owner_can_send_or_edit(self):
        for action in ("once", "restore", "send", "clear", "cancel", "exit", "dispatch", "detach"):
            for review in ("on", "off"):
                with self.subTest(action=action, review=review):
                    self.scenario(f"controls-{action}-{review}")

    def test_resume_with_new_output_keeps_only_newer_draft(self):
        self.scenario("output")
        self.scenario("trimmed")
        self.assertIn("recordingDraftPath = draft.path;", self.media)
        self.assertIn("recordingDraftPath = recordingAudioFileToSend.getAbsolutePath();", self.media)
        self.assertIn("recordingDraftPath = null;", self.media.split("private void resetAudioRecorderV2State()")[1])

    def test_entry_points_pass_the_same_topic(self):
        self.assertIn("getDraftVoice(dialog_id, getThreadId())", self.chat)
        operations = [line for line in self.field.splitlines() if any(name in line for name in (
            ".toggleDraftVoiceOnce(", ".pushDraftVoiceMessage(", ".setDraftVoiceRegion(",
            "MediaController.getInstance().startRecording(", ".prepareResumedRecording("))]
        self.assertEqual(10, len(operations))
        for line in operations:
            self.assertIn("parentFragment != null ? parentFragment.getThreadId() : 0", line)
        self.assertNotIn("MessageObject.getTopicId(recordingCurrentAccount, replyToTopMsg.messageOwner", self.media)
        self.assertEqual(3, self.media.count("recordTopicId = draftTopicId;"))
        self.assertEqual(2, self.media.count("raiseChat.getThreadId());"))


LIVE = r"""
    static class TLRPC {
        static class TL_document {}
        static class Chat {boolean mono;}
        static class Message {int id,channel_post; Message fwd_from; Object saved_peer_id;}
        static class TL_forumTopic {
            int id,read_inbox_max_id,read_outbox_max_id;
            Object from_id;
            Message topicStartMessage=new Message();
            TL_forumTopic(int target){id=topicStartMessage.id=target;}
        }
    }
    static class MessageObject {
        TLRPC.Message messageOwner;
        boolean isTopicMainMessage;
        MessageObject(int account,TLRPC.Message m,boolean a,boolean b){messageOwner=m;}
        int getId(){return messageOwner.id;}
    }
    static class ChatObject {
        static boolean isMonoForum(TLRPC.Chat chat){return chat.mono;}
        static boolean canManageMonoForum(int account,TLRPC.Chat chat){return chat.mono;}
    }
    static class DialogObject {static long getPeerDialogId(Object peer){return 0;}}
    static class AndroidUtilities {
        static final Queue<Runnable> queue=new ArrayDeque<>();
        static void cancelRunOnUIThread(Runnable r){queue.remove(r);}
        static void runOnUIThread(Runnable r){queue.add(r);}
        static void runOnUIThread(Runnable r,long delay){assert delay>0;}
        static void drain(){
            int left=20;
            while(!queue.isEmpty()){
                assert left-->0 : "延迟切换重复入队";
                queue.remove().run();
            }
        }
    }
    static class NotificationCenter {static int recordPaused=1,recordResumed=2,audioDidSent=3,recordStartError=4;}
    static class BulletinFactory {
        static int warnings;
        static BulletinFactory of(Object fragment){return new BulletinFactory();}
        BulletinFactory createErrorBulletin(String text){assert text.contains("重试");return this;}
        void show(){warnings++;}
    }
    static class SystemClock {static long uptimeMillis(){return 1;}}
    static class SendMessagesHelper {
        static class SendMessageParams {
            MessageObject thread; long monoForumPeer,effect_id,payStars; Object sendMessageChatArguments;
            static SendMessageParams of(Object... args){
                SendMessageParams p=new SendMessageParams();
                p.thread=(MessageObject)args[5];
                return p;
            }
        }
    }
    static class Tabs {
        interface Select<T> {void run(T target,boolean fromMessage);}
        static class UItem {int id; long longValue;}
        static class View {}
        boolean mono;
        Select<Integer> onTopicSelected;
        Select<Long> onDialogSelected;
        Runnable onTopicCreated;
        void setOnTopicSelected(Select<Integer> select){onTopicSelected=select;}
        void setOnDialogSelected(Select<Long> select){onDialogSelected=select;}
        TLRPC.TL_forumTopic getTopic(int id){return new TLRPC.TL_forumTopic(id);}
        @CLICK@
        void click(int id){UItem item=new UItem();item.id=id;item.longValue=id;onTabClick(item,null,0,0,0);}
    }
    static class LiveChat {
        boolean isInBubbleMode(){return false;}
        final int MODE_DEFAULT=0, MODE_SAVED=1, MODE_QUICK_REPLIES=2, MODE_SUGGESTIONS=3;
        int classGuid=9,chatMode,currentAccount=1,startLoadFromMessageId,clearOnLoadAndScrollMessageId,first_unread_id;
        int threadMaxInboxReadId,threadMaxOutboxReadId,replyMaxReadId,replyOriginalMessageId;
        long dialog_id=-100,threadMessageId=31,lastSwitchTopicTime;
        boolean hasSendingMessagesInBotForum,topicChangedFromMessage,firstMessagesLoaded,clearOnLoad,first;
        boolean justCreatedTopic,isTopic=true,isComments;
        Runnable updateStreamingTopic;
        LiveChat botDraftHeightController;
        TLRPC.TL_forumTopic forumTopic;
        TLRPC.Chat currentChat=new TLRPC.Chat(),replyOriginalChat;
        ArrayList<MessageObject> threadMessageObjects;
        MessageObject threadMessageObject,replyingMessageObject,editingMessageObject;
        Object unreadMessageObject,messagePreviewParams;
        List<Integer> waitingForLoad=new ArrayList<>();
        Tabs topicsTabs=new Tabs();
        Input chatActivityEnterView=new Input();
        LiveChat getConnectionsManager(){return this;}
        LiveChat getMessagesStorage(){return this;}
        LiveChat getMessagesController(){return this;}
        LiveChat getTopicsController(){return this;}
        int getCurrentAccount(){return currentAccount;}
        int getChatMode(){return chatMode;}
        Input getChatActivityEnterView(){return chatActivityEnterView;}
        int getClassGuid(){return classGuid;}
        long getDialogId(){return dialog_id;}
        TLRPC.TL_forumTopic findTopic(long peer,long id){return topicsTabs.getTopic((int)id);}
        void getTopicRepliesCount(long dialog,long peer){}
        void savePositionForTopicChange(long topic){}
        void setMessageIdToOverride(int a,int b){}
        void cancelRequestsForGuid(int guid){assert guid==classGuid;}
        void cancelTasksForGuid(int guid){assert guid==classGuid;}
        void saveDraft(){}
        void finishFragment(){throw new AssertionError("不应关闭页面");}
        @BACK_CHECK@
        void discardAfterBack(boolean forceCloseOnDiscard){@DISCARD@}
        Object getMessageChatSendParams(){return null;}
        @TOPICS@
        @CHAT_GETTERS@
        @THREAD@
        @SIDEBAR@
        void register(){
            @TOPIC@
            @MONO@
        }
        void choose(int id){
            if(chatMode==MODE_SAVED)openSavedDialogFromSidebar(id);else topicsTabs.click(id);
        }
        class Input extends Preview {
            LiveChat parentFragment=LiveChat.this;
            Input recordCircle=this,controlsView,delegate=this,sendButton=this;
            int effectId,RECORD_STATE_CANCEL=0;
            long millisecondsRecorded;
            void needStartRecordAudio(int mode){assert mode==0;}
            void needStartRecordVideo(Object...args){throw new AssertionError();}
            void setEffect(int value){}
            @OWNER@
            @CANCEL@
            float lockAnimatedTranslation=-1,startTranslation,slideToCancelProgress=1;
            boolean sendButtonVisible,canceledByGesture,isInVideoMode,dictHoldMode,hasRecordVideo=true;
            int RECORD_STATE_ENTER=1;
            int dp(int px){return px;}
            void invalidate(){}
            void showPauseHint(){}
            void updateRecordInterface(int state,boolean animated){}
            @LOCK@
            @INPUT_GETTERS@
            @MODES@
            @WAIT@
            boolean illgramVoiceReady,illgramPauseRequested,calledRecordRunnable,destroyed;
            boolean isPaused;
            String recipient="合成会话",illgramExpectedVoicePath;
            String illgramVoiceRecipient(){return recipient;}
            @TARGET@
            @RESTORE_TARGET@
            boolean illgramUpdateRetry(){return false;}
            @SWITCH@
            @PREVIEW@
            Input slideText;
            void setEnabled(boolean enabled){}
            @PAUSE_REQUEST@
            void started(boolean audio){@AUDIO_READY@}
            void start(String state){
                audioToSend=audioToSendMessageObject=null;audioToSendPath=null;
                dialog_id=parentFragment.dialog_id;
                if(state.equals("idle"))return;
                isInVideoMode=state.equals("video");
                dictHoldMode=state.equals("dictation");
                if(isInVideoMode()){
                    @VIDEO@
                }else if(dictHold()){
                    @DICT@
                }else{
                    recordTopicId=@RECORD@;
                    illgramBeginVoice();
                    @START@
                }
                setLockTranslation(100);
                assert setLockTranslation(10)==2 && isRecordLocked();
            }
            void pauseNotice(){
                notice(NotificationCenter.recordPaused,currentAccount,recordingGuid);
                assert !recordingAudioVideo && audioToSend==null && pausePreviewPending();
            }
            void previewNotice(Object...args){notice(NotificationCenter.audioDidSent,currentAccount,args);}
            void notice(int id,int account,Object...args){
                @NOTICE_GATE@
                if(id==NotificationCenter.recordPaused){
                    @PAUSE@
                }else if(id==NotificationCenter.recordStartError){
                    @SAVE_ERROR@
                }else if(id==NotificationCenter.audioDidSent){
                    @RECEIVE@
                }
            }
            long destination(){
                assert audioToSend!=null && entersSend();
                boolean notify=true;int scheduleDate=0,scheduleRepeatPeriod=0,effectId=0,payStars=0;
                @PARAMS@
                return params.monoForumPeer!=0 ? params.monoForumPeer : params.thread.getId();
            }
        }
        void runSwitch(String route,String state){
            ConnectionsManager.nextGuid=11;
            MediaController.player=new MediaController();
            boolean saved=route.equals("saved");
            if(saved){chatMode=MODE_SAVED;isTopic=false;dialog_id=77;}
            if(route.equals("mono")){currentChat.mono=topicsTabs.mono=true;isTopic=false;chatMode=MODE_SUGGESTIONS;}
            if(isTopic)threadMessageObject=new MessageObject(1,topicsTabs.getTopic(31).topicStartMessage,false,false);
            register();
            Input input=chatActivityEnterView;
            input.start(state);
            int guid=MediaController.player.recordingGuid=input.recordingGuid;
            if(state.equals("deferred"))return;
            if(state.equals("locked"))input.started(true);
            boolean waiting=state.equals("pending"),paused=state.equals("paused");
            boolean discard=state.equals("discard"),cancel=state.equals("cancel");
            Drafts store=MediaDataController.store;
            if(discard||cancel){
                store.pushDraftVoiceMessage(dialog_id,32,make("other.ogg"));
                assert checkRecordLocked(false,false);
                if(discard)discardAfterBack(false);else input.onCancelButtonPressed();
                assert !input.recordingAudioVideo && !checkRecordLocked(false,false);
                assert MediaController.player.cleanups==1;
                new Drafts().expect(dialog_id,32,"other.ogg");
            }
            if(paused||waiting){
                // 宿主先按录制时的话题保存，再发暂停通知和预览通知。人为拉开两次通知检验迟到回调。
                DraftVoice old=make("recorded.ogg");
                old.once=true;old.left=.2f;old.right=.8f;
                store.pushDraftVoiceMessage(dialog_id,input.recordTopicId,old);
                MediaController.player.savedPath=old.path;
                input.pauseNotice();
                if(paused){
                    input.previewNotice(guid,new TLRPC.TL_document(),"recorded.ogg");
                    assert input.audioToSend!=null && !input.pausePreviewPending();
                }
            }
            choose(32);
            if(!state.equals("locked")){
                assert classGuid==11 && getThreadId()==32 : route+" 不应拦截 "+state;
                if(waiting)input.previewNotice(guid,new TLRPC.TL_document(),"recorded.ogg");
                if(paused||waiting){
                    assert input.recordingGuid==11;
                    assert input.audioToSend==null && store.getDraftVoice(dialog_id,32)==null;
                    new Drafts().expect(dialog_id,31,"recorded.ogg",true,paused?.3f:.2f,paused?.7f:.8f);
                    choose(31);
                    assert classGuid==12 && input.recordingGuid==12 && getThreadId()==31;
                    DraftVoice restored=@RESTORE@;
                    assert restored!=null && restored.path.equals("recorded.ogg") && restored.once;
                    input.setVoiceDraft(restored);
                    input.previewNotice(input.recordingGuid,new TLRPC.TL_document(),restored.path);
                    assert input.audioToSend!=null && input.audioToSendPath.equals("recorded.ogg");
                    new Drafts().expect(dialog_id,31,"recorded.ogg",true,paused?.3f:.2f,paused?.7f:.8f);
                }
                assert MediaController.player.cleanups==(discard||cancel ? 1 : 0);
                return;
            }
            assert input.isRecordLocked() && input.recordingGuid==guid && MediaController.player.cleanups==0;
            input.pauseNotice();
            input.previewNotice(guid,new TLRPC.TL_document(),"recorded.ogg");
            long target=saved ? getSavedDialogId() : input.destination();
            assert target==input.recordTopicId : route+" 录音话题="+input.recordTopicId+
                    (saved?" 切换后收藏子会话=":" 语音发送目标=")+target;
            assert classGuid==guid && getThreadId()==31;
        }
        void original(){
            assert classGuid==9 && chatActivityEnterView.recordingGuid==9 && getThreadId()==31;
            assert ConnectionsManager.nextGuid==11 && MediaController.player.cleanups==0;
        }
        boolean commit(String owner,boolean fail){
            SharedPreferences.failCommit=fail;
            DraftVoice draft=make("recorded.ogg");
            draft.once=true;
            boolean ok=MediaDataController.store.illgramCommitVoiceDraft(
                    owner,dialog_id,chatActivityEnterView.recordTopicId,draft,null);
            SharedPreferences.failCommit=false;
            if(ok)MediaController.player.savedPath=draft.path;
            return ok;
        }
        void deferred(String route,String action){
            // 按顺序驱动暂停、提交结果、预览通知和下一轮主线程。
            runSwitch(route,"deferred");
            Input input=chatActivityEnterView;
            MediaController recorder=MediaController.player;
            String owner=MediaDataController.store.illgramVoiceKey(dialog_id,input.recordTopicId);
            assert input.recordTopicId==31;
            if(!action.equals("starting"))input.started(true);
            choose(32);
            choose(32);
            if(action.equals("starting")){
                assert recorder.pauses==0;
                input.started(true);
            }
            assert recorder.pauses==1;
            original();
            input.notice(NotificationCenter.recordPaused,1,8);
            assert input.isRecordLocked() : "其他录制编号不应结束本次录音";
            // 没有可用文件时，先来保存错误；重试成功才会依次收到暂停和预览。
            boolean missing=action.equals("missing");
            if(missing){
                input.notice(NotificationCenter.recordStartError,1,8,"illgramVoiceSave");
                assert BulletinFactory.warnings==0;
                input.notice(NotificationCenter.recordStartError,1,9,"illgramVoiceSave");
                AndroidUtilities.drain();
                original();
                assert BulletinFactory.warnings==1 && input.audioToSendPath==null;
                choose(32);
                assert recorder.retries==1 && recorder.retryPath==null && recorder.pauses==1;
            }
            boolean storedBeforePause=missing || action.equals("published");
            if(storedBeforePause){
                assert commit(owner,false);
                AndroidUtilities.drain();
                original();
            }
            recorder.paused=true;
            input.pauseNotice();
            AndroidUtilities.drain();
            original();
            if(storedBeforePause)new Drafts().expect(dialog_id,31,"recorded.ogg",true,0f,1f);
            else assert new Drafts().getDraftVoice(dialog_id,31)==null;
            if(action.equals("back"))choose(31);
            boolean retry=action.equals("retry");
            if(!storedBeforePause)assert commit(owner,retry)==!retry;
            AndroidUtilities.drain();
            original();
            input.previewNotice(8,new TLRPC.TL_document(),"late.ogg");
            assert input.audioToSend==null;
            input.previewNotice(9,new TLRPC.TL_document(),"recorded.ogg");
            if(missing)recorder.retrySuccess.run();
            original();
            if(retry){
                AndroidUtilities.drain();
                original();
                assert BulletinFactory.warnings==1 && input.audioToSend!=null;
                assert new Drafts().getDraftVoice(dialog_id,31)==null;
                choose(32);
                choose(32);
                assert recorder.retries==1 && recorder.pauses==1;
                assert "recorded.ogg".equals(recorder.retryPath);
                Runnable stale=recorder.retrySuccess;
                assert !commit(owner,true);
                recorder.retryFailure.run();
                AndroidUtilities.drain();
                original();
                assert BulletinFactory.warnings==2;
                choose(32);
                assert recorder.retries==2;
                assert commit(owner,false);
                stale.run();
                AndroidUtilities.drain();
                original();
                recorder.retrySuccess.run();
            }
            new Drafts().expect(dialog_id,31,"recorded.ogg",true,0f,1f);
            if(action.equals("last"))choose(33);
            if(action.equals("backQueued"))choose(31);
            if(action.equals("rename")){
                input.recipient="合成会话已改名";
                assert !input.illgramVoiceTarget.recipient.equals(input.illgramVoiceRecipient());
                assert input.illgramVoiceTargetMatches() : "仅改显示名不应让原稿失去归属";
            }
            if(action.startsWith("lost")){
                switch(action){
                    case "lostAccount" -> currentAccount++;
                    case "lostUser" -> UserConfig.owner++;
                    case "lostServer" -> ConnectionsManager.test=true;
                    case "lostInput" -> chatActivityEnterView=new Input();
                    case "lostPage" -> input.parentFragment=new LiveChat();
                    case "lostMode" -> chatMode++;
                    case "lostDialog" -> dialog_id++;
                    case "lostThread" -> threadMessageId=93;
                    case "lostGuid" -> classGuid++;
                    default -> throw new AssertionError(action);
                }
                assert !input.illgramVoiceTargetMatches() : action;
                AndroidUtilities.drain();
                assert ConnectionsManager.nextGuid==11 && input.recordingGuid==9 && recorder.cleanups==0;
                assert input.audioToSend!=null;
                UserConfig.owner=77;ConnectionsManager.test=false;
                return;
            }
            if(action.equals("destroyed"))input.destroyed=true;
            if(action.equals("paused"))input.isPaused=true;
            original();
            AndroidUtilities.drain();
            if(action.startsWith("back") || action.equals("destroyed") || action.equals("paused")){
                original();
                assert input.audioToSend!=null;
                return;
            }
            int target=action.equals("last") ? 33 : 32;
            assert classGuid==11 && input.recordingGuid==11 && getThreadId()==target : action;
            assert input.audioToSend==null && new Drafts().getDraftVoice(dialog_id,target)==null;
            new Drafts().expect(dialog_id,31,"recorded.ogg",true,.3f,.7f);
            if(retry){recorder.retrySuccess.run();recorder.retryFailure.run();}
            input.previewNotice(9,new TLRPC.TL_document(),"late.ogg");
            input.notice(NotificationCenter.recordStartError,1,9,"illgramVoiceSave");
            AndroidUtilities.drain();
            assert getThreadId()==target && input.audioToSend==null && classGuid==11;
            assert BulletinFactory.warnings==(retry ? 2 : missing ? 1 : 0);
            choose(31);
            assert classGuid==12 && input.recordingGuid==12 && getThreadId()==31;
            DraftVoice restored=@RESTORE@;
            assert restored!=null && restored.path.equals("recorded.ogg");
            input.setVoiceDraft(restored);
            input.previewNotice(12,new TLRPC.TL_document(),"wrong.ogg");
            assert input.audioToSend==null;
            input.previewNotice(12,new TLRPC.TL_document(),restored.path);
            input.notice(NotificationCenter.recordPaused,1,9);
            input.previewNotice(9,new TLRPC.TL_document(),"late.ogg");
            AndroidUtilities.drain();
            assert input.audioToSend!=null && restored.path.equals(input.audioToSendPath);
            assert getThreadId()==31 && classGuid==12 && recorder.pauses==1 && recorder.cleanups==0;
        }
    }
"""


PROBE = r"""
import java.io.File;
import java.util.*;
@interface NonNull {}
class LongSparseArray<V> extends HashMap<Long,V> {
    V get(long key) {return super.get(key);}
}
class Context {
    static final int MODE_PRIVATE=0;
    final Map<String,SharedPreferences> files=new HashMap<>();
    SharedPreferences getSharedPreferences(String file,int mode) {
        return files.computeIfAbsent(file,k->new SharedPreferences());
    }
}
class ApplicationLoader {static final Context applicationContext=new Context();}
class android {
    static class os {
        static class Environment {
            static final String MEDIA_MOUNTED="mounted";
            static String state=MEDIA_MOUNTED;
            static File getDataDirectory(){return new File("synthetic-internal");}
            static String getExternalStorageState(File folder){return state;}
        }
    }
    static class system {
        static class OsConstants {static final int ENOENT=2;}
        static class ErrnoException extends Exception {
            final int errno;
            ErrnoException(int code){errno=code;}
        }
        static class Os {
            static boolean deny;
            static void lstat(String name) throws ErrnoException {
                if(deny)throw new ErrnoException(13);
                try{
                    java.nio.file.Files.readAttributes(java.nio.file.Path.of(name),
                        java.nio.file.attribute.BasicFileAttributes.class, java.nio.file.LinkOption.NOFOLLOW_LINKS);
                }catch(java.nio.file.NoSuchFileException missing){throw new ErrnoException(OsConstants.ENOENT);}
                catch(java.io.IOException err){throw new ErrnoException(5);}
            }
        }
    }
    static class widget {
        static class Toast {
            static int shown;
            static final int LENGTH_LONG=1;
            static Toast makeText(Context context,String text,int duration){
                assert text.contains("语音草稿") && text.contains("找不到");
                return new Toast();
            }
            void show(){shown++;}
        }
    }
}
class UserConfig {
    static long owner=77;
    static int selectedAccount=1;
    static UserConfig getInstance(int account){return new UserConfig();}
    long getClientUserId(){return owner;}
}
class ConnectionsManager {
    static boolean test;
    static int nextGuid=11;
    static int generateClassGuid(){return nextGuid++;}
    static ConnectionsManager getInstance(int account){return new ConnectionsManager();}
    boolean isTestBackend(){return test;}
}
class SharedPreferences {
    static boolean failCommit;
    // commitFalse 模拟仅改变内存，其余两种模拟写入前拒绝及异常。
    static String fault="";
    static int attempts,foregroundWrites;
    static boolean background,watchRetry;
    boolean accepts(){
        if(watchRetry && !background)foregroundWrites++;
        if(fault.isEmpty())return true;
        attempts++;
        if(fault.equals("throwBefore"))throw new IllegalStateException("模拟编辑器写入异常");
        return !fault.equals("noMemoryChange");
    }
    final Map<String,String> values=new HashMap<>();
    Map<String,?> getAll(){return new HashMap<>(values);}
    String getString(String key,String fallback){return values.getOrDefault(key,fallback);}
    SharedPreferences edit(){return this;}
    SharedPreferences putString(String key,String value){if(accepts())values.put(key,value); return this;}
    SharedPreferences remove(String key){if(accepts())values.remove(key); return this;}
    void apply(){}
    boolean commit(){return !failCommit && fault.isEmpty();}
}
class FileLog {static void e(Exception e){throw new AssertionError(e);} static void d(String s){}}
class BuildVars {static final boolean LOGS_ENABLED=false;}
class IllgramFeatures {static boolean review; static boolean on(String key){return review;}}
class org { static class fluxgram { static class ui { static class UiText {
    static String pick(String zh,String en){assert !en.isBlank();return zh;}
}}}}
class TextUtils {static String join(String sep,String[] parts){return String.join(sep,parts);}}
class MediaController {
    static class Audio {long id;}
    Audio recordingAudio; long samplesCount,recordTimeCount; int writtenFrame; short[] recordSamples;
    static MediaController player=new MediaController();
    static MediaController getInstance(){return player;}
    int recordingGuid, cleanups;
    String recordingDraftPath;
    String savedPath,retryPath;
    boolean paused;
    int pauses,retries;
    Runnable retrySuccess,retryFailure;
    boolean isRecordingPaused(){return paused;}
    void toggleRecordingPause(boolean once){assert !paused;pauses++;}
    boolean illgramVoiceSaved(int guid,String path){
        return guid==recordingGuid && savedPath!=null && (path==null || savedPath.equals(path));
    }
    boolean illgramHasVoiceBackup(int guid){return guid==recordingGuid && savedPath!=null;}
    boolean illgramConfirmVoiceSwitch(int guid,String path){return illgramVoiceSaved(guid,path);}
    void illgramRetryVoiceSave(int guid,String path,Runnable success,Runnable failure){
        assert guid==recordingGuid;
        retries++;retryPath=path;retrySuccess=success;retryFailure=failure;
    }
    void cleanRecording(boolean delete){cleanups++;}
    void stopRecording(int mode,boolean notify,int date,boolean once,long stars){cleanups++;}
    @RECORDER@
    Object playing;
    Object getPlayingMessageObject(){return playing;}
    void cleanupPlayer(boolean notify,boolean stop){playing=null;}
}
class Base {
    int currentAccount=1;
    long user=77;
    boolean test;
    Base getUserConfig(){return this;}
    Base getConnectionsManager(){return this;}
    long getClientUserId(){return user;}
    boolean isTestBackend(){return test;}
}
class Legacy extends Base {
    @OLD@
}
class Drafts extends Base {
    @NEW@
    static class MediaDataController {
        static Drafts store;
        static Drafts getInstance(int i){assert i==store.currentAccount;return store;}
    }
    static class Preview {
        int currentAccount=1, recordingGuid=9;
        long dialog_id=100,threadMessageId=31;
        int recordingCurrentAccount=currentAccount;
        long recordDialogId=dialog_id,recordTopicId=threadMessageId;
        String recordingDraftPath;
        boolean isTopic=true;
        void ready(java.io.File file) { File preview=file; @TRACK@ }
        void finish(java.io.File file) { @CLEAR@ }
        void finishTrimmed(java.io.File file) {
            int draftAccount=currentAccount;
            long draftDialog=dialog_id, draftTopic=threadMessageId;
            java.io.File recordingAudioFileToSend_=file, recordingPrevAudioFileToSend_=file;
            @LEGACY_FINISH@
        }
        String audioToSendPath="oldTopic";
        boolean voiceOnce=true;
        @OWNER@
        boolean entersSend(){@SEND_GATE@ return true;}
        void reset(){@RESET@}
        void text(){@TEXT@}
        void discard(boolean asText){if(asText) text(); else reset();}
        void apply(int index) {
            switch(index) {
                @INPUT_WRITES@
                case 7: saveVoiceDraftRegion(); break;
                default: throw new AssertionError();
            }
        }
        Preview parentFragment=this,audioTimelineView=this,recordPannelAnimation=this;
        boolean recordingAudioVideo;
        Object videoToSendMessageObject, audioToSend=new Object(), audioToSendMessageObject=new Object();
        final int MODE_SAVED=1, MODE_QUICK_REPLIES=2, MODE_SUGGESTIONS=3;
        int chatMode;
        @TOPICS@
        DraftVoice restore(){return @RESTORE@;}
        void pause(String path){
            audioToSendPath=path;
            recordTopicId=@RECORD@;
            MediaDataController.store.pushDraftVoiceMessage(dialog_id,recordTopicId,make(path));
        }
        static Preview discussion(long dialog,long thread){
            Preview p=new Preview();
            p.isTopic=false;
            p.dialog_id=p.recordDialogId=dialog;
            p.threadMessageId=thread;
            assert p.getTopicId()==0;
            return p;
        }
        float getAudioLeft(){return .3f;}
        float getAudioRight(){return .7f;}
        void cancel(){}
        void hideRecordedAudioPanelInternal(){audioToSend=audioToSendMessageObject=null;}
        void checkSendButton(boolean animated){assert audioToSend==null;}
        void illgramInvalidateVoiceSend(){}
        void illgramHideVoiceLabel(){}
        boolean illgramUpdateRetry(){return false;}
        @RESET_SWITCH@
        @PREVIEW@
    }
    @LIVE@
    static class Sidebar extends LiveChat {
        Sidebar(){dialog_id=chatActivityEnterView.dialog_id;chatMode=MODE_SAVED;isTopic=false;}
        @Override void cancelRequestsForGuid(int guid){assert guid==9;}
        @Override void cancelTasksForGuid(int guid){assert guid==9;}
        void saveDraft(){assert chatActivityEnterView.audioToSend==null : "切换前仍持有旧语音";}
    }
    static DraftVoice make(String name) {
        DraftVoice d=new DraftVoice();
        d.path=name; d.recordSamples=new short[]{1,10,3}; d.samplesCount=3; d.writedFrame=4; d.recordTimeCount=5;
        return d;
    }
    void expect(long dialog,long topic,String name,boolean once,float left,float right) {
        var d=getDraftVoice(dialog,topic);
        assert d!=null && name.equals(d.path) && d.once==once && left==d.left && right==d.right : name;
        assert Arrays.equals(d.recordSamples,new short[]{1,10,3});
    }
    void expect(long dialog,long topic,String name) {expect(dialog,topic,name,false,0f,1f);}
    void run(String caseName) throws Exception {
        if(caseName.startsWith("defer-")){
            String[] parts=caseName.split("-");
            IllgramFeatures.review=parts[2].equals("on");
            for(String action:List.of("saved","published","retry","missing","back","backQueued",
                                     "last","starting","destroyed","paused","rename","lostAccount","lostUser",
                                     "lostServer","lostInput","lostPage","lostMode","lostDialog","lostThread","lostGuid")){
                ApplicationLoader.applicationContext.files.clear();
                MediaDataController.store=new Drafts();
                BulletinFactory.warnings=0;
                try {new LiveChat().deferred(parts[1],action);}
                catch(AssertionError e){throw new AssertionError(caseName+"/"+action,e);}
            }
            return;
        }
        if(caseName.equals("commit")){
            String key=illgramVoiceKey(-100,31);
            DraftVoice draft=make("new.ogg");
            pushDraftVoiceMessage(-100,31,make("old.ogg"));
            assert !illgramCommitVoiceDraft(key,-100,31,draft,null);
            assert !illgramCommitVoiceDraft(key,-100,31,draft,"other.ogg");
            assert !illgramCommitVoiceDraft(key,-100,32,draft,null);
            user=78;
            assert !illgramCommitVoiceDraft(key,-100,31,draft,null);
            user=77;test=true;
            assert !illgramCommitVoiceDraft(key,-100,31,draft,null);
            test=false;
            SharedPreferences.failCommit=true;
            assert !illgramCommitVoiceDraft(key,-100,31,draft,"old.ogg");
            expect(-100,31,"old.ogg");
            new Drafts().expect(-100,31,"old.ogg");
            SharedPreferences.failCommit=false;
            assert illgramCommitVoiceDraft(key,-100,31,draft,"old.ogg");
            new Drafts().expect(-100,31,"new.ogg");
            return;
        }
        if (caseName.startsWith("locked-") || caseName.startsWith("control-")) {
            MediaDataController.store=this;
            String[] parts=caseName.split("-");
            if(parts[0].equals("locked")){
                IllgramFeatures.review=parts[2].equals("on");
                new LiveChat().runSwitch(parts[1],"locked");
            }else for(boolean review:new boolean[]{true,false}){
                IllgramFeatures.review=review;
                new LiveChat().runSwitch(parts[1],parts[2]);
            }
            return;
        }
        long a=100L,b=-101L,t=0L;
        assert Objects.hash(a,t)==4061 && Objects.hash(b,t)==4061;
        if (caseName.equals("comments") || caseName.equals("legacy-group")) {
            MediaDataController.store=this;
            Preview main=Preview.discussion(b,0), first=Preview.discussion(b,31), second=Preview.discussion(b,32);
            if (caseName.equals("legacy-group")) {
                var prefs=ApplicationLoader.applicationContext.getSharedPreferences("3voicedrafts_1",0);
                String unknown=make("unknown").toString();
                prefs.putString("p:77:-101:0",unknown).putString("p:77:100:0",make("private").toString())
                     .putString("p:77:-101:91",make("forum").toString());
                assert main.restore()==null && first.restore()==null : "旧群稿归属不明";
                main.pause("main");
                first.pause("first");
                main.apply(1);
                assert unknown.equals(prefs.getString("p:77:-101:0",null));
                Drafts reloaded=new Drafts();
                MediaDataController.store=reloaded;
                assert main.restore()==null && second.restore()==null;
                assert first.restore().path.equals("first");
                reloaded.expect(a,0,"private");
                reloaded.expect(b,91,"forum");
                return;
            }
            first.pause("first");
            assert main.restore()==null : "主群恢复了评论语音";
            assert second.restore()==null : "另一条评论恢复了语音";
            second.pause("second");
            main.pause("main");
            MediaDataController.store=new Drafts();
            assert first.restore().path.equals("first") && second.restore().path.equals("second");
            assert !first.illgramOwnsVoiceRecorder() : "录制编号不同，不能接管评论语音";
            MediaController.player.recordingGuid=first.recordingGuid;
            assert main.restore().path.equals("main") && first.illgramOwnsVoiceRecorder();
            first.apply(0);
            first.apply(7);
            second.apply(1);
            MediaDataController.store=new Drafts();
            assert second.restore()==null;
            MediaDataController.store.expect(b,31,"first",true,.3f,.7f);
            MediaDataController.store.expect(b,0,"main");
            return;
        }
        if (caseName.startsWith("controls-")) {
            MediaDataController.store=this;
            IllgramFeatures.review=caseName.endsWith("-on");
            Preview old=new Preview(), current=new Preview();
            var recorder=MediaController.player;
            recorder.recordingGuid=current.recordingGuid=10;
            String path=recorder.recordingDraftPath=old.audioToSendPath=current.audioToSendPath="same.ogg";
            pushDraftVoiceMessage(a,31,make(path));
            String action=caseName.split("-")[1];
            if (action.equals("dispatch")) {
                assert !old.entersSend() && !old.illgramOwnsVoiceRecorder();
                assert current.entersSend() && current.illgramOwnsVoiceRecorder();
                old.audioToSendPath="different.ogg";
                assert old.entersSend();
                return;
            }
            if (action.equals("detach")) {
                old.detachVoiceDraftForTopic(11);
                expect(a,31,path);
                current.detachVoiceDraftForTopic(12);
                new Drafts().expect(a,31,path,false,.3f,.7f);
                return;
            }
            int index=List.of("once","reset","text","restore","send","clear","cancel","exit").indexOf(action);
            old.apply(index);
            expect(a,31,path);
            new Drafts().expect(a,31,path);
            current.apply(index);
            Drafts after=new Drafts();
            if (index==7) after.expect(a,31,path,false,.3f,.7f);
            else if (index==0 || index==3 || index==5) after.expect(a,31,path,true,0f,1f);
            else assert after.getDraftVoice(a,31)==null;
            return;
        }
        if (caseName.startsWith("shared-")) {
            MediaDataController.store=this;
            IllgramFeatures.review=caseName.endsWith("-on");
            boolean asText=caseName.contains("-text-");
            Preview old=new Preview(), current=new Preview();
            var recorder=MediaController.player;
            recorder.recordingGuid=current.recordingGuid=10;
            var file=java.nio.file.Files.writeString(new File(caseName+".ogg").toPath(),"voice");
            String path=file.toAbsolutePath().toString();
            old.audioToSendPath=current.audioToSendPath=recorder.recordingDraftPath=path;
            pushDraftVoiceMessage(a,31,make(path));
            old.discard(asText);
            boolean exists=java.nio.file.Files.exists(file);
            assert exists && getDraftVoice(a,31)!=null && new Drafts().getDraftVoice(a,31)!=null && recorder.cleanups==0
                : "file="+exists+" memory="+(getDraftVoice(a,31)!=null)+" stored="+(new Drafts().getDraftVoice(a,31)!=null)
                    +" recorder calls="+recorder.cleanups;
            assert java.nio.file.Files.readString(file).equals("voice");
            expect(a,31,path);
            new Drafts().expect(a,31,path);
            var other=java.nio.file.Files.writeString(new File(caseName+"-old.ogg").toPath(),"old");
            old.audioToSendPath=other.toAbsolutePath().toString();
            old.discard(asText);
            assert !java.nio.file.Files.exists(other) && java.nio.file.Files.exists(file) && recorder.cleanups==0;
            expect(a,31,path);
            new Drafts().expect(a,31,path);
            current.discard(asText);
            assert !java.nio.file.Files.exists(file) && recorder.cleanups==2;
            assert getDraftVoice(a,31)==null && new Drafts().getDraftVoice(a,31)==null;
            return;
        }
        if (caseName.equals("output") || caseName.equals("trimmed")) {
            MediaDataController.store=this;
            Preview input=new Preview();
            var preview=new java.io.File("preview.ogg");
            var output=new java.io.File("finished.ogg");
            input.ready(preview);
            pushDraftVoiceMessage(a,31,make(preview.getAbsolutePath()));
            if (caseName.equals("trimmed")) input.finishTrimmed(output); else input.finish(output);
            assert new Drafts().getDraftVoice(a,31)==null : "resumed recording retained old preview";
            input.ready(preview);
            pushDraftVoiceMessage(a,31,make("newer"));
            if (caseName.equals("trimmed")) input.finishTrimmed(output); else input.finish(output);
            new Drafts().expect(a,31,"newer");
            return;
        }
        if (caseName.startsWith("stale")) {
            int index=Integer.parseInt(caseName.substring(5));
            MediaDataController.store=this;
            Preview first=new Preview(),second=new Preview();
            second.audioToSendPath="newTopic";
            pushDraftVoiceMessage(a,31L,make(first.audioToSendPath));
            pushDraftVoiceMessage(a,31L,make(second.audioToSendPath));
            first.apply(index);
            expect(a,31L,"newTopic");
            new Drafts().expect(a,31L,"newTopic");
            first.audioToSendPath=null;
            first.apply(index);
            new Drafts().expect(a,31L,"newTopic");
            second.apply(index);
            Drafts after=new Drafts();
            if (index==7) after.expect(a,31L,"newTopic",false,.3f,.7f);
            else if (index==0||index==3||index==5) after.expect(a,31L,"newTopic",true,0f,1f);
            else assert after.getDraftVoice(a,31L)==null;
            return;
        }
        if (caseName.startsWith("sidebar-")) {
            MediaDataController.store=this;
            long target=Long.parseLong(caseName.substring(8));
            pushDraftVoiceMessage(a,31L,make("oldTopic"));
            pushDraftVoiceMessage(a,target,make("target"));
            LiveChat page=new Sidebar();
            Preview input=page.chatActivityEnterView;
            MediaController.player.playing=input.audioToSendMessageObject;
            page.openSavedDialogFromSidebar(31);
            assert input.audioToSend!=null && input.recordingGuid==9;
            page.openSavedDialogFromSidebar(target);
            assert input.audioToSend==null && input.recordingGuid==11 && MediaController.player.playing==null;
            assert page.getSavedDialogId()==target && page.classGuid==input.recordingGuid;
            Drafts reloaded=new Drafts();
            reloaded.expect(a,31L,"oldTopic",false,.3f,.7f);
            reloaded.expect(a,target,"target");
            return;
        }
        if (caseName.equals("switch")) {
            MediaDataController.store=this;
            pushDraftVoiceMessage(a,31L,make("oldTopic"));
            pushDraftVoiceMessage(a,32L,make("target"));
            Preview input=new Preview();
            MediaController.player.playing=input.audioToSendMessageObject;
            input.detachVoiceDraftForTopic(11);
            input.threadMessageId=32;
            assert input.audioToSend==null && input.recordingGuid==11 && MediaController.player.playing==null;
            Drafts reloaded=new Drafts();
            reloaded.expect(a,31L,"oldTopic",false,.3f,.7f);
            reloaded.expect(a,32L,"target");
            assert reloaded.getDraftVoice(a,0)==null;
            return;
        }
        if (caseName.equals("legacy")) {
            Legacy old=new Legacy();
            old.pushDraftVoiceMessage(a,t,Legacy.DraftVoice.fromString(make("unknown").toString()));
            var legacy=ApplicationLoader.applicationContext.files.get("2voicedrafts_1");
            var snapshot=legacy.getAll();
            assert getDraftVoice(a,t)==null && getDraftVoice(b,t)==null : "旧稿没有归属，不应回填";
            toggleDraftVoiceOnce(b,t,true);
            setDraftVoiceRegion(a,t,.1f,.5f);
            pushDraftVoiceMessage(a,t,null);
            pushDraftVoiceMessage(b,t,make("new"));
            assert snapshot.equals(legacy.getAll());
            Legacy downgraded=new Legacy();
            assert downgraded.getDraftVoice(a,t).path.equals("unknown");
            assert downgraded.getDraftVoice(200,t)==null;
            downgraded.pushDraftVoiceMessage(b,t,null);
            new Drafts().expect(b,t,"new");
            return;
        }
        pushDraftVoiceMessage(a,t,make("A"));
        if (caseName.equals("identity")) {
            Drafts other=new Drafts(); other.currentAccount=49;
            assert other.getDraftVoice(a,t)==null;
            other.pushDraftVoiceMessage(a,t,make("otherSlot"));
            test=true; assert getDraftVoice(a,t)==null;
            pushDraftVoiceMessage(a,t,make("test"));
            test=false; user=88; assert getDraftVoice(a,t)==null;
            pushDraftVoiceMessage(a,t,make("otherUser"));
            user=0; assert getDraftVoice(a,t)==null;
            pushDraftVoiceMessage(a,t,null);
            user=77; expect(a,t,"A");
            test=true; expect(a,t,"test");
            test=false; user=88; expect(a,t,"otherUser");
            other.expect(a,t,"otherSlot");
            return;
        }
        if (caseName.equals("topic")) {
            long large=1L<<45;
            assert Objects.hash(a,t)==Objects.hash(a,-1L);
            pushDraftVoiceMessage(a,-1L,make("topic"));
            pushDraftVoiceMessage(a,large,make("large"));
            pushDraftVoiceMessage(Long.MIN_VALUE,Long.MAX_VALUE,make("extreme"));
            Drafts r=new Drafts();
            r.expect(a,t,"A");r.expect(a,-1L,"topic");r.expect(a,large,"large");
            r.expect(Long.MIN_VALUE,Long.MAX_VALUE,"extreme");
            return;
        }
        pushDraftVoiceMessage(b,t,make("B"));
        Drafts r=new Drafts();
        switch (caseName) {
            case "collision":
                expect(a,t,"A"); expect(b,t,"B"); r.expect(a,t,"A"); r.expect(b,t,"B");
                break;
            case "edits":
                r.toggleDraftVoiceOnce(b,t,true); r.setDraftVoiceRegion(a,t,.2f,.8f);
                Drafts loaded=new Drafts();
                loaded.expect(a,t,"A",false,.2f,.8f); loaded.expect(b,t,"B",true,0f,1f);
                break;
            case "remove":
                r.pushDraftVoiceMessage(a,t,null);
                assert r.getDraftVoice(a,t)==null; r.expect(b,t,"B");
                r=new Drafts(); r.expect(b,t,"B"); r.pushDraftVoiceMessage(a,t,make("again"));
                r.pushDraftVoiceMessage(b,t,null);
                Drafts after=new Drafts(); after.expect(a,t,"again"); assert after.getDraftVoice(b,t)==null;
                break;
            default: throw new AssertionError();
        }
    }
    public static void main(String[] args) throws Exception {new Drafts().run(args[0]);}
}
"""


RECOVERY = r"""
 boolean audioRecorderPaused,manualRecording,raiseToEarRecord,ignoreOnPause;
 boolean audioRecorderV2Active,audioRecorderV2Stopping,audioRecorderV2VoiceOnce;
 Object audioRecorderV2PendingResult;
 String recordingDraftPath;
 int sendAfterDone,detaches,releases,callbacks;
 boolean canDetach;
 MediaDataController.DraftVoice restored;
 class AudioRecorderV2Controller {
   boolean detachPreviewOutput(){detaches++;return canDetach;}
   void release(){releases++;}
 }
 AudioRecorderV2Controller audioRecorderV2Controller;
 void resetAudioRecorderV2State(){@RESET_ENGINE@}
 void recover(Object ticket){
   illgramRecoverVoice(1,-100,31,0,ticket,d->{callbacks++;restored=d;});
 }
 void life(String test) throws Exception {
   current=this;
   String mode=test.split("-")[1],when=test.split("-")[2];
   boolean copy=mode.startsWith("copy"),join=mode.equals("join"),hasOld=join||mode.equals("copyOld");
   File part=create("part.ogg","PART"),old=hasOld?create("old.ogg","OLD"):null;
   IllgramTake take=begin();
   if(hasOld){
     take.committed=old.getPath();
     store.pushDraftVoiceMessage(-100,31,MediaDataController.DraftVoice.of(this,old.getPath(),false,.2f,.8f));
   }
   Field field=new Field();
   field.illgramBeginVoice();
   NotificationCenter.error=field::illgramVoiceSaveError;
   if(when.equals("openPreexisting")){
     File older=create("previous.ogg","PREVIOUS");
     store.pushDraftVoiceMessage(-100,31,MediaDataController.DraftVoice.of(this,older.getPath(),false,.2f,.8f));
   }
   recordingAudioFile=part;
   recordingPrevAudioFile=join?old:null;
   audioRecorderV2Active=copy;
   if(copy)audioRecorderV2Controller=new AudioRecorderV2Controller();
   canDetach=mode.equals("copy");
   SharedPreferences.failCommit=when.equals("write");
   illgramPreview(take,join?old:null,part,copy,false,field::publish);
   boolean early=when.equals("early"),late=when.equals("late");
   if(!early)fileEncodingQueue.step();
   if(!early&&!late){
     drain();
     if(!when.equals("ok")&&!when.equals("write"))assert preview.delete();
     if(when.equals("switchLoss"))field.choose();
   }
   illgramParkVoice(1,7);
   assert illgramTake==take;
   field.close();
   drain();
   SharedPreferences.failCommit=false;
   Object ticket=illgramVoiceRecovery(1,-100,31,0);
   if(when.equals("ok")){
     assert ticket==null && take.pending==null && take.unconfirmed==null;
     indexed(preview);contents(preview,join?"OLDPART":"PART");return;
   }
   assert ticket!=null && illgramTake==null && recordingAudioFile==null && audioRecorderV2Controller==null;
   assert published==(early||late?0:1) && field.switches==0 && detaches==(copy?1:0) && releases==0;
   assert illgramVoiceRecovery(1,-100,32,0)==null && illgramVoiceRecovery(1,-200,31,0)==null;
   assert illgramVoiceRecovery(1,-100,31,4)==null;
   contents(part,"PART");if(hasOld)contents(old,"OLD");
   retry(null);assert failed==1;
   if(when.startsWith("open")){
     boolean worker=when.equals("openWorker"),uiRace=when.equals("openUI");
     boolean replacement=worker || uiRace || when.equals("openBefore");
     if(worker||uiRace)recover(ticket);
     if(uiRace)fileEncodingQueue.step();
     File next=create("new.ogg",when.equals("openEmpty")?"":"NEWER");
     if(when.equals("openMissing"))assert next.delete();
     var newer=MediaDataController.DraftVoice.of(new MediaController(),next.getPath(),true,.23f,.76f);
     newer.recordTimeCount=1737;newer.samplesCount=19;newer.writedFrame=22;
     String expected=newer.toString();
     if(!when.equals("openOriginal")&&!when.equals("openPreexisting"))store.pushDraftVoiceMessage(-100,31,newer);
     if(when.equals("openCache")){
       var other=MediaDataController.DraftVoice.fromString(expected);
       other.left=.3f;
       new MediaDataController().pushDraftVoiceMessage(-100,31,other);
     }
     drain();
     assert restored==null;
     assert !illgramPreferSavedVoice(1,-100,31,1,ticket) && !illgramPreferSavedVoice(1,-100,32,0,ticket);
     assert !illgramPreferSavedVoice(1,-100,31,0,new Object());
     store.user=91;
     assert !illgramPreferSavedVoice(1,-100,31,0,ticket);
     store.user=77;
     assert illgramPreferSavedVoice(1,-100,31,0,ticket)==replacement;
     if(replacement){
       for(int i=0;i<2;i++){
         assert illgramVoiceRecovery(1,-100,31,0)==null;
         recover(ticket);drain();
         assert restored==null && expected.equals(new MediaDataController().getDraftVoice(-100,31).toString());
         contents(next,"NEWER");
       }
     }else assert illgramVoiceRecovery(1,-100,31,0)==ticket;
     contents(part,"PART");if(hasOld)contents(old,"OLD");
     assert field.switches==0 && published==1;
     return;
   }
   if(when.equals("retryWrite"))SharedPreferences.failCommit=true;
   recover(ticket);
   recover(ticket);
   assert callbacks==1 && restored==null && fileEncodingQueue.size()==1;
   if(when.equals("account"))store.user=99;
   boolean race=when.equals("newer")||when.equals("replaced");
   if(when.equals("replaced")||when.equals("lostAgain"))fileEncodingQueue.step();
   if(when.equals("lostAgain"))assert take.pending.output.delete();
   File foreign=null;
   if(race){
     foreign=create("other.ogg","OTHER");
     var other=MediaDataController.DraftVoice.of(new MediaController(),foreign.getPath(),true,.3f,.6f);
     assert other!=null && recordingAudio==null;
     store.pushDraftVoiceMessage(-100,31,other);
     indexed(foreign);
   }
   drain();
   assert callbacks==2 && field.switches==0;
   if(race){
     assert restored==null && illgramVoiceRecovery(1,-100,31,0)==ticket;
     indexed(foreign);contents(foreign,"OTHER");contents(part,"PART");if(hasOld)contents(old,"OLD");
     return;
   }
   if(when.equals("account")||when.equals("retryWrite")||when.equals("lostAgain")){
     assert restored==null;
     if(when.equals("account"))assert illgramVoiceRecovery(1,-100,31,0)==null;
     store.user=77;SharedPreferences.failCommit=false;
     contents(part,"PART");if(hasOld)contents(old,"OLD");
     assert illgramVoiceRecovery(1,-100,31,0)==ticket;
     recover(ticket);drain();
   }
   assert restored!=null && illgramVoiceRecovery(1,-100,31,0)==null;
   File result=new File(restored.path);
   indexed(result);contents(result,join?"OLDPART":"PART");
   assert releases==(copy&&!canDetach?1:0) && field.switches==0;
   assert published==(early||late?0:1);
   recover(ticket);drain();assert restored==null;
 }
"""


DISK = r"""
class MediaDataController extends Base {
 static MediaDataController store=new MediaDataController();
 static MediaDataController getInstance(int account){assert account==1;return store;}
 @DATA@
}
class AutoDeleteMediaTask {static void unlockFile(File f){}}
class MessageObject {}
class Jobs extends ArrayDeque<Runnable>{
 final boolean background;
 Jobs(){this(false);}
 Jobs(boolean background){this.background=background;}
 void postRunnable(Runnable r){add(r);}
 void step(){
   boolean prior=SharedPreferences.background;
   SharedPreferences.background=background;
   try{remove().run();}finally{SharedPreferences.background=prior;}
 }
}
class AndroidUtilities {
 static Jobs ui=new Jobs();
 static void runOnUIThread(Runnable r){ui.add(r);}
}
class NotificationCenter {
 static int errors,recordStartError=5;
 static Runnable error=()->{};
 static NotificationCenter getInstance(int i){return new NotificationCenter();}
 void postNotificationName(int event,int id,String cause){assert cause.equals("illgramVoiceSave");errors++;error.run();}
}
class BulletinFactory {
 static int warnings;
 static BulletinFactory of(Object page){return new BulletinFactory();}
 BulletinFactory createErrorBulletin(String message){assert message.contains("重试");return this;}
 void show(){warnings++;}
}
class MediaController {
 @MC@
 static MediaController current;
 static MediaController getInstance(){return current;}
 class Field {
   boolean isInBubbleMode(){return false;}
   Field parentFragment=this;
   Object audioToSend;
   String audioToSendPath,illgramExpectedVoicePath;
   int currentAccount=1,recordingGuid=8;
   long dialog_id=-100;
   int getChatMode(){return 0;}
   int getCurrentAccount(){return currentAccount;}
   int getClassGuid(){return recordingGuid;}
   long getDialogId(){return dialog_id;}
   long getThreadId(){return 31;}
   long getTopicId(){return 31;}
   long getSendMonoForumPeerId(){return 0;}
   Field getChatActivityEnterView(){return this;}
   String illgramVoiceRecipient(){return "合成话题";}
   void illgramHideVoiceLabel(){}
   boolean recordingAudioVideo=true,illgramPauseRequested,illgramVoiceReady=true,destroyed,isPaused;
   int switches;
   boolean dictHold(){return false;}
   boolean isInVideoMode(){return false;}
   @TARGET@
   void illgramInvalidateVoiceSend(){}
   void illgramPauseForReview(){}
   boolean illgramUpdateRetry(){return false;}
   @SWITCH@

   void choose(){
     if(!illgramDeferVoiceSwitch(false,()->switches++))switches++;
   }
   void pause(){
     @PAUSE@
   }
   void deliver(File file){
     Object[] args={recordingGuid,new Object(),file.getAbsolutePath()};
     audioToSend=args[1];
     audioToSendPath=(String)args[2];
     illgramVoicePreviewReady();
   }
   void select(){assert illgramDeferVoiceSwitch(false,()->switches++) : "未确认存稿就换页";}
   boolean loseOnPreview;
   void publish(File file){
     MediaController.this.publish(file);
     recordingAudioVideo=false;
     illgramAwaitVoicePreview=true;
     audioToSend=new Object();
     audioToSendPath=file.getAbsolutePath();
     if(loseOnPreview){loseOnPreview=false;assert file.delete();}
     illgramVoicePreviewReady();
   }
 }
 static class Audio {long id=71;}
 Audio recordingAudio=new Audio();
 long samplesCount=3,recordTimeCount=700;
 int writtenFrame=4;
 short[] recordSamples={1,10,3};
 int recordingCurrentAccount=1,recordingGuid=8;
 long recordDialogId=-100,recordTopicId=31,recordMonoForumPeerId=0;
 File recordingPrevAudioFile,recordingAudioFile;
 Jobs fileEncodingQueue=new Jobs(true),ui=AndroidUtilities.ui;
 boolean failJoin;
 int joins,published,success,failed;
 File preview;
 MediaDataController store=MediaDataController.store;
 void requestRecordAudioFocus(boolean state){assert !state;}
 void setBluetoothScoOn(boolean state){assert !state;}
 boolean joinOpusFiles(String left,String right,String out) throws java.io.IOException {
   joins++;
   Files.writeString(Path.of(out),Files.readString(Path.of(left)));
   if(failJoin)return false;
   Files.writeString(Path.of(out),Files.readString(Path.of(right)),StandardOpenOption.APPEND);
   return true;
 }
 File create(String name,String content) throws Exception {
   return Files.writeString(Path.of(name),content).toFile().getAbsoluteFile();
 }
 void contents(File f,String value) throws Exception {
   assert f.isFile() && Files.readString(f.toPath()).equals(value) : f.getName();
 }
 IllgramTake begin(){return illgramTake=new IllgramTake(1,-100,31,8,0,null);}
 void publish(File output){published++;preview=output;}
 void retry(String path){illgramRetryVoiceSave(8,path,()->success++,()->failed++);}
 void indexed(File f){
    var d=new MediaDataController().getDraftVoice(-100,31);
    assert d!=null && d.path.equals(f.getAbsolutePath()) : "索引错指 "+f.getName();
 }
 void drain(){
   int left=24;
   while(!ui.isEmpty() || !fileEncodingQueue.isEmpty()){
     assert --left>0 : "回调重复排队";
     if(!fileEncodingQueue.isEmpty())fileEncodingQueue.step();
     else ui.step();
   }
 }
 void unchanged(Field field,IllgramTake take,IllgramSave save,File old,File part,int notices) throws Exception {
   assert field.switches==0 && BulletinFactory.warnings==notices : "回滚写失败后应留在原会话并提示";
   assert !take.saved && take.pending==save && !save.busy && !illgramVoiceSaved(8,null) : "重试凭据丢失";
   contents(part,"PART");
   if(old!=null)contents(old,"OLD");
   assert fileEncodingQueue.isEmpty() && ui.isEmpty() : "未点击时不应自行重试";
 }
 void conflict(String type,Field field,File old,File part,File vanished,String fault) throws Exception {
   boolean late=type.startsWith("late");
   if(late){
     field.select();
     assert !fileEncodingQueue.isEmpty() && field.switches==0;
     if(type.equals("lateUI")){
       while(!fileEncodingQueue.isEmpty())fileEncodingQueue.step();
       assert !ui.isEmpty() && field.switches==0;
     }
     begin();
     field.illgramBeginVoice();
   }
   // 模拟另一窗口抢先保存。路径相同时，修改裁剪和单次收听，原任务不得覆盖。
   File next=type.equals("samePath") ? (fault.equals("commitFalse")?old:vanished) : create("other.ogg","OTHER");
   if(!next.exists())Files.writeString(next.toPath(),"OTHER");
   MediaDataController.DraftVoice foreign=MediaDataController.DraftVoice.of(this,next.getPath(),true,.1f,.6f);
   store.pushDraftVoiceMessage(-100,31,foreign);
   if(!late)field.select();
   drain();
   assert field.switches==0 : "过期回调不应换页";
   assert foreign.toString().equals(new MediaDataController().getDraftVoice(-100,31).toString()) : "并发新稿被覆盖";
   contents(next,next.equals(old)?"OLD":"OTHER");
   contents(old,"OLD");contents(part,"PART");
 }

 void manual(String mode,String action) throws Exception {
   current=this;
   boolean copy=mode.startsWith("copy"),join=mode.equals("join"),hasOld=join||mode.equals("copyOld");
   boolean lost=action.endsWith("Loss"),gap=action.startsWith("gap"),active=action.startsWith("active");
   File part=create("part.ogg","PART"),old=hasOld?create("old.ogg","OLD"):null;
   IllgramTake take=begin();
   if(hasOld){
     take.committed=old.getAbsolutePath();
     store.pushDraftVoiceMessage(-100,31,MediaDataController.DraftVoice.of(this,take.committed,false,.2f,.8f));
   }
   Field field=new Field();
   field.illgramBeginVoice();
   NotificationCenter.error=field::illgramVoiceSaveError;
   if(active)field.choose();
   illgramPreview(take,join?old:null,part,copy,true,file->{
     publish(file);
     field.pause();
     if(gap && published==1){
       if(lost)assert file.delete();
       field.choose();
     }
     if(field.switches==0){
       field.deliver(file);
       if(action.contains("Repeat")){
         field.pause();
         field.deliver(file);
       }
       if(published==1 && action.startsWith("activeBack"))field.illgramDeferVoiceSwitch(true,()->{throw new AssertionError();});
     }
   });
   fileEncodingQueue.step();
   ui.step();
   drain();
   if(!gap && (!active || action.startsWith("activeBack"))){
     assert field.switches==0 && published==1 && preview.exists();
     indexed(preview);
     if(action.startsWith("detach")){
       String path=field.audioToSendPath;
       store.setDraftVoiceRegion(-100,31,.23f,.76f,path);
       boolean normal=action.equals("detachNormal"),late=action.contains("Late")||action.endsWith("User");
       if(late)field.choose();
       if(action.endsWith("User"))store.user=78;
       var writer=action.endsWith("External")?new MediaDataController():store;
       var next=MediaDataController.DraftVoice.of(this,path,false,.32f,.81f);
       String expected=next.toString();
       if(!normal)writer.pushDraftVoiceMessage(-100,31,next);
       if(!late)field.choose();
       assert field.switches==1;
       field.detachVoiceDraftForTopic(9);
       var after=new MediaDataController();
       after.user=store.user;
       var current=after.getDraftVoice(-100,31);
       if(normal)assert current.once && current.left==.14f && current.right==.73f;
       else assert current!=null && expected.equals(current.toString()) : "旧页覆盖了同路径新稿";
       contents(preview,join?"OLDPART":"PART");
       return;
     }
     if(action.contains("Edit")){
       String path=field.audioToSendPath;
       if(!action.contains("Trim"))store.toggleDraftVoiceOnce(-100,31,false,path);
       if(!action.contains("Once"))store.setDraftVoiceRegion(-100,31,.23f,.76f,path);
       var edit=new MediaDataController().getDraftVoice(-100,31);
       assert edit.once==action.contains("Trim");
       assert edit.left==(action.contains("Once")?0f:.23f) && edit.right==(action.contains("Once")?1f:.76f);
       if(action.contains("Newer") || action.contains("External")){
         // 另一个写入者复用路径。覆盖同一缓存和绕开缓存两种，后者再触发一次本页编辑。
         boolean external=action.contains("External");
         var writer=external?new MediaDataController():store;
         var next=MediaDataController.DraftVoice.of(this,path,true,.32f,.81f);
         String expected=next.toString();
         writer.pushDraftVoiceMessage(-100,31,next);
         store.setDraftVoiceRegion(-100,31,.41f,.79f,path);
         assert preview.delete();
         for(int i=1;i<=2;i++){
           field.choose();drain();
           assert field.switches==0 && BulletinFactory.warnings==i;
           assert expected.equals(new MediaDataController().getDraftVoice(-100,31).toString());
           contents(part,"PART");if(hasOld)contents(old,"OLD");
         }
         return;
       }
     }
     if(lost)assert preview.delete();
     field.choose();
     drain();
   }
   var before=new MediaDataController().getDraftVoice(-100,31);
   boolean dangling=before!=null&&!new File(before.path).isFile();
   String details="switch="+field.switches+" warnings="+BulletinFactory.warnings+
       " dangling="+dangling+" old="+(hasOld?old.exists():"-")+" source="+part.exists()+" pending="+(take.pending!=null);
   if(lost){
     if(field.switches!=0||BulletinFactory.warnings==0||dangling){
       throw new AssertionError(mode+" "+action+" "+details);
     }
     if(action.contains("Edit")){
       assert BulletinFactory.warnings==1 && take.pending!=null;
       assert hasOld ? before!=null && before.path.equals(old.getPath()) && !before.once
              && before.left==.2f && before.right==.8f : before==null;
       contents(part,"PART");if(hasOld)contents(old,"OLD");
     }
     field.choose();
     drain();
     assert field.switches==1 && illgramVoiceSaved(8,field.audioToSendPath) : "重试失败 "+details;
     indexed(preview);contents(preview,join?"OLDPART":"PART");
     if(action.contains("Edit")){
       var edit=new MediaDataController().getDraftVoice(-100,31);
       assert edit.once==action.contains("Trim");
       assert edit.left==(action.contains("Once")?0f:.23f) && edit.right==(action.contains("Once")?1f:.76f);
       assert BulletinFactory.warnings==1 && take.pending==null && take.unconfirmed==null;
     }
   }else assert field.switches==1 && !dangling && BulletinFactory.warnings==0 : details;
   System.out.println("OK "+mode+" "+action+" "+details);
 }
 void window(String test) throws Exception {
   String[] options=test.split("-");
   boolean early=options[0].equals("beforeUI"),copy=options[1].startsWith("copy");
   boolean join=options[1].equals("join"),hasOld=join || options[1].equals("copyOld");
   boolean race=options[2].equals("newer");
   File part=create("source.ogg","PART"),old=hasOld?create("prior.ogg","OLD"):null;
   IllgramTake take=begin();
   if(hasOld){
     take.committed=old.getAbsolutePath();
     store.pushDraftVoiceMessage(-100,31,MediaDataController.DraftVoice.of(this,take.committed,false,.2f,.8f));
   }
   Field field=new Field();
   field.loseOnPreview=options[0].equals("beforePreview");
   field.illgramBeginVoice();
   NotificationCenter.error=field::illgramVoiceSaveError;
   field.select();
   illgramPreview(take,join?old:null,part,copy,true,field::publish);
   IllgramSave save=take.pending;
   fileEncodingQueue.step();
   File vanished=save.output;
   indexed(vanished);
   if(field.loseOnPreview){
     ui.step();
     assert published==1 && !vanished.exists();
   }else if(!early){
     ui.step();
     assert published==1 && field.switches==0 && !ui.isEmpty() : "未走到换页前窗口";
   }
   if(!options[0].equals("beforePreview"))Files.delete(vanished.toPath());
   File newer=null;
   if(race){
     newer=create("other.ogg","OTHER");
     store.pushDraftVoiceMessage(-100,31,MediaDataController.DraftVoice.of(this,newer.getPath(),false,0,1));
   }
   boolean rollback=!race && !options[2].equals("retry");
   String fault=options[2];
   SharedPreferences prefs=ApplicationLoader.applicationContext.getSharedPreferences("3voicedrafts_1",0);
   String key=store.illgramVoiceKey(-100,31);
   String bad=prefs.getString(key,null);
   String previous=old==null?null:MediaDataController.DraftVoice.of(this,old.getPath(),false,.2f,.8f).toString();
   if(rollback)SharedPreferences.fault=fault;
   drain();
   assert field.switches==0 && BulletinFactory.warnings==1 && !take.saved && take.pending==save : "缺文件时没有留页提示或未恢复重试状态";
   List<String> errors=new ArrayList<>();
   if(rollback){
     assert SharedPreferences.attempts==1 : "回滚应仅尝试一次";
     unchanged(field,take,save,old,part,1);
     String raw=fault.equals("commitFalse")?previous:bad;
     assert Objects.equals(raw,prefs.getString(key,null)) : "偏好原值与注入故障不符";
     String extra=options.length==4?options[3]:"";
     if(extra.equals("persist")){
       SharedPreferences.watchRetry=true;
       field.select();
       assert fileEncodingQueue.size()==1 && SharedPreferences.attempts==1 : "重试须由后台队列处理";
       drain();
       unchanged(field,take,save,old,part,2);
       assert SharedPreferences.attempts==2 : "一次点击不应循环重试";
       assert Objects.equals(raw,prefs.getString(key,null)) : "持续故障期间偏好原值异常";
       SharedPreferences.watchRetry=false;
     }
     SharedPreferences.fault="";
     if(!extra.isEmpty() && !extra.equals("persist")){
       conflict(extra,field,old,part,vanished,fault);
       return;
     }
     assert Objects.equals(raw,prefs.getString(key,null)) : "故障解除前后不应自动改写索引";
     SharedPreferences.watchRetry=true;
   }
   if(!part.exists())errors.add("原录音丢失");
   if(hasOld && !old.exists())errors.add("旧片段已删");
   MediaDataController.DraftVoice read=new MediaDataController().getDraftVoice(-100,31);
   if(race){indexed(newer);contents(newer,"OTHER");}
   else if(hasOld){
     if(read==null || !old.getPath().equals(read.path) || read.left!=.2f || read.right!=.8f || read.once)
       errors.add("旧索引或裁剪区间未恢复");
   }else if(read!=null)errors.add("首次录音留下失效索引");
   field.select();
   if(rollback)assert fileEncodingQueue.size()==1 && field.switches==0 : "未排队显式重试";
   drain();
   if(rollback){
     assert SharedPreferences.foregroundWrites==0 : "重试在界面线程执行偏好写入";
     MediaDataController.DraftVoice finalDraft=new MediaDataController().getDraftVoice(-100,31);
     if(finalDraft==null || !Objects.equals(prefs.getString(key,null),finalDraft.toString()))
       errors.add("重试后独立读回与偏好值不符");
   }
   if(race){
     indexed(newer);contents(newer,"OTHER");
     assert field.switches==0 : "并发新稿被覆盖";
   }else if(field.switches!=1 || !illgramVoiceSaved(8,field.audioToSendPath)){
     errors.add("留页重试不能恢复");
   }else{
     assert published==(early?1:2) : "重建后没有重新发布预览";
     indexed(preview);contents(preview,join?"OLDPART":"PART");
     assert preview.getAbsolutePath().equals(field.audioToSendPath);
   }
   assert errors.isEmpty() : test+" "+errors;
 }
 void run(String test) throws Exception {
   current=this;
   if(test.startsWith("before")){window(test);return;}
   File old=create("old.ogg","OLD"),part=create("part.ogg","PART");
   IllgramTake take=begin();
   take.committed=old.getAbsolutePath();
   store.pushDraftVoiceMessage(-100,31,MediaDataController.DraftVoice.of(this,take.committed,false,0,1));
   boolean copy=test.startsWith("copy");
   failJoin=test.equals("merge");
   SharedPreferences.failCommit=test.equals("index")||test.equals("copyFail");
   illgramPreview(take,copy?null:old,part,copy,true,this::publish);
   IllgramSave save=take.pending;
   assert save!=null&&save.busy&&published==0;
   if(test.equals("oldWorker")){
     begin();
     fileEncodingQueue.step();ui.step();
     assert joins==0 && published==0;
     indexed(old);contents(old,"OLD");contents(part,"PART");
     return;
   }
   fileEncodingQueue.step();
   contents(old,"OLD");contents(part,"PART");
   assert published==0&&!illgramVoiceSaved(8,null);
   if(test.equals("reverseUI")){
     File newer=create("new-source.ogg","NEW");
     IllgramTake current=begin();
     current.committed=save.output.getAbsolutePath();
     illgramPreview(current,null,newer,true,true,this::publish);
     fileEncodingQueue.step();
     assert ui.size()==2;
     ui.removeLast().run();
     assert published==1 && illgramVoiceSaved(8,preview.getPath());
     File seen=preview;
     ui.step();
     assert published==1 && seen.equals(preview) && illgramVoiceSaved(8,seen.getPath());
     indexed(seen); contents(seen,"NEW"); contents(old,"OLD"); contents(part,"PART");
     return;
   }
   if(test.equals("oldUI")){
     File next=create("new.ogg","NEW");
     begin();
     store.pushDraftVoiceMessage(-100,31,MediaDataController.DraftVoice.of(this,next.getPath(),true,0,1));
     ui.step();
     assert published==0&&!illgramVoiceSaved(8,null);
     indexed(next);contents(next,"NEW");contents(old,"OLD");contents(part,"PART");
     return;
   }
   ui.step();
   if(failJoin || SharedPreferences.failCommit){
      indexed(old);contents(old,"OLD");contents(part,"PART");
      assert !take.saved && !illgramVoiceSaved(8,null) && take.pending==save;
      if(failJoin){
        assert published==0 && NotificationCenter.errors==1 && save.output==null;
        assert new File(".").list((dir,s)->s.startsWith("voice_")).length==0;
      }else{
        assert published==1 && NotificationCenter.errors==0;
        contents(preview,copy?"PART":"OLDPART");
      }
      failJoin=SharedPreferences.failCommit=false;
      retry("wrong.ogg");assert failed==1 && fileEncodingQueue.isEmpty();
      String retryPath=preview==null?null:preview.getAbsolutePath();
      retry(retryPath);retry(retryPath);
      assert failed==2 && fileEncodingQueue.size()==1;
      fileEncodingQueue.step();
      assert success==0 && old.exists() && part.exists();
      ui.step();
      assert success==1 && failed==2 && joins==(copy?0:test.equals("merge")?2:1);
   }
   assert published==1 && take.pending==null && take.saved;
   assert illgramVoiceSaved(8,preview.getPath()) && !illgramVoiceSaved(7,null);
   indexed(preview);contents(preview,copy?"PART":"OLDPART");
   assert illgramConfirmVoiceSwitch(8,preview.getPath());
   drain();
   assert !old.exists();
   if(copy){assert !preview.equals(part);contents(part,"PART");}else assert !part.exists();
 }
 public static void main(String[] args)throws Exception{
   if(args[0].startsWith("manual-")){
     String[] test=args[0].split("-");
     new MediaController().manual(test[1],test[2]);
   }else new MediaController().run(args[0]);
   System.out.println("OK "+args[0]);
 }
}
"""


if __name__ == "__main__":
    unittest.main(verbosity=2)
