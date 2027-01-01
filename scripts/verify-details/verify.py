#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""python3 verify.py <Fluxgram 工程根目录>，需要 JDK 11 或更高版本。"""
import argparse
import os
from pathlib import Path
import re
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent


NAMES = ("refreshSnapshot", "onChanges", "currentAccount", "detailsUser",
         "accessChanged", "accountFilterChanged", "loadDetails",
         "clearDetailsWait", "onDetailsTimeout", "restricted")


def methods(source, names):
    # 只提取类一级的完整方法。固定版本的结束括号按两个空格缩进。
    for name in names:
        matches = re.findall(
            rf"^  (?:(?:public|private|static) )*[\w.]+ {name}\([^)]*\) \{{.*?^  \}}$",
            source, re.MULTILINE | re.DOTALL)
        if len(matches) != 1:
            raise ValueError(f"无法唯一提取方法 {name}")
        yield matches[0]


def run(root):
    source = root / "integration/src/org/telegram/ui/FluxgramActivity.java"
    code = "\n".join(methods(source.read_text(encoding="utf-8"), NAMES))
    policy = root / "integration/src/org/telegram/ui/FluxPolicy.java"
    rules = "\n".join(methods(policy.read_text(encoding="utf-8"), ("restricted",)))
    template = (HERE / "ProfileHost.java.txt").read_text(encoding="utf-8")
    env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "LANG") if k in os.environ}
    with tempfile.TemporaryDirectory(dir=HERE) as tmp:
        harness = Path(tmp) / "ProfileHost.java"
        harness.write_text(template.replace("// ACTIVITY_METHODS", code)
                           .replace("// POLICY_METHODS", rules), encoding="utf-8")
        subprocess.run(["javac", "--release", "11", "-proc:none", "-encoding", "UTF-8",
                        "-sourcepath", root / "core/src", "-classpath", ".", "-d", ".", harness],
                       cwd=tmp, env=env, check=True, timeout=30)
        return subprocess.run(["java", "-cp", ".", "ProfileHost"],
                              cwd=tmp, env=env, timeout=15).returncode


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("project", type=Path)
    raise SystemExit(run(parser.parse_args().project.resolve()))
