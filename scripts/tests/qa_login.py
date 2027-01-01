#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""在新建的离线空白 AVD 上拍欢迎页和空白手机号页。只点击已识别的欢迎页控件。"""
import argparse
import hashlib
from pathlib import Path
import re
import signal
import struct
import subprocess as sp
import sys
import tempfile
import time
import zlib

from qa_candidate import PACKAGE, compatible, inspect, require
from qa_upgrade import Device, HERE, IMAGE, NAME, exclusive, jdk


WIDTH, HEIGHT = 1080, 2340
# 宽度取物理像素 × 160 / 密度。大字仅指系统缩放，宿主固定 dp 的文字可能保持原样。
MODES = (('light', '浅色 411dp', 420, '1.0', False),
         ('dark', '深色 411dp', 420, '1.0', True),
         ('360', '浅色 360dp', 480, '1.0', False),
         ('large', '大字 1.45× 360dp', 480, '1.45', False))
LANGUAGES = (('zh', '中文'), ('en', '英文'))


def pixels(raw):
    offset = len(raw) - WIDTH * HEIGHT * 4
    require(offset in (12, 16) and struct.unpack_from('<III', raw) == (WIDTH, HEIGHT, 1),
            '只支持 1080×2340 的 RGBA 模拟器画面。')
    return memoryview(raw)[offset:]


def png(frame):
    # 对判定通过的同一帧无损编码，避免二次截图落在过渡动画上。
    def chunk(kind, data):
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))
    encoder = zlib.compressobj(3)
    data = b''.join(encoder.compress(b'\0' + frame[y:y + WIDTH * 4])
                    for y in range(0, len(frame), WIDTH * 4)) + encoder.flush()
    header = struct.pack('>IIBBBBB', WIDTH, HEIGHT, 8, 6, 0, 0, 0)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', header) + chunk(b'IDAT', data) + chunk(b'IEND', b'')


