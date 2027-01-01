# Mercurygram ARM64 构建前检查

检查对象是 [de8f1c52](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf)。以下指令供已应用 Fluxgram 的检出使用。版本参数模拟上游预发行任务，不能用于证明该提交就是标签对应的源码。构建结果见[主记录](status.md)。

| 核对项 | 复核结果 |
|---|---|
| 构建任务 | [beta.yml](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/.github/workflows/beta.yml#L147-L151) 的 arm64-v8a 调试任务是 `assembleAfatFdArm64Debug`。 [TMessagesProj/build.gradle](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/build.gradle#L374-L394) 提供单独的 ARM64 静态库编译任务。只选一个 ABI 可减少磁盘占用。 |
| Java 与 Android 工具 | [上游 CI](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/.github/actions/build-mg/action.yml#L67-L91) 用 Temurin 17。首次核对的工作区为 JDK 21，已有 SDK 36、Build Tools 36.0.0、NDK 27.2.12479018。SDK CMake 3.22.1 目录含可执行的 CMake 与 Ninja。 |
| 宿主机工具 | CI 安装 gperf、meson、libuv1-dev、nasm 和 cmake。首次检查时前四个缺失，系统也没安装 CMake 包。[common.sh](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/jni/prebuild/common.sh#L147-L175) 会回退到 SDK 的 CMake 和 Ninja。dav1d 对所有架构都要求 Meson。OpenH264 和 dav1d 的 NASM 要求针对 x86 系列。 |
| 源码与 Rust | 首次检查时 `git submodule status -- TMessagesProj/jni` 的 27 个子模块全部位于目标提交。主工程的 Gradle 任务通过 `jni/setup_rust.sh` 初始化独立 Rust 环境，Rust 版本由各 `rust-toolchain.toml` 固定为 1.99.1 和 1.96.1。冷构建还需要访问 Rust 下载和依赖源。 |

在 Mercurygram 根目录执行。将 `FLUXGRAM` 设为本项目路径。完整构建需要自行管理的 API 身份和签名配置，调试变体同样引用签名文件。切勿把这些文件放进对外源码包。

```bash
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export JOBS=2
export PATH="$ANDROID_HOME/cmake/3.22.1/bin:$PATH"
git submodule status -- TMessagesProj/jni
command -v meson cmake ninja gperf
args=(-I "$FLUXGRAM/scripts/media-ndk.gradle" -PMG_BUILD_TAG=13.4.6.0.3 --max-workers=2 --no-daemon)
./gradlew "${args[@]}" :TMessagesProj_App:tasks --all
./gradlew "${args[@]}" :TMessagesProj:compileDebugJavaWithJavac
./gradlew "${args[@]}" :TMessagesProj:buildNativeLibsArm64
./gradlew "${args[@]}" :TMessagesProj_App:assembleAfatFdArm64Debug
```

基础编译与原生库验证均不能替代 APK 验收。得到独立安装包后，按 [APK 检查说明](apk-audit.md) 复核签名、清单、DEX、打包的动态库及逐段 ELF 对齐，再在真机验证安装和启动。

核验原生链接时，若有多个同名构建图，请向 `scripts/verify-native.py` 传入 `--ninja` 指定本次文件，含空格的路径请加引号。核验器只列出目标命令，不执行链接。它要求主库与 Rust 静态库同时出现在最终命令的同一步中。只出现在前置步骤、目标有歧义或参数无法解析时，先核对构建图。此检查不展开响应文件，仍须核对未剥离库与包内的实际 ELF 内容。

核验器按 [Ninja 的 commands 工具](https://ninja-build.org/manual.html#_extra_tools)输出，核对本项目使用的简单命令与 CMake 的 `&&` 链。允许前置环境赋值、引号路径和标准重定向。[Clang 参数](https://clang.llvm.org/docs/ClangCommandLineReference.html)中包含路径的选项值与重定向目标不会计为独立输入。主库须有唯一、直接的[输出参数](https://sourceware.org/binutils/docs/ld/Options.html)。遇到条件分支、管道、间接输出或需要展开的表达式，请导出显式命令再核对。命令列表不能证明实际链接已执行。

本项目的 Android NDK 将 `-openmp` 解释为输出文件 `penmp`。需要 OpenMP 时核对 `-fopenmp` 拼写。可用当前工具链的 `clang -###` 预览驱动参数，避免直接运行构建图中的命令。

临时 Rust 源目录尚未生成时可以检查原始输入。若目录存在，锁文件和两份清单都须可读。无法判断目录状态时会中止，需检查权限或重新生成暂存目录。

## 原生宿主的编译与验包工具

先设置 `ANDROID_HOME`，在本项目目录运行 `python3 -IB scripts/android_tools.py --candidate`。这一步只检查工具，不会启动构建。宿主固定使用 Android 36 和 Build Tools 36.0.0，预检会查找 `android.jar`、`aapt2`、`aidl`、`d8`。验包使用同一目录的 `aapt`、`apksigner` 和 `zipalign`，独立验包优先选 36.0.0，缺少整套工具时再试 35.0.0。可用 `BUILD_TOOLS` 明确指定已安装的验包版本，指定版本不完整时会停止。该变量不改变宿主编译版本。

## 本地候选版构建脚本

完成上述 SDK 准备、在宿主根目录私下提供 API_KEYS 并应用精简版（`core`，不含控件）补丁后，也可以使用 [build-candidate.sh](../scripts/build-candidate.sh)。该脚本只负责调试构建，不收集凭据、不发布或安装应用。调试签名由 Android Gradle 插件在本机管理。

正式包在同样的命令前设置 `ILLGRAM_DEVICE_TEST=1 ILLUGRAM_RELEASE=1`，安装标识为 `org.illugram.client`，不带测试标记。构建完成后用 [release-sign.py](../scripts/release-sign.py) 换成自己的正式签名，脚本会确认除签名外没有文件变化。不设置时产出独立的 `.beta` 测试包，两种包可以同时安装。

使用[本人申请的 Telegram 应用身份](https://core.telegram.org/api/obtaining_api_id)。精简版第十三层只接受宿主根目录的独立本地配置或本机填写工具创建的专用关联。首行为 APP_ID，正整数，不带前导零。次行为 APP_HASH，32 位十六进制。每行使用等号连接名称和值，不加引号，使用 LF 换行。不要把配置、签名材料或测试包放进提交。旧的根目录示例关联会被拒绝。检查表仅覆盖已列明的示例，不能证明身份归属或保证登录成功。

第十四层 `login-progress` 管理登录等待、停止等待和过期回调。使用 `scripts/verify-login.py` 对照同一 APK 与宿主资源，检查中文提示、名称和系统图标。等待页的实际交互另行验证。

第十五层 `transport-privacy` 关闭应用备份和明文 HTTP，移除旧地图服务声明。普通调试、设备测试、独立版和商店版须各自核对合并清单、网络规则及数据提取规则。之后对最终 APK 运行 `scripts/audit-apk.py`，核对实际引用的资源。

第十六层 `login-recovery` 保留验证码页原生动画，进度与取消使用同一请求状态。验收时应覆盖停止后重新提交、手动重发、切页和回到同一页时旧结果失效、邮箱计时器清理、找回密码失败后重试。只用本地合成事件即可核对这些方法，真实收码和服务端返回还需单独验证。

第十七层 `map-permission` 清除旧版地图权限的声明和请求。设备测试清单与原生宿主的两份高优先级清单均要移除 `MAPS_RECEIVE`。合并清单和编译后清单须分别核对。

第十八层 `https-defaults` 为普通消息中的无协议网址和授权域名补全 HTTPS，保留显式协议与 TON 站点。商家地址的 Google 地图入口也使用 HTTPS，华为的地图应用入口保持原样。没有为本机地址添加明文例外。

第十九层 `app-labels` 统一设置标题、文件夹标签、版本及应用名。按资源编号或名称取值，五个品牌键均使用内置文案。其余翻译仍接受用户的语言包，保留同步标记、网关、协议和上游归属。简体中文补充 13 条，需先选用中文语言包。俄语、乌克兰语补充版本行。只在本地核对过语言资源，未上传或修改任何外部语言包。

第二十层 `device-rows` 只调整客户端设备列表和隐私设置的本地显示。首次加载前用应用名作为占位，加载失败后移除占位，刷新失败保留已取得的记录。设置页只缓存已知数量。回调统一在界面更新后通知一次，未添加请求、登录或设备操作。

第二十三层 `download-speed` 让所有账号使用同一档下载并发。连接数由 2 条改为 8 条，在途数据上限由 2 MB 改为 16 MB。Java 与原生网络层必须同时修改。服务器返回限速等待时仍按要求等待，不绕过服务器限制，也不改动会员状态。

第二十四层 `http-external` 把普通 http 网页交给系统浏览器。应用内仍禁止明文网络，小程序和 TON 站点的处理不变。

第二十五层 `http-fallback` 只在网页主框架尝试外开，统一协议大小写。系统浏览器启动失败后继续原有处理，保留应用内明文禁令。可在项目目录运行 `python3 -B -m unittest discover -s scripts/tests -p test_http_external.py`，需要本地固定版本宿主与 JDK 17 或更高版本。

第二十六层 `download-followup` 修复暂停恢复和取消收尾，分开统计普通请求与取消请求，并在重连时遵守服务端等待时间。离线测试 `test_download_queues.py` 还需支持 C++17 的 `c++` 编译器。16 MiB 的额度按账号实例、数据中心、大小文件组分别计算，进程总内存可能更高。

第二十七层 `login-followup` 补齐设置邮箱时的请求取消与迟到回调检查，恢复回到前台时的等待提示，并区分注册限制和网络故障。验包时从两份登录文案补丁或已更新的宿主核对 21 条提示。

权限界面的补丁单独维护。只在显式指定 `--update-overlay` 时升级已核对的旧权限页面与权限辅助类。这三份文件若有其他手动改动，安装会停止。普通扩展副本会被显式更新替换，请使用独立工作副本，避免同时编辑。无权读取通讯录时仍可使用已有联系人。拒绝后不会自动跳转系统设置。

独立版的主图标与五个别名统一使用 illgram 的普通及圆形资源。独立版会优先选择同名依赖，缺少时选用依赖库的 release 变体。精简版不引入引用上游示例签名的独立测试应用。主客户端的调试签名和正式签名继续分开。对外发布前仍须核验[自有签名](https://developer.android.com/studio/publish/app-signing)、对应源码和每项素材许可。

可按上面的 Gradle 环境分别核对 `:TMessagesProj:generateDebugBuildConfig`、`:TMessagesProj_App:processAfatFdArm64DebugMainManifest` 和 `:TMessagesProj_App:processAfatStandaloneMainManifest`。检查真机测试变体须加入 `-I "$FLUXGRAM/scripts/device-test.gradle"`。普通调试配置允许上游内部调试开关，不能拿来直接安装。只检查生成配置、合并清单时不需要生成 APK。

```bash
BUILD_TOOLS=36.0.0 "$FLUXGRAM/scripts/build-candidate.sh" /path/to/patched/Mercurygram
```

默认写入本项目的 `build/candidate/`，只接受新目录或空目录。已有内容（包括隐藏文件）会保留，脚本停止。再次构建时在命令前加 `FLUX_CANDIDATE_RUN=run02`，输出改到 `build/candidate-run02/`。每轮换一个名称，以英文字母或数字开头，可包含点、下划线和短横线。

脚本先核对固定宿主、隐私补丁和接口，再请求 Gradle 解析 ARM64 运行依赖、装配 APK，最后检查客户端包名、入口、签名、主清单、内置供应商 SDK 标记及 ELF。[归档步骤](../scripts/finalize-candidate.py)将本轮包复制到 `.incomplete`，与包含许可清单在内的八份报告逐一核对 APK 的 SHA-256，并检查包内许可复核标记。完成归档后若临时硬链接清理失败，工具会显示警告，已完成的归档仍然有效。全部通过才在同目录创建 `Fluxgram-arm64-debug.apk`，文件系统须支持硬链接。失败时保留现场，只验收本次成功退出并打印摘要所对应目录中的包和报告。调试变体预期包名为 `org.fluxgram.client.beta`，正式包基础标识为 `org.fluxgram.client`。端到端打包的历史实测状态见[构建记录](status.md)。

本次环境的 gperf、libuv、Meson 已在独立目录准备。Rust 安装程序使用官方 SHA-256 验证，通过宿主的 setup_rust.sh 准备固定工具链。整个 ARM64 编译还包括来自源码的音视频、网络及控件依赖。签名、包名、外部分发器、原生依赖来源和所有传递许可仍须分别验收。
