#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Verify upstream evidence pins and compare the TON path dependency against its published namesake."""
import csv, hashlib, json, sys, tarfile, tomllib
from pathlib import Path

root=Path(__file__).resolve().parent
if not __debug__:raise SystemExit('Run without -O so evidence checks are enabled')
jni=Path(sys.argv[1]).resolve()
cache=Path(sys.argv[2]).resolve()/'registry/cache/index.crates.io-1949cf8c6b5b557f'
docs=root.parents[2]/'third_party/host-notices'
reference=Path(sys.argv[3]).resolve() if len(sys.argv)>3 else root/'extra/ton-0.1.3.crate'
wallet=jni/'wallet-engine'
source=wallet/'vendor/ton'
def digest(b):return hashlib.sha256(b).hexdigest()
def git_blob(b):return hashlib.sha1(b'blob '+str(len(b)).encode()+bytes([0])+b).hexdigest()
def check(b,expected):
    got=git_blob(b) if len(expected)==40 else digest(b)
    if got!=expected:raise ValueError(f'expected {expected}, got {got}')
def read_tar(file,checksum,needed):
    check(file.read_bytes(),checksum)
    with tarfile.open(file,mode='r|gz') as tar:
        result={}
        for f in tar:
            p=f.name.partition('/')[2]
            if f.isfile() and needed(p):result[p]=tar.extractfile(f).read()
        return result
lock=tomllib.loads((jni/'rust-bundle/Cargo.lock').read_text())
checksums={x['name']+'-'+x['version']:x['checksum'] for x in lock['package'] if 'checksum' in x}
check((docs/'MPL-2.0.txt').read_bytes(),'a612ad9813b006ce81d1ee438dd784da99a54007')
check((wallet/'LICENSE-APACHE').read_bytes(),'261eeb9e9f8b2b4b0d119366dda99c6fd7d35c64')
for key,rev,original in [
    ('ton_core-0.1.4','05b5d175d71e3721b6b7cd8d5e46c280c679ffcf','4391b5d264f7bb5644b0c1f3cda889b3aa2e9a3a'),
    ('ton_macros-0.1.2','bfc45e32d3768eb07d2d01ba43f0b68be1749505','774b14dcce16cbd3e3d5b83bed5dbefb009e14a2')]:
    files=read_tar(cache/(key+'.crate'),checksums[key],lambda p:p in ('Cargo.toml.orig','.cargo_vcs_info.json'))
    assert json.loads(files['.cargo_vcs_info.json'])['git']['sha1']==rev
    check(files['Cargo.toml.orig'],original)
for key,checksum in checksums.items():
    if not key.startswith('uniffi'):continue
    files=read_tar(cache/(key+'.crate'),checksum,lambda p:p in ('src/lib.rs','.cargo_vcs_info.json'))
    assert json.loads(files['.cargo_vcs_info.json'])['git']['sha1']=='5c7b73906358e1a7acdc1bdc7bf5cd86fb27e44c'
    assert b'Mozilla Public' in files['src/lib.rs'][:300]
# The public reference .crate was fetched from static.crates.io and checked against index.crates.io/3/t/ton.
# It is NOT the crate actually built, which is a local, edited path dependency.
archive=read_tar(reference,'8ed8f4d5cf73bb8023d40bca0f56b4bd85eec62a21b95c06dbc82057ae6853c1',lambda p:True)
assert json.loads(archive['.cargo_vcs_info.json'])['git']['sha1']=='f57b471d7a6379d85cd5f2683f7f4332f7478ea8'
rows=[]
for p in sorted(source.rglob('*')):
    if not p.is_file():continue
    key=str(p.relative_to(source))
    data=p.read_bytes()
    status=('same' if data==archive[key] else 'modified') if key in archive else 'new'
    rows.append((key,status,digest(data),digest(archive[key]) if key in archive else ''))
with (root/'ton-files.tsv').open('w',newline='') as f:
    w=csv.writer(f,delimiter='\t',lineterminator='\n')
    w.writerow(['vendored_path','comparison','local_sha256','upstream_sha256'])
    w.writerows(rows)
print('evidence matches', {s:sum(row[1]==s for row in rows) for s in ('same','modified','new')})
