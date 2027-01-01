# SPDX-License-Identifier: GPL-2.0-or-later
"""从 25a、26a 或两个起点分别覆盖升级。每条路线独占新建的离线空白 AVD。"""
import argparse
import contextlib
import hashlib
import os
import re
import secrets
import shutil
import signal
import socket
import subprocess as sp
import sys
import tempfile
import time
from pathlib import Path

from qa_candidate import PACKAGE, compatible, inspect, require

HERE = Path(__file__).resolve().parent
TEST = 'org.fluxgram.qa'
NAME = 'Fluxgram-arm64-debug.apk'
IMAGE = 'system-images/android-34/google_apis/arm64-v8a/'
CONTROL = ('xiaomi26a-p1', 'xiaomi26a-r1')


def jdk():
    home = os.getenv('JAVA_HOME')
    brew = shutil.which('brew')
    if not home and brew:
        home = Path(brew).parent.parent / 'opt/openjdk@21/libexec/openjdk.jdk/Contents/Home'
    require(home and (Path(home) / 'bin/javac').is_file(), '请将 JAVA_HOME 指向项目 JDK 21。')
    os.environ.update(JAVA_HOME=str(home), PATH=str(Path(home) / 'bin') + os.pathsep + os.environ['PATH'])


@contextlib.contextmanager
def exclusive(team):
    require(team.is_dir() and (team / '第二阶段-通用规定.md').is_file(), '请指定团队收件目录。')
    lock = team / '重活锁'
    try:
        lock.mkdir()
    except FileExistsError:
        raise ValueError('重活锁忙，请待持有人释放后再运行。') from None
    owner = lock / 'T-779bb1'
    mark = f'质量 升级验收 {os.getpid()} {secrets.token_hex(6)}'
    try:
        owner.write_text(mark)
        yield
    finally:
        if owner.is_file() and owner.read_text() == mark:
            owner.unlink()
            lock.rmdir()


def component(work, tmp, tools, expected, perf=False):
    # 复用 qa24 的离线 AGP debug 流程。不给脚本传入签名文件、参数或口令。
    env = dict(os.environ, ANDROID_HOME=str(work / 'sdk'), ANDROID_SDK_ROOT=str(work / 'sdk'),
               ANDROID_USER_HOME=str(work / 'local/android'), GRADLE_USER_HOME=str(work / 'cache/gradle'))
    require((work / 'local/android').is_dir() and (work / 'cache/gradle').is_dir(),
            '缺少原项目本地测试构建环境。')
    project = tmp / 'probe'
    src = project / 'src/main'
    (src / 'java').mkdir(parents=True)
    manifest = (HERE / 'qa_fixture/AndroidManifest.xml').read_text()
    (src / 'java/UpgradeProbe.java').write_bytes((HERE / 'qa_fixture/UpgradeProbe.java').read_bytes())
    if perf:
        (src / 'java/PerformanceProbe.java').write_bytes((HERE / 'qa_perf/PerformanceProbe.java').read_bytes())
        manifest = manifest.replace('</manifest>',
            f'<instrumentation android:name=".PerformanceProbe" android:targetPackage="{PACKAGE}"/></manifest>')
    (src / 'AndroidManifest.xml').write_text(manifest.replace(f' package="{TEST}"', ''))
    (project / 'settings.gradle').write_text("rootProject.name = 'isolatedQa'\n")
    (project / 'build.gradle').write_text(f"""
buildscript {{
    repositories {{ mavenCentral(); google() }}
    dependencies {{ classpath 'com.android.tools.build:gradle:9.5.2' }}
}}
apply plugin: 'com.android.application'
repositories {{ google(); mavenCentral() }}
android {{
    namespace '{TEST}'
    compileSdk 36
    defaultConfig {{ applicationId '{TEST}'; minSdk 24; targetSdk 34 }}
}}
""")
    proc = sp.run([work / 'qa24/host/gradlew', '--offline', '--no-daemon', '--no-build-cache',
                   '--max-workers=1', '-Dorg.gradle.jvmargs=-Xmx768m -XX:ActiveProcessorCount=2',
                   'assembleDebug'], cwd=project, env=env, timeout=240, stdout=sp.PIPE,
                  stderr=sp.STDOUT, text=True)
    if proc.returncode:
        # 构建失败时不转发可能带有本机参数的原始日志。
        stages = re.findall(r'^> Task (:[\w:]+) FAILED', proc.stdout, re.M)
        stages += re.findall(r'(?:[\w]+\.java:\d+: error: [\w ]+|com\.android\.tools\.build:aapt2:[\d.-]+)', proc.stdout)[:2]
        raise ValueError('本地测试组件构建失败，请检查离线 AGP、SDK 和 JDK。' + ','.join(stages))
    files = list((project / 'build/outputs/apk/debug').glob('*.apk'))
    require(len(files) == 1, '没有唯一的本地测试组件。')
    raw = sp.check_output([tools / 'apksigner', 'verify', '--print-certs', files[0]], text=True)
    require(re.findall(r'certificate SHA-256 digest: (\w+)', raw) == [expected],
            '测试组件与 25a 不同签，停止。')
    return files[0]


