# 会话覆盖范围与遗漏提示

Fluxgram 的 `Coverage` 在内存中汇总一次会话列表快照。例如本轮看到 6 个会话，2 个被用户排除，1 个尚未加载，其余 3 个有 10 条未读、4 次提及，其中 1 个会话已静音。界面应显示“已统计 3 / 4 个已选会话，另有 2 个未选”，不能把缺失会话算作零未读。提及可能已经包含在未读数里，两者分开显示。

## 从三个实现中选择适合手机的做法

| 方案 | 已核对的行为 | Fluxgram 的选择 |
|---|---|---|
| [Archive-TG](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-scope/src/lib.rs#L219) | 归档查看器按账号、聊天与可见范围筛选。不同账号的私聊分别处理，授权配置无效时限制访问。独立的[检索模块](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-search/src/lib.rs#L29)处理查询词和回退条件。 | 聚合前先确定可统计的会话。保留账号边界。当前模块不保存原消息、编辑历史、已删内容或全文索引。 |
| [TGTLDR](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/dailydigest/service_test.go#L15) | 先确定参与总览的群，再等待各群到点和重试结束。分别处理无消息、生成失败和可纳入的摘要。 | 在本地明确区分未选、已选但数据不可用、已统计三种状态。计数可用且为零仍算已统计。未实现模型、自动摘要、定时推送或重复发送恢复。 |
| [Android 官方客户端](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/src/main/java/org/telegram/tgnet/TLRPC.java#L62056-L62070) | `Dialog` 自带未读和未读提及计数。[MessagesController](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/src/main/java/org/telegram/messenger/MessagesController.java#L7774) 提供当前会话列表和[静音状态](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/src/main/java/org/telegram/messenger/MessagesController.java#L19812)。 | 宿主可以直接提供这些数字和状态。无需为汇总另开 Telegram 会话或上传消息正文。 |

## 接入与计数口径

[Coverage.java](../core/src/org/fluxgram/core/Coverage.java) 是独立的 Java 8 类，无 Android API 依赖。宿主每次刷新应创建新实例，在同一线程对每个账号和会话的组合调用一次 `add(unread, mentions, muted, enabled, available)`。调用者负责去重和权限校验。类中不保留身份信息，无法判断重复调用或推断未传入的会话。

| enabled | available | 统计分类 | 未读、提及、静音 |
|---|---|---|---|
| 否 | 任意 | excludedChats | 全部忽略 |
| 是 | 否 | missingChats | 全部忽略 |
| 是 | 是 | coveredChats | 分别累计，静音不影响未读和提及 |

- 汇总前先过滤文件夹占位项和重复会话。无权限的会话只传排除标志和零值，无需读取内容。
- 如果知道某个会话已选但尚未加载，应传 `available=false`。若仅遍历已加载列表，必须说明统计仅覆盖该列表，不能宣称账号已全量同步。
- `totalChats = coveredChats + excludedChats + missingChats`。缺失数只代表已选但数据不可用的会话数。未读和提及分别将负数按零处理，总量到达整数上限后保持在上限。
- 本模块无网络、磁盘、消息读写或定时任务。它只计算当前快照，无法诊断上游缺失原因、评估消息质量或恢复历史。

## 复测记录

下列结果来自固定提交下的独立测试。未配置真实 Telegram 账号、Bot 或模型凭据。

| 对象 | 本轮结果 | 验证范围和限制 |
|---|---|---|
| Archive-TG `b0313efa` | 访问范围 8/8、搜索 2/2、调度 6/7 | 重跑原提交缓存的 Rust 测试程序。权限筛选、查询构造、常规调度用例通过。[自定义时区用例](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-schedule/tests/cron.rs#L27-L56)将马德里夏令时起点从 3 月改到 6 月，加载时出现 `TimeZone`。不能据此推断正常时区的定时任务全部失效。 |
| TGTLDR `adcd5f5d` | 每日总览包 14/14 个顶层测试通过，包含隔离数据库用例 | Go 1.26.12，PostgreSQL 17.12，模型与 Bot 使用测试替身。验证筛选、摘要来源、无消息、重算和投递等逻辑。 |
| TGTLDR 同一提交 | [恢复任务](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/scheduler/recovery_integration_test.go#L129-L158)原样运行 10 次，7 次通过、3 次失败 | 三次失败均发生在发送失败通知之前，模拟发送计数为 2，预期为 1，模型调用计数为 3。结果有波动，不能换算成生产故障率。后续如增加投递功能，需检查相同账号、日期和目标在重启后是否被重复投递。 |
| Fluxgram [CoverageTest](../core/tests/CoverageTest.java) | 88 项断言通过 | JDK 21 编译到 Java 8。涵盖空快照、零未读、两种排除条件、缺失、静音、刷新、负数和整数溢出。只测试纯 Java 逻辑。 |

### 复现

在 Fluxgram 根目录用 JDK 17 或 21 执行以下命令。输出只写入临时目录。

```sh
out=$(mktemp -d)
javac --release 8 -Xlint:all,-options -Werror -d "$out" \
  core/src/org/fluxgram/core/Coverage.java core/tests/CoverageTest.java
java -cp "$out" CoverageTest
```

在 Archive-TG 的 `b0313efac146d65e8ec5c30fbaeef0bccb8de620` 提交的 `rust/` 目录重新构建并执行同一组测试。最后一条命令在本环境会返回非零状态。

```sh
cargo test --locked -p ta-scope -p ta-search --lib -- --test-threads=1
cargo test --locked -p ta-schedule --test cron -- --test-threads=1
```

在 TGTLDR 的 `adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939` 提交的 `app/` 目录执行以下命令。请在非 root 的 Linux 环境中使用隔离的测试数据库。下面的临时实例只监听私有目录下的 Unix 套接字，子进程退出时停止服务。省略数据库参数会跳过关键测试。

```sh
(
  set -eu
  tmp=$(mktemp -d)
  initdb --auth=trust --locale=C -E UTF8 -D "$tmp/pg"
  pg_ctl -D "$tmp/pg" -l "$tmp/server.log" \
    -o "-c listen_addresses= -k $tmp/pg -p 55245" -w start
  trap 'pg_ctl -D "$tmp/pg" -m fast -w stop' EXIT
  export TGTLDR_TEST_DATABASE_URL="postgres://$(id -un)@/postgres?host=$tmp/pg&port=55245&sslmode=disable"
  go test -mod=readonly -count=1 -json ./internal/dailydigest
  go test -mod=readonly -count=10 -run '^TestRecoveryWorker$' -json ./internal/scheduler
)
```

## 代码与数据授权

- [Archive-TG 的 Rust 工作区](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/Cargo.toml#L5-L8)声明 GPL-3.0-or-later。Android 上游仓库附带 [GPLv2 正文](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/LICENSE)，[DialogsActivity 文件头](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java#L1-L7)明确允许 GPLv2 或更高版本。两者在允许升级的文件上可共同选 GPLv3。仅限 GPLv2 的部件无法按同一路径合并，仍需逐项核对整个分发包。此处独立编写统计逻辑，未引入 Archive-TG 的实现。
- [TGTLDR 许可证](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/LICENSE)为 PolyForm Noncommercial 1.0.0。仅做功能对照和测试，未移植、链接或随包分发其代码。商用复用需要另行确认授权。
- [Telegram API 条款](https://core.telegram.org/api/terms)和[内容许可条件](https://telegram.org/tos/content-licensing)另行限制内容使用和 AI 部署。统计权限不能替代处理聊天正文所需的相关授权，当前模块不会向模型提供 Telegram 数据。
