# Fluxgram 0.4.1 构建与验收

核对日期为 2026 年 12 月 27 日。使用合成消息、公开测试样本或测试替身。未登录 Telegram，未向他人发信，未向模型上传会话，未上架。

## 选择版本

| 目标 | 已验证 | 范围限制 |
|---|---|---|
| [离线工作台](offline-guide.md) | `org.fluxgram.preview`，Android 6+。137 个本地类，零申请权限。v1/v2/v3 验签、ZIP 对齐和[源码重编](validation/rebuilt.txt)通过 | 虚构账号与本机导出文件。无在线功能 |
| [TDLib ARM64 验证版](td-guide.md) | `org.fluxgram.mobile`，Android 7+。214 个类，仅联网权限。[签名与 ABI](validation/td-audit.json)、[40 项包内核对](validation/td-verify.json)和[主机原生调用](validation/td-jni.txt)通过 | 单账号文字阅读实验。未实测收码和在线读取。打开聊天可能推进已读进度。没有在线发送 |
| [原生宿主](host-ui-review.md) | 官方 Android 与 Mercurygram 精简宿主的 [Java 任务](validation/host-java.txt)通过。保留原有首页、聊天页、账号切换和编辑器，入口在设置页 | 使用无效 API ID 0 和空哈希。仅供内部验证。原生功能来自上游，未用在线账号实测 |

## 离线版升级与文件

- 在 AOSP Android 7.1.1 x86 模拟器上安装 0.3.0，在工作和个人示例账号各保存一份待审批草稿，分别修改聊天权限，并给个人账号新增一条待办。直接覆盖到 [0.4.0](validation/upgrade.txt) 后强停、重启并旋转，再从原安装连续覆盖到 [0.4.1](validation/upgrade-041.txt)。两次升级均未清数据，应用 UID 保持 10063，两份草稿分别归属原账号。0.3.0 记录了安装文件散列和启动版本号。升级后核对 0.4.0 及 0.4.1 设备上的实际安装包与交付 APK。
- 导入记录只保存在内存，升级或重启后不会自动重开，临时待办和授权不随导出文件保存。已用真实系统文件选择器从 Download 目录重新打开同一个 [sample.json](../examples/sample.json)，检查两个会话、关闭后待审批状态和文件 SHA-256。见 [0.4.0 两次选择](validation/system-picker.txt)和 [0.4.1 重导](validation/system-picker-041.txt)。
- [签名与散列](validation/offline.txt) · [包内核对](validation/offline-audit.json) · [物料清单](validation/Fluxgram-offline.cdx.json)。从源码 ZIP 解压重建，10 个 APK 条目中仅签名文件不同。最后同步打包脚本中 TDLib 专用的文件清单，逐项比对了 84 个条目，离线构建输入不变。

## 回归与原生库

- [408 项核心断言](validation/core-tests.txt)涉及排序、授权、账号归属、待办、草稿期限和批量操作。[178 项模拟宿主检查](validation/host-tests.txt)涉及账号切换、会话过滤、事件订阅和合并刷新。
- Android 14 Robolectric 原生图形模式通过 [75 项工作台测试](validation/android-tests.txt)和 [45 项移动端测试](validation/mobile-tests.txt)。本版在导入过程中阻止新开草稿，避免输入被关闭。TDLib 首次加载时重新读取已改名的聊天，已删除或被限制的条目继续隐藏。
- TDLib 1.8.66 和 BoringSSL [固定源码还原](validation/td-source-check.txt)分别核对 1,662 和 8,716 个跟踪文件。独立重编[应用层](validation/td-rebuilt.txt)时复用了同一份原生库，18 个 ZIP 条目里只有签名文件变化。没有声称原生库已独立重编两次。[CycloneDX 清单](validation/Fluxgram-td.cdx.json)包含 APK、原生库和 9 项来源。
- 主机 ARM64 模拟器通过三次同步调用核对版本、提交号和表情后两字加粗的 UTF-16 范围。主机模拟的 API 23 运行环境比应用最低 API 24 低，缺少两个未走到的写入符号。[API 24 的静态兼容检查](validation/td-api24.json)确认这两个符号均由 `libc.so` 的 `LIBC_N` 导出，189 个必需导入均能解析，另列出 3 个可选弱引用。该测试未验证数据库写入或联网功能。
- 实体设备、硬件密钥、安全输入、账号切换、推送和媒体通话仍需[真机验收](acceptance.md)。

## Android 10 ARM64 模拟器

使用 Android Emulator 34.2.16、AOSP API 29 ARM64 独立空白镜像、单核软件模拟、2 GB 内存和 SwiftShader。为处理这台机器的输入设备兼容问题，使用 QEMU 虚拟键盘，启动准备期间在调试镜像的临时文件系统中创建了空的 `/dev/input` 目录，随后恢复普通 shell。正式安装和测试没有改写系统镜像。安装应用之前系统就发生过一次重启。设备性能和系统稳定性均不能代表实体手机。测前开启飞行模式，停用 Wi-Fi 和移动数据，检查默认网络及 IPv4、IPv6 测试地址均无可用路由。

