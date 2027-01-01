# SPDX-License-Identifier: GPL-2.0-or-later
"""Offline guards against testing a stale, diagnostic or unsafe Android package."""
from importlib.util import module_from_spec, spec_from_file_location
from pathlib import Path
import unittest
from unittest.mock import patch
import hashlib
import io
import tempfile
import xml.etree.ElementTree as ET
import zipfile

spec = spec_from_file_location("device_client", Path(__file__).parents[1] / "verify-device-client.py")
client = module_from_spec(spec)
spec.loader.exec_module(client)

BADGE = "package: name='org.illugram.client.beta' versionCode='1'\napplication-label:'illugram'\n"
MARKER = """    E: meta-data (line=12)
      A: android:name(0x01010003)="org.fluxgram.client.ISOLATED_TEST" (Raw: "org.fluxgram.client.ISOLATED_TEST")
      A: android:value(0x01010024)=(type 0x12)0xffffffff
"""
TREE = f"""E: manifest
  E: application (line=11)
    A: android:allowBackup(0x01010280)=(type 0x12)0x0
    A: android:restoreAnyVersion(0x010102ba)=(type 0x12)0x0
    A: android:usesCleartextTraffic=(type 0x12)0x0
    A: android:fullBackupContent=(type 0x12)0x0
    A: android:networkSecurityConfig=@0x7f010001
    A: android:dataExtractionRules=@0x7f010002
{MARKER}    E: activity-alias
      A: android:name="org.telegram.messenger.DefaultIcon"
      A: android:targetActivity="org.telegram.ui.LaunchActivity"
"""


POLICY_TABLE = """config (default):
  resource 0x7f010001 {pkg}:xml/illgram_network_security: t=0x03
    (string8) "res/a.xml"
  resource 0x7f010002 {pkg}:xml/illgram_data_extraction: t=0x03
    (string8) "res/b.xml"
"""
NETWORK = """E: network-security-config
  E: base-config
    A: cleartextTrafficPermitted=(type 0x12)0x0
"""
EXCLUDES = "".join(f'    E: exclude\n      A: domain="{domain}"\n      A: path="."\n'
                   for domain in ("root", "file", "database", "sharedpref", "external", "device_root",
                                  "device_file", "device_database", "device_sharedpref"))
EXTRACTION = "E: data-extraction-rules\n  E: cloud-backup\n" + EXCLUDES + "  E: device-transfer\n" + EXCLUDES


