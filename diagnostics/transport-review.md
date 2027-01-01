# 匿名诊断的技术选择

2026-12-27 UTC 开发前核对公开接口、源码、构建依赖和社区记录。只诊断固定 HTTPS 目标，不使用用户凭据、账号、聊天、代理订阅或自定义 URL。诊断应用与离线工作台分包安装。

## 客户端选型

- [Android HttpURLConnection](https://developer.android.com/reference/java/net/HttpURLConnection) 默认可跨来源重定向。按请求禁用重定向与本地缓存。不更换 [HttpsURLConnection](https://developer.android.com/reference/javax/net/ssl/HttpsURLConnection) 的证书校验器或域名检查器。使用[网络安全配置](https://developer.android.com/privacy-and-security/security-config)限定系统 CA 和 HTTPS。Android 侧要求 API 24+。SDK 内置接口没有单独下载量，相关源码不同于桌面 OpenJDK。
- 主机实测使用 JDK 21。对照 [OpenJDK 21u，125d88950606beb4fedae0721a422ec5a352c1e4](https://github.com/openjdk/jdk21u/blob/125d88950606beb4fedae0721a422ec5a352c1e4/src/java.base/share/classes/java/net/HttpURLConnection.java#L341-L359) 的重定向默认值及 [TLS 接口](https://github.com/openjdk/jdk21u/blob/125d88950606beb4fedae0721a422ec5a352c1e4/src/java.base/share/classes/javax/net/ssl/HttpsURLConnection.java#L183-L193)。当次上游记录时间为 12 月 15 日，源文件注明 GPLv2 加 Classpath Exception，未移植其实现或分发 JDK。
- OkHttp 原仓库地址迁移到 [lysine-dev/okhttp](https://github.com/lysine-dev/okhttp)。核对 12 月 25 日提交 [2fe847b8](https://github.com/lysine-dev/okhttp/blob/2fe847b8d81f538f6429486df6c45169db230617/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/http/RetryAndFollowUpInterceptor.kt#L296-L356) 的跟随请求和移除鉴权头逻辑。[#9889](https://github.com/lysine-dev/okhttp/issues/9889) 与 [#9940](https://github.com/lysine-dev/okhttp/pull/9940) 讨论缓存命中后完成事件的时机。以实际 HTTP 状态、受限读取和成功解析为准，不以单一传输事件认定目录可用。仓库[Release API](https://api.github.com/repos/lysine-dev/okhttp/releases?per_page=3) 返回空列表，未取得 Maven 下载数，不能按零下载理解。[Apache-2.0](https://github.com/lysine-dev/okhttp/blob/2fe847b8d81f538f6429486df6c45169db230617/LICENSE.txt)，[依赖](https://github.com/lysine-dev/okhttp/blob/2fe847b8d81f538f6429486df6c45169db230617/okhttp/build.gradle.kts#L94-L101)包括 Okio 与 Kotlin 标准库。本轮用平台实现，避免新增运行时依赖。
- 模型目录只取 [OpenRouter 的公开列表](https://openrouter.ai/docs/api-reference/list-available-models)。接口示例和鉴权政策可能变化，拒绝访问就停止。OpenAI 与 Anthropic 的官方模型清单需要凭据，诊断仅匿名读取状态，不能把拒绝响应当作取得模型。Telegram 官网只验证 Web 层。

## 约束

网络测试仅由用户针对具体目标启动。只支持 GET。没有填入密钥、授权回退、重试或重定向选项。系统代理或网关可能代为解析 DNS、终止 TLS 或返回缓存内容。正常信任链校验通过时仍需区分客户端到网关的连接与直连源站。结果不证明服务器地区可用性或登录成功。隔离的两站本机 HTTPS 测试使用临时生成的证书和独立信任库，信任设置只在测试进程的特定连接上生效。
