# illgram Android 0.4.1 · TDLib 验证版

此版本用来验证从 TDLib 自建 Android 客户端的可行性。应用 ID 为 `org.fluxgram.mobile`，支持 ARM64、Android 7.0 及以上版本。它使用本地测试签名，仅申请联网权限。它与离线版 `org.fluxgram.preview` 并行安装，应用数据互相隔离。无需卸载离线版。

## 先离线试用

1. 在欢迎页点击「检查本机 TDLib」。应用加载随包的 ARM64 动态库，读取 TDLib 版本，预期为 1.8.66。此操作不会创建 Telegram 账号连接。
2. 点击「打开示例和本地归档」。可以体验两个虚构账号、权限、简报、待办、回复模板和草稿审批，也可以通过系统文件选择器打开本地导出。参见[离线说明](offline-guide.md)。返回后不把导出映射到真实会话。
3. 进入「连接我的 Telegram 账号」可以查看参数说明。点返回可离开，不需要填写任何资料来体验前两项。

0.4.1 修复了首次拉取聊天列表时收到改名更新，导致聊天漏显示的问题。更新到达前已被删除或限制的聊天仍需隐藏。[回归用例](validation/mobile-tests.txt)使用模拟回复。

## 在线功能边界

这里只验证单账号的最小文字阅读流程。**打开聊天可能向 Telegram 同步已读进度**，更早的未读消息即使没在屏幕上出现也可能被标为已读。主列表请求前 40 个聊天，当前对话请求最近 32 条消息，实际展示可能更少。预览过滤受保护内容、秘密聊天和已知不适用的会话。TDLib 内部缓存和界面可见范围有差异。接口和过滤规则分别见[请求表](td-protocol.md)、[会话规则](td-content.md)与[阅读界面](conversation.md)。

只能使用自己在 [my.telegram.org](https://my.telegram.org/) 注册的应用参数，须在设备本地输入。无需把参数、登录码或密码交给开发者。未内置通用登录凭据。本版用正式环境，仅面向已有账号。受服务器验证方式、第三方应用登录限制和账号状态影响，[认证界面](td-auth.md)可能无法完成登录。测试没有使用真实账号，未验证收码、联网登录、消息刷新或服务端已读确认。

应用连接参数用完后不写入偏好文件。登录会话和缓存保存在本机，数据库密钥由系统密钥库保护。「断开」会保留登录，「退出账号」会请求结束当前设备会话。未收到确认时应通过官方客户端的设备列表核对。请勿把测试版作为唯一登录设备。

没有在线发送、媒体收发、通话、完整群管理、后台推送或跨账号托管。使用示例时的审批仅把文本交给本机示例编辑器。未提供聊天给第三方模型。

## 从对应源码构建

本版程序整体按 [GPLv3 或更新版本](../mobile/LICENSE) 提供。TDLib、BoringSSL 和其他来源保留原许可。详见[许可清单](td-licensing.md)。源码包不含本项目的签名私钥、开发者凭据或本地会话。完整上游快照保留原有的测试密钥、示例证书和测试用二进制样本，它们没有打包进 APK。

在解压后的 `Fluxgram` 目录操作。需要 Linux、JDK 21、Android 平台 35、Build Tools 35.0.0、NDK 27.2.12479018、Android SDK CMake 3.22.1、Python 3.10+、Git、Bash、zip、unzip、主机 C/C++ 工具链、gperf 及 Ninja。设置 `ANDROID_HOME`、`JAVA_HOME` 和 PATH。首次本地编译建议预留数 GB 磁盘，内存有限时改用 `JOBS=1`。

`tdlib` 对应源码包随附 `upstream`。其中有两份完整源码归档、Git 提交元数据及散列。先校验并还原源码，确认提交和 Git 目录树一致。未附带构建工具链。

```bash
(cd upstream && sha256sum --check SHA256SUMS)
python3 scripts/td-sources.py restore upstream build/td
JOBS=2 ./scripts/td-native.sh
./scripts/build-td.sh
python3 scripts/verify-td.py build/Fluxgram-TDLib-arm64.apk build/td/android-arm64/libtdjsonjava.so
```

如果使用的是不带 `upstream` 的开发工程包，直接执行 `JOBS=2 ./scripts/build-td.sh` 时，原生构建脚本会从公开上游取回固定提交。`TD_BUILD_DIR` 可指定独立工作路径。须用干净目录或同版本对应源码。预编译头仅加速本地构建，设置 `TD_PRECOMPILE=0` 可关闭。输出在 `build/Fluxgram-TDLib-arm64.apk`，首次生成本地测试密钥，重签包无法覆盖使用其他证书安装的应用。

## 复核

```bash
./scripts/test-core.sh
GRADLE=/absolute/path/to/gradle ./tools/test-ui.sh -PtdProof
GRADLE=/absolute/path/to/gradle ./scripts/check-td-jni.sh build/Fluxgram-TDLib-arm64.apk
```

可选测试使用 Gradle 9.x 和 Maven 依赖。界面测试使用 Android 14 Robolectric，离线样本和模拟回包均不代表真实 Telegram 服务响应。最后一条是使用主机 ARM64 模拟器调用实际随包 JNI 库的独立检查，与登录、发信和真机验收分开。

如需核对随包库，请先确认使用与应用相同的本机测试证书。下列命令用于已安装本机构建、处于飞行模式的专用 ARM64 Android 模拟器。第一套测试在全新示例数据上打开欢迎页、检查 TDLib、打开收件箱与简报，再逐级返回。第二套调用同步的版本、提交号和文字解析接口。两者安装独立的测试 APK，不启动账号会话。下载的测试签名版与自行生成的签名不同。

```bash
./scripts/arm-journey/check.sh build
./scripts/arm-journey/check.sh run "$ANDROID_SERIAL" "$(sha256sum build/Fluxgram-TDLib-arm64.apk | cut -c1-64)"
./scripts/td-device/check.sh build
./scripts/td-device/check.sh run "$ANDROID_SERIAL" "$(sha256sum build/Fluxgram-TDLib-arm64.apk | cut -c1-64)"
python3 scripts/td-sbom.py --upstream upstream --apk build/Fluxgram-TDLib-arm64.apk \
    --native build/td/android-arm64/libtdjsonjava.so > build/mobile.cdx.json
```