class DeviceValidationTest(unittest.TestCase):
    def test_overlay_declares_isolated_test_and_disables_restore(self):
        android = "{http://schemas.android.com/apk/res/android}"
        tools = "{http://schemas.android.com/tools}"
        app = ET.parse(Path(__file__).parents[1] / "device-test/AndroidManifest.xml").find("application")
        self.assertEqual(app.get(android + "allowBackup"), "false")
        self.assertEqual(app.get(android + "restoreAnyVersion"), "false")
        self.assertIsNone(app.get(android + "backupAgent"))
        self.assertIn("android:backupAgent", app.get(tools + "remove", "").split(","))
        self.assertEqual([item.get(android + "value") for item in app.findall("meta-data")
                          if item.get(android + "name") == "org.fluxgram.client.ISOLATED_TEST"], ["true"])

    def test_release_overlay_differs_only_by_marker(self):
        folder = Path(__file__).parents[1] / "device-test"
        test = (folder / "AndroidManifest.xml").read_text().splitlines()
        release = (folder / "AndroidManifest-release.xml").read_text().splitlines()
        self.assertEqual([line for line in test if line not in release],
                         ['        <meta-data android:name="org.fluxgram.client.ISOLATED_TEST" android:value="true"/>'])
        self.assertEqual(release, [line for line in test if "ISOLATED_TEST" not in line])

    def test_release_package_rejects_test_identity_and_marker(self):
        badge, tree = BADGE.replace(".beta", ""), TREE.replace(MARKER, "")
        client.check_manifest(tree, badge, release=True)
        for bad_tree, bad_badge in ((TREE, badge), (tree, BADGE),
                                    (TREE.replace("0xffffffff", "0x0"), badge)):
            with self.subTest(bad_badge), self.assertRaises(ValueError):
                client.check_manifest(bad_tree, bad_badge, release=True)
        with self.assertRaises(ValueError):
            client.check_manifest(tree, badge, release=False)

    def test_marker_must_be_one_typed_true_on_application(self):
        for marker in ("", MARKER * 2, MARKER.replace("ISOLATED_TEST", "ISOLATED_TEST_OTHER"),
                       MARKER.replace("0xffffffff", "0x0"),
                       MARKER.replace("(type 0x12)0xffffffff", '"true"'),
                       MARKER.replace("android:value", "android:resource"),
                       MARKER + '      A: android:resource=@0x7f010000\n',
                       MARKER.replace("      A: android:value", "    E: meta-data\n      A: android:value"),
                       "    E: activity\n" + "".join("  " + line for line in MARKER.splitlines(True))):
            with self.subTest(marker=marker), self.assertRaises(ValueError):
                client.check_manifest(TREE.replace(MARKER, marker), BADGE)

    def test_old_map_permission_is_rejected_in_all_variants(self):
        for tag in ("permission", "uses-permission", "uses-permission-sdk-23", "uses-permission-sdk-m"):
            prefix = f'  E: {tag} (line=2)\n    A: android:name(0x01010003)='
            for package in (client.PACKAGE, "old.example"):
                name = package + ".permission.MAPS_RECEIVE"
                node = prefix + f'"{name}" (Raw: "{name}")\n'
                with self.subTest(tag=tag, package=package), self.assertRaisesRegex(ValueError, "地图权限"):
                    client.check_storage_transport(TREE + node)
            client.check_storage_transport(TREE + prefix + '"org.example.permission.MAPS_RECEIVE_NEW"\n')

    def test_storage_transport_does_not_require_device_marker(self):
        ordinary = TREE.replace(MARKER, "")
        client.check_storage_transport(ordinary)
        with self.assertRaisesRegex(ValueError, "隔离测试标记"):
            client.check_manifest(ordinary, BADGE)
        with self.assertRaisesRegex(ValueError, "备份代理"):
            client.check_storage_transport(TREE.replace(MARKER, '    A: android:backupAgent="old"\n'))

    def test_client_audit_checks_all_three_packages_without_touching_other_hosts(self):
        spec = spec_from_file_location("audit", Path(__file__).parents[1] / "audit-apk.py")
        audit = module_from_spec(spec)
        spec.loader.exec_module(audit)
        for suffix in ("", ".web", ".beta"):
            name = "org.illugram.client" + suffix
            with patch.object(audit.subprocess, "check_output",
                              side_effect=[value.encode() for value in
                                           (POLICY_TABLE.format(pkg=name), NETWORK, EXTRACTION)]) as dump:
                audit.check_client_policy(name, TREE.replace(MARKER, ""), Path("demo"), Path("tools"))
                self.assertEqual([str(call.args[0][-1]) for call in dump.call_args_list],
                                 ["demo", "res/a.xml", "res/b.xml"])
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, "usesCleartextTraffic"):
                audit.check_client_policy(name, TREE.replace("usesCleartextTraffic", "other"), None, None)
        audit.check_client_policy("org.example.elsewhere", "", None, None)

    def test_policy_resources_refuse_remapping_and_qualified_overrides(self):
        app = client.check_storage_transport(TREE)
        table = POLICY_TABLE.format(pkg=client.PACKAGE)
        for invalid in (table.replace("0x7f010002", "0x7f010003"),
                        table.replace("0x7f010002", "0x7f010001"),
                        table.replace("default", "v31"),
                        table.replace("xml/illgram_network_security", "xml/other"),
                        table.replace("res/a.xml", "res/../a.xml"),
                        table + table.replace("default", "v31"), table + table, ""):
            with self.subTest(table=invalid), self.assertRaises(ValueError):
                client.check_policy_resources(app, client.PACKAGE, invalid, self.fail)
        duplicate = client.check_storage_transport(TREE.replace("0x7f010002", "0x7f010001"))
        with self.assertRaises(ValueError):
            client.check_policy_resources(duplicate, client.PACKAGE, table, self.fail)

    def test_compiled_rules_reject_http_exceptions_and_incomplete_exclusions(self):
        app = client.check_storage_transport(TREE)
        table = POLICY_TABLE.format(pkg=client.PACKAGE)
        for network, data in (
                (NETWORK + '  E: domain-config\n', EXTRACTION),
                (NETWORK.replace(")0x0", ")0xffffffff"), EXTRACTION),
                (NETWORK.replace("(type 0x12)0x0", '"false"'), EXTRACTION),
                (NETWORK, EXTRACTION.replace('domain="root"', 'domain="file"', 1)),
                (NETWORK, EXTRACTION.replace('path="."', 'path="sub"', 1)),
                (NETWORK, EXTRACTION.replace('exclude', 'include', 1)),
                (NETWORK, EXTRACTION.split("  E: device-transfer")[0]),
                (NETWORK, EXTRACTION + "  E: cross-platform-transfer\n")):
            with self.subTest(network=network, data=data), self.assertRaises(ValueError):
                client.check_policy_resources(app, client.PACKAGE, table, {"res/a.xml": network, "res/b.xml": data}.get)

    def test_restore_and_backup_must_both_be_explicitly_disabled(self):
        for name in ("restoreAnyVersion", "allowBackup", "usesCleartextTraffic", "fullBackupContent"):
            flag = next(line for line in TREE.splitlines() if "android:" + name in line)
            for replacement in ("", flag.replace(")0x0", ")0xffffffff"),
                                flag.replace("(type 0x12)0x0", '"false"'),
                                flag.replace("(type 0x12)0x0", "@0x7f010003")):
                with self.subTest(name=name, replacement=replacement), self.assertRaises(ValueError):
                    client.check_manifest(TREE.replace(flag, replacement), BADGE)

    def test_policy_references_bound_to_application(self):
        for name in ("networkSecurityConfig", "dataExtractionRules"):
            line = next(line for line in TREE.splitlines() if "android:" + name in line)
            for value in ("", "@0x0", "@0x00000000", "@0x123456789", "@0x7fg", '"@0x7f010001"',
                          "(type 0x12)0x0", "0x7f010001"):
                replacement = f"    A: android:{name}={value}" if value else ""
                tree = TREE.replace(line, replacement) + "  " + line + "\n"
                with self.subTest(name=name, value=value), self.assertRaisesRegex(ValueError, name):
                    client.check_manifest(tree, BADGE)

    def test_map_entries_rejected_without_matching_unrelated_names(self):
        for tag, name in (("meta-data", "com.google.android.maps.v2.API_KEY"),
                          ("meta-data", "com.google.android.geo.API_KEY"),
                          ("uses-library", "com.google.android.maps")):
            entry = f'    E: {tag}\n      A: android:name(0x01010003)="{name}" (Raw: "{name}")\n'
            client.check_manifest(TREE + entry.replace(name, name + "_OTHER"), BADGE)
            for indent in ("", "  "):
                tree = TREE + "".join(indent + line for line in entry.splitlines(True))
                with self.subTest(name=name, indent=indent), self.assertRaisesRegex(ValueError, "地图"):
                    client.check_manifest(tree, BADGE)

    def test_symlinked_asset_directory_rejected_before_read(self):
        with zipfile.ZipFile(io.BytesIO(), "w") as apk:
            apk.writestr("assets/illgram-test-public.der", b"fixture")
            selected = Path("synthetic-link")
            with patch.object(Path, "is_symlink", lambda path: path == selected), \
                    patch.object(Path, "is_file", side_effect=AssertionError("followed directory link")), \
                    self.assertRaises(ValueError):
                client.test_certificate(apk, selected)

    def test_only_the_selected_public_leaf_may_be_packaged(self):
        leaf = "illgram-test-public.der"
        sample = b"\x30\x82test-public-fixture"
        with tempfile.TemporaryDirectory() as directory, zipfile.ZipFile(io.BytesIO(), "w") as apk:
            file = Path(directory) / leaf
            file.write_bytes(sample)
            self.assertIsNone(client.test_certificate(apk, None))
            with self.assertRaises(ValueError):
                client.test_certificate(apk, directory)
            apk.writestr("assets/" + leaf, sample)
            with patch.object(client.subprocess, "run") as check:
                check.return_value.returncode = 0
                self.assertEqual(hashlib.sha256(sample).hexdigest(), client.test_certificate(apk, directory))
                self.assertEqual(check.call_args.kwargs["input"], sample)
                self.assertEqual(check.call_args.args[0][-2:], ["-checkend", "0"])
                check.return_value.returncode = 1
                with self.assertRaisesRegex(ValueError, "过期"):
                    client.test_certificate(apk, directory)
                check.side_effect = FileNotFoundError()
                with self.assertRaisesRegex(ValueError, "OpenSSL"):
                    client.test_certificate(apk, directory)
            with self.assertRaises(ValueError):
                client.test_certificate(apk, None)
            file.write_bytes(sample + b"other")
            with self.assertRaises(ValueError):
                client.test_certificate(apk, directory)
            file.write_bytes(sample)
            (Path(directory) / "other").touch()
            with self.assertRaises(ValueError):
                client.test_certificate(apk, directory)
            apk.writestr("assets/illgram-test-private.key", b"")
            with self.assertRaises(ValueError):
                client.test_certificate(apk, None)

    def setUp(self):
        self.sha = "7" * 64
        self.report = dict(package=client.PACKAGE, profile="client", sha256=self.sha, errors=[],
                           zipalign=True, certificate_sha256=["f" * 64], manifest_push_markers=[],
                           embedded_archives=[], native_libraries={client.MAIN: []}, elf_16k_checked=1)

    def test_separate_client(self):
        client.check_report(self.report, self.sha)
        client.check_manifest(TREE, BADGE)
        prefixed = "N: android=http://schemas.android.com/apk/res/android\n"
        prefixed += "".join("  " + line for line in TREE.splitlines(True))
        client.check_manifest(prefixed.replace("0xffffffff", '0xffffffff (Raw: "true")'), BADGE)

    def test_command_classes_required_in_dex(self):
        # 独立列出完整类名，避免校验器漏列或写错包名时测试也跟着放行。
        commands = {
            "org.telegram.ui.BackgroundStatus",
            "org.fluxgram.ui.ApprovalStorage",
            "org.fluxgram.ui.DraftFiles",
            "org.fluxgram.core.DraftBook",
            "org.telegram.ui.IllgramCommandActivity",
            "org.telegram.ui.CommandDestinations",
            "org.fluxgram.ui.command.CommandPanel",
            "org.fluxgram.ui.command.CommandTransport",
            "org.fluxgram.ui.command.CommandRoute",
            "org.fluxgram.ui.command.CommandInput",
            "org.fluxgram.ui.command.CommandProtocol",
            "org.fluxgram.ui.command.IsolatedEndpoint",
        }
        complete = client.REQUIRED | commands
        client.check_classes(complete)
        for name in sorted(commands):
            with self.subTest(missing=name):
                remaining = (complete - {name}) | {name + "$1", "other." + name}
                with self.assertRaises(ValueError) as failure:
                    client.check_classes(remaining)
                self.assertIn(name, str(failure.exception))

    def test_wrong_apk_or_build(self):
        for field, value in (("package", "org.fluxgram.preview"), ("package", "org.fluxgram.diagnostics"),
                             ("profile", "offline"), ("sha256", "8" * 64), ("errors", ["broken"]),
                             ("zipalign", False), ("certificate_sha256", []), ("certificate_sha256", ["abcd"]),
                             ("manifest_push_markers", ["unexpected"]), ("embedded_archives", ["app.apk"]),
                             ("native_libraries", {}), ("elf_16k_checked", 0),
                             ("native_libraries", {client.MAIN: [], "lib/x86/libexample.so": []})):
            with self.subTest(field=field, value=value), self.assertRaises(ValueError):
                client.check_report({**self.report, field: value}, self.sha)

    def test_launcher_identity(self):
        for badge in (BADGE.replace(".beta", ""), BADGE.replace("illugram", "Illgram"),
                      BADGE + "application-debuggable\n"):
            with self.subTest(badge=badge), self.assertRaises(ValueError):
                client.check_manifest(TREE, badge)

    def test_unsafe_flags_or_missing_entry(self):
        for tree in (TREE.replace("DefaultIcon", "VintageIcon"), TREE.replace("LaunchActivity", "Other"),
                     TREE.replace("0x0\n", "0xffffffff\n"), TREE.replace("allowBackup", "other"),
                     TREE.replace("0x0\n", "0x0\n    A: android:backupAgent=old\n", 1),
                     TREE.replace("0x0\n", "0x0\n    A: android:debuggable=(type 0x12)0xffffffff\n", 1),
                     TREE.replace("0x0\n", "0x0\n    A: android:debuggable=unknown\n", 1)):
            with self.subTest(tree=tree), self.assertRaises(ValueError):
                client.check_manifest(tree, BADGE)
