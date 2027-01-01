# illgram 安卓 27c 的设备信息去向

基线为 Mercurygram 固定提交 de8f1c5 叠加至 recall-red。下列路径以 TMessagesProj 为根，Java 省略 src/main/java/org/telegram。只审查客户端主动附带的设备信息，用户选择发送的内容另列。未用真实账号联网。

## Telegram 连接

入口为 tgnet/ConnectionsManager 构造和 init，经 jni/TgNetWrapper.cpp 到 jni/tgnet/ConnectionsManager.cpp。普通连接在 wrapInLayer 构造请求，另一条路径由 ConnectionsManagerEngine.cpp 的 engineFillEnvironment 交给 mtproto-engine/crates/mtproto-core/src/rpc/wrap.rs。两者调用同一 createInitParams。

|字段|原来源|本轮处理和离线依据|
|---|---|---|
|device_model、system_version|Build 厂商、型号及 SDK|MTProtoScheme.cpp 的 initConnection::serializeToStream 和 wrap.rs 都无条件写两个字符串。按 update-1，新旧账号默认两项均为 Android。仅登录前选择随机时，用 SecureRandom 按槽位选一组常见机型和相容 SDK。CDN 仍用 n/a。读取失败不查硬件。|
|system_lang_code|LocaleController 系统语言及变更通知|同上，必写字符串。固定 en，阻断运行时更新。|
|lang_code、lang_pack|LocaleController 当前显示语言|会发送当前界面语言。手选和跟随系统均在界面语言更新后同步，首次离线登录页显示内置中文时发 zh，取不到才用 en。语言包仍为 android。跟随系统时界面语言可能与系统相同。|
|data|AndroidUtilities.getCertificateSHA256Fingerprint 应用签名摘要|删除。原 createInitParams 已有非空判断，空时无此键。它和 Android 系统构建指纹、屏幕解锁指纹是三回事。没有伪造签名。|
|installer|PackageManager 安装来源|删除。仅为 JSON 中一项，没有结构字段或连接分支依赖。|
|tz_offset|TimeZone 原始偏移与夏令时|删除。仅为可选 params 中的时区提示，连接和时间校准不依赖它。可能影响服务端按本地时区展示的内容。|
|perf_cat|SharedConfig 性能等级|删除。原代码已对 -1 跳过该项。本地性能判断保留。|
|设备标记位 1024|getInitFlags 调用 EmuDetector，检测时可能读取号码、IMEI、IMSI、Build.FINGERPRINT|两个原生发送点均不请求设备检测标记。检测器本身及本机动画兼容判断不动。未见这些原始标识直接写入连接头。|
|device_token|推送令牌或等待生成的状态及时间|初始化不再重复附带。原有空值分支可跳过。PushListenerController 仍交由 MessagesController.registerForPush 以真实令牌、类型、通知密钥及其他账号标识执行 account.registerDevice，虚构或空令牌可能导致通知失败。不同账号仍可能因推送关联。|
|package_id、api_id、app_version|包名、应用标识和版本|保留真实应用身份，不冒充官方客户端。代理字段、网络状态、登录会话和账号格式不改。Telegram 仍可看到连接来源 IP（使用代理时可能为出口地址）、账号手机号及登录时间。|

