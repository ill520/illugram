# Mercurygram 客户端交付前的许可核查

以下为未精简版本的初始调查。当前精简版已升级 tinylid、排除网页小组件并补入第三方声明。参见[完整 APK 验收](status.md)和[补充授权记录](../third_party/host-notices/Supplement.md)。

**建议保留完整调试包作内部验证。当前没有足够证据把它作为许可已核清的纯开源客户端对外分发。** 优先补齐 tinylid 引擎和 widget-sandbox 的授权依据、字体许可及资源来源。允许他人取得 APK 时，即使是免费调试版，也应按相应再分发条款准备材料。这个结论只涉及完整宿主，离线样例的签名、依赖与归属另见 [APK 审查](apk-audit.md) 和 [来源说明](../NOTICE.md)。

本次固定 [Mercurygram 开发提交 de8f1c52](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf)，检查套用 [Fluxgram 隐私补丁](../hosts/mercurygram/privacy.patch) 后的工作区、27 个 JNI 子模块、两个 Android 子模块及已有 Gradle 缓存。未联网取证，未认定最终 APK 的包含关系。下文 `jni/` 与 `assets/` 分别指宿主的 `TMessagesProj/jni/` 和 `TMessagesProj/src/main/assets/`。表中摘要使用 SHA-256 前 16 位，脚本输出完整值。

## 影响分发的重点

