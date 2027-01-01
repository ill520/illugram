#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Read a Gradle dependencies report and local caches. Never resolves or downloads artifacts."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET
import zipfile

CONFIG = "afatFdArm64DebugRuntimeClasspath"
NODE = re.compile(r"^(?:\|    |     )*(?:\+--- |\\--- )(.+)$")
PART = re.compile(r"[A-Za-z0-9_][A-Za-z0-9._+~-]*")
NOTICE = re.compile(r"(?:^|/)(?:licen[cs]es?|notice|copying|copyright|third[-_]party(?:[-_]notices)?)"
                    r"(?:$|[._-].*|/.*)", re.I)
SDK = re.compile(r"^(?:com\.google\.(?:android\.(?:gms|play|odml|recaptcha|libraries\.(?:identity|places))|"
                 r"firebase|mlkit|ar\.core|ads|maps\.android)|com\.android\.(?:billingclient|vending)|"
                 r"com\.huawei\.(?:hms|agconnect)|com\.amazon\.device|com\.appsflyer|"
                 r"com\.mapbox|com\.facebook\.ads|com\.adjust\.sdk|com\.yandex\.mobileads)"
                 r"(?:\.|$)")
TERMS = re.compile(r"proprietary licen[cs]e|commercial licen[cs]e|terms of service|non-commercial use only|"
                   r"(?:developers\.google\.com|developer\.android\.com)/[^ ]*terms|"
                   r"android software development kit license", re.I)


def digest(stream):
    h = hashlib.sha256()
    for chunk in iter(lambda: stream.read(262144), b""):
        h.update(chunk)
    return h.hexdigest()


def file_hash(path):
    with path.open("rb") as f:
        return digest(f)


def coordinate(text):
    base, _, ext = text.partition("@")
    parts = base.split(":")
    if len(parts) not in (3, 4) or not all(PART.fullmatch(v) for v in parts):
        raise ValueError("unsupported coordinate")
    if ext and ext not in ("jar", "aar", "pom"):
        raise ValueError("unsupported extension")
    return tuple(parts[:3]), (parts[3] if len(parts) == 4 else None), ext or None


def parse_tree(log, config):
    lines = re.sub(r"\033\[[0-9;]*m", "", log).splitlines()
    headers = [n for n, line in enumerate(lines)
               if line == config or line.startswith(config + " - ")]
    if len(headers) != 1:
        raise ValueError(f"expected one {config} section, found {len(headers)}")
    start = headers[0]
    # Gradle 9 can interrupt the header to build included Media3 projects.
    # Resume only after the dependency task for this same app, never an arbitrary tree.
    if start + 1 < len(lines) and not lines[start + 1].strip():
        for index in range(start + 1, len(lines)):
            candidate = lines[index]
            if candidate == "> Task :TMessagesProj_App:dependencies":
                start = index
                break
            if (NODE.fullmatch(candidate.rstrip()) or candidate == "No dependencies"
                    or " FAILED" in candidate or " - Runtime classpath" in candidate
                    or candidate.startswith("BUILD ")):
                break
    rows, constraints, unresolved, nodes = [], set(), set(), {}
    for line in lines[start + 1:]:
        if not line.strip():
            break
        rows.append(line.rstrip())
        if line == "No dependencies":
            continue
        match = NODE.fullmatch(line.rstrip())
        if not match:
            unresolved.add(line.strip())
            continue
        label = re.sub(r"project '(:[a-zA-Z0-9_:.+~-]+)'", r"project \1", match[1].strip())
        if "(n)" in label or "FAILED" in label:
            unresolved.add(label)
            continue
        if label.endswith(" (c)"):
            constraints.add(label[:-4])
            continue
        label = re.sub(r" \(\*\)$", "", label)
        requested, arrow, target = label.partition(" -> ")
        selected = target if arrow else requested
        if arrow and ":" not in target and requested.count(":") >= 1:
            selected = ":".join(requested.split(":")[:2] + [target])
        if not selected.startswith("project :"):
            try:
                coordinate(selected)
            except ValueError:
                unresolved.add(label)
                continue
        nodes.setdefault(selected, set()).add(requested)
    if not rows:
        raise ValueError("configuration tree is empty or still being generated")
    ok = any(re.fullmatch(r"BUILD SUCCESSFUL(?: in .*)?", s) for s in lines[start:])
    return {"configuration": config, "gradle_success": ok, "unresolved": sorted(unresolved),
            "constraint_edges": sorted(constraints),
            "tree_sha256": hashlib.sha256("\n".join(rows).encode()).hexdigest()}, nodes


