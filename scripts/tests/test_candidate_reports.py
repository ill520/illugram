# SPDX-License-Identifier: GPL-2.0-or-later
"""只测试报告目录预留和最终归档，不构建、不连接设备。"""
from concurrent.futures import ThreadPoolExecutor
from contextlib import redirect_stderr, redirect_stdout
import hashlib
import io
import json
import os
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest
from unittest.mock import patch


SOURCE = Path(os.environ.get("ILLGRAM_SOURCE_ROOT", Path(__file__).resolve().parents[2]))
PACKAGE = "Fluxgram-arm64-debug.apk"


class CandidateReportsTest(unittest.TestCase):
    def setUp(self):
        script = (SOURCE / "scripts/build-candidate.sh").read_text(encoding="utf-8")
        start = script.index('output="$root/build/candidate"\n')
        stop = script.index('\nexport FLUX_RUNTIME_EVIDENCE=', start)
        self.setup_only = script[start:stop]
        self.publish_only = script.split('> "$output/notices.json"\n', 1)[1]
        for forbidden in ("gradlew", "git ", "API_KEYS", "$repo", "verify-"):
            self.assertNotIn(forbidden, self.publish_only)
        for forbidden in ("gradlew", "API_KEYS", "$repo", "/scripts/", "verify-", "cp ", "mv "):
            self.assertNotIn(forbidden, self.setup_only)
        temp = tempfile.TemporaryDirectory(prefix="candidate reports ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.default = self.root / "build/candidate"

    def reserve(self, name="", exit_code=0):
        piece = 'set -euo pipefail\nroot="$1"\n' + self.setup_only + '\nexit "$2"\n'
        return subprocess.run(
            ["bash", "--noprofile", "--norc", "-c", piece, "reserve", str(self.root), str(exit_code)],
            cwd=self.root, env={"PATH": os.environ["PATH"], "HOME": str(self.root),
                                "FLUX_CANDIDATE_RUN": name, "PYTHONDONTWRITEBYTECODE": "1"},
            text=True, capture_output=True, timeout=10)

    def test_previous_reports_and_package_untouched(self):
        self.default.mkdir(parents=True)
        old = {PACKAGE: b"old", "licenses.json": b"{}", "runtime-dependencies.txt": b"prior"}
        for name, data in old.items():
            (self.default / name).write_bytes(data)
        refusal = self.reserve()
        self.assertNotEqual(refusal.returncode, 0)
        self.assertIn("FLUX_CANDIDATE_RUN", refusal.stderr)
        failed = self.reserve("run02", exit_code=71)
        self.assertEqual(failed.returncode, 71, failed.stderr)
        attempt = self.root / "build/candidate-run02"
        self.assertTrue(attempt.is_dir())
        self.assertFalse((attempt / PACKAGE).exists())
        self.assertNotEqual(self.reserve("run02").returncode, 0)
        self.assertEqual({p.name: p.read_bytes() for p in self.default.iterdir()}, old)

    def test_only_one_writer_can_reserve_empty_default(self):
        self.default.mkdir(parents=True)
        with ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(self.reserve, ["", ""]))
        self.assertEqual(sum(r.returncode == 0 for r in results), 1)
        self.assertFalse((self.default / PACKAGE).exists())

    def test_hidden_entry_blocks_reuse(self):
        self.default.mkdir(parents=True)
        (self.default / ".old").write_bytes(b"keep")
        self.assertNotEqual(self.reserve().returncode, 0)
        self.assertEqual([p.name for p in self.default.iterdir()], [".old"])

    def test_no_link_or_path_as_run_name(self):
        target = self.root / "other"
        target.mkdir()
        self.default.parent.mkdir()
        self.default.symlink_to(target, target_is_directory=True)
        self.assertNotEqual(self.reserve().returncode, 0)
        self.assertNotEqual(self.reserve("../other").returncode, 0)
        self.assertEqual(list(target.iterdir()), [])

    def prepare_reports(self):
        self.default.mkdir(parents=True)
        self.apk = self.root / "本轮 测试包.apk"
        self.apk.write_bytes(b"synthetic APK")
        digest = hashlib.sha256(self.apk.read_bytes()).hexdigest()
        data = {
            "client-audit": {"sha256": digest, "errors": []}, "host-api24": {"sha256": digest},
            "nowidget": {"sha256": digest}, "linked": {"apk": {"sha256": digest}},
            "licenses": {"apk_comparison": {"sha256": digest}},
            "runtime-proof": {"apk_sha256": digest}, "media": {"apk_sha256": digest},
            "notices": {"checked_apk": True, "apk_sha256": digest},
            "airport-proof": {"checked_apk": True, "apk_sha256": digest},
        }
        for stem, report in data.items():
            (self.default / (stem + ".json")).write_text(json.dumps(report))
        return digest

    def publish(self, device=False):
        return subprocess.run(
            ["bash", "--noprofile", "--norc", "-c", "set -euo pipefail\n" + self.publish_only],
            cwd=self.root, env={"PATH": os.environ["PATH"], "HOME": str(self.root),
                                "root": str(SOURCE), "output": str(self.default), "apk": str(self.apk),
                                "ILLGRAM_DEVICE_TEST": "1" if device else "0",
                                "PYTHONDONTWRITEBYTECODE": "1"},
            text=True, capture_output=True, timeout=10)

    def test_device_proof_requires_both_reports_for_one_apk(self):
        valid = json.dumps({"sha256": self.prepare_reports()})
        proofs = [self.default / (kind + ".json") for kind in ("device-client", "login-resources")]
        self.assertNotEqual(self.publish(device=True).returncode, 0)
        for report in proofs:
            for data in (None, "malformed", "{}", '{"sha256":"stale"}'):
                with self.subTest(report=report.name, data=data):
                    for item in proofs:
                        item.write_text(valid)
                    if data is None:
                        report.unlink()
                    else:
                        report.write_text(data)
                    refused = self.publish(device=True)
                    self.assertNotEqual(refused.returncode, 0)
                    self.assertIn(report.name, refused.stderr)
                    self.assertFalse((self.default / PACKAGE).exists())
                    self.assertFalse((self.default / ".incomplete").exists())
        for item in proofs:
            item.write_text(valid)
        result = self.publish(device=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual((self.default / PACKAGE).read_bytes(), self.apk.read_bytes())

    def test_unverified_airport_content_blocks_final_name(self):
        digest = self.prepare_reports()
        path = self.default / "airport-proof.json"
        for item in (None, {"apk_sha256": "stale", "checked_apk": True},
                     {"apk_sha256": digest, "checked_apk": False}):
            if item is None:
                path.unlink()
            else:
                path.write_text(json.dumps(item))
            result = self.publish()
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("airport-proof.json", result.stderr)
            self.assertFalse((self.default / PACKAGE).exists())

    def test_changed_after_audit_does_not_publish(self):
        self.prepare_reports()
        self.apk.write_bytes(b"replacement")
        result = self.publish()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("SHA-256", result.stderr)
        self.assertFalse((self.default / PACKAGE).exists())
        self.assertFalse((self.default / ".incomplete").exists())

    def test_previous_incomplete_is_preserved(self):
        self.prepare_reports()
        stage = self.default / ".incomplete"
        stage.write_bytes(b"old")
        self.assertNotEqual(self.publish().returncode, 0)
        self.assertEqual(stage.read_bytes(), b"old")

    def test_client_audit_requires_explicit_empty_errors(self):
        digest = self.prepare_reports()
        for fields in ({}, {"errors": ["failed"]}, {"errors": None}, {"errors": False},
                       {"errors": ""}, {"errors": {}}):
            with self.subTest(fields=fields):
                report = {"sha256": digest, **fields}
                (self.default / "client-audit.json").write_text(json.dumps(report))
                result = self.publish()
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("client-audit.json", result.stderr)
                self.assertFalse((self.default / PACKAGE).exists())
                self.assertFalse((self.default / ".incomplete").exists())

    def test_finalize_rejects_link_after_reservation(self):
        self.prepare_reports()
        for path in (self.default, self.default.parent):
            with self.subTest(path=path.name):
                real = path.rename(path.with_name(path.name + "-original"))
                try:
                    path.symlink_to(real, target_is_directory=True)
                    result = self.publish()
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn("符号链接", result.stderr)
                    self.assertFalse((self.default / PACKAGE).exists())
                    self.assertFalse((self.default / ".incomplete").exists())
                finally:
                    if path.is_symlink():
                        path.unlink()
                    real.rename(path)

    def reject_changed_stage(self, change):
        self.prepare_reports()
        main = runpy.run_path(str(SOURCE / "scripts/finalize-candidate.py"))["main"]
        check = main.__globals__["check_staged"]

        def change_staged(staged, *args):
            check(staged, *args)
            change(staged)

        err = io.StringIO()
        with patch("sys.argv", ["finalize", str(self.apk), str(self.default)]), \
                patch.dict(main.__globals__, check_staged=change_staged), \
                redirect_stdout(io.StringIO()), redirect_stderr(err):
            self.assertEqual(main(), 1)
        self.assertFalse((self.default / PACKAGE).exists())
        return err.getvalue()

    def test_staged_bytes_checked_after_reports(self):
        err = self.reject_changed_stage(lambda staged: staged.write_bytes(b"x" * staged.stat().st_size))
        self.assertIn("SHA-256", err)
        self.assertFalse((self.default / ".incomplete").exists())

    def test_replaced_stage_is_not_published_or_removed(self):
        def replace(staged):
            replacement = staged.with_name("replacement")
            replacement.write_bytes(staged.read_bytes())
            replacement.replace(staged)

        self.assertIn("替换", self.reject_changed_stage(replace))
        self.assertEqual((self.default / ".incomplete").read_bytes(), self.apk.read_bytes())

    def test_missing_input_cleans_owned_stage(self):
        self.prepare_reports()
        self.apk.unlink()
        self.assertNotEqual(self.publish().returncode, 0)
        self.assertFalse((self.default / PACKAGE).exists())
        self.assertFalse((self.default / ".incomplete").exists())

    def test_mixed_report_is_rejected(self):
        self.prepare_reports()
        (self.default / "linked.json").write_text('{"apk":{"sha256":"stale"}}')
        result = self.publish()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("linked.json", result.stderr)
        self.assertFalse((self.default / PACKAGE).exists())

    def assert_notice_rejected(self, notice):
        (self.default / "notices.json").write_text(json.dumps(notice))
        result = self.publish()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("notices.json", result.stderr)
        self.assertFalse((self.default / PACKAGE).exists())
        self.assertFalse((self.default / ".incomplete").exists())

    def test_stale_notice_digest_blocks_publication(self):
        self.prepare_reports()
        self.assert_notice_rejected({"checked_apk": True, "apk_sha256": "stale"})

    def test_missing_notice_digest_blocks_publication(self):
        self.prepare_reports()
        self.assert_notice_rejected({"checked_apk": True})

    def test_unchecked_notices_block_publication(self):
        digest = self.prepare_reports()
        self.assert_notice_rejected({"checked_apk": False, "apk_sha256": digest})

    def test_cleanup_warning_after_publication(self):
        digest = self.prepare_reports()
        main = runpy.run_path(str(SOURCE / "scripts/finalize-candidate.py"))["main"]
        out, err = io.StringIO(), io.StringIO()
        with patch("sys.argv", ["finalize", str(self.apk), str(self.default)]), \
                patch.object(Path, "unlink", side_effect=PermissionError()), \
                redirect_stdout(out), redirect_stderr(err):
            self.assertEqual(main(), 0)
        self.assertIn(digest, out.getvalue())
        self.assertIn(".incomplete", err.getvalue())
        self.assertNotIn("归档失败", err.getvalue())
        self.assertTrue((self.default / PACKAGE).samefile(self.default / ".incomplete"))

    def test_success_and_preserve_previous_result(self):
        digest = self.prepare_reports()
        result = self.publish()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(digest, result.stdout)
        self.assertEqual((self.default / PACKAGE).read_bytes(), self.apk.read_bytes())
        self.assertFalse((self.default / ".incomplete").exists())
        self.assertNotEqual(self.publish().returncode, 0)
        self.assertEqual((self.default / PACKAGE).read_bytes(), self.apk.read_bytes())
        self.assertFalse((self.default / ".incomplete").exists())


if __name__ == "__main__":
    unittest.main()