class Device:
    """所有命令绑定到本次创建的独立 adb 服务和模拟器编号。"""
    def __init__(self, tmp, sdk, lang='zh'):
        require(lang in ('zh', 'en'), '只支持中英文模拟器。')
        self.locale = 'zh-CN' if lang == 'zh' else 'en-US'
        self.avd = 'illqa' + secrets.token_hex(5)
        self.sdk = sdk
        user = tmp / 'user'
        avds = user / 'avd'
        folder = avds / (self.avd + '.avd')
        folder.mkdir(parents=True)
        (avds / (self.avd + '.ini')).write_text(f'avd.ini.encoding=UTF-8\npath={folder}\ntarget=android-34\n')
        (folder / 'config.ini').write_text(f"""AvdId={self.avd}
avd.ini.displayname={self.avd}
abi.type=arm64-v8a
image.sysdir.1={IMAGE}
tag.id=google_apis
tag.display=Google APIs
hw.cpu.arch=arm64
hw.cpu.ncore=2
hw.device.name=pixel_5
hw.lcd.density=480
hw.lcd.width=1080
hw.lcd.height=2340
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader_indirect
hw.keyboard=yes
hw.ramSize=2816
hw.mainKeys=no
showDeviceFrame=no
disk.dataPartition.size=2400M
fastboot.forceColdBoot=yes
""")
        with socket.socket() as s:
            s.bind(('127.0.0.1', 0))
            self.server = str(s.getsockname()[1])
        self.port = '5588'
        for port in (5588, 5589):
            with socket.socket() as s:
                s.bind(('127.0.0.1', port))
        self.serial = 'emulator-' + self.port
        self.env = dict(HOME=str(user), TMPDIR=str(tmp) + '/', PATH=os.environ['PATH'],
                        ANDROID_HOME=str(sdk), ANDROID_SDK_ROOT=str(sdk), ANDROID_AVD_HOME=str(avds),
                        ANDROID_USER_HOME=str(user), ANDROID_EMULATOR_HOME=str(user), ANDROID_PREFS_ROOT=str(user),
                        ANDROID_ADB_SERVER_PORT=self.server, ANDROID_SERIAL=self.serial,
                        ADB_MDNS_AUTO_CONNECT='0', ADB_MDNS_OPENSCREEN='0')
        self.command = [sdk / 'platform-tools/adb', '-P', self.server, '-s', self.serial]
        self.starts = set()

    def adb(self, *args, timeout=30):
        require(self.process.poll() is None, '本次模拟器已退出，停止操作。')
        return sp.check_output([*self.command, *args], env=self.env, stderr=sp.PIPE,
                               timeout=timeout, text=True).strip()

    def shell(self, *args):
        return self.adb('shell', *args)

    def ready(self):
        require(self.shell('getprop', 'ro.kernel.qemu') == '1'
                and self.adb('emu', 'avd', 'name').splitlines()[0] == self.avd,
                '模拟器身份不匹配，停止。')

    @contextlib.contextmanager
    def offline(self):
        started = False
        self.process = sp.Popen([self.sdk / 'emulator/emulator', '-avd', self.avd, '-port', self.port,
                                '-no-window', '-no-snapshot', '-no-audio', '-no-boot-anim', '-gpu',
                                'swiftshader_indirect', '-cores', '2', '-memory', '2816', '-camera-back',
                                'none', '-camera-front', 'none', '-change-locale', self.locale],
                               env=self.env, stdout=sp.DEVNULL, stderr=sp.DEVNULL)
        try:
            for _ in range(45):
                try:
                    with socket.create_connection(('127.0.0.1', int(self.port) + 1), timeout=.5):
                        break
                except OSError:
                    time.sleep(1)
            else:
                raise ValueError('模拟器端口未就绪。')
            with socket.socket() as probe:
                probe.bind(('127.0.0.1', int(self.server)))
            self.adb('--one-device', self.serial, 'start-server')
            started = True
            self.adb('wait-for-device', timeout=110)
            self.ready()
            end = time.monotonic() + 160
            while time.monotonic() < end:
                try:
                    if self.shell('getprop', 'sys.boot_completed') == '1':
                        self.shell('svc', 'data', 'disable')
                        self.shell('cmd', 'connectivity', 'airplane-mode', 'enable')
                        self.shell('svc', 'wifi', 'disable')
                        if (self.shell('settings', 'get', 'global', 'airplane_mode_on') == '1'
                                and self.shell('settings', 'get', 'global', 'wifi_on') == '0'):
                            # sys.boot_completed 可能早于输入服务，仍在原超时内等它就绪。
                            self.shell('input', 'keyevent', '82')
                            require(not self.shell('pm', 'list', 'packages', 'org.fluxgram.'),
                                    'AVD 非空白，禁止安装。')
                            break
                except sp.SubprocessError:
                    pass
                time.sleep(2)
            else:
                raise ValueError('专用 AVD 未及时启动或未进入飞行模式。')
            yield self
        finally:
            # 只停止本次创建的子进程和私有服务，禁止全局 adb 操作。
            try:
                if self.process.poll() is None:
                    self.process.terminate()
                    try:
                        self.process.wait(timeout=30)
                    except sp.TimeoutExpired:
                        self.process.kill()
                        self.process.wait(timeout=10)
            finally:
                if started:
                    sp.run([*self.command, 'kill-server'], env=self.env, timeout=10, capture_output=True, check=True)

    def install(self, path, digest, *, probe=False, replace=False):
        self.ready()
        require(self.shell('settings', 'get', 'global', 'airplane_mode_on') == '1', '飞行模式已关闭。')
        args = ['-t'] if probe else (['-r'] if replace else [])
        label = '组件安装' if probe else ('阶段覆盖' if replace else '起点安装')
        try:
            require('Success' in self.adb('install', *args, str(path), timeout=120), label + '失败，停止。')
        except sp.CalledProcessError as error:
            info = str(error.output) + str(error.stderr)
            reason = re.search(r'\bINSTALL_(?:PARSE_)?FAILED_[A-Z_]+\b', info)
            detail = reason[0] if reason else f'设备命令退出码 {error.returncode}'
            raise ValueError(f'{label}失败（{detail}），未重试或清数据。') from None
        remote = self.shell('pm', 'path', TEST if probe else PACKAGE)
        require(re.fullmatch(r'package:/data/app/[\w~/+=.-]+/base\.apk', remote), '已安装包路径异常。')
        require(self.shell('sha256sum', remote[8:]).split()[0] == digest, '已安装 APK 摘要不一致。')

    def check(self, phase, run, *, negative=False):
        self.ready()
        raw = self.adb('shell', 'am', 'instrument', '-w', '-r', '-e', 'phase', phase, '-e', 'run', run,
                       TEST + '/.UpgradeProbe', timeout=90)
        state = outcome(raw, phase, negative, self.starts)
        if not negative:
            return state, slot_result(raw)


