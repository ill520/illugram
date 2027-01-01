# SPDX-License-Identifier: GPL-2.0-or-later
"""从叠加至机场层之前的固定宿主源码与联编结果，增量验证机场层。"""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(HERE.parent))
from mercury_sources import jdk_bin


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("host-source", "host-classes", "host-classpath", "output"):
        parser.add_argument("--" + key, type=Path, required=True)
    args = parser.parse_args()
    patch = ROOT / "hosts/mercurygram/airport-pool.patch"
    existing = []
    sources = []
    for line in patch.read_text(encoding="utf-8").splitlines():
        if line.startswith(("--- a/", "+++ b/")) and line.endswith(".java"):
            dest = Path(line[6:])
            if not str(dest).startswith("TMessagesProj/src/main/java/") or ".." in dest.parts:
                parser.error("补丁路径超出宿主源码目录")
            (existing if line.startswith("---") else sources).append(dest)
    cp = os.pathsep.join([str(args.host_classes.resolve()), args.host_classpath.read_text(encoding="utf-8").strip()])
    args.output.mkdir(parents=True, exist_ok=False)
    (args.output / "cp").write_text(cp, encoding="utf-8")
    out = args.output / "classes"
    out.mkdir()
    with tempfile.TemporaryDirectory(dir=args.output) as tmp:
        host = Path(tmp).resolve()
        for path in existing:
            (host / path).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(args.host_source / path, host / path)
        subprocess.run(["git", "apply", "--no-index", "--whitespace=error-all", str(patch)], cwd=host, check=True)
        files = [host / item for item in sources] + sorted((ROOT / "core/src/org/fluxgram/core").glob("Airport*.java"))
        print("联编文件数", len(files), flush=True)
        return subprocess.run([jdk_bin() / "javac", "-J-Xmx1750m", "-proc:none", "-implicit:none",
                               "-nowarn", "-encoding", "UTF-8", "-source", "17", "-target", "17",
                               "-cp", cp, "-d", out, *files], timeout=180).returncode


if __name__ == "__main__":
    sys.exit(main())
