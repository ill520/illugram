# Mercurygram 关闭 HTML 小组件的原生依赖

适用宿主为 [Mercurygram de8f1c52](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf)。[原生补丁](../hosts/mercurygram/nowidget-native.patch) 在构建时排除 HTML 小组件引擎和客户端原生代码。授权背景见[上游许可核查](upstream-licensing-options.md)。这项改动仅涉及 Mercurygram 宿主，不影响独立 TDLib 客户端。

## 两条引入路径

以下路径相对于 `TMessagesProj/jni/`。

| 上游入口 | 如何引入 widget-sandbox | 补丁处理 |
| --- | --- | --- |
| [CMakeLists.txt 第 269 至 278 行](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/jni/CMakeLists.txt#L269-L278) | `twidget_target_sources` 组装 `libtwidget.so`，链接 `libtwidget_rust.a`。编译 [twidget/rust](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/jni/twidget/rust/Cargo.toml) 需要 sandbox 的 engine、host、js 等 crate | 取消 CMake 中的引擎目标与专用脚本，移除 `build_all.sh` 的调用 |
| [rust-bundle/Cargo.toml](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/jni/rust-bundle/Cargo.toml#L17-L23) | 主库经 `twidget_client_sources` 编译 `twidget-client.cpp`，通过 `twc_*` 调用 [twidget/client](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/jni/twidget/client/Cargo.toml)。其中 `gesture` 来自 widget-sandbox，`filters` 和 `wire` 来自 twidget | 去除客户端 JNI 源、对应 Rust 依赖与导出白名单，清理预检、临时工作区、提交记录和锁文件 |

仅将引擎改成外置库仍会把手势库编进主库。这里禁用整条 HTML 小组件原生路径。保留 MTProto、tlottie、tinyasr、tinylid、gram-wallet 和原有基础聊天 JNI。补丁没有调整 tinylid 固定版本，其授权处理独立进行。

## 联合应用条件

- [构建补丁](../hosts/mercurygram/nowidget-build.patch) 同时移除 Gradle 的引擎目标、预编译步骤和相关装载条件。Gradle 按文件存在性复用归档，故导出路径改为 `prebuild/lib/<ABI>/libtgrust_core.a`。CMake 与 Gradle 必须同时使用新名。Cargo 的 crate 仍叫 `tgrust`，中间产物仍叫 `libtgrust.a`。禁止把旧归档复制或重命名后参与链接。
- Java / Kotlin 侧需禁用引擎与动态加载，并处理 `WidgetClientNative` 的 8 个手势方法、`filterPixels` 和 `statPath`。这份补丁不导出对应 JNI 空实现。缺少上层适配时仍可能触发 `UnsatisfiedLinkError`。
- 使用干净目录，跳过 `jni/twidget/` 下的三个子模块。宿主自带的桥接源码与独立 Cargo 清单仍可存在于 Git 树中，均不进入上述构建。不要递归打包带已初始化子模块或旧预编译产物的工作区。单独复核 APK 的资源、Manifest、DEX 和原生库。

## 已完成的离线验证

在独立临时目录中使用固定提交的源码与本地 Cargo 缓存，没有复制 `jni/twidget`。通过 `git diff --check`、`git apply --check`、应用后反向检查、预编译脚本的 `bash -n`。按预编译脚本生成上层 Cargo 工作区，用 Cargo 1.99.1 的 `metadata --offline --filter-platform aarch64-linux-android` 从原锁文件重新解析，结果与补丁中的锁文件逐字节一致。

- 锁文件从 241 个包降至 237 个。用 Python `tomllib` 逐项核对，仅移除 `twidget_client`、`twidget_filters`、`twidget_gesture`、`twidget_wire` 以及 `tgrust` 的一条依赖，原有 225 项校验值全部保留。
- 新 `rust-bundle/Cargo.lock` 的 SHA-256 为 `89b6e1ba35ba78df3e574265318844061bc8c412fb45b1a58fbfdb917e810582`。
- 四个 Android 目标的 `cargo metadata --frozen` 均通过。aarch64、armv7、i686、x86_64 的解析图分别有 213、208、213、214 个节点，均不含 twidget、widget-sandbox 或 nova-safe。其他平台未验证，本地缓存缺少非 Android 目标所需的部分包。

在含其余固定子模块的干净临时副本中可独立复核原生补丁。将 `FLUXGRAM` 设为 Fluxgram 项目目录，当前位置为宿主根目录，使用已安装的 Cargo 1.99.1 和本地缓存。

```bash
set -eu
test "$(git rev-parse HEAD)" = de8f1c5249ce884b834ccd611c411c0e8afc3dbf
patch="$FLUXGRAM/hosts/mercurygram/nowidget-native.patch"
git apply --check "$patch"
git apply "$patch"
git apply --reverse --check "$patch"
cd TMessagesProj/jni
for f in prebuild/build_{all,rust_bundle,wallet_engine}.sh; do bash -n "$f"; done
sha256sum rust-bundle/Cargo.lock
for arch in aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android; do
  cargo metadata --manifest-path rust-bundle/Cargo.toml --format-version 1 \
    --frozen --filter-platform "$arch" > "$arch.json"
  if grep -Eiq 'twidget|widget-sandbox|nova-safe' "$arch.json"; then exit 1; fi
done
```

以上检查覆盖依赖解析、补丁和脚本语法。原生编译、最终链接及设备运行需由集成构建单独验证。建议检查新归档和未剥离的主库符号中是否仍有 `twc_*`、`Java_org_telegram_utils_twidget_*`，APK 中是否残留 `libtwidget.so` 与 WidgetSandbox 资源，同时测试普通聊天滚动、打开含小组件的消息和降级显示。仅查已剥离 ELF 的导出表不足以排除静态链接残留。