def command_failure(exc):
    # 只显示白名单中的操作名，不输出运行标记、设备参数或原始错误内容。
    args = [str(x) for x in exc.cmd] if isinstance(exc.cmd, (list, tuple)) else []
    stage = '本地工具'
    if args and Path(args[0]).name == 'adb':
        stage = '专用模拟器'
        for token, label in (('instrument', '合成数据读写'), ('sha256sum', '安装包摘要'),
                             ('pm', '安装包路径'), ('getprop', '系统状态'), ('emu', '模拟器身份'),
                             ('settings', '飞行模式'), ('kill-server', '回收私有服务'),
                             ('wait-for-device', '等待启动'), ('install', '安装')):
            if token in args:
                stage = label
                break
    detail = '超时' if isinstance(exc, sp.TimeoutExpired) else f'退出码 {exc.returncode}'
    return f'{stage}未通过（{detail}），请核对本地工具和模拟器状态。'


def outcome(raw, phase, negative, starts):
    lines = raw.splitlines()
    code = [s for s in lines if s.startswith('INSTRUMENTATION_CODE:')]
    stream = [s for s in lines if s.startswith('INSTRUMENTATION_RESULT: stream=')]
    if negative:
        require(code == ['INSTRUMENTATION_CODE: 0'] and stream == ['INSTRUMENTATION_RESULT: stream=FAIL QA1 run'],
                '错误批次的负例未按预期失败。')
        return
    step = re.search(r'FAIL QA1 ([a-zA-Z-]{1,20})', raw)
    require(code == ['INSTRUMENTATION_CODE: -1']
            and stream == [f'INSTRUMENTATION_RESULT: stream=PASS QA1 {phase} 5/5'],
            '五类数据核对失败，步骤为 ' + (step[1] if step else '组件未返回完整结果'))
    states = re.findall(r'^INSTRUMENTATION_RESULT: tasks=(legacy|migrated)$', raw, re.M)
    require(len(states) == 1, '未确认待办库状态。')
    times = re.findall(r'^INSTRUMENTATION_RESULT: processStart=(\d+)$', raw, re.M)
    require(len(times) == 1 and int(times[0]) > max(starts, default=0), '未证明独立进程重读。')
    starts.add(int(times[0]))
    return states[0]


