# Android 宿主的语音模型与联网边界

**建议保留通话、录音和播放，把语音识别模型下载、通话补偿模型下载和云端转写分别做成用户可控选项。** 固定宿主会编入三套推理代码和部分音频模型常量。未发现把仓库中数百 MB 的转写模型复制进应用的路径。全新安装也可能查询模型清单，启用某些功能后还会下载权重。不能据此承诺安装后完全离线，或所有权重都能从训练数据复现。

本次只读复核 MercurygramCore，宿主基线 `de8f1c5249ce884b834ccd611c411c0e8afc3dbf`，含 Fluxgram 的无网页小组件补丁和重新固定的 tinylid。下文路径以宿主 `TMessagesProj/` 为根，Java 路径以 `src/main/java/` 为根。核查涵盖构建脚本、Git 对象、现有 arm64 归档和 Java/JNI 加载代码。未运行构建、模型、网络请求或真实账号测试。检查时未在该宿主的 `TMessagesProj_App/build/outputs` 取得最终 APK，以下结论不替代最终签名包核验。

## 哪些内容进入构建

| 组件和用途 | 实际接入 | 权重和许可证据 |
|---|---|---|
| tinyasr `70dc7786`，听写、语音消息转写、实时字幕 | `build.gradle:311,347–348`、`jni/rust-bundle/Cargo.toml:19` 和 `src/lib.rs:7` 启用 Rust C API。经 `jni/prebuild/build_rust_bundle.sh:35–45,188–189`、`jni/CMakeLists.txt:162–164,269–271,333–354` 从 `libtgrust_core.a` 链入 `libtmessages.49.so`。桥接 `jni/tinyasr_jni.c:100–109` 接受文件路径。 | 固定版 `models/` 有 16 个压缩文件共 430,444,785 字节，含 13 个语言包、Silero VAD、tinypar 和 tinylid。Git 树为 `6992b879f98376ce1f78f949635d99f32055fe3e`。没有发现 Gradle 复制或 Rust 源码内嵌这些文件。`Cargo.toml:5`、`README.md:64–73` 明确将库和该目录文件列为 GPL-3.0-or-later，另列 YODAS v3 的 CC BY 3.0 来源、Silero VAD 的 MIT 和乌兹别克语合作方。重发模型需保留上游声明并核实归属和可修改来源。 |
| tinylid `64739ceb`，自动识别语言 | `build.gradle:282–290` 检查单独固定的许可版。`jni/rust-bundle/Cargo.toml:20`、`src/lib.rs:8`、`jni/tinylid_jni.c:6–12` 通过同一 Rust 库接收 Java 传入的字节。 | `Cargo.toml:6` 和 LICENSE 指向 GPL-3.0-or-later。独立仓库的 `tinylid.bin.gz` 与 tinyasr 的 `models/tinylid.bin.gz` 同为 3,873,157 字节，Git 对象均为 `bd9fb15e1a00b41bc23e5e8994e2f63b3ab2c83a`。这可佐证固定文件的许可。运行期下载版本另核。原始 gitlink `5fea3f09` 的许可差异见 [版本核对](upstream-licensing-options.md)。 |
| whisper.cpp `f24588a2`，Mercurygram 可选本地转写 | `jni/CMakeLists.txt:209–245,265,354` 关闭测试、示例和服务器，静态链接引擎。`jni/whisper_jni.cpp:105–115,199–202` 打开外部模型路径和可选 VAD 路径。 | `jni/whisper/LICENSE` 是 ggml 作者的 MIT 声明。仓库内十个 `models/for-tests-*.bin` 合计 6,109,697 字节。未找到打包路径，实际加载名也不同。引擎许可及测试件不证明在线镜像中每个权重的授权。 |
| RNNoise，通话降噪和人声活动检测 | `jni/voip/CMakeLists.txt:36–45,128–133` 编译 `voip/rnnoise/src/rnn_data.c`、`third_party/rnnoise/src/rnn_vad_weights.cc` 两组数组。`jni/CMakeLists.txt:333–337` 以 whole-archive 链接 rnnoise，并链接供 WebRTC 使用的 tgcalls_tp。 | 两处目录的 COPYING 均为 BSD 三条款，需随二进制交付版权、条款和免责声明。`third_party/rnnoise/README.chromium` 记录来源和修改。常量源码可重新编译，首个文件标明由 Keras 生成，未找到匹配的训练快照和完整复训练证据。 |
| Opus `22244de5`，编码分析、通话丢包补偿 | `build.gradle:342`、`jni/CMakeLists.txt:110–111,350` 接入 `libopus.a`。普通浮点分析含 `third_party/xiph/opus/opus_sources.mk:17` 的 `src/mlp_data.c`，可见 Keras 生成的三层常量。DRED 另有构建期数据和运行期权重。 | Opus 的 COPYING 为 BSD 三条款并有专利说明。固定版的源码常量可重编，训练过程与另行下载的数据包许可需分开核查。详见下文。 |

