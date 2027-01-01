#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Verify a reduced Mercurygram build across source, Ninja, static, ELF and APK boundaries."""
import argparse
from contextlib import contextmanager
import errno
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shlex
import stat
import struct
import subprocess
import tomllib
import zipfile

PIN = "de8f1c5249ce884b834ccd611c411c0e8afc3dbf"
LID = "64739ceb84a49d2b57bf2b017ac5a70cb6659a4f"
ABI = "arm64-v8a"
MAIN = "libtmessages.49.so"
RUST = "libtgrust_core.a"
EXCLUDED = re.compile(r"twidget|widget[-_]sandbox|nova[-_]safe|(?:^|\W)twc_|"
                      r"Java_org_telegram_utils_twidget|libtgrust\.a\b", re.I)


def require(condition, message):
    if not condition:
        raise SystemExit("FAIL " + message)


@contextmanager
def input_errors(label, hint):
    # Use fixed labels only. Paths, decoder details and OS errors may contain private input.
    try:
        yield
    except FileNotFoundError:
        reason = "missing file"
    except UnicodeDecodeError:
        reason = "invalid UTF-8 encoding"
    except OSError:
        reason = "cannot read file, check permissions and file type"
    else:
        return
    raise SystemExit(f"FAIL {label}: {reason}, {hint}") from None


def utf8_input(path, label, hint):
    # Keep the original bytes for hashes and exact comparisons, including CRLF.
    with input_errors(label, hint):
        data = path.read_bytes()
        return data, data.decode("utf-8")


def sdk_tool(relative):
    home = os.getenv("ANDROID_HOME")
    require(home and home.strip(), "set ANDROID_HOME to the Android SDK directory")
    tool = Path(home) / relative
    try:
        require(tool.is_file(), "missing SDK tool, check ANDROID_HOME/" + relative)
        require(os.access(tool, os.X_OK), "non-executable SDK tool, check permissions on ANDROID_HOME/" + relative)
    except OSError:
        raise SystemExit("FAIL cannot inspect SDK tool, check access to ANDROID_HOME/" + relative) from None
    return tool


@contextmanager
def tool_output(name, command, hint):
    # Keep large symbol tables streaming. Tool stderr and exception text can contain local paths.
    try:
        with subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                              text=True) as tool:
            yield tool.stdout
            status = tool.wait()
            require(status == 0, f"{name} exited with status {status}, {hint}")
    except OSError as error:
        if error.errno == errno.ENOENT:
            reason = "missing tool or interpreter"
        elif error.errno in (errno.EACCES, errno.EPERM):
            reason = "not executable, check permissions"
        elif error.errno == errno.ENOEXEC or (platform.system() == "Darwin" and error.errno == 86):
            # macOS EBADARCH (86) is not exposed by all Python versions.
            reason = "incompatible executable, check host architecture"
        else:
            reason = "cannot run tool or read output"
        raise SystemExit(f"FAIL {name}: {reason}, {hint}") from None
    except UnicodeDecodeError:
        raise SystemExit(f"FAIL {name}: unreadable output, {hint}") from None


def ndk_nm():
    system = platform.system()
    # NDK r27 uses the same Darwin directory for Apple Silicon and Intel.
    tag = {"Linux": "linux-x86_64", "Darwin": "darwin-x86_64"}.get(system)
    require(tag, f"unsupported NDK host {system!r}, use Linux or macOS")
    return sdk_tool(f"ndk/27.2.12479018/toolchains/llvm/prebuilt/{tag}/bin/llvm-nm")


def digest(data):
    return hashlib.sha256(data).hexdigest()


