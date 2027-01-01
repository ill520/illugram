#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Check arm64-v8a DT_NEEDED and dynamic imports against API 24, without loading code.

Set ANDROID_HOME to the local Android SDK, then run
    python3 verify_abi.py path/to/own.apk > report.json
Exit 0 for all required matches, 1 for missing requirements, 2 for input errors.
Each packaged DSO is checked as its own root. Scope excludes process-global
symbols, vendor additions, dynamic loading, runtime behavior and JNI contracts.
"""
import argparse
from collections import Counter, deque
from dataclasses import dataclass
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import struct
import subprocess
import tempfile
import zipfile

ABI = 'arm64-v8a'
API = 24
REV = '27.2.12479018'
FOCUS = {'__write_chk', '__pwrite_chk'}


@dataclass
class Dso:
    needed: list
    imports: list
    exports: dict


def read_dso(tool, path):
    def read(*args):
        return subprocess.check_output([tool, '-W', *args, path], text=True,
                                       env=dict(os.environ, LC_ALL='C'))

    text = read('-h', '-d', '--dyn-syms', '-V')
    if not all(re.search(r'^\s*' + key + r':\s*' + val, text, re.M)
               for key, val in [('Class', 'ELF64'), ('Machine', 'AArch64'),
                                ('Data', '.*little endian'), ('Type', 'DYN')]):
        raise ValueError(f'{path.name}: expected arm64 shared object')
    needed = re.findall(r'\(NEEDED\)\s+Shared library: \[([^\]]+)\]', text)
    if text.count('(NEEDED)') != len(needed):
        raise ValueError(f'{path.name}: unparsed DT_NEEDED')

    # libc, libdl and libm share the version label LIBC. Use the symbol's
    # numeric version index and the VERNEED file to distinguish providers.
    owners = {}
    for line in text.splitlines():
        if match := re.search(r'File: (\S+)\s+Cnt:', line):
            owner = match[1]
        if match := re.search(r'Name: (\S+)\s+Flags: .*Version: (\d+)', line):
            owners[int(match[2])] = (owner, match[1])
    count = re.search(r"Symbol table '\.dynsym' contains (\d+) entr", text)
    if not count:
        raise ValueError(f'{path.name}: missing .dynsym')
    count = int(count[1])
    indices = ()
    if owners:
        lines = read('-x', '.gnu.version').splitlines()
        data = b''.join(bytes.fromhex(line.split(maxsplit=1)[1][:35])
                        for line in lines if line.startswith('0x'))
        indices = struct.unpack(f'<{count}H', data)

    imports, exports = [], {}
    rows = re.findall(r'^ *\d+: +[0-9a-fA-F]+ +\d+ +\S+ +\S+ +\S+ +\S+.*$', text, re.M)
    if len(rows) != count:
        raise ValueError(f'{path.name}: incomplete dynamic symbols')
    for i, row in enumerate(rows):
        fields = row.split()
        bind, visibility, section = fields[4:7]
        if bind == 'LOCAL':
            continue
        name = fields[7]
        base, _, suffix = name.partition('@')
        version = suffix.lstrip('@')
        if section == 'UND':
            provider = None
            if version:
                provider, expected = owners[indices[i] & 0x7fff]
                if expected != version:
                    raise ValueError(f'{path.name}: inconsistent version for {name}')
            imports.append((base, version, provider, bind == 'WEAK'))
        elif bind in ('GLOBAL', 'WEAK') and visibility in ('DEFAULT', 'PROTECTED'):
            exports[base, version] = name
            if suffix.startswith('@'):
                exports[base, ''] = name
    return Dso(needed, imports, exports)


def check(root, packaged, system):
    pending = deque(packaged[root].needed)
    seen, missing, scope = {root}, [], {}
    while pending:
        name = pending.popleft()
        if name in seen:
            continue
        seen.add(name)
        lib = packaged.get(name) or system(name)
        if lib is None:
            missing.append(name)
        else:
            scope[name] = lib
            pending.extend(lib.needed)

    counts, strong_missing, weak, focus = Counter(), [], [], {}
    for base, version, owner, optional in packaged[root].imports:
        key = (base, version)
        provider = next((n for n, lib in scope.items()
                         if (not owner or owner == n) and key in lib.exports), None)
        symbol = base + ('@' + version if version else '')
        if base in FOCUS:
            focus[symbol] = {'provider': provider, 'export':
                             scope[provider].exports[key] if provider else None}
        if optional:
            weak.append({'symbol': symbol, 'provider': provider})
        elif provider:
            counts[provider + ('@' + version if version else '')] += 1
        else:
            strong_missing.append({'symbol': symbol, 'required_from': owner})
    return dict(needed=packaged[root].needed,
                apk_providers=[n for n in scope if n in packaged],
                ndk_providers=[n for n in scope if n not in packaged],
                missing_libraries=missing, strong_total=sum(counts.values()) + len(strong_missing),
                strong_resolved_by_provider=dict(sorted(counts.items())),
                strong_missing=strong_missing, weak=weak, checks=focus)


def verify(apk, ndk):
    # r27c uses the same Darwin directory on Apple Silicon and Intel.
    tag = {'Linux': 'linux-x86_64', 'Darwin': 'darwin-x86_64'}.get(platform.system())
    if not tag:
        raise ValueError('请在 Linux 或 macOS 上检查 Android ABI。')
    try:
        properties = (ndk / 'source.properties').read_text(encoding='utf-8')
    except (OSError, UnicodeError):
        raise ValueError(f'无法读取 source.properties，请检查 NDK {REV} 的目录和权限。') from None
    revisions = [line.partition('=')[2].strip() for line in properties.splitlines()
                 if line.partition('=')[0].strip() == 'Pkg.Revision']
    if revisions != [REV]:
        raise ValueError(f'source.properties 须包含唯一的 Pkg.Revision = {REV}，请核对 NDK 版本。')
    host = ndk / 'toolchains/llvm/prebuilt' / tag
    tool = host / 'bin/llvm-readelf'
    stubs = host / f'sysroot/usr/lib/aarch64-linux-android/{API}'
    if not (tool.is_file() and os.access(tool, os.X_OK) and stubs.is_dir()):
        raise ValueError(f'请检查 NDK {REV} 的 {tag} 版 llvm-readelf 执行权限和 API {API} 库目录。')
    packaged, cache = {}, {}

    def system(name):
        if name not in cache:
            path = stubs / name
            if name != path.name or not path.is_file():
                return None
            with path.open('rb') as src:
                if src.read(4) != b'\x7fELF':  # e.g. libc++.so is a linker script
                    return None
            cache[name] = read_dso(tool, path)
        return cache[name]

    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile(apk) as archive:
        for entry in archive.infolist():
            if re.fullmatch(f'lib/{ABI}/[^/]+[.]so', entry.filename):
                name = Path(entry.filename).name
                if name in packaged:
                    raise ValueError(f'duplicate APK entry: {name}')
                path = Path(tmp) / name
                with archive.open(entry) as src, path.open('wb') as dst:
                    shutil.copyfileobj(src, dst)
                packaged[name] = read_dso(tool, path)
    if not packaged:
        raise ValueError(f'no libraries for {ABI}')
    results = {n: check(n, packaged, system) for n in sorted(packaged)}
    passed = all(not r['missing_libraries'] and not r['strong_missing'] for r in results.values())
    with apk.open('rb') as stream:
        digest = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return dict(apk=apk.name, sha256=digest.hexdigest(), abi=ABI, api=API, ndk=REV,
                static_imports_ok=passed, libraries=results)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--ndk', type=Path, default=Path(os.environ.get('ANDROID_HOME', '.')) / 'ndk' / REV)
    args = parser.parse_args()
    try:
        result = verify(args.apk, args.ndk)
    except (ValueError, OSError, zipfile.BadZipFile, subprocess.CalledProcessError,
            KeyError, IndexError, struct.error) as error:
        parser.error(str(error))
    print(json.dumps(result, indent=2))
    raise SystemExit(0 if result['static_imports_ok'] else 1)
