#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Check the Android MP4 source module and map credits against the compiled module or APK."""
import argparse
from pathlib import Path
import hashlib
import json
import runpy
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
ISO = ROOT / "third_party/isoparser"
SOURCE = ISO / "isoparser-1.0.6.src.zip"
ISO_SHA = "ea8acc906cc5db7442faee7a2013ade3c928bfd8b4d8bf6b05ec1a9f51152f40"
RESOURCES = ("isoparser-default.properties", "version.txt")
ISO_REQUIRED = {"com.coremedia.iso.IsoFile", "com.googlecode.mp4parser.AbstractBox",
                "com.googlecode.mp4parser.authoring.container.mp4.MovieCreator",
                "com.googlecode.mp4parser.authoring.tracks.H264TrackImpl"}
BLOCKED = ("org.aspectj.", "com.googlecode.mp4parser.RequiresParseDetailAspect",
           "it.belloworld.mercurygram.map.MgMapSnapshot")


def need(value, reason):
    if not value:
        raise SystemExit("FAIL " + reason)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def expected_notices():
    return {f"assets/fluxgram/{f.parent.name}/{f.name}":
            f.read_bytes().replace(b"\r\n", b"\n").rstrip(b"\n") + b"\n"
            for f in [ISO / "LICENSE", ISO / "NOTICE", ISO / "LICENSE-h264-MIT",
                      ROOT / "third_party/maplibre/LICENSE.md"]}


def check_classes(names):
    need(ISO_REQUIRED <= names, "missing ISO parsing classes")
    bad = sorted(n for n in names if n.startswith(BLOCKED))
    need(not bad, "forbidden classes " + str(bad[:3]))


def inspect(jar, apk=None):
    need(digest(SOURCE.read_bytes()) == ISO_SHA, "source ZIP changed")
    with zipfile.ZipFile(SOURCE) as src, zipfile.ZipFile(jar) as compiled:
        need(all(p.endswith(".java") or p.startswith(("resources/", "licenses/"))
                 for p in src.namelist()), "unexpected input in source ZIP")
        sources = {p[5:-5].replace("/", ".") for p in src.namelist() if p.startswith("java/")}
        entries = [p for p in compiled.namelist() if p.endswith(".class")]
        classes = {p[:-6].replace("/", ".") for p in entries}
        check_classes(classes)
        need(len(entries) == len(classes) and len(classes) == 431, "unexpected class count")
        for name in entries:
            data = compiled.read(name)
            need(b"org/aspectj/" not in data and b"RequiresParseDetailAspect" not in data,
                 "woven call in " + name)
        resources = {k: src.read("resources/" + k) for k in RESOURCES}
        for key, value in resources.items():
            need(compiled.read(key) == value, "jar resource mismatch " + key)
        report = dict(iso_source_sha256=ISO_SHA, java_sources=len(sources),
                      jar_sha256=digest(jar.read_bytes()), jar_classes=len(classes),
                      embedded_resources={k: digest(v) for k, v in resources.items()})
    if apk:
        dex_classes = runpy.run_path(str(ROOT / "scripts/audit-apk.py"))["dex_classes"]
        with zipfile.ZipFile(apk) as z:
            names = set()
            for p in z.namelist():
                if p.endswith(".dex"):
                    names.update(dex_classes(z.read(p)))
            check_classes(names)
            need("org.maplibre.android.maps.MapLibreMap" in names, "map classes missing")
            need("org.telegram.messenger.MapLibreMapsProvider" in names, "map bridge absent")
            map_path = "lib/arm64-v8a/libmaplibre.so"
            need(map_path in z.namelist(), "map ELF absent")
            notices = expected_notices()
            for key, value in {**resources, **notices}.items():
                need(z.read(key) == value, "APK resource or license mismatch " + key)
            report.update(apk_sha256=digest(apk.read_bytes()), map_elf_sha256=digest(z.read(map_path)),
                          jar_classes_in_dex=len(classes & names),
                          map_dex_classes=sum(n.startswith("org.maplibre.") for n in names),
                          excluded_class_prefixes=list(BLOCKED),
                          licenses={k: digest(v) for k, v in notices.items()})
        sdk = runpy.run_path(str(Path(__file__).with_name("android_tools.py")))["select_tools"]()
        manifest = subprocess.check_output([str(sdk / "aapt"), "dump", "xmltree", str(apk),
                                            "AndroidManifest.xml"], text=True)
        need("android.hardware.vulkan." not in manifest, "unexpected Vulkan feature declaration")
        report["vulkan_feature_declared"] = False
    return report


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("jar", type=Path)
    p.add_argument("--apk", type=Path)
    opts = p.parse_args()
    print(json.dumps(inspect(opts.jar, opts.apk), indent=2, sort_keys=True))
