# SPDX-License-Identifier: GPL-2.0-or-later
"""只用内存像素和脚本替身，不启动 adb 或模拟器。"""
from pathlib import Path
import struct
import tempfile
import unittest
from unittest.mock import Mock, patch

import qa_login as qa


def fixture(page, dark=False):
    color = b'\x18\x18\x19\xff' if dark else b'\xff' * 4
    data = bytearray(color * qa.WIDTH * qa.HEIGHT)

    def block(x, y, width, height):
        run = b'\x31\xa3\xf0\xff' * width
        for row in range(y, y + height):
            start = (row * qa.WIDTH + x) * 4
            data[start:start + len(run)] = run

    if page == 'start':
        block(350, 500, 380, 370)
        block(944, 215, 60, 60)
        block(90, 1975, 900, 142)
    elif page == 'login':
        block(850, 1400, 160, 160)
    return memoryview(data)


class LoginTest(unittest.TestCase):
    def test_theme_and_button_center(self):
        for dark in (True, False):
            screen = qa.identify(fixture('start', dark))
            self.assertEqual(('start', dark), screen[:2])
            self.assertEqual((540, 2045), screen[3])
            self.assertEqual(('login', dark, None, None), qa.identify(fixture('login', dark)))

    def test_blank_not_login(self):
        self.assertIsNone(qa.identify(fixture('blank')))
        self.assertIsNone(qa.identify(fixture('blank', True)))

    def test_wrong_shape_or_format(self):
        for raw in (b'', struct.pack('<III', 1080, 2340, 2) + fixture('start'),
                    struct.pack('<III', 2340, 1080, 1) + fixture('start')):
            with self.assertRaisesRegex(ValueError, 'RGBA'):
                qa.pixels(raw)

    def test_matching_theme_never_toggles(self):
        device = Mock()
        start = fixture('start', True)
        login = fixture('login', True)
        with tempfile.TemporaryDirectory() as tmp, patch.object(qa, 'tap') as tap, \
                patch.object(qa, 'wait_page', side_effect=[(qa.identify(f), f) for f in (start, login)]):
            qa.walk(device, Path(tmp), 'zh-dark', True)
            tap.assert_called_once_with(device, (540, 2045))
            self.assertEqual(2, len(list(Path(tmp).glob('*.png'))))

    def test_toggle_only_when_needed(self):
        frames = [fixture('start'), fixture('start', True), fixture('login', True)]
        with tempfile.TemporaryDirectory() as tmp, patch.object(qa, 'tap') as tap, \
                patch.object(qa, 'wait_page', side_effect=[(qa.identify(f), f) for f in frames]):
            qa.walk(Mock(), Path(tmp), 'en-dark', True)
            self.assertEqual([qa.identify(frames[0])[2], (540, 2045)],
                             [call.args[1] for call in tap.call_args_list])

    def test_previous_false_positive_rejected(self):
        # 英文旧图名为 dark-login，画面实际为浅色欢迎页。
        raw = struct.pack('<III', 1080, 2340, 1) + fixture('start')
        with patch.object(qa, 'foreground', return_value=True), patch.object(qa.time, 'sleep'), \
                patch.object(qa.sp, 'check_output', return_value=raw):
            for page, dark in (('login', True), ('start', True), ('login', False)):
                with self.assertRaisesRegex(ValueError, '停止点击'):
                    qa.wait_page(Mock(command=[]), page, dark)

    def test_unknown_foreground_no_taps(self):
        with patch.object(qa, 'foreground', return_value=False):
            device = Mock()
            with self.assertRaisesRegex(ValueError, '前台'):
                qa.tap(device, (540, 2045))
            device.shell.assert_not_called()

    def test_focus_must_match_exact_package(self):
        for package, expected in ((qa.PACKAGE, True), ('other.' + qa.PACKAGE, False),
                                  (qa.PACKAGE + '.other', False)):
            with self.subTest(package=package):
                device = Mock()
                focus = '  mCurrentFocus=Window{abc u0 ' + package + '/.Main}'
                device.shell.side_effect = ['1', '0', focus]
                self.assertEqual(qa.foreground(device), expected)

    def test_launch_failure_stops(self):
        device = Mock()
        values = {'wm': 'Physical density: 480', 'settings': '1.0', 'service': 'Service: found'}
        device.shell.side_effect = lambda *args: values.get(args[0], '')
        device.adb.return_value = 'Status: timeout'
        with patch.object(qa.time, 'sleep'), self.assertRaisesRegex(ValueError, '两次'):
            qa.launch(device, qa.PACKAGE + '/.Main', 480, '1.0', False)
        self.assertEqual(2, device.adb.call_count)
        self.assertFalse(any(call.args[0] == 'input' for call in device.shell.call_args_list))


if __name__ == '__main__':
    unittest.main()
