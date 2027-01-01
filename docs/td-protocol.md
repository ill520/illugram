# Android 只读端与 TDLib 的协议核对

核对对象是 [mobile 源码](../mobile/src/org/fluxgram/mobile/) 与 [TDLib 1.8.66](https://github.com/tdlib/td/tree/022d60202e446ad1287b9fb68e687c8a0760788b)，提交由 [td-native.sh](../scripts/td-native.sh#L11) 固定。本次只对照源码，未联网、未登录、未启动客户端。下表覆盖客户端主动调用的 25 个请求。用户主动打开聊天会同步已读进度，客户端没有提交 Telegram 消息的请求。

下文 TL 行号对应 [td/generate/scheme/td_api.tl](https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/td/generate/scheme/td_api.tl)，本地 SHA-256 为 `69375dc681a4f43498849b14a1342baf89eb19363b83cd96f8922f4258d2069d`。C++ 文件如无特别说明，位于固定版本的 [td/telegram](https://github.com/tdlib/td/tree/022d60202e446ad1287b9fb68e687c8a0760788b/td/telegram)。Java 行号按本次复核快照记录，可按表中的函数名定位。

## 连接和请求归属

| 实际请求 | 回包与处理 | 代码依据 |
|---|---|---|
| `getOption`，name 为 version | 同步执行，读取 `optionValueString.value`。固定源码返回 1.8.66。界面仅检查版本字符串格式，不校验动态库哈希或提交。此次检查不创建客户端。 | ClientActivity.java 150–180，TL 8796、15451–15453，OptionManager.cpp 801–815 |
| `setLogStream`，传 `logStreamEmpty` | 创建客户端前同步请求停止内部日志输出，未检查返回的 `ok` 或 `error`。 | TdBus.java 36–41，TL 11131、16028–16029，SynchronousRequests.cpp 331–340 |
| `setLogVerbosityLevel`，级别 0 | 同步设置为仅致命错误，未检查回包。 | TdBus.java 40，TL 16034–16037，SynchronousRequests.cpp 349–357 |
| `getAuthorizationState` | 启动后的首个请求。响应是直接的授权状态对象。若已有状态更新，忽略迟到的首个查询结果。后续只按 `updateAuthorizationState.authorization_state` 推进。 | ClientActivity.java 292–325、328–366，TL 10295、11162–11163，AuthManager.cpp 1677–1697 |
| `setTdlibParameters` | 仅在 WaitTdlibParameters 提交一次。成功回 `ok`，登录状态由更新驱动。密钥无效可回 401。失败或超时会停止本机连接。 | ClientActivity.java 240–302、355–378，TL 11166–11181，Td.cpp 325–346、1429–1457 |

数据库和文件目录在应用的 no-backup 位置。32 字节随机数据库密钥经 Android Keystore 保护，传入 TDLib 的 bytes 使用 Base64。已有数据库但缺密钥时拒绝新建替代密钥。使用正式环境，关闭秘密聊天。**消息缓存、聊天元数据和文件元数据都会启用**。即使客户端传入 `use_file_database=false`，TDLib 仍会据另外两个开关启用它。见 [DraftFiles.java](../android/src/org/fluxgram/ui/DraftFiles.java#L36)、TL 11170–11174、TdDb.cpp 625–629。界面的可见性过滤不能证明 TDLib 数据库没有缓存对应内容。

进程内 [ClientApp.java](../mobile/src/org/fluxgram/mobile/ClientApp.java#L10) 延迟创建一条接收循环。JNI 的四个入口见 `example/java/td_jni.cpp` 24–43、190–195。异步回包携带 `@client_id`，有回调的请求另附字符串 `@extra`。TDLib 保存并原样返回此值，见 ClientJson.cpp 43–68、124–159。同步执行不参与这套路由。

[TdBus.java](../mobile/src/org/fluxgram/mobile/TdBus.java#L89) 在主线程按客户端和请求号分发，单通道最多等待 384 个回调。60 秒超时移除单项，迟到或重复结果不再交付。超时无法取消原生操作，因此没有自动重发。接收线程每次最多等待 0.5 秒。无回调的请求不会进入等待表，普通应答也不会被解释为更新。TDLib 的 `error` 和 `ok` 定义见 TL 18–22，本地错误代码见 Wire.java 27–52。

## 已有账号认证

| 触发状态与请求 | 回包与处理 | 代码依据 |
|---|---|---|
| WaitPhoneNumber → `setAuthenticationPhoneNumber` | 输入带国际区号的手机号，关闭来电验证、短信自动读取和 Firebase 设置，令牌列表为空。 | TdAuth.java 480–500，TL 202、7205、11188，Requests.cpp 2055–2059 |
| WaitEmailAddress → `setAuthenticationEmailAddress` | 提交用户输入的地址，等待邮箱验证码状态。 | TdAuth.java 501–507，TL 214、11205，Requests.cpp 2084–2087 |
| WaitCode 或 WaitEmailCode → `resendAuthenticationCode` | 携带 `resendCodeReasonUserRequest`。手机验证码要求存在 next_type 且倒计时结束。邮箱允许请求重发。界面另设 60 秒重发间隔。 | TdAuth.java 114–119、149–154、461–468、529–536，TL 78、6872、11207–11210，Requests.cpp 2089–2091 |
| WaitEmailCode → `checkAuthenticationEmailCode` | code 为嵌套的 `emailAddressAuthenticationCode` 对象。 | TdAuth.java 508–520，TL 83–89、221、11213，Requests.cpp 2093–2096 |
| WaitCode → `checkAuthenticationCode` | code 为字符串，手动输入数字、单词或短语，按返回的验证码类型提示。 | TdAuth.java 149–183、508–520，TL 29–78、224、11216，Requests.cpp 2098–2101 |
| WaitPassword → `checkAuthenticationPassword` | 提交两步验证密码，保留密码首尾空格。 | TdAuth.java 470–476、522–524，TL 238、11254，Requests.cpp 2139–2142 |
| Ready → `getMe` | 只接受 `user` 且 id 大于 0，绑定单一账号后启动列表读取。 | ClientActivity.java 366–398，TL 241、11371，Requests.cpp 2586–2588 |

前六项成功响应均为 `ok`，它只确认该步请求，不能直接进入账号。TdAuth.java 227–264、529–546、610–628 用页面代次丢弃失效回调。注册、购买 Premium、扫码、Firebase、闪拨及未知验证方式会停在说明页面。未实现密码恢复、邮箱重置、通行密钥或第三方身份登录。授权状态定义见 TL 197–251。

## 主列表和消息

| 请求 | 回包与当前限制 | 代码依据 |
|---|---|---|
| `loadChats` | 首次进入和手动刷新向 `chatListMain` 请求最多 40 项。全部加载后可能返回 404。当前对成功、404 和其他错误都继续查询列表，不单独报告本步失败。 | Reader.java 58–75，TL 11468–11471，Requests.cpp 3240–3254，Td.cpp 1392–1405 |
| `getChats` | 从列表开头取 `chats.chat_ids`，最多 40 个，按返回次序去重。TDLib 内部可继续加载和重试。应用没有按游标遍历全部聊天，也不会为过滤项补齐 40 条。 | Reader.java 77–106，TL 3599、11473–11476，MessagesManager.cpp 14264–14343 |
| `getChat` | 校验 `chat.id` 与请求一致。排除秘密聊天、频道、开启保护或自动删除的聊天。 | Reader.java 105–137，TL 3596、11395，Requests.cpp 2618–2620 |
| `getUser` | 以 `chatTypePrivate.user_id` 查 `user`，核对身份、可访问性、用户类型与限制。 | Reader.java 115–117，TdContent.java 139–180，TL 2385、11374，Requests.cpp 2590–2592 |
| `getBasicGroup` | 用 `basic_group_id` 取 `basicGroup`，核对活跃状态和成员身份。 | Reader.java 118–121，TL 2685、11380，Requests.cpp 2598–2600 |
| `getSupergroup` | 用 `supergroup_id` 取 `supergroup`，核对成员身份和内容限制，排除频道私信等特殊群。 | Reader.java 122–128，TL 2728、11386，Requests.cpp 2606–2608 |
| `getScopeNotificationSettings` | 仅在继承静音时查询，私聊、群聊每轮各合并一次。读取 `scopeNotificationSettings.mute_for`。实时更新优先于迟到查询。缺失范围设置时界面无法可靠推断默认静音。 | Reader.java 166–193，TdContent.java 219–235，TL 3310–3348、13461，Requests.cpp 7728–7734 |
| `openChat` | 用户打开可见会话后发送，未等待 `ok` 即查询历史。此调用影响原生会话打开计数和更新接收。 | Reader.java 213–226，TL 13017–13018，MessagesManager.cpp 16526–16534、17016–17030 |
| `getChatHistory` | 从最后一条开始，from_message_id 和 offset 为 0，limit 为 32，only_local 为 false。可触发网络。读取 `messages.messages`，过滤后按 ID 从旧到新显示，可能不足 32 条。没有更早页入口。 | Reader.java 228–260，TL 3142、11681–11689，Requests.cpp 949–979、3616–3620 |
| `viewMessages` | 已聚焦的前台会话仅提交与可见区域相交的来信 ID，来源 `messageSourceChatHistory`，force_read 为 true。未等待 `ok`，同页已上报 ID 不再重试。 | Conversation.java 347–403，ClientActivity.java 502–520，Reader.java 263–283，TL 3180、13023–13029 |
| `closeChat` | 离开、撤权或销毁阅读器时按旧 chat_id 关闭，忽略普通应答。TDLib 在打开计数归零后可立即处理待提交的已读进度。 | Reader.java 373–403，TL 13020–13021，MessagesManager.cpp 17130–17158 |

**已读影响可能超出屏幕上的几条消息。** TDLib 会按已查看消息的最大 ID 推进收件箱已读水位，较早被过滤或未滚到的消息也可能变成已读。单改 force_read 为 false 不能取消聊天历史来源的已读行为。见 MessagesManager.cpp 16559–16561、16720–16736、16923–16961。该端不发送消息，也不承诺浏览后维持原未读状态。

历史只保留通过检查的文字和占位行。服务号、跨聊天、不可保存、受限、剧透和自毁内容被过滤。不会从媒体提取下载链接或说明。见 [TdContent.java](../mobile/src/org/fluxgram/mobile/TdContent.java#L237) 和 [会话映射说明](td-content.md)。没有获取附件或主动发起下载的请求。

## 更新、退订和关闭

TDLib 的 JSON 客户端主动推送更新。应用没有另行注册按聊天的网络订阅。ClientActivity.java 328–350 将一般更新合并为 650 毫秒后的列表刷新。Reader.java 285–370 按下表处理，未识别的更新不触发额外请求。

| 更新 | 立即处理或下轮刷新 | TL 行号 |
|---|---|---|
| updateDeleteMessages、updateMessageContent、updateChatTitle | 立即撤下相应聊天和正在查看的页面，迟到的历史与关联查询失效。即使删除仅涉及缓存也采取此保守处理。 | 10587、10319、10380 |
| updateChatHasProtectedContent、updateChatMessageAutoDeleteTime、updateUser、updateBasicGroup、updateSupergroup | 保护、自动删除、访问或成员资格不满足时立即撤销对应项，其他资料变更刷新。 | 10477、10444、10611–10617 |
| updateChatPosition、updateChatAddedToList、updateChatRemovedFromList、updateChatDraftMessage、updateChatLastMessage | 只跟踪主列表。主列表 order 为 0、明确移除或新 positions 不再含主列表时撤下相应聊天。 | 10401–10412、10433 |
| updateNewChat、updateNewMessage、updateChatReadInbox、updateMessageMentionRead、updateChatUnreadMentionCount | 刷新近期列表和未读数，当前会话新消息在下轮重新验证后刷新历史。 | 10377、10298、10415、10338、10462 |
| updateChatNotificationSettings、updateScopeNotificationSettings | 重新读取聊天静音，按范围更新等待中的默认设置。 | 10447、10555 |

界面暂停时停止由定时器触发的刷新，但原生连接和已经打开的聊天仍可能接收更新。恢复时重新读取列表和打开的历史。离开会话会清空行并使旧页面回调失效，销毁 Activity 时停止连接。见 ClientActivity.java 555–628、Reader.java 373–403。

| 请求 | 协议结果和客户端处理 | 代码依据 |
|---|---|---|
| `close` | 普通断开保留登录会话。收到 `ok` 只说明接受请求，必须等待真正的 `authorizationStateClosed` 才能确认数据库释放。界面立即解除旧监听引用，原生关闭完成前禁止重用数据库。 | TdBus.java 130–194，ClientActivity.java 550–597，TL 246–251、11281–11282，Requests.cpp 2167–2171，Td.cpp 601–605 |
| `logOut` | 用户明确退出后提交，需联网。界面等待 `ok` 和真正的 Closed。无确认、超时或传输中断时提示在 Telegram 设备列表核实。退出中返回只移至后台。 | ClientActivity.java 389–408、530–560、608–625，TL 11278–11279，AuthManager.cpp 933–960、1412–1425 |

TDLib 的退出流程可能在服务器请求异常后仍销毁本地密钥并返回 `ok`。客户端的退出确认描述的是 TDLib 结果，远端会话列表未独立核验。TDLib 清理自己的数据也不能代表应用偏好、本地待办或密钥封装文件都被删除。没有调用 `destroy` 或 `deleteAccount`。

正常请求的 60 秒回调超时与退出流程的 65 秒总超时独立。接收线程异常或关闭请求发送失败会触发本地 `clientTransportFailed`，不合成 Closed，当前进程禁止重新连接。相关离线测试见 [ProofTest.java](../mobile/test/org/fluxgram/mobile/ProofTest.java#L84)、[LogoutTest.java](../mobile/test/org/fluxgram/mobile/LogoutTest.java#L112)、[ReaderRefreshTest.java](../mobile/test/org/fluxgram/mobile/ReaderRefreshTest.java#L86)。它们使用模拟传输，真实设备上的密钥库、断网重连、登录退出和服务端已读状态仍需单独验收。
