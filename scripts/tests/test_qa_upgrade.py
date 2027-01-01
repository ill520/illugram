# SPDX-License-Identifier: GPL-2.0-or-later
"""升级验收的离线负例。只使用临时目录和模拟返回值，不启动任何外部程序。"""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import Mock, call, patch

with patch.object(sys, 'path', [str(Path(__file__).resolve().parent), *sys.path]):
    import qa_upgrade as qa


def report(phase='check', state='legacy', start=10):
    return (f'INSTRUMENTATION_RESULT: stream=PASS QA1 {phase} 5/5\n'
            f'INSTRUMENTATION_RESULT: tasks={state}\n'
            f'INSTRUMENTATION_RESULT: processStart={start}\n'
            'INSTRUMENTATION_CODE: -1')


class OutcomeTest(unittest.TestCase):
    def test_command_errors_only_show_step(self):
        args = ['adb', '-s', 'emulator-5588', 'shell', 'am', 'instrument', '-e', 'run', 'sample-id']
        process = subprocess.CalledProcessError(224, args, stderr=b'sample-id')
        timeout = subprocess.TimeoutExpired(args, 10, output=b'sample-id')
        for failure in (process, timeout):
            result = qa.command_failure(failure)
            self.assertIn('合成数据读写', result)
            self.assertNotIn('sample-id', result)
            self.assertNotIn('emulator-', result)

    def test_baselines_written_separately(self):
        packages = {name: dict(path=Path(name), digest=name)
                    for name in ('xiaomi25a', 'xiaomi26a', 'xiaomi27a')}
        with patch.object(qa, 'Device') as device, tempfile.TemporaryDirectory() as folder:
            for name, state in [('xiaomi25a', 'legacy'), ('xiaomi26a', 'migrated')]:
                target = device.return_value.offline.return_value.__enter__.return_value
                target.reset_mock()
                target.check.side_effect = [(state, 8), None, (state, 8), (state, 8),
                                            ('migrated', 50), ('migrated', 50)]
                with patch('builtins.print'):
                    qa.upgrade(Path(folder), Path('sdk'), [name, 'xiaomi27a'], packages,
                               Path('probe'), 'test', None)
                self.assertEqual(target.install.call_args_list, [
                    call(Path(name), name, replace=False), call(Path('probe'), 'test', probe=True),
                    call(Path('xiaomi27a'), 'xiaomi27a', replace=True)])
                self.assertEqual(target.check.call_args_list[0].args[0], 'seed')
                self.assertEqual(target.check.call_count, 6)
            self.assertEqual(device.call_count, 2)

    def test_independent_origins(self):
        self.assertEqual(qa.routes('both', ['xiaomi27a']),
                         [['xiaomi25a', 'xiaomi27a'], ['xiaomi26a', 'xiaomi27a']])
        self.assertEqual(qa.routes('25a', ['xiaomi26a']), [['xiaomi25a', 'xiaomi26a']])
        for source, targets in [('26a', ['xiaomi26a-r1']), ('both', ['xiaomi26a']),
                                ('25a', ['xiaomi25a']), ('25a', []), ('26a', ['../bad']),
                                ('25a', ['xiaomi26a-r1', 'xiaomi26a-r1'])]:
            with self.subTest(source=source, targets=targets), self.assertRaises(ValueError):
                qa.routes(source, targets)

    def test_expansion_and_storage_required(self):
        qa.expected('xiaomi25a', ('legacy', 8), False)
        qa.expected('xiaomi26a', ('migrated', 8), False)
        qa.expected('xiaomi27a', ('migrated', 50), True)
        for stage, result in [('xiaomi26a', ('legacy', 50)), ('xiaomi27a', ('migrated', 8)),
                              ('xiaomi26a-r1', ('legacy', 50)), ('xiaomi27a', ('migrated', 49))]:
            with self.subTest(stage=stage, result=result), self.assertRaises(ValueError):
                qa.expected(stage, result, True)

    def test_distinct_recall_and_account_results(self):
        raw = 'INSTRUMENTATION_RESULT: slots=50\nINSTRUMENTATION_RESULT: recallScopes=2'
        self.assertEqual(qa.slot_result(raw), 50)
        for bad in [raw + '\n' + raw, '', raw.replace('50', '49'), raw.replace('=2', '=1'),
                    raw.replace('slots=', 'slot='), raw.replace('recallScopes=', 'recalls=')]:
            with self.assertRaises(ValueError):
                qa.slot_result(bad)

    def test_fresh_processes(self):
        starts = set()
        for phase, state, start in [('seed', 'legacy', 10), ('check', 'legacy', 20),
                                    ('check', 'migrated', 30)]:
            self.assertEqual(qa.outcome(report(phase, state, start), phase, False, starts), state)
        self.assertEqual(starts, {10, 20, 30})

    def test_wrong_batch_requires_specific_failure(self):
        rejected = 'INSTRUMENTATION_RESULT: stream=FAIL QA1 run\nINSTRUMENTATION_CODE: 0'
        starts = {1}
        self.assertIsNone(qa.outcome(rejected, 'check', True, starts))
        for raw in [report(), rejected.replace('run', 'draft'), rejected.replace(': 0', ': -1')]:
            with self.subTest(raw=raw), self.assertRaises(ValueError):
                qa.outcome(raw, 'check', True, starts)
        self.assertEqual(starts, {1})

    def test_reused_or_earlier_process(self):
        starts = {4, 10}
        for start in (0, 4, 8, 10):
            with self.subTest(start=start), self.assertRaisesRegex(ValueError, '独立进程'):
                qa.outcome(report(start=start), 'check', False, starts)
        self.assertEqual(starts, {4, 10})

    def test_incomplete_duplicate_or_failed(self):
        lines = report().splitlines()
        bad = ['', 'INSTRUMENTATION_FAILED', report(phase='seed'), report(state='unknown'),
               report().replace('5/5', '4/5'), report().replace('PASS QA1 check 5/5', 'FAIL QA1 draft'),
               report().replace(': -1', ': 0')]
        for i, line in enumerate(lines):
            bad.extend(['\n'.join(lines[:i] + lines[i + 1:]), report() + '\n' + line])
        starts = set()
        for raw in bad:
            with self.subTest(raw=raw), self.assertRaises(ValueError):
                qa.outcome(raw, 'check', False, starts)
            self.assertFalse(starts)


class LockTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.team = Path(tmp.name)
        (self.team / '第二阶段-通用规定.md').touch()
        self.lock = self.team / '重活锁'

    def test_reentry_and_exception_release(self):
        with self.assertRaisesRegex(RuntimeError, '中断'):
            with qa.exclusive(self.team):
                with self.assertRaisesRegex(ValueError, '重活锁忙'), qa.exclusive(self.team):
                    self.fail('不应重复持锁')
                self.assertTrue(self.lock.is_dir())
                raise RuntimeError('中断')
        self.assertFalse(self.lock.exists())
        with qa.exclusive(self.team):
            self.assertTrue(self.lock.is_dir())
        self.assertFalse(self.lock.exists())

    def test_keep_other_owner(self):
        with qa.exclusive(self.team):
            owner, = self.lock.iterdir()
            owner.write_text('其他任务')
        self.assertEqual(owner.read_text(), '其他任务')


class DeviceTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        work = Path(tmp.name)
        # 在构造 Device 前替换整个子进程和套接字模块，不占用本机端口。
        fake = patch.multiple(qa, sp=Mock(TimeoutExpired=subprocess.TimeoutExpired,
                                          CalledProcessError=subprocess.CalledProcessError,
                                          SubprocessError=subprocess.SubprocessError),
                              socket=Mock(), time=Mock())
        fake.start()
        self.addCleanup(fake.stop)
        qa.socket.socket.return_value = sock = Mock()
        sock.__enter__ = Mock(return_value=sock)
        sock.__exit__ = Mock(return_value=False)
        sock.getsockname.return_value = ('127.0.0.1', 17001)
        qa.socket.create_connection.return_value = sock
        qa.time.monotonic.side_effect = [0, 1, 200]
        self.device = qa.Device(work, work / 'sdk')
        self.device.process = qa.sp.Popen.return_value
        self.device.process.poll.return_value = None
        self.serial = self.device.serial
        self.assertRegex(self.serial, r'^emulator-\d+$')
        self.prefix = [work / 'sdk/platform-tools/adb', '-P', '17001', '-s', self.serial]
        self.commands = []
        self.answers = {
            ('shell', 'getprop', 'ro.kernel.qemu'): '1',
            ('emu', 'avd', 'name'): self.device.avd + '\nOK',
            ('shell', 'settings', 'get', 'global', 'airplane_mode_on'): '1',
        }

        def reply(cmd, **kwargs):
            self.assertEqual(cmd[:5], self.prefix)
            args = tuple(cmd[5:])
            self.commands.append(args)
            self.assertIn(args, self.answers)
            return self.answers[args]

        qa.sp.check_output.side_effect = reply

    def test_refuse_wrong_identity_or_online(self):
        for query, value in [(('shell', 'getprop', 'ro.kernel.qemu'), '0'),
                             (('emu', 'avd', 'name'), 'other\nOK'),
                             (('shell', 'settings', 'get', 'global', 'airplane_mode_on'), '0')]:
            with self.subTest(query=query), patch.dict(self.answers, {query: value}):
                with self.assertRaises(ValueError):
                    self.device.install(Path('sample.apk'), 'a' * 64)
        self.assertFalse(any(cmd[0] == 'install' for cmd in self.commands))

    def test_stopped_emulator(self):
        self.device.process.poll.return_value = 1
        with self.assertRaisesRegex(ValueError, '模拟器已退出'):
            self.device.install(Path('sample.apk'), 'a' * 64)
        qa.sp.check_output.assert_not_called()

    def test_install_verifies_mode_package_and_digest(self):
        for flags, options, package in [((), {}, qa.PACKAGE), (('-r',), {'replace': True}, qa.PACKAGE),
                                        (('-t',), {'probe': True}, qa.TEST)]:
            remote = '/data/app/~~fixture/' + package + '-stub/base.apk'
            with self.subTest(flags=flags), patch.dict(self.answers, {
                ('install', *flags, 'sample.apk'): 'Success',
                ('shell', 'pm', 'path', package): 'package:' + remote,
                ('shell', 'sha256sum', remote): 'a' * 64 + '  ' + remote,
            }):
                self.device.install(Path('sample.apk'), 'a' * 64, **options)
                with self.assertRaisesRegex(ValueError, '摘要不一致'):
                    self.device.install(Path('sample.apk'), 'b' * 64, **options)

    def test_occupied_port_does_not_stop_another_server(self):
        qa.socket.socket.return_value.bind.side_effect = OSError('端口被占用')
        with self.assertRaisesRegex(OSError, '端口被占用'), self.device.offline():
            self.fail('不应使用已占用的端口')
        self.device.process.terminate.assert_called_once_with()
        qa.sp.check_output.assert_not_called()
        qa.sp.run.assert_not_called()

    def test_private_server_and_forced_cleanup(self):
        self.answers.update({
            ('--one-device', self.serial, 'start-server'): '',
            ('wait-for-device',): '',
            ('shell', 'getprop', 'sys.boot_completed'): '1',
            ('shell', 'svc', 'data', 'disable'): '',
            ('shell', 'cmd', 'connectivity', 'airplane-mode', 'enable'): '',
            ('shell', 'svc', 'wifi', 'disable'): '',
            ('shell', 'settings', 'get', 'global', 'wifi_on'): '0',
            ('shell', 'input', 'keyevent', '82'): '',
            ('shell', 'pm', 'list', 'packages', 'org.fluxgram.'): '',
        })
        proc = self.device.process
        proc.wait.side_effect = [subprocess.TimeoutExpired('emulator', 30), 0]
        with self.assertRaisesRegex(RuntimeError, '中断'), self.device.offline():
            raise RuntimeError('中断')
        self.assertEqual(self.commands[0], ('--one-device', self.serial, 'start-server'))
        proc.terminate.assert_called_once_with()
        proc.kill.assert_called_once_with()
        self.assertEqual(proc.wait.call_args_list, [call(timeout=30), call(timeout=10)])
        qa.sp.run.assert_called_once_with([*self.prefix, 'kill-server'], env=self.device.env,
                                          timeout=10, capture_output=True, check=True)

    def test_boot_completed_before_input_service(self):
        self.answers.update({
            ('--one-device', self.serial, 'start-server'): '',
            ('wait-for-device',): '',
            ('shell', 'getprop', 'sys.boot_completed'): '1',
            ('shell', 'svc', 'data', 'disable'): '',
            ('shell', 'cmd', 'connectivity', 'airplane-mode', 'enable'): '',
            ('shell', 'svc', 'wifi', 'disable'): '',
            ('shell', 'settings', 'get', 'global', 'wifi_on'): '0',
            ('shell', 'input', 'keyevent', '82'): '',
            ('shell', 'pm', 'list', 'packages', 'org.fluxgram.'): '',
        })
        qa.time.monotonic.side_effect = [0, 1, 2, 200]
        original = qa.sp.check_output.side_effect
        def delayed(cmd, **kwargs):
            if cmd[-3:] == ['input', 'keyevent', '82'] and not qa.time.sleep.called:
                raise subprocess.CalledProcessError(224, cmd)
            return original(cmd, **kwargs)
        qa.sp.check_output.side_effect = delayed
        with self.device.offline():
            qa.time.sleep.assert_called_once_with(2)


if __name__ == '__main__':
    unittest.main()
