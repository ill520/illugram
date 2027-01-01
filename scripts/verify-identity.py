#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Read a fully patched MercurygramCore worktree. Check the two client-protection layers."""
import argparse
from hashlib import sha256
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

if not __debug__:
    raise SystemExit("Checks require Python assertions")
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("repo",type=Path)
args=parser.parse_args()
root=host=args.repo.resolve()
project=Path(__file__).resolve().parents[1]
here=project/"hosts/mercurygram"
assert subprocess.check_output(["git","-C",str(host),"rev-parse","HEAD"],text=True).strip()=="de8f1c5249ce884b834ccd611c411c0e8afc3dbf"
prefix = "TMessagesProj/src/main/"
ui = prefix + "java/org/telegram/ui/"
manifest = prefix + "AndroidManifest.xml"
ns = "{http://schemas.android.com/apk/res/android}"
patches = [here/"restore-protection.patch", here/"intro-branding.patch"]
paths = [line[6:] for patch in patches for line in patch.read_text().splitlines() if line.startswith("+++ b/")]
assert len(set(paths)) == len(paths) == 10

def launcher(tree):
    return [a for a in tree.findall("application/activity-alias")
            if any(c.get(ns+"name") == "android.intent.category.LAUNCHER"
                   for c in a.findall("intent-filter/category"))]

def routes(aliases):
    return [(a.get(ns+"name"), a.get(ns+"enabled"), a.get(ns+"targetActivity")) for a in aliases]

def check_launcher(tree, original):
    default = "org.telegram.messenger.DefaultIcon"
    target = "org.telegram.ui.LaunchActivity"
    defaults = [a for a in tree.findall("application/activity-alias") if a.get(ns+"name") == default]
    if len(defaults) != 1:
        raise SystemExit("AndroidManifest.xml 必须且只能声明一个 DefaultIcon 启动别名")
    alias = defaults[0]
    if alias.get(ns+"enabled") != "true" or alias.get(ns+"exported") != "true":
        raise SystemExit("DefaultIcon 必须显式设置 android:enabled 和 android:exported 为 true")
    if alias.get(ns+"targetActivity") != target:
        raise SystemExit(f"DefaultIcon 的 android:targetActivity 必须指向 {target}")
    if not any(any(a.get(ns+"name") == "android.intent.action.MAIN" for a in f.findall("action"))
               and any(c.get(ns+"name") == "android.intent.category.LAUNCHER" for c in f.findall("category"))
               for f in alias.findall("intent-filter")):
        raise SystemExit("DefaultIcon 必须在同一个 intent-filter 中声明 MAIN 动作和 LAUNCHER 类别")
    activities = [a for a in tree.findall("application/activity") if a.get(ns+"name") == target]
    if (len(activities) != 1 or activities[0].get(ns+"enabled", "true") != "true"
            or activities[0].get(ns+"exported") != "true"):
        raise SystemExit(f"清单必须声明唯一且启用的 {target}，并设置 android:exported 为 true")

    aliases = launcher(tree)
    if [a.get(ns+"name") for a in aliases if a.get(ns+"enabled", "true") == "true"] != [default]:
        raise SystemExit("六个启动别名中只允许启用 DefaultIcon")
    if any(a.get(ns+"targetActivity") != target for a in aliases):
        raise SystemExit(f"所有启动别名的 android:targetActivity 必须指向 {target}")
    if len(aliases) != 6 or routes(aliases) != routes(launcher(original)):
        raise SystemExit("请保留上游六个启动别名的名称、启用状态和目标，仅启用 DefaultIcon")
    if any(a.get(ns+"icon") is not None or a.get(ns+"roundIcon") is not None for a in aliases):
        raise SystemExit("启动别名应继承应用图标，请移除单独的 icon 和 roundIcon")


# Pinned official ChatActivity.java lines 38290-38301 with original whitespace.
official = "af1e46b3dfb905bb691dbd3966dfdb24a55dde4aad36155f469f31836c05d91d"
lines=(root/ui/"ChatActivity.java").read_bytes().splitlines(True)
assert any(sha256(b"".join(lines[i:i+12])).hexdigest()==official
           for i,line in enumerate(lines) if b"boolean noforwards = isPeerNoForwards()" in line)
for path in paths:
    assert all(x not in (root/path).read_text() for x in [".mg.messageDetailsMenu","ID_MESSAGE_DETAILS_MENU","OPTION_DETAILS","MessageDetailsActivity(", 'getBoolean("messageDetailsMenu"', 'getBoolean("mg_messageDetailsMenu"'])
print("OK official copy check, no details entry or preference read in modified files")
original=subprocess.check_output(["git","-C",str(host),"show","HEAD:"+manifest])
try:
    check_launcher(ET.parse(root/manifest), ET.fromstring(original))
except (OSError, ET.ParseError) as error:
    raise SystemExit(f"无法读取启动清单 {manifest}，请检查文件和 XML 格式。{error}") from None
