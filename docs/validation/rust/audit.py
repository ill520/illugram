#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Offline audit of the patched Mercurygram tgrust build, Python >=3.11.
Public evidence only. Never runs a build script, touches Cargo's live package cache locks,
or changes the audited checkout. All outputs, including Cargo scratch space, stay under --out.
"""
from pathlib import Path
from collections import defaultdict, deque, Counter
import argparse, csv, hashlib, io, json, re, shutil, subprocess, tarfile, tempfile, tomllib

ARM = 'aarch64-linux-android'
HOST = 'x86_64-unknown-linux-gnu'
REG = 'index.crates.io-1949cf8c6b5b557f'
HERE = Path(__file__).resolve().parent

def sha(data):
    return hashlib.sha256(data).hexdigest()

def tsv(out, name, headers, rows):
    with (out / name).open('w', newline='', encoding='utf-8') as dest:
        writer = csv.writer(dest, delimiter='\t', lineterminator='\n')
        writer.writerow(headers.split())
        writer.writerows(sorted(rows))

def validate_stage(base):
    src=base/'rust-bundle'
    stage=base/'prebuild/build/rust-bundle-src'
    if not stage.is_dir():return 'stage-not-present'
    original=tomllib.loads((src/'Cargo.toml').read_text())
    relocated=tomllib.loads((stage/'rust-bundle/Cargo.toml').read_text())
    workspace=tomllib.loads((stage/'Cargo.toml').read_text())
    assert workspace['workspace']['members']==['rust-bundle']
    assert workspace['workspace']['resolver']=='3'
    assert original.pop('profile')==workspace['profile']
    assert original.pop('workspace')=={}
    assert original==relocated
    assert (src/'Cargo.lock').read_bytes()==(stage/'Cargo.lock').read_bytes()
    assert (src/'src/lib.rs').read_bytes()==(stage/'rust-bundle/src/lib.rs').read_bytes()
    for dep in ['tinyasr','tinylid','tlottie','mtproto-engine','wallet-engine','gram-wallet']:
        assert (stage/dep).resolve()==(base/dep).resolve()
    return 'matched-source-lock-dependencies-and-profiles'

def meta(args, bundle):
    # No symlinks into live Cargo caches. Cargo can freely unpack into a throw-away copy.
    with tempfile.TemporaryDirectory(dir=args.out, prefix='.metadata-') as work:
        private = Path(work)
        env = dict(HOME=work, CARGO_HOME=work, CARGO_TARGET_DIR=str(private/'target'),
                   PATH=str(args.toolchain/'bin')+':/usr/bin:/bin')
        if not args.from_json:
            for part in ('cache','index'):
                shutil.copytree(args.cargo_home/'registry'/part/REG, private/'registry'/part/REG)
        for platform in (ARM,HOST):
            if args.from_json:
                data = json.loads((args.from_json/(platform+'.json')).read_text())
            else:
                data = json.loads(subprocess.check_output([
                    str(args.toolchain/'bin/cargo'), 'metadata', '--offline', '--locked',
                    '--format-version','1','--manifest-path',str(bundle/'Cargo.toml'),
                    '--filter-platform',platform],cwd=private,env=env))
            yield data

def resolve(first, second):
    # Use the host graph for normal dependencies below a build dependency or proc macro.
    arm, host = ({node['id']: node for node in g['resolve']['nodes']} for g in (first,second))
    packages = {p['id']:p for g in (first,second) for p in g['packages']}
    def target(i,k):
        return any(k in t['kind'] for t in packages[i]['targets'])
    keys = {i:(p['name'],p['version']) for i,p in packages.items()}
    def short(i):
        return '@'.join(keys[i])
    root = first['resolve']['root']
    assert keys[root][0]=='tgrust' and root==second['resolve']['root']
    assert not any('widget' in p['name'].lower() for p in packages.values())
    seen=defaultdict(set)
    queue=deque([(root,'arm64')])
    edges=set()
    while queue:
        i,role=queue.popleft()
        if role in seen[i]:continue
        seen[i].add(role)
        node = (arm if role=='arm64' else host)[i]
        parent = packages[i]
        enabled=set(node['features'])
        for f in node['features']:enabled.update(parent['features'].get(f,[]))
        def active(d):
            # foo?/feature alone does not force the optional dependency foo on.
            alias = d['rename'] or d['name']
            return (not d['optional'] or alias in enabled or 'dep:'+alias in enabled
                    or any(tag.startswith(alias+'/') for tag in enabled))
        for dep in node['deps']:
            j=dep['pkg']
            for edge in dep['dep_kinds']:
                k=edge['kind']
                declarations=[d for d in parent['dependencies'] if
                    d['name']==packages[j]['name'] and d['kind']==k and d['target']==edge['target']]
                if k=='dev':outcome='excluded-dev'
                elif declarations and not any(active(d) for d in declarations):outcome='excluded-optional'
                elif target(j,'proc-macro'):outcome='proc-macro'
                elif k=='build':outcome='build-dep'
                elif role=='proc-macro':outcome='macro-dep'
                else:outcome=role
                edges.add((short(i),role,short(j),k or 'normal',outcome,edge['target'] or ''))
                if not outcome.startswith('excluded-'):queue.append((j,outcome))
    return ({keys[i]:p for i,p in packages.items()},
            {keys[i]:r for i,r in seen.items()}, {keys[i] for i in arm}, edges)

def fingerprint(bundle, packages):
    planned=defaultdict(set)
    units={}
    uncertain=[]
    byname=defaultdict(list)
    for k in packages:byname[k[0]].append(k)
    for arch,profile in [('arm64',bundle/'target'/ARM/'release'),('host',bundle/'target/release')]:
        for folder in sorted((profile/'.fingerprint').glob('*-*')):
            name,tag=folder.name.rsplit('-',1)
            planned[arch].add(name)
            choices=byname[name]
            for file in sorted(folder.glob('*.json')):
                fp=file.with_suffix('')
                if not fp.is_file() or not fp.stat().st_size:continue
                try:
                    node=json.loads(file.read_text())
                    ident=fp.read_text().strip()
                except (ValueError,OSError):
                    continue
                if len(ident)!=16:continue
                typ=file.stem.split('-')[0]
                found=choices
                if len(found)>1 and typ=='lib':
                    dep=profile/'deps'/(file.stem[4:]+'-'+tag+'.d')
                    if dep.exists():
                        raw=dep.read_bytes()[:4096].decode('utf-8','replace')
                        found=[k for k in found if '/'+('-'.join(k))+'/' in raw]
                key=found[0] if len(found)==1 else (name,'?')
                if key[1]=='?' and typ=='lib':uncertain.append(folder.name)
                ident_deps=[int(dep[3]).to_bytes(8,'little').hex() for dep in node['deps']]
                rec=(key,arch,typ,str(file.relative_to(bundle)),ident_deps,node['features'])
                if ident in units and units[ident]!=rec:
                    raise ValueError('ambiguous fingerprint '+ident)
                units[ident]=rec
    # Stronger than just counting existing .rlib files: follow only the active final root.
    roots=[id for id,v in units.items() if v[0][0]=='tgrust' and v[1:3]==('arm64','lib')]
    root_complete=False
    if len(roots)==1:
        have=set()
        while roots:
            current=roots.pop()
            if current in have:continue
            if current not in units:raise ValueError('incomplete fingerprint chain '+current)
            have.add(current)
            roots.extend(units[current][4])
        units={k:v for k,v in units.items() if k in have}
        root_complete=True
    # A lib fingerprint references its own run unit, which in turn references the build script.
    # This resolves versions even for crates that appear more than once (e.g. getrandom).
    for typ in ('lib','run'):
        for key,_,what,_,deps,_ in list(units.values()):
            if typ!=what or key[1]=='?':continue
            for dep in deps:
                if dep in units and units[dep][0]==(key[0],'?') and units[dep][2] in ('run','build'):
                    units[dep]=(key,)+units[dep][1:]
    seen=defaultdict(set)
    rows=[]
    for ident,(key,arch,typ,file,deps,features) in units.items():
        if typ=='lib':seen[key].add(arch)
        rows.append((arch,*key,typ,ident,','.join(deps),file,features))
    return planned,seen,rows,root_complete,uncertain

def refine(roles,edges,units):
    """Resolver 3 has separate host and target features. Remove edges contradicted by fingerprints."""
    table={u[4]:u for u in units}
    direct=defaultdict(set)
    index=defaultdict(list)
    for arch,name,version,typ,_,dependencies,_,_ in units:
        key=(name+'@'+version,arch,typ)
        direct[key]
        for dep in dependencies.split(','):
            if dep in table:
                child=table[dep]
                direct[key].add(child[1]+'@'+child[2])
    for src,where,dst,kind,role,_ in edges:
        if role.startswith('excluded-'):continue
        unit=(src,'host','build') if kind=='build' else (
            src,'arm64' if where=='arm64' else 'host','lib')
        if unit in direct and dst not in direct[unit]:continue
        index[(src,where)].append((dst,role))
    queue=[('@'.join(k),'arm64') for k in roles if k[0]=='tgrust']
    active=defaultdict(set)
    while queue:
        src,where=queue.pop()
        key=tuple(src.split('@'))
        if where in active[key]:continue
        active[key].add(where)
        queue.extend(index[(src,where)])
    return active

def refresh(out,bundle,lock,stage):
    summary=json.loads((out/'summary.json').read_text())
    if summary['lock_sha256']!=sha(lock):raise ValueError('lockfile changed, rerun full audit')
    with (out/'crates.tsv').open() as f:
        rows=list(csv.reader(f,delimiter='\t'))
    header=rows.pop(0)
    roles={tuple(row[:2]):set(row[3].split()) for row in rows}
    _,seen,units,complete,unknown=fingerprint(bundle,roles)
    with (out/'resolution.tsv').open() as f:
        edges=list(csv.reader(f,delimiter='\t'))[1:]
    current=refine(roles,edges,units)
    for row in rows:
        key=tuple(row[:2])
        predicted=roles[key] & {'arm64','proc-macro','macro-dep','build-dep'}
        removed=predicted-current[key]
        if removed:
            roles[key]-=removed
            if not (roles[key] & {'arm64','proc-macro','macro-dep','build-dep'}):
                roles[key]={'inactive-feature'}
            row[3]=' '.join(sorted(roles[key]))
            row[7]=' '.join(sorted(set(row[7].split())|removed))
    counts={k:v for k,v in summary['counts'].items() if k.startswith('evidence:')}
    counts.update(Counter('role:'+r for rs in roles.values() for r in rs))
    counts['arm64']=counts['role:arm64']
    counts['host_only']=sum('arm64' not in r and bool(r & {'proc-macro','macro-dep','build-dep'}) for r in roles.values())
    summary['counts']=dict(sorted(counts.items()))
    expected=set()
    for key,active in roles.items():
        if 'arm64' in active:expected.add((key,'arm64'))
        if active & {'build-dep','macro-dep','proc-macro'}:expected.add((key,'host'))
    actual={(key,arch) for key,arches in seen.items() for arch in arches}
    for row in rows:row[6]=' '.join(sorted(seen[tuple(row[:2])]))
    summary.update(stage=stage,complete_fingerprint_closure=complete,
                   observed_arm64=sum(a=='arm64' for _,a in actual),
                   observed_host=sum(a=='host' for _,a in actual),
                   unresolved_library_versions=unknown,
                   unmatched_observations=sorted(actual-expected),
                   unobserved_after_completion=sorted(expected-actual) if complete else None)
    tsv(out,'crates.tsv',' '.join(header),rows)
    tsv(out,'fingerprints.tsv','platform crate version unit fingerprint requires file features',units)
    (out/'summary.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2)+'\n')
    print('tgrust closure',complete,'observations',len(actual),'expected',len(expected))
    if unknown or actual-expected or (complete and actual!=expected):
        raise SystemExit('Review unresolved or unmatched observations before distribution')

def read_archive(file,expected):
    data=file.read_bytes()
    if sha(data)!=expected:raise ValueError('checksum mismatch '+file.name)
    wanted={}
    markers=(b'all rights reserved', b'permission to use, copy', b'permission is hereby granted',
             b'redistribution and use in source', b'gpl-2.0-only', b'not for commercial', b'non-commercial use only')
    with tarfile.open(fileobj=io.BytesIO(data),mode='r|gz') as arc:
        for f in arc:
            short=f.name.partition('/')[2]
            if not f.isfile():continue
            if (short in ('Cargo.toml','.cargo_vcs_info.json','src/lib.rs','src/sha256_aarch64.S')
                or re.search(r'(^|/)(license|licence|copying|copyright|notice|authors)([.-]|$)',short,re.I)):
                wanted[short]=arc.extractfile(f).read()
            elif short.startswith('src/') and short.endswith(('.rs','.c','.S','.cpp','.h')):
                raw=arc.extractfile(f).read()
                normalized=raw.lower()
                if any(m in normalized for m in markers):
                    wanted[short]=raw
    return wanted

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jni',type=Path,required=True)
    parser.add_argument('--cargo-home',type=Path)
    parser.add_argument('--toolchain',type=Path)
    parser.add_argument('--fingerprints-only',action='store_true',help='Update observed columns only. Requires identical source checkout.')
    parser.add_argument('--out',type=Path,default=HERE)
    parser.add_argument('--from-json',type=Path,help='Reuse the two prior local Cargo JSON snapshots')
    parser.add_argument('--extra-crates',type=Path,help='Optional read-only source for inactive lockfile records')
    args=parser.parse_args()
    base=args.jni.resolve()
    bundle=base/'rust-bundle'
    out=args.out.resolve()
    if any(p and out.is_relative_to(p.resolve()) for p in (base.parent.parent,args.cargo_home,args.toolchain)):
        raise ValueError('output overlaps input')
    if not __debug__:raise SystemExit('Run without -O so evidence checks are enabled')
    out.mkdir(parents=True,exist_ok=True)
    lock=(bundle/'Cargo.lock').read_bytes()
    stage=validate_stage(base)
    if args.fingerprints_only:return refresh(out,bundle,lock,stage)
    if not args.cargo_home or not args.toolchain:parser.error('need --cargo-home and --toolchain')
    locked={(p['name'],p['version']):p for p in tomllib.loads(lock.decode())['package']}
    assert not any('widget' in name for name,_ in locked)
    first,second=meta(args,bundle)
    packages,roles,arm,edges=resolve(first,second)
    assert set(packages)<=set(locked)
    planned,seen,units,complete,uncertain=fingerprint(bundle,packages)
    refined=refine(roles,edges,units)
    extras=defaultdict(set)
    notices=[]
    rows=[]
    vcs=[]
    counts=Counter()
    docs=(args.toolchain/'share/doc/rust/COPYRIGHT.html').read_text()
    for key,p in sorted(locked.items()):
        name,version=key
        record=packages.get(key,{})
        checksum=p.get('checksum','')
        files={}
        license=record.get('license') or ''
        review=[]
        kind='registry' if checksum else 'path'
        proof='Cargo.toml'
        if checksum:
            filename='-'.join(key)+'.crate'
            archive=args.cargo_home/'registry/cache'/REG/filename
            if not archive.is_file() and args.extra_crates:archive=args.extra_crates/filename
            if archive.is_file():
                files=read_archive(archive,checksum)
                manifest=tomllib.loads(files['Cargo.toml'].decode())['package']
                assert (manifest['name'],manifest['version'])==key
                if record:assert license==manifest.get('license','')
                license=manifest.get('license','')
                proof='verified-crate'
                meta_vcs=json.loads(files.get('.cargo_vcs_info.json',b'{}'))
                vcs.append((*key,manifest.get('repository',''),meta_vcs.get('git',{}).get('sha1',''),
                            meta_vcs.get('path_in_vcs','')))
            else:
                match=re.search(r'<h3>📦 '+re.escape('-'.join(key))+r'</h3>.{0,500}?<b>License:</b> (.*?)</p>',docs,re.S)
                proof='toolchain-COPYRIGHT-same-version' if match else 'offline-unverified'
                license=match.group(1) if match else ''
                if key in arm:raise ValueError('missing active registry source '+filename)
        else:
            folder=Path(record['manifest_path']).parent
            proof=str((folder/'Cargo.toml').relative_to(base))
            parent=base/folder.relative_to(base).parts[0]
            for f in parent.glob('LICENSE*'):
                files[str(f.relative_to(base))]=f.read_bytes()
            if name=='ton':
                f=folder/'resources/ton_wallet_code/wallet_v5_experimental.LICENSE'
                if f.is_file():files[str(f.relative_to(base))]=f.read_bytes()
            if name in ('gram-wallet','tgrust'):
                review.append('NO_CRATE_GRANT_HOST_ROOT_GPL2_TEXT')
            if name=='ton':review.append('VENDORED_TON_AND_EMBEDDED_DATA')
        if not license:review.append('MISSING_DECLARATION' if record else 'NO_OFFLINE_EVIDENCE')
        if re.search(r'GPL-2.0-only|noncommercial|commercial use prohibited|all rights reserved',license,re.I):
            review.append('RESTRICTIVE_REVIEW')
        if license=='MPL-2.0':review.append('MPL_SOURCE_AND_NOTICE')
        if name in ('ton_core','ton_macros'):review.append('NO_BUNDLED_LICENSE_TEXT')
        if name in ('libm','bnum','sha2-asm','tinyasr','tinylid','futures-channel'):review.append('EXTRA_ATTRIBUTION')
        for f,data in files.items():
            if f in ('Cargo.toml','.cargo_vcs_info.json'):continue
            if f=='src/lib.rs' and not re.search(rb'Mozilla Public|all rights reserved|permission to use, copy|permission is hereby granted|redistribution and use in source',data,re.I):continue
            notices.append((*key,f,sha(data)))
            if re.search(rb'GPL-2\.0-only|not for commercial|non-commercial use only',data,re.I):
                review.append('RESTRICTION_IN_SOURCE')
        actual=set(roles.get(key,()))
        for role in list(actual):
            arch='arm64' if role=='arm64' else 'host'
            if role not in refined[key] or (arch not in seen[key] and (complete or name not in planned[arch])):
                actual.remove(role)
                extras[key].add(role)
        if not actual:
            if key in arm:actual.add('inactive-feature')
            elif key in packages:actual.add('other-platform')
            else:actual.add('other-platform-or-cfg')
        if 'arm64' in actual:counts['arm64']+=1
        elif key in arm and 'inactive-feature' not in actual:counts['host_only']+=1
        build=any('custom-build' in t['kind'] for t in record.get('targets',[]))
        if build and key in roles and 'inactive-feature' not in actual:actual.add('build-script')
        for role in actual:counts['role:'+role]+=1
        counts['evidence:'+proof.split('/')[0]]+=1
        rows.append((*key,kind,' '.join(sorted(actual)),license,proof,' '.join(sorted(seen[key])),
                     ' '.join(sorted(extras[key])),','.join(review),checksum))
    assert lock==(bundle/'Cargo.lock').read_bytes()
    tsv(out,'crates.tsv','crate version source roles license evidence observed_libs unconfirmed_roles review lock_sha256',rows)
    tsv(out,'notices.tsv','crate version file sha256',notices)
    tsv(out,'sources.tsv','crate version repository revision directory',vcs)
    tsv(out,'resolution.tsv','parent parent_context child dependency_kind role_or_filter cfg',edges)
    tsv(out,'fingerprints.tsv','platform crate version unit fingerprint requires file features',units)
    missing_roles=[k for k,places in seen.items() if places and (k not in roles or any(
        not any((r=='arm64')==(a=='arm64') for r in roles[k]) for a in places))]
    meta_summary=dict(stage=stage,lock_sha256=sha(lock),locked=len(locked),registry=sum('source' in v for v in locked.values()),
          target_metadata=len(arm),complete_fingerprint_closure=complete,
          observed_arm64=sum('arm64' in a for a in seen.values()),observed_host=sum('host' in a for a in seen.values()),
          root_dev_edges=sum(d['kind']=='dev' for p in first['packages'] if p['name']=='tgrust' for d in p['dependencies']),
          counts=dict(sorted(counts.items())),unresolved_library_versions=uncertain,
          unmatched_observations=missing_roles)
    summary=json.dumps(meta_summary,ensure_ascii=False,indent=2)+'\n'
    (out/'summary.json').write_text(summary)
    print(summary,end='')
    if uncertain or missing_roles:raise SystemExit('Review unresolved or unmatched observations')

if __name__=='__main__':main()
