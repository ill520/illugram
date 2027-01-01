# SPDX-License-Identifier: GPL-2.0-or-later
"""在合成后的宿主源码上核对受限内容四项的接入点，并确认没有放宽别的保护。

存取、解密、清理和判断的实际行为由 modules_host/KeepPhotosHostTest 运行。
"""
import re
import unittest

from mercury_sources import LAYERS, patched_sources

J = "TMessagesProj/src/main/java/org/telegram/"
NAMES = ("messenger/MessagesStorage", "messenger/MessageObject", "messenger/UserConfig", "messenger/SharedConfig",
         "ui/ChatActivity", "ui/PhotoViewer", "ui/SecretMediaViewer")
GATE = 'IllgramFeatures.on("screenshots")'


def block(source, head):
    """取出从方法头到配对大括号的正文。"""
    start = source.index(head)
    depth, i = 0, source.index("{", start)
    for k in range(i, len(source)):
        depth += {"{": 1, "}": -1}.get(source[k], 0)
        if depth == 0:
            return source[start:k + 1]
    raise AssertionError(head)


class KeepPhotosTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        texts = patched_sources(*[J + name + ".java" for name in NAMES])
        cls.src = dict(zip((name.rsplit("/", 1)[1] for name in NAMES), texts))
        # 本层新建的文件在固定宿主里不存在，直接取补丁里的新增行。
        cls.patch = (LAYERS["LAYERS"] / "b8-keepphotos.patch").read_text(encoding="utf-8")
        part = cls.patch.split("+++ b/" + J + "ui/IllgramPhotoSave.java\n", 1)[1].split("\ndiff --git ", 1)[0]
        cls.src["IllgramPhotoSave"] = "\n".join(line[1:] for line in part.splitlines() if line.startswith("+"))

    def test_capture_precedes_erasing(self):
        body = block(self.src["MessagesStorage"], "public void emptyMessagesMedia(")
        keep = body.index("IllgramKept.capture(")
        self.assertLess(keep, body.index("addFilesToDelete("), "必须先留存再收集待删文件")
        self.assertIn("new TLRPC.TL_photoEmpty()", body, "数据库仍按原流程清空")
        self.assertLess(body.index("state.step()"), body.index("IllgramKept.restore("), "写库后才换回图片")

    def test_kept_photos_follow_deletion(self):
        store = self.src["MessagesStorage"]
        single = block(store, "private ArrayList<Long> markMessagesAsDeletedInternal(long dialogId, ArrayList<Integer>")
        self.assertLess(single.index("DELETE FROM messages_v2 WHERE mid IN"), single.index("IllgramKept.remove(currentAccount, did, messages)"))
        whole = block(store, "public void deleteDialog(long did, int messagesOnly)")
        # 异步空会话清理会在这里反悔，留存的图片必须等真正删除之后才清。
        self.assertLess(whole.index("if (lastMid != 0)"), whole.index("IllgramKept.remove"))
        self.assertLess(whole.index('"DELETE FROM messages_v2 WHERE uid = " + did)'), whole.index("IllgramKept.remove(currentAccount, did, null)"))
        self.assertLess(whole.index('" AND mid != " + last_mid)'), whole.index("IllgramKept.removeExcept("))
        clear = block(self.src["UserConfig"], "public void clearConfig()")
        self.assertLess(clear.index("keptOwner = getClientUserId()"), clear.index("currentUser = null"))
        self.assertLess(clear.index("currentUser = null"), clear.index("IllgramKept.logout(keptOwner)"), "编号清空后再清理，迟到的留存才会被拒绝")

    def test_read_notice_and_timer_stay(self):
        chat = self.src["ChatActivity"]
        for head in ("private Runnable sendSecretMessageRead(", "private Runnable sendSecretMediaDelete("):
            self.assertNotIn("Illgram", block(chat, head), "已打开通知和计时不得改动")

    def test_own_secrets_still_block_screenshots(self):
        touched = re.findall(r"^diff --git a/\S+/(\w+)\.java", self.patch, re.M)
        for name in ("PaymentFormActivity", "LoginActivity", "LaunchActivity", "AirportPoolActivity", "MgQrLogin",
                     "PasscodeViewDialog", "BubbleActivity", "ExternalActionActivity", "FlagSecureReason"):
            self.assertNotIn(name, touched, name + " 保护的是用户自己的内容")
        self.assertIn("public static final boolean disableSecureFlags = false;", self.src["SharedConfig"])
        for name in ("ChatActivity", "PhotoViewer", "SecretMediaViewer"):
            self.assertIn(GATE, self.src[name])

    def test_resend_never_clears_drafts_or_changes_time(self):
        patch = (LAYERS["LAYERS"] / "b8-keepphotos.patch").read_text(encoding="utf-8")
        part = patch.split("+++ b/TMessagesProj/src/main/java/org/telegram/ui/IllgramResend.java", 1)[1].split("\ndiff --git", 1)[0]
        source = "\n".join(line[1:] for line in part.splitlines() if line.startswith("+"))
        allowed = source.split("private static boolean permitted(", 1)[1].split("\n    }", 1)[0]
        for term in ("media.getDraft(dialog, 0) != null", "media.getDraftMessage(dialog, 0) != null",
                     "command(dialog, parts, comment)", "ChatObject.isForum(chat)", "getSendPaidMessagesStars(dialog) > 0"):
            self.assertIn(term, allowed)
        # 选聊天时和真正发出前各查一次，两次都要早于附言和正文。
        self.assertEqual(2, source.count("permitted(account, owner, ") )
        send = source.split("private static void send(", 1)[1]
        self.assertLess(send.index("!permitted("), send.index("helper.sendMessage(note)"))
        self.assertLess(send.index("!permitted("), send.index("deliver(helper, part"))
        self.assertLess(source.index("date != 0 || repeat != 0"), source.index("send(account, owner, parts, targets"))

    def test_native_forward_and_share_rules_stay(self):
        photo = self.src["PhotoViewer"]
        helper = block(photo, "private void illgramShowPhotoSave(")
        for word in ("allowShare", "noforwards", "sendButton", "shareButton"):
            self.assertNotIn(word, helper, "看图页只放回保存项")
        native = block(self.src["MessageObject"], "public boolean canForwardMessage()")
        self.assertIn("!messageOwner.noforwards", native)
        self.assertIn("IllgramKept.kept(messageOwner)", native)

    def test_menu_adds_only_saving_for_restricted_photos(self):
        chat = self.src["ChatActivity"]
        gates = [m.start() for m in re.finditer(r"IllgramPhotoSave\.restricted\(selectedObject\)\) \{", chat)]
        self.assertEqual(3, len(gates))
        for start in gates:
            body = block(chat[start:], "{")
            self.assertEqual(["OPTION_SAVE_TO_GALLERY"], re.findall(r"options\.add\((\w+)\)", body))

    def test_decrypt_requires_existing_key(self):
        load = block(self.src["IllgramPhotoSave"], "static byte[] load(")
        self.assertLess(load.index("key.length() < 48"), load.index("decryptBytesWithKeyFile"), "密钥缺失时不得触发宿主新建密钥")


if __name__ == "__main__":
    unittest.main()
