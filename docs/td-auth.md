# 已有账号登录

`TdAuth` 面向 TDLib 1.8.66 的 JSON 接口。宿主负责开发者参数、TDLib 会话、窗口 `FLAG_SECURE`、关闭敏感日志和连接生命周期。在主线程构造 `TdAuth(activity, dark, send, cancel)` 并挂载 `view()`。把 `updateAuthorizationState.authorization_state` 内层对象传给 `state()`。就绪、退出、销毁或更换账号时调用 `dispose()`，再由宿主关闭或接管会话。

| TDLib 等待状态 | 用户确认后的请求 |
| --- | --- |
| WaitPhoneNumber | 完整国际号码，调用 `setAuthenticationPhoneNumber`。禁用来电捕获、短信自动读取和 Firebase，令牌列表为空 |
| WaitCode | 调用 `checkAuthenticationCode`。支持其他设备上的 Telegram 消息、短信数字、单词与短语、语音来电、未接来电尾号、Fragment 验证码 |
| WaitEmailAddress / WaitEmailCode | 调用 `setAuthenticationEmailAddress` 或 `checkAuthenticationEmailCode`。后者用 `emailAddressAuthenticationCode` 包装验证码 |
| WaitPassword | 调用 `checkAuthenticationPassword`，保留输入的空格 |

只有点按按钮才会调用注入的 `Send.request`。点击后清空输入框并锁定当前提交。`ok` 只表示请求获确认，流程由下一条授权状态推进。回调可在工作线程到达，过期回调会被忽略。用户取消时页面先释放控件和计时器，再通知宿主。已送出的请求仍需宿主管理。

仅当手机验证码状态提供 `next_type` 和非负 `timeout` 才显示手动重发。到时只开放按钮，重发成功后本地至少间隔一分钟。遇到限流会优先按错误中的等待秒数暂停，缺少秒数时先暂停一分钟。注册、购买、扫码、闪拨、Firebase 以及未知验证方式均会停止并解释原因。此页没有找回密码或修改账号功能。

所有输入均经 `Board.privateInput` 设置，不主动读剪贴板，不向本地文件、日志或偏好设置写入凭据。界面只使用预设错误提示。请求中的 Java 字符串及底层缓冲区无法保证立即擦除。TDLib 自身会保存部分临时授权状态和会话数据，见 `td/telegram/AuthManager.cpp` 的 `save_state()`。本页的清理操作不会删除 TDLib 数据库。

协议依据为 `td/generate/scheme/td_api.tl`，本地核对的 SHA-256 为 `69375dc681a4f43498849b14a1342baf89eb19363b83cd96f8922f4258d2069d`。`TdAuthTest` 包含 10 个 Robolectric 用例，使用假传输覆盖手动确认、字段与长度、限流、重发、取消、迟到回调和错误脱敏。没有连接真实账号。
