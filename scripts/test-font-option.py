#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Verify only the opt-in font overlay. No host build or writes to the checkout."""
import hashlib, os, re, subprocess, sys, tempfile, zipfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
repo = Path(sys.argv[1]).resolve()
patch = root / "docs/validation/modules/Optional-system-fonts.patch"
sdk = Path(os.environ["ANDROID_HOME"])
bt = sdk / "build-tools" / os.environ.get("BUILD_TOOLS", "35.0.0")
pinned = "de8f1c5249ce884b834ccd611c411c0e8afc3dbf"
if subprocess.check_output(["git", "-C", repo, "rev-parse", "HEAD"], text=True).strip() != pinned:
    raise SystemExit("Use the pinned MercurygramCore checkout with the core patch applied.")
gradle = "TMessagesProj/build.gradle"
utilities = "TMessagesProj/src/main/java/org/telegram/messenger/AndroidUtilities.java"
helper = "TMessagesProj/src/main/java/it/belloworld/mercurygram/MgSystemFont.java"
if "case AndroidUtilities.TYPEFACE_ROBOTO_EXTRA_BOLD:" not in (repo / helper).read_text():
    raise SystemExit("System typeface helper missing")
with tempfile.TemporaryDirectory() as d:
    tmp = Path(d)
    for path in (gradle, utilities):
        (tmp / path).parent.mkdir(parents=True, exist_ok=True)
        (tmp / path).write_bytes((repo / path).read_bytes())
    def apply(*flags):
        subprocess.run(["git", "apply", "--whitespace=error-all", *flags, patch], cwd=tmp, check=True)
    apply("--check")
    apply()
    source = (tmp / utilities).read_text()
    body = source.split("public static Typeface getTypeface(String assetPath) {", 1)[1]
    before = body.split("if (SharedConfig.useSystemFont)", 1)[0]
    if "fonts/num.otf" not in before or "MgSystemFont.typefaceFor" not in before:
        raise SystemExit("Missing fallback in patched AndroidUtilities")
    pat = re.search("ignoreAssetsPattern '([^']+)'", (tmp/gradle).read_text()).group(1)
    names = {"num.otf", "rextrabold.ttf", "gram.ttf", "rmedium.ttf"}
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home()/".gradle"))/"caches/modules-2/files-2.1"
    def jar(key):
        choices = sorted((cache/key).glob("*/*.jar"))
        if not choices:
            raise SystemExit("Missing cached SDK tool " + key)
        return choices[0]
    cp = os.pathsep.join(str(jar(k)) for k in ("com.android.tools/sdk-common/32.5.2",
        "org.jetbrains.kotlin/kotlin-stdlib/2.4.21","com.google.guava/guava/33.4.0-jre",
        "com.android.tools/common/32.5.2"))
    (tmp/"Check.java").write_text("""import com.android.ide.common.resources.PatternBasedFileFilter;
class Check {
  public static void main(String[] args) {
    PatternBasedFileFilter f = new PatternBasedFileFilter(args[0]);
    for(int i=1;i<args.length;i++) if(!f.isIgnored(args[i],false)) System.out.println(args[i]);
  }
}
""")
    subprocess.run(["javac","-proc:none","-cp",cp,"Check.java"],cwd=tmp,check=True)
    (tmp/"AndroidManifest.xml").write_text('<manifest package="org.fluxgram.fixture"><application/></manifest>')
    for test, pattern in (("before", pat.split(":!num.otf")[0]), ("after", pat)):
        filtered = subprocess.check_output(["java","-cp",cp+os.pathsep+".","Check",pattern,*sorted(names)],
            cwd=tmp,text=True).splitlines()
        folder = tmp/test/"fonts"
        folder.mkdir(parents=True)
        for name in filtered:
            (folder / name).write_bytes(b"synthetic test placeholder")
        subprocess.run([bt/"aapt2","link","-I",sdk/"platforms/android-35/android.jar",
            "--manifest","AndroidManifest.xml","-A",test,"-o",test+".apk"],cwd=tmp,check=True)
        with zipfile.ZipFile(tmp/(test+".apk")) as z:
            retained = {x.split("/")[-1] for x in z.namelist() if x.startswith("assets/fonts/")}
        expected = names if test == "before" else names - {"num.otf","rextrabold.ttf"}
        if retained != expected:
            raise SystemExit("Unexpected packaging result "+repr(retained))
        print("PASS sdk-common 32.5.2 filter + AAPT2, synthetic", test, sorted(retained))
    apply("--reverse")
    for path in (gradle, utilities):
        if (tmp / path).read_bytes() != (repo / path).read_bytes():
            raise SystemExit("Patch round trip changed "+path)
    print("PASS two-file patch on",pinned,"and reversal in private copy")
    print("PATCH SHA-256",hashlib.sha256(patch.read_bytes()).hexdigest())
    print("No host build. No real fonts copied. Final APK layout and rendering remain untested.")