`src/main/assets/models/` 里有星形、硬币、钻石等渲染数据，不能把所有 `.bin` 都算成语音权重。反过来，只按 APK 的文件扩展名排查会漏掉编入原生库的常量。检查的听写和转写路径均由宿主引擎实现，未见调用 Android 系统 `SpeechRecognizer` 创建识别器。

## 哪些操作会联网

### Telegram 语音清单和识别模型

以下文件均位于 `org/telegram/ui/Dictation/`，另标路径的除外。

- `DictationAsr.java:393–420` 依据账号的 `speechToTextAllowed()` 和可用模型控制入口。`DictationModels.java:66–74,116–127,140–169,180–195` 读取全局缓存，按生产账号和引擎版本请求 `messages.getTranscriptionModels`。可用性查询就能触发清单请求，通常一天刷新一次，空列表有较短重查周期，构建版本变更或打开设置也可重查。该路径与聊天逐项授权分开。
- `DictationModels.java:250–310,323–358` 通过 FileLoader 获取 Telegram Document，识别 gzip、写临时文件、改名并记录文档 ID。该层未见与固定开源版本比对的逐文件摘要或许可证映射。文档 ID 用于判断更新，无法证明下发版本与 Git 中的内容一致。`org/telegram/messenger/FileRefController.java:664` 还有刷新模型引用的路径。
- `DictationAsr.java:35–36,124,503–504,963–1014,1051–1126,1169` 在应用文件目录的 `tinyasr/` 使用语言包 `*.tzf`、`silero_vad.onnx` 和分段用的 `tinypar.tpar`。缺失模型通常受当前网络自动下载设置控制，后台替换已有模型通常要求 Wi-Fi 和允许自动下载。显式请求可例外，见 `DictationController.java:552` 和 `DictationRecognizer.java:209–253`。字幕、录音实时文本和故事字幕也依赖这些模型，见 `LiveCaptions.java:61`、`../VoiceLive/VoiceLiveController.java:955` 和 `../Stories/recorder/StoryCaptions.java:227–256`。
- `org/telegram/messenger/ApplicationLoader.java:295` 调用 `DictationLid.ensureOnStartup`。`DictationLid.java:50,63–91,155–169` 要求此前手动下载过语言包才走该启动路径，满足条件时可在自动下载关闭后检查或更新 `files/tinylid.bin`。不能只靠隐藏设置按钮关闭联网。

### Mercurygram Whisper 和云端转写

