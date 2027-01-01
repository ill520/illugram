# SPDX-License-Identifier: GPL-2.0-or-later
"""Run the documented Bash snippets against tiny local substitutes only."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest


ROOT = Path(os.getenv("ILLGRAM_SOURCE_ROOT") or Path(__file__).resolve().parents[2])
BUILD = "offline-guide.md"
REVIEW = "sbom.md"

STUB = r'''#!/usr/bin/env python3
import hashlib, json, os, sys
from pathlib import Path

tool = Path(sys.argv[0]).name
fault = os.getenv("FAULT")
apk = Path(os.environ.get("FLUXGRAM_PREVIEW_APK") or "build/Fluxgram-offline.apk")
if tool != "build-preview.sh":
    apk = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("build/Fluxgram-offline.apk")
with open("calls", "a", encoding="utf-8") as stream:
    stream.write(json.dumps([tool, str(apk)]) + "\n")
if tool == fault:
    sys.exit(31)
if tool == "build-preview.sh":
    apk.parent.mkdir(parents=True, exist_ok=True)
    apk.write_bytes(b"new fixture")
    print(hashlib.sha256(apk.read_bytes()).hexdigest(), apk)
    if fault == "replace-at-build":
        apk.write_bytes(b"different after build")
    sys.exit(0)
if not apk.is_file():
    sys.exit(32)
digest = hashlib.sha256(apk.read_bytes()).hexdigest()
if tool == "check-offline.py":
    print(digest, apk.name)
    if fault == "replace":
        apk.write_bytes(b"some other build")
elif tool == "audit-apk.py":
    result = {"sha256": "wrong" if fault == "digest" else digest}
    if fault != "missing-errors":
        result["errors"] = ["fixture"] if fault == "reported-errors" else []
    print(json.dumps(result))
elif tool == "sbom.py":
    if len(sys.argv) != 4 or sys.argv[2] != "--audit":
        sys.exit(33)
    report = Path(sys.argv[3])
    if not report.is_file() or json.loads(report.read_text())["sha256"] != digest:
        sys.exit(34)
    hashes = [{"alg": "SHA-256", "content": "stale" if fault == "stale-bom" else digest}]
    value = {"metadata": {"component": {"hashes": hashes}}, "audit": str(report)}
    if fault == "unstable-bom":
        value["generation"] = Path("calls").stat().st_size
    print(json.dumps(value))
'''


class ExplicitOfflineArtifactTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="offline guide ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        scripts = self.root / "scripts"
        scripts.mkdir()
        review = ROOT / "scripts/offline-review.py"
        if review.is_file():
            (scripts / review.name).write_bytes(review.read_bytes())
        for name in ("build-preview.sh", "check-offline.py", "audit-apk.py", "sbom.py"):
            stub = scripts / name
            stub.write_text(STUB)
            stub.chmod(0o700)
        # The earlier guide also ran the UI suite in this same command block.
        for name in ("scripts/test-core.sh", "tools/test-ui.sh"):
            suite = self.root / name
            suite.parent.mkdir(exist_ok=True)
            suite.write_text("#!/bin/sh\nexit 0\n")
            suite.chmod(0o700)
        self.old = self.root / "build/Fluxgram-offline.apk"
        self.old.parent.mkdir()
        self.old.write_bytes(b"old fixture")
        self.report = self.root / "build/previous/offline-audit.json"
        self.report.parent.mkdir()
        self.report.write_bytes(b"previous")
        self.custom = "build/自选 目录/本轮.apk"

    def tearDown(self):
        self.assertEqual(self.old.read_bytes(), b"old fixture")
        self.assertEqual(self.report.read_bytes(), b"previous")

    def guide(self, name, apk=None, fault=""):
        text = (ROOT / "docs" / name).read_text(encoding="utf-8")
        block = re.search(r"(?ms)^```bash\n(.*?)^```$", text)
        self.assertIsNotNone(block)
        env = dict(PATH=os.environ["PATH"], HOME=str(self.root), FAULT=fault,
                   PYTHONUTF8="1", PYTHONDONTWRITEBYTECODE="1")
        if apk is not None:
            env["FLUXGRAM_PREVIEW_APK"] = apk
        return subprocess.run(["bash", "-c", block[1]], cwd=self.root, env=env,
                              text=True, capture_output=True, timeout=10)

    def calls(self):
        log = self.root / "calls"
        return [json.loads(line) for line in log.read_text().splitlines()] if log.exists() else []

    def test_custom_package_and_separate_recheck(self):
        steps = ["check-offline.py", "audit-apk.py", "sbom.py", "sbom.py"]
        for name in (BUILD, REVIEW):
            result = self.guide(name, self.custom)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("两次清单一致", result.stdout)
        self.assertEqual(self.calls(), [[step, self.custom]
                                       for step in ["build-preview.sh"] + steps + steps])
        reports = set(self.root.glob("build/*/offline-audit.json")) - {self.report}
        self.assertEqual(len(reports), 2)
        for report in reports:
            sha = hashlib.sha256(b"new fixture").hexdigest()
            expected = {"metadata": {"component": {"hashes": [{"alg": "SHA-256", "content": sha}]}},
                        "audit": str(report.relative_to(self.root))}
            for filename in ("Fluxgram-offline.cdx.json", "repeat.cdx.json"):
                self.assertEqual(json.loads((report.parent / filename).read_text()), expected)

    def test_default_build_uses_new_directory(self):
        result = self.guide(BUILD)
        self.assertEqual(result.returncode, 0, result.stderr)
        paths = {path for _, path in self.calls()}
        self.assertEqual(len(paths), 1)
        apk = self.root / paths.pop()
        self.assertEqual(apk.read_bytes(), b"new fixture")
        self.assertTrue((apk.parent / "offline-audit.json").is_file())

    def test_errors_must_be_an_explicit_empty_list(self):
        for fault in ("reported-errors", "missing-errors"):
            with self.subTest(fault=fault):
                result = self.guide(BUILD, f"build/{fault}.apk", fault)
                self.assertNotEqual(result.returncode, 0)
                self.assertNotIn("sbom.py", [item[0] for item in self.calls()])

    def test_apk_and_report_symlinks_rejected_before_tools(self):
        import runpy
        review = runpy.run_path(str(ROOT / "scripts/offline-review.py"))
        def refuse(*args, **kwargs):
            raise review["ReviewError"]("不应启动子进程")
        review["review"].__globals__["command"] = refuse
        apk = self.root / "alias.apk"
        apk.symlink_to(self.old)
        target = self.root / "out"
        target.mkdir()
        alias = self.root / "alias"
        alias.symlink_to(target)
        for file, folder in ((apk, target), (self.old, alias), (alias / "new.apk", target)):
            with self.subTest(file=file.name), self.assertRaisesRegex(review["ReviewError"], "链接"):
                review["review"](file, folder, not file.exists())

    def test_timeout_has_a_fixed_message(self):
        import runpy
        from unittest.mock import patch
        review = runpy.run_path(str(ROOT / "scripts/offline-review.py"))
        with patch.object(subprocess, "run", side_effect=subprocess.TimeoutExpired("fixture", 1)) as run, \
                self.assertRaisesRegex(review["ReviewError"], "超时"):
            review["command"]("audit-apk.py")
        self.assertGreater(run.call_args.kwargs["timeout"], 0)

    def test_no_fallback_to_previous_artifacts(self):
        for name, apk in ((REVIEW, None), (REVIEW, self.custom),
                          (BUILD, "build/Fluxgram-offline.apk")):
            with self.subTest(name=name, apk=apk):
                self.assertNotEqual(self.guide(name, apk).returncode, 0)
                self.assertEqual(self.calls(), [])

    def test_failure_stops_before_later_steps(self):
        steps = ["build-preview.sh", "check-offline.py", "audit-apk.py", "sbom.py"]
        for i, fault in enumerate(steps[:3] + ["digest"]):
            with self.subTest(fault=fault):
                apk = f"build/failed {i}.apk"
                before = len(self.calls())
                result = self.guide(BUILD, apk, fault)
                self.assertNotEqual(result.returncode, 0)
                self.assertNotIn("两次清单一致", result.stdout)
                self.assertEqual(self.calls()[before:], [[step, apk] for step in steps[:min(i+1, 3)]])

    def test_detects_replacement_after_check_and_wrong_component_digest(self):
        for fault in ("replace-at-build", "replace", "stale-bom"):
            with self.subTest(fault=fault):
                result = self.guide(BUILD, f"build/{fault}.apk", fault)
                self.assertNotEqual(result.returncode, 0)
                self.assertNotIn("两次清单一致", result.stdout)
                self.assertIn("SHA-256", result.stderr)

    def test_inconsistent_or_failed_inventory_never_finishes(self):
        for fault in ("unstable-bom", "sbom.py"):
            with self.subTest(fault=fault):
                result = self.guide(BUILD, f"build/{fault}.apk", fault)
                self.assertNotEqual(result.returncode, 0)
                self.assertNotIn("两次清单一致", result.stdout)
                self.assertNotIn("Traceback", result.stderr)

    def test_existing_reports_are_not_overwritten(self):
        apk = self.root / self.custom
        apk.parent.mkdir(parents=True, exist_ok=True)
        apk.write_bytes(b"existing package")
        out = self.report.parent
        run = subprocess.run(["python3", "-B", "scripts/offline-review.py", self.custom, str(out)],
                             cwd=self.root, capture_output=True, text=True, timeout=10)
        self.assertNotEqual(run.returncode, 0)
        self.assertIn("已存在", run.stderr)
        self.assertEqual(self.calls(), [])
        self.assertEqual(list(out.iterdir()), [self.report])


if __name__ == "__main__":
    unittest.main()
