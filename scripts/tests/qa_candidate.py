# SPDX-License-Identifier: GPL-2.0-or-later
"""在电脑上核对 25a 和候选包。无需也不会连接设备。"""
import argparse
import json
import re
import runpy
import subprocess
from pathlib import Path

PACKAGE = 'org.illugram.client.beta'
BASE = '57baf8550d85217c02758b698839acadd9cbb3c40ebf1da205bd86ba5031af30'
VERIFY = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'verify-device-client.py'))


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def inspect(apk, tools):
    require(apk.is_file() and apk.suffix == '.apk', '请选择候选目录下的 APK。')
    report = json.loads((apk.parent / 'client-audit.json').read_text())
    result = VERIFY['verify'](apk, report, tools)
    badging = subprocess.check_output([tools / 'aapt', 'dump', 'badging', apk], text=True)
    match = re.search(r"^package: name='([^']+)' versionCode='(\d+)'", badging, re.M)
    require(match and match[1] == PACKAGE, '包名或版本号异常，禁止安装。')
    return dict(path=apk, digest=result['sha256'], signer=report['certificate_sha256'][0],
                permissions=set(report['permissions']), version=int(match[2]))


def compatible(old, new):
    require(old['digest'] == BASE, '起点不是已验收的 25a，请核对文件。')
    require(new['digest'] != BASE, '候选包与 25a 相同，无法证明发生了升级。')
    require(new['signer'] == old['signer'], '测试签名不同，保留原安装，停止覆盖。')
    require(new['version'] >= old['version'], '候选版本号更低，禁止降级。')
    require(not new['permissions'] - old['permissions'], '候选包有新增权限，先交总控核实。')


def pair(old, new, tools):
    baseline, candidate = inspect(old, tools), inspect(new, tools)
    compatible(baseline, candidate)
    return baseline, candidate


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('baseline', type=Path)
    parser.add_argument('candidate', type=Path)
    parser.add_argument('--tools', required=True, type=Path, help='项目 Android build-tools 目录')
    args = parser.parse_args()
    try:
        items = pair(args.baseline, args.candidate, args.tools)
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as exc:
        raise SystemExit(str(exc) if type(exc) is ValueError else '缺少可用的审查记录、构建工具或安装包。') from None
    for label, item in zip(('25a', '候选'), items):
        print(label, PACKAGE, item['version'], item['digest'])
    print('本地核对通过。同签、无新增权限，尚未进行设备验收。')
