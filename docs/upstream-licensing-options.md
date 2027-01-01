# Android 宿主许可与可维护版本选项

核验日期为 2026 年 12 月 26 日。**保留当前开发分支作集成验证，同时把 Mercurygram 13.0.3.2 列为可回移的首选正式标签。** 已核验的两个正式后继版本都实际使用 widget-sandbox。切回旧标签需要新做适配、隐私补丁和安全回移。本次只读核查没有切换宿主或构建旧版。结论仅涉及两项许可疑问及部分直接依赖，不能证明任一整包符合所有开源或平台要求。

## 固定开发提交的两个依赖

[Mercurygram de8f1c52 的 .gitmodules][pins] 列出路径和上游。对本地宿主 Git 树执行 `git ls-tree HEAD TMessagesProj/jni/tinylid TMessagesProj/jni/twidget/widget-sandbox`，与下表提交逐项核对。

| 组件与精确提交 | 实际构建路径 | 授权判断 |
|---|---|---|
| [dkaraush/tinylid 5fea3f09][tiny-old]，crate 0.1.0 | [rust-bundle 引入][tiny-cargo]，由 [CMake 编译 JNI 桥][tiny-jni] | 固定版缺少根许可和 Cargo 许可字段。同一上游随后补充 GPL-3.0-or-later，建议选取有明确标注的新提交 |
| [TelegramMessenger/widget-sandbox e4601ae1][ws]，android/rust 分支 | 客户端 [gesture][client] 与独立引擎 [host、engine 等][engine] 都依赖它 | 目前未查到覆盖所用第一方实现的许可。仅关闭窗口、停用服务或排除单个动态库仍会留下客户端依赖 |

### tinylid 的后续声明