def identify(frame):
    """结合两侧背景、首屏图标、宽按钮、登录页右侧圆按钮判定。过渡帧返回 None。"""
    def rgb(x, y):
        pos = (y * WIDTH + x) * 4
        return frame[pos:pos + 3]

    def blue(x, y):
        r, g, b = rgb(x, y)
        return b > r + 55 and g > r + 20

    margins = [sum(rgb(x, y)) for x, y in ((90, 860), (990, 860), (54, 500), (60, 1460))]
    dark = sum(15 < v < 315 for v in margins) >= 3
    if not dark and sum(v > 660 for v in margins) < 3:
        return None
    stripe = [y for y in range(1800, 2190, 5)
              if sum(blue(x, y) for x in range(100, 980, 10)) > 54]
    logo = sum(blue(x, y) for x in range(260, 820, 10) for y in range(425, 945, 10))
    if stripe and 80 <= stripe[-1] - stripe[0] <= 175 and len(stripe) >= 17 and logo > 550:
        icon = [(x, y) for x in range(870, 1060, 4) for y in range(105, 365, 4) if blue(x, y)]
        if len(icon) >= 20:
            tx = sum(x for x, _ in icon) // len(icon)
            ty = sum(y for _, y in icon) // len(icon)
            return 'start', dark, (tx, ty), (WIDTH // 2, (stripe[0] + stripe[-1]) // 2)
    if not stripe and logo < 120:
        circle = [(x, y) for x in range(785, 1060, 6) for y in range(1200, 2180, 6) if blue(x, y)]
        if len(circle) > 240:
            xs, ys = zip(*circle)
            if 90 <= max(xs) - min(xs) <= 210 and 90 <= max(ys) - min(ys) <= 210:
                return 'login', dark, None, None
    return None


def foreground(device):
    device.ready()
    require(device.shell('settings', 'get', 'global', 'airplane_mode_on') == '1'
            and device.shell('settings', 'get', 'global', 'wifi_on') == '0', '模拟器不再离线，停止。')
    # 仅取焦点窗口的包名判断，不读界面树或文字。
    focus = device.shell("dumpsys window | grep -m 1 'mCurrentFocus=' || true")
    return re.search(r'^\s*mCurrentFocus=Window\{\S+\s+u\d+\s+' + re.escape(PACKAGE)
                     + r'/[\w.$]+(?=\s|\})', focus) is not None


def wait_page(device, page, dark=None):
    previous = None
    for _ in range(15):
        time.sleep(.65)
        if not foreground(device):
            previous = None
            continue
        raw = sp.check_output([*device.command, 'exec-out', 'screencap'], env=device.env,
                              stderr=sp.PIPE, timeout=20)
        frame = pixels(raw)
        state = identify(frame)
        if (state and state[:2] == previous and state[0] == page
                and (dark is None or state[1] == dark) and foreground(device)):
            return state, frame
        previous = state[:2] if state else None
    raise ValueError('未确认稳定的欢迎页或空白手机号页及指定主题，停止点击。')


def tap(device, center):
    require(foreground(device), '目标应用已离开前台，停止点击。')
    device.shell('input', 'tap', str(center[0]), str(center[1]))


def launch(device, entry, density, scale, dark):
    device.ready()
    device.shell('am', 'force-stop', PACKAGE)
    device.shell('wm', 'density', str(density))
    device.shell('settings', 'put', 'system', 'font_scale', scale)
    device.shell('cmd', 'uimode', 'night', 'yes' if dark else 'no')
    time.sleep(2)
    require(device.shell('wm', 'density').split()[-1:] == [str(density)]
            and device.shell('settings', 'get', 'system', 'font_scale') == scale,
            '模拟器屏幕密度或字号未生效。')
    for attempt in range(2):
        device.ready()
        status = device.adb('shell', 'am', 'start', '-W', '-n', entry, timeout=75)
        if (re.findall(r'^Status:\s*(\S+)', status, re.M) == ['ok']
                and re.search(r'^Activity:\s*' + re.escape(PACKAGE) + '/', status, re.M)):
            return
        if attempt == 0:
            print('首次启动未确认，等待系统服务后再启动一次。', flush=True)
            time.sleep(4)
            require(all(device.shell('service', 'check', service).endswith(': found')
                        for service in ('activity', 'settings', 'window', 'package')), '模拟器系统服务未就绪。')
            device.shell('am', 'force-stop', PACKAGE)
    raise ValueError('两次均未确认应用启动成功，不执行点击。')


def walk(device, output, tag, dark):
    state, frame = wait_page(device, 'start')
    if state[1] != dark:
        tap(device, state[2])
        state, frame = wait_page(device, 'start', dark)
    (output / (tag + '-start.png')).write_bytes(png(frame))
    tap(device, state[3])
    _, login = wait_page(device, 'login', dark)
    (output / (tag + '-login.png')).write_bytes(png(login))
    # 到手机号页立即停止，绝不点击表单、下一步或键盘。
    device.shell('am', 'force-stop', PACKAGE)


SHEET = """
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
class LoginSheet {
    public static void main(String[] a) throws Exception {
        BufferedImage sheet = new BufferedImage(1780, 1080, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics();
        g.setColor(new Color(0xe6edf5)); g.fillRect(0,0,sheet.getWidth(),sheet.getHeight());
        g.setColor(new Color(0x1a3546));
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font("Dialog", Font.BOLD, 29));
        if (g.getFont().canDisplayUpTo("欢迎登录中文") != -1) throw new Exception("缺少中文字体");
        g.drawString("illugram  /  " + a[0] + "      Android 14 空白模拟器实拍    ·    大字 1.45 倍    ·    未输入手机号", 24, 43);
        g.setFont(new Font("Dialog", Font.BOLD, 17));
        for (int i=0; i<16; i++) {
            int x=24+218*(i%8), y=86+506*(i/8);
            g.drawString(a[1+2*i], x, y);
            BufferedImage picture = ImageIO.read(new File(a[2+2*i]));
            if (picture.getWidth()!=1080 || picture.getHeight()!=2340) throw new Exception("画幅不符");
            g.drawImage(picture, x, y+12, 204, 442, null);
            picture.flush();
        }
        g.dispose();
        if (!ImageIO.write(sheet, "png", new File("overview.png"))) throw new Exception("PNG 写入失败");
    }
}
"""


def overview(stage, digest, output, tmp):
    args = []
    lines = ['阶段包\tAPK摘要\t页面\t语言\t场景\t密度\t系统字号\t文件\tSHA256']
    for lang, label in LANGUAGES:
        for mode, scene, density, scale, _ in MODES:
            for page, title in (('start', '欢迎页'), ('login', '手机号页')):
                name = f'{lang}-{mode}-{page}.png'
                sha = hashlib.sha256((output / name).read_bytes()).hexdigest()
                lines.append(f'{stage}\t{digest}\t{title}\t{label}\t{scene}\t{density}\t{scale}\t{name}\t{sha}')
                args += [f'{label} {title} {scene.replace("1.45× ", "")}', name]
    source = tmp / 'LoginSheet.java'
    source.write_text(SHEET, encoding='utf-8')
    sp.run(['java', '-Djava.awt.headless=true', '-Xmx256m', source, stage, *args],
           cwd=output, timeout=60, check=True, stderr=sp.PIPE)
    (output / 'matrix.tsv').write_text('\n'.join(lines) + '\n', encoding='utf-8')


def run(args, tmp):
    work, sdk = args.work.resolve(), args.sdk.resolve()
    require((sdk / IMAGE / 'system.img').is_file(), '请准备 Android 34 ARM64 离线模拟器镜像。')
    tools = work / 'sdk/build-tools/36.0.0'
    build = work / 'qa23/repo/Fluxgram/build'
    item = inspect(build / ('candidate-' + args.stage) / NAME, tools)
    compatible(inspect(build / 'candidate-xiaomi25a' / NAME, tools), item)
    output = args.output.resolve()
    output.mkdir(parents=True)
    for lang, _ in LANGUAGES:
        print(lang, '启动专用空白模拟器', flush=True)
        with tempfile.TemporaryDirectory(dir=tmp) as folder, Device(Path(folder), sdk, lang=lang).offline() as device:
            loc = device.shell('getprop', 'persist.sys.locale') or device.shell('getprop', 'ro.product.locale')
            require(loc.lower().split('-')[0] == lang, '模拟器语言未生效，停止。')
            device.install(item['path'], item['digest'])
            entry = device.shell('cmd', 'package', 'resolve-activity', '--brief', PACKAGE).splitlines()
            require(entry and re.fullmatch(re.escape(PACKAGE) + r'/[\w.$]+', entry[-1]), '没有唯一启动入口。')
            for mode, _, density, scale, dark in MODES:
                print(lang, mode, '核对欢迎页和空白手机号页', flush=True)
                launch(device, entry[-1], density, scale, dark)
                walk(device, output, lang + '-' + mode, dark)
    overview(args.stage, item['digest'], output, tmp)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('stage', help='例如 xiaomi26a-r1')
    parser.add_argument('--work', type=Path, default=HERE.parents[3])
    parser.add_argument('--sdk', type=Path, default=Path.home() / 'Library/Android/sdk')
    parser.add_argument('--team', type=Path, default=Path.home() / '.seedmux/team/inbox-illgram')
    parser.add_argument('--output', type=Path, required=True, help='新的截图目录')
    args = parser.parse_args()
    signal.signal(signal.SIGTERM, lambda *_: sys.exit('回收本次模拟器。'))
    try:
        require(re.fullmatch(r'xiaomi[0-9]+[a-z][a-z0-9-]*', args.stage), '请指定有效的阶段包名称。')
        require(not args.output.exists(), '请另选尚未存在的输出目录。')
        jdk()
        with exclusive(args.team), tempfile.TemporaryDirectory(prefix='qa-login-') as tmp:
            run(args, Path(tmp))
    except ValueError as exc:
        raise SystemExit(str(exc)) from None
    except (KeyError, OSError, sp.SubprocessError) as exc:
        raise SystemExit(f'未通过，请核对安装包、模拟器和离线工具（{type(exc).__name__}）。') from None
    print('16 张实拍及总览已生成，待人工核对文字。两台专用模拟器均已回收。')


if __name__ == '__main__':
    main()