def section_hashes(data):
    """Compare actual contents across AGP's symbol strip, ignoring file offsets."""
    require(data[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<H", data, 18)[0] == 183,
            "expected an AArch64 ELF")
    table, = struct.unpack_from("<Q", data, 40)
    stride, count, strings = struct.unpack_from("<HHH", data, 58)
    require(stride >= 64 and table + count * stride <= len(data) and strings < count,
            "bad section table")
    offset, length = struct.unpack_from("<QQ", data, table + stride * strings + 24)
    names = data[offset:offset + length]
    sections = {}
    for i in range(count):
        header = table + i * stride
        namepos, = struct.unpack_from("<I", data, header)
        title = names[namepos:names.index(0, namepos)].decode()
        kind, flags, addr, offset, length = struct.unpack_from("<IQQQQ", data, header + 4)
        if not flags & 2 or kind == 8 or not length:  # SHF_ALLOC, excluding SHT_NOBITS
            continue
        require(offset + length <= len(data) and title not in sections,
                "bad allocated section " + title)
        sections[title] = dict(size=length, address=addr,
                               sha256=digest(memoryview(data)[offset:offset + length]))
    require({".text", ".rodata", ".dynsym"} <= sections.keys(), "missing ELF sections")
    return sections


def symbols(nm, path, expected):
    # No --dynamic or --extern-only. Check hidden and local names as well as public ones.
    counts = {prefix: 0 for prefix in expected}
    excluded = False
    count = 0
    with tool_output("llvm-nm", [nm, "--no-sort", "--format=just-symbols", path],
                     "check NDK 27.2.12479018 and the input archive or ELF") as output:
        for line in output:
            sym = line.strip()
            if not sym or sym.endswith(":"):
                continue
            count += 1
            if EXCLUDED.search(sym):
                excluded = True
            for prefix in expected:
                if sym.startswith(prefix):
                    counts[prefix] += 1
        # Report missing input before a secondary llvm-nm exit error hides its cause.
        if path.name == RUST:
            label, hint = RUST + " (Rust archive)", "rebuild the arm64-v8a Rust bundle"
        else:
            label, hint = MAIN + " (unstripped ELF)", "rebuild Debug or check --unstripped"
        with input_errors(label, hint):
            sha256 = digest(path.read_bytes())
    require(not excluded, "excluded symbols in native input")
    require(min(counts.values()) > 0 and count > 1000, "missing positive controls " + str(counts))
    return dict(file=path.name, sha256=sha256, symbols=count, controls=counts, excluded=[])


def preflight(repo):
    def git(path):
        with tool_output("git", ["git", "-C", path, "rev-parse", "HEAD"],
                         "check Git on PATH and the repository or tinylid checkout") as output:
            return output.read().strip()

    jni = repo / "TMessagesProj/jni"
    require(git(repo) == PIN, "wrong pinned Mercurygram commit")
    for name in ("twidget", "widget-sandbox", "nova-safe"):
        directory = jni / "twidget" / name
        with input_errors(name + " (excluded checkout)", "check the reduced JNI checkout"):
            require(not directory.is_symlink() and (not directory.exists() or not any(directory.iterdir())),
                    "excluded checkout found " + name)
    require(git(jni / "tinylid") == LID, "wrong tinylid pin")
    lock, manifest = utf8_input(jni / "rust-bundle/Cargo.lock", "Cargo.lock (Rust dependency pins)",
                                "restore the reduced rust-bundle/Cargo.lock")
    require(digest(lock) == "89b6e1ba35ba78df3e574265318844061bc8c412fb45b1a58fbfdb917e810582",
            "wrong reduced Cargo.lock")
    packages = tomllib.loads(manifest)["package"]
    require(len(packages) == 237 and not EXCLUDED.search(manifest), "unexpected Cargo packages")
    _, cmake = utf8_input(jni / "CMakeLists.txt", "CMakeLists.txt (native build inputs)",
                          "restore the reduced JNI CMakeLists.txt")
    require(not EXCLUDED.search(cmake), "forbidden CMake inputs")
    stage = jni / "prebuild/build/rust-bundle-src"
    hint = "regenerate the reduced rust-bundle-src staging directory"
    # Path.exists() may turn an inaccessible path into a negative result.
    with input_errors("staged directory (Rust build inputs)", hint):
        try:
            mode = stage.stat(follow_symlinks=False).st_mode
        except FileNotFoundError:
            staged_present = False
        else:
            require(stat.S_ISDIR(mode), "staged directory must be a real directory, " + hint)
            staged_present = True
    if staged_present:
        staged, _ = utf8_input(stage / "Cargo.lock", "staged Cargo.lock (Rust dependency pins)", hint)
        require(staged == lock, "staged lockfile mismatch")
        for filename in ["Cargo.toml", "rust-bundle/Cargo.toml"]:
            _, text = utf8_input(stage / filename, "staged " + filename + " (Rust build inputs)", hint)
            require(not EXCLUDED.search(text), "bad staged " + filename)
    libs = jni / "prebuild/lib" / ABI
    require(not any(EXCLUDED.search(p.name) for p in libs.glob("*")), "legacy libraries present")
    return dict(pin=PIN, tinylid=LID, cargo_lock_sha256=digest(lock),
                locked_packages=len(packages), staged=staged_present, excluded_submodules=3)


LINKER = re.compile(r"(?:(?:aarch64|armv7a|i686|x86_64)-linux-android(?:eabi)?\d*-)?"
                    r"(?:clang(?:\+\+)?|gcc|g\+\+|cc|c\+\+|ld(?:\.lld|\.gold|\.bfd)?|lld)"
                    r"(?:-\d+(?:\.\d+)*)?(?:\.exe)?")


# Accept the simple commands and && chains produced by CMake. Keep quoted operators
# distinct from separators, and an adjacent descriptor attached to its redirect.
LINK_TOKEN = re.compile(
    r"""(?P<space>\s+)|(?P<redirect>[0-9]*(?:>>|[<>]&|[<>])|&>>?)|(?P<then>&&)"""
    r"""|(?P<word>(?:[^\s\\'"<>;&|()$\x60]|\\.|'[^']*'|"(?:[^"\\$\x60]|\\.)*")+)"""
)
LINK_VALUES = frozenset("""
    -I -L -D -U -B -F -MF -MT -MQ -MJ -isystem -idirafter -iquote -include -include-pch
    -imacros -iframework -isysroot --sysroot -target --target -arch -x -mllvm -resource-dir
    -Xclang -Xassembler -Xpreprocessor -framework -weak_framework
    -T --script -Map --version-script -rpath -rpath-link -soname --soname -z -u --undefined
""".split())


def link_steps(line):
    offset = 0
    redirect = False
    args = []
    while offset < len(line):
        token = LINK_TOKEN.match(line, offset)
        require(token, "cannot parse final link command, check quoting and shell operators")
        offset = token.end()
        if token.lastgroup == "space":
            continue
        if token.group().startswith("#"):
            break
        if redirect:
            require(token.lastgroup == "word", "incomplete redirection in final link command")
            redirect = False
        elif token.lastgroup == "redirect":
            redirect = True
        elif token.lastgroup == "then":
            require(args, "empty step in final link command")
            yield args
            args = []
        elif args or not re.match(r"[a-zA-Z_][a-zA-Z_0-9]*=", token.group()):
            args.append(shlex.split(token.group())[0])
    require(args and not redirect, "incomplete final link command or redirection")
    yield args


def check_link_command(commands):
    # Ninja lists prerequisites first. Never pair arguments belonging to different steps.
    lines = commands.rstrip().splitlines()
    require(lines, "missing final link command, check the selected Ninja graph")
    matches = []
    for args in link_steps(lines[-1]):
        tool = Path(args[0]).name
        require(tool not in {"false", "exit", "return"}, "unreachable step in final link command")
        if not LINKER.fullmatch(tool):
            continue
        require(not any(arg.startswith("@") for arg in args),
                "cannot verify final link through a response file, regenerate with explicit inputs")
        output = None
        archive = False
        words = iter(args[1:])
        for arg in words:
            if arg == "--":
                archive |= any(Path(name).name == RUST for name in words)
                break
            if arg == "-Xlinker" or arg.startswith("-Wl,"):
                forwarded = [next(words, "")] if arg == "-Xlinker" else arg.split(",")[1:]
                require(all(part and not part.startswith(("-o", "--output=", "@")) and part != "--output"
                            for part in forwarded), "cannot verify indirect output in final link command")
                continue
            if arg in LINK_VALUES:
                require(next(words, None) is not None, "missing option value in final link command")
                continue
            if arg == "-l":
                library = next(words, "")
                require(library, "missing library name in final link command")
                archive |= library == ":" + RUST
                continue
            if arg in ("-o", "--output"):
                target = next(words, "")
            # Android Clang treats -openmp as "-o penmp". The OpenMP driver flag is -fopenmp.
            elif arg.startswith("-o"):
                target = arg[2:]
            elif arg.startswith("--output="):
                target = arg.split("=", 1)[1]
            else:
                if arg == "-l:" + RUST or (not arg.startswith("-") and Path(arg).name == RUST):
                    archive = True
                continue
            require(output is None and target and not target.startswith("-"),
                    "ambiguous output in final link command")
            output = Path(target).name
        if output == MAIN:
            matches.append(archive)
    require(matches == [True], "final link command must uniquely pair " + MAIN + " and " + RUST)
    return len(lines)


def one(files, title):
    items = list(files)
    require(len(items) == 1, "expected one " + title + ", got " + str(len(items)))
    return items[0]


def debug_artifacts(module, ninja, elf):
    graphs = module / ".cxx/Debug"
    libraries = module / "build/intermediates/cxx/Debug"
    if ninja is None and elf is None:
        # A cancelled configure can leave an extra graph. Select the graph
        # belonging to the only completed library, never by timestamp.
        elf = one(libraries.glob("*/obj/" + ABI + "/" + MAIN),
                  "unstripped main library (rebuild Debug or specify --unstripped and --ninja)")
        ninja = graphs / elf.parents[2].name / ABI / "build.ninja"
        require(ninja.is_file(), "missing Ninja graph for the selected Debug library, rebuild Debug or check --ninja")
    ninja = ninja or one(graphs.glob("*/" + ABI + "/build.ninja"),
                         "Ninja graph (regenerate Debug build.ninja or specify --ninja)")
    return ninja, elf


def check(args):
    repo = args.repo.resolve()
    result = dict(inputs=preflight(repo), scope="inputs")
    if args.inputs_only:
        return result
    module = repo / "TMessagesProj"
    nm = ndk_nm()
    rust = module / "jni/prebuild/lib" / ABI / RUST
    record = module / "jni/prebuild/include/RUST_BUNDLE_COMMITS"
    _, records = utf8_input(record, "RUST_BUNDLE_COMMITS (Rust build record)",
                            "rebuild the arm64-v8a Rust bundle")
    line = one((l for l in records.splitlines() if l.startswith(ABI + " ")), "Rust build record")
    require("rustc=1.99.1" in line and "tinylid=" + LID[:12] in line and not EXCLUDED.search(line)
            and "dirty" not in line and "unknown" not in line, "wrong Rust build record")
    result["rust_record"] = line
    result["static"] = symbols(nm, rust, ("tlottie_", "tinyasr_", "tinylid_", "mt_", "uniffi_"))
    result["scope"] = "archive"
    if args.static_only:
        return result
    ninja, elf = debug_artifacts(module, args.ninja, getattr(args, "unstripped", None))
    raw_graph, graph = utf8_input(ninja, "Ninja graph (native link commands)",
                                 "regenerate Debug build.ninja or check --ninja")
    require(not EXCLUDED.search(graph), "excluded input in Ninja graph")
    link_lines = [l for l in graph.splitlines() if "LINK_LIBRARIES =" in l and RUST in l]
    require(link_lines and any(RUST in l and MAIN in l for l in graph.splitlines() if l.startswith("build ")),
            "reduced archive is not linked into the main library")
    with tool_output("ninja", [sdk_tool("cmake/3.22.1/bin/ninja"),
                               "-C", ninja.parent, "-f", ninja.name, "-t", "commands", MAIN],
                     "check SDK CMake 3.22.1 and the native Debug build graph") as output:
        targets = output.read()
    require(not EXCLUDED.search(targets), "forbidden link graph")
    result["ninja"] = dict(sha256=digest(raw_graph), commands=check_link_command(targets),
                           linked=RUST, excluded=[])
    libraries = module / "build/intermediates/cxx/Debug"
    graphs = module / ".cxx/Debug"
    elf = elf or one(libraries.glob("*/obj/" + ABI + "/" + MAIN),
                     "unstripped main library (rebuild Debug or specify --unstripped)")
    selected_graph, selected_elf = ninja.resolve(), elf.resolve()
    if selected_graph.is_relative_to(graphs) and selected_elf.is_relative_to(libraries):
        require(selected_graph.relative_to(graphs).parts[:1] == selected_elf.relative_to(libraries).parts[:1],
                "Debug build IDs differ, check --ninja and --unstripped")
    result["main"] = symbols(nm, elf, ("JNI_OnLoad", "Java_org_telegram_messenger_",
                                       "Java_org_telegram_SQLite_", "tlottie_"))
    result["scope"] = "linked"
    if args.apk:
        with input_errors("APK (packaged native library)", "check --apk or rebuild the Debug APK"):
            try:
                with zipfile.ZipFile(args.apk) as z:
                    require(not any(EXCLUDED.search(p) for p in z.namelist() if p.endswith((".so", ".a"))),
                            "old native library in APK")
                    data = z.read("lib/" + ABI + "/" + MAIN)
            except (zipfile.BadZipFile, KeyError):
                raise SystemExit("FAIL invalid APK or missing " + MAIN + ", rebuild the arm64-v8a APK") from None
            apk_hash = digest(args.apk.read_bytes())
        allocated = section_hashes(data)
        with input_errors(MAIN + " (unstripped ELF)", "rebuild Debug or check --unstripped"):
            unstripped = elf.read_bytes()
        require(allocated == section_hashes(unstripped),
                "APK allocated ELF sections differ from unstripped input")
        result["apk"] = dict(sha256=apk_hash, library_sha256=digest(data),
                             allocated_sections=allocated)
        result["scope"] = "apk"
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repo", type=Path)
    scope = parser.add_mutually_exclusive_group()
    scope.add_argument("--inputs-only", action="store_true")
    scope.add_argument("--static-only", action="store_true")
    scope.add_argument("--apk", type=Path)
    parser.add_argument("--ninja", type=Path)
    parser.add_argument("--unstripped", type=Path)
    print(json.dumps(check(parser.parse_args()), indent=2))
