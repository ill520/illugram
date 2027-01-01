# 按账号手选线路的离线实验

这是 Fluxgram 0.7.0 的独立 Java 8 源码实验，遵循 [GPL-2.0-or-later](../../LICENSE)。两个虚构账号 A、B 各自手选蓝色或绿色。颜色没有网络含义。整个实验只在一个线程的内存里运行，不随 APK 安装。

## 运行

需要 Bash 和带有 Java 8 `--release` 支持的 JDK，已用 JDK 21 验证。从项目根目录执行下列命令。

```bash
./labs/routing/test.sh
```

脚本在临时目录编译并运行[测试](tests/ManualRoutingLabTest.java)，退出时清理目录。成功时输出以下一行。

```text
ManualRoutingLab PASS: 8 account/route scenarios + 1 invalid evidence scenario (simulation only)
```

## 读懂一次实验

[ManualRoutingLab](src/org/fluxgram/lab/routing/ManualRoutingLab.java) 用枚举限定账号、线路、观察结果和状态。每次手选都会生成一个新选择对象，模拟结果只对同一实验中仍生效的这次选择有效。`simulate` 返回值表示是否采纳了观察结果，采纳失败报告也返回 `true`。

| 顺序 | 手动操作 | A 的模拟线路 | B 的模拟线路 |
|---|---|---|---|
| 1 | 新建实验 | 无 | 无 |
| 2 | A 选择蓝，B 选择绿 | 等待结果，无 | 等待结果，无 |
| 3 | 分别模拟通过 | 蓝 | 绿 |
| 4 | A 模拟失败，随后给旧选择补一次通过 | 阻断，无 | 绿 |
| 5 | A 手动重新选择绿，再模拟通过 | 绿 | 绿 |
| 6 | 撤销 A | 无 | 绿 |

只有 `READY` 能返回颜色。其余状态返回空，表示停止。选入空线路会先撤销该账号的旧选择再报错。有效选择缺少观察结果时进入阻断。两账号即使选同一颜色也各自记录结果，模拟的是单个账号的故障。重新创建实验不会保留任何选择。

没有真实账号、网络地址、凭据、配置文件、后台任务、自动切换或直连选项。未接入代理配置页、宿主和 Telegram。详见[源码证据与适用边界](../../docs/account-routing.md)。
