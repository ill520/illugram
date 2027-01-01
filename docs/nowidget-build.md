# Mercurygram 移除网页小组件的构建补丁

适用于 Mercurygram 提交 `de8f1c5249ce884b834ccd611c411c0e8afc3dbf`。先应用 `privacy.patch` 和 `branding.patch`，再应用 `hosts/mercurygram/nowidget-build.patch`。此补丁只改 9 个构建或声明文件，必须配套原生层 `nowidget-native.patch` 和 Java 层禁用补丁。若集成补丁已经包含这些改动，不要重复应用。

## 构建输入

| 位置 | 处理 |
|---|---|
| `.gitmodules` | 给 `jni/twidget/` 下的 widget-sandbox、twidget、nova-safe 设置 `update = none`，保留既有 gitlink。当前固定提交依次为 `e4601ae1`、`fc24c4eb`、`a0d05eaa`。已初始化仓库中的本地设置可能覆盖默认值。 |
| `TMessagesProj/build.gradle` | 从 patchNativeSources 的显式初始化清单去掉这三个路径，删除 widget Rust 构建步骤和工具链选择。Rust 合并静态库改用 `libtgrust_core.a`，防止原有包含小组件客户端的 `libtgrust.a` 触发跳过。保留现有 Java 适配层引用的 AIDL 类型。 |
| 库、App、AppTests、AppStandalone、AppHuawei、AppHockeyApp 的 `build.gradle` | 六处 CMake 目标均仅保留 `tmessages.49`。根 `build.gradle` 对所有应用排除 `**/libtwidget.so`。 |
| 库和根 `build.gradle` | 两处 `ignoreAssetsPattern` 同时排除 `WidgetSandbox`、`WidgetJS` 目录及 renderer、sandbox、validator 三个 `-bundle.js` 文件名。应用级规则覆盖库依赖合并。保留其他脚本与 Fluxgram 的独立资源。 |
| `TMessagesProj/src/main/AndroidManifest.xml` | 去掉 WidgetEnginePreload、WidgetConformanceActivity、WidgetEngineService 及其 Forked 服务。保留 Android 桌面聊天和联系人小组件的配置页、接收器、服务及布局。 |

固定宿主的 `TMessagesProj/src/main/assets/WidgetSandbox/` 包含三份脚本和 `manifest.txt`。图标若内嵌在脚本中，会随整个文件排除。另查到 `jni/twidget/twidget/apple/Sources/TwidgetAssets/icons/` 下 1453 个文件，位于被排除的子模块中，未发现独立 Android assets 输入。原始脚本的 SHA-256 前缀按上表顺序为 `4aabfd55e7b90bf7`、`7bd958ecde00e29c`、`4353298568de0dc8`。本补丁仅写过滤规则，不含脚本或图标数据。

## 验证和交付边界

在独立临时索引按固定提交依次应用三个构建基线补丁，通过正反向 `git apply --check`、`git diff --check` 和 Manifest XML 解析。静态检查确认六个 Gradle 模块目标、三个子模块设置、两组资源过滤规则覆盖四个原始文件，六个桌面小组件声明均保留。此检查没有运行 Gradle、安装应用或验证最终 APK。

正式构建应使用干净工作目录，应用补丁后再按需初始化其他子模块。请检查每个 ABI 的最终 APK，包括压缩包目录、合并后的清单与原生符号。例如在已设置 `APK` 且 Android SDK 命令可用时，以下两次查找均应无匹配，最后一次应能看到两个桌面小组件。

```sh
unzip -Z1 "$APK" | grep -Ei '(^|/)(WidgetSandbox|WidgetJS)/|/(renderer|sandbox|validator)-bundle\.js$|/libtwidget\.so$'
apkanalyzer manifest print "$APK" | grep -E 'WidgetEngine|WidgetConformanceActivity|:widgets'
apkanalyzer manifest print "$APK" | grep -E '(Chats|Contacts)WidgetProvider'
```

还需核对未剥离的 `libtmessages.49.so` 和 `libtgrust_core.a` 不含旧 `twc_*` 实现。包内文件名检查无法证明静态链接已清除。源代码分发时从已打补丁的干净工作树单独导出，排除 `TMessagesProj/src/main/assets/WidgetSandbox/` 和 `TMessagesProj/jni/twidget/`，避免将原始未使用文件、缓存及已检出的子模块一起压缩。以上工作不解决其他依赖的许可证、对应源码和署名要求，参见 [宿主许可审查](host-licenses.md)。
