# SPDX-License-Identifier: GPL-2.0-or-later
"""仅在 qa_upgrade 创建的离线 AVD 内比较各包，不单独连接设备。"""
import json
import math
import re
import statistics
import subprocess
import time

from qa_candidate import PACKAGE, require


STAGES = {'guard', 'launch', 'resume', 'initial', 'fixture', 'home', 'peer', 'finish',
          'scroll1', 'scroll2', 'scroll3', 'chat1', 'chat2', 'chat3'}


def last_stage(raw):
    # TimeoutExpired 即使在文本模式下也可能只带一部分字节。只显示探针约定的阶段名。
    if isinstance(raw, bytes):
        raw = raw.decode('utf-8', errors='replace')
    prefix = 'INSTRUMENTATION_STATUS: qa3_stage='
    for line in reversed((raw or '').splitlines()):
        if line.startswith(prefix) and line[len(prefix):] in STAGES:
            return line[len(prefix):]
    return '未收到阶段'


def cold_ms(raw):
    def field(key):
        values = re.findall(r'^[ \t]*' + key + r':(.*)$', raw, re.M)
        require(len(values) == 1, '启动结果缺失或重复，请检查系统服务。')
        return values[0].strip()
    require(field('Status') == 'ok' and field('LaunchState') == 'COLD' and
            re.fullmatch(re.escape(PACKAGE) + r'/[\w.$]+', field('Activity')), '未实测到指定应用的冷启动。')
    value = field('TotalTime')
    require(value.isdecimal() and 0 < int(value) < 60000, '冷启动没有有效时长。')
    return int(value)


def frames(raw):
    error = re.search(r'^INSTRUMENTATION_RESULT: stream=FAIL QA3 (.*)$', raw, re.M)
    stage = error[1] if error and error[1] in STAGES else last_stage(raw)
    require('FAIL QA3' not in raw and 'INSTRUMENTATION_FAILED' not in raw
            and re.findall(r'^INSTRUMENTATION_RESULT: stream=(.*)$', raw, re.M) == ['PASS QA3 3/3']
            and re.findall(r'^INSTRUMENTATION_CODE: (.*)$', raw, re.M) == ['-1'],
            '首页或聊天首帧未通过，步骤 ' + stage)
    result = {}
    for key in ('scroll_ns', 'scroll_counts', 'scroll_steps', 'chat_ns'):
        line = re.findall(r'^INSTRUMENTATION_RESULT: ' + key + r'=(.*)$', raw, re.M)
        require(len(line) == 1 and re.fullmatch(r'[0-9]+(,[0-9]+)*', line[0]), '缺少帧数据 ' + key)
        values = list(map(int, line[0].split(',')))
        require(min(values) > 0 and (key == 'scroll_ns' or len(values) == 3), '缺少有效样本 ' + key)
        result[key] = values
    require(min(result['scroll_counts']) >= 3 and sum(result['scroll_counts']) == len(result['scroll_ns']),
            '滑动帧数不一致或每轮少于 3 帧。')
    require(sum(result['scroll_steps']) < 60, '滚动位置越过合成列表。')
    return result


def metrics(data):
    times = sorted(data['scroll_ns'])
    return dict(cold_median_ms=statistics.median(data['cold_ms']),
                scroll_p95_ms=round(times[math.ceil(.95 * len(times)) - 1] / 1e6, 3),
                chat_median_ms=round(statistics.median(data['chat_ns']) / 1e6, 3))


def measure(device, name, digest, batch, report, baseline):
    device.ready()
    lines = device.shell('cmd', 'package', 'resolve-activity', '--brief', PACKAGE).splitlines()
    require(lines and re.fullmatch(re.escape(PACKAGE) + r'/[\w.$]+', lines[-1]), '没有唯一启动入口。')
    entry = lines[-1]
    cold = []
    for _ in range(6):
        device.shell('am', 'force-stop', PACKAGE)
        time.sleep(.7)
        cold.append(cold_ms(device.shell('am', 'start', '-W', '-n', entry)))
        time.sleep(1.2)
    device.shell('am', 'force-stop', PACKAGE)
    print(name, '冷启动 ms，首轮排除', cold, flush=True)
    row = dict(stage=name, sha256=digest, warmup_ms=cold[0], cold_ms=cold[1:])
    report.mkdir(parents=True, exist_ok=True)
    path = report / (name + '.json')
    with path.open('x') as out:
        json.dump(row, out, indent=2)
    try:
        raw = device.adb('shell', 'am', 'instrument', '-w', '-r', '-e', 'run', batch,
                         'org.fluxgram.qa/.PerformanceProbe', timeout=90)
    except subprocess.TimeoutExpired as exc:
        raise ValueError('QA3 探针 90 秒超时，最后阶段 ' + last_stage(exc.output)) from None
    row.update(frames(raw))
    values = metrics(row)
    row['metrics'] = values
    if baseline is not None:
        row['delta_percent_vs_25a'] = {k: round((v / baseline[k] - 1) * 100, 2) for k, v in values.items()}
    path.write_text(json.dumps(row, indent=2) + '\n')
    print(name, values, row.get('delta_percent_vs_25a', {}), flush=True)
    return values