- [TDLib 六步界面记录](validation/td-journey.txt)核对设备上安装的 APK 哈希后，从桌面入口启动，点击本机检查，读出 1.8.66 且未建立会话，进入示例收件箱，简报纳入 9 个聊天，逐级返回到收件箱、欢迎页。使用独立签名匹配的测试包 [arm-journey](../scripts/arm-journey)，旧系统不支持增量安装测试包，自动回退到流式安装后成功。
- [完整客户端安装记录](validation/host/device-install.txt)确认设备上的 APK 与留存构建字节相同，包管理器解析到默认桌面入口 `DefaultIcon`。两次启动分别等了 17.415 秒、24.724 秒后超时。第一次窗口无焦点，观察到系统服务重启。复测前切换模拟器临时媒体编解码选项，重新确认飞行模式和 APK 哈希。系统还出现独立的存储服务异常。第二次启动后，进程存在，聚焦应用指向目标，但 `mCurrentFocus=null`，两次观察均为[空白窗口](validation/host/device-start-blank.png)。随后 Android 把入口标记为已恢复，窗口仍只有系统启动占位页。看门狗记录输入服务阻塞并终止系统进程，事后网络状态无法再次读取。截取的崩溃记录未识别到宿主自身的致命异常。[日志摘录](validation/host/device-start.txt)不足以将超时归因于宿主或系统的某一方。**完整客户端首启未通过验收**，须在稳定 ARM64 环境重测欢迎页及后续页面。
- [独立设备 JNI 补测](validation/td-device-jni.txt)在核对验证端和测试包哈希后，遇到 Android 活动管理服务不可用，未得到断言结果。版本按钮的 1.8.66 读数来自前面已通过的 UI 流程。提交号与带表情文字的格式目前只在主机模拟中通过。

### 如何复核验证端

用 [TDLib 版的构建步骤](td-guide.md)生成自己的测试签名 APK，保留同一工程的本地签名密钥。下列示例只用于空白、已开启飞行模式且无可用网络的 ARM64 模拟器。将 `serial` 换成该设备的实际编号。若设备上已有同包名应用，先另建空白模拟器。脚本会核对签名与设备上的 APK 哈希，不会替换已安装的测试组件。

```bash
set -e
serial=emulator-5584
app=build/Fluxgram-TDLib-arm64.apk
digest=$(sha256sum "$app" | cut -c1-64)
adb -s "$serial" install --streaming "$app"
scripts/arm-journey/check.sh build
scripts/arm-journey/check.sh run "$serial" "$digest"
scripts/td-device/check.sh build
scripts/td-device/check.sh run "$serial" "$digest"
```

第一组检查会打开应用并操作示例界面。第二组单独检查原生库的版本、提交和带表情文本的加粗范围。复核时分别查看两个脚本的退出状态和输出，不能以安装成功代替测试通过。

## 完整 ARM64 调试包

已在 Mercurygram 固定提交上构建 `org.fluxgram.client.beta`，上游版本 13.4.6.0.3，目标 SDK 36，最低 API 24。内部产物为 `build/candidate/Fluxgram-arm64-debug.apk`，76,892,737 字节，SHA-256 为 `a42c2b64b04be77b347be0420f89b12cbe5c00a1572edf0801726a945623ce26`。仅供本地工程验证。没有向公开渠道分发。

Gradle 的 [assemble 记录](validation/host/assemble.txt)显示 27 分 11 秒构建成功，最外层命令会话却返回了状态 1，没有报告失败任务。独立验签和逐项复核后，离线增量执行同一构建任务用时 42 秒，Gradle 和命令会话均返回 0，最终 APK 与首次留存副本逐字节相同。报告中的绝对工作目录已改为相对标识。

