# illugram 的授权与来源

本仓库发布免费的非官方 Android 扩展和离线样例。除下列另有许可的文件外，新增源代码以 GNU GPL 第 2 版或任何更高版本授权，见 [LICENSE](LICENSE)。新增代码不引入付费层，不调用外部大模型服务。第三方软件、服务和由用户自行提供的数据仍服从各自条款。

| 来源 | 范围与做法 |
|---|---|
| [Xray-core](https://github.com/XTLS/Xray-core/tree/b1ed35bdafa1625a8764fe8df95009fc66df0841) 与 [REALITY](https://github.com/XTLS/REALITY/tree/4bb46b2afd8b) | XTLS、RPRX 和相关贡献者，MPL-2.0 与随附许可。仅从固定源码生成独立进程，移除服务端限速依赖。见[修改与对应源码说明](tools/airport-engine/README.md)和[逐模块许可清单](tools/airport-engine/modules.tsv)。构建时收集原始署名与许可随包提供，正式分发前还须提供修改后的完整对应源码并复核组合许可。 |
| [Mercurygram 13.4.6](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf) | 优先适配的开源宿主，沿用 Android 官方框架。使用固定开发提交，增加 17 个宿主文件的隐私与发行调整。附加规则排除隐藏账号、已知保险库对话、已删除消息及保险库预览。见[依赖核对](docs/foss.md)。 |
| [Telegram Android 13.4.6](https://github.com/DrKLO/Telegram/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7) | 另一个受支持的固定源码版本。集成脚本把菜单接入聊天列表，保留原作者、版权声明和第三方条款。源包不含整份宿主、上游签名文件或登录凭据。 |
| [Mercurygram 联系人界面](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/ui/ContactsActivity.java) | 仅精简宿主使用 `hosts/mercurygram/prompt-scope.patch`，修改联系人和聊天列表两页，沿用源文件 GPL-2.0-or-later。参考 [Android 按用途申请权限](https://developer.android.com/training/permissions/requesting) 及 [上游有关媒体权限的讨论](https://github.com/TelegramMessenger/Telegram-Android/pull/1915)，本项目独立处理菜单、拒绝和关闭回调。 |
| [tg-digest](third_party/tg-digest/SOURCE.md) | MIT。移植排序、未读整理和消息链接规则，保留原始片段、作者与[许可](third_party/tg-digest/LICENSE)。 |
| [NetGram](third_party/netgram/SOURCE.md) | MIT。移植权限分支和审批校验，保留原始片段、作者与[许可](third_party/netgram/LICENSE)。 |
| telegram-mcp | Apache 2.0。只比较行为，独立实现范围刷新与账号隔离。未将 Apache 2.0 代码混入许可范围尚未全量核对的 Android 主工程。 |
| Archive-TG | Rust 工作区采用 GPL-3.0-or-later。只比较行为。当前导出文件解析与搜索使用独立实现。 |
| Telegram-Panel | 未确认项目级再分发许可。只做功能对照与独立实现。 |
| TGTLDR | PolyForm Noncommercial 1.0.0。免费提供软件也不等于可以向所有下游授予商业复用权。只做功能对照与独立实现。 |

## Android 客户端功能来源

下表按实际采用的上游文件标注许可，保留原文件的版权与许可声明。具体代码位置见[客户端功能对照](docs/illgram-popular.md)和[发送画质选档说明](docs/illgram-b7.md)。

27d 下载与媒体沿用宿主 `ChatAttachAlertDocumentLayout.java`、`SharedDocumentCell.java`、`PhotoViewer.java` 的 GPL-2.0-or-later 文件头，Copyright Nikolai Kudashov, 2013–2018。附件面板参考 Forkgram（23rd）同名文件的[最近文件开关](https://github.com/forkgram/TelegramAndroid/commit/9d4b83c1d11ec6d82bd7f4e1a4528a236281c54a)，改为保留搜索结果的显示逻辑。百分比和视频跳转分别参考 [Fetch](https://github.com/tonyofrancis/Fetch/blob/ba79b7ee0a4a6224d9b88a96eb9e4afa3e54b915/LICENSE)（Apache-2.0，© 2017 Tonyo Francis）与 [DoubleTapPlayerView](https://github.com/vkay94/DoubleTapPlayerView/blob/28123412b33e9486f7fc69ddbe73239b69e004d1/LICENSE)（MIT，© 2019 Viktor Krez）的交互，使用宿主原有组件独立实现，未引入这两个库的源码、资源或依赖。

27d 第二批的目录和列表样式为独立实现。参考 [organize_photos](https://github.com/jpulakka/organize_photos/blob/31570b8abe0ad924f6890246fb012861fe50d4ea/LICENSE)（MIT，© 2026 Joonas Pulakka）的年月目录、[Thunderbird Android](https://github.com/thunderbird/thunderbird-android/blob/5cd9c1f8a2a7383e38cd369bed26261eeeae9d82/LICENSE)（Apache-2.0）的未读背景和 [Telegram Android](https://github.com/DrKLO/Telegram/blob/5a31f93ec2022515e2ac044345563fecbb93cb75/TMessagesProj/src/main/java/org/telegram/ui/Cells/DialogCell.java#L3152-L3155) 的置顶行提示。未复制第三方代码或资源。宿主 `MediaController.java`、`ChatAttachAlertDocumentLayout.java`、`DialogCell.java` 保留原 GPL-2.0-or-later 文件头及 Copyright Nikolai Kudashov, 2013–2018。

| 项目与固定提交 | 上游文件许可 | illugram 的适配内容 |
|---|---|---|
| Forkgram · [forkgram/TelegramAndroid d4edc5d2](https://github.com/forkgram/TelegramAndroid/tree/d4edc5d235bdbbfdd5533eb846faf00dd4f6309d) | GPL-2.0-or-later | 参考 `LocaleController.java` 的秒数选项，在普通消息气泡显示发送时间的秒数。适配 `DialogCell.java` 的缩略图显示条件，限首页聊天列表及快速筛选。 |
| Nagram · [NextAlone/Nagram 1b847be6](https://github.com/NextAlone/Nagram/tree/1b847be656c35aec4c0d62387be7eeaa8b1c755d) | GPL-2.0-or-later | 适配 `ChatActionCell.java` 的群服务消息时间、`ChatActivityEnterView.java` 的空输入框收件人提示和 `PhotoViewer.java` 的图片边缘点击判断。 |
| Nagram · [NextAlone/Nagram 1b847be6](https://github.com/NextAlone/Nagram/tree/1b847be656c35aec4c0d62387be7eeaa8b1c755d) | GPL-2.0-or-later | 适配 `ChatActivity.java` 的三处判断，允许音量键调节时预览保持静音、滑动回复时关闭振动、上滑至频道末尾时留在当前频道。 |
| Nagram · [NextAlone/Nagram dd383a23](https://github.com/NextAlone/Nagram/commit/dd383a23c005fb1134ae86286307bb5ae8723428) | GPL-2.0-or-later | 采用 `PhotoViewer.java` 的 `selectCompression` 和 `SendMessagesHelper.java` 的 `createCompressionSettings` 两处最高画质选档条件，改用本地开关，增加特殊模式过滤、单档处理和 1920 像素上限。 |
| Nekogram · [Nekogram/Nekogram 059479b0](https://github.com/Nekogram/Nekogram/tree/059479b0b19ef918c000246a928ffd04ee9a2188) | GPL-2.0-or-later | 仅适配 `ChatActivity.java` 中手动点播单条语音的播放队列判断，保留圆视频和未读语音队列的原有行为。未引入该项目的配置类。 |
| Mercurygram · [Mercurygram/Mercurygram 7d696949](https://github.com/Mercurygram/Mercurygram/tree/7d69694983) | GPL-2.0，沿用原文件头 | 接入固定宿主之后的上游修复。`RichHtml.java`、`CustomHtml.java`、`CopyUtilities.java` 的粘贴与复制格式（26f57c55、e2c220f8 的一部分，后者的作者注明部分内容回移自 MIT 许可的 Inugram），粘贴网页时清理跟踪参数（f827f83e），链接预览图片直接看大图的判断（7b6eac82）。测试一并移植。 |
| Forkgram · [forkgram/TelegramAndroid](https://github.com/forkgram/TelegramAndroid/tree/dev) | GPL-2.0，沿用原文件头 | 接入点赞角标计数（c5b346dc）、锁定录音时返回键先收面板（81330adc）、气泡浮窗释放网络（87f38775）、浮窗内涂鸦定位（5f9c5e34）、代理轮换不丢弃可用代理（641bb7c8，保留本项目的 Tor 限制）、共享媒体跳回已打开的聊天（276f0e34）。连播跳过自己的语音改写自 37507954 的 `SkipOwnVoiceAutoplay.kt`。 |

27d 聊天增强由 23rd 的 Forkgram [快速编辑](https://github.com/forkgram/TelegramAndroid/blob/de1bbc7edd57db640effcada4636452760a37577/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L42621-L42647)和[长按打开收藏夹](https://github.com/forkgram/TelegramAndroid/blob/58673c635b8d505e661f6cd9ad902027377ed5ce/TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java#L3159-L3164)适配而来。两份 Java 源文件均标明 GPL-2.0-or-later，Copyright Nikolai Kudashov, 2013–2018。仅复用可编辑性检查和本账号收藏入口，手势、适用范围与开关按本项目调整。

Nagram 上述界面与发送代码保留 Copyright Nikolai Kudashov, 2013–2018。账号扩容仅参考同一项目 `1b847be6` 的 `UserConfig.java`、`Defines.h` 和 `ConnectionsManager.cpp`（GPL-2.0-or-later）中区分容量与登录额度、按需创建实例的做法。上传并发沿用 Mercurygram 的 `FileUploadOperation.java`，仅与上述 Forkgram 和 Nagram 的同名文件对照。

27d 第二批聊天功能参考 [Mercurygram 固定版本 de8f1c52](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf) 的 `ChatActivity.java`、`ContactAddActivity.java` 和 `ProfileActivity.java`，文件头均为 GPL-2.0-or-later，Copyright Nikolai Kudashov, 2013–2018。定位沿用 [Telegram Android 原生成员搜索和日期跳转](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java)，同许可。本机备注借鉴联系人备注交互，独立实现本机加密存储。具体位置见[第四轮筛选](docs/illgram-popular.md)。

## 源码和安装包的许可

- **源码**　本仓库新增代码以 GPL 第 2 版或任何更高版本授权，全文见 [LICENSE](LICENSE)。Telegram for Android 和 Mercurygram 的文件沿用原文件头，写明的同样是第 2 版或更高。
- **安装包**　安装包链接了 [tinyasr 和 tinylid](third_party/host-notices/Supplement.md)，两者采用 GPL 第 3 版或更高。因此 illugram 安卓安装包整体按 GPL 第 3 版提供，全文见 [GPL-3.0](docs/licenses/GPL-3.0.txt)。其余组件的许可和版权声明随安装包附带，也收在 [third_party/host-notices](third_party/host-notices)。
- **对应源码**　每个安装包对应同名版本标签下的源码。[取源码脚本](scripts/checkout.sh)会取回固定版本的宿主和子模块并叠加全部修改，[构建说明](docs/native-build.md)列出工具链版本。应用凭证和签名密钥不属于源码，请使用自己的。
- **尚未查清的素材**　部分字体、钱包图片和表情素材沿用上游项目，没有找到单独的授权说明，逐项见[素材清单](docs/release-gaps.md)。权利人如有异议，请提 Issue，我们会替换或移除。

## 发行边界

离线 APK 使用本地测试签名。独立 ARM64 版按 [GPLv3 或更高版本](mobile/LICENSE) 提供，包含 TDLib、BoringSSL 等，见[独立版许可说明](docs/td-licensing.md)。精简宿主增加[本地 MP4 源码模块](docs/mp4-licenses.md)、[地图组件](docs/maplibre-review.md)及[资产通知](third_party/host-notices/ATTRIBUTION.md)。提供的源码与构建脚本可重建其功能，使用不同的签名文件会导致成品摘要不同。正式客户端需设置自有 API ID、名称、图标、应用标识、推送和签名配置。仓库中的脚本不会代替开发者申请身份或作出许可承诺。发行宿主衍生版时，请提供该构建的完整对应源代码，包括确切依赖版本和修改，满足 GPL 及其他适用条款。

- [Telegram 客户端条款](https://core.telegram.org/api/terms)包括基本功能、赞助消息、品牌、用户同意和 AI 数据处理约束。
- [内容许可与 AI](https://telegram.org/tos/content-licensing)中，相关例外涉及所有相关用户对特定内容与聊天持续知情同意。单机运行或单个账号选择授权不能自动替代这些条件。
- [Telegram 官方 AI 方法](https://core.telegram.org/api/ai)提供单条消息摘要和撰写辅助。工作台未实现跨群 AI 分析。
