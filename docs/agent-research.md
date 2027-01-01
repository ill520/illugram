# 0.6.0 离线演练的授权与回放

在修改代码前，于 2026-12-27（UTC）通过 GitHub 读取下列发布标签、提交源码、依赖清单、许可及公开工单。两套 SDK 仅用于设计对照，未下载运行库、移植源码或接入服务。下列维护数据是当次快照，工单描述来自提交者，未在本地复现上游问题。

## 方案与依据

| 项目 | 固定版本与维护证据 | 许可、依赖与 Android 成本 |
|---|---|---|
| OpenAI Agents SDK for Python | [v0.30.0](https://github.com/openai/openai-agents-python/releases/tag/v0.30.0)，提交 [46167fb392dda864984e2097f4157a9cef588588](https://github.com/openai/openai-agents-python/tree/46167fb392dda864984e2097f4157a9cef588588)。12 月 24 日发布，仓库未归档，12 月 27 日仍有推送 | [MIT](https://github.com/openai/openai-agents-python/blob/46167fb392dda864984e2097f4157a9cef588588/LICENSE)。[依赖清单](https://github.com/openai/openai-agents-python/blob/46167fb392dda864984e2097f4157a9cef588588/pyproject.toml)要求 Python 3.10+、OpenAI SDK、Pydantic、MCP、Requests、WebSockets 等。引入解释器、打包原生依赖、管理版本与服务端连接对离线 Java 应用成本过高 |
| MCP TypeScript SDK 客户端 | [v2.6.0](https://github.com/modelcontextprotocol/typescript-sdk/releases/tag/v2.6.0)，提交 [fae78de4b96fac9a5999e8dbbaf089750e60461f](https://github.com/modelcontextprotocol/typescript-sdk/tree/fae78de4b96fac9a5999e8dbbaf089750e60461f)。12 月 17 日发布，未归档，12 月 24 日有推送 | [客户端清单](https://github.com/modelcontextprotocol/typescript-sdk/blob/fae78de4b96fac9a5999e8dbbaf089750e60461f/packages/client/package.json)标为 Apache-2.0，Node ≥20，依赖 core、Zod、EventSource、cross-spawn、OpenTelemetry API 等。[根许可](https://github.com/modelcontextprotocol/typescript-sdk/blob/fae78de4b96fac9a5999e8dbbaf089750e60461f/LICENSE)说明部分历史贡献仍为 MIT，新代码转为 Apache-2.0，非规范文档贡献为 CC-BY-4.0。若移植需核查逐文件许可和 GPL 组合版本。Android 需另付运行时、桥接、进程隔离与协议升级成本 |

**下载量**　两次 GitHub Release API 查询的附件列表均为空，无可加总的附件下载量。补查包仓库时，[PyPI Stats](https://pypistats.org/api/packages/openai-agents/recent) 返回 openai-agents 最近一周 3,650,505 次，[npm](https://api.npmjs.org/downloads/point/2026-12-19:2026-12-25/@modelcontextprotocol/client) 的 @modelcontextprotocol/client 在 12 月 19 至 25 日共 25,097,628 次。两者均含多个版本、自动化和间接依赖。没有源码压缩包下载数据。没有把星标、推送频率当作安装量或安全性证据。

### 授权归属与失败恢复

- Python SDK 的[授权归属校验](https://github.com/openai/openai-agents-python/blob/46167fb392dda864984e2097f4157a9cef588588/src/agents/run_context.py#L275-L306)核对存活的原代理对象，[请求标识解析](https://github.com/openai/openai-agents-python/blob/46167fb392dda864984e2097f4157a9cef588588/src/agents/_tool_identity.py#L111-L148)分开处理请求 ID、服务端标签和工具名。采用按会话和精确请求绑定的思路。计划编号仅供查看，新会话即使也显示 #1，仍需重新授权。
- [#6974](https://github.com/openai/openai-agents-python/issues/6974)（12 月 23 日，已关闭）报告同轮保存失败时，恢复流程可能重复执行已经完成的工具。[#7042](https://github.com/openai/openai-agents-python/issues/7042)（12 月 27 日，核查时开放）报告连续审批中先前输出被误判为重复。这里每次只允许一份计划。确认时先消费，再检查权限、时限和频率。储存状态不明就停止，请用户重新打开待办核对。不会从日志恢复动作。
- **隐私与权限**　远程模型、调用追踪或可恢复会话可能接触参数、结果和历史。示例端不向服务提供聊天、账号或密钥。操作记录只含序号、固定的示例账号标签、固定动作与状态，不记录标题、对话 ID、正文、关键词、公开地址或错误详情。

### 能力边界与外部工具

- TypeScript 客户端按方法[核验服务端声明的能力](https://github.com/modelcontextprotocol/typescript-sdk/blob/fae78de4b96fac9a5999e8dbbaf089750e60461f/packages/client/src/client/client.ts#L1495-L1542)，在[调用结果返回前校验输出](https://github.com/modelcontextprotocol/typescript-sdk/blob/fae78de4b96fac9a5999e8dbbaf089750e60461f/packages/client/src/client/client.ts#L2567-L2573)。客户端的能力声明不能替用户授权。这里使用固定动作枚举。目标列表、计划生成、授权和实际确认共用资格检查，输入文字只作为数据。
- [#2162](https://github.com/modelcontextprotocol/typescript-sdk/issues/2162)（12 月 23 日更新，已关闭）讨论参数格式错误与工具执行错误的分类。[#2739](https://github.com/modelcontextprotocol/typescript-sdk/issues/2739)（12 月 25 日更新，核查时开放）报告旧版 1.26.0 在事件流提前结束后仍等待超时。两条反馈仅用于确定输入拒绝及异常中止边界，未认定当前版也受影响。
- **隐私与权限**　远程传输需要网络，子进程工具需要独立限制文件、环境变量与凭据的可见范围。两者均未接入。离线计划不启动外部命令或插件，不增加 Android 权限和第三方依赖。

## 在示例收件箱验证

1. 进入「更多操作 → 助手控制台 → 工作 → 新建单项计划 → 读取一条预览」。选择聊天后预览、单次授权并确认。点击「打开示例聊天」才进入同一条本机示例预览。仅匹配关键词不会自动打开聊天。
2. 在「权限」给示例个人聊天选择「需审批」，再模拟回复私信。核对账号、对话 ID、消息编号和文字。确认模拟后待办仍为空。点击「转为待审批草稿」，核对新计划，重新授权并确认。两次执行须相隔至少 3 秒。回到「待办」可审核这条草稿。已有草稿不会被覆盖。
3. 授权后撤销、切换账号范围、替换聊天快照、变更权限、切至后台或超时再尝试。旧确认均不生效。从生成起计时 120 秒，授权不延长时间。回放只显示最近计划的步骤，最多保留最近 25 个事件，关闭后清除。
4. 简介及加入单个公开地址只演练所选账号的动作。发送和回复也仅模拟。控制台不处理导入的聊天，不允许将任何操作发给真实客户端。

**测试边界**　[会话测试](../android/test/org/fluxgram/ui/AgentSessionTest.java)用内存存储模拟写入后报错，再重建工作台和会话，验证草稿单份保留、旧授权失效。[界面测试](../android/test/org/fluxgram/ui/AgentConsoleTest.java)覆盖原生示例预览、二次审批、暂停、过期与无障碍错误提示。重建测试未杀死 Android 进程。限速按工作台和账号保存在内存中，重建工作台会重置限速。真实设备、外部 SDK 与 Telegram 服务均不在这些测试范围内。
