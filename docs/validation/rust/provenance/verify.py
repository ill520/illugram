#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Read-only, offline comparison against the published object IDs recorded in evidence.json."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys

if len(sys.argv)!=2:
    raise SystemExit('usage: python3 verify.py <path to MercurygramCore/TMessagesProj/jni>')
folder=Path(__file__).resolve().parent
jni=Path(sys.argv[1]).resolve()
wallet=jni/'wallet-engine'
pins=json.loads((folder/'evidence.json').read_text())
tg,ton=pins['telegram'],pins['ton']
def check(label,value,expected):
    if value!=expected:raise SystemExit('Mismatch: '+str(label))
def git(base,*args):
    return subprocess.check_output(['git','--no-optional-locks','-C',str(base),*args],text=True).strip()
def blob(base,path):
    # No filters, unpacking or interpretation of the vendored resource.
    return git(base,'hash-object','--no-filters','--',str(path))
quote=(folder/'telegram-android-excerpt.txt').read_bytes().rstrip(b'\n')
check('Telegram Android excerpt',hashlib.sha256(quote).hexdigest(),tg['paragraph_sha256'])
check('host commit',git(jni,'rev-parse','HEAD'),tg['mercurygram_commit'])
for name,expected in tg['shared_trees'].items():
    check(name,git(jni,'rev-parse','HEAD:TMessagesProj/jni/'+name),expected)
for path,expected in tg['unmodified_files'].items():
    check(path,git(jni,'rev-parse','HEAD:TMessagesProj/jni/'+path),expected)
    check(path,blob(jni,path),tg['patched_files'].get(path,expected))
check('wallet-engine commit',git(wallet,'rev-parse','HEAD'),ton['ref'])
for path,expected in ton['wallet_files'].items():
    check(path,git(wallet,'rev-parse','HEAD:'+path),expected)
    check(path,blob(wallet,path),expected)
check('published identifier in vendor source comment',
      ton['published_id'] in (wallet/'vendor/ton/src/ton_wallet/wallet_code.rs').read_text().splitlines()[59],True)
check('TON Core license',blob(wallet,folder/'TON-Core-MIT.txt'),ton['mit_license_blob'])
print('Matched 2 upstream trees, 12 files (3 local modifications), 3 Wallet Engine files, the published ID, MIT text and Telegram excerpt.')
print('Offline comparison only. Does not authenticate web pages or prove source-to-bytecode equivalence.')
