# SPDX-License-Identifier: GPL-2.0-or-later
"""编译并执行叠层宿主的真实连接状态回调，用虚拟时钟隔离 Android 和网络边界。"""
import argparse
import hashlib
from pathlib import Path
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from mercury_sources import jdk_bin


def method(source, signature):
    marker = "\n    " + signature
    if source.count(marker) != 1:
        raise ValueError("无法唯一提取宿主方法 " + signature)
    start = source.index(marker)
    return source[start:source.index("\n    }", start) + 6]


def source(host, ui_host=None):
    tgnet = host / "TMessagesProj/src/main/java/org/telegram/tgnet"
    cm = (tgnet / "ConnectionsManager.java").read_text(encoding="utf-8")
    routes = (tgnet / "AirportRoutes.java").read_text(encoding="utf-8")
    callback = method(cm, "public static void onConnectionStateChanged(")
    status = method(cm, "public int getConnectionState(")
    pause = method(cm, "public long getPauseTime(")
    print("回调摘要", hashlib.sha256(callback.encode()).hexdigest(), flush=True)
    template = (HERE / "LiveRouteClock.java.txt").read_text(encoding="utf-8")
    watch = ""
    if ui_host:
        ui = ui_host / "TMessagesProj/src/main/java/org/telegram/ui"
        proxy = tgnet.parent / "ui/AccountProxyActivity.java"
        if not proxy.is_file():
            proxy = ui / "AccountProxyActivity.java"
        page = proxy.read_text(encoding="utf-8")
        label = method(page, "private static String poolLabel(")
        pool = (ui / "AirportPoolActivity.java").read_text(encoding="utf-8")
        names = method(pool, "static String stateLabel(")
        state = method(routes, "public static String routeState(")
        refresh = ""
        if "private final Runnable refreshPoolRow =" in page:
            refresh = method(page, "private final Runnable refreshPoolRow =") + ";"
        refresh += method(page, "private void poolEntry(")
        refresh += method(page, "@Override public void onPause(")
        refresh += method(page, "public void onFragmentDestroy(")
        refresh += method(page, "public void onResume(")
        print("状态摘要", hashlib.sha256((state + label + names + refresh).encode()).hexdigest(), flush=True)
        template = (HERE / "RouteStatus.java.txt").read_text(encoding="utf-8")
        return (template.replace("@STATE@", state).replace("@LABEL@", label)
                .replace("@NAMES@", names).replace("@STATUS@", status).replace("@REFRESH@", refresh))
    if "AirportRoutes.watchConnection(" in callback:
        start = routes.index("    private static final class ConnectionWatch implements Runnable")
        tail = method(routes, "static void watchConnection(")
        watch = routes[start:routes.index(tail) + len(tail)]
        watch += method(routes, "private static void observeScreen(")
        watch += method(routes, "private static void checkWatched(")
        watch += method(routes, "private static void watchApplied(")
        print("调度摘要", hashlib.sha256(watch.encode()).hexdigest(), flush=True)
    else:
        watch = '    static void watchApplied(int slot, String key, Session s) { throw new AssertionError(); }'
    return (template.replace("@CALLBACK@", callback + status + pause)
            .replace("@WATCH@", watch))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", required=True, type=Path)
    parser.add_argument("--status-ui-host", type=Path, help="以指定宿主的界面源码运行账号行状态回归")
    args = parser.parse_args()
    jdk = jdk_bin()
    with tempfile.TemporaryDirectory(prefix="live-route-") as tmp:
        target = Path(tmp) / "LiveRouteClock.java"
        target.write_text(source(args.host, args.status_ui_host), encoding="utf-8")
        notice = Path(tmp) / "AccountProxyActivity.java"
        notice.write_text("package org.telegram.ui; public class AccountProxyActivity {"
                          "public static void waiting() {} }", encoding="utf-8")
        result = subprocess.run([jdk / "javac", "-J-Xmx256m", "-proc:none", "-encoding", "UTF-8",
                                 "--release", "17", "-d", tmp, target.name, notice.name], cwd=tmp, timeout=30)
        if result.returncode:
            return result.returncode
        return subprocess.run([jdk / "java", "-ea", "-Xmx128m", "-cp", tmp, "LiveRouteClock"],
                              cwd=tmp, timeout=15).returncode


if __name__ == "__main__":
    sys.exit(main())
