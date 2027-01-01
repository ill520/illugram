# SPDX-License-Identifier: GPL-2.0-or-later
"""真实的离线审查和清单脚本，配合不可安装的合成 ZIP 和本地 SDK 命令替身。"""
from hashlib import sha256
import json
import os
from pathlib import Path
import runpy
import struct
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile


ROOT = Path(os.environ.get("ILLGRAM_SOURCE_ROOT") or Path(__file__).resolve().parents[2])
MANIFEST = ET.parse(ROOT / "preview/AndroidManifest.xml").getroot()
ANDROID = "{http://schemas.android.com/apk/res/android}"
CODE, VERSION = (MANIFEST.attrib[ANDROID + key] for key in ("versionCode", "versionName"))
CLASSES = (
    "core/Guard core/Inbox core/InboxReview core/BatchMarks core/DayBrief "
    "ui/Board ui/ExportReader ui/LocalArchive ui/ArchiveRepeats ui/ReplyTemplates "
    "preview/MainActivity preview/AgentConsole preview/AgentSession preview/PrivateVault "
    "preview/ModelProfile preview/ModelPanel preview/ProxyPanel preview/ProxyCatalog "
    "preview/OfflineModelProvider preview/PluginPanel preview/SampleToolService preview/LocalTool"
).split()

TREE = """  E: activity (fixture)
    A: android:name(x)=".MainActivity"
    A: android:exported(x)=(type 0x12)0xffffffff
  E: service (fixture)
    A: android:name(x)=".SampleToolService"
    A: android:process(x)=":sample_tool"
    A: android:exported(x)=(type 0x12)0x0
    A: android:isolatedProcess(x)=(type 0x12)0xffffffff
    A: android:stopWithTask(x)=(type 0x12)0xffffffff
"""


def class_index():
    # 只写审查器需要的描述符索引，不含可执行字节码。
    size = len(CLASSES)
    strings, types, records = 112, 112 + 4 * size, 112 + 8 * size
    data = bytearray(records + 32 * size)
    data[:8] = b"dex\n035\0"
    struct.pack_into("<4I", data, 56, size, strings, size, types)
    struct.pack_into("<II", data, 96, size, records)
    for i, item in enumerate(CLASSES):
        name = f"Lorg/fluxgram/{item};".encode()
        struct.pack_into("<I", data, strings + 4 * i, len(data))
        struct.pack_into("<I", data, types + 4 * i, i)
        struct.pack_into("<I", data, records + 32 * i, i)
        data.extend(bytes([len(name)]) + name + b"\0")
    return data