- `org/telegram/messenger/SharedConfig.java:1135–1137` 的新安装默认关闭 Whisper，默认档位 tiny，默认打开 VAD。`it/belloworld/mercurygram/transcribe/MgWhisperTranscriber.java:92–93` 同时检查开关、选中模型和设备支持。
- 同目录 `MgWhisperModel.java:37–83,121–136,199–226,242–309,397–409` 从 [Mercurygram 的 whisper-models 发布目录](https://github.com/Mercurygram/Mercurygram/releases/download/whisper-models/) 下载 `ggml-tiny-q8_0.bin`、`ggml-base-q8_0.bin`、`ggml-small-q5_1.bin` 中选定的一款，标注约 43.5、81.8、190.1 MB。成功后会尝试补下 `ggml-silero-v6.2.0.bin`，约 885 KB。四项均给出非空 SHA-256 并在落盘前核对。代码注释称前三项来自 ggerganov/whisper.cpp、采用 MIT。未取得独立镜像授权清单、对应转换版本或原始权重，摘要只能验证内容身份。
- 设置页 `it/belloworld/mercurygram/ui/MercurygramTranscriptionSettingsActivity.java:150–151,180,236` 还允许手动导入。`MgWhisperModel.java:335–378` 的导入路径检查文件大小下限，未与下载摘要比对。`MgWhisperTranscriber.java:191–205` 在 VAD 启用且缺失时会后台补下，手动导入后首次使用也可能联网。若禁用网络补下，JNI 已支持无 VAD 的转写，静音片段的误识别风险会上升。
- `org/telegram/ui/Components/TranscribeButton.java:706–742,956–968` 优先走满足条件的 tinyasr。秘密聊天无法本地处理时直接失败。其他对话若走到下一分支且 Whisper 可用则用 Whisper，否则可发 `messages.transcribeAudio`，参数为会话及消息 ID。关闭两个本地引擎仍需单独控制云端分支。`DictationAi.java:105–126` 的润色等操作还会向 `messages.composeMessageWithAI` 提交文本，应单独提示和授权。

## 通话补偿有两份不同的输入

1. **构建期。** `jni/prebuild/build_opus.sh:96,116–156` 读取 Opus `autogen.sh` 指定的 SHA-256，从 Xiph 获取 `opus_data-<摘要>.tar.gz`，首次下载校验后取生成的 C/H。检查了同基线 Mercurygram 工作树已缓存的 134,674,421 字节压缩包，实际 SHA-256 为 `a5177ec6fb7d15058e99e57029746100121f68e4890b1467d4094aa336b6013e`，与上游指定值一致。解压目录含 `dnn/models/rdovae_aug3b26d_d4096.pth` 等检查点和导出数组，未见独立的模型许可文件。Opus 树有生成代码和 BSD 软件说明。现有证据可固定编译输入，无法独立证明归档中所有权重的再分发条件或从训练集复现。
2. **编译结果。** `USE_WEIGHTS_FILE` 将主要 DRED 神经权重外置。只读检查现有 arm64 `libopus.a`，SHA-256 为 `eec9542677b345ef71abcc209279187c52e263d5a5f628cd0eb611f91a9cc666`，与 [共享媒体归档记录](validation/shared-media-arm64.sha256) 一致。用 `llvm-nm -A -S --defined-only` 看到 `mlp_data.c.o` 内的层常量，DRED 编解码器的模型数据对象只列出初始化函数，`dred_rdovae_stats_data.c.o` 仍定义 4 组各 400 字节和 4 组各 800 字节统计表，共 4,800 字节。见 Opus `dnn/dred_decoder.c:102–120` 和 `dnn/dred_encoder.c:336`。这些是静态归档证据，最终链接保留情况需结合链接映射复核。
3. **运行期。** `org/telegram/messenger/voip/VoIPService.java:831–832` 预取，`OpusDred.java:41–45,88–125,186–210,234–255,274–327` 在未被配置关闭且本地缺失时通过 `messages.getVoipModels` 和 FileLoader 下载 1,998,208 字节权重，校验 SHA-256 `f4aed08a74ad36089194989e17514f0d9cd17ecde4d5c866470ea764387a84c8`。已验证缓存有长度和修改时间快速路径。上游 `dnn/write_lpcnet_weights.c:79–95` 提供生成 `weights_blob.bin` 的工具，本轮未执行，未证明输出与 Telegram 文件相同。没有权重时现有路径允许继续进行普通通话。

## 发布取舍和验收

| 目标 | 最小处理与代价 |
|---|---|
| 保留免费聊天和通话，先控制模型来源 | 将语音清单、模型下载和云端转写分别设为显式选择。未获许可前不镜像权重。阻止清单、FileLoader 引用刷新、启动预取、Whisper 主下载和 VAD 补下。保留已核准的用户本地导入时，清楚显示模型来源和校验状态。没有可用模型时提示原因并停止，避免改走云端。听写、实时字幕和转写会部分不可用。 |
| 暂停通话模型下载 | 复用 `OpusDred.isKilled` 的现成关闭分支，私聊返回空路径、群聊采用 `GroupSettings.NONE`，核对等待回调能立即继续。弱网下的丢包恢复能力可能降低。此举仍保留构建期统计表。 |
| 严格排除未核清的 Xiph 外部输入 | 在独立变体关闭 DRED 和 Deep PLC、去除对应源码列表和压缩包下载，并同步处理 tgcalls 对这些 API 的引用。清空该变体的旧归档缓存后重建。录音、回放、普通通话和群组通话均需回归。保留有源码和版权文本的通用 MLP 与 RNNoise 时，明确披露训练复现的限制。 |
| 允许公开分发新增模型 | 逐文件记录原作者、授权文本、版本、摘要、获取和转换步骤、可修改来源及第三方归属。将 Telegram 实际下发物与获许可的固定文件分别按压缩及解压内容核对。验证 DRED 生成物摘要后再评价可重建性。代码可重编、权重可重取和训练可复现应分项声明。 |

最终包应核对 ZIP 和所有 ABI 的链接输入，检索上述文件名及改名后的已知内容，另做无账号模拟测试。重点覆盖全新启动、曾手动下载后关闭自动下载再启动、导入 Whisper 后首次转写、无可用模型、秘密聊天、通话权重缺失和群聊等待超时。用模拟请求记录证明禁用时没有模型请求、没有云端转写或润色请求，同时验证文字聊天、录音与播放可用。本轮没有执行这些运行期测试。
