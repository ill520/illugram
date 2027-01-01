# SPDX-License-Identifier: GPL-2.0-or-later
"""用联编宿主离线验证相机格、面板重开和保存文件名，逐项核对 JUnit 结果。"""
import argparse
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from mercury_sources import jdk_bin
from qa_screens import runtime


GROUPS = {
    "org.telegram.ui.Components.CameraHost": (
        "hiddenFirstPhotoSelects", "cameraLongPressRemains", "permissionsAreNotCamera"),
    "org.telegram.ui.Components.ReopenHost": (
        "reopenReadsCurrentSwitches", "noCameraCallerStaysOff", "permissionsAndBusyState",
        "visibleSelectionRetainsAdapterAndOrder", "firstPhotoPositionFollowsHiddenTile"),
    "org.telegram.ui.Components.BusyHost": (
        "nonShowingSelectionDefersBeforeBothResets", "pendingShotOrRecordingDefers",
        "dismissedOrUnchangedKeepsNewSessionCleanup", "anotherPanelDoesNotInheritSelection",
        "changingOnlyInAppCameraWhileBusy"),
    "org.telegram.ui.FilenameTest": ("boundaries",),
    "org.telegram.ui.LegacyTest": ("originalNames",),
}
CASES = sorted(f"{cls}.{name}" for cls, methods in GROUPS.items() for name in methods)


def sources():
    if len(CASES) != 15 or len(set(CASES)) != 15:
        raise ValueError("媒体用例清单必须包含 15 个不同的方法")
    files = [HERE.parent / "CaseAudit.java.txt", HERE.parent / "modules_host/ModulesHostTest.java.txt"]
    for cls, methods in GROUPS.items():
        package, name = cls.rsplit(".", 1)
        path = HERE / (name + ".java.txt")
        if path.resolve() != path:
            raise ValueError(f"媒体用例不能使用符号链接，请检查 {path.name}")
        text = path.read_text(encoding="utf-8")
        names = re.findall(r"@Test\s+public void (\w+)\(\)", text)
        if (not text.startswith(f"package {package};") or sorted(names) != sorted(methods)
                or text.count("@Test") != len(methods) or "@Ignore" in text):
            raise ValueError(f"媒体用例声明与清单不符，请检查 {path.name}")
        files.append(path)
    return files


def results(output):
    lines = output.splitlines()
    actual = [line[5:] for line in lines if line.startswith("CASE ")]
    if ([line for line in lines if line.startswith("OK (")] != ["OK (15 tests)"]
            or any(line.startswith(("FAILURES!!!", "Tests run:", "SKIP ", "IGNORED ")) for line in lines)
            or sorted(actual) != CASES):
        raise ValueError("媒体用例未全部通过，请检查是否重复、漏跑、跳过或替换")
    return actual


def run_step(label, command, work):
    try:
        proc = subprocess.run(command, cwd=work, env=dict(os.environ, TMPDIR=str(work)), timeout=105,
                              stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
    except subprocess.TimeoutExpired:
        raise SystemExit(f"{label}超时，请单独复测媒体组") from None
    except OSError:
        raise SystemExit(f"{label}无法启动，请检查 JDK 和执行权限") from None
    if proc.returncode:
        for method, cls in re.findall(r"(?m)^\d+\) (\w+)\(([\w.]+)\)", proc.stdout):
            if f"{cls}.{method}" in CASES:
                print("失败用例", f"{cls}.{method}", file=sys.stderr)
        print(f"{label}失败，退出码 {proc.returncode}", file=sys.stderr)
        raise SystemExit(proc.returncode if proc.returncode > 0 else 128 - proc.returncode)
    return proc.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("review-root", "android-jar", "host-classes", "host-classpath"):
        parser.add_argument("--" + key, required=True, type=Path)
    args = parser.parse_args()
    sdks, cp = runtime(args.review_root.resolve(), args.android_jar.resolve())
    jdk = jdk_bin().resolve()
    with tempfile.TemporaryDirectory(prefix="opt-media-") as tmp:
        work = Path(tmp).resolve()
        files = []
        for source in sources():
            dest = work / source.stem
            dest.write_bytes(source.read_bytes())
            files.append(dest)
        out = work / "classes"
        out.mkdir()
        path = os.pathsep.join([str(out), str(args.host_classes.resolve()),
                               args.host_classpath.read_text(encoding="utf-8").strip(), cp])
        run_step("媒体组编译", [jdk / "javac", "-J-Xmx768m", "-proc:none", "-implicit:none", "-nowarn",
                              "-encoding", "UTF-8", "-cp", path, "-d", out, *files], work)
        log = run_step("媒体组测试", [jdk / "java", "-ea", "-Xmx1200m", "-XX:-UsePerfData",
                                   "-Djava.awt.headless=true", f"-Djava.io.tmpdir={work}",
                                   "-Drobolectric.offline=true", f"-Drobolectric.dependency.dir={sdks}",
                                   "-cp", path, "CaseAudit", *GROUPS], work)
        for case in results(log):
            print("CASE", case)
        print("OK (15 tests)")


if __name__ == "__main__":
    try:
        main()
    except ValueError as error:
        raise SystemExit(str(error)) from None
    except OSError:
        raise SystemExit("媒体测试读写失败，请检查宿主类路径清单、测试文件和临时目录权限") from None
