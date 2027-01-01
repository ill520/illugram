#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""从固定的公开源包构建独立 Xray。--prepare-only 不编译，只核对 Android 依赖并生成署名。"""
import argparse
import base64
import hashlib
import io
import json
import struct
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request
import zipfile

HERE = Path(__file__).resolve().parent
GO = "go1.27.5"
NDK = "27.2.12479018"
CORE = "github.com/xtls/xray-core"
REALITY = "github.com/xtls/reality"
REJECT = "github.com/juju/ratelimit"
LOCK = "4363c22340fb4c36d9e4e450ee06117ccc47d3476826de93cb42326262882158"
PIN = {
    CORE: "c6c373d92051568858de78c78982f272e08d86ca8c6cffdeadaf6dc50e4e7e28",
    REALITY: "3430f4d39e2419dc94a383903f243762f0afda533517a6d308438c7fe00b96bd",
}


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def digest(blob):
    return hashlib.sha256(blob).hexdigest()


def manifest():
    data = (HERE / "modules.tsv").read_bytes()
    require(digest(data) == LOCK, "源码与许可清单已变化，请重新审核")
    rows = {}
    for line in data.decode().splitlines():
        module, version, sha, h1, license_id = line.split("\t")
        require(module != REJECT and "GPL" not in license_id and module not in rows, "不允许的依赖")
        require(sha == PIN.get(module, sha), "上游版本不一致")
        rows[module] = (version, sha, h1, license_id)
    require(len(rows) == 43 and PIN.keys() <= rows.keys(), "依赖项不完整")
    return rows


def sources(name, row, cache, root):
    version, sha, h1, _ = row
    relative = name + "/@v/" + version + ".zip"
    path = cache / relative
    if not path.is_file():
        require(os.getenv("ILLGRAM_OFFLINE_BUILD") != "1", "离线缓存缺少 " + name)
        with urllib.request.urlopen("https://proxy.golang.org/" + relative, timeout=60) as response:
            data = response.read(100 * 1024 * 1024)
        require(digest(data) == sha, "源包摘要不符 " + name)
        path.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as temp:
            temp.write(data)
        os.replace(temp.name, path)
    raw = path.read_bytes()
    require(digest(raw) == sha, "缓存校验失败 " + name)
    prefix = name + "@" + version + "/"
    tree = hashlib.sha256()
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        for item in sorted(archive.namelist()):
            require(item.startswith(prefix) and ".." not in item.split("/") and "\\" not in item, "源包包含非法路径")
            tree.update((digest(archive.read(item)) + "  " + item + "\n").encode())
        require("h1:" + base64.b64encode(tree.digest()).decode() == h1, "Go 文件树不一致 " + name)
        archive.extractall(root)
    return root / prefix


def change(path, old, new, count=1):
    text = path.read_text()
    require(text.count(old) == count, "裁剪位置与上游不一致 " + path.name)
    path.write_text(text.replace(old, new))


