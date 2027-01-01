# SPDX-License-Identifier: GPL-2.0-or-later
"""传入已叠加补丁、包含所有模块源码的宿主目录，在本地跑回执检查。"""
from collections import Counter
from hashlib import sha256
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest

HERE = Path(__file__).resolve().parent
JAVA = "TMessagesProj/src/main/java/org/telegram/"
MC = JAVA + "messenger/MessagesController.java"
LC = JAVA + "messenger/LocationController.java"
SCHEMA = JAVA + "tgnet/TLRPC.java"
MEDIA = JAVA + "messenger/MediaDataController.java"
BOT = JAVA + "messenger/BotForumHelper.java"
VOIP = JAVA + "messenger/voip/VoIPService.java"
EMOJI = JAVA + "ui/EmojiAnimationsOverlay.java"
CONTENTS = ("channels_readMessageContents", "messages_readMessageContents")
ROOT = None


def setUpModule():
    """普通测试发现也检查所有模块，固定宿主的对象库与索引始终只读。"""
    global ROOT
    if ROOT is not None:
        return
    from mercury_sources import LAYERS
    host = Path(os.getenv("FLUXGRAM_TEST_HOST") or HERE.parents[3] / "host").resolve()
    scratch = tempfile.TemporaryDirectory(prefix="quiet-source-")
    unittest.addModuleCleanup(scratch.cleanup)
    work = Path(scratch.name)
    objects = work / "objects"
    objects.mkdir()
    ROOT = work / "source"
    ROOT.mkdir()
    env = dict(os.environ, GIT_INDEX_FILE=str(work / "index"), GIT_OBJECT_DIRECTORY=str(objects),
               GIT_ALTERNATE_OBJECT_DIRECTORIES=str(host / ".git/objects"), GIT_OPTIONAL_LOCKS="0",
               GIT_ALLOW_PROTOCOL="", GIT_NO_LAZY_FETCH="1")

    def git(*args, **kwargs):
        return subprocess.check_output(["git", "-C", host, *args], env=env, **kwargs)

    git("read-tree", LAYERS["PIN"])
    for name in LAYERS["BASE"] + LAYERS["CORE"]:
        LAYERS["_apply_layer"](host, git, name)
    sources = git("ls-files", "-z", "--", "*.java", "*.kt", "*.kts", "*.c", "*.cpp", "*.cc", "*.h", "*.hpp")
    git("checkout-index", "--prefix=" + str(ROOT) + "/", "-z", "--stdin", input=sources)

# 每个方法登记网络调用次数及请求种类。密聊、限时、贴纸、群通话、互动动画也在登记之内。
EXITS = {
    (MC, "markMessageContentAsRead"): (2, CONTENTS),
    (MC, "markMentionMessageAsRead"): (2, CONTENTS),
    (MC, "markMessageAsRead2"): (2, CONTENTS),
    (MC, "completeReadTask"): (3, ("messages_readDiscussion", "messages_readSavedHistory",
                                  "channels_readHistory", "messages_readHistory", "messages_readEncryptedHistory")),
    (MC, "markMentionsAsRead"): (1, ("messages_readMentions",)),
    (MC, "markReactionsAsRead"): (1, ("messages_readReactions",)),
    (MC, "markPollVotesAsRead"): (1, ("messages_readPollVotes",)),
    (LC, "markLiveLoactionsAsRead"): (1, CONTENTS),
    (MEDIA, "markFeaturedStickersAsRead"): (1, ("messages_readFeaturedStickers",)),
    (MEDIA, "markFeaturedStickersByIdAsRead"): (1, ("messages_readFeaturedStickers",)),
    (MC, "sendTyping"): (2, ("messages_setTyping", "messages_setEncryptedTyping")),
    (MC, "cancelVisibleTyping"): (2, ("messages_setTyping", "messages_setEncryptedTyping")),
    (BOT, "stopStreaming"): (1, ("messages_setTyping",)),
    (VOIP, "createGroupInstance"): (1, ("messages_setTyping",)),
    (EMOJI, "sendCurrentTaps"): (1, ("messages_setTyping",)),
}
TYPE = re.compile(r"\bTL_((?:messages|channels)_(?:read\w+|set\w*Typing))\b")
SEND = re.compile(r"\bsendRequest\w*\s*\(")
METHOD = re.compile(r"^(    |\t)(?:(?:public|private|protected) )?(?:static )?(?:void|boolean) (\w+)\(", re.M)
CALL = re.compile(r"\b(markDialogAsRead\w*|sendReadNow|markMessageAsRead2|markMentionMessageAsRead|"
                  r"mark(?:Voice)?MessageContentAsRead|markLiveLoactionsAsRead)\b")
