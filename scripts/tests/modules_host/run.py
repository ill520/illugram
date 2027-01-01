# SPDX-License-Identifier: GPL-2.0-or-later
"""用联编宿主验证登录、扫码、账号及各模块，默认还核对账号启动、通知、登录恢复和设置登记。"""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from mercury_sources import jdk_bin
from qa_screens import runtime


# 登录组同时覆盖真实宿主控件和离线合成回包。默认运行和 --login 共用同一份清单。
LOGIN_HOST_TESTS = (
    "org.telegram.ui.LoginFirstTest",
    "org.telegram.ui.LoginFirstEnvironmentTest",
    "org.telegram.ui.LoginQrTest",
    "org.telegram.ui.LoginRecoveryTest",
)
LOGIN_PROBE_TESTS = (
    "test_login_first",
    "test_login_first_steps",
    "test_login_first_qr",
    "test_login_switch",
    "test_login_state_privacy",
    "test_login_environment",
    "test_login_restore_route",
    "test_android_review_login",
)


def run_step(label, command, **options):
    """保留实际失败状态，不在异常里打印完整命令和本机类路径。"""
    try:
        subprocess.run(command, check=True, **options)
    except subprocess.CalledProcessError as error:
        code = error.returncode if error.returncode > 0 else 128 - error.returncode
        print(f"{label}失败，退出码 {code}，请查看上方测试输出。", file=sys.stderr)
        raise SystemExit(code) from None
    except subprocess.TimeoutExpired as error:
        print(f"{label}超时，已等待 {error.timeout} 秒。请单独复测此组。", file=sys.stderr)
        raise SystemExit(124) from None
    except OSError as error:
        print(f"{label}无法启动，请检查工具路径和执行权限。", file=sys.stderr)
        raise SystemExit(127 if isinstance(error, FileNotFoundError) else 126) from None