def slot_result(raw):
    slots = re.findall(r'^INSTRUMENTATION_RESULT: slots=(.*)$', raw, re.M)
    require(slots in (['8'], ['50']), '账号槽位缺失、重复或数量不足。')
    require(re.findall(r'^INSTRUMENTATION_RESULT: recallScopes=(.*)$', raw, re.M) == ['2'],
            '两个账号的防撤回副本未分别读回。')
    return int(slots[0])


def routes(source, stages):
    require(stages and len(set(stages)) == len(stages)
            and all(re.fullmatch(r'xiaomi[0-9]+[a-z][a-z0-9-]*', name) for name in stages),
            '请按顺序提供不同的阶段包名，例如 xiaomi26a-p1。')
    require('xiaomi25a' not in stages, '25a 只能作为起点。')
    require(source in ('25a', '26a', 'both'), '起点请选择 25a、26a 或 both。')
    if source != '25a':
        require(not set(stages).intersection((*CONTROL, 'xiaomi26a')),
                '26a 起点需要独立的后续包，不能使用 26a 或其早期包。')
    origins = ['25a', '26a'] if source == 'both' else [source]
    return [['xiaomi' + start, *stages] for start in origins]


def expected(name, result, final):
    state, count = result
    legacy = name in ('xiaomi25a', *CONTROL)
    require(state == ('legacy' if legacy else 'migrated'), '待办存储类型与阶段不符。')
    if legacy:
        require(count == 8, '对照包账号数与旧版基线不符。')
    elif final:
        require(count == 50, '目标未完成 50 个独立账号槽位的扩容验收。')


def run(args, tmp):
    work, sdk = args.work.resolve(), args.sdk.resolve()
    require((sdk / IMAGE / 'system.img').is_file(), '需要 Android 34 Google APIs ARM64 离线镜像。')
    tools = work / 'sdk/build-tools/36.0.0'
    build = work / 'qa23/repo/Fluxgram/build'
    plans = routes(args.baseline, args.stage)
    require(not args.performance or args.baseline == '25a', '性能对照请单独使用 25a 起点。')
    print('核对原包、权限和同签状态', flush=True)
    names = dict.fromkeys(['xiaomi25a', *(name for plan in plans for name in plan)])
    packages = {name: inspect(build / ('candidate-' + name) / NAME, tools) for name in names}
    first = packages['xiaomi25a']
    for name, item in packages.items():
        if name != 'xiaomi25a':
            compatible(first, item)
    for plan in plans:
        for before, after in zip(plan, plan[1:]):
            require(packages[before]['version'] <= packages[after]['version'], '阶段顺序会导致降级，停止。')
    require(len({p['digest'] for p in packages.values()}) == len(names), '不同阶段出现相同的包。')
    if args.stage[-1] not in CONTROL:
        from test_qa_native_slots import check, read_host
        import test_qa_account_entry as entry
        require(args.host is not None, '请用 --host 指定本次目标包已套用扩容补丁的宿主源码目录。')
        java, native, method = read_host(args.host)
        last = 199 if native == 2147483647 else 49
        require(check(java, native, method) == f'independent 0..{last}', '目标宿主仍复用第 8 个原生连接。')
        print(f'目标宿主源码的 C++ 实例分派 0–{last} 独立，尚未验证 APK。', flush=True)
        try:
            print('合成账号菜单', entry.check(entry.fixture(args.host)), flush=True)
        except AssertionError as exc:
            raise ValueError('添加账号入口或高位账号切换检查失败。') from exc
        project = work / 'qa23/repo/Fluxgram'
        migration = sp.run([sys.executable, '-B', HERE / 'test_qa_recall_migration.py',
                            '--project', project], capture_output=True, timeout=150)
        require(migration.returncode == 0, '旧私聊副本产品入口回归未通过，请单跑 test_qa_recall_migration.py。')
        print('主线合成回归通过，旧开关与两份 v1 副本均可从产品读取入口恢复。', flush=True)
    print('离线构建本次测试组件', flush=True)
    probe = component(work, tmp, tools, first['signer'], bool(args.performance))
    digest = hashlib.sha256(probe.read_bytes()).hexdigest()
    for plan in plans:
        with tempfile.TemporaryDirectory(dir=tmp) as avd:
            upgrade(Path(avd), sdk, plan, packages, probe, digest, args.performance)


