#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""离线合成验收。持重活锁后运行，参数见 --help。无 adb、网络或外部字体依赖。"""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tempfile

from mercury_sources import jdk_bin
from render_settings_hub import render_source


HERE = Path(__file__).resolve().parent
UI = HERE.parents[1] / "android/src/org/fluxgram/ui"
PAGES = ("设置首页", "illugram 设置", "聊天效率增强", "防误发与本机草稿", "消息手势增强", "上传加速与影音增强",
         "界面自定义", "隐私防护增强", "多账号与推送", "导出、保险箱与搬家",
         "搜索防撤回", "全部", "未读", "提到我", "群组", "私聊", "未静音")
MODES = {f"{lang}-{mode}": (f"{language} · {name}", width)
         for lang, language in (("zh", "中文"), ("en", "英文"))
         for mode, name, width in (("light", "浅色 411dp", 411), ("dark", "深色 411dp", 411),
                                   ("360", "浅色 360dp", 360), ("large", "大字 1.45×", 411))}
JAVA_MODES = ",".join(f'"{mode}"' for mode in MODES)


def substitute(source, old, new):
    if source.count(old) != 1:
        raise ValueError(f"渲染模板已变化，需检查标记 {old}")
    return source.replace(old, new)


def settings_source(source):
    # 仅在临时目录扩充原用例的环境和采图步骤，原断言全部照跑。
    for old, new in [
        ('"light","dark","360","large","english"', JAVA_MODES),
        ('mode.equals("dark")', 'mode.endsWith("dark")'),
        ('!mode.equals("english")', 'mode.startsWith("zh")'),
        ('mode.equals("360")', 'mode.endsWith("360")'),
        ('RuntimeEnvironment.setFontScale(mode.equals("large")?1.45f:1f);',
         '''RuntimeEnvironment.setQualifiers((zh ? "zh-rCN" : "en-rUS") + "-w" + width
          + "dp-h891dp-" + (dark ? "night" : "notnight") + "-mdpi");
      RuntimeEnvironment.setFontScale(mode.endsWith("large")?1.45f:1f);'''),
        ('new String[]{"", "防撤回"}', 'new String[]{"", zh ? "防撤回" : "recall"}'),
    ]:
        source = substitute(source, old, new)
    frames = (HERE / "qa_screens_settings.java.txt").read_text(encoding="utf-8")
    legacy = '\n        b.recycle();'
    save = '        save(list,mode);'
    if (legacy in source) == (save in source):
        raise ValueError("渲染模板已变化，无法唯一确定设置长图的保存位置")
    if legacy in source:
        return substitute(source, legacy, '\n' + frames + legacy)

    # 新模板与焦点图共用 save。只为完整设置页传入采图回调，复用回收前的同一张长图。
    signature = '  private static void save(LinearLayout list,String mode) throws IOException {'
    source = substitute(source, signature, '''  private interface Frames { void capture(Bitmap b) throws IOException; }
''' + signature + '''
    save(list,mode,null);
  }
  private static void save(LinearLayout list,String mode,Frames frames) throws IOException {''')
    draw = '      list.draw(new Canvas(b));'
    source = substitute(source, draw, draw + '\n      if (frames!=null) frames.capture(b);')
    return substitute(source, save, '        save(list,mode,b -> {\n' + frames + '\n        });')


def write_index(output):
    frames = output / "frames"
    matrix = {f"{mode}-{index:02d}.png": (index, name, label, width)
              for index, name in enumerate(PAGES)
              for mode, (label, width) in MODES.items()}
    difference = set(matrix) ^ {p.name for p in frames.glob("*.png")}
    if difference:
        raise ValueError("截图矩阵缺图或混入额外图片 " + ", ".join(sorted(difference)[:3]))
    hashes = {}
    rows = ["编号\t页面\t场景\t宽度dp\t每dp像素\t文件\t合成来源\tSHA256"]
    for filename, (index, name, label, width) in matrix.items():
        digest = hashlib.sha256((frames / filename).read_bytes()).hexdigest()
        if digest in hashes:
            raise ValueError(f"截图重复 {filename} 和 {hashes[digest]}")
        hashes[digest] = filename
        density, source = (1, "宿主控件与合成容器") if index < 11 else (2, "真实筛选与Java2D示意")
        rows.append(f"{index:02d}\t{name}\t{label}\t{width}\t{density}\t{filename}\t{source}\t{digest}")
    (output / "matrix.tsv").write_text("\n".join(rows) + "\n", encoding="utf-8")
    return len(matrix)