# 外部调用及内部重载转发一起登记，防止新增调用误用列表保留的主动入口。
CALLERS = {
    "ui/DialogsActivity": {"markDialogAsRead": 2},
    "ui/ChatActivity": {"markDialogAsReadAuto": 3, "markDialogAsReadNow": 1, "sendReadNow": 1,
                        "markMentionMessageAsRead": 2, "markMessageAsRead2": 2},
    "ui/TopicsFragment": {"markDialogAsReadExplicit": 1},
    "ui/LocationActivity": {"markLiveLoactionsAsRead": 2},
    "ui/PopupNotificationActivity": {"markDialogAsReadAuto": 1},
    "ui/Components/PopupAudioView": {"markMessageContentAsRead": 1},
    "messenger/LocationController": {"markLiveLoactionsAsRead": 1},
    "messenger/MediaController": {"markMessageContentAsRead": 1},
    "messenger/SendMessagesHelper": {"markDialogAsReadAuto": 1},
    "messenger/AutoMessageHeardReceiver": {"markDialogAsReadExplicit": 1},
    "messenger/WearReplyReceiver": {"markDialogAsReadAuto": 1, "markVoiceMessageContentAsRead": 1},
    "messenger/car/HomeScreen": {"markDialogAsReadExplicit": 1, "markDialogAsReadAuto": 1},
    "messenger/MessagesStorage": {"markMessageAsRead2": 2, "markDialogAsReadExplicit": 1,
                                  "markMentionMessageAsRead": 1, "markVoiceMessageContentAsRead": 3,
                                  "markMessageContentAsRead": 1},
    "messenger/MessagesController": {"markDialogAsReadExplicit": 3, "markDialogAsRead": 4,
                                     "markDialogAsReadAuto": 3, "markDialogAsReadNow": 1, "sendReadNow": 2,
                                     "markMessageContentAsRead": 3, "markMentionMessageAsRead": 3,
                                     "markMessageAsRead2": 3},
}


def inventory(root, callers=None):
    """统计类型引用及方法内发送次数，额外检查 Kotlin 别名导入、跨行写法、含零字节源码。"""
    found = Counter()
    for folder, dirs, files in os.walk(root):
        if ".git" in dirs:
            dirs.remove(".git")
        for name in files:
            if not name.endswith((".java", ".kt", ".kts", ".c", ".cpp", ".cc", ".h", ".hpp")):
                continue
            path = Path(folder, name)
            data = path.read_bytes()
            if callers is not None and (b"mark" in data or b"sendReadNow" in data):
                names = CALL.findall(data.decode("utf-8", errors="replace"))
                if names:
                    callers[path.relative_to(root).as_posix()] = Counter(names)
            if b"TL_messages_" not in data and b"TL_channels_" not in data:
                continue
            rel = path.relative_to(root).as_posix()
            source = re.sub(r"^[ \t]*//.*", "", data.decode("utf-8", errors="replace"), flags=re.M)
            if not TYPE.search(source):
                continue
            for kind in TYPE.findall(source):
                found[rel, "", kind] += 1
            for match in METHOD.finditer(source):
                end = source.find("\n" + match[1] + "}", match.end())
                body = source[match.start():end]
                if TYPE.search(body):
                    for kind in TYPE.findall(body):
                        found[rel, match[2], kind] += 1
                    found[rel, match[2], "sendRequest"] += len(SEND.findall(body))
    return found


def expected_inventory():
    wanted = Counter()
    for (path, method), (count, kinds) in EXITS.items():
        wanted[path, method, "sendRequest"] = count
        for kind in kinds:
            wanted[SCHEMA, "", kind] = 1
            wanted[path, "", kind] += 2
            wanted[path, method, kind] += 2
    return wanted