def prune(core, reality):
    # 仅移除服务端限速并拒绝所有非零配置，保留原许可和客户端验证。
    for module in (core, reality):
        for file in ("go.mod", "go.sum"):
            path = module / file
            path.write_text("".join(line for line in path.read_text().splitlines(True) if REJECT not in line))
    tls = reality / "tls.go"
    change(tls, '\t"github.com/juju/ratelimit"\n', "")
    text = tls.read_text()
    tls.write_text(text[:text.index("type RatelimitedConn struct")] + text[text.index("var (\n\tsize  = 17"):])
    change(tls, "NewRatelimitedConn(underlying, &config.LimitFallbackUpload)", "underlying", 2)
    change(tls, "NewRatelimitedConn(target, &config.LimitFallbackDownload)", "target")
    signature = "func Server(ctx context.Context, conn net.Conn, config *Config) (*Conn, error) {"
    change(tls, signature, signature + """
    if config.LimitFallbackUpload != (LimitFallback{}) || config.LimitFallbackDownload != (LimitFallback{}) {
        conn.Close()
        return nil, errors.New("illgram: server limits unsupported")
    }""")
    config = core / "infra/conf/transport_security.go"
    signature = "func (c *REALITYConfig) Build() (proto.Message, error) {"
    change(config, signature, signature + """
    if c.LimitFallbackUpload != (LimitFallback{}) || c.LimitFallbackDownload != (LimitFallback{}) {
        return nil, errors.New("illgram: server limits unsupported")
    }""")
    # 身份验证不通过直接关闭，禁止上游的后续 HTTP 浏览行为。
    client = core / "transport/internet/reality/reality.go"
    text = client.read_text()
    client.write_text(text[:text.index("if !uConn.Verified {")] + """if !uConn.Verified {
        uConn.Close()
        return nil, errors.New("illgram: unverified peer")
    }
    return uConn, nil
}
""")
    for imp in ('gotls "crypto/tls"', '"io"', '"net/http"', '"regexp"', '"strings"', '"sync"',
                '"github.com/xtls/xray-core/common/http2"', '"github.com/xtls/xray-core/common/utils"'):
        change(client, "\t" + imp + "\n", "")
    socks = core / "proxy/socks/server.go"
    text = socks.read_text()
    socks.write_text(text[:text.index("if firstbyte[0] != 5")] + """if firstbyte[0] != 5 {
            return errors.New("illgram: SOCKS5 only")
        }
        """ + text[text.index("return s.processTCP(ctx,"):])
    # 打开日志前封闭标准输出和错误。只保留一个就绪字节，父进程消失时结束。
    main = core / "main/run.go"
    change(main, '"syscall"', '"syscall"\n\t"time"')
    signature = "func executeRun(cmd *base.Command, args []string) {"
    change(main, signature, signature + """
    parent := os.Getppid()
    if parent <= 1 { os.Exit(23) }
    ready, e := syscall.Dup(1)
    if e != nil { os.Exit(23) }
    sink, e := os.OpenFile(os.DevNull, os.O_WRONLY, 0)
    if e != nil || syscall.Dup3(int(sink.Fd()), 1, 0) != nil || syscall.Dup3(int(sink.Fd()), 2, 0) != nil { os.Exit(23) }
    sink.Close()
    go func() {
        for os.Getppid() == parent { time.Sleep(2*time.Second) }
        os.Exit(0)
    }()""")
    change(main, "defer server.Close()", """defer server.Close()
    if n, err := syscall.Write(ready, []byte{'R'}); err != nil || n != 1 { os.Exit(23) }
    syscall.Close(ready)""")
    for p in [tls, client, config, socks, main]:
        require(REJECT not in p.read_text(), "残留禁用引用")
        p.write_text("// illgram 27d 客户端裁剪，修改说明见随附许可清单。\n" + p.read_text())


def prepare_modules(rows, modules):
    core = modules[CORE]
    prune(core, modules[REALITY])
    # 所有源目录来自逐个验证的 ZIP。跳过上游未使用的测试、工具和平台依赖，
    # 本地副本的替换路径只在临时目录生效，禁止 Go 再从网络获取任何模块。
    lines = ["module " + CORE, "", "go 1.27", ""]
    for name, path in modules.items():
        if name == CORE:
            continue
        lines.append("require " + name + " " + rows[name][0])
        lines.append("replace " + name + " => ./../../.." + "/" + path.relative_to(core.parents[2]).as_posix())
        if not (path / "go.mod").exists():
            (path / "go.mod").write_text("module " + name + "\n")
    (core / "go.mod").write_text("\n".join(lines) + "\n")
    return core


def licenses(folder, modules, packages, goroot):
    folder.mkdir(parents=True)
    for name in ("README.md", "modules.tsv", "build.py"):
        shutil.copyfile(HERE / name, folder / (name + ".txt"))
    with (folder / "licenses.txt").open("wb") as out:
        def append(name, path):
            out.write(("\n\n===== " + name + " =====\n").encode())
            out.write(path.read_bytes())
        for name, root in [("Go " + GO, goroot), *modules.items()]:
            included = False
            for path in sorted(root.rglob("*")):
                if not re.match(r"^(license|copying|notice|patents)([.-].*)?$", path.name, re.I) or not path.is_file():
                    continue
                sub = path.parent.relative_to(root).as_posix()
                if name.startswith("Go "):
                    if sub != "." and not sub.startswith("src/vendor/golang.org/x/"):
                        continue
                elif sub != "." and not any(p == name+"/"+sub or p.startswith(name+"/"+sub+"/") for p in packages):
                    continue
                append(name + "/" + path.relative_to(root).as_posix(), path)
                included = True
            require(included, "缺少许可 " + name)


