# SPDX-License-Identifier: GPL-2.0-or-later
"""从已套层的宿主运行输入状态与重启检查。只用临时文件和记录请求的替身。"""
from pathlib import Path
import subprocess
import sys
import tempfile
from mercury_sources import jdk_bin


def main(host):
    root = host / "TMessagesProj/src/main/java/org/telegram/messenger"
    controller = (root / "MessagesController.java").read_text()
    first = controller.index("    public void cancelTyping(int action,")
    end = controller.index("    protected void removeDeletedMessagesFromArray(", first)
    methods = controller[first:end]
    policy = root / "QuietRead.java"
    body = policy.read_text() if policy.is_file() else ""
    # 直接编译生产方法。替身只替换 Android、偏好读写和网络边界。
    code = Path(__file__).with_name("quiet").joinpath("StateProbe.java.txt").read_text()
    code = code.replace("@METHODS@", methods)
    if body:
        body = body[body.index("public final class QuietRead"):].replace(
            "public final class QuietRead", "final class QuietRead", 1)
    else:
        body = ("class QuietRead { static void setEnabled(int slot, boolean on, "
                "Utilities.Callback<Boolean> done) { done.run(true); } }")
        code = code[:code.index("            assert a.net.sent.size() == 2;")] + code[code.index("            for (int action"):]
        code = code[:code.index("        // 水位")] + "\n    }\n}"
    with tempfile.TemporaryDirectory() as temp:
        source = Path(temp) / "StateProbe.java"
        source.write_text(code + "\n" + body, encoding="utf-8")
        jdk = jdk_bin()
        subprocess.run([jdk / "javac", "--release", "17", "-proc:none", "-encoding", "UTF-8",
                        "-cp", temp, "-d", temp, source], check=True, timeout=30)
        for step in ("write", "restart"):
            subprocess.run([jdk / "java", "-ea", "-cp", temp, "StateProbe", step],
                           cwd=temp, check=True, timeout=15)
    if not body or "QuietRead" not in methods:
        raise AssertionError("宿主缺输入状态控制")


if __name__ == "__main__":
    main(Path(sys.argv[1]).resolve())
