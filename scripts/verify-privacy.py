#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Check the privacy patch offline, in a temporary copy of its pinned source files."""
import argparse
import importlib.util
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET

PIN = "de8f1c5249ce884b834ccd611c411c0e8afc3dbf"
PATCH = Path(__file__).resolve().parents[1] / "hosts/mercurygram/privacy.patch"
BASE = "TMessagesProj/src/main/"
MG = BASE + "java/it/belloworld/mercurygram/"
TG = BASE + "java/org/telegram/"
# 隐私补丁单独套用时仍是最初的标识，精简版最后一层换成正式标识。两个状态分别核对。
LAYER_PKG = "org.fluxgram.client"
PKG = "org.illugram.client"


def check(ok, why):
    if not ok:
        raise SystemExit("FAIL " + why)


def sibling(name):
    # Python -I omits the script directory. Never search the host checkout.
    path = Path(__file__).resolve().with_name(name + ".py")
    check(path.is_file() and not path.is_symlink(), "missing or linked verifier " + path.name)
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def rules(src, package=LAYER_PKG):
    combined = "\n".join(src.values())
    config = src[TG + "messenger/SharedConfig.java"]
    account = src[MG + "MgAccountConfig.java"]
    history = src[MG + "MgMessageHistory.java"]
    updater = src[MG + "MgUpdateChecker.java"]
    checks = {
        "history locked": "public final boolean savedMessagesHistory = false;" in account
            and 'getBoolean("savedMessagesHistory"' not in combined
            and "ID_SAVED_MESSAGES_HISTORY" not in combined,
        "storage inert": all(term not in history for term in
            ("SQLite", "readCursor", "insertWithOnConflict", "postRunnable", "NativeByteBuffer"))
            and re.search(r"isExcluded\([^)]*\)\s*\{\s*return true;", history),
        "manual legacy clear": "MgMessageHistory.hasLegacyFile()" in combined
            and combined.count("MgMessageHistory.getInstance().clearAll();") == 1,
        "protected screens": "public static final boolean disableSecureFlags = false;" in config
            and "toggleDisableSecureFlags" not in combined,
        "sponsored messages": "public static final boolean removeAdsAndProxySponsor = false;" in config
            and "toggleRemoveAdsAndProxySponsor" not in combined,
        "debug menus": "ID_MG_SECURE_FLAGS" not in combined
            and "ID_MG_ADS_PROXY_SPONSOR" not in combined,
        "embedded FCM absent": not any(item in combined for item in (
            "org.unifiedpush.android:embedded-fcm-distributor",
            "org.unifiedpush.android.embedded_fcm_distributor",
            "setMgEmbeddedFcmChosen", "com.google.android.gms", "MgEmbeddedFcmDistributor.isPlayDefault(")),
        "external push opt-in": 'getBoolean("mg_disableUnifiedPush", true)' in config
            and 'public static String unifiedPushGateway = "";' in config,
        "updater disabled": "boolean canSelfInstall() { return false; }" in updater
            and "boolean hasPluginInstallPath() { return false; }" in updater
            and "checkInternal(force, null)" not in updater,
        "package": ("APP_PACKAGE=" + package + "\n") in src["gradle.properties"],
        "account namespace": src[TG + "messenger/ContactsController.java"].count('"' + package + '"') == 5,
        "signing": src["TMessagesProj_App/build.gradle"].count(
            "signingConfig = project.hasProperty('RELEASE_STORE_FILE') ? signingConfigs.release : null") == 2,
    }
    ns = "{http://schemas.android.com/apk/res/android}"
    manifest = ET.fromstring(src[BASE + "AndroidManifest.xml"])
    checks["no package installer"] = all(
        item.get(ns + "name") != "android.permission.REQUEST_INSTALL_PACKAGES"
        for item in manifest.findall("uses-permission"))
    checks["no embedded receiver"] = all(
        "MgEmbeddedFcmDistributor" not in item.get(ns + "name", "")
        for item in manifest.findall("application/receiver"))
    authorities = {i.get(ns + "authorities") for i in manifest.findall("application/provider")}
    checks["provider isolation"] = all("${applicationId}." + suffix in authorities
        for suffix in ("provider", "notification_image_provider", "call_sound_provider"))
    for name in ("auth", "sync_contacts"):
        xml = ET.fromstring(src[BASE + "res/xml/" + name + ".xml"])
        checks[name] = xml.get(ns + "accountType") == package
    return {label for label, ok in checks.items() if not ok}, len(checks)


