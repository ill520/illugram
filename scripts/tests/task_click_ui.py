# SPDX-License-Identifier: GPL-2.0-or-later
"""离线运行待办与提醒界面测试。沿用 tools/test-ui.sh 的环境及参数。

在项目根目录运行 python3 scripts/tests/task_click_ui.py --offline -Pplatform=36。
另可传入构建目录内的 TaskClickUiTest.java 路径，仅生成供独立 JUnit 运行的测试源。
"""
from pathlib import Path
import subprocess
import sys
import tempfile

from mercury_sources import SCRIPTS, patched_sources
from test_task_bridge import PROBE

ROOT = SCRIPTS.parent
HOST = ROOT / "hosts/mercurygram/src/org/telegram/ui"


def section(source, start, end):
    offset = source.index(start)
    return source[offset:source.index(end, offset)]


def generate(path):
    launch, = patched_sources("TMessagesProj/src/main/java/org/telegram/ui/LaunchActivity.java")
    tasks, receiver, today = ((HOST / (name + ".java")).read_text(encoding="utf-8")
                              for name in ("IllgramTasks", "IllgramTaskReceiver", "IllgramToday"))
    # 仅将两个宿主类嵌入测试类以共用合成账号、原消息和页面边界，保留完整实现与后台队列。
    imports = sorted({line for src in (tasks, receiver) for line in src.splitlines()
                      if line.startswith("import ") and not line.startswith("import org.telegram.")})
    code = Path(__file__).with_name("TaskClickUiTest.java.txt").read_text(encoding="utf-8")
    data = section(PROBE, "static class FluxPolicy", "record Item(")
    # 桥接夹具没有偏好，点击测试用沙盒里的真实存储核对每个账号记住的页面。
    owner = "static class MessagesController {"
    if data.count(owner) != 1:
        raise ValueError("桥接夹具缺少唯一的消息控制器")
    data = data.replace(owner, owner + """
    static android.content.SharedPreferences getMainSettings(int slot) {
      return activity.getSharedPreferences("main-" + slot, Context.MODE_PRIVATE);
    }""")
    methods = section(launch, "private int illgramReminderRequest;", "@SuppressLint")
    defer = section(today, "static boolean defer(", "private void start(")
    for key, src in (("IMPORTS", "\n".join(imports)), ("LAUNCH", methods), ("DATA", data),
                     ("DEFER", defer.replace("Context context, Row row,", "Context context, TodayView.Row row,")),
                     ("TASKS", "static " + tasks[tasks.index("public final class IllgramTasks"):]),
                     ("RECEIVER", "static " + receiver[receiver.index("public final class IllgramTaskReceiver"):])):
        marker = "/* " + key + " */"
        if code.count(marker) != 1:
            raise ValueError("测试模板缺少唯一插入点 " + marker)
        code = code.replace(marker, src)
    with path.open("x", encoding="utf-8") as dest:
        dest.write(code)


def main(args):
    build = ROOT / "build"
    build.mkdir(exist_ok=True)
    if len(args) == 1 and args[0].endswith(".java"):
        out = Path(args[0]).resolve()
        if not out.is_relative_to(build.resolve()) or out.name != "TaskClickUiTest.java":
            raise ValueError("请在项目 build 子目录中指定 TaskClickUiTest.java")
        generate(out)
        return
    with tempfile.TemporaryDirectory(dir=build, prefix="task-click-") as folder:
        tmp = Path(folder)
        generate(tmp / "TaskClickUiTest.java")
        init = tmp / "task-click.gradle"
        init.write_text("def src = new File(gradle.startParameter.initScripts.last().parent, '.')\n"
                        "rootProject { afterEvaluate { sourceSets.test.java.srcDir(src) } }\n",
                        encoding="utf-8")
        subprocess.run([ROOT / "tools/test-ui.sh", *args, "--init-script", init, "--tests",
                        "org.telegram.ui.TaskClickUiTest"], cwd=ROOT, check=True)


if __name__ == "__main__":
    main(sys.argv[1:])
