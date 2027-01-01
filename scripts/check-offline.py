#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Verify package boundaries of the offline build. Requires Android SDK build-tools."""
from pathlib import Path
import hashlib, os, re, subprocess, sys, zipfile, zlib

home = Path(__file__).resolve().parents[1]


def require(test, message):
    if not test:
        raise SystemExit("FAIL " + message)


def run(*args):
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    require(sdk, "set ANDROID_HOME to the Android SDK directory")
    tool = Path(sdk)/"build-tools"/os.environ.get("BUILD_TOOLS","35.0.0")/args[0]
    try:
        return subprocess.run([tool,*args[1:]],check=True,capture_output=True,
                              text=True,encoding="utf-8",timeout=30).stdout
    except (OSError, subprocess.SubprocessError, UnicodeError):
        raise SystemExit("FAIL "+args[0]+" verification failed, check SDK, JDK and APK") from None


def main():
    require(len(sys.argv) <= 2, "usage: python3 scripts/check-offline.py [APK]")
    # build-preview.sh runs from the project root. An explicit CLI path is relative to the caller.
    configured = os.environ.get("FLUXGRAM_PREVIEW_APK") or "build/Fluxgram-offline.apk"
    apk = Path(sys.argv[1]) if len(sys.argv)==2 else home/configured
    require(apk.is_file(), "offline APK not found")
    before = hashlib.sha256(apk.read_bytes()).hexdigest()
    print(run("apksigner","verify","--verbose",str(apk)).strip())
    run("zipalign","-c","4",str(apk))
    perms=run("aapt","dump","permissions",str(apk)).strip()
    require(perms=="package: org.fluxgram.preview","unexpected package or permission declarations")
    print(perms)
    tree=run("aapt","dump","xmltree",str(apk),"AndroidManifest.xml")
    activities=re.findall(r"(?m)^ +E: activity [^\n]*\n((?: +A: [^\n]*\n)+)",tree)
    require(len(activities)==1 and 'android:name' in activities[0]
            and re.search(r'android:name\([^)]+\)="(?:org\.fluxgram\.preview)?\.MainActivity"',activities[0])
            and re.search(r'android:exported\([^)]+\)=\(type 0x12\)0xffffffff',activities[0]),
            "expected only the exported offline MainActivity")
    print("PASS single exported offline activity")
    services=re.findall(r"(?m)^ +E: service [^\n]*\n((?: +A: [^\n]*\n)+)",tree)
    require(len(services)==1 and not re.search(r"(?m)^ +E: (provider|receiver|activity-alias) ",tree),
            "unexpected service or extra entry point")
    svc=services[0]
    for attr,val in (("name",'".SampleToolService"'), ("process",'":sample_tool"'),
                     ("exported","(type 0x12)0x0"), ("isolatedProcess","(type 0x12)0xffffffff"),
                     ("stopWithTask","(type 0x12)0xffffffff")):
        require(re.search(r"android:"+attr+r"\([^)]+\)="+re.escape(val)+r"(?:\s|$)",svc),
                "service policy mismatch: "+attr)
    print("PASS only the private isolated sample service is declared, stops with task")
    with zipfile.ZipFile(apk) as package:
        require(package.testzip() is None,"ZIP checksum")
        require([n for n in package.namelist() if n.endswith(".dex")]==["classes.dex"],"unexpected DEX")
        require(not any(n.endswith((".jar",".so",".keystore",".jks")) for n in package.namelist()),"embedded library or key")
        for name,source in [("netgram","third_party/netgram/LICENSE"),("tg-digest","third_party/tg-digest/LICENSE"),("GPL-2","LICENSE")]:
            require(package.read("assets/licenses/"+name+".txt")== (home/source).read_bytes(),"license "+name)
    names=re.findall(r"Class descriptor\s*:\s*'([^']+)'",run("dexdump","-f",str(apk)))
    require(names and all(n.startswith("Lorg/fluxgram/") for n in names),"definition outside org.fluxgram")
    for required in ("ui/ExportReader","ui/LocalArchive","core/Guard","core/InboxReview","core/BatchMarks",
                     "core/DayBrief","ui/ArchiveRepeats","ui/ReplyTemplates","ui/Board","preview/MainActivity",
                     "preview/AgentConsole","preview/AgentSession","preview/PrivateVault",
                     "preview/ModelProfile","preview/ModelPanel","preview/ProxyPanel","preview/ProxyCatalog",
                     "preview/OfflineModelProvider","preview/PluginPanel","preview/SampleToolService","preview/LocalTool"):
        require("Lorg/fluxgram/"+required+";" in names,"missing "+required)
    require(before==hashlib.sha256(apk.read_bytes()).hexdigest(),"APK changed during verification")
    print(f"PASS signed and aligned, {len(names)} local class definitions, zero requested permissions, no native libraries, licenses present")
    print(before, apk.name)


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, zipfile.BadZipFile, ValueError, KeyError, EOFError, zlib.error):
        raise SystemExit("FAIL cannot read APK or project licenses") from None
