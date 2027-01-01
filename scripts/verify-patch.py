#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Round-trip a Fluxgram patch against its commit and the installed files without touching the developer's index."""
import argparse
from hashlib import sha256
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

PINS = {"Telegram": "4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7",
        "Mercurygram": "de8f1c5249ce884b834ccd611c411c0e8afc3dbf",
        "MercurygramCore": "de8f1c5249ce884b834ccd611c411c0e8afc3dbf"}
ROOT = Path(__file__).resolve().parents[1]
# Only --without-widgets installs the fluxmp4 module and its source archive.
CORE_ADDITIONS = ("TMessagesProj_Modules/fluxmp4/build.gradle",
                  "TMessagesProj_Modules/fluxmp4/isoparser-1.0.6.src.zip")
BUILD_INPUTS = {".gitignore": "M", "settings.gradle": "M", "TMessagesProj/build.gradle": "M",
                "TMessagesProj_App/build.gradle": "M",
                "TMessagesProj/config/release/AndroidManifest_standalone.xml": "M",
                "TMessagesProj/illgram-reserved.sha256": "A"}
MAIN = "TMessagesProj/src/main/"
PRIVACY_INPUTS = {MAIN + "AndroidManifest.xml": "M",
                  MAIN + "res/xml/illgram_network_security.xml": "A",
                  MAIN + "res/xml/illgram_data_extraction.xml": "A",
                  "TMessagesProj_App/src/illgram/AndroidManifest.xml": "A",
                  "TMessagesProj_App/src/bundleAfatRelease/AndroidManifest.xml": "M"}
MANAGED = (MAIN + "java/org/fluxgram/", MAIN + "assets/fluxgram/")
DIALOGS = MAIN + "java/org/telegram/ui/DialogsActivity.java"
CONTACTS = MAIN + "java/org/telegram/ui/ContactsActivity.java"
PERMISSION_REQUEST = MAIN + "java/org/telegram/ui/Components/PermissionRequest.java"
REDUCED_PROMPTS = (DIALOGS, CONTACTS, PERMISSION_REQUEST,
                   MAIN + "java/org/telegram/ui/Components/FilterTabsView.java",
                   MAIN + "java/org/telegram/ui/Adapters/DialogsAdapter.java")


def require(ok, msg):
    if not ok:
        raise SystemExit("FAIL " + msg)


def integration_files(revision):
    """Mirror the integration and host Java roots used by apply.py."""
    require(revision in PINS.values(), "unrecognized host revision")
    host = "official" if revision == PINS["Telegram"] else "mercurygram"
    expected = {}
    for root in (ROOT / "integration/src", ROOT / "hosts" / host / "src"):
        sources = sorted(root.rglob("*.java"))
        require(sources, "empty integration source directory")
        for source in sources:
            rel = source.relative_to(root)
            name = MAIN + "java/" + rel.as_posix()
            require(rel.parts[:3] == ("org", "telegram", "ui") and source.is_file()
                    and not source.is_symlink() and source.resolve().is_relative_to(root.resolve())
                    and name not in expected and name not in REDUCED_PROMPTS, "unexpected integration file " + name)
            expected[name] = source
    return expected


def stage_integration(revision, reduced=False):
    require(os.environ.get("GIT_INDEX_FILE"), "export requires a scratch index")
    files = integration_files(revision)
    require(Path(DIALOGS).is_file() and not Path(DIALOGS).is_symlink(), "missing integration entry")
    for name, src in files.items():
        dest = Path(name)
        require(dest.is_file() and not dest.is_symlink() and dest.read_bytes() == src.read_bytes(),
                "missing or changed integration file " + name)
    pages = [DIALOGS]
    if reduced:
        import prompt_overlay
        require(revision == prompt_overlay.PIN, "unexpected reduced host")
        prompt_overlay.verify(Path.cwd())
        pages = list(REDUCED_PROMPTS)
    subprocess.run(["git", "add", "--", *pages, *sorted(files)], check=True)


def managed_files(reduced):
    """Only the two directories previously staged recursively by patch.sh."""
    paths = {MAIN + "java/" + p.relative_to(folder).as_posix()
             for folder in (ROOT / "core/src", ROOT / "android/src")
             for p in (folder / "org/fluxgram").rglob("*.java")}
    paths.update(MANAGED[1] + name + "/LICENSE" for name in ("netgram", "tg-digest"))
    if reduced:
        from host_notices import verified_notices
        paths.update(MAIN + name for name in verified_notices())
        paths.update(MANAGED[1] + name for name in ("isoparser/LICENSE", "isoparser/NOTICE",
                     "isoparser/LICENSE-h264-MIT", "maplibre/LICENSE.md"))
    return paths