BINARY = "lib/arm64-v8a/libillairport.so"
ASSETS = ("licenses.txt", "modules.tsv.txt", "build.py.txt", "README.md.txt")


def file_hash(path):
    h = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def require_executable(blob):
    require(len(blob) >= 64 and blob[:7] == b"\x7fELF\x02\x01\x01"
            and struct.unpack_from("<HH", blob, 16) == (3, 183), "机场引擎必须是 ARM64 PIE")
    entry, table = struct.unpack_from("<QQ", blob, 24)
    stride, count = struct.unpack_from("<HH", blob, 54)
    require(entry and stride == 56 and table >= 64 and table + stride * count <= len(blob), "引擎程序头不完整")
    for i in range(count):
        kind, flags, start, address, _, size, memory, _ = struct.unpack_from("<IIQQQQQQ", blob, table + i * stride)
        if kind == 1 and flags & 1 and address <= entry < address + size <= address + memory:
            require(start + size <= len(blob), "引擎可执行段已截断")
            return
    raise ValueError("入口不在可执行段内")


def evidence(out):
    binary = (out / "jniLibs/arm64-v8a/libillairport.so").read_bytes()
    require_executable(binary)
    contents = {BINARY: digest(binary)}
    require((out / "sha256").read_text().strip() == contents[BINARY], "机场引擎摘要不符")
    for name in ASSETS:
        key = "assets/ill-airport/" + name
        path = out / key
        require(path.is_file() and path.stat().st_size, "机场署名缺失或为空")
        contents[key] = file_hash(path)
    toolchain = json.loads((out / "toolchain.json").read_text())
    require(isinstance(toolchain, dict) and toolchain.get("go") == GO and toolchain.get("ndk") == NDK,
            "机场工具链记录不符")
    sources = out / "sources"
    tree = hashlib.sha256()
    count = 0
    for path in sorted(sources.rglob("*")):
        require(not path.is_symlink(), "裁剪源码不能包含链接")
        if path.is_file():
            count += 1
            tree.update((file_hash(path) + "  " + path.relative_to(sources).as_posix() + "\n").encode())
    require(count and (out / "packages.txt").stat().st_size, "源码或依赖记录缺失")
    return {"contents": contents, "toolchain": toolchain, "sources_sha256": tree.hexdigest(),
            "packages_sha256": file_hash(out / "packages.txt")}


def seal(out):
    proof = evidence(out)
    with (out / "build-proof.json").open("x", encoding="utf-8") as record:
        json.dump(proof, record, sort_keys=True)


def verify_apk(out, apk):
    proof = evidence(out)
    require(proof == json.loads((out / "build-proof.json").read_text()), "机场构建后产物发生变化")
    before = file_hash(apk)
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        engines = [name for name in names if name.split("/")[-1] == "libillairport.so"]
        require(engines == [BINARY], "机场引擎缺失、重复或架构不符")
        for key, expected in proof["contents"].items():
            require(names.count(key) == 1, "机场材料缺失或重复 " + key)
            local = out / key.replace("lib/", "jniLibs/", 1)
            require(archive.getinfo(key).file_size == local.stat().st_size, "机场材料长度不符 " + key)
            require(digest(archive.read(key)) == expected, "包内机场材料与本次构建不符 " + key)
    require(before == file_hash(apk), "核验期间候选包发生变化")
    return dict(proof, apk_sha256=before, checked_apk=True)


