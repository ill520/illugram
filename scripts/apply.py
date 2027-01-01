#!/usr/bin/env python3
"""Install a reproducible source overlay into the verified Android checkout."""
from pathlib import Path
import argparse, stat, subprocess
root=Path(__file__).resolve().parents[1]
revision="4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7"
cli=argparse.ArgumentParser()
cli.add_argument('telegram',type=Path)
cli.add_argument('--update-overlay', action='store_true',help="Replace previously installed Fluxgram files")
cli.add_argument('--without-widgets',action='store_true',help="Install Mercurygram without its HTML widget stack")
a=cli.parse_args()
if a.telegram.is_symlink():
    raise SystemExit("Use the real checkout directory, not a symlink.")
repo=a.telegram.resolve()
def git(*args):
    return subprocess.check_output(['git','-C',str(repo),*args])

def check_destination(path):
    """Inspect existing components from the checkout down, including dangling links."""
    relative = path.relative_to(repo)
    if not relative.parts or '..' in relative.parts:
        raise SystemExit("Invalid overlay path: " + str(relative))
    current = repo
    for part in relative.parts:
        current = current / part
        try:
            mode = current.lstat().st_mode
        except FileNotFoundError:
            return
        if stat.S_ISLNK(mode):
            raise SystemExit("Overlay path contains a symlink: " + str(current.relative_to(repo)))
        if not (stat.S_ISREG(mode) if current == path else stat.S_ISDIR(mode)):
            raise SystemExit("Unexpected file type in overlay path: " + str(relative))

def check_patch_paths(patches):
    # Check all pinned layers, including upgrades from an already installed prefix.
    records = git("apply", "--numstat", "-z", *map(str, patches))
    for record in records.split(b"\0"):
        if record:
            name = record.split(b"\t", 2)[2].decode()
            check_destination(repo / name)

alternative="de8f1c5249ce884b834ccd611c411c0e8afc3dbf"
current=git('rev-parse','HEAD').decode().strip()
if current not in (revision,alternative):
    raise SystemExit("Wrong upstream version. Expected "+revision+" or "+alternative)
main=repo/'TMessagesProj/src/main'
java=main/'java'
settings=java/'org/telegram/ui/SettingsActivity.java'
before=git("show","HEAD:"+str(settings.relative_to(repo)))
code=before.decode()
needle='        items.add(SettingCell.Factory.of(1, IconBackgroundColors.BLUE.top,'
hook='        switch (item.id) {\n            case 1:'
if code.count(needle)!=1 or code.count(hook)!=1:
    raise SystemExit("Ambiguous SettingsActivity hooks")
code=code.replace(needle,'''        // Modified by Fluxgram on 2026-12-26: local dashboard
        items.add(SettingCell.Factory.of(91407, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom,
                R.drawable.settings_chat, "Illgram", "收件箱、简报、待办与权限"));
'''+needle).replace(hook,'''        switch (item.id) {
            case 91407:
                presentSettingFragment(new FluxgramActivity());
                return;
            case 1:''')
legacy=code.replace("// Modified by Fluxgram on 2026-12-26: local dashboard", "// Fluxgram local dashboard").encode()
# Remove only byte-for-byte recognized legacy overlays on explicit update.
known = {old.replace(b'"Illgram"', title) for old in (code.encode(), legacy)
         for title in (b'"Illgram"', b'"Fluxgram"')}
writes = {}
check_destination(settings)
if not settings.is_file():
    raise SystemExit("Expected a regular SettingsActivity file")
installed = settings.read_bytes()
# 精简版设置页由 install_core 逐字节核对，不能用未打补丁的文件覆盖版本信息图标。
managed_settings = a.without_widgets and current == alternative and installed not in known
if installed != before and not managed_settings:
    if not a.update_overlay or installed not in known:
        raise SystemExit("SettingsActivity has local changes. Keep them and use a clean checkout.")
    writes[settings] = before
dialogs = java/'org/telegram/ui/DialogsActivity.java'
check_destination(dialogs)
if not dialogs.is_file():
    raise SystemExit("Missing the pinned DialogsActivity.java. Complete the UI checkout first.")
original = git("show","HEAD:"+str(dialogs.relative_to(repo)))
anchor = b'        io.add(isCurrentThemeDark ? R.drawable.menu_day_mode_24 : R.drawable.menu_night_mode_24,'
if original.count(anchor)!=1 or original.count(b'private void showItemOptions()')!=1:
    raise SystemExit("Ambiguous main chat menu. Check the pinned upstream revision.")