| 组件与证据 | 判断与处理 |
|---|---|
| [tinylid 5fea3f09](https://github.com/dkaraush/tinylid/tree/5fea3f090665ecec763589a5b1c5af43595e3e6d) | 本次检查的 11 个跟踪文件中未找到独立许可证、Cargo 的许可字段或源码授权声明。`jni/rust-bundle/Cargo.toml:20`、`src/lib.rs` 的 `extern crate tinylid` 和 `jni/CMakeLists.txt:280–281` 表明引擎参与静态库和 JNI 桥接。仅不下载模型仍会编译引擎。分发前取得覆盖锁定源码的授权，或替换、移除引擎及调用入口并复测。 |
| [widget-sandbox e4601ae1](https://github.com/TelegramMessenger/widget-sandbox/tree/e4601ae1873e5421d46eb4020124241531460adf) | `jni/twidget/rust/Cargo.toml:27–39` 引用引擎等 Rust 模块，`prebuild/build_twidget_rust.sh` 编译为静态库，`jni/CMakeLists.txt:269–278` 链接到独立动态库。根目录的 [THIRD_PARTY_NOTICES.md](https://github.com/TelegramMessenger/widget-sandbox/blob/e4601ae1873e5421d46eb4020124241531460adf/THIRD_PARTY_NOTICES.md) 列出 linkedom、parse5、css-tree 等外部组件，但未找到明确覆盖本仓自有 Rust 和 JS 的整体授权。相邻的 twidget 声明 BSD-3-Clause，nova-safe 为 MPL-2.0，不能据此判断另一个仓库的许可。 |
| Android 内置小组件脚本 | `assets/WidgetSandbox/WidgetJS/` 的三个文件和子模块 `packages/android/widget-sandbox/src/main/assets/WidgetJS/` 逐字节相同。renderer、sandbox、validator 摘要依次为 `4aabfd55e7b90bf7`、`7bd958ecde00e29c`、`4353298568de0dc8`。宿主 `WidgetSandboxResources.java:56` 读取它们。只去掉示例工程或 WASM 仍会保留脚本。须核对源码、生成任务、npm 锁文件与各自通知。 |
| 组合授权 | 宿主根目录 LICENSE 是 GPLv2 文本。抽查 `AndroidUtilities.java:1–7` 声明 GPLv2 或更高版本，mtproto-engine 的 Cargo 清单也声明 GPL-2.0-or-later。静态链接的 [tinyasr 70dc7786](https://github.com/dkaraush/tinyasr/blob/70dc7786290e6481693242ab9f296b6e446576e1/Cargo.toml#L5) 声明 GPL-3.0-or-later。tgcalls 的 LICENSE 为 LGPLv3，BoringSSL、Abseil 见 Apache-2.0 条款。应核对宿主和各组件能否按 GPLv3 兼容条件组合，涵盖例外条文与更换、重链接权利。仅凭抽样不能认定所有文件都允许升级许可。 |
| 字体、图案及模型资料 | 宿主根 `build.gradle:16–28` 保留部分 JLaTeXMath 字体，同时配置忽略 `licences/`。固定子模块 `7f5bf74a` 的 LICENSE 含链接例外和字体清单，`fonts/licences/` 有 Knuth、OFL 和 dsrom 文本。应将实际用到的许可和版权放进不会被过滤的目录，再查 APK。主资产中 11 份 TTF/OTF 有 Roboto、Merriweather 等，`gram.ttf` 与 `num.otf` 的 name 表只取到家族名，未取到版权和许可信息。另须核清 `emoji.pack`（`b0a0b406cf61eb35`）及 `secureid_ocr_nn.dat`（`068ff713ea9ada7d`）的来源和授权。后者由 `jni/secureid_ocr.cpp:581` 读取。没有单独的文件级许可证据不等于确认该文件禁止使用。 |
| 语法表 | 宿主 `assets/grammars.dat` 为 635,267 字节，摘要 `45f9933f56888479`。libprisma 子模块 `94640c63` 的 `libprisma/grammars.dat` 为 634,492 字节，摘要 `a49d8280da86f5cd`。两者不一致，应记录实际生成所用版本和输入。libprisma 的 MIT 文本及生成工具可作为追溯起点。 |

## 区分模型、测试数据与编译输入

- **语音权重。** tinyasr 的 `models/` 共有 16 个跟踪文件，430,444,785 字节，Git 树为 `6992b879f98376ce1f78f949635d99f32055fe3e`。其 [README 第 64–70 行](https://github.com/dkaraush/tinyasr/blob/70dc7786290e6481693242ab9f296b6e446576e1/README.md#L64-L70) 明示 GPLv3 或以上覆盖该目录，另有语料、Silero VAD 和贡献者说明。两子模块里的 `tinylid.bin.gz` 完整 SHA-256 均为 `bdbe2aa4284e50a3e925e9d691288dfc1a5e30ae17a4239683029a191ba773c5`。这为该份权重提供许可线索，不能代替 tinylid 独立推理引擎的授权。主仓的 128 个跟踪资产里未发现这些模型文件。`DictationLid.java:63–72,152` 与 `DictationAsr.java:597–628` 有独立下载逻辑，运行时取得的版本仍须另外核对。
- **Whisper。** `jni/whisper` 固定于 `f24588a2`，引擎 LICENSE 为 MIT，`CMakeLists.txt:210–244` 将其纳入构建。子模块的十个 `models/for-tests-*.bin` 位于测试路径。`MgWhisperModel.java:26–50` 指向首次使用下载或手动导入的三个模型版本并记录摘要。测试文件存在并不能证明这些模型随 APK 发放。
- **预编译样本。** BoringSSL 的九个 `.a/.o/.lib` 匹配项都在 `util/*/testdata/`，WebRTC 的 `rtpplay.exe` 和 `autobanh.jar` 位于数据或示例目录。tinyasr 的五个 WASM 处于 `web/`。这些文件未在所查主应用构建输入中找到直接引用。宿主 [.github/fdroid/recipe-overlay.yml 第 11–40 行](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/.github/fdroid/recipe-overlay.yml#L11-L40) 另删除部分示例、QuickJS 预编译字节码和未使用模块，并忽略钻石三维渲染数据。普通 Gradle 调试构建不会自动执行该配方。删除或忽略扫描项目均不提供许可证明。
- **本地静态库。** `TMessagesProj/build.gradle:329–448` 将一批源码编译到 `jni/prebuild/lib/<ABI>/`，并跳过已存在的输出。仅凭目录名无法区分历史缓存和本轮编译产物。FFmpeg `74e43935` 的 LICENSE.md 说明默认组合为 LGPL-2.1-or-later。检查 `jni/prebuild/build_ffmpeg.sh` 未见 `--enable-gpl` 或 `--enable-nonfree`。分发前要核对实际配置、静态链接义务和所有编解码器条款。

## 本地 Maven 缓存抽查

这些坐标来自主模块的依赖声明。实际打包的版本、传递依赖、变体和裁剪结果须从目标运行时依赖树及 APK 复核。

| 本地文件 | 依据 | SHA-256 前缀 |
|---|---|---|
| MapLibre Android SDK 13.8.0 AAR | POM 的 BSD 链接指向 BSD-2-Clause。包含四个架构的 `libmaplibre.so`，上游二进制仍须核对生成版本、链接库和归属 | `d6705cb8759117e0` |
| UnifiedPush connector 3.3.6 AAR | POM 为 Apache-2.0。隐私补丁移除了另一个内置 FCM 分发器的直接依赖 | `37bbdeb4516714b8` |
| Stripe Android 2.0.2 AAR | POM 为 MIT，在线服务另有适用条件 | `1affcb48131775fa` |
| ZXing core 3.5.4 JAR | 父 POM `zxing-parent:3.5.4` 声明 Apache-2.0 | `71de5d89341b5fcf` |
| isoparser 1.0.6 JAR | 自带 Apache-2.0 文本与 NOTICE，须检查合并时是否遗失 | `3d7912f831364448` |
| NanoHTTPD 2.3.1 JAR | 自带 BSD 风格的 LICENSE.txt，与 isoparser 的同名文件内容不同，应分路径保留 | `de864c4781815714` |

直接读取上述 MapLibre AAR 的 ELF，arm64-v8a 和 x86_64 均有三个 PT_LOAD，六段均满足 16 KB 对齐。两个库摘要分别为 `89648f81fa8827cc`、`1557f7b783a3b947`。结论仅覆盖该 AAR 内这两个文件。

## 复核和对应源码

在 Fluxgram 根目录，用 Python 3.9 以上和 Git 运行。脚本不下载内容，也不调用 Gradle。第一条核对 Git 提交并输出已跟踪的子模块文件、当前主资产和部分缓存工件摘要。第二条可在取得完整应用后比对包内资产与动态库。检查里缺失的缓存坐标会保留空列表，未提供 APK 时 `apk_comparison` 为 `null`。

```bash
python3 scripts/host-licenses.py "$HOST" > host-inputs.json
python3 scripts/host-licenses.py "$HOST" --apk "$APK" > host-comparison.json
python3 scripts/audit-apk.py "$APK" --profile client --source "$HOST" > host-apk.json
```

1. 记录 Gradle 的 `afatFdArm64DebugRuntimeClasspath`、合并清单、实际原生库、安装包与证书摘要。根据最终依赖清单保留版权、完整许可证、NOTICE 和修改说明，核实资产是否真的进入 APK。
2. 解决授权缺口后，与二进制同版本提供宿主完整对应源码、确切子模块内容及其改动、Fluxgram 源码、补丁和构建安装脚本。包括需要的原生源码、JS 生成输入、依赖锁、工具版本和重链接所需材料。核对 `jni/rust-bundle/Cargo.lock` 与 `jni/twidget/rust/Cargo.lock`，本次摘要分别为 `aa3ba85fe0c46dcb` 与 `6c6957955ce43ea9`。构建示例只使用占位配置，不分发私钥、真实账号文件或应用密钥。
3. 检出脚本、摘要表与增量补丁有助于复现。若对外分发二进制，仍须按所选许可落实源码提供方式和可获取期限。独立干净环境应能复建，并核对权重来源、运行时下载与联网服务。当前未完成这一整套验证。
