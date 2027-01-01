# SPDX-License-Identifier: GPL-2.0-or-later
"""只使用合成清单、类名与内存声明，不需要 SDK 或真实安装包。"""
import hashlib
import os
from pathlib import Path
import runpy
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
import zipfile

SOURCE = Path(os.environ.get("ILLGRAM_SOURCE_ROOT", Path(__file__).resolve().parents[2]))
NOTICES = runpy.run_path(str(SOURCE / "scripts/host_notices.py"))
WIDGET = runpy.run_path(str(SOURCE / "scripts/verify-nowidget.py"))
MEDIA = runpy.run_path(str(SOURCE / "scripts/verify-media.py"))
A = WIDGET["ANDROID"]


class HostEvidenceTest(unittest.TestCase):
    def test_notice_digest_belongs_to_checked_bytes(self):
        notices = {"assets/fluxgram/notices/test.txt": b"example"}
        verify = NOTICES["verify"]
        with tempfile.TemporaryDirectory() as folder, \
                patch.dict(verify.__globals__, verified_notices=lambda: notices):
            apk = Path(folder) / "sample.apk"
            self.assertNotIn("apk_sha256", verify(None))
            for payload in (b"first", b"second"):
                with zipfile.ZipFile(apk, "w") as archive:
                    for name, data in notices.items():
                        archive.writestr(name, data)
                    archive.writestr("marker", payload)
                report = verify(None, apk)
                self.assertEqual(report.get("apk_sha256"), hashlib.sha256(apk.read_bytes()).hexdigest())

    def test_notice_input_changed_while_open(self):
        name = "assets/fluxgram/notices/test.txt"
        verify = NOTICES["verify"]
        original_read = zipfile.ZipFile.read
        with tempfile.TemporaryDirectory() as folder, \
                patch.dict(verify.__globals__, verified_notices=lambda: {name: b"example"}):
            apk = Path(folder) / "sample.apk"
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr(name, b"example")

            def read_then_append(archive, member):
                result = original_read(archive, member)
                with apk.open("ab") as stream:
                    stream.write(b"changed")
                return result

            with patch.object(zipfile.ZipFile, "read", read_then_append):
                with self.assertRaisesRegex(ValueError, "APK changed"):
                    verify(None, apk)

    def test_required_media_without_optional_classes(self):
        classes = {"com.coremedia.iso.IsoFile", "com.googlecode.mp4parser.AbstractBox",
                   "com.googlecode.mp4parser.authoring.container.mp4.MovieCreator",
                   "com.googlecode.mp4parser.authoring.tracks.H264TrackImpl"}
        MEDIA["check_classes"](classes)
        for name in sorted(classes):
            with self.subTest(missing=name), self.assertRaises(SystemExit):
                MEDIA["check_classes"](classes - {name})

    def manifest(self):
        root = ET.Element("manifest")
        app = ET.SubElement(root, "application")
        launcher = ET.SubElement(app, "activity", {A + "name": WIDGET["LAUNCH"]})
        intent = ET.SubElement(launcher, "intent-filter")
        ET.SubElement(intent, "action", {A + "name": "android.intent.action.MAIN"})
        ET.SubElement(intent, "category", {A + "name": "android.intent.category.LAUNCHER"})
        for kind, name in sorted(WIDGET["DESKTOP"]):
            node = ET.SubElement(app, kind, {A + "name": name})
            if kind == "service":
                continue
            if kind == "receiver":
                ET.SubElement(node, "meta-data", {A + "name": "android.appwidget.provider",
                                                 A + "resource": "@xml/provider"})
            action = "UPDATE" if kind == "receiver" else "CONFIGURE"
            ET.SubElement(ET.SubElement(node, "intent-filter"), "action",
                          {A + "name": "android.appwidget.action.APPWIDGET_" + action})
        return root

    def errors(self, root):
        errors = []
        WIDGET["manifest_checks"](root, "example.client", errors, "APK manifest")
        return errors

    def test_optional_split_metadata_is_allowed(self):
        root = self.manifest()
        self.assertEqual(self.errors(root), [])
        root.set(A + "isSplitRequired", "(type 0x12)0x0")
        root.set(A + "splitTypes", "base__abi")
        ET.SubElement(root.find("application"), "meta-data", {
            A + "name": "com.android.vending.splits.required", A + "value": "false"})
        self.assertEqual(self.errors(root), [])

    def test_split_or_required_dependency_rejected(self):
        for key, value in (("split", "config.xxhdpi"), (A + "split", "config.fr"),
                           (A + "isSplitRequired", "(type 0x12)0xffffffff"),
                           (A + "isSplitRequired", "true"), (A + "requiredSplitTypes", "base__abi")):
            with self.subTest(attribute=key, value=value):
                root = self.manifest()
                root.set(key, value)
                self.assertTrue(self.errors(root))
        root = self.manifest()
        ET.SubElement(root, "uses-split", {A + "name": "feature"})
        self.assertTrue(self.errors(root))

    def test_required_store_splits_rejected(self):
        root = self.manifest()
        ET.SubElement(root.find("application"), "meta-data", {
            A + "name": "com.android.vending.splits.required", A + "value": "(type 0x12)0x1"})
        self.assertTrue(self.errors(root))


if __name__ == "__main__":
    unittest.main()
