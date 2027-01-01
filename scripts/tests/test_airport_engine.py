# SPDX-License-Identifier: GPL-2.0-or-later
"""默认发现两个独立入口的测试类，恢复脚本使用的临时导入环境。"""
import sys

_path = sys.path[:]
_prior = {k: sys.modules[k] for k in ("check",) if k in sys.modules}
try:
    from airport_engine import check as _check
    Rules = _check.Rules
    sys.modules["check"] = _check
    from airport_engine.five_protocols import RealPoolBridge
finally:
    sys.path[:] = _path
    sys.modules.pop("check", None)
    sys.modules.update(_prior)