| 检查内容 | 本次结果 |
|---|---|
| [清单和代码](validation/host/client-audit.json) | v2/v3 验签、ZIP 对齐通过。25 个 DEX，共 54,591 个类，含 129 个 Fluxgram 类。声明 69 项权限，具体列表见报告。所查 GMS、Firebase、ML Kit 和内嵌 FCM 分发器的类名前缀均未命中。仍含 Stripe、MapLibre、UnifiedPush。没有测量实际运行流量 |
| [原生库](validation/host/linked.json)与[最低版本接口](validation/host/host-api24.json) | 仅含 ARM64 的 libtmessages.49.so 和 libmaplibre.so。两个 ELF 的加载段均符合 16 KB 对齐，分别有 381 与 364 个必需动态导入，和 API 24 存根比对均能解析。原生主库的可加载节与编译产物匹配 |
| [启动和小组件](validation/host/nowidget.json) | 默认入口 DefaultIcon 指向原生 LaunchActivity，ChatActivity 和 FluxgramActivity 都在。保留 Android 桌面小组件。HTML 小组件的 343 个适配类仍存在，检查 2,042 个方法未发现相关原生方法。主库 304,885 个符号未发现所查旧实现 |
| [资源](validation/host/final-assets.json)、[声明](validation/host/notices.json)和[许可库存](validation/host/licenses.json) | 597 个文件与输入相同，4 个未装入的文件正是 WidgetSandbox 的三个脚本和一份清单。24 份第三方声明均与候选输入匹配。仍需复核各项分发许可 |
| [最终依赖](validation/host/runtime-proof.json)和[媒体模块](validation/host/media.json) | 102 个外部坐标中有 94 个对应实际选中的文件，另 8 个没有直接制品。确认打入 OpenGL 版 MapLibre，未声明 Vulkan 特性。339 份 MP4 Java 源文件编译出的 431 个类均在 DEX 中 |

## 原生宿主与开源范围

- 三套补丁均用固定提交独立应用、逐文件比较并反向还原。官方 26 个文件，Mercurygram 原版 48 个文件，去掉网页小组件的候选 114 个文件，见[补丁验证](validation/patch-roundtrip.txt)。[官方](validation/Telegram-api.txt)及[候选](validation/MercurygramCore-api.txt)另有接口检查。
- [精简 Rust 静态库](validation/core-static.json)核对 10,994 个符号，并[追踪构建依赖](validation/rust/summary.json)至 142 项 ARM64 与 67 项构建机输入，两组有重合。MP4 替代模块的[四份样本](validation/mp4-host-roundtrip.txt)重写后与对照输出逐字节相同，均可解码。
- 已整理[24 份宿主声明](validation/notice-inputs.json)，含[新增来源说明](../third_party/host-notices/Supplement.md)。[公开分发前的逐项缺口](release-gaps.md)列出需要补齐的文件、授权或重编证据。[初始许可调查](host-licenses.md)中的旧版 tinylid 和网页小组件已在精简候选中分别升级或移除。模型、钱包合约与资源、部分字体和表情的授权或对应源码仍存在缺口。正式分发还要核对品牌、地图署名、签名和完整对应源码。
- 复核 Rust 本地 TON 差异时，另从 https://static.crates.io/crates/ton/ton-0.1.3.crate 获取参考压缩包，以 `python3 docs/validation/rust/verify_sources.py "$HOST/TMessagesProj/jni" "$CARGO_HOME" /path/to/ton-0.1.3.crate` 比较。脚本先核对固定摘要，结果为 66 个相同、61 个修改、3 个新增。参考包只用于比较。

### 官方工程复现

使用 JDK 21 和 Android SDK 36。主工程 Java 源码级别为 17，Android NDK 为 27.2.12479018，SDK 的 CMake 为 3.22.1。首次默认配置时，Media3 的 `lib-effect-ndk` 未固定 NDK，Gradle 请求本机缺少的 28.2.13676358 并遇到安装许可提示。未代用户接受协议。改用 [Gradle 初始化脚本](../scripts/media-ndk.gradle)让该模块与主工程使用同一已安装版本，无需重写上游 Gradle。第一次成功编译用时 16 分 3 秒，本版对照工程增量编译用时 1 分 34 秒。

```bash
# 在已经应用官方对照补丁的 checkout 内，FLUXGRAM 为本项目的绝对路径
./gradlew --console=plain --max-workers=3 --no-parallel \
  -Dorg.gradle.jvmargs="-Xmx6g -XX:MaxMetaspaceSize=1536m -XX:ActiveProcessorCount=4" \
  -Pkotlin.compiler.execution.strategy=in-process \
  -I "$FLUXGRAM/scripts/media-ndk.gradle" \
  :TMessagesProj:compileDebugJavaWithJavac --info
```

### 开源候选复现

参考 [ARM64 构建前检查](native-build.md)。`13.4.6.0.3` 为上游预发行 CI 所用版本参数。本次检出为同基础版本的开发提交，和该预发行标签并不相同。已核对 27 个 JNI 子模块对应提交，配置时只使用无效占位 ID 0 和空哈希，未打包任何认证材料。Meson 1.9.0、gperf 3.2.1、libuv 1.50.0 已在工作区单独准备。没有将工作区 SDK、测试密钥、上游预编译程序或 API 配置带入源码包。

发行前需自行注册应用、完成独立签名、传递依赖审计、无 GMS 真机验收及开源许可核对。两个原始宿主均保留各自版权和许可。当前交付的源码包包含离线 APK 的项目源码和构建工具脚本，以及固定上游的接入代码和完整补丁。正式分发宿主 APK 时还需提供该版本实际使用的上游完整对应源码。