class OfflineInventoryChain(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="离线 清单 ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.apk = self.root / "自选 路径.apk"
        self.reports = self.root / "reports"
        self.reports.mkdir()
        tools = self.root / "sdk/build-tools/35.0.0"
        tools.mkdir(parents=True)
        names = "".join(f"Class descriptor : 'Lorg/fluxgram/{name};'\n" for name in CLASSES)
        for name, command in {
            "apksigner": "echo 'certificate SHA-256 digest: " + "0" * 64 + "'",
            "aapt": 'if [ "$2" = permissions ]; then echo "package: org.fluxgram.preview"; '
                    'elif [ "$2" = badging ]; then echo "package: name=\'org.fluxgram.preview\' '
                    'versionCode=\'$CODE\' versionName=\'$VERSION\'"; '
                    'else cat <<\\EOF\n' + TREE + 'EOF\nfi',
            "zipalign": "exit 0",
            "dexdump": "cat <<\\EOF\n" + names + "EOF",
        }.items():
            file = tools / name
            file.write_text("#!/bin/sh\nset -eu\n" + command + "\n")
            file.chmod(0o700)

    def run_review(self, extra=False, code=CODE, version=VERSION):
        with zipfile.ZipFile(self.apk, "x") as archive:
            archive.writestr("classes.dex", class_index())
            archive.writestr("assets/licenses/GPL-2.txt", (ROOT / "LICENSE").read_bytes())
            for lib in ("netgram", "tg-digest"):
                notice = (ROOT / "third_party" / lib / "LICENSE").read_bytes()
                archive.writestr(f"assets/licenses/{lib}.txt", notice)
            if extra:
                archive.writestr("extra.aar", b"test")
        self.env = dict(PATH=os.environ["PATH"], PYTHONDONTWRITEBYTECODE="1", PYTHONUTF8="1",
                        ANDROID_HOME=str(self.root / "sdk"), HOME=str(self.root), CODE=code, VERSION=version)
        return subprocess.run([sys.executable, "-B", ROOT / "scripts/offline-review.py",
                               self.apk, self.reports], cwd=self.root, env=self.env,
                              timeout=15, text=True, capture_output=True)

    def test_real_scripts_share_the_same_artifact(self):
        result = self.run_review()
        self.assertEqual(result.returncode, 0, result.stderr)
        sha = sha256(self.apk.read_bytes()).hexdigest()
        self.assertIn(sha, result.stdout)
        audit = json.loads((self.reports / "offline-audit.json").read_bytes())
        self.assertEqual((audit["apk"], audit["sha256"], audit["errors"]), (self.apk.name, sha, []))
        bom = (self.reports / "Fluxgram-offline.cdx.json").read_bytes()
        self.assertEqual(bom, (self.reports / "repeat.cdx.json").read_bytes())
        self.assertEqual(json.loads(bom)["metadata"]["component"]["hashes"],
                         [{"alg": "SHA-256", "content": sha}])
        self.assertEqual(json.loads(bom)["metadata"]["component"]["version"], VERSION)
        self.assertEqual((audit["version_code"], audit["version_name"]), (CODE, VERSION))
        self.assertNotIn(str(self.root).encode(), bom)

    def test_audit_failure_produces_no_new_inventory(self):
        result = self.run_review(extra=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("audit-apk.py", result.stderr)
        self.assertNotIn("两次清单一致", result.stdout)
        self.assertFalse(list(self.reports.glob("*.cdx.json")))

    def test_local_checkouts_anonymized_and_kept_distinct(self):
        self.assertEqual(self.run_review().returncode, 0)
        cmd = [sys.executable, "-B", ROOT / "scripts/audit-apk.py", self.apk]
        for parent in ("one", "two"):
            repo = self.root / parent / "private-name"
            for module in ("TMessagesProj", "TMessagesProj_App"):
                (repo / module).mkdir(parents=True)
                (repo / module / "build.gradle").write_text(f'api "example:{parent}:1"')
            cmd.extend(["--source", repo])
        result = subprocess.run(cmd, env=self.env, cwd=self.root, text=True, capture_output=True, timeout=10)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn(str(self.root), result.stdout)
        self.assertNotIn("private-name", result.stdout)
        declarations = json.loads(result.stdout)["direct_declarations"]
        self.assertEqual(len(declarations), 2)
        self.assertEqual({v[0]["coordinate"] for v in declarations.values()}, {"example:one:1", "example:two:1"})

    def test_package_version_name_mismatch(self):
        result = self.run_review(version=VERSION + "-other")
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(list(self.reports.glob("*.cdx.json")))

    def test_package_version_code_mismatch(self):
        result = self.run_review(code=str(int(CODE) + 1))
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(list(self.reports.glob("*.cdx.json")))

    def test_legacy_report_never_infers_version_from_local_manifest(self):
        self.assertEqual(self.run_review().returncode, 0)
        inventory = runpy.run_path(str(ROOT / "scripts/sbom.py"))["inventory"]
        report = json.loads((self.reports / "offline-audit.json").read_bytes())
        report.pop("version_name", None)
        with self.assertRaises(ValueError):
            inventory(self.apk, report)
        report.pop("version_code", None)
        bom = inventory(self.apk, report)
        self.assertNotIn("version", bom["metadata"]["component"])
        for component in bom["components"]:
            self.assertIn({"name": "fluxgram:source-binding", "value": "local-source-unverified"},
                          component["properties"])

    def test_source_bundles_include_review_helpers(self):
        sources = runpy.run_path(str(ROOT / "scripts/source-zip.py"))["sources"]
        for flavor in ("project", "offline", "tdlib"):
            files = sources(flavor)
            for script in ("offline-review", "check-offline", "audit-apk", "android_tools", "sbom"):
                self.assertIn(f"scripts/{script}.py", files)
            if flavor == "project":
                self.assertIn("scripts/finalize-candidate.py", files)


if __name__ == "__main__":
    unittest.main()
