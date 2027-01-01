#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Compare the selected Gradle artifact view with the dependency tree, cache and optionally the APK."""
import argparse
import hashlib
import importlib.util
import io
import json
import os
from pathlib import Path
import struct
import sys
import zipfile


def tool(name):
    spec = importlib.util.spec_from_file_location(name, Path(__file__).with_name(name + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def sha(raw):
    return hashlib.sha256(raw).hexdigest()


def class_names(z):
    return {f[:-6].replace("/", ".") for f in z.namelist() if f.endswith(".class")
            and not f.startswith("META-INF/") and f.split("/")[-1] != "module-info.class"}


def analyze(inventory, resolved, cache, apk=None):
    if (inventory["configuration"] != resolved["configuration"] or not inventory["gradle_success"]
            or inventory["unresolved"] or not resolved["artifacts"]):
        raise ValueError("Missing or inconsistent Gradle input")
    records = {x["selected"]: x for x in inventory["components"]}
    actual = set(resolved["selected"]) - {resolved["app"]}
    problems, review, external, native_parts = [], {}, [], {}
    if actual != set(records):
        problems.append({"only_in_tree": sorted(records.keys() - actual),
                         "only_in_resolver": sorted(actual - records.keys())})
    if inventory["sdk_or_terms_hits"]:
        problems.append({"sdk_or_terms_hits": inventory["sdk_or_terms_hits"]})
    if apk:
        dex_names = tool("audit-apk").dex_classes
        classes = set()
        with zipfile.ZipFile(apk) as z:
            for n in z.namelist():
                if n.endswith(".dex"):
                    classes.update(dex_names(z.read(n)))
    delivered = set()
    identities = {}
    # The resolver can return the same file via several variants in either order.
    for entry in sorted(resolved["artifacts"], key=lambda e: (e["selected"], e["filename"], e["variant"])):
        coord, name, fingerprint = entry["selected"], entry["filename"], entry["sha256"]
        identity = (coord, name)
        if identity in identities:
            # AndroidX core is also selected via an ad-hoc variant. Keep both origins but
            # count the file once only after checking its exact bytes and length.
            first, item = identities[identity]
            if fingerprint != first["sha256"] or entry["size"] != first["size"]:
                raise ValueError("Conflicting bytes for " + repr(identity))
            if entry["variant"] in item["variants"]:
                raise ValueError("Duplicate variant for " + repr(identity))
            item["variants"].append(entry["variant"])
            continue
        doc = records.get(coord)
        if doc is None or doc["kind"] != "module":
            problems.append({"unknown_artifact": identity})
            continue
        matches = [candidate for candidate in doc["artifact_candidates"]
                   if candidate["sha256"] == fingerprint and candidate["filename"] == name]
        if len(matches) != 1:
            problems.append({"unmatched_artifact": identity, "count": len(matches)})
            continue
        candidate = matches[0]
        local = candidate["path"]
        if not local.startswith("gradle/"):
            raise ValueError("Use the same Gradle cache that produced the report")
        file = (cache / local[len("gradle/"):]).resolve()
        if cache.resolve() not in file.parents:
            raise ValueError("Artifact path outside given cache")
        raw = file.read_bytes()
        if sha(raw) != fingerprint or len(raw) != entry["size"]:
            raise ValueError("Artifact changed " + name)
        delivered.add(coord)
        declarations = sorted({lic["name"] for p in doc["poms"] for lic in p["licenses"]})
        if not declarations or candidate["sdk_class_prefixes"]:
            problems.append({"license_or_sdk": coord})
        item = dict(selected=coord, filename=name, sha256=fingerprint, variant=entry["variant"],
                    variants=[entry["variant"]], declared_licenses=declarations, notice_files=len(candidate["notices"]))
        identities[identity] = (entry, item)
        with zipfile.ZipFile(io.BytesIO(raw)) as z:
            class_set = class_names(z)
            if name.endswith(".aar"):
                for part in z.namelist():
                    if part == "classes.jar" or (part.startswith("libs/") and part.endswith(".jar")):
                        with zipfile.ZipFile(io.BytesIO(z.read(part))) as classes_jar:
                            class_set.update(class_names(classes_jar))
            for part in candidate["native_files"]:
                if not part.startswith("jni/arm64-v8a/"):
                    continue
                target = "lib/" + part[len("jni/"):]
                if target in native_parts:
                    raise ValueError("Two providers for " + target)
                contents = z.read(part)
                check = dict(source=coord, sha256=sha(contents))
                if apk:
                    with zipfile.ZipFile(apk) as installed:
                        if target not in installed.namelist():
                            problems.append({"missing_native": target})
                        else:
                            packaged = installed.read(target)
                            check["apk_sha256"] = sha(packaged)
                            sections = tool("verify-native").section_hashes
                            check["same_loadable_sections"] = sections(contents) == sections(packaged)
                            if not check["same_loadable_sections"]:
                                problems.append({"different_native": target})
                native_parts[target] = check
        item["input_class_names"] = len(class_set)
        if apk:
            item["same_name_in_dex"] = len(class_set & classes)
        reasons = list(doc["review"])
        if any("Eclipse" in text for text in declarations):
            reasons.append("check_epl_and_gpl_compatibility")
        if reasons:
            review[coord] = sorted(set(reasons))
        external.append(item)
    metadata = sorted(c for c, doc in records.items() if doc["kind"] == "module" and c not in delivered)
    local_projects = sorted(c for c, doc in records.items() if doc["kind"] == "project")
    totals = dict(module_coordinates=len(delivered), selected_files=len(external),
                  artifact_variants=len(resolved["artifacts"]),
                  modules_without_direct_file=len(metadata), local_projects=len(local_projects),
                  arm64_external_libraries=len(native_parts))
    return dict(configuration=resolved["configuration"], counts=totals, local_projects=local_projects,
                modules_without_direct_file=metadata, external_files=external, arm64=native_parts,
                review=review, problems=problems, tree_sha256=inventory["tree_sha256"],
                apk_sha256=tool("runtime-inventory").file_hash(apk) if apk else None,
                scope=("Runtime input selection and name overlap only. A matching name does not prove code "
                       "identity. D8, desugaring, Jetifier and shrinking can change names or remove definitions. "
                       "Local projects and native build inputs need separate auditing. POMs are declarations."))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inventory", type=Path)
    parser.add_argument("resolved", type=Path)
    parser.add_argument("--apk", type=Path)
    home = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle")
    parser.add_argument("--cache", type=Path, default=home / "caches/modules-2/files-2.1")
    args = parser.parse_args()
    try:
        report = analyze(json.loads(args.inventory.read_text(encoding="utf-8")),
                         json.loads(args.resolved.read_text(encoding="utf-8")), args.cache, args.apk)
    except (OSError, ValueError, KeyError, TypeError, IndexError, AttributeError, struct.error,
            zipfile.BadZipFile, RuntimeError, EOFError) as exc:
        print("runtime-proof: 无法核对运行时输入，请检查两份 JSON、缓存文件与 APK。",
              type(exc).__name__, file=sys.stderr)
        raise SystemExit(2)
    print(json.dumps(report, indent=2, ensure_ascii=False, sort_keys=True))
    if report["problems"]:
        raise SystemExit(2)