[Telegram 的 initConnection 定义](https://core.telegram.org/method/initConnection)中 params 整体可选。MTProtoScheme.cpp 和 wrap.rs 均只按标志位写这个 JSON，不校验内部键。[推送注册](https://core.telegram.org/method/account.registerDevice)独立要求有效令牌。对照了[上游发送代码](https://github.com/TelegramMessenger/Telegram-Android/blob/master/TMessagesProj/jni/tgnet/ConnectionsManager.cpp)，实现仅在固定宿主上编写。离线只能证明请求可构造和序列化，不能保证服务器接受或风控结果。

## 其他 Telegram 请求

- FileRefController、LaunchActivity、BlockingUpdateView 原先把安装来源放进 help.getAppUpdate.source。该字符串必写，沿用原有取不到时的空串，在序列化处再次限定。
- DualCameraView 的 android_dual_camera 日志带厂商型号及厂商支持位。PremiumPreviewFragment 有推广来源和项目名，PushListenerController 有推送类型和耗时。统一在 TL_help_saveAppLog 序列化时移除自由文本和嵌套数据，双摄只保留成败位，推送事件不含平台、开机计时和耗时。推广来源和项目名也随自由文本清除。保留原请求、响应解析和回调链。双摄本地兼容判断保留。
- 登录和赠送页的 help.getCountriesList 保留调用方传入的 lang_code，序列化时不覆盖。手机号自动填写、SIM 国家、用户输入及业务验证不变。SimBindDiagnostics.isEnabled 已恒为 false，不上传 SIM 快照。SessionsActivity 和 SessionCell 构造的本机行只用于显示。
- 默认和随机模式均移除摄像头与音频设备信息日志。原生通话结束时只传空诊断文本，VoIPDebugToSend 不再缓存或上传诊断、统计和日志文件。通话评分保留文字与问题标签，不附带新旧日志。支付凭证、登录完整性验证和推送服务本身不在替换范围。
- “减少设备跟踪”控制另一套临时密钥行为，保留。机型表位于[安卓不备份目录](https://developer.android.com/identity/data/autobackup)，不经过设置导出，不写日志。登录未完成时，在同一文件中按槽位记录开始时间、首登或添加账号、线路选择和机型下标。指定代理只保存代理池标识。通用机型用下标 -1 表示。升级不清会话。performLogout 恢复通用值并保留上次随机表下标，重新选择随机时排除上次机型。登录成功时的 clearConfig 和登录重试时的 cleanup 不触发轮换。

## 第三方和手动分享，供总控决定

BotWebViewContainer 将厂商、型号、系统、SDK 和性能级别写入小程序浏览器标识。WebviewActivity 有机型兼容判断，普通网页仍能读取 WebView 默认标识。登录和 Passport 求助邮件、调试页复制内容、用户主动分享日志可能含型号和系统。没有更改这些入口、浏览器权限或系统权限。

## 登录页接入约定

添加账号时，「登录环境设置」默认收起。展开后可分别选择代理、开启「使用随机手机信息」。收起会重置这两项。默认跟随全局代理或 Tor，二者都未开启时直连。手机信息的选择不改变 Telegram 的验证要求。

点击「继续登录」或在原登录页保存时，`AccountProxyActivity.prepareLogin` 先检查目标槽位，`AccountRoute.saveLogin` 再把本次线路和机型一起保存并回读。保存失败会提示并停止，成功后才应用代理。扫码和手机号使用同一槽位。槽位和登录环境调用共用的 `LoginPolicy`，机型选择和保留规则调用 `DevicePolicy`，安卓负责提供机型表和本地存储。

切后台、系统销毁页面或进程被回收时保留选择。首登在第一次连接前恢复原槽环境。未完成的添加账号要等用户再次点「添加账号」才继续。读取失败、机型记录不一致或指定代理失效时暂停连接。登录页用 `AccountRoute.loginReady(slot)` 判断能否发请求，并可打开 `AccountProxyActivity.forLogin(slot)` 重新选择。

登录页在用户主动放弃或进度过期时调用 `AccountRoute.abandonLogin(slot)`。环境记录也按原开始时间检查 24 小时有效期。清理使用该槽原有的登录进度键，已登录账号不受影响。登录成功后保留已选线路和机型。登录页面的步骤、倒计时和提示由登录页补丁负责。

选择保存在独立的原子文件中，提交后回读核对。隐私层按需记录已初始化的非负槽位，不限制账号数。未选随机不抽取机型。启用时优先避免各槽重复，超过可用组合数量后可能重合。网络线程已存在时更新两种发送路径的缓存，不修改认证信息。持久化失败时无法保证跨进程保留，退出清除失败时下次添加仍需成功写入才能登录。源码检查覆盖自有代码和新增补丁中的已知敏感读取与字段赋值，不能识别一切间接数据流。

## 验收边界

真机待测老账号覆盖升级和无掉线、新账号验证码与重登、跨代理重连、后台推送、音视频通话、支付、两种语言的隐私页和实际设备列表。离线测试不替代服务端验收。
