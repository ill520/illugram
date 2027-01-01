# SPDX-License-Identifier: GPL-2.0-or-later
"""只读固定提交，在临时目录按正式顺序为指定源文件重放补丁。"""
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import tempfile


SCRIPTS = Path(__file__).resolve().parents[1]
LAYERS = runpy.run_path(str(SCRIPTS / "mg_layers.py"))


def patched_sources(*paths, created=()):
    """按输入顺序返回固定宿主源码，再返回由补丁新建的 created 文件。"""
    created = tuple(created)
    paths = paths + created
    if not paths or any(not p.startswith("TMessagesProj/") or ".." in Path(p).parts
                        or any(c in p for c in "*?[") for p in paths):
        raise ValueError("请传入 TMessagesProj 下具体的源码相对路径")
    host = Path(os.getenv("FLUXGRAM_TEST_HOST") or SCRIPTS.parents[2] / "host").resolve()
    env = dict(os.environ, GIT_ALLOW_PROTOCOL="", GIT_NO_LAZY_FETCH="1", GIT_TERMINAL_PROMPT="0")
    for key in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE"):
        env.pop(key, None)
    # 精简工作区与同级的完整宿主共享对象库。
    objects = host.parent.parent / "host/.git/objects"
    if objects.is_dir():
        env.setdefault("GIT_ALTERNATE_OBJECT_DIRECTORIES", str(objects))
    with tempfile.TemporaryDirectory(prefix="mercury-test-") as tmp:
        root = Path(tmp).resolve()
        env["GIT_CEILING_DIRECTORIES"] = str(root.parent)
        files = [root / p for p in paths]
        if created and subprocess.check_output(
                ["git", "-C", host, "ls-tree", "-r", "--name-only", LAYERS["PIN"], "--", *created],
                env=env):
            raise ValueError("补丁新建文件已存在于固定宿主，请核对来源")
        for path, dest in zip(paths, files):
            if path in created:
                continue
            rev = LAYERS["PIN"] + ":" + path
            blob = subprocess.run(["git", "-C", host, "show", rev], env=env, capture_output=True)
            if blob.returncode:
                raise RuntimeError(f"未找到 {rev}，请设置 FLUXGRAM_TEST_HOST 指向含固定提交的本地宿主，"
                                   "精简检出另需 GIT_ALTERNATE_OBJECT_DIRECTORIES 指向完整对象库")
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(blob.stdout)
        patches = [LAYERS["LAYERS"] / (name + ".patch") for name in LAYERS["BASE"] + LAYERS["CORE"]]
        subprocess.run(["git", "apply", "--whitespace=error-all",
                        *("--include=" + p for p in paths), *patches], cwd=root, env=env, check=True)
        return tuple(f.read_text(encoding="utf-8") for f in files)


def jdk_bin():
    if os.getenv("JAVA_HOME"):
        return Path(os.environ["JAVA_HOME"]) / "bin"
    brew = shutil.which("brew")
    if brew:
        for formula in ("openjdk@17", "openjdk@21", "openjdk"):
            folder = Path(brew).parent.parent / "opt" / formula / "bin"
            if (folder / "javac").is_file():
                return folder
    javac = shutil.which("javac")
    if not javac:
        raise RuntimeError("请将 JAVA_HOME 指向 JDK 17 或更高版本")
    return Path(javac).parent