def runtime(review, android):
    ui = review / "Fluxgram/main/build/ui"
    sdks = ui / "robolectric-sdks"
    cache = review / "work/gradle/caches/modules-2/files-2.1"
    jars = sorted(p for p in cache.rglob("*.jar") if "-sources" not in p.name and "android-all" not in p.name)
    aars = sorted((ui / "aar-classes").glob("*.jar"))
    if not android.is_file() or not aars or not any(sdks.glob("android-all-instrumented-14-*.jar")) \
            or not any(p.name.startswith("robolectric-") for p in jars):
        raise ValueError("请核对本地 SDK 的 android.jar、离线验收目录和 Robolectric API 34 缓存")
    return sdks, os.pathsep.join(map(str, [*jars, *aars, android]))


def capture(output, work, sdks, cp):
    jdk = jdk_bin()
    settings = work / "SettingsRender.java"
    settings.write_text(settings_source(render_source()), encoding="utf-8")
    sources = [UI / (name + ".java") for name in ("SettingsRegistry", "SettingsHub", "NativeMenu", "UiText")]
    subprocess.run([jdk / "javac", "-proc:none", "-encoding", "UTF-8", "--release", "8",
                    "-cp", cp, "-d", work, settings, *sources], check=True)
    frames = output / "frames"
    frames.mkdir()
    java = [jdk / "java", "-ea", "-XX:-UsePerfData", "-Djava.awt.headless=true", f"-Djava.io.tmpdir={work}"]
    subprocess.run([*java, "-Xmx960m", "-Drobolectric.offline=true", f"-Drobolectric.dependency.dir={sdks}",
                    f"-Dqa.frames={frames}", "-cp", str(work) + os.pathsep + cp,
                    "org.junit.runner.JUnitCore", "org.fluxgram.ui.SettingsRender"], check=True)
    # 用 B3 原有入口编译并执行真实绑定与宿主 Probe，避免另写筛选规则。
    preview = work / "preview"
    preview.mkdir()
    home = (HERE / "qa_screens_home.java.txt").read_text(encoding="utf-8")
    (preview / "HomeFilterRender.java").write_text(substitute(home, "/*MODES*/", JAVA_MODES), encoding="utf-8")
    env = dict(os.environ, ILLGRAM_B3_RENDER=str(preview), TMPDIR=str(work))
    env.pop("ILLGRAM_B3_HOST", None)
    env.pop("ILLGRAM_B3_BASELINE", None)
    subprocess.run([sys.executable, "-B", "-m", "unittest",
                    "test_home_filters.HomeFiltersTest.test_synthetic_chats"], cwd=HERE, env=env, check=True)
    for image in preview.glob("*.png"):
        if (frames / image.name).exists():
            raise ValueError(f"重复截图编号 {image.name}")
        image.rename(frames / image.name)
    count = write_index(output)
    subprocess.run([*java, "-Xmx384m", HERE / "qa_screens_overview.java", output], check=True)
    print(f"合成截图 {count} 张，见 frames、matrix.tsv 和 overview.png。仍需人工逐张核对。")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--review-root", required=True, type=Path, help="包含 Fluxgram/main 和 work/gradle 的离线验收目录")
    parser.add_argument("--android-jar", required=True, type=Path, help="Android SDK 36 的 android.jar")
    parser.add_argument("--output", required=True, type=Path, help="新的输出目录，禁止覆盖旧证据")
    args = parser.parse_args()
    output = args.output.resolve()
    try:
        sdks, cp = runtime(args.review_root.resolve(), args.android_jar.resolve())
        if output.exists():
            raise ValueError("输出目录已存在，请另选新目录")
        output.mkdir(parents=True)
        with tempfile.TemporaryDirectory(dir=output) as folder:
            tempfile.tempdir = folder
            capture(output, Path(folder), sdks, cp)
    except subprocess.CalledProcessError as exc:
        parser.exit(1, f"截图失败，{Path(exc.cmd[0]).name} 退出码为 {exc.returncode}，请检查上方首条报错。\n")
    except (ValueError, RuntimeError, OSError) as exc:
        parser.exit(1, f"截图失败，{exc}\n")


if __name__ == "__main__":
    main()
