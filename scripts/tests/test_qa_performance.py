# SPDX-License-Identifier: GPL-2.0-or-later
"""性能统计和采样流程的离线合成样例，不连接设备。"""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import Mock, call, patch

with patch.object(sys, 'path', [str(Path(__file__).resolve().parent), *sys.path]):
    import qa_performance as qa


ENTRY = qa.PACKAGE + '/org.telegram.ui.LaunchActivity'


def launch(ms=210):
    return (f'Status: ok\nLaunchState: COLD\nActivity: {ENTRY}\n'
            f'TotalTime: {ms}\nWaitTime: 900\nComplete')


def samples(**changes):
    fields = dict(scroll_ns=','.join(str(i * 1_000_000) for i in range(20, 0, -1)),
                  scroll_counts='7,6,7', scroll_steps='6,7,6',
                  chat_ns='70000000,150000000,100000000',
                  stream='PASS QA3 3/3')
    fields.update(changes)
    lines = [f'INSTRUMENTATION_RESULT: {key}={value}' for key, value in fields.items()]
    return '\n'.join(lines + ['INSTRUMENTATION_CODE: -1'])


class PerformanceTest(unittest.TestCase):
    def test_median_and_nearest_rank_p95(self):
        data = dict(qa.frames(samples()), cold_ms=[290, 100, 130, 180, 301])
        # 20 帧按升序取第 19 个值，加入第 21 帧时取第 20 个值。
        self.assertEqual(qa.metrics(data), {
            'cold_median_ms': 180, 'scroll_p95_ms': 19, 'chat_median_ms': 100,
        })
        self.assertEqual(data['scroll_ns'][0], 20_000_000)
        data['scroll_ns'].append(99_000_000)
        self.assertEqual(qa.metrics(data)['scroll_p95_ms'], 20)

    def test_cold_start_requires_unique_valid_fields(self):
        raw = launch()
        self.assertEqual(qa.cold_ms(raw), 210)
        invalid = [launch(ms) for ms in (0, -1, 60000, 'NaN', '1.3', '2ms')]
        invalid += [raw.replace('COLD', 'WARM'), raw.replace('COLD', 'HOT'),
                    raw.replace('Status: ok', 'Status: timeout'),
                    raw.replace(qa.PACKAGE, qa.PACKAGE + '.other')]
        for field in raw.splitlines()[:4]:
            invalid.extend([raw.replace(field, ''), raw + '\n' + field])
        for text in invalid:
            with self.subTest(text=text), self.assertRaises(ValueError):
                qa.cold_ms(text)

    def test_empty_cold_field_must_not_consume_another_line(self):
        with self.assertRaises(ValueError):
            qa.cold_ms(launch('\n210'))

    def test_malformed_duplicate_cold_field(self):
        for key in ('Status', 'LaunchState', 'Activity', 'TotalTime'):
            for value in ('', 'two words'):
                with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                    qa.cold_ms(launch() + '\n' + key + ': ' + value)

    def test_missing_activity_class(self):
        with self.assertRaises(ValueError):
            qa.cold_ms(launch().replace(ENTRY, qa.PACKAGE + '/'))

    def test_truncated_or_repeated_frame_fields(self):
        lines = samples().splitlines()
        for i, line in enumerate(lines):
            for altered in (lines[:i] + lines[i + 1:], lines + [line]):
                with self.subTest(index=i, size=len(altered)), self.assertRaises(ValueError):
                    qa.frames('\n'.join(altered))

    def test_invalid_numeric_records(self):
        for key in ('scroll_counts', 'scroll_steps', 'chat_ns', 'scroll_ns'):
            for value in ('', '1,2,', '0,2,3', '1,2', '5,-1,2', '3,NaN,3', '3,4,5,6', '1e2,3,4'):
                with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                    qa.frames(samples(**{key: value}))

    def test_three_real_displacements_and_consistent_frame_count(self):
        data = qa.frames(samples(scroll_steps='5,5,5'))
        self.assertEqual(data['scroll_steps'], [5, 5, 5])
        for changes in (dict(scroll_steps='5,0,5'), dict(scroll_counts='7,7,7'),
                        dict(scroll_steps='1,1,60'), dict(scroll_steps='20,20,20'),
                        dict(scroll_counts='2,9,9')):
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                qa.frames(samples(**changes))

    def test_reject_conflicting_success(self):
        raw = samples()
        invalid = [samples(stream='PASS QA3 2/3'), raw.replace('CODE: -1', 'CODE: 0'),
                   raw + '\nINSTRUMENTATION_RESULT: stream=FAIL QA3 scroll2',
                   raw + '\nINSTRUMENTATION_RESULT: stream=unexpected',
                   raw + '\nINSTRUMENTATION_FAILED: process crashed']
        for text in invalid:
            with self.subTest(last=text.splitlines()[-1]), self.assertRaises(ValueError):
                qa.frames(text)

    def test_status_does_not_replace_complete_result(self):
        status = 'INSTRUMENTATION_STATUS: qa3_stage=home\nINSTRUMENTATION_STATUS_CODE: 1\n'
        self.assertEqual(qa.frames(status + samples()), qa.frames(samples()))
        with self.assertRaisesRegex(ValueError, 'home'):
            qa.frames(status)
        with self.assertRaisesRegex(ValueError, 'fixture'):
            qa.frames(status + 'INSTRUMENTATION_RESULT: stream=FAIL QA3 fixture')
        with self.assertRaises(ValueError) as error:
            qa.frames(status + 'INSTRUMENTATION_RESULT: stream=FAIL QA3 private_data')
        self.assertNotIn('private_data', str(error.exception))


class MeasureTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.output = Path(tmp.name)
        self.device = Mock(spec=['shell', 'adb', 'ready'])
        self.device.adb.return_value = samples()
        self.times = [900, 125, 190, 150, 145, 200]
        self.device.shell.side_effect = self.shell

    def shell(self, *args):
        if args == ('cmd', 'package', 'resolve-activity', '--brief', qa.PACKAGE):
            return ENTRY
        if args == ('am', 'force-stop', qa.PACKAGE):
            return ''
        self.assertEqual(args, ('am', 'start', '-W', '-n', ENTRY))
        return launch(self.times.pop(0))

    def measure(self, baseline=None):
        with patch.object(qa, 'time'), patch('builtins.print'):
            return qa.measure(self.device, 'sample', 'a' * 64, 'b' * 32, self.output, baseline)

    def test_warmup_excluded_and_deltas(self):
        baseline = dict(cold_median_ms=200, scroll_p95_ms=10, chat_median_ms=100)
        result = self.measure(baseline)
        row = json.loads((self.output / 'sample.json').read_text())
        self.assertEqual(row['warmup_ms'], 900)
        self.assertEqual(row['cold_ms'], [125, 190, 150, 145, 200])
        self.assertEqual(row['metrics'], result)
        self.assertEqual(row['delta_percent_vs_25a'], {
            'cold_median_ms': -25, 'scroll_p95_ms': 90, 'chat_median_ms': 0,
        })
        stop = call('am', 'force-stop', qa.PACKAGE)
        start = call('am', 'start', '-W', '-n', ENTRY)
        self.assertEqual(self.device.shell.call_args_list[1:], [stop, start] * 6 + [stop])
        self.device.adb.assert_called_once()

    def test_incomplete_probe_cannot_publish_metrics(self):
        self.device.adb.return_value = samples(scroll_steps='7,6')
        with self.assertRaises(ValueError):
            self.measure()
        for path in self.output.glob('*.json'):
            row = json.loads(path.read_text())
            self.assertNotIn('metrics', row)
            self.assertNotIn('delta_percent_vs_25a', row)

    def test_timeout_reports_last_known_stage_only(self):
        raw = (b'INSTRUMENTATION_STATUS: qa3_stage=launch\r\n'
               b'INSTRUMENTATION_STATUS: qa3_stage=resume\r\n'
               b'INSTRUMENTATION_STATUS: qa3_stage=private_data\n'
               b'INSTRUMENTATION_STATUS: qa3_stage=chat1 private_data\xff')
        self.device.adb.side_effect = subprocess.TimeoutExpired(
            ['private_data'], 90, output=raw, stderr=b'private_data')
        with self.assertRaisesRegex(ValueError, '90.*resume') as error:
            self.measure()
        self.assertNotIn('private_data', str(error.exception))
        self.assertEqual(self.device.adb.call_args.kwargs['timeout'], 90)
        row = json.loads((self.output / 'sample.json').read_text())
        self.assertNotIn('metrics', row)
        self.assertNotIn('delta_percent_vs_25a', row)

    def test_timeout_without_status(self):
        self.device.adb.side_effect = subprocess.TimeoutExpired(['private_data'], 90)
        with self.assertRaisesRegex(ValueError, '90.*未收到阶段'):
            self.measure()

    def test_missing_entry_must_stop_before_launch(self):
        self.device.shell.side_effect = ['']
        with self.assertRaisesRegex(ValueError, '启动入口'):
            self.measure()
        self.device.shell.assert_called_once()
        self.device.adb.assert_not_called()


if __name__ == '__main__':
    unittest.main()
