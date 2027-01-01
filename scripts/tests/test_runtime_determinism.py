# SPDX-License-Identifier: GPL-2.0-or-later
"""Synthetic dependency tree, duplicate cache origins and runtime variants."""
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile


ROOT = Path(os.environ.get("ILLGRAM_SOURCE_ROOT") or Path(__file__).resolve().parents[2])


def load(name):
    spec = importlib.util.spec_from_file_location(name, ROOT / "scripts" / (name + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


inventory = load("runtime-inventory")
proof = load("runtime-proof")
COORD = "example.local:child:1"
CHILD = (b"<project><parent><groupId>example.local</groupId><artifactId>parent</artifactId>"
         b"<version>1</version></parent></project>")
PARENT = (b"<project><licenses><license><name>Example</name><url>https://example.invalid/</url>"
          b"</license></licenses></project>")


class RuntimeDeterminismTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name).resolve()
        self.gradle, self.maven = root / "gradle", root / "maven"
        self.child = self.gradle / "example.local/child/1/cache"
        parent = self.gradle / "example.local/parent/1/cache"
        self.copy = self.maven / "example/local/child/1/child-1.pom"
        for folder in (self.child, parent, self.copy.parent):
            folder.mkdir(parents=True)
        (self.child / "child-1.pom").write_bytes(CHILD)
        (parent / "parent-1.pom").write_bytes(PARENT)
        self.copy.write_bytes(CHILD)

    def report(self, maven=None):
        log = inventory.CONFIG + "\n+--- " + COORD + "\n\nBUILD SUCCESSFUL\n"
        return inventory.inventory(log, inventory.CONFIG, inventory.Cache(self.gradle, maven), None)

    def test_identical_child_copies_preserve_both_origins_and_one_parent(self):
        single = self.report()["components"][0]
        dual = self.report(self.maven)["components"][0]
        self.assertEqual([p["path"].split("/")[0] for p in dual["poms"] if not p["parent_depth"]],
                         ["gradle", "maven"])
        self.assertEqual([p for p in dual["poms"] if p["parent_depth"]], single["poms"][1:])
        self.assertEqual(dual["review"], single["review"])
        self.assertIn("parent_declaration_only", dual["review"])
        self.assertNotIn("license_declaration_unknown", dual["review"])

    def test_distinct_poms_do_not_select_a_parent(self):
        self.copy.write_bytes(CHILD + b"\n")
        doc = self.report(self.maven)["components"][0]
        self.assertIn("conflicting_poms", doc["review"])
        self.assertIn("license_declaration_unknown", doc["review"])
        self.assertEqual([p["parent_depth"] for p in doc["poms"]], [0, 0])

    def test_same_jar_variants_have_a_stable_representative_and_proof(self):
        jar = self.child / "child-1.jar"
        with zipfile.ZipFile(jar, "w") as z:
            z.writestr("NOTICE", "Example")
        report = self.report()
        entries = [dict(selected=COORD, filename=jar.name, size=jar.stat().st_size,
                        sha256=inventory.file_hash(jar), variant=name) for name in ("release", "adhoc")]

        def analyze(artifacts):
            resolved = dict(configuration=inventory.CONFIG, app="project :app",
                            selected=["project :app", COORD], artifacts=artifacts)
            return proof.analyze(report, resolved, self.gradle)

        forward = analyze(entries)
        self.assertEqual(forward, analyze(entries[::-1]))
        self.assertEqual(forward["problems"], [])
        self.assertEqual(forward["counts"]["artifact_variants"], 2)
        self.assertEqual(forward["counts"]["selected_files"], 1)
        item, = forward["external_files"]
        self.assertEqual(item["variants"], ["adhoc", "release"])
        self.assertEqual(item["variant"], item["variants"][0])
        with self.assertRaisesRegex(ValueError, "Duplicate variant"):
            analyze([entries[0], entries[0]])
        with self.assertRaisesRegex(ValueError, "Conflicting bytes"):
            analyze([entries[1], dict(entries[0], size=0)])

    def test_proof_cli_invalid_json_and_missing_cache_are_sanitized(self):
        jar = self.child / "child-1.jar"
        with zipfile.ZipFile(jar, "w") as z:
            z.writestr("NOTICE", "Example")
        before = self.gradle / "inventory.json"
        before.write_text(json.dumps(self.report()))
        selected = self.gradle / "selected.json"
        record = dict(selected=COORD, filename=jar.name, size=jar.stat().st_size,
                      sha256=inventory.file_hash(jar), variant="release")
        valid = json.dumps(dict(configuration=inventory.CONFIG, app="project :app",
                                selected=["project :app", COORD], artifacts=[record]))
        jar.unlink()
        for contents in ("{", valid):
            with self.subTest(valid=contents == valid):
                selected.write_text(contents)
                result = subprocess.run([sys.executable, "-IB", ROOT / "scripts/runtime-proof.py",
                                         before, selected, "--cache", self.gradle], cwd=self.gradle,
                                        text=True, capture_output=True, timeout=10)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(result.stdout, "")
                self.assertNotIn("Traceback", result.stderr)
                self.assertNotIn(str(self.gradle), result.stderr)
                self.assertIn("runtime-proof", result.stderr)


if __name__ == "__main__":
    unittest.main()
