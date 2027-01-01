#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Ship complete readable upstream source tarballs. Restore pinned Git IDs without a network."""
import argparse
from hashlib import sha256
import os
from pathlib import Path, PurePosixPath
import subprocess
import tarfile
import tempfile

PINS = {
    "tdlib": ("src", "022d60202e446ad1287b9fb68e687c8a0760788b"),
    "boringssl": ("boringssl", "3dc4b63808921e914a3fb1fa61869abc3938781b"),
}


def git(path, *args, stdin=None):
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
    env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull,
               GIT_ATTR_NOSYSTEM="1", LC_ALL="C")
    return subprocess.check_output(
        ["git", "-C", str(path), "-c", "core.hooksPath=/dev/null",
         "-c", "core.autocrlf=false", *args], input=stdin, env=env)


def validate(path, revision):
    if (not (path / ".git").exists()
            or git(path, "rev-parse", "HEAD").decode().strip() != revision):
        raise SystemExit("Unexpected source revision at " + str(path))
    git(path, "diff", "--no-ext-diff", "--quiet", "--exit-code", "HEAD", "--")
    files = git(path, "ls-tree", "-rz", "--name-only", "HEAD").count(b"\0")
    print("PASS", path.name, revision, files, "tracked files")


def digest(file):
    with file.open("rb") as stream:
        result = sha256()
        for block in iter(lambda: stream.read(1 << 20), b""):
            result.update(block)
    return result.hexdigest()


def export(directory, repos):
    directory.mkdir(parents=True, exist_ok=True)
    sums = []
    for name, (_, revision) in PINS.items():
        src = repos[name].resolve()
        validate(src, revision)
        prefix = name + "-" + revision
        archive = directory / (prefix + ".tar.gz")
        commit = directory / (prefix + ".commit")
        commit.write_bytes(git(src, "cat-file", "commit", revision))
        # Using the exact commit omits all generated files, hooks, and local settings.
        git(src, "archive", "--format=tar.gz", "-3", "--prefix=" + prefix + "/",
            "--output=" + str(archive.absolute()), revision)
        for file in [archive, commit]:
            sums.append(digest(file) + "  " + file.name)
    (directory / "SHA256SUMS").write_text("\n".join(sums) + "\n", encoding="ascii")


def extract(archive, directory, prefix):
    used = set()
    size = 0
    with tarfile.open(archive, "r|gz") as files:
        for member in files:
            parts = PurePosixPath(member.name).parts
            size += member.size
            if (not parts or parts[0] != prefix or not (member.isfile() or member.isdir())
                    or any(s in ("..", ".git") or "\\" in s for s in parts)
                    or member.name in used or len(used) >= 50000 or size > 1024**3):
                raise ValueError("Unsupported source archive entry " + member.name)
            used.add(member.name)
            target = directory.joinpath(*parts)
            if member.isdir():
                target.mkdir(parents=True, exist_ok=True)
            else:
                target.parent.mkdir(parents=True, exist_ok=True)
                with files.extractfile(member) as reader, target.open("xb") as writer:
                    for block in iter(lambda: reader.read(1 << 20), b""):
                        writer.write(block)
                target.chmod(0o755 if member.mode & 0o111 else 0o644)


def restore(directory, root):
    root.mkdir(parents=True, exist_ok=True)
    for name, (subdir, revision) in PINS.items():
        prefix = name + "-" + revision
        target = root / subdir
        if target.exists():
            validate(target, revision)
            continue
        with tempfile.TemporaryDirectory(dir=root) as tmp:
            extract(directory / (prefix + ".tar.gz"), Path(tmp), prefix)
            stage = Path(tmp) / prefix
            git(stage, "init", "--quiet", "--template=", "--object-format=sha1")
            raw = (directory / (prefix + ".commit")).read_bytes()
            actual = git(stage, "hash-object", "-t", "commit", "-w", "--stdin", stdin=raw)
            if actual.strip().decode() != revision:
                raise SystemExit("Unexpected commit metadata for " + name)
            git(stage, "add", "-f", "--", ".")
            calculated = git(stage, "write-tree").strip()
            if raw.splitlines()[0] != b"tree " + calculated:
                raise SystemExit("Upstream tree or executable bits differ for " + name)
            (stage / ".git/shallow").write_text(revision + "\n", encoding="ascii")
            git(stage, "update-ref", "--no-deref", "HEAD", revision)
            validate(stage, revision)
            if target.exists():
                raise SystemExit("Build directory changed during extraction")
            stage.rename(target)


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    commands = p.add_subparsers(dest="action", required=True)
    out = commands.add_parser("export")
    out.add_argument("directory", type=Path)
    out.add_argument("tdlib", type=Path)
    out.add_argument("boringssl", type=Path)
    restore_cmd = commands.add_parser("restore")
    restore_cmd.add_argument("directory", type=Path)
    restore_cmd.add_argument("root", type=Path)
    args = p.parse_args()
    if args.action == "export":
        export(args.directory, vars(args))
    else:
        restore(args.directory, args.root)