def build(out, cache, prepare):
    rows = manifest()
    require(not out.exists(), "请使用空的新输出路径")
    with tempfile.TemporaryDirectory(prefix="ill-airport-") as temp:
        stage = Path(temp)
        env = dict(PATH=os.environ["PATH"], HOME=temp, GOPROXY="off", GOWORK="off", GOENV="off",
                   GOMODCACHE=str(stage / "modcache"), GOCACHE=str(stage / "cache"), GOTOOLCHAIN="local",
                   GOARCH="arm64", GOOS="android", CGO_ENABLED="1", GOMAXPROCS="2", TZ="UTC", LC_ALL="C")
        def go(*args, cwd=stage):
            return subprocess.check_output(["go", *args], cwd=cwd, env=env, text=True).strip()
        require(go("env", "GOVERSION") == GO, "请使用官方 Go 1.27.5 工具链")
        modules = {n: sources(n, row, cache, stage / "src") for n, row in rows.items()}
        core = prepare_modules(rows, modules)
        listing = go("list", "-deps", "-mod=readonly", "-f",
                     "{{with .Module}}{{.Path}} {{.Version}} {{$.ImportPath}}{{end}}", "./main", cwd=core)
        packages, used = set(), set()
        for line in listing.splitlines():
            module, version, package = line.split(" ")
            require(module in rows and module != REJECT and version == ("" if module == CORE else rows[module][0]),
                    "依赖未获准 " + module)
            packages.add(package)
            used.add(module)
        require(used == rows.keys() and REJECT not in listing, "实际依赖与审核名单不一致")
        out.mkdir(parents=True)
        (out / "packages.txt").write_text(listing + "\n")
        licenses(out / "assets/ill-airport", modules, packages, Path(go("env", "GOROOT")))
        print(f"Android ARM64 许可核查完成，{len(used)} 个模块，{len(packages)} 个非标准包")
        shutil.copytree(stage / "src", out / "sources")
        if prepare:
            return
        ndk = Path(os.environ["ANDROID_NDK_HOME"])
        require(re.search(r"(?m)^Pkg\.Revision\s*=\s*" + re.escape(NDK) + r"\s*$",
                          (ndk / "source.properties").read_text()), "请配置项目固定的 NDK r27c")
        tools = list(ndk.glob("toolchains/llvm/prebuilt/*/bin/aarch64-linux-android24-clang"))
        require(len(tools) == 1, "找不到 Android ARM64 API 24 编译器")
        env["CC"] = str(tools[0])
        binary = out / "jniLibs/arm64-v8a/libillairport.so"
        binary.parent.mkdir(parents=True)
        ld = ("-s -w -buildid= -checklinkname=0 -linkmode=external "
              "-extldflags=-Wl,-z,max-page-size=16384,-z,common-page-size=16384,--pack-dyn-relocs=android,--build-id=none")
        go("build", "-mod=readonly", "-trimpath", "-buildvcs=false", "-buildmode=pie", "-ldflags=" + ld,
           "-o", str(binary), "./main", cwd=core)
        info = go("version", "-m", str(binary))
        require(REJECT not in info and "GOARCH=arm64" in info and "GOOS=android" in info, "引擎架构或模块不符")
        (out / "sha256").write_text(digest(binary.read_bytes()) + "\n")
        (out / "toolchain.json").write_text(json.dumps({
            "go": GO, "ndk": NDK, "target": tools[0].name,
            "go_sha256": file_hash(Path(go("env", "GOROOT")) / "bin/go"),
            "go_release": "https://go.dev/dl/#" + GO,
            "ndk_release": "https://github.com/android/ndk/releases/tag/r27c",
            "clang_sha256": file_hash(tools[0]), "ndk_properties_sha256": file_hash(ndk / "source.properties"),
        }, sort_keys=True))
        seal(out)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--cache", type=Path, default=HERE.parents[1] / "build/airport-source-cache")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--prepare-only", action="store_true")
    mode.add_argument("--verify-apk", type=Path)
    args = parser.parse_args()
    try:
        if args.verify_apk is not None:
            print(json.dumps(verify_apk(args.output.resolve(), args.verify_apk), sort_keys=True))
        else:
            build(args.output.resolve(), args.cache.resolve(), args.prepare_only)
    except (ValueError, OSError, KeyError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        sys.exit(("成包核验失败，请核对机场引擎、署名及源码归档。" if args.verify_apk else "引擎准备失败，请检查工具链、源码缓存和固定清单。") + (str(error) if isinstance(error, ValueError) else ""))