class Cache:
    def __init__(self, gradle, maven):
        self.gradle, self.maven = gradle, maven

    def files(self, gav):
        group, name, version = gav
        roots = [("gradle", self.gradle, self.gradle.joinpath(*gav), "*/*")]
        if self.maven:
            roots.append(("maven", self.maven,
                          self.maven.joinpath(*group.split("."), name, version), "*"))
        for origin, base, directory, pattern in roots:
            for path in sorted(directory.glob(pattern)):
                if path.is_file() and base in path.resolve().parents:
                    yield path, origin + "/" + path.relative_to(base).as_posix()


def pom_chain(cache, gav, issues, seen=()):
    if gav in seen or len(seen) >= 12:
        issues.add("parent_cycle_or_depth")
        return []
    candidates = [(p, key) for p, key in cache.files(gav) if p.name == f"{gav[1]}-{gav[2]}.pom"]
    if not candidates:
        issues.add("parent_pom_missing" if seen else "pom_missing")
        return []
    result = []
    inherited_from = None
    for path, key in candidates:
        item = {"path": key, "sha256": file_hash(path), "coordinate": ":".join(gav),
                "parent_depth": len(seen), "licenses": []}
        result.append(item)
        try:
            if path.stat().st_size > 8 * 1024 * 1024:
                raise ValueError("oversize")
            raw = path.read_bytes()
            if b"<!DOCTYPE" in raw.upper():
                raise ValueError("DTD")
            root = ET.fromstring(raw)
            for element in root.iter():
                element.tag = element.tag.split("}")[-1]
            if root.tag != "project":
                raise ValueError("not a POM")
            item["packaging"] = root.findtext("packaging", "jar").strip()
            for license_element in root.findall("licenses/license"):
                fields = {k: license_element.findtext(k, "").strip()
                          for k in ("name", "url", "distribution", "comments")}
                if fields["name"] or fields["url"]:
                    item["licenses"].append(fields)
                    if not fields["url"] or not fields["name"] or any("$" in s for s in fields.values()):
                        issues.add("incomplete_license_declaration")
            parent = root.find("parent")
            if parent is not None:
                parent_gav = tuple(parent.findtext(k, "").strip() for k in ("groupId", "artifactId", "version"))
                item["parent"] = ":".join(parent_gav)
                if not item["licenses"]:
                    inherited_from = parent_gav
        except (ValueError, ET.ParseError, LookupError):
            issues.add("pom_unreadable")
    # Retain every cache origin, but follow a byte-identical POM's parent only once.
    if len({x["sha256"] for x in result}) > 1:
        issues.add("conflicting_poms")
    elif inherited_from is not None:
        if all(PART.fullmatch(s) for s in inherited_from):
            result.extend(pom_chain(cache, inherited_from, issues, seen + (gav,)))
        else:
            issues.add("parent_coordinate_unknown")
    return result


def module_info(path, key, issues):
    info = {"path": key, "sha256": file_hash(path), "variants": []}
    try:
        for variant in json.loads(path.read_bytes())["variants"]:
            data = {k: variant[k] for k in ("name", "attributes", "available-at") if k in variant}
            data["files"] = [{k: f[k] for k in ("name", "url", "sha256") if k in f}
                             for f in variant.get("files", [])]
            if "name" in data:
                info["variants"].append(data)
    except (ValueError, KeyError, TypeError, AttributeError):
        issues.add("module_metadata_unreadable")
    return info


