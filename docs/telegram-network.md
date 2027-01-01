# Telegram 连通性核查

**2026-12-27 07:20:20 UTC，工作区主机成功取得 Telegram 官网首页。Fluxgram 的原生连接、账号登录、收信和发信均未实测。** 在核对的官方 TDLib 接口和 Telegram API 条款中，未找到同时满足免账号、免应用凭据、不提供设备信息、只读、无需指定代理的独立客户端协议连通性检查。没有尝试连接 Telegram 数据中心。

## 实测范围

[单次请求记录](validation/network/telegram.txt)来自 Linux 工作区主机。curl 8.14.1 以默认网络环境匿名请求 `GET https://telegram.org/`，保留系统 TLS 证书和主机名验证，禁止重试及跟随跳转。连接限时 5 秒，总限时 12 秒，响应上限 256 KiB。收到 HTTP/2 200，TLS 校验结果 0，耗时 0.549 秒，HTML 共 19,970 字节，标题含 Telegram。未提供 Cookie、会话、应用凭据或设备参数，未保存正文或 Cookie。

此结果只覆盖当时该主机访问公开网页的路径。无法排除网络中介或缓存，不能推断手机、模拟器、指定代理或其他网络的可用性。匿名请求仍会暴露通常的网络元数据。没有改动网络设置、测试端口或代理，也没有安装、启动 APK 或提交任何账号操作。

| 验收项 | 现有证据及缺口 |
|---|---|
| 本机库加载 | 既有 [ARM64 模拟执行记录](validation/td-jni.txt)显示同步读取版本 1.8.66 和解析文字成功。[界面测试](validation/td-journey.txt)在飞行模式运行。[另一次设备 JNI 测试](validation/td-device-jni.txt)因系统服务不可用，未得到断言结果。 |
| 原生网络 | 未观察到真实的 [`connectionStateReady`](https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/td/generate/scheme/td_api.tl#L9829-L9836)。本机版本检查、代理格式校验和官网响应都不能证明 MTProto 可用。 |
| 账号登录 | 未请求验证码，未登录。[现有客户端](../mobile/src/org/fluxgram/mobile/ClientActivity.java#L373-L390)收到 `authorizationStateReady` 后还会用 `getMe` 核对账号。单步请求返回成功不足以证明已登录。 |
| 接收与已读 | 未验证新消息送达或历史同步。缓存内容不足以证明实时收信。[阅读页](../mobile/src/org/fluxgram/mobile/Reader.java#L269-L289)可调用 `viewMessages` 并设置 `force_read`，打开真实聊天可能改变服务端已读进度，不能当作无副作用的测试。 |
| 发送 | 未发送任何消息。0.4.1 TDLib 验证版的[请求清单](td-protocol.md)没有在线发信接口，离线草稿或示例审批不构成送达凭证。 |

## 为什么未执行 TDLib 网络测试

1. **登录前仍可能需要初始化。** 官方 [`testNetwork`](https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/td/generate/scheme/td_api.tl#L16093-L16100) 和 [`pingProxy`](https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/td/generate/scheme/td_api.tl#L16023-L16025) 可在账号授权前调用。后者支持直连。但两者均在[授权前请求列表](https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/td/telegram/Td.cpp#L187-L248)中，等待初始化时只会[排队](https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/td/telegram/Td.cpp#L348-L357)。能提前执行的 `getAuthorizationState` 是离线查询。
2. **初始化要求应用和设备信息。** [官方接口定义](https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/td/generate/scheme/td_api.tl#L11162-L11181)及[参数校验](https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/td/telegram/Td.cpp#L1438-L1476)要求正数 `api_id`、非空 `api_hash`、设备型号、系统语言和应用版本。型号字段不等同于设备唯一标识。选择测试环境也不会跳过这些检查。
3. **代理测试有单独的执行路径。** `testProxy` 允许在初始化前执行，但[拒绝空代理](https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/td/telegram/net/Proxy.cpp#L56-L61)，并会[经代理建立连接和发起 MTProto 授权密钥握手](https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/td/telegram/net/ProxyChecker.cpp#L29-L115)。这超出本次允许的只读网页检查范围，无法用于证明默认路径可达。

## 维护情况、社区反馈与使用条件

2026-12-27 UTC 通过 GitHub 查到上游于 12 月 25 日[更新到 1.8.73](https://github.com/tdlib/td/commit/61f2c63ee8aa0020f00d1d937b3eefb47a466767)。该版仍保留上述[请求分类](https://github.com/tdlib/td/blob/61f2c63ee8aa0020f00d1d937b3eefb47a466767/td/telegram/Td.cpp#L194-L260)、[排队](https://github.com/tdlib/td/blob/61f2c63ee8aa0020f00d1d937b3eefb47a466767/td/telegram/Td.cpp#L359-L365)和[参数检查](https://github.com/tdlib/td/blob/61f2c63ee8aa0020f00d1d937b3eefb47a466767/td/telegram/Td.cpp#L1489-L1526)。本项目仍固定 1.8.66，未升级。[GitHub Releases 查询](https://api.github.com/repos/tdlib/td/releases?per_page=5)返回空数组，无法取得发行附件下载数，实际下载量未知。官方提供[源码及构建说明](https://github.com/tdlib/td#building)。

- [TDLib #3820](https://github.com/tdlib/td/issues/3820) 于 12 月 2 日报告特定移动网络下 MTProxy 连接超时。核查时仍开放，不能推广到其他网络或直连。
- [TDLib #3810](https://github.com/tdlib/td/issues/3810#issuecomment-7095843836) 于 11 月 22 日报告登录收不到验证码，回复指出投递由服务器决定。账号验证应独立验收。
- [TDLib #3818](https://github.com/tdlib/td/issues/3818) 于 11 月 30 日报告加载聊天列表时可能漏项。核查时仍开放，不能用“出现部分聊天”证明同步完整。以上均为社区报告，本次未复现。

[TDLib 源码许可](https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/LICENSE_1_0.txt)为 Boost Software License 1.0，分发源码应保留版权和完整许可。Fluxgram 组合发行另见[许可清单](td-licensing.md)。服务使用还受 [Telegram API 条款](https://core.telegram.org/api/terms)约束。本次依据工作区已有的官方条款网页副本核对，未重新请求该页面。第 2.1 条要求为自己的应用取得应用 ID，第 1.1、1.3–1.5 条涉及隐私、安全、基础功能、操作知情同意、已读状态和 AI 数据使用限制。第 2.2–2.4 条规定披露 API 使用情况和品牌限制，第 3.3 条涉及频道赞助消息。源码许可和本次网页测试都不足以证明验证版符合公开发行条件。