# Parse without symbol resolution. Separately execute the actual patched history adapter
# with fake message types and a context that rejects any attempted database access.
PARSER = """
import com.sun.source.util.JavacTask;
import javax.tools.*;
import java.util.Arrays;
class Parse {
  public static void main(String[] files) throws Exception {
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
    try (StandardJavaFileManager fm = compiler.getStandardFileManager(
        diagnostics, null, java.nio.charset.StandardCharsets.UTF_8)) {
      JavacTask task = (JavacTask)compiler.getTask(null, fm, diagnostics, Arrays.asList("-proc:none"),
          null, fm.getJavaFileObjects(files));
      task.parse();
      for (Diagnostic<?> d : diagnostics.getDiagnostics())
        if (d.getKind() == Diagnostic.Kind.ERROR) throw new AssertionError(d);
    }
  }
}
"""
FIXTURES = {
    "TLRPC.java": "package org.telegram.tgnet; public class TLRPC {public static class Message {}}",
    "ApplicationLoader.java": """
package org.telegram.messenger;
public class ApplicationLoader {
  public static ApplicationLoader applicationContext = new ApplicationLoader();
  public java.io.File getDatabasePath(String name) {throw new AssertionError("unexpected lookup");}
  public boolean deleteDatabase(String name) {throw new AssertionError("unexpected delete");}
}""",
    "HistoryCheck.java": """
import it.belloworld.mercurygram.MgMessageHistory;
import org.telegram.tgnet.TLRPC;
import java.util.*;
public class HistoryCheck {
  public static void main(String[] args) {
    MgMessageHistory h = MgMessageHistory.getInstance();
    TLRPC.Message m = new TLRPC.Message();
    for (long id : new long[]{123L, -234L, (1L << 62) | 12L}) {
      assert MgMessageHistory.isExcluded(id, m) && MgMessageHistory.isExcluded(id, null);
      ArrayList<Integer> ids = new ArrayList<>(Collections.singletonList(4));
      h.markRemote(id, ids);
      h.archiveDeleted(0, id, ids);
      h.archiveEditsBefore(0, id, new ArrayList<>(Collections.singletonList(m)));
      assert h.takeRemote(id).isEmpty() && h.getEntries(0, id).isEmpty();
      assert h.getDeletedEntries(0, id).isEmpty() && h.getMidsForDialog(0, id, true).isEmpty();
      assert h.getEditHistoryFor(0, id, 4).isEmpty();
    }
  }
}"""
}


def java_tests(tmp, files):
    check(shutil.which("javac") and shutil.which("java"), "JDK 17+ required for --java")
    for name, code in dict(FIXTURES, Parse=PARSER).items():
        (tmp / (name if name.endswith(".java") else "Parse.java")).write_text(code, encoding="utf-8")
    run = lambda *args: subprocess.run(args, cwd=tmp, check=True)
    run("javac", "-J-XX:TieredStopAtLevel=1", "-encoding", "UTF-8", "-d", ".", "Parse.java",
        *FIXTURES, MG + "MgMessageHistory.java")
    run("java", "-XX:TieredStopAtLevel=1", "-cp", ".", "Parse",
        *(path for path in files if path.endswith(".java")))
    run("java", "-XX:TieredStopAtLevel=1", "-ea", "-cp", ".", "HistoryCheck")
    print("PASS Java syntax and simulated history API. No host linking or device test.")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("repo", type=Path)
    cli.add_argument("--installed", action="store_true", help="Also compare the patched working files")
    cli.add_argument("--java", action="store_true", help="Parse Java and exercise storage stub with JDK 17+")
    cli.add_argument("--without-widgets", action="store_true", help="Compare the complete reduced overlay")
    args = cli.parse_args()
    repo = args.repo.resolve()
    # Use git show on the commit, never checkout, update the index, or load API_KEYS.
    def source(*args):
        return subprocess.check_output(["git", "-C", str(repo), *args])
    check(source("rev-parse", "HEAD").decode("utf-8").strip() == PIN, "wrong Mercurygram revision")
    paths = re.findall(r"^diff --git a/(\S+) b/\1$", PATCH.read_text(encoding="utf-8"), re.M)
    check(len(set(paths)) == len(paths) == 17, "unexpected patch targets")
    check(all(not Path(p).is_absolute() and ".." not in Path(p).parts for p in paths), "unsafe path")
    with tempfile.TemporaryDirectory(prefix="fluxgram-privacy-") as td:
        tmp = Path(td)
        for path in paths:
            dst = tmp / path
            dst.parent.mkdir(parents=True, exist_ok=True)
            dst.write_bytes(source("show", PIN + ":" + path))

        def snapshot():
            return {p: (tmp / p).read_text(encoding="utf-8") for p in paths}

        before = snapshot()
        issues, total = rules(before)
        check({"history locked", "protected screens", "embedded FCM absent",
               "sponsored messages", "package", "updater disabled"} <= issues, "missing negative controls")

        def patch(*options):
            env = dict(os.environ, GIT_CEILING_DIRECTORIES=str(tmp.parent))
            for var in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE"):
                env.pop(var, None)
            subprocess.run(["git", "apply", "--whitespace=error-all", *options, str(PATCH)],
                           cwd=tmp, env=env, check=True)
        patch("--check")
        patch()
        issues, total = rules(snapshot())
        check(not issues, "failed " + ", ".join(sorted(issues)))
        if args.installed and args.without_widgets:
            mg_layers = sibling("mg_layers")
            prompt_overlay = sibling("prompt_overlay")
            mg_layers.verify_core(repo)
            prompt_overlay.verify(repo)
            issues, total = rules({path: (repo / path).read_text(encoding="utf-8") for path in paths}, PKG)
            check(not issues, "Installed privacy regression: " + ", ".join(sorted(issues)))
        elif args.installed:
            for path in paths:
                check((repo / path).read_bytes() == (tmp / path).read_bytes(), "working file differs " + path)
        if args.java:
            java_tests(tmp, paths)
        patch("--reverse", "--check")
        patch("--reverse")
        check(snapshot() == before, "round-trip mismatch")
        print(f"PASS {total} source checks, {len(paths)} files, apply and reverse" +
              (", installed files checked" if args.installed else ""))


if __name__ == "__main__":
    main()
