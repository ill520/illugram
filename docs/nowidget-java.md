# Mercurygram 的 HTML 小组件降级

`hosts/mercurygram/nowidget-java.patch` 针对 Mercurygram 提交 `de8f1c5249ce884b834ccd611c411c0e8afc3dbf`。与 `nowidget-build.patch`、`nowidget-native.patch` 配套使用，分别覆盖 Java 运行入口、构建与清单、原生依赖。仅应用 Java 补丁无法从 APK 删除库、资产和注册项。这里的小组件指聊天内的 HTML widget，与 Android 桌面小部件无关。

| 入口 | 本次处理与已有保护 |
| --- | --- |
| 应用启动、前后台、预热 | `ApplicationLoader` 去掉引擎预热，保留同一任务的听写初始化。`WidgetSandboxSession.disabledByConfig()` 固定为真，任何账号的服务端开关均不能开启。`expectSession`、`prewarmEngine`、`WidgetSandboxMessage` 和会话启动已有禁用检查。 |
| 聊天消息和富文本 | `MessageObject` 将 `TL_messageMediaWidget` 显示为原文，空文使用现有本地化的 `AttachWidget`。不合成或返回该消息的富文本视图。`RichWidgetBlock` 遇到独立 `tg-widget:` 嵌入时保留原占位逻辑，查不到运行对象会跳过播放器。普通文章仍走原富文本分支。 |
| 机器人资料、内联列表、分享预览 | `BotProfileWidgetActivity.of` 已检查禁用开关。`WidgetInlinePreview.supports` 和 `BotShareSheet` 跳过动态预览。`WidgetMedia` 阻止创建消息、预览及资料条目，已有 `find` 禁用检查先于载荷解压。 |
| 生命周期与消息更新 | 没有运行条目时，暂停、恢复、数据更新、显示尺寸等待和解绑沿用空集合路径；聊天页不必等待引擎。没有创建临时 widget 视图，发送完成时的迁移回调直接返回。 |
| 测试页和隔离进程 | `WidgetConformanceActivity` 同时阻断首次和再次启动。`WidgetEnginePreload` 调用的 `WidgetEngineService.preload` 直接返回，服务不接受绑定。清单由构建补丁移除相应声明。 |
| 客户端及引擎 JNI | 取消 `System.loadLibrary("twidget")`。将 `WidgetClientNative` 10 项、`WidgetSandboxNative` 17 项和 `WidgetEngineService` 4 项本地声明改为无运行时依赖的 Java 方法。引擎不可用，创建会话抛出禁用错误，文件状态请求拒绝，手势返回无判定，关闭和释放可重复调用。无需保留原生占位符。 |

保留协议类型、消息存储、转发和发送分支，以及编译其余适配层需要的 Java 与 AIDL 类型。此补丁不会清除既有消息或设备缓存，用户仍可能转发含该媒体的原消息。没有更改普通图片、音视频、桌面部件或聊天网络协议。静态检查未发现它们依赖移除的 JNI 入口。

## 本地验证范围

- 从固定提交提取宿主 Java 文件，在独立临时目录生成补丁。单独检查正向与反向应用，使用独立 `GIT_INDEX_FILE` 在同一提交依次应用 privacy、branding、nowidget-native、nowidget-build、nowidget-java。通过 `git diff --cached --check`，逆序撤回后与原树一致。
- 搜索宿主 Java 与 Kotlin 的库加载、JNI、会话、预览、测试入口、更新和生命周期调用。JDK 21 编译器解析全部 10 个改动文件。按 Java 8、Android SDK 36 独立编译两个绑定类及原有 `WidgetGestureArbiter`，JVM 在未加载原生库时验证引擎不可用、创建被拒绝、销毁、手势、取消、释放和文件查询拒绝路径。
- 以上结果未覆盖全量 Android 类型检查、APK 内容、真机图文排版和真实账号收发。集成时需要检查 APK 资产和动态库，并在设备上核对空文与有文的小组件消息、机器人资料、内联搜索、普通富文本及图片视频。
