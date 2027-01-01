# Telegram-Panel 后端实测

**选定的 24 个本地用例全部通过。** 它们来自 [Telegram-Panel 1.31.90 的 7 个测试文件][tests]，共 22 个原始测试方法，其中一个模板方法带 3 行输入。原 Web.Tests 工程恢复依赖时在 260 秒处超时。本次结果来自独立精简程序集，未运行完整解决方案、VSTest 或在线系统。

[逐项结果、依赖与源码散列](validation/panel-backend.txt) · [前端结果和来源对照](accounts-actions.md)

## 结果如何影响安卓设计

| 测试范围 | 通过数 | 观察到的行为 | 对 Fluxgram 的建议 |
| --- | ---: | --- | --- |
| [批任务暂停与取消][barrier] | 9 | 暂停与启动竞争时暂停优先。重复收尾不会覆盖暂停。取消可先写入状态，再等旧执行实例退出。超时后旧实例仍可能存活。已完成的任务不可再取消 | 单列“正在停止”，旧实例退出前禁用再次启动 |
| [批任务进入处理器前的竞态][worker] | 3 | 领取任务后发生暂停或取消，记录处理器的调用数为零。宿主停止后，即便处理器正常返回也未被记为已完成 | 执行前再核对任务状态，宿主结束时保留可恢复状态 |
| [SQLite 暂停与编辑][edit] | 1 | 真实 EF Core 仓储把运行中记录先置为 `pausing`，拒绝修改。确认到 `paused` 后可编辑 | 用实际状态控制编辑入口，避免仅依赖按钮点击 |
| [Cron 时间与重复调度][cron] | 4 | 小时任务实测落在目标时刻后 1–300 秒，分钟任务不越过 59 秒，延迟配置为零时精确命中。上次任务处于 `pausing` 时，手动触发抛出预期错误，数据库中仍只有 1 个批任务 | 日报手动刷新和定时任务共享运行记录。随机延迟按下次计划时间封顶 |
| [文本模板换行][template] | 3 | 字面 `\n`、`/n` 都变成换行，普通文本原样保留 | 预览应明确展示换行结果，链接中也可能含 `/n` |
| [DataSync 取消分类][cancel] | 3 | 单次请求取消且全局同步令牌有效时判为临时取消。全局取消和普通超时都不走这个分支 | 分开显示请求取消、用户停止和其他错误 |
| [DataSync 结果序列化][config] | 1 | 失败明细用 `accountId/phone/error`，跳过明细用 `AccountId/Phone/Reason` | 自有导出格式统一命名，默认省略手机号 |

**暂停测试存在两种不同的仓储语义。** [模拟仓储][fake] 依靠[接口默认方法][iface]立即写入 `paused`。[真实 SQLite 仓储][repo] 先置为 `pausing`，再确认。前两组验证了执行控制逻辑，第三组验证了数据库中的编辑条件。没有把执行超时和真实 SQLite 仓储组合成端到端用例，不能据此认定生产环境超时后一定已暂停。

重复调度只验证了上次状态为 `pausing` 的手动触发分支。[生产代码][duplicate] 也检查 `pending`、`running`、`paused`，这些分支未在本组动态验证。随机延迟只核对本轮的边界。DataSync 用例检查分类和 JSON 字段，没有执行账号同步、状态写回或 Telegram 操作。模板用例只覆盖换行。

## 复核方法

1. 对照上游源码包的 PAX 提交号 `3320211f296ce71bb20a34ebcb8df67d55607f3b`，逐字节比对 64 份来源文件。原目录只读。Telegram-Panel 未找到覆盖整仓的明确再分发授权，因此没有将其源码或二进制带入 Fluxgram。
2. 按上游 `global.json` 选择 Linux x64 .NET SDK 8.0.416，核对 [Microsoft 发布元数据][sdk] 中的 SHA-512。使用 `dotnet nuget verify --all` 验证精简程序集采用的 13 个包，退出码为 0。证书吊销检查使用离线模式。编译器给出 5 条 CS1701 框架程序集版本匹配警告，运行时没有因此失败。
3. 用 SDK 自带的 Roslyn 和 .NET 8.0.22 引用程序集编译。保留 56 份完整生产文件与 7 份完整测试文件。另从 [DataSyncService.cs][sync] 取第 1–2、12、17–18、21–24、544–594、627–631 行，保留两个静态方法、序列化选项和记录类型的原始实现，补齐外层结束括号。没有重写断言、仓储、处理器或调度器。原测试自己提供的内存仓库与记录处理器只在对应测试中使用。数据库测试使用 EF Core 8.0.34 和内存 SQLite。
4. 临时入口按方法白名单依次反射调用。每次创建新的测试类实例，读取原始 `InlineData`，等待异步方法返回，抛出异常就记为失败。测试进程通过 seccomp 禁止创建 IPv4 和 IPv6 套接字，启动前验证限制生效。单核串行执行，整组限时 60 秒。未启动面板应用、登录账号、使用代理或收发消息。

如需在已完成 Release 构建的上游测试工程中复核同一筛选范围，可在仓库根目录运行下列命令。先将 `EVIDENCE` 设为本报告附带的 `panel-backend.txt` 绝对路径。以下为独立复核办法，本次未跑通该完整工程路径。

```bash
set -eu
filter=$(python3 - "$EVIDENCE" <<'PY'
from pathlib import Path
import sys
names = [line.split()[1] for line in Path(sys.argv[1]).read_text().splitlines()
         if line.startswith("PASS TelegramPanel.Web.Tests.")]
assert len(names) == 24 and len(set(names)) == 22
print("|".join("FullyQualifiedName=" + name for name in sorted(set(names))))
PY
)
DOTNET_PROCESSOR_COUNT=1 timeout 60s nice -n 2 dotnet test \
  tests/TelegramPanel.Web.Tests/TelegramPanel.Web.Tests.csproj \
  --no-build --no-restore -c Release -m:1 --filter "$filter"
```

[tests]: https://github.com/moeacgx/Telegram-Panel/tree/3320211f296ce71bb20a34ebcb8df67d55607f3b/tests/TelegramPanel.Web.Tests
[barrier]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/tests/TelegramPanel.Web.Tests/BatchTaskExecutionBarrierTests.cs
[worker]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/tests/TelegramPanel.Web.Tests/BatchTaskBackgroundServiceCancellationTests.cs#L17-L50
[edit]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/tests/TelegramPanel.Web.Tests/BatchTaskNamePersistenceTests.cs#L116-L145
[cron]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/tests/TelegramPanel.Web.Tests/ScheduledTaskRandomDelayTests.cs
[template]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/tests/TelegramPanel.Web.Tests/TemplateRenderingServiceTests.cs
[cancel]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/tests/TelegramPanel.Web.Tests/DataSyncServiceCancellationTests.cs
[config]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/tests/TelegramPanel.Web.Tests/DataSyncTaskConfigTests.cs
[fake]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/tests/TelegramPanel.Web.Tests/BatchTaskExecutionBarrierTests.cs#L334-L351
[iface]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Data/Repositories/IBatchTaskRepository.cs#L13-L17
[repo]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Data/Repositories/BatchTaskRepository.cs#L58-L76
[duplicate]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Services/ScheduledTaskService.cs#L167-L171
[sync]: https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Services/DataSyncService.cs
[sdk]: https://builds.dotnet.microsoft.com/dotnet/release-metadata/8.0/releases.json