def archive_info(path, issues):
    notices, sdk_paths, native = [], set(), set()
    budget = 128 * 1024 * 1024

    def scan(z, prefix):
        nonlocal budget
        for f in z.infolist():
            name = f.filename
            if f.is_dir():
                continue
            if name.endswith(".class"):
                marker = SDK.match(name.replace("/", "."))
                if marker:
                    sdk_paths.add(prefix + marker[0].rstrip("."))
            elif name.endswith(".so"):
                native.add(prefix + name)
            elif NOTICE.search(name) or (not prefix and name.lower().endswith(".jar")):
                if f.file_size > budget:
                    issues.add("archive_inspection_limited")
                    continue
                budget -= f.file_size
                with z.open(f) as stream:
                    if name.lower().endswith(".jar"):
                        with zipfile.ZipFile(io.BytesIO(stream.read())) as nested:
                            scan(nested, name + "!/")
                    else:
                        text = stream.read()
                        evidence = {"path": prefix + name, "sha256": hashlib.sha256(text).hexdigest()}
                        if TERMS.search(text[:2097152].decode("utf-8", errors="replace")):
                            evidence["terms_clue"] = True
                        notices.append(evidence)

    try:
        with zipfile.ZipFile(path) as z:
            scan(z, "")
    except (OSError, ValueError, RuntimeError, zipfile.BadZipFile, EOFError):
        issues.add("archive_unreadable")
    return {"notices": notices, "sdk_class_prefixes": sorted(sdk_paths), "native_files": sorted(native)}


def module_record(selected, cache):
    gav, classifier, ext = coordinate(selected)
    issues, clues = set(), set()
    if SDK.match(gav[0] + "." + gav[1]):
        clues.add("coordinate")
    poms = pom_chain(cache, gav, issues)
    declarations = [entry for pom in poms for entry in pom["licenses"]]
    if not declarations:
        issues.add("license_declaration_unknown")
    elif not any(p["licenses"] for p in poms if not p["parent_depth"]):
        issues.add("parent_declaration_only")
    if any(TERMS.search(v) or "proprietary" in v.lower() for entry in declarations for v in entry.values()):
        clues.add("license_terms")
    metadata, artifacts, ignored = [], [], []
    stem = gav[1] + "-" + gav[2]
    for path, key in cache.files(gav):
        if path.name == stem + ".module":
            metadata.append(module_info(path, key, issues))
        elif path.suffix in (".jar", ".aar"):
            label = None
            if path.stem.startswith(stem + "-"):
                label = path.stem[len(stem) + 1:]
            elif path.stem != stem:
                issues.add("nonstandard_filename")
                label = "?"
            if (classifier and classifier != label) or (ext and ext != path.suffix[1:]) or (
                    not classifier and label and re.search(r"(^|-)(sources|javadoc|kdoc)$", label)):
                ignored.append(key)
                continue
            item = {"path": key, "filename": path.name, "sha256": file_hash(path),
                    "classifier": label, "extension": path.suffix[1:], **archive_info(path, issues)}
            if item["sdk_class_prefixes"]:
                clues.add("candidate_contains_sdk_classes")
            if any(n.get("terms_clue") for n in item["notices"]):
                clues.add("candidate_notice_terms")
            if item["native_files"]:
                issues.add("native_code_review")
            artifacts.append(item)
    for item in artifacts:
        matches = [(v["name"], f.get("sha256")) for m in metadata for v in m["variants"]
                   for f in v["files"] if item["filename"] in (f.get("url"), f.get("name"))]
        item["matching_variants"] = sorted({name for name, sha in matches if not sha or sha == item["sha256"]})
        if any(sha and sha != item["sha256"] for _, sha in matches):
            issues.add("module_hash_conflict")
        if not item["notices"]:
            issues.add("no_notice_found_in_candidate")
    if not artifacts:
        issues.add("no_cached_binary_or_metadata_only")
    elif len(artifacts) > 1:
        issues.add("multiple_binary_candidates")
    elif artifacts[0]["classifier"] and not classifier:
        issues.add("classifier_not_in_tree")
    if clues:
        issues.add("sdk_or_terms_review")
    return {"kind": "module", "poms": poms, "module_metadata": metadata,
            "artifact_candidates": artifacts, "excluded_files": ignored,
            "review": sorted(issues), "sdk_or_terms_clues": sorted(clues)}