control = (root/ui/"LauncherIconController.java").read_text()
assert "if (icon != LauncherIcon.DEFAULT)" in control and "setIcon(LauncherIcon.DEFAULT);" in control
assert "appIconSelectorRow = rowCount++" not in (root/ui/"ThemeActivity.java").read_text()
print("OK 6 launcher routes kept, 1 manifest default, all inherit brand, old selector hidden")
res = host/"TMessagesProj_App/src/main/res"
for kind in ["debug","release"]:
    app = ET.parse(host/"TMessagesProj/config"/kind/"AndroidManifest_SDK23.xml").find("application")
    assert [app.get(ns+"icon"),app.get(ns+"roundIcon")] == ["@mipmap/ic_launcher","@mipmap/ic_launcher_round"]
    label = app.get(ns+"label").split("/")[1]
    assert ET.parse(res/"values/fluxgram_brand.xml").find('string[@name="'+label+'"]').text == "illugram"
for icon in ["ic_launcher","ic_launcher_round"]:
    assert ET.parse(host/prefix/"res/mipmap-anydpi-v26"/(icon+".xml")).find("foreground").get(ns+"drawable") == "@mipmap/illgram_icon"
    assert (res/"mipmap-anydpi-v24"/(icon+".xml")).exists()
art = ET.parse(res/"drawable/ic_launcher_foreground.xml")
logo = ET.parse(project/"preview/res/drawable/flux.xml")
assert [x.get(ns+"pathData") for x in art.findall(".//path")] == [x.get(ns+"pathData") for x in logo.findall("path")[1:]]
for variant in ["values-v31","values-night"]:
    start = ET.parse(root/prefix/"res"/variant/"styles.xml").find('style[@name="Theme.TMessages.Start"]')
    assert start.find('item[@name="android:windowSplashScreenAnimatedIcon"]').text == "@mipmap/ic_launcher"
print("OK debug/release label+art, foreground vector paths match preview, day/night splash icon")
auth = ET.parse(host/prefix/"res/xml/auth.xml").getroot()
contacts = ET.parse(host/prefix/"res/xml/contacts.xml").findall("ContactsDataKind")
assert len(contacts) == 3
assert [auth.get(ns+k) for k in ("icon","smallIcon")] == ["@mipmap/ic_launcher"] * 2
assert all(entry.get(ns+"icon") == "@mipmap/ic_launcher" for entry in contacts)
service = (host/prefix/"java/org/telegram/messenger/voip/VoIPService.java").read_text()
assert service.count("setIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))") == 1
assert "R.drawable.ic_launcher_dr" not in service
print("OK account, contacts and call account use the app icon")
s=(root/ui/"IntroActivity.java").read_text()
assert not any(t in s for t in ["logoDrawable","Page1Title","Page1Message","telegram_logo","intro_tg_plane","ThemeColors.TELEGRAM_COLOR","lastLogoColor","SpannableStringBuilder","ImageSpan","Spanned."])
assert "Unofficial client for Telegram" in s and "welcomeIntro()," in s
assert all(t in s for t in ["illugram","非官方 Telegram 客户端","Telegram API","getDrawable(R.drawable.illugram_intro)","loadTexture(v -> Bitmap.createBitmap(dp(82), dp(74), Bitmap.Config.ARGB_8888), 21);","}, 22);","loadTexture(telegramMaskProvider, 23);","Intro.setTelegramTextures(textures[22], textures[21], textures[23])"])
print("欢迎页中英说明、应用图标和纹理位置通过")
expected = [p.get(ns+"pathData") for p in art.findall(".//path")]
assert len(expected) == 2 and expected[0].count("M") == 3 and expected[1].count("M") == 1
for icon in ("ic_launcher", "ic_launcher_round"):
    adaptive = ET.parse(host/prefix/"res/mipmap-anydpi-v26"/(icon+".xml"))
    assert adaptive.find("monochrome").get(ns+"drawable") == "@drawable/ic_launcher_foreground"
    full = ET.parse(res/"mipmap-anydpi-v24"/(icon+".xml"))
    assert full.getroot().tag == "bitmap" and full.getroot().get(ns+"src") == "@mipmap/illgram_icon_round"
# 桌面图标是位图，四档密度都要有两种形状，且不带拍摄或来源信息。
for density in ("hdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
    for icon in ("illgram_icon", "illgram_icon_round"):
        raw = (host/prefix/"res"/("mipmap-"+density)/(icon+".webp")).read_bytes()
        assert raw[:4] == b"RIFF" and raw[8:12] == b"WEBP" and not any(t in raw for t in (b"EXIF", b"XMP ", b"ICCP"))
welcome = (host/prefix/"res/drawable-nodpi/illugram_intro.webp").read_bytes()
assert welcome[:4] == b"RIFF" and welcome[8:12] == b"WEBP" and not any(t in welcome for t in (b"EXIF", b"XMP ", b"ICCP"))
notification = ET.parse(res/"drawable-anydpi-v24/notification.xml").findall(".//path")
assert [p.get(ns+"pathData") for p in notification] == expected
assert all(p.get(ns+"fillColor") == "#FFFFFF" for p in notification)
settings = (root/ui/"SettingsActivity.java").read_text()
assert "R.mipmap.ic_launcher" not in settings and "setCompoundDrawables(null, versionIcon" not in settings
assert "formatString(R.string.TelegramVersion, SettingsRegistry.APP_VERSION)" in settings
print("桌面圆方使用应用图标，系统单色和通知使用同一字印，设置页底部只有名称和版本号")
