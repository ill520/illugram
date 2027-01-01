# 多账号与助手范围

本次比较的是用户能否辨别异常、账号之间是否隔离、旧结果能否重新打开已关闭的范围。各项目的测试覆盖面差异很大，不能按通过数量排名。

## 结论与取舍

| 场景 | 对照结果 | Android 取舍 |
|---|---|---|
| 一次加载多个账号，部分失败 | [telegram-mcp 逐账号读取](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/accounts.py#L7)在模拟两个失败后仍返回第三个正常账号，但两个失败显示相同文案。[Panel 状态分类](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/frontend/src/utils/telegramStatus.ts#L16)能区分超时和无法读取资料 | 参考 MCP 隔离失败，参考 Panel 呈现原因。在客户端按错误类型分类，超时不触发注销 |
| 批操作结果 | Panel 的[导入结果汇总](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/frontend/src/utils/importResultFeedback.ts)能单列部分成功。MCP 的账号列表没有这种三态统计 | 对批量任务逐项记录结果，面向用户的汇总优先参考 Panel。该项为后续设计 |
| 助手可读聊天 | MCP [授权测试](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/tests/test_folder_allowlist.py#L110)覆盖账号隔离、排除、刷新失败与乱序。Panel 的账号分类用于管理账号，不能作为助手读取聊天的许可 | 核心实现 [FolderScope](../core/src/org/fluxgram/core/FolderScope.java) 管理每个账号手动确认的对话集合。读写等级交给 [Guard](../core/src/org/fluxgram/core/Guard.java) |
| 限流与重试 | MCP [按账号限流测试](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/tests/test_floodgate_runtime.py#L138)执行了模拟调用。Panel [重试设置测试](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/frontend/tests/batchRetrySettings.test.mjs#L8)只检查页面内容 | 若增加后台任务，分账号处理服务端等待时间。发送结果未知时避免重复投递。此处没有实测 .NET 调度器，也未移植批量发送 |

## 复测记录

所有输入均为本机测试数据。未登录账号、发消息、连接 Telegram 或运行 Panel 后端。

| 项目 | 原始提交 | 环境和范围 | 结果 |
|---|---|---|---|
| telegram-mcp 3.5.63 | [78ea0528](https://github.com/chigwell/telegram-mcp/tree/78ea0528af46581b89f97d3af6ca182f41baa6eb) | Python 3.13.5，pytest 9.1.1，26 个测试文件 | 430 项通过 |
| Telegram-Panel 1.31.90 | [3320211f](https://github.com/moeacgx/Telegram-Panel/tree/3320211f296ce71bb20a34ebcb8df67d55607f3b) | Node.js 24.22.3，全部前端测试，含源码文本匹配和运行时调用 | 162 项通过，无跳过 |
| Fluxgram | [FolderScopeTest](../core/tests/FolderScopeTest.java) | JDK 21，Java 8 目标，纯 JVM | 24 项断言通过 |

另外直接调用两边的状态处理函数，观察故障是否会影响其他账号。MCP 的 `get_me()` 依次模拟超时、无法获得资料和成功，Panel 调用前端分类函数。两者位于不同处理层，结果只比较面向用户的状态表达。

| 模拟情形 | MCP 账号列表 | Panel 前端分类函数 |
|---|---|---|
| 超时 | 无法获取资料 | “请求超时”命中暂时异常和不确定状态 |
| 资料缺失 | 无法获取资料 | “无法获取账号资料”只命中不确定状态 |
| 正常 | 能继续返回第三个测试账号 | “账号正常”两类均未命中 |
| 错误文案换成英文 | 本次未测 | “TIMEOUT”两类均未命中。该函数依赖特定中文文本 |

另给 Panel 汇总函数传入成功、已导入但附带错误、失败各一条，得到完整成功 1、部分成功 1、失败 1。以上探针独立于原项目测试数。

## 重现测试

在上述固定提交的独立副本运行。MCP 使用锁文件中开发依赖和自动生成的测试配置。Panel 在 frontend 目录安装锁文件依赖后使用 Node 测试入口。以下为 Bash 命令。

```bash
# telegram-mcp 仓库根目录
uv sync --frozen --group dev --no-install-project
cases=(
  session_pool client_identity chat_allowlist topic_allowlist folder_allowlist
  chat_blocklist chat_archive chat_notification_settings chats search_global_pages
  search_global_cursor list_chats_metadata list_chats_last_message export_unread_messages
  export_unread_error message_links save_draft_topic save_draft_formatting read_topic_id
  mark_topic_by_id deletion_audit default_send_as flood_wait floodgate_gate
  floodgate_breaker floodgate_runtime
)
files=()
for name in "${cases[@]}"; do files+=("tests/test_${name}.py"); done
env -i PATH="$PATH" HOME="$(mktemp -d)" PYTHON_DOTENV_DISABLED=1 \
  .venv/bin/python -m pytest -q "${files[@]}"

# Telegram-Panel 仓库的 frontend 目录
pnpm install --frozen-lockfile
timeout 60s node --test tests/*.test.mjs

# Fluxgram 根目录
out=$(mktemp -d)
javac --release 8 -d "$out" core/src/org/fluxgram/core/FolderScope.java core/tests/FolderScopeTest.java
java -cp "$out" FolderScopeTest
```

## 范围和接入边界

1. 每个账号用稳定的登录用户 ID。对话 ID 保留 Android 客户端使用的有符号 64 位格式，避免用显示名或手机号作为键。
2. 更改可读范围时先调用 `beginRefresh`，让旧范围立即失效。只有显式选择且未被排除的完整对话列表才能提交。集合缺失或含空值、零 ID 时整次拒绝。若将来接入 Telegram 文件夹，需要先解析并确认具体会话，动态分类不自动产生助手权限。
3. 未完成加载时调用 `fail`。每次刷新只能成功提交一次，旧请求无法覆盖更新的结果。注销时调用 `forget`。类本身无持久化、网络或消息正文。
4. 每次读取与批准前都需按当前账号、对话和操作重新核对。此范围控制器只服务于辅助功能，不改变用户在原客户端浏览、收发消息的能力。范围许可不代表聊天数据可提供给外部模型。

## 代码来源

telegram-mcp 的[项目许可](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/LICENSE)为 Apache-2.0。Telegram-Panel 快照包含第三方组件声明，未找到仓库级再分发许可。为避免把许可范围不同的代码混入 Android，FolderScope 使用独立 Java 实现，两份上游代码均未复制进该类。复测用的仓库、运行时和模拟登录文件均不随应用分发。