- 作者账号 dkaraush 于 12 月 7 日提交 [3aa39d3f][grant]，父提交恰好为固定版，仅新增 GPLv3 许可文本。12 月 9 日的下一提交 [64739ceb][spdx] 只补充 [Cargo.toml 中的 GPL-3.0-or-later][cargo]。12 月 15 日的 [归档公告][archive] 指出项目已并入 tinyasr。
- 比对 [64739ceb 的 Git 树][tiny-tree] 和固定版的本地 Git 树，`src` 的树 ID 均为 `b3eab2f3d60ab29bc823427cdaf903f962b7e77f`，`include` 均为 `bde80c6b210cc8470b3bb8da6562034deff27e91`，`tinylid.bin.gz` 的 blob 均为 `bd9fb15e1a00b41bc23e5e8994e2f63b3ab2c83a`。目录和模型文件未变。可直接从带许可的提交取对应实现并保留许可，避免推定旧提交享有追溯授权。
- [许可讨论 #2][tiny-two] 和针对另一个旧版本的 [#3][tiny-three] 已关闭，未发现明确回复单独涵盖旧版本或模型。二进制模型与源码的适用许可、模型来源和对应首选修改形式仍需独立核实。Git 内容相同只能证明文件未变。
- GPL-3.0-or-later 应按可兼容的 GPLv3 条款审查整个链接组合。Mercurygram 存放了 [GPLv2 文本][gpl]，部分 [Telegram 文件头明确写明 v2 或更高][gpl-header]。逐一排查是否存在仅限 GPLv2 或未授权的组成部分后再决定。仓库级标记不能直接代表全部文件。

### widget-sandbox 的证据边界

GitHub [分支清单][branches] 显示 android/rust 指向上述固定 SHA。其 [Rust 工作区][ws-rust] 及 [gesture 清单][gesture] 未声明项目许可，根目录缺许可文件。另查 [默认分支 main 的固定快照][ws-main] 及两条分支的根 LICENSE 文件提交记录，均未发现统一授权。[THIRD_PARTY_NOTICES.md][third] 列出的 MIT、ISC、BSD 等属于各自第三方组件，邻近项目 twidget 的授权也不能代替本仓库的授权。[许可请求 #7][ws-seven] 仍开放，核验时唯一回复为另一使用者追问，未见作者授予许可。尚不能排除其他渠道的单独授权。

继续用新版做开源发行需获得明确授权，或从代码、构建和资产中完整剔除相关实现并核对产物。保留本项目独立工作台和离线版可以避免引入宿主原生代码。

## 查到的最近正式标签

按 GitHub 的 [Mercurygram 发布记录][releases] 过滤预发行版，再查各正式标签的子模块、原生目录、Gradle、CMake 和资源目录。结论针对正式发布序列，不包括所有未发布分支。

| 标签与发布日期 | 证据 | 结论 |
|---|---|---|
| [13.2.2.1][rel1322]，2026-11-17 | [子模块][sub1322] 明确引入 [widget-sandbox c498cefd][sub1322sha]。[CMake][cm1322] 同时编译客户端代码和独立引擎 | 仍依赖 |
| [13.2.1.1][rel1321]，2026-11-09 | 虽然 .gitmodules 没有该项，仓库却[内嵌整份源码][vendored]。[twidget.cmake][cm1321] 直接读取其 QuickJS、桌面沙箱及 profile，另有 [Gradle 字节码任务][bytecode] | 仍依赖，单看子模块会误判 |
| [13.0.3.2][rel130]，2026-11-03 | [8e3a80b7 的模块表][sub130]、[JNI 目录][jni130]、[CMake][cm130]、[静态库清单][libs130] 和 [assets][assets130] 均未发现这两项 | 在本次核对范围内，最近同时避开两项的正式候选 |
| [Telegram-FOSS v10.14.3][fossrel]，2024-07-07 | Git 标签对应本机 [10da5406][foss]，Android 10.14.3、构建 4927。模块表和 JNI 目录未出现这两项 | 版本跨度大，安全修复和新版接入成本高，留作参考 |

### 13.0.3.2 的回移工作量

固定 SHA 为 `8e3a80b72ed51a6d43db858f0a8e137bc059124f`，[Android 13.0.3、构建 7183][version]。其 [SDK 36、NDK 27.2.12479018、最低 API 24][sdk] 和 [ARM64 发布任务][ci] 与候选构建思路接近。抽查本标签锁定的 [tlottie 31f1b542][tlottie] 为 MIT，[wallet-engine 5c65e47c][wallet] 声明 MIT OR Apache-2.0，其他子模块、传递依赖、预编译资源仍需单独审查。没有证据表明上游为这一旧标签提供长期安全维护。

1. [设置项][settings] 及 [点击分支][click] 有相似入口，保留 [隐藏账号过滤接口][hidden]。旧版 [Mercurygram 源码目录][dir] 未见当前适配器使用的 vault 包，需写单独的版本适配器并核对实际隐藏与删除行为。保留现有 [版本校验](../scripts/apply.py)，旧版不能直接套用当前补丁。
2. 重新处理 [内置 FCM 分发器][push]、[历史留存][history]、[屏幕保护和赞助消息选项][flags]。为旧标签独立核对依赖树、合并清单、签名、源码对应关系与实际 APK。
3. 对照较新正式版的隐私和稳定性修复，再验证协议、推送、撤权、隐藏账号与原生库。优先回移安全修复，避免重新引入无明确许可的相关实现。若缺乏持续维护能力，应继续保留离线工作台并等待新版依赖许可明确。

[pins]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/.gitmodules#L77-L82
[tiny-old]: https://github.com/dkaraush/tinylid/tree/5fea3f090665ecec763589a5b1c5af43595e3e6d
[ws]: https://github.com/TelegramMessenger/widget-sandbox/tree/e4601ae1873e5421d46eb4020124241531460adf
[tiny-cargo]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/jni/rust-bundle/Cargo.toml#L20
[tiny-jni]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/jni/CMakeLists.txt#L280-L281
[client]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/jni/twidget/client/Cargo.toml#L19
[engine]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/jni/twidget/rust/Cargo.toml#L27-L42
[grant]: https://github.com/dkaraush/tinylid/commit/3aa39d3ffd3fd25c15be35de1fbc8c2646fef238
[spdx]: https://github.com/dkaraush/tinylid/commit/64739ceb84a49d2b57bf2b017ac5a70cb6659a4f
[cargo]: https://github.com/dkaraush/tinylid/blob/64739ceb84a49d2b57bf2b017ac5a70cb6659a4f/Cargo.toml#L6
[archive]: https://github.com/dkaraush/tinylid/commit/6bdf9bba1dd010e9a92527b9240c331d1da194b7
[tiny-tree]: https://api.github.com/repos/dkaraush/tinylid/git/trees/64739ceb84a49d2b57bf2b017ac5a70cb6659a4f
[tiny-two]: https://github.com/dkaraush/tinylid/issues/2
[tiny-three]: https://github.com/dkaraush/tinylid/issues/3
[gpl]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/LICENSE
[gpl-header]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/src/main/java/org/telegram/messenger/SharedConfig.java#L1-L7
[branches]: https://api.github.com/repos/TelegramMessenger/widget-sandbox/branches?per_page=100
[ws-rust]: https://github.com/TelegramMessenger/widget-sandbox/blob/e4601ae1873e5421d46eb4020124241531460adf/packages/rust/Cargo.toml#L1-L10
[gesture]: https://github.com/TelegramMessenger/widget-sandbox/blob/e4601ae1873e5421d46eb4020124241531460adf/packages/rust/crates/gesture/Cargo.toml
[ws-main]: https://github.com/TelegramMessenger/widget-sandbox/tree/1cde0068daba8437f53eac0b61c395d29b8f89e3
[third]: https://github.com/TelegramMessenger/widget-sandbox/blob/e4601ae1873e5421d46eb4020124241531460adf/THIRD_PARTY_NOTICES.md
[ws-seven]: https://github.com/TelegramMessenger/widget-sandbox/issues/7
[releases]: https://github.com/Mercurygram/Mercurygram/releases
[rel1322]: https://github.com/Mercurygram/Mercurygram/releases/tag/13.2.2.1
[sub1322]: https://github.com/Mercurygram/Mercurygram/blob/d59e590a6fb86d48ec57edc6b7564b0fe18d0653/.gitmodules#L80-L85
[sub1322sha]: https://api.github.com/repos/Mercurygram/Mercurygram/contents/TMessagesProj/jni/twidget/widget-sandbox?ref=13.2.2.1
[cm1322]: https://github.com/Mercurygram/Mercurygram/blob/d59e590a6fb86d48ec57edc6b7564b0fe18d0653/TMessagesProj/jni/CMakeLists.txt#L287-L295
[rel1321]: https://github.com/Mercurygram/Mercurygram/releases/tag/13.2.1.1
[vendored]: https://github.com/Mercurygram/Mercurygram/tree/4ef99da6a70b1f5fee32f40b63bc5426e76c9aa5/TMessagesProj/jni/twidget/widget-sandbox
[cm1321]: https://github.com/Mercurygram/Mercurygram/blob/4ef99da6a70b1f5fee32f40b63bc5426e76c9aa5/TMessagesProj/jni/twidget/twidget.cmake#L1-L37
[bytecode]: https://github.com/Mercurygram/Mercurygram/blob/4ef99da6a70b1f5fee32f40b63bc5426e76c9aa5/TMessagesProj/build.gradle#L456-L490
[rel130]: https://github.com/Mercurygram/Mercurygram/releases/tag/13.0.3.2
[sub130]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/.gitmodules
[jni130]: https://github.com/Mercurygram/Mercurygram/tree/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/jni
[cm130]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/jni/CMakeLists.txt
[libs130]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/build.gradle#L319-L332
[assets130]: https://github.com/Mercurygram/Mercurygram/tree/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/src/main/assets
[fossrel]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/releases/tag/v10.14.3
[foss]: https://github.com/Telegram-FOSS-Team/Telegram-FOSS/tree/10da5406ed92d30c6add3b25d40b2b3b6995d873
[version]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/gradle.properties#L16-L17
[sdk]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/build.gradle#L143-L172
[ci]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/.github/workflows/release.yml#L49-L59
[tlottie]: https://github.com/dkaraush/tlottie/blob/31f1b542f88e7b4be9a01e749920d857535fc715/Cargo.toml#L5
[wallet]: https://github.com/dkaraush/wallet-engine/blob/5c65e47cb8d68727c20d89382d0bc51292486b9a/Cargo.toml#L7
[settings]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/src/main/java/org/telegram/ui/SettingsActivity.java#L704
[click]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/src/main/java/org/telegram/ui/SettingsActivity.java#L828-L830
[hidden]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/src/main/java/it/belloworld/mercurygram/HiddenAccountHelper.java#L120
[dir]: https://github.com/Mercurygram/Mercurygram/tree/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/src/main/java/it/belloworld/mercurygram
[push]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/build.gradle#L101
[history]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/src/main/java/it/belloworld/mercurygram/MgAccountConfig.java#L111
[flags]: https://github.com/Mercurygram/Mercurygram/blob/8e3a80b72ed51a6d43db858f0a8e137bc059124f/TMessagesProj/src/main/java/org/telegram/messenger/SharedConfig.java#L163-L175
