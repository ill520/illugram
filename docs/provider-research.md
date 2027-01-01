# 0.6.0 离线模型协议选型

2026-12-27 UTC 实施前调研。通过 GitHub 公开 REST 数据读取各仓库 `releases/latest`、标签对应的提交、源码、许可证及最近 35 个议题和合并请求，另追查了与鉴权直接相关的旧议题。下面的日期按 UTC 记录。议题是社区反馈，未复现其环境，关闭状态也不能证明某一版已修复。

## 版本、维护与下载证据

| 项目 | 核对的版本与提交 | 发布日期 | 公开下载口径 |
| --- | --- | --- | --- |
| CC Switch | [v4.0.63](https://github.com/farion1231/cc-switch/releases/tag/v4.0.63) · [8bd49eb5993e3e291353d111dc171e35b515ff4c](https://github.com/farion1231/cc-switch/tree/8bd49eb5993e3e291353d111dc171e35b515ff4c) | 2026-12-26 | [发布附件](https://api.github.com/repos/farion1231/cc-switch/releases/498522791)中 macOS.dmg 为 19,500 次，Windows.msi 为 3,711 次，Linux-x86_64.deb 为 836 次 |
| OpenAI 官方 Java SDK | [v5.12.1](https://github.com/openai/openai-java/releases/tag/v5.12.1) · [e63bf879404c242dc69a2818b78062ab267d7856](https://github.com/openai/openai-java/tree/e63bf879404c242dc69a2818b78062ab267d7856) | 2026-12-23 | [发布记录](https://api.github.com/repos/openai/openai-java/releases/493942354)附件为空，未取得 Maven Central 实际下载量 |
| Anthropic 官方 Java SDK | [v3.27.0](https://github.com/anthropics/anthropic-sdk-java/releases/tag/v3.27.0) · [848ca577dcc010e2ede36cac241f392549734191](https://github.com/anthropics/anthropic-sdk-java/tree/848ca577dcc010e2ede36cac241f392549734191) | 2026-12-22 | [发布记录](https://api.github.com/repos/anthropics/anthropic-sdk-java/releases/493337366)附件为空，未取得 Maven Central 实际下载量 |

各项目近一周都有发布，均可找到近期反馈。表中数字是取样时单个安装包的 `assets[].download_count`，省略相同文件名前缀 `CC-Switch-v4.0.63-`。计数会变化，未计入签名或更新清单，不能推算独立用户、Android 安装量或安全性。SDK 的下载量未知，选择这两者主要依据协议提供方直接维护、可追溯的请求构造与测试样本。

## 代码与社区反馈

- **CC Switch** 的 [适配器分派](https://github.com/farion1231/cc-switch/blob/8bd49eb5993e3e291353d111dc171e35b515ff4c/src-tauri/src/proxy/providers/mod.rs#L117-L156) 把服务类型与协议实现分开。[模型发现](https://github.com/farion1231/cc-switch/blob/8bd49eb5993e3e291353d111dc171e35b515ff4c/src-tauri/src/services/model_fetch.rs#L120-L254) 处理多种列表结构、候选路径、分页边界和错误脱敏。[请求头分支](https://github.com/farion1231/cc-switch/blob/8bd49eb5993e3e291353d111dc171e35b515ff4c/src-tauri/src/services/model_fetch.rs#L383-L432) 对应 [#3738](https://github.com/farion1231/cc-switch/issues/3738)（6 月 4 日，已关闭）报告的 Anthropic 列表鉴权错误。12 月 26 日的 [#11023](https://github.com/farion1231/cc-switch/issues/11023) 报告组织身份混淆，[#11039](https://github.com/farion1231/cc-switch/issues/11039) 报告数据库维护阻塞列表。这里选择显式协议、单页小列表和独立会话，禁止跨协议重试、自动探测及全局共享选择。
- **OpenAI Java** 在 [ClientOptions](https://github.com/openai/openai-java/blob/e63bf879404c242dc69a2818b78062ab267d7856/openai-java-core/src/main/kotlin/com/openai/core/ClientOptions.kt#L225-L300) 处理 Bearer 和带 /v1 的基址。[ModelServiceImpl](https://github.com/openai/openai-java/blob/e63bf879404c242dc69a2818b78062ab267d7856/openai-java-core/src/main/kotlin/com/openai/services/blocking/ModelServiceImpl.kt#L117-L141) 与 [ChatCompletionServiceImpl](https://github.com/openai/openai-java/blob/e63bf879404c242dc69a2818b78062ab267d7856/openai-java-core/src/main/kotlin/com/openai/services/blocking/chat/ChatCompletionServiceImpl.kt#L135-L161) 分别拼接 models 和 chat/completions。取首个选择的 message.content。[#1574](https://github.com/openai/openai-java/issues/1574)（12 月 22 日，开放）报告调试日志包含请求与响应正文，[日志实现](https://github.com/openai/openai-java/blob/e63bf879404c242dc69a2818b78062ab267d7856/openai-java-core/src/main/kotlin/com/openai/core/http/LoggingHttpClient.kt#L109-L169) 单独处理头部遮盖。演练不写日志，不透传异常和错误正文。
- **Anthropic Java** 的 [模型列表](https://github.com/anthropics/anthropic-sdk-java/blob/848ca577dcc010e2ede36cac241f392549734191/anthropic-java-core/src/main/kotlin/com/anthropic/services/blocking/ModelServiceImpl.kt#L99-L121) 和 [消息](https://github.com/anthropics/anthropic-sdk-java/blob/848ca577dcc010e2ede36cac241f392549734191/anthropic-java-core/src/main/kotlin/com/anthropic/services/blocking/MessageServiceImpl.kt#L88-L119) 各自包含 v1 路径段。[消息测试](https://github.com/anthropics/anthropic-sdk-java/blob/848ca577dcc010e2ede36cac241f392549734191/anthropic-java-core/src/test/kotlin/com/anthropic/models/messages/MessageTest.kt#L23-L42) 使用文本块。演练带 x-api-key 占位头、anthropic-version 2023-06-01 和 max_tokens，读取 content 中的 text 块。[#446](https://github.com/anthropics/anthropic-sdk-java/issues/446)（12 月 16 日，已关闭）报告清理回调持有执行器，[#427](https://github.com/anthropics/anthropic-sdk-java/issues/427)（10 月 5 日，已关闭）报告共享刷新任务的取消影响其他调用方。演练不建后台执行器、共享凭据缓存或自动刷新任务。

## 许可、依赖和 Android 成本

| 项目 | 许可证及依赖 | Android 取舍 |
| --- | --- | --- |
| CC Switch | [MIT](https://github.com/farion1231/cc-switch/blob/v4.0.63/LICENSE)，[Cargo 清单](https://github.com/farion1231/cc-switch/blob/v4.0.63/src-tauri/Cargo.toml)包括 Tauri 2、Tokio、reqwest、rusqlite、进程与更新插件 | 桌面进程管理、文件配置、网络代理和原生库会扩大可接触的数据范围，移植需评估 ABI、沙箱、存储和更新机制。仅参考协议分派 |
| OpenAI Java | [Apache-2.0](https://github.com/openai/openai-java/blob/v5.12.1/LICENSE)，Kotlin、[OkHttp 4.12.1、Jackson 发布版本 2.21.8](https://github.com/openai/openai-java/blob/v5.12.1/gradle/libs.versions.toml) | 引入完整模型类型、反射与 HTTP 栈会增加 DEX、R8 规则和依赖对齐成本，需审查日志、重试与服务端数据留存 |
| Anthropic Java | [Apache-2.0](https://github.com/anthropics/anthropic-sdk-java/blob/v3.27.0/LICENSE)，[旧版及早期第三方贡献保留 MIT](https://github.com/anthropics/anthropic-sdk-java/blob/v3.27.0/LICENSE-MIT)，Kotlin、[OkHttp 4.12.0、Jackson 2.18.13](https://github.com/anthropics/anthropic-sdk-java/blob/v3.27.0/gradle/libs.versions.toml) | 与另一 SDK 同用时需评估传递依赖版本、线程生命周期、低 API 兼容与包体。Java 8 要求不能直接证明 Android 兼容 |

只参考协议行为，独立实现有限的本机演练。未复制源码、二进制、图标或依赖，未实测引入上游后的包体差值。分发上游代码前还需核对 MIT 版权声明、Apache 通知及宿主许可兼容性。真实 HTTP 调用需要 Android 的 INTERNET 权限，可能把密钥、提示和元数据交给外部服务。本模块不增加权限，不使用网络、套接字、DNS、外部文件、真实聊天或保存的密钥。使用固定无效占位头和虚构模型，仅校验约定的请求与固定响应。不能据此判断服务可用、密钥有效、模型能力、价格或配额。

## 本版验证范围

从「模型配置」进入「离线协议演练」，选择「OpenAI 兼容」或「Anthropic」。本机模拟服务校验 GET /v1/models 请求头，返回两个虚构 ID。手动选择后点「测试所选模型」。两条路径都只发送固定提示“请只回复「演练成功」。”到进程内模拟服务。界面显示测试的 ID 与解析出的回复，切换协议后需重新选择。原有简报和起草配置保留 v1 格式，演练不读写其存储。

| 协议 | 消息路径和限制字段 | 本次接受的回复字段 |
| --- | --- | --- |
| OpenAI 兼容 | POST /v1/chat/completions，`max_completion_tokens=32` | `choices[0].message` 中的 assistant 角色与 content 字符串 |
| Anthropic | POST /v1/messages，`max_tokens=32` | 顶层 assistant 角色和 `content[0]` 中的 text 类型与文本 |

[接口](../preview/src/org/fluxgram/preview/ModelProvider.java)为每个协议页面创建独立会话。[离线实现](../preview/src/org/fluxgram/preview/OfflineModelProvider.java)复用原列表解析上限（65,536 个字符、16 层、去重前最多 256 条），再限制为本协议的虚构 ID。只接受与选择匹配的单一文本回复，内容必须为“演练成功”。真实供应商可能包含额外字段、分页、工具、流式数据或模型别名，这些超出本轮测试范围。

同一会话内测试至少间隔 2 秒。模拟服务返回 429 时，该会话的列表与测试均冷却 2 秒。关闭或切换协议会丢弃会话，限制仅用于演练。401、403、超时、服务错误和格式错误转换为本地提示，不回显服务正文、原始异常或请求头。[协议测试](../android/test/org/fluxgram/preview/OfflineModelProviderTest.java)注入错误和畸形回复，[面板测试](../android/test/org/fluxgram/ui/ModelPanelTest.java)覆盖手选、切换及原配置隔离。
