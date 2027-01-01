# SPDX-License-Identifier: GPL-2.0-or-later
"""在固定宿主运行机场页面和路由。隔离原生、网络、订阅、密钥库边界。"""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from mercury_sources import jdk_bin
from qa_screens import runtime


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("review-root", "android-jar", "host-classes", "host-classpath"):
        parser.add_argument("--" + key, required=True, type=Path)
    parser.add_argument("--baseline", action="store_true", help="在没有机场层的旧宿主验证失败")
    args = parser.parse_args()
    sdks, cp = runtime(args.review_root.resolve(), args.android_jar.resolve())
    jdk = jdk_bin()
    with tempfile.TemporaryDirectory(prefix="airport-host-") as tmp:
        work = Path(tmp).resolve()
        files = [HERE.parent / "CaseAudit.java.txt", HERE.parent / "modules_host/ModulesHostTest.java.txt",
                 HERE / "AirportHostTest.java.txt"]
        if not args.baseline:
            files.extend(sorted((HERE / "offline").glob("*.java.txt")))
        sources = []
        for f in files:
            dest = work / f.stem
            dest.write_bytes(f.read_bytes())
            sources.append(dest)
        path = os.pathsep.join([str(work), str(args.host_classes.resolve()),
                               args.host_classpath.read_text(encoding="utf-8").strip(), cp])
        subprocess.run([jdk / "javac", "-J-Xmx768m", "-proc:none", "-implicit:none", "-nowarn", "-encoding",
                        "UTF-8", "-cp", path, "-d", work, *sources], check=True, timeout=90)
        return subprocess.run([jdk / "java", "-ea", "-Xmx1100m", "-Djava.awt.headless=true",
                               f"-Djava.io.tmpdir={work}", "-Drobolectric.offline=true",
                               f"-Drobolectric.dependency.dir={sdks}", "-cp", path,
                               "CaseAudit", "org.telegram.ui.AirportHostTest"], timeout=115).returncode


if __name__ == "__main__":
    sys.exit(main())