def stage_managed(reduced):
    expected = managed_files(reduced)
    files = subprocess.check_output(["git", "ls-files", "-z", "--cached", "--others",
                                     "--exclude-standard", "--", *MANAGED])
    require(set(files.split(b"\0")[:-1]) == {os.fsencode(p) for p in expected},
            "missing, ignored or unexpected overlay files; check Java and asset directories")
    require(all(Path(p).is_file() and not Path(p).is_symlink() for p in expected),
            "expected regular overlay files")
    subprocess.run(["git", "add", "--", *sorted(expected)], check=True)


def run(repo, variant, patches=None):
    revision = PINS[variant]
    patch = (patches or ROOT / "docs/validation/control") / ("Fluxgram-" + variant + ".patch")
    with TemporaryDirectory(prefix="flux-patch-") as tmp:
        path = Path(tmp)
        stage = path / "checkout"
        stage.mkdir()
        env = {**os.environ, "GIT_INDEX_FILE": str(path / "index")}

        def git(*cmd):
            return subprocess.check_output(["git", "-C", repo, *cmd], env=env)

        def apply(*cmd):
            subprocess.run(["git", "apply", "--whitespace=error-all", *cmd, patch],
                           cwd=stage, check=True)

        require(git("rev-parse", "HEAD").decode().strip() == revision, "unexpected source checkout")
        git("read-tree", revision)
        git("apply", "--cached", "--whitespace=error-all", patch)
        git("diff", "--cached", "--check", revision)
        entries = git("diff", "--cached", "--no-renames", "--name-status", "-z",
                      revision).decode().rstrip("\0").split("\0")
        files = dict(zip(entries[1::2], entries[::2]))
        require(files and set(files.values()) <= {"A", "D", "M"}, "unexpected patch")
        if variant == "MercurygramCore":
            require(all(files.get(key) == "A" for key in CORE_ADDITIONS),
                    "MercurygramCore requires fluxmp4 build and sources; check --without-widgets")
            require(all(files.get(name) == "M" for name in REDUCED_PROMPTS),
                    "missing or replaced permission integration files")
            require(all(files.get(name) == mode for name, mode in BUILD_INPUTS.items()),
                    "missing or replaced illugram build inputs")
            require(all(files.get(name) == mode for name, mode in PRIVACY_INPUTS.items()),
                    "missing or replaced illugram privacy inputs")
        elif variant == "Mercurygram":
            require(not any(key in files for key in CORE_ADDITIONS),
                    "Mercurygram must not include fluxmp4; check the patch variant")
        if variant != "MercurygramCore":
            require(PERMISSION_REQUEST not in files, "permission helper requires MercurygramCore")
        require({p for p in files if p.startswith(MANAGED)} == managed_files(variant == "MercurygramCore"),
                "missing or unexpected overlay files in patch")
        integration = integration_files(revision)
        require(all(files.get(name) == "A" for name in integration)
                and files.get(DIALOGS) in {"M", "A"}, "missing or deleted integration files in patch")
        original = {}
        for key, mode in files.items():
            name = stage / key
            name.parent.mkdir(parents=True, exist_ok=True)
            if mode != "A":
                original[key] = git("show", revision + ":" + key)
                name.write_bytes(original[key])
                meta = git("ls-tree", revision, "--", key)
                if meta.startswith(b"100755 "):
                    name.chmod(0o755)
        apply("--check")
        apply()
        if variant == "MercurygramCore":
            import prompt_overlay
            prompt_overlay.verify(stage)
        if variant in ("Mercurygram", "MercurygramCore"):
            import mg_layers
            layers = mg_layers.BASE + (mg_layers.CORE if variant == "MercurygramCore" else ())
            mg_layers.verify_layer_files(repo, len(layers), export_tree=git("write-tree").decode().strip())
        for key, mode in files.items():
            live, staged = repo / key, stage / key
            if mode == "D":
                require(not live.exists() and not staged.exists(), key + " not deleted")
            else:
                if key in integration:
                    require(staged.read_bytes() == integration[key].read_bytes(),
                            "integration differs from source " + key)
                require(live.is_file() and not live.is_symlink() and
                        live.read_bytes() == staged.read_bytes() == git("show", ":" + key),
                        key + " differs from installed worktree")
        apply("--reverse", "--check")
        apply("--reverse")
        for key, mode in files.items():
            name = stage / key
            require((not name.exists()) if mode == "A" else (name.read_bytes() == original[key]),
                    "rollback differs " + key)
        git("apply", "--cached", "--reverse", patch)
        git("diff", "--cached", "--exit-code", revision)
        print(variant, revision, len(files), "files matched and restored in private checkout, sha256",
              sha256(patch.read_bytes()).hexdigest())


if __name__ == "__main__":
    sys.path.insert(0, str(ROOT / "scripts"))  # Resolve host_notices under python -I.
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("variant", choices=PINS)
    cli.add_argument("repo", type=Path, help="checkout with patch installed")
    cli.add_argument("--patch-dir", type=Path, default=None)
    args = cli.parse_args()
    run(args.repo.resolve(), args.variant, args.patch_dir.resolve() if args.patch_dir else None)