def login_view_resources(host, out):
    # 离线联编同时收录不同版本的 AndroidX，欢迎页的 ViewPager 需要与 ViewCompat 同版的资源编号。
    jars = [Path(p) for p in host.split(os.pathsep)]
    core = next((p.parent.parent.name for p in jars if p.name == "classes.jar"
                 and p.parent.parent.name.startswith("core-1.")), None)
    if core is None:
        return
    api = [jar for jar in jars if jar.match("core-1.*-api.jar")]
    if not api or api[0].name == core + "-api.jar":
        return
    for jar in api:
        if jar.name == core + "-api.jar":
            with ZipFile(jar) as archive:
                archive.extract("androidx/core/R$id.class", out)
            return


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--review-root", required=True, type=Path)
    parser.add_argument("--android-jar", required=True, type=Path)
    parser.add_argument("--host-classes", required=True, type=Path, help="整体编译保留的 classes 目录")
    parser.add_argument("--host-classpath", required=True, type=Path, help="整体编译使用的类路径清单")
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--accounts", action="store_true", help="只运行账号路由和登录恢复的离线宿主测试")
    group.add_argument("--login", action="store_true", help="只运行登录验证的离线宿主测试")
    group.add_argument("--chat", action="store_true", help="只运行聊天、定位与保存的离线宿主测试")
    group.add_argument("--media", action="store_true", help="只运行下载、媒体与外观的离线宿主测试")
    group.add_argument("--web-route", action="store_true", help="只运行账号切线与外站下载的离线宿主测试")
    args = parser.parse_args()
    full = not (args.accounts or args.login or args.chat or args.media or args.web_route)
    sdks, cp = runtime(args.review_root.resolve(), args.android_jar.resolve())
    host = args.host_classpath.read_text(encoding="utf-8").strip()
    jdk = jdk_bin()
    with tempfile.TemporaryDirectory(prefix="modules-host-") as tmp:
        work = Path(tmp).resolve()
        common = "it.belloworld.mercurygram.ModulesHostTest"
        accounts = ["org.telegram.ui.AccountRouteTest", "org.telegram.tgnet.LoginResumeTest"]
        slots = "org.telegram.tgnet.SlotTest"
        chat = ["org.telegram.ui.ChatModulesHostTest", "org.telegram.messenger.SaveBatchHostTest"]
        media = ["org.telegram.ui.MediaModulesTest", "org.telegram.ui.KeepPhotosHostTest"]
        web = "org.telegram.tgnet.WebRouteHostTest"
        tests = [*accounts, common, "org.telegram.ui.Cells.RecallRedTest",
                 "org.telegram.ui.Cells.EditedRedTest",
                 "org.telegram.ui.QrShare.QrShareStatusTest",
                 slots, *LOGIN_HOST_TESTS, *chat, *media, web]
        if args.accounts:
            tests = accounts
        elif args.login:
            tests = list(LOGIN_HOST_TESTS)
        elif args.chat:
            tests = chat
        elif args.media:
            tests = media
        elif args.web_route:
            tests = [web]
        if full or args.login:
            run_step("登录检查", [sys.executable, "-B", "-m", "unittest", "-v", *LOGIN_PROBE_TESTS],
                           cwd=HERE.parent, timeout=220)
        sources = []
        # 各组都用同一套宿主资源上下文，单独运行时只编译必要的测试类。
        # 媒体目录断言共用保存测试的离线 readlink 替身。
        support = ["org.telegram.messenger.SaveBatchHostTest"] if args.media else []
        for test in dict.fromkeys([common, *support, *tests]):
            source = work / (test.rsplit(".", 1)[1] + ".java")
            folder = HERE.parent / "privacy_host" if test == slots else HERE
            source.write_bytes((folder / (source.name + ".txt")).read_bytes())
            sources.append(source)
        out = work / "classes"
        out.mkdir()
        if full or args.login:
            login_view_resources(host, out)
        path = os.pathsep.join([str(out), str(args.host_classes.resolve()), host, cp])
        run_step("宿主编译", [jdk / "javac", "-proc:none", "-implicit:none", "-nowarn", "-encoding", "UTF-8", "-cp", path, "-d", out, *sources],
                       timeout=90)
        # Robolectric 在保存测试中读取文件描述符，仅向测试进程开放。
        access = ["--add-opens=java.base/java.io=ALL-UNNAMED"] if full or args.chat else []
        run_step("宿主用例", [jdk / "java", *access, "-ea", "-Xmx1200m", "-Djava.awt.headless=true", f"-Djava.io.tmpdir={work}",
                        "-Drobolectric.offline=true", f"-Drobolectric.dependency.dir={sdks}", "-cp", path,
                        "org.junit.runner.JUnitCore", *tests], timeout=110)

    host_args = ["--review-root", args.review_root, "--android-jar", args.android_jar,
                 "--host-classes", args.host_classes, "--host-classpath", args.host_classpath]
    if full:
        run_step("账号检查", [sys.executable, "-B", "-m", "unittest", "-v",
                        "test_account_routes", "test_account_startup", "test_account_notifications",
                        "test_b8_account_restore", "test_b8_login_lifecycle", "test_b9_registry",
                        "test_scale_startup", "test_scale_native", "test_scale_events"],
                       cwd=HERE.parent, stderr=subprocess.STDOUT, timeout=180)
        # 机场层的引擎、订阅和密钥库替身仅在单独的测试进程中生效。
        run_step("机场检查", [sys.executable, "-B", HERE.parent / "airport_host/run.py", *host_args],
                 timeout=225)
    if full or args.chat:
        run_step("聊天选项", [sys.executable, "-B", HERE.parent / "opt_chat/run.py", *host_args],
                 timeout=680)
    if full or args.media:
        run_step("媒体选项", [sys.executable, "-B", HERE.parent / "opt_media/run.py", *host_args],
                 timeout=225)


if __name__ == "__main__":
    main()
