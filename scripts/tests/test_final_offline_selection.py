# SPDX-License-Identifier: GPL-2.0-or-later
"""Use only synthetic ZIPs, the checked-in license text and a fake SDK."""
import contextlib
import io
import os
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

ROOT = Path(__file__).resolve().parents[2]


class ArtifactSelection(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name).resolve()
        self.apk = self.folder / "自选 包.apk"
        self.env = {"ANDROID_HOME":str(self.folder), "FLUXGRAM_PREVIEW_APK":str(self.apk),
                    "FLUXGRAM_DIAGNOSTICS_APK":str(self.apk)}
        with zipfile.ZipFile(self.apk, "x") as archive:
            archive.writestr("classes.dex", b"fixture only")
            for n,p in (("netgram","third_party/netgram/LICENSE"),
                        ("tg-digest","third_party/tg-digest/LICENSE"), ("GPL-2","LICENSE")):
                archive.writestr("assets/licenses/"+n+".txt", (ROOT/p).read_bytes())
        self.called = []
        self.replace = False

    def tool(self, argv, **kwargs):
        self.called.append(argv)
        if str(self.apk) not in [str(s) for s in argv]:
            raise AssertionError("wrong artifact")
        binary = Path(argv[0]).name
        if self.diag:
            raise SystemExit("diagnostics selected")
        if binary == "aapt" and "permissions" in argv:
            value = "package: org.fluxgram.preview"
        elif binary == "aapt":
            value = '''  E: activity (line=2)
    A: android:name(1)=".MainActivity"
    A: android:exported(2)=(type 0x12)0xffffffff
  E: service (line=3)
    A: android:name(1)=".SampleToolService"
    A: android:process(3)=":sample_tool"
    A: android:exported(4)=(type 0x12)0x0
    A: android:isolatedProcess(5)=(type 0x12)0xffffffff
    A: android:stopWithTask(6)=(type 0x12)0xffffffff
'''
        elif binary == "dexdump":
            if self.replace:
                self.apk.write_bytes(b"other artifact")
            names = ("ui/ExportReader ui/LocalArchive core/Guard core/InboxReview core/BatchMarks "
                     "core/DayBrief ui/ArchiveRepeats ui/ReplyTemplates ui/Board preview/MainActivity "
                     "preview/AgentConsole preview/AgentSession preview/PrivateVault preview/ModelProfile "
                     "preview/ModelPanel preview/ProxyPanel preview/ProxyCatalog preview/OfflineModelProvider "
                     "preview/PluginPanel preview/SampleToolService preview/LocalTool")
            value = "\n".join("Class descriptor : 'Lorg/fluxgram/"+s+";'" for s in names.split())
        else:
            value = "ok"
        return subprocess.CompletedProcess(argv,0,stdout=value)

    def inspect(self, *args, diag=False):
        self.diag = diag
        file = ROOT/"scripts"/("check-diagnostics.py" if diag else "check-offline.py")
        with patch.dict(os.environ, self.env, clear=True), patch.object(sys, "argv", [str(file), *args]), \
                patch.object(subprocess, "run", side_effect=self.tool), contextlib.redirect_stdout(io.StringIO()):
            runpy.run_path(str(file), run_name="__main__")

    def test_env_selects_the_built_offline_package(self):
        self.inspect()
        self.assertEqual(len(self.called),5)

    def test_explicit_path_wins(self):
        self.env["FLUXGRAM_PREVIEW_APK"]=str(self.folder/"missing.apk")
        self.inspect(str(self.apk))

    def test_replacement_during_review_is_rejected(self):
        self.replace = True
        with self.assertRaisesRegex(SystemExit,"changed"):
            self.inspect(str(self.apk))

    def test_surplus_arguments_never_start_tools(self):
        with self.assertRaisesRegex(SystemExit,"usage"):
            self.inspect(str(self.apk),"extra")
        self.assertFalse(self.called)

    def test_missing_package_is_reported_without_stack_or_tool(self):
        with self.assertRaisesRegex(SystemExit,"not found"):
            self.inspect(str(self.folder/"missing.apk"))
        self.assertFalse(self.called)

    def test_diagnostics_no_arg_honors_the_build_destination(self):
        with self.assertRaisesRegex(SystemExit,"diagnostics selected"):
            self.inspect(diag=True)

    def test_diagnostics_explicit_path_wins(self):
        self.env["FLUXGRAM_DIAGNOSTICS_APK"]=str(self.folder/"missing.apk")
        with self.assertRaisesRegex(SystemExit,"diagnostics selected"):
            self.inspect(str(self.apk),diag=True)


if __name__ == "__main__":
    unittest.main()
