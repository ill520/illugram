#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Read only public method identifiers and the observed lazy-parse calls from the release."""
from hashlib import sha256
from pathlib import Path
import os
import re
import subprocess
import sys
import zipfile

BINARY = "3d7912f831364448fa1e5ba295edda94b4f33dd2cd54f1e8ad77027bb9f7313b"
METHODS = "3e4267a2ded8db017da1d81763da575b1f9f688103723ae625e67b4b257c2062"


def method_list(jar):
    if sha256(jar.read_bytes()).hexdigest() != BINARY:
        raise ValueError("Expected Maven Central isoparser 1.0.6")
    with zipfile.ZipFile(jar) as z:
        names = sorted(n[:-6].replace("/", ".") for n in z.namelist()
                       if n.endswith(".class") and b"org/aspectj/" in z.read(n)
                       and not n.endswith("RequiresParseDetailAspect.class"))
    if len(names) != 115:
        raise ValueError("Unexpected application class count")
    result = subprocess.run(["javap", "-J-XX:TieredStopAtLevel=1", "-J-XX:ActiveProcessorCount=1",
                             "-J-Duser.language=en", "-c", "-s", "-p", "-classpath", str(jar), *names],
                            stdout=subprocess.PIPE, encoding="utf-8", check=True)
    triggers = []
    owner = method = descriptor = None
    for line in result.stdout.splitlines():
        if hit := re.search(r"^public [^{]*?\bclass ([\w.$]+)", line):
            owner = hit.group(1).replace(".", "/")
            method = descriptor = None
        elif line.startswith("  ") and not line.startswith("   "):
            m = re.search(r" ([\w$]+)\(", line)
            method = m[1] if m and line.startswith("  public ") else None
            descriptor = None
        elif line.startswith("    descriptor: "):
            descriptor = line.split(": ", 1)[1]
        elif "invokevirtual" in line and "RequiresParseDetailAspect.before:" in line:
            if not (owner and method and descriptor):
                raise ValueError("Undecodable public entry: " + line)
            triggers.append(f"{owner}#{method}{descriptor}\n")
    data = "".join(sorted(triggers)).encode("ascii")
    if len(set(triggers)) != 820 or sha256(data).hexdigest() != METHODS:
        raise ValueError(f"Unexpected entry list: {len(triggers)}, {sha256(data).hexdigest()}")
    return data


if __name__ == "__main__":
    data = method_list(Path(sys.argv[1]))
    Path(sys.argv[2]).write_bytes(data)
    print("PASS 820 distinct lazy-parse method descriptors in 115 classes", sha256(data).hexdigest())
