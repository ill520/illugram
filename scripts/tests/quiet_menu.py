# SPDX-License-Identifier: GPL-2.0-or-later
"""从宿主抽取聊天菜单和实际发送路径，合成屏幕、账号偏好与网络响应。"""
import argparse
from pathlib import Path
import subprocess
import tempfile

from mercury_sources import jdk_bin
from test_quiet_receipts import block

HERE = Path(__file__).resolve().parent


def once(source, marker, value):
    if source.count(marker) != 1:
        raise ValueError("菜单夹具与宿主入口不匹配，请检查 " + marker)
    return source.replace(marker, value)


def source(host):
    java = host / "TMessagesProj/src/main/java/org/telegram"
    chat = (java / "ui/ChatActivity.java").read_text(encoding="utf-8")
    mc = (java / "messenger/MessagesController.java").read_text(encoding="utf-8")
    quiet = (java / "messenger/QuietRead.java").read_text(encoding="utf-8")
    policy = quiet[quiet.index("public final class QuietRead"):].replace("public final class", "final class", 1)
    # 沿用出口探针里的网络和偏好边界，只抽取手动发送实际经过的控制器方法。
    probe = (HERE / "quiet/ReceiptProbe.java.txt").read_text(encoding="utf-8").split("@METHODS@")[0]
    probe = probe[:probe.index("class WearReplyReceiver")] + probe[probe.index("class ConnectionsManager"):]
    probe = once(probe, "@QUIET@", policy)
    probe = once(probe, "class ApplicationLoader {", "class ApplicationLoader { static boolean mainInterfacePaused;")
    probe = once(probe, "class ChatObject {", """class ChatObject {
        static boolean isMonoForum(Object chat) { return false; }
        static boolean isChannelAndNotMegaGroup(Object chat) { return chat != null; }
    """)
    probe = once(probe, "class MessageObject {", """class MessageObject {
        boolean mgDeletedGhost;
        int topic, top, reply;
        long getTopicId() { return topic; }
        int getReplyTopMsgId() { return top; }
        int getReplyMsgId() { return reply; }
    """)
    methods = ["private static class ReadTask", "public long readGeneration(", "public void sendReadNow(",
               "private void finishReadTask(", "private void completeReadTask(", "private ReadTask takeReadTask("]
    probe += "\n".join(block(mc, key) for key in methods) + "\n}\n"
    menu = (HERE / "quiet/MenuProbe.java.txt").read_text(encoding="utf-8")
    fields = chat[chat.index("private static final int ILLGRAM_SEND_READ"):chat.index("private boolean illgramReadAllowed(")]
    methods = ["private boolean illgramReadAllowed(", "private int illgramVisibleReadId(",
               "private void illgramPrepareReadMenu(", "private void illgramAddReadItem(",
               "private boolean illgramActivePage(", "private boolean illgramCurrentPage(", "public boolean isThreadChat("]
    click = chat[chat.index("public void onItemClick(final int id)"):]
    parts = {
        "METHODS": fields + "\n".join(block(chat, key) for key in methods),
        "CLICK": block(click, "if (id == ILLGRAM_SEND_READ)", " " * 16),
        "THREAD": block(chat, "if (chatMode == MODE_DEFAULT && isThreadChat() && !isTopic && !isReport())", " " * 8),
    }
    for key, prefix in [("INIT", "illgramReadOwner = getUserConfig().getClientUserId()"),
                        ("ADD", "illgramAddReadItem(headerItem)"), ("OPEN", "illgramPrepareReadMenu(headerItem)")]:
        if chat.count(prefix + ";") != 1:
            raise ValueError("聊天菜单注册入口有变化，请核对 " + key)
        parts[key] = prefix + ";"
    for key, value in parts.items():
        menu = once(menu, "@" + key + "@", value)
    return probe + menu.replace("org.fluxgram.ui.UiText.", "UiText.").replace(
        "it.belloworld.mercurygram.vault.MgVault.", "MgVault.").replace(
        "it.belloworld.mercurygram.HiddenAccountHelper.", "HiddenAccountHelper.")


def main(host):
    code = source(host)
    jdk = jdk_bin()
    with tempfile.TemporaryDirectory(prefix="quiet-menu-") as tmp:
        file = Path(tmp) / "MenuProbe.java"
        file.write_text(code, encoding="utf-8")
        subprocess.run([jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", tmp, "-d", tmp, file], cwd=tmp, check=True, timeout=30)
        subprocess.run([jdk / "java", "-ea", "-cp", tmp, "org.telegram.messenger.MenuProbe"],
                       cwd=tmp, check=True, timeout=15)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host", type=Path, help="已套完补丁的完整宿主目录")
    try:
        main(parser.parse_args().host)
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        parser.exit(1, "菜单验证未完成，请检查宿主源码和首条失败信息。" + type(error).__name__ + "\n")
