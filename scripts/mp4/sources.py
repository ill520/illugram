#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Prepare the Android subset of the upstream Apache-2.0 isoparser source, excluding weaving and AWT."""
from hashlib import sha256
from pathlib import Path, PurePosixPath
import os
import re
import subprocess
import sys
import zipfile

SOURCE = "1274b55a0f5fecef78a2ea99f67c9241f6fe7658fa9dfa814f626c361d2fbce8"
PROPERTIES = "b0b05f8807819edb065a449d40d38fd3e41042eb3ea92416daca9cd9014b6b11"
METHODS = "3e4267a2ded8db017da1d81763da575b1f9f688103723ae625e67b4b257c2062"
SKIP = {"com/googlecode/mp4parser/RequiresParseDetailAspect.java",
        "com/googlecode/mp4parser/authoring/tracks/mjpeg/OneJpegPerIframe.java"}


def prepare(upstream, entries, target):
    if sha256(upstream.read_bytes()).hexdigest() != SOURCE:
        raise ValueError("Expected isoparser-1.0.6-sources.jar")
    if sha256(entries.read_bytes()).hexdigest() != METHODS:
        raise ValueError("Unexpected lazy method list")
    if target.exists():
        raise FileExistsError("Select an empty output path")
    sdk = Path(os.environ["ANDROID_HOME"]) / "platforms/android-35/android.jar"
    if not sdk.is_file():
        raise FileNotFoundError(sdk)
    src = target / "java"
    resources = target / "resources"
    resources.mkdir(parents=True)
    with zipfile.ZipFile(upstream) as z:
        members = {s for s in z.namelist() if s.endswith(".java")}
        if not SKIP <= members or len(members) != 341:
            raise ValueError("Expected upstream layout")
        for name in sorted(members - SKIP):
            path = PurePosixPath(name)
            if path.is_absolute() or ".." in path.parts or path.parts[0] != "com":
                raise ValueError(name)
            text = z.read(name).decode("utf-8")
            if "org.aspectj" in text:
                raise ValueError("Unexpected aspect dependency " + name)
            output = src / path
            output.parent.mkdir(parents=True, exist_ok=True)
            output.write_bytes(text.encode("utf-8"))
        data = z.read("isoparser-default.properties")
        if sha256(data).hexdigest() != PROPERTIES:
            raise ValueError("Missing default properties")
        (resources / "isoparser-default.properties").write_bytes(data)
        (resources / "version.txt").write_bytes(b"isoparser-1.0.6")
    cmd = ["java", "-XX:TieredStopAtLevel=1", "-XX:ActiveProcessorCount=1",
           str(Path(__file__).with_name("InlineDetails.java")), str(src), str(entries), str(sdk)]
    subprocess.run(cmd, check=True)
    print("PASS 339 Android Java source files, 2 Java resources, 0 aspect dependencies")


if __name__ == "__main__":
    prepare(*map(Path, sys.argv[1:]))
