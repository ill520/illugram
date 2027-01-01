# 收件箱和审批规则移植说明

移植范围限于收件箱排序、链接格式、权限判定和审批前的复查。两个核心类只做本地计算。它们不读取 Telegram 会话，不存储消息或草稿，不访问网络，也不启动 AI 或 MCP 服务。

## 收件箱

[tg-digest 0.7.1 原始片段](../third_party/tg-digest/SOURCE.md) 与 [Inbox.java](../core/src/org/fluxgram/core/Inbox.java) 对应。上游先过滤可读未读会话，再按未读提及数量降序、未静音优先、末条消息时间降序排序。Android 传入的提及和回复是布尔值，因而有以下差异。

| 顺位 | 条件 |
|---|---|
| 0 | 有未读且提及本人，包括同时回复本人 |
| 1 | 有未读且回复本人 |
| 2 | 其他未读 |
| 3 | 已读、未读数为零或无效。忽略残留的提及和回复标记 |

同级以最近消息优先。相同时间返回相等，使用稳定排序可保持既有顺序。未读总数不作为优先级。调用方须先按账号和聊天过滤可读范围，传入确实指向本人、来自他人的标记。缺少回复信息时传 `false`。本方法没有静音参数，手动标记未读而计数为零的会话也需由调用方另外处理。

`Inbox.messageLink` 仅用于已知服务端消息编号的频道或超级群。优先使用公开用户名，缺失时从 `-100…` 格式的会话 ID 构建成员可用的私有链接。增加了对用户名和消息编号的校验，无法安全拼接时返回 `null`。普通群和私聊可在应用内按账号、聊天、消息三项定位。TDLib 返回的本地消息 ID 与 Telegram 链接编号格式不同，使用 TDLib 时优先调用其 `getMessageLink`，避免直接套入模板。

## 审批

[NetGram 1.1.0 原始片段](../third_party/netgram/SOURCE.md) 与 [Guard.java](../core/src/org/fluxgram/core/Guard.java) 对应。写操作的定义包括发送消息及触发回调按钮。交互式发送一律经过用户确认，必须使用 `Guard.interactive` 判断。

| Android 权限 | NetGram 原名 | 可读 | 原规则写入 `decide` | 交互写入 `interactive` | 未发送时能否人工批准 |
|---|---|---|---|---|---|
| OFF 或未设置 | off | 否 | DENY | DENY | 否 |
| READ | read | 是 | DENY | DENY | 否 |
| REVIEW | write | 是 | QUEUE | QUEUE | 是 |
| FULL | full | 是 | ALLOW | QUEUE | 是 |

每个账号的每个聊天独立设置。批准前须重新读取目标账号和聊天对应的实时权限，并将最新发送状态传给 `Guard.canApprove`。已撤销写权限或已发送的草稿均不能批准。此函数只检查两个条件，调用方还要核对用户看到的目标和内容、登录状态、草稿有效性，在网络请求期间防止重复点击，保证一个草稿同时最多有一次发送在途。

## 复测

原项目分别取自上述链接所列提交。使用虚构会话和模拟传输，未登录真实账号。以下统计覆盖的范围不同。

| 检查 | 结果 | 覆盖范围 |
|---|---|---|
| tg-digest 原仓库 Vitest | 141 / 141 | 单元、工具和标准输入输出测试，共 3 个文件 |
| NetGram 工具独立模拟 | 10 / 10 | 加载上游工具和授权模块，替换 Telegram 通信，验证四档权限下的读取、文本与回调分支 |
| NetGram 审批接口独立模拟 | 9 / 9 | 加载上游草稿批准处理函数和磁盘存储模块，替换 HTTP 返回封装及 Telegram 通信。缺失、撤权、批准和重复请求依次得到 404、403、200、409 |
| InboxTest | 55 / 55 | 排序、相等情况、极端时间值、回链格式和无效输入 |
| GuardTest | 34 / 34 | 原权限与交互权限矩阵、撤权和重复批准 |

NetGram 两组为移植时独立执行的模拟检查。下列命令只复跑随本项目分发的 JVM 测试。在项目根目录使用 JDK 17 或 21。

```sh
out=$(mktemp -d)
javac --release 8 -d "$out" \
  core/src/org/fluxgram/core/Inbox.java core/src/org/fluxgram/core/Guard.java \
  core/tests/InboxTest.java core/tests/GuardTest.java
java -cp "$out" InboxTest
java -cp "$out" GuardTest
```

## 许可

移植保留了 [Ikromjon Ochilov 的 MIT 授权](../third_party/tg-digest/LICENSE) 与 [Dmitrii Galkin 的 MIT 授权](../third_party/netgram/LICENSE)。发布包含这些代码的产品时须保留相应的完整版权及许可声明。
