# SPDX-License-Identifier: GPL-2.0-or-later
"""用离线联编产物运行隐私用例，参数与 modules_host 相同。"""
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
    for name in ("review-root", "android-jar", "host-classes", "host-classpath"):
        parser.add_argument("--" + name, required=True, type=Path)
    args = parser.parse_args()
    sdks, cp = runtime(args.review_root.resolve(), args.android_jar.resolve())
    jdk = jdk_bin()
    with tempfile.TemporaryDirectory(prefix="privacy-host-") as tmp:
        work = Path(tmp).resolve()
        path = os.pathsep.join([str(work), str(args.host_classes.resolve()), args.host_classpath.read_text(), cp])
        files = []
        for template in sorted(HERE.glob("*Test.java.txt")):
            source = work / template.stem
            source.write_bytes(template.read_bytes())
            files.append(source)
        subprocess.run([jdk / "javac", "-proc:none", "-implicit:none", "-nowarn", "-encoding", "UTF-8",
                        "-cp", path, "-d", work, *files], check=True, timeout=90)
        subprocess.run([jdk / "java", "-ea", "-Xmx1000m", "-Djava.awt.headless=true", f"-Djava.io.tmpdir={work}",
                        "-Drobolectric.offline=true", f"-Drobolectric.dependency.dir={sdks}", "-cp", path,
                        "org.junit.runner.JUnitCore", *("org.telegram.tgnet." + f.stem for f in files)],
                       check=True, timeout=90)


if __name__ == "__main__":
    main()