def project_record(selected, repo, requested):
    paths = []
    if selected == "project :TMessagesProj":
        paths = ["LICENSE", "TMessagesProj/build.gradle"]
    elif selected == "project :TMessagesProj_Modules:jlatexmath":
        paths = ["TMessagesProj_Modules/jlatexmath/" + f for f in ("LICENSE", "COPYING", "jlatexmath/build.gradle")]
    elif selected == "project :TMessagesProj_Modules:fluxmp4":
        paths = ["TMessagesProj_Modules/fluxmp4/build.gradle", "TMessagesProj_Modules/fluxmp4/isoparser-1.0.6.src.zip"]
    elif selected == "project :TMessagesProj_Modules:webrtc":
        paths = ["TMessagesProj_Modules/webrtc/build.gradle", "TMessagesProj/jni/voip/webrtc/LICENSE"]
    elif any(req.startswith("androidx.media3:") for req in requested) or selected.startswith(
            ("project :androidx.media3:", "project :media:")):
        paths = ["TMessagesProj_Modules/media/LICENSE", "TMessagesProj_Modules/media/settings.gradle"]
    docs = [{"path": p, "sha256": file_hash(repo / p)} for p in paths
            if repo and (repo / p).is_file() and repo in (repo / p).resolve().parents]
    return {"kind": "project", "source_context": docs, "review": ["project_sources_and_output_unverified"],
            "sdk_or_terms_clues": []}


def inventory(log, config, cache, repo):
    report, nodes = parse_tree(log, config)
    records = []
    for selected, requests in sorted(nodes.items()):
        item = (project_record(selected, repo, requests) if selected.startswith("project :")
                else module_record(selected, cache))
        records.append({"selected": selected, "requested": sorted(requests), **item})
    report["components"] = records
    report["review_queue"] = {r["selected"]: r["review"] for r in records if r["review"]}
    report["sdk_or_terms_hits"] = [r["selected"] for r in records if r["sdk_or_terms_clues"]]
    report["scope"] = ("Only selected dependency coordinates are evidenced by this tree. "
                       "Cache entries are candidates. No license or APK inclusion has been certified.")
    report["counts"] = {
        "modules": sum(r["kind"] == "module" for r in records),
        "projects": sum(r["kind"] == "project" for r in records),
        "candidate_archives": sum(len(r.get("artifact_candidates", [])) for r in records),
        "unknown_license": sum("license_declaration_unknown" in r["review"] for r in records),
        "without_cached_binary": sum("no_cached_binary_or_metadata_only" in r["review"] for r in records),
        "sdk_or_terms_hits": len(report["sdk_or_terms_hits"]),
        "review_queue": len(report["review_queue"]), "unresolved": len(report["unresolved"]),
    }
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--configuration", default=CONFIG)
    home = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle")
    parser.add_argument("--cache", type=Path, default=home / "caches/modules-2/files-2.1")
    parser.add_argument("--maven", type=Path, help="optional additional local Maven repository")
    parser.add_argument("--repo", type=Path, help="optional Mercurygram source tree")
    args = parser.parse_args()
    try:
        for path in (args.cache, args.maven, args.repo):
            if path and not path.is_dir():
                raise ValueError(f"missing directory: {path}")
        cache = Cache(args.cache.resolve(), args.maven.resolve() if args.maven else None)
        report = inventory(args.log.read_text(encoding="utf-8", errors="replace"), args.configuration,
                           cache, args.repo.resolve() if args.repo else None)
    except (OSError, ValueError) as e:
        print(f"runtime-inventory: {e}", file=sys.stderr)
        return 2
    print(json.dumps(report, indent=2, sort_keys=True, ensure_ascii=False))
    if not report["gradle_success"] or report["unresolved"]:
        print("Incomplete report. Check gradle_success and unresolved.", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
