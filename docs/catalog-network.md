# 公共模型目录的联网边界

2026-12-27 UTC，实施前核对官方文档、GitHub 仓库、公开发行包和社区反馈。诊断只读取 OpenRouter 公共目录中的模型 ID。一次成功表示当前路径能读到符合条件的目录，不能证明密钥有效、某模型可调用、推理免费或其他服务可达。

## 接口与实测

- [OpenRouter 模型目录](https://openrouter.ai/docs/api/api-reference/models/list-all-models-and-their-properties) 的 OpenAPI 3.1.0 定义给出生产地址和 `GET /models`，默认返回文本输出模型。鉴权后可能另有预设，过滤和分页也会改变结果。规范全局声明了 API Key，不能保证一直开放匿名访问。
- 在调研机上用 curl 禁用本地配置、保持 HTTPS 证书及主机名校验，限制 4 MiB、23 秒，不跟随跳转。仅向 `https://openrouter.ai/api/v1/models` 发出一次匿名 GET，无查询参数、密钥、Cookie 或业务数据。返回 HTTP 200、`application/json`，998,108 字节，496 个不同 ID，最长 56 字符。正文 SHA-256 为 `e670af10b9e95c86776042725b2dd472901e6ab78be5fe0be171d1d9d8d81e2c`。这是调研机当次结果，未据此判断手机网络或目录完整性。遇到 401、403 或限流应报告失败，不补发凭证。
- [OpenAI 列表](https://developers.openai.com/api/reference/resources/models/methods/list) 的 `GET https://api.openai.com/v1/models` 示例使用 Bearer API Key。返回对象包含 `data[].id`。
- [Anthropic 列表](https://platform.claude.com/docs/en/api/models/list) 的 `GET https://api.anthropic.com/v1/models` 也返回 `data[].id`，另有 `has_more`、首尾 ID 和游标分页，默认每页 20 条。[鉴权说明](https://platform.claude.com/docs/en/api/overview) 列出 Bearer 与兼容的 `x-api-key`，示例指定 `anthropic-version`。这两家只查阅文档与公开 SDK，没有向其模型接口发送请求，也未实现私有目录或自动分页。

## 实施前核验的发行包

GitHub 连接器用于读取项目说明、版本文件与议题。通过 HTTPS 下载下列固定版本，检查归档目录及包元数据，未执行、安装或打入应用。哈希只标识样本，未以此代替发布者签名验证。

| 仓库与版本 | 下载样本与字节数 | SHA-256 |
| --- | --- | --- |
| [OpenRouter TypeScript](https://github.com/OpenRouterTeam/typescript-sdk) 1.5.290 | [@openrouter/sdk](https://registry.npmjs.org/@openrouter/sdk/-/sdk-1.5.290.tgz) 1,000,848 | `d814487f775c2245d20ae029994a3eeedcec248f522362cac261bd045091b48c` |
| [OpenAI Java](https://github.com/openai/openai-java/releases/tag/v5.12.1) 5.12.1 | [openai-java-core](https://repo.maven.apache.org/maven2/com/openai/openai-java-core/5.12.1/openai-java-core-5.12.1.jar) 48,787,524 | `ad71c12f9452ce69d69be0c49b529d6f39b7a36677d78ef0840ebb0b784ae63f` |
| [Anthropic Java](https://github.com/anthropics/anthropic-sdk-java/releases/tag/v3.27.0) 3.27.0 | [anthropic-java-core](https://repo.maven.apache.org/maven2/com/anthropic/anthropic-java-core/3.27.0/anthropic-java-core-3.27.0.jar) 58,243,265 | `838902790b5a0e61e5fa6f88b5a5f25b42a6716057b142eac77508673512ebbe` |

[npm 统计](https://api.npmjs.org/downloads/point/2026-12-20:2026-12-26/@openrouter%2Fsdk) 在 12 月 20 至 26 日记录该包全部版本下载 1,593,932 次。两个 Java 项目都未取得 Maven Central 可比的公开下载量。包下载数不能代表活跃用户或安全性。

三者的 package.json 或 POM 均声明 Apache-2.0。许可证只涉及对应软件，不能推导出目录内容或模型的再分发权。若未来引入，还需核对传递依赖、NOTICE、项目 GPL 版本选择及发行条件。TypeScript 包需要 JS 运行时。两套 Java SDK 说明支持 Java 8 起，入口 POM 均依赖 Kotlin 与 OkHttp 客户端，核心包中可见 ModelService。JAR 字节数不能直接换算成 APK 增量，JVM 版本也不能证明在各 Android API 上可用。本次只用系统自带的 [JsonReader](https://developer.android.com/reference/android/util/JsonReader) 及 Java 8，不引入 SDK。

## 社区反馈与防护

- [LobeHub #25236](https://github.com/lobehub/lobehub/issues/25236)（12 月 15 日）反馈推理元数据类型与客户端字段冲突。[Magpie #6791](https://github.com/yetone/magpie/issues/6791)（11 月 15 日，已关闭）反馈模型变体缺失。仅提取 ID，保留大小写、别名前缀和变体后缀，忽略定价、描述、能力及链接。
- [OpenRouter SDK #1232](https://github.com/OpenRouterTeam/typescript-sdk/issues/1232)（12 月 22 日有更新）和 [OpenAI Java #602](https://github.com/openai/openai-java/issues/602)（10 月 24 日有更新）涉及启动开销和依赖体积。[Anthropic Java #432](https://github.com/anthropics/anthropic-sdk-java/issues/432)（12 月 13 日有更新）讨论外部凭证接入。以上为社区报告，未在本应用复现，不能据此认定当前版本存在缺陷。
- 匿名请求仍会向服务方暴露出口 IP、时间与请求头，网络中间方可能获知目的域名。调用方应固定 HTTPS 地址、校验证书、禁止跳转及凭证、限制超时和解压后的字节数，不发送账户、消息、提示词或设备标识。目录原文不随应用分发。
- `Catalog.parse` 只处理已有字节，不访问网络、不缓存、不记录日志。最多 4 MiB 和 2,048 个条目，拒绝空目录、重复或不合规的 ID。只接受有限的 ASCII 标识符，作为普通文本展示，禁止将返回值拼接成请求地址。解析错误统一脱敏，不附带正文、底层异常或地址。

## 离线验证

使用 JDK 的 `--release 8` 编译，在 Robolectric API 34、JUnit 4.13.2 离线环境执行，仓内 `CatalogTest` 的 5 个用例均通过。覆盖 4 MiB 和 2,048 项的临界值与超限、32 层嵌套上限、单个字符串原始内容 16 KiB 上限、ID 最长 128 字符、错误 UTF-8、非法转义、重复字段、危险字符和错误脱敏。另在仓外用同一次 GET 的响应离线复验，按原顺序读出 496 个 ID。没有为测试再次请求服务，也未将实测数据加入测试包。遇到未来新增的不兼容 ID 或超出边界的元数据会拒绝整份响应。
