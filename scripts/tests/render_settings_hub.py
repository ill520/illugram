# SPDX-License-Identifier: GPL-2.0-or-later
"""在临时测试源目录生成 Robolectric 用例，宿主设置行、开关、图标均取自固定源码。"""
import argparse
import os
from pathlib import Path
import re
from xml.etree import ElementTree

from test_settings_hub import JAVA, SettingsHubTest, patched_sources


def vector(path, source):
    node = ElementTree.fromstring(source)
    ns = "{http://schemas.android.com/apk/res/android}"
    scale = 24 / float(node.get(ns + "viewportWidth"))
    lines = [f"case R.drawable.{path}: canvas.scale({scale}f, {scale}f);"]
    for child in node.iter():
        if child.tag == "group":
            x, y = (float(child.get(ns + "translate" + axis, 0)) for axis in "XY")
            lines.append(f"canvas.translate({x}f, {y}f);")
        if child.tag == "path":
            data = child.get(ns + "pathData")
            if not re.fullmatch(r"[a-zA-Z0-9., +\-]+", data):
                raise ValueError(path)
            even = str(child.get(ns + "fillType") == "evenOdd").lower()
            if ns + "fillColor" in child.attrib:
                lines.append(f'draw(canvas, "{data}", {even}, 0f, Paint.Cap.BUTT);')
            width = float(child.get(ns + "strokeWidth", 0))
            if ns + "strokeColor" in child.attrib and width > 0:
                cap = child.get(ns + "strokeLineCap", "butt").upper()
                if cap not in {"BUTT", "ROUND", "SQUARE"}:
                    raise ValueError(path)
                lines.append(f'draw(canvas, "{data}", {even}, {width}f, Paint.Cap.{cap});')
    return "\n".join(lines + ["break;"])


def render_source(version="", focus=False):
    if version and not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9._-]*", version):
        raise ValueError("阶段名须以字母或数字开头，只能包含字母、数字、点、下划线或短横线")
    SettingsHubTest.setUpClass()
    home = SettingsHubTest.home
    # 只模拟构建变量和旧版本号，关于行的取值逻辑来自已应用补丁的宿主。
    value = re.search(r"case VERSION:\s+return value\(([^;]+)\);", SettingsHubTest.hub)
    if not value or (version and "BuildConfig.ILLGRAM_STAGE" not in value.group(1)):
        raise ValueError("宿主设置页尚未接入指定的阶段名，请先检查版本补丁顺序")
    cell = home[home.index("    public static class SettingCell "):home.index("    public static class SuggestionCell ")]
    entry = re.search(r"items.add\((SettingCell.Factory.of\(100,.*?\))\);", home, re.S).group(1)
    icons = sorted(set(re.findall(r"R.drawable.(\w+)", cell + entry)))
    switch, colors, *xml = patched_sources(
        JAVA + "org/telegram/ui/Components/Switch.java",
        JAVA + "org/telegram/ui/Components/IconBackgroundColors.java",
        *("TMessagesProj/src/main/res/drawable/" + icon + ".xml" for icon in icons))
    # 保留真实控件布局和绘制，隔离资源加载、动画计时和宿主数据源。
    switch = switch[switch.index("public class Switch "):].replace("public class Switch ", "public static class Switch ")
    switch = switch.replace("@Keep", "").replace("new BaseCell.RippleDrawableSafe", "new RippleDrawable")
    switch = re.sub(r"new BoolAnimator\(this, .*?\);", "new BoolAnimator();", switch)
    cell = cell.replace("org.telegram.ui.Components.Switch", "Switch")
    cell = cell.replace("iconView.setImageResource(icon);", "iconView.setImageBitmap(icon(icon));")
    parts = dict(CELL=cell.replace("@NonNull ", "").replace("@Nullable ", ""),
                 SWITCH=switch, COLORS=colors[colors.index("public enum "):], ENTRY=entry,
                 VERSION=version, VERSION_VALUE=value.group(1), FOCUS="@Test" if focus else "",
                 ICONS=", ".join(f"{key} = {n}" for n, key in enumerate(icons, 1)),
                 PATHS="\n".join(vector(i, x) for i, x in zip(icons, xml)))
    source = Path(__file__).with_name("SettingsRender.java.txt").read_text()
    for key, value in parts.items():
        source = source.replace("/*" + key + "*/", value)
    return source


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--version", default=os.getenv("FLUX_CANDIDATE_RUN", ""),
                        help="合成构建的阶段名，默认取 FLUX_CANDIDATE_RUN")
    parser.add_argument("--focus", action="store_true", help="附加 360dp 转写与关于行中英、浅深、标准及大字体合成图")
    args = parser.parse_args()
    try:
        source = render_source(args.version, args.focus)
    except ValueError as error:
        parser.error(str(error))
    (args.directory / "SettingsRender.java").write_text(source, encoding="utf-8")