menu = original.replace(anchor, b'        // Illgram: main chat menu only.\n'
                         b'        if (!onlySelect) IllgramMenuActivity.prepend(this, io, isCurrentThemeDark);\n'+anchor)
if a.without_widgets:
    if current != alternative:
        raise SystemExit("The reduced variant requires Mercurygram.")
    import sys
    sys.path.insert(0, str(root / "scripts"))
    import prompt_overlay
    pages = prompt_overlay.prepare(repo, menu, update=a.update_overlay)
else:
    if dialogs.read_bytes() not in (original, menu):
        raise SystemExit("Local edits found in DialogsActivity. Keep them and use a clean checkout.")
    pages = {dialogs: menu}
writes.update(pages)
host='hosts/mercurygram' if current==alternative else 'hosts/official'
for sub in ('core','android','integration',host):
    folder=root/sub/'src'
    for f in folder.rglob("*.java"):
        dest=java/f.relative_to(folder)
        writes[dest]=f.read_bytes()
for lib in ('netgram','tg-digest'):
    writes[main/'assets/fluxgram'/lib/'LICENSE']=(root/'third_party'/lib/'LICENSE').read_bytes()
if a.without_widgets:
    import hashlib
    from host_notices import verified_notices
    for name, buf in verified_notices().items():
        writes[main / name] = buf
    source_name = "isoparser-1.0.6.src.zip"
    source_archive = (root/"third_party"/"isoparser"/source_name).read_bytes()
    if hashlib.sha256(source_archive).hexdigest() != "ea8acc906cc5db7442faee7a2013ade3c928bfd8b4d8bf6b05ec1a9f51152f40":
        raise SystemExit("Unexpected MP4 sources")
    writes[repo/"TMessagesProj_Modules"/"fluxmp4"/source_name] = source_archive
    for lib, names in (("isoparser", ("LICENSE", "NOTICE", "LICENSE-h264-MIT")),
                       ("maplibre", ("LICENSE.md",))):
        for name in names:
            raw = (root/"third_party"/lib/name).read_bytes()
            # Text-only Git patches carry a single LF terminator. The source archive keeps originals.
            writes[main/"assets/fluxgram"/lib/name] = raw.replace(b"\r\n", b"\n").rstrip(b"\n") + b"\n"
for p,data in writes.items():
    check_destination(p)
    if p in pages and data != pages[p]:
        raise SystemExit("The integration source shadows a protected host page.")
    if p not in pages and p != settings and p.exists() and p.read_bytes()!=data and not a.update_overlay:
        raise SystemExit("Existing file conflicts: "+str(p))
if a.without_widgets:
    import mg_layers
    check_patch_paths(mg_layers.LAYERS / (name + ".patch") for name in mg_layers.BASE + mg_layers.CORE)
    mg_layers.install_core(repo, menu=menu, update=a.update_overlay)
elif current == alternative:
    brand = root / "hosts/mercurygram/branding.patch"
    policy = root / "hosts/mercurygram/privacy.patch"
    check_patch_paths((brand, policy))
    brand_ok = subprocess.run(["git","-C",str(repo),"apply","-R","--check",str(brand)],
                              stdout=subprocess.PIPE,stderr=subprocess.PIPE).returncode == 0
    if not brand_ok:
        git("apply","--whitespace=error-all","--check",str(brand))
    probe = subprocess.run(["git","-C",str(repo),"apply","-R","--check",str(policy)],
                           stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if probe.returncode:
        paths = [line.split("\t")[-1] for line in git("apply","--numstat",str(policy)).decode().splitlines()]
        for name in paths:
            if (repo/name).read_bytes() != git("show","HEAD:"+name):
                raise SystemExit("Privacy patch conflicts with existing edits: "+name)
        git("apply","--whitespace=error-all","--check",str(policy))
        git("apply","--whitespace=error-all",str(policy))
    subprocess.run(["python3",str(root/"scripts/verify-privacy.py"),str(repo),"--installed"],check=True)
    if not brand_ok:
        git("apply","--whitespace=error-all",str(brand))
    git("apply","--whitespace=error-all","-R","--check",str(brand))
for p,data in writes.items():
    check_destination(p)
    p.parent.mkdir(exist_ok=True,parents=True)
    if not p.exists() or p.read_bytes()!=data: p.write_bytes(data)
if a.without_widgets:
    subprocess.run(["python3",str(root/"scripts/verify-privacy.py"),str(repo),"--installed","--without-widgets"],check=True)
print("Installed",len(writes),"files into",repo,"at",current)
