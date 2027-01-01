# SPDX-License-Identifier: GPL-2.0-or-later
"""模拟本地模型进程、时钟与请求，不启动服务或读取权重。"""
from importlib.util import module_from_spec, spec_from_file_location
from pathlib import Path
import subprocess
import unittest
from unittest.mock import MagicMock, call, patch

scripts = Path(__file__).resolve().parents[1]
spec = spec_from_file_location("local_commands", scripts / "local_commands.py")
commands = module_from_spec(spec)
spec.loader.exec_module(commands)


class LocalWorkerTest(unittest.TestCase):
    def setUp(self):
        self.weights = MagicMock(spec=Path)
        self.weights.is_symlink.return_value = False
        self.weights.is_file.return_value = True
        self.weights.stat.return_value.st_size = commands.WEIGHT_BYTES
        self.weights.resolve.return_value = Path("/fixture/model.gguf")
        self.digest = self.enterContext(patch.object(commands, "file_digest")).return_value
        self.digest.hexdigest.return_value = commands.WEIGHT_SHA256
        self.enterContext(patch.object(commands.shutil, "which", return_value="/fixture/llama-server"))
        self.temp = self.enterContext(patch.object(commands.tempfile, "TemporaryDirectory"))
        self.private = "/private/tmp/illgram-q-fixture"
        self.temp.return_value.__enter__.return_value = self.private
        self.spawn = self.enterContext(patch.object(commands.subprocess, "Popen"))
        self.worker = self.spawn.return_value
        self.worker.poll.return_value = None
        self.worker.wait.side_effect = self.reap
        self.request = self.enterContext(patch.object(commands, "_request", return_value="SETTINGS"))
        self.clock = self.enterContext(patch.object(commands, "time"))
        self.clock.monotonic.return_value = 0
        self.timer = self.enterContext(patch.object(commands.threading, "Timer"))

    def reap(self, timeout=None):
        self.worker.poll.return_value = -15
        return -15

    def test_wrong_digest_prevents_launch(self):
        self.digest.hexdigest.return_value = "0" * 64
        with self.assertRaises(ValueError), commands.local_model(self.weights):
            self.fail("未通过权重核验")
        self.spawn.assert_not_called()
        self.request.assert_not_called()

    def test_offline_private_socket_and_clean_exit(self):
        with commands.local_model(self.weights) as classify:
            self.assertEqual(classify("打开设置"), "SETTINGS")
            self.worker.terminate.assert_not_called()
        self.spawn.assert_called_once()
        cmd, = self.spawn.call_args.args
        options = self.spawn.call_args.kwargs
        address = self.private + "/local.sock"
        self.assertIn("--offline", cmd)
        self.assertEqual(cmd.count("--host"), 1)
        self.assertEqual(cmd[cmd.index("--host") + 1], address)
        self.assertNotIn("--port", cmd)
        self.assertEqual(options["cwd"], self.private)
        self.assertEqual(options["env"], dict(HOME=self.private, TMPDIR=self.private,
                                               PATH="/usr/bin:/bin", LANG="en_US.UTF-8"))
        for stream in ("stdin", "stdout", "stderr"):
            self.assertEqual(options[stream], subprocess.DEVNULL)
        self.assertEqual([c.args[0] for c in self.request.call_args_list], [address, address])
        self.worker.terminate.assert_called_once_with()
        self.worker.wait.assert_called_once_with(timeout=2)
        self.worker.kill.assert_not_called()
        self.temp.return_value.__exit__.assert_called_once()

    def test_launch_failure_releases_private_directory(self):
        self.spawn.side_effect = OSError("launch failed")
        with self.assertRaises(OSError), commands.local_model(self.weights):
            self.fail("启动失败")
        self.temp.return_value.__exit__.assert_called_once()
        self.request.assert_not_called()

    def test_health_timeout_kills_unresponsive_worker(self):
        self.request.side_effect = OSError("not ready")
        self.clock.monotonic.side_effect = [0, 1, 46]
        self.worker.wait.side_effect = [subprocess.TimeoutExpired("worker", 2), -9]
        with self.assertRaises(TimeoutError), commands.local_model(self.weights):
            self.fail("启动超时")
        self.worker.terminate.assert_called_once_with()
        self.worker.kill.assert_called_once_with()
        self.assertEqual(self.worker.wait.call_args_list, [call(timeout=2), call()])
        self.temp.return_value.__exit__.assert_called_once()

    def test_request_failure_cancels_watchdog_and_unwinds(self):
        with self.assertRaisesRegex(OSError, "disconnected"):
            with commands.local_model(self.weights) as classify:
                self.request.side_effect = OSError("disconnected")
                classify("打开设置")
        self.assertEqual(self.timer.return_value.method_calls, [call.start(), call.cancel(), call.join()])
        self.worker.terminate.assert_called_once_with()
        self.worker.wait.assert_called_once()

    def assert_timeout_closes_session(self, classify):
        with self.assertRaises(TimeoutError):
            classify("打开设置")
        self.worker.terminate.assert_called_once_with()
        self.worker.wait.assert_called_once()
        with self.assertRaises(OSError):
            classify("打开搜索")
        self.assertEqual(self.request.call_count, 2)  # 一次就绪检查，一次分类。

    def test_watchdog_stops_worker_even_if_reply_arrives(self):
        def late_reply(*args):
            seconds, stop, targets = self.timer.call_args.args
            self.assertEqual(seconds, 8)
            self.timer.return_value.start.assert_called_once_with()
            stop(*targets)
            return "SETTINGS"

        with commands.local_model(self.weights) as classify:
            self.request.side_effect = late_reply
            self.assert_timeout_closes_session(classify)

    def test_expired_deadline_before_watchdog_runs(self):
        with commands.local_model(self.weights) as classify:
            self.clock.monotonic.side_effect = [0, 8]
            self.assert_timeout_closes_session(classify)

    def test_socket_timeout_before_watchdog_runs(self):
        with commands.local_model(self.weights) as classify:
            self.request.side_effect = TimeoutError("read timed out")
            self.assert_timeout_closes_session(classify)

    def test_socket_timeout_serializes_stop_after_watchdog(self):
        with commands.local_model(self.weights) as classify:
            self.request.side_effect = TimeoutError("read timed out")
            self.worker.terminate.side_effect = self.timer.return_value.join.assert_called_once
            self.assert_timeout_closes_session(classify)

    def test_late_disconnect_also_retires_worker(self):
        with commands.local_model(self.weights) as classify:
            self.clock.monotonic.side_effect = [0, 9]
            self.request.side_effect = OSError("disconnected")
            with self.assertRaises(OSError):
                classify("打开设置")
            self.worker.terminate.assert_called_once()
            self.worker.wait.assert_called_once()


if __name__ == "__main__":
    unittest.main()