def upgrade(tmp, sdk, names, packages, probe, digest, performance):
    batch = secrets.token_hex(16)
    baseline = None
    print('启动本次专用空白模拟器', flush=True)
    with Device(tmp, sdk).offline() as device:
        for index, name in enumerate(names):
            item = packages[name]
            print(name, '核对已安装原包', item['digest'], flush=True)
            device.install(item['path'], item['digest'], replace=index > 0)
            if index == 0:
                device.install(probe, digest, probe=True)
                expected(name, device.check('seed', batch), False)
                device.check('check', secrets.token_hex(16), negative=True)
                print('首次写入 5/5，批次错误负例已拒绝', flush=True)
            result = device.check('check', batch)
            expected(name, result, index == len(names) - 1)
            require(device.check('check', batch) == result, '再次启动后待办或槽位发生变化。')
            print(name, '两次独立进程各 5/5', result[0], result[1], '个槽位，双账号副本一致', flush=True)
            if performance:
                from qa_performance import measure
                numbers = measure(device, name, item['digest'], batch, performance, baseline)
                if index == 0:
                    baseline = numbers


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--work', type=Path, default=HERE.parents[3], help='包含 qa23 和 qa24 的项目工作目录')
    parser.add_argument('--sdk', type=Path, default=Path.home() / 'Library/Android/sdk', help='模拟器 SDK')
    parser.add_argument('--team', type=Path, default=Path.home() / '.seedmux/team/inbox-illgram')
    parser.add_argument('--performance', type=Path, help='按 25a 到阶段包顺序比较，输出至新目录')
    parser.add_argument('--baseline', choices=('25a', '26a', 'both'), default='25a',
                        help='both 从两个原包各自全新安装，分别覆盖到目标')
    parser.add_argument('--host', type=Path, help='最终目标包对应的已套层宿主，正式扩容验收必填')
    parser.add_argument('stage', nargs='+', help='例如 xiaomi26a-p1 xiaomi26a-r1')
    args = parser.parse_args()
    root = HERE.parents[1] / 'build'
    signal.signal(signal.SIGTERM, lambda *_: sys.exit('收到终止信号，回收本次测试环境。'))
    try:
        jdk()
        require(not args.performance or not args.performance.exists(), '性能结果请指定新目录。')
        root.mkdir(exist_ok=True)
        with exclusive(args.team), tempfile.TemporaryDirectory(prefix='qa-', dir=root) as tmp:
            run(args, Path(tmp))
    except (ValueError, RuntimeError) as exc:
        raise SystemExit(str(exc)) from None
    except (sp.CalledProcessError, sp.TimeoutExpired) as exc:
        raise SystemExit(command_failure(exc)) from None
    except (OSError, KeyError, sp.SubprocessError) as exc:
        raise SystemExit(f'未通过，检查本地 SDK、构建记录或模拟器状态（{type(exc).__name__}）。') from None
    label = '旧版对照通过，未验收扩容或新版迁移' if args.stage[-1] in CONTROL else '覆盖验收通过'
    print(label + '，临时组件及专用模拟器已回收。')


if __name__ == '__main__':
    main()