class ReceiptRegistry(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if ROOT is not None:
            cls.callers = {}
            cls.found = inventory(ROOT, cls.callers)

    def test_new_exit_is_detected(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp, "newModule/src/feature/Reply.kt")
            path.parent.mkdir(parents=True)
            path.write_text("import x.TL_messages_readHistory as Mark\nfun send() = Mark()\n", encoding="utf-8")
            self.assertEqual(inventory(Path(tmp)), Counter({("newModule/src/feature/Reply.kt", "", "messages_readHistory"): 1}))

    def test_all_modules(self):
        found, wanted = self.found, expected_inventory()
        self.assertEqual(found, wanted, f"请核查新增或变动的回执出口 {found - wanted}，缺少 {wanted - found}")

    def test_callers(self):
        self.maxDiff = None
        self.assertEqual(self.callers, {JAVA + path + ".java": counts for path, counts in CALLERS.items()})
        chat = (ROOT / JAVA / "ui/ChatActivity.java").read_text(encoding="utf-8")
        for site in re.finditer(r"\.markMentionMessageAsRead\(", chat):
            guard = chat.rfind("if (!message.isVoice() && !message.isRoundVideo()) {", 0, site.start())
            self.assertNotEqual(guard, -1)
            self.assertLess(site.start(), chat.index("message.setContentIsRead();", guard))
        car = (ROOT / JAVA / "messenger/car/HomeScreen.java").read_text(encoding="utf-8")
        self.assertIn("markDialogAsReadAuto(", block(car, "public void onTextReply(", "        "))
        self.assertIn("markDialogAsReadExplicit(", block(car, "public void onMarkAsRead(", "        "))

    def test_typing_does_not_gate_actions(self):
        # 与实际输入请求测试配套，防止发送、上传、录音或选贴纸改为依赖输入提示的返回值。
        for path, count in (("ui/ChatActivity", 1), ("messenger/DownloadController", 8),
                            ("ui/Components/ChatActivityEnterView", 3), ("ui/Components/EmojiView", 2)):
            with self.subTest(path=path):
                source = (ROOT / JAVA / (path + ".java")).read_text(encoding="utf-8")
                calls = [line.strip() for line in source.splitlines() if ".sendTyping(" in line]
                self.assertEqual(count, len(calls))
                for line in calls:
                    self.assertRegex(line, r"^(?:(?:accountInstance\.)?getMessagesController\(\)|"
                                           r"MessagesController\.getInstance\(currentAccount\))\.sendTyping\(.*\);$")
        for path in ("messenger/SendMessagesHelper", "messenger/MediaController", "messenger/FileLoader"):
            with self.subTest(path=path):
                source = (ROOT / JAVA / (path + ".java")).read_text(encoding="utf-8")
                self.assertNotIn("QuietRead.blocked(", source)

    def test_unchanged_actions(self):
        # 防回归登记，逐方法比对改动前的宿主，保护机器人停止、群通话、互动、提醒及销毁任务。
        methods = [
            (BOT, "stopStreaming", "c241b95a34c6128e11ff376f1ab44ec33bf91c10ea96841f8636ee471534778d"),
            (VOIP, "createGroupInstance", "274dfac129f5afadb5c178b146705851deefe298ca4ee3645d60e3a251f3d0fa"),
            (EMOJI, "sendCurrentTaps", "88ff43a54e5c10c3fcff0d6a61b688e98a1f3023901735c99f13b55516010865"),
            (MC, "markMessageAsRead2", "3a5fe89f5fa3a711631426c60a47221da80772e609a4c13b8ca0cc57039f9b09"),
            (MC, "markMessageAsRead", "16bd447057b6b61b69b8a61dede70e73fc0757d74295c385babf0462cacde353"),
            (MC, "markMentionsAsRead", "d450ddf2136c5eea39f01ce59684766a97165b2b8502d4294bceb50b94b8c8a4"),
            (MC, "markMentionMessageAsRead", "f57d6be5f1422d319df0b3c9fc68f02eff6f0356e47ba09e0bb2a3f678c22a33"),
            (MC, "markReactionsAsRead", "87a25ec8b3203dd62d81b37bf81b5f088a0cf8c7129d35dd377069a1af5d3f6d"),
            (MC, "markPollVotesAsRead", "141388ed6cda700dc10812d4d3fe738f288dc4ff1451ae8c8fb6ac1ef052dd41"),
            (JAVA + "ui/ChatActivity.java", "sendSecretMessageRead",
             "9ad96b721a757f68d18013c43cc3492bd88c7aa62efc1e851db7a4e6b3f2b023"),
        ]
        for path, method, digest in methods:
            with self.subTest(method=method):
                source = (ROOT / path).read_text(encoding="utf-8")
                pattern = r"^([ \t]+)(?:private|public|protected) (?:void|Runnable) " + method + r"\(.*?^\1}"
                body = "".join(m[0] for m in re.finditer(pattern, source, re.M | re.S))
                self.assertEqual(sha256(body.encode("utf-8")).hexdigest(), digest)


def block(source, start, indent="    "):
    pos = source.index(start)
    return source[pos:source.index("\n" + indent + "}", pos) + len(indent) + 2]


class ReceiptProbe(unittest.TestCase):
    def test_chat_menu(self):
        from quiet_menu import main
        main(ROOT)

    def test_typing_and_restart(self):
        from quiet_state import main
        main(ROOT)

    def test_notification_races(self):
        from quiet_notifications import NotificationRace
        case = NotificationRace("test_pending_read")
        case.host = ROOT
        case.debug()

    def test_default(self):
        self.run_cases(("normal",))

    def test_receipts(self):
        self.run_cases(("history", "media", "exceptions", "queue", "manual", "reply", "notification", "stale"))

    def run_cases(self, cases):
        from mercury_sources import jdk_bin
        mc = (ROOT / MC).read_text(encoding="utf-8")
        lc = (ROOT / LC).read_text(encoding="utf-8")
        def messenger(cls):
            return (ROOT / JAVA / f"messenger/{cls}.java").read_text(encoding="utf-8")
        storage = messenger("MessagesStorage")
        start = "public long readGeneration(" if "public long readGeneration(" in mc else "public void markMessageContentAsRead("
        tasks = [block(mc, "private static class ReadTask"),
                 mc[mc.index(start):mc.index("public long createDeleteShowOnceTask(")],
                 mc[mc.index("public void markMessageAsRead2("):mc.index("public void fetchCommunityPendingJoinRequests(")],
                 block(mc, "public void markReactionsAsRead("),
                 block(mc, "public void markPollVotesAsRead("),
                 block(lc, "public void markLiveLoactionsAsRead("),
                 block(messenger("BotForumHelper"), "public void stopStreaming("),
                 block(messenger("SendMessagesHelper"), "public void sendNotificationCallback("),
                 block(messenger("car/HomeScreen"), "private static final class TelegramConversationCallback "),
                 storage[storage.index("public void markVoiceMessageContentAsRead("):storage.index("public void markMessagesContentAsRead(")]]
        probe = (HERE / "quiet/ReceiptProbe.java.txt").read_text(encoding="utf-8")
        if "public long readGeneration(" in mc:
            body = messenger("QuietRead")
            policy = body[body.index("public final class QuietRead"):].replace("public final class", "final class", 1)
            owner = "task.owner = config.clientUserId; task.generation = QuietRead.generation(currentAccount);"
        else:
            # 旧宿主没有开关，只有测试驱动需要兼容新入口。真实控制器仍走原来的发包路径。
            policy = """class QuietRead {
                static int state(int slot) { return 0; }
                static void setEnabled(int slot, boolean on, Utilities.Callback<Boolean> done) { done.run(true); }
            }"""
            owner = ""
        probe = probe.replace("@QUIET@", policy).replace("@TASK_OWNER@", owner)
        for token, cls in [("@WEAR@", "WearReplyReceiver"), ("@HEARD@", "AutoMessageHeardReceiver")]:
            source = messenger(cls)
            probe = probe.replace(token, source[source.index("public void onReceive("):source.rindex("}")])
        if "markDialogAsReadAuto(" not in mc:
            # 旧版只有一个入口，保留真实调用以复现未拦回执的情况。
            probe = probe.replace("markDialogAsReadAuto(", "markDialogAsRead(")
        jdk = jdk_bin()
        with tempfile.TemporaryDirectory() as tmp:
            test = Path(tmp, "ReceiptProbe.java")
            test.write_text(probe.replace("@METHODS@", "\n".join(tasks)), encoding="utf-8")
            subprocess.run([jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                            "-cp", tmp, "-d", tmp, test], check=True, timeout=30)
            for case in cases:
                with self.subTest(case=case):
                    result = subprocess.run([jdk / "java", "-ea", "-cp", tmp, "org.telegram.messenger.MessagesController", case],
                                            capture_output=True, text=True, timeout=10)
                    self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    if len(sys.argv) > 1 and Path(sys.argv[1]).is_dir():
        ROOT = Path(sys.argv.pop(1)).resolve()
        if not (ROOT / MC).is_file():
            raise SystemExit("请传入已叠加全部补丁、含所有模块源码的宿主目录")
    unittest.main()
