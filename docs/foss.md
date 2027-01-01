# Fluxgram 的 Android 开源依赖核查

**Fluxgram 的开源宿主锁定 Mercurygram 开发提交。** [该提交](https://github.com/Mercurygram/Mercurygram/commit/de8f1c5249ce884b834ccd611c411c0e8afc3dbf) 的基础版本号为 13.4.6（7421）。截至 2026 年 12 月 26 日，GitHub 将 [13.4.6.0.3](https://github.com/Mercurygram/Mercurygram/releases/tag/13.4.6.0.3) 标记为预发行，最近的稳定发行是 [13.2.2.1](https://github.com/Mercurygram/Mercurygram/releases/tag/13.2.2.1)。固定提交的 Git 树为 `dcac41f4`，与预发行标签对应的 `e14d50f5` 不同。构建参数 `MG_BUILD_TAG` 只影响版本信息。不要把此开发快照标为上游稳定发行。

## Fluxgram 对宿主的修改

[隐私补丁](../hosts/mercurygram/privacy.patch) 适用于上面指定的 Mercurygram 提交。下方原仓比较表记录补丁应用前的状态。官方 Android 宿主不适用此补丁。

| 范围 | 已改动的行为 | 仍需留意 |
|---|---|---|
| 删除与编辑 | [独立历史库][hist]的存储入口改为空操作，查询返回空集合。禁止恢复旧开关、保存删除消息、保留被替换的附件和在聊天中恢复已删除消息 | 如安装目录存在旧库，仅保留原有确认清除入口。升级不会自动删除用户数据。正常 Telegram 缓存和用户手动导入的本地文件另行管理 |
| 阅后即焚、私密消息 | 移除调试界面跳过安全窗口的开关。工作台排除秘密对话、一次性媒体、限时和定时销毁内容、禁止转发及折叠剧透正文 | 宿主正常阅读页面仍由 Telegram 控制。未实测不同手机上的系统截图和通知行为 |
| 账户和保险库 | 工作台只收录[可见且激活的账户][hid]，排除所有已登记的[保险库频道][vlt]，跳过解密文本、带保险库标记的原文及删除占位消息 | 即使用户解锁了保险库，也不在工作台展示。外部历史文件无法靠旧聊天 ID 可靠推断实时授权 |
| 广告和屏幕保护 | 禁用屏蔽赞助消息、绕过受保护窗口的开关，移除两处调试入口，忽略旧选择 | 仍需验证真实频道的赞助展示、计数和各版本的 Telegram 条款 |
| 推送和更新 | 移除内置 FCM 分发器的直接依赖与接收器，默认关闭 UnifiedPush 并清空默认网关。允许用户选择外部分发器。禁止从原项目下载安装更新，移除主清单的安装包权限 | 外部分发器或自选网关仍可能使用第三方服务。未另配推送或后台保活时通知可能延迟。地图、Telegram 统计和其他联网路径仍需审核 |
| 安装与签名 | 改用 `org.illugram.client`（27.1.1 及更早为 `org.fluxgram.client`），同步切换联系人系统账户类型，保留 ${applicationId} 对应的文件提供器。调试构建使用 Android 调试签名。发布配置不再自动使用仓库样例密钥 | 未提供 `RELEASE_STORE_FILE` 时发布包为未签名配置。签名发布需提供自有密钥及对应口令、别名。调试和正式包共用联系人账户类型，尚未验证并存同步。Tor 伴随插件的原包名及签名绑定须另行核对 |

## 离线验证

以下命令从 Fluxgram 根目录执行，`HOST` 指向固定版本的 Mercurygram 源码。第一条仅在临时目录正向和反向应用补丁。第二条用于已经安装隐私补丁的工作区，逐一核对 17 个文件。若自动安装脚本已处理隐私补丁，无需重复运行 `git apply`。

```sh
python3 scripts/verify-privacy.py "$HOST" --java
python3 scripts/verify-privacy.py "$HOST" --installed
bash scripts/test-hosts.sh
```

如需在未修改的固定提交上独立应用补丁，可运行 `git -C "$HOST" apply --check "$PWD/hosts/mercurygram/privacy.patch"`，再运行 `git -C "$HOST" apply "$PWD/hosts/mercurygram/privacy.patch"`。核验脚本无需联网和 Telegram 账号。加 `--java` 时需 JDK 17 或更高版本，用于语法解析和执行带伪数据的历史库测试。原项目中要求能恢复已删消息的测试预期已不再适用。此次验证没有覆盖完整依赖链接、真实通知投递、客户端升级迁移或 APK 的动态行为。

## 上游源码核查范围

比较三个固定提交，以 `settings.gradle` 启用的模块、主应用和核心库的 Gradle 声明、实际 Java 入口、主清单及 Git 跟踪文件为据。未对完整依赖树、每个子模块、最终 APK 或运行流量做鉴证。

| 项目与复核版本 | 主应用依赖与推送 | 地图及定位 | 选用建议 |
|---|---|---|---|
| [官方 Android 13.4.6（7421）][tg] | [库直接声明][td] 10 个 GMS 组件，另有 Play Integrity、ML Kit 和 Firebase BoM、Messaging、手机号验证及应用索引 | [默认 Google 地图与定位][tm] | 可对照新界面和 API。直接构建会保留上述依赖 |
| [Telegram-FOSS 10.14.3（4927）][old] | [主模块][od] 未见直接 GMS 或 Firebase SDK。[关闭 FCM 令牌获取][of]，通过[后台服务][os]维持通知 | [osmdroid 与 OpenStreetMap][om]，导航仍可[打开 Google Maps 链接][ol] | 仅供对照。该版本的默认分支与[发布版][or]比 13.4.6 旧，不能沿用新版适配和安全维护结论 |
| [Mercurygram 13.4.6（7421）][mg] | [主模块][md] 引入 UnifiedPush 连接器及嵌入式 FCM 分发器，保留可选 Google 服务路径 | [主应用入口][ma] 使用系统定位及 MapLibre，地图样式来自 [OpenFreeMap][mm] | 首选。与官方此次比较的基础版本一致，最低 Android 7.0（API 24） |

## 需要单独核验的行为

- **推送。** [内置 FCM 分发器的 POM][fp] 标注 Apache-2.0，直接依赖只有 Kotlin 标准库和协程。它能通过进程间通信使用设备上的 Play Services。新装时，来自 Play 商店、设备有 GMS 且没有其他分发器的组合可能[默认启用][mf]。其他安装来源可[手动选择][mp]或[停用 UnifiedPush][mu]。配置中带有[默认推送网关][mw]。要求运行时完全不走 Google 的发行版需排除内置分发器，核实外部分发器和网关，再用无 GMS 设备验证通知。
- **统计与崩溃报告。** 官方 [HockeyApp 变体][th] 显式集成 Crashlytics，不能据此认为所有官方变体都启用它。[Mercurygram 设置][ms] 未载入该变体、Huawei 和单独的 Standalone 应用模块。主应用未见直接声明 Firebase Analytics 或 Crashlytics。仍有向 Telegram 提交[推送耗时][mt]和 [Premium 展示事件][me]的代码。旧 Telegram-FOSS 也有[条件式设备统计][ot]。这里没有测量触发频率或实际上传内容。
- **本地代码与二进制。** 官方仓库跟踪 64 个位于 [JNI 预构建目录][tn] 的静态库。旧分支保留两份 Breakpad 的 Linux 依赖目录下的静态库，尚不能据此判断是否打包。Mercurygram 本次主仓库快照未跟踪 `.a`、`.so` 或 `.aar`，有 34 个顶层 Git 子模块，并通过 [Gradle 任务][mn]按架构编译原生依赖。仓库仍有 Gradle Wrapper 和二进制资源。[MapLibre 的 POM][lp] 标注 BSD，预编译 AAR 及其原生库的来源仍需验证。
- **发布检查。** 对照[上游 F-Droid 配方][mr]，剔除未用的厂商模块、测试文件、含专有依赖的 media3 构建脚本，并复核被扫描器忽略的资源。保留各组件的许可和版权声明，尤其核对[打包时过滤的字体许可目录][ml]。检查预设网关、[更新源][mx]、签名和应用包名。Telegram 服务、地图和分发器运行在各自的基础设施上，客户端开源不能保证这些服务开放源码。

- **平台条款。** Mercurygram 原始分支带有默认关闭的[赞助消息屏蔽设置][ma1]，开启后[跳过赞助消息][ma2]。分发前应检查并移除冲突的开关和旧偏好值，核验频道广告展示符合 [Telegram API 条款](https://core.telegram.org/api/terms)。开放源码许可与平台接入要求分别适用。

## 构建选项与验收

- Mercurygram 的 [Arm64 单架构变体][mb]对应 `:TMessagesProj_App:assembleAfatFdArm64Release`，多架构用 `:TMessagesProj_App:assembleAfatRelease`。两者均要求 API 24，清单文件名中的 SDK23 不改变 [Gradle 下限][mi]。源码指定 SDK 36、NDK 27.2.12479018，需自有 [API_KEYS][mk]、[MG_BUILD_TAG][mv] 和签名配置。单独运行带 `Fd` 的任务不会自动执行完整 F-Droid 配方。
- 旧 Telegram-FOSS 的 [Gradle 设置][oss]只载入两个主模块。[构建配置][ob]默认 minSdk 19、targetSdk 33，SDK23 变体仅开放 release。仓库内残留的 Standalone 目录无法代表实际构建。此分支不作为发布基线。
- 发布前应导出目标变体的 `afatFdArm64ReleaseRuntimeClasspath`，核实传递依赖。对照合并清单、DEX、资产、各 ABI 动态库及许可证清单，在干净环境中重建并比较产物。按[上游 GPL 声明][mgpl]和各依赖的许可提供与分发版本对应的源码、修改与构建说明。

[tg]: https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/gradle.properties#L16-L17
[td]: https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/build.gradle#L63-L101
[tm]: https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/src/main/java/org/telegram/messenger/ApplicationLoader.java#L95-L118
[th]: https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj_AppHockeyApp/src/main/java/org/telegram/messenger/ApplicationLoaderImpl.java#L62-L75
[tn]: https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/jni/CMakeLists.txt#L67-L90
[old]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/blob/10da5406ed92d30c6add3b25d40b2b3b6995d873/gradle.properties#L16-L17
[od]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/blob/10da5406ed92d30c6add3b25d40b2b3b6995d873/TMessagesProj/build.gradle#L18-L48
[of]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/blob/10da5406ed92d30c6add3b25d40b2b3b6995d873/TMessagesProj/src/main/java/org/telegram/messenger/PushListenerController.java#L1488-L1527
[os]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/blob/10da5406ed92d30c6add3b25d40b2b3b6995d873/TMessagesProj/src/main/java/org/telegram/messenger/ApplicationLoader.java#L297-L338
[om]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/blob/10da5406ed92d30c6add3b25d40b2b3b6995d873/TMessagesProj/src/main/java/org/telegram/ui/LocationActivity.java#L818-L843
[ol]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/blob/10da5406ed92d30c6add3b25d40b2b3b6995d873/TMessagesProj/src/main/java/org/telegram/ui/LocationActivity.java#L1547-L1577
[ot]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/blob/10da5406ed92d30c6add3b25d40b2b3b6995d873/TMessagesProj/src/main/java/org/telegram/messenger/MessagesController.java#L2218-L2248
[oss]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/blob/10da5406ed92d30c6add3b25d40b2b3b6995d873/settings.gradle#L1-L2
[ob]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/blob/10da5406ed92d30c6add3b25d40b2b3b6995d873/TMessagesProj_App/build.gradle#L103-L157
[mg]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/gradle.properties#L16-L18
[md]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/build.gradle#L48-L117
[ma]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj_App/src/main/java/org/telegram/messenger/ApplicationLoaderImpl.java#L37-L50
[mm]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/MapLibreMapsProvider.java#L40-L45
[mf]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/it/belloworld/mercurygram/push/MgEmbeddedFcmDistributor.java#L99-L124
[mp]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/it/belloworld/mercurygram/ui/MgUnifiedPushSettingsActivity.java#L198-L219
[mu]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/it/belloworld/mercurygram/push/UnifiedPushListenerServiceProvider.java#L63-L89
[mw]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/SharedConfig.java#L704-L711
[ms]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/settings.gradle#L19-L39
[mt]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/PushListenerController.java#L53-L89
[me]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/ui/PremiumPreviewFragment.java#L2303-L2331
[mn]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/build.gradle#L319-L349
[mr]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/.github/fdroid/recipe-overlay.yml#L10-L46
[ml]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/build.gradle#L16-L32
[mx]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/it/belloworld/mercurygram/MgUpdateChecker.java#L39-L52
[mb]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj_App/build.gradle#L178-L189
[mi]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj_App/build.gradle#L216-L222
[mk]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/build.gradle#L120-L130
[mv]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/gradle/mg-version.gradle#L27-L55
[mgpl]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java#L1-L7
[hist]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/it/belloworld/mercurygram/MgMessageHistory.java#L26-L48
[hid]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/it/belloworld/mercurygram/HiddenAccountHelper.java#L116-L122
[vlt]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/it/belloworld/mercurygram/vault/MgVault.java#L77-L98
[ma1]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/SharedConfig.java#L1167
[ma2]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/MessagesController.java#L20001-L20004
[or]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/releases/tag/v10.14.3
[fp]: https://repo.maven.apache.org/maven2/org/unifiedpush/android/embedded-fcm-distributor/3.1.0/embedded-fcm-distributor-3.1.0.pom
[lp]: https://repo.maven.apache.org/maven2/org/maplibre/gl/android-sdk/13.8.0/android-sdk-13.8.0.pom
