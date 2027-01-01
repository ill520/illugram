# 清理后 APK 的独立核查

目标是从最终签名的 **Fluxgram 完整客户端单体 APK** 检查 HTML 小组件是否仍被打包或注册，同时确认普通聊天、Fluxgram 工作台和 Android 桌面小组件入口仍可识别。离线预览、拆分包和未签名包不能作为通过样本。

## 运行

在项目根目录设置 `ANDROID_HOME`，并让 Android Build Tools 能找到 JDK。工具默认使用 Build Tools 35.0.0，可用 `BUILD_TOOLS` 覆盖。省略 `--source` 即单独核查 APK。

```sh
python3 scripts/verify-nowidget.py "$APK" --source "$MERCURYGRAM_CORE" > verify-nowidget.json
```

退出码 `0` 表示本工具检查通过，`1` 表示检测到不符合要求的内容，`2` 表示无法完成检查，例如签名无效、SDK 缺失或文件格式不支持。前两种情况读取 JSON 的 `errors` 和 `nowidget`，第三种情况检查标准错误输出。请保留报告中的 APK SHA-256 与签名证书摘要，确保其他核查针对同一产物。签名有效仅说明 APK 签名校验成功，证书身份需要单独核对。

## 核查内容

| 范围 | 判定 |
| --- | --- |
| 客户端基线 | 调用同目录 `audit-apk.py` 的 client 检查，包含签名校验、网络权限、DEX、ZIP 对齐、支持的 ELF 架构对齐及两份项目许可文件。 |
| `nowidget.manifest` | 通过 `aapt dump xmltree` 解析最终清单。禁止 `WidgetEngineService` 及其内部类、`WidgetEnginePreload` 和 `WidgetConformanceActivity` 的注册。检查 `LaunchActivity` 或指向它的启用桌面别名，检查聊天、联系人两套桌面组件的接收器、配置页、服务、更新动作与元数据。 |
| `nowidget.zip` | 逐项读完 ZIP，计算解压后的 SHA-256。禁止小组件资源目录、三种脚本名和 `libtwidget` 文件。脚本即使改名，字节相同仍会命中固定提交的完整摘要。按扩展名、常见文件头、ZIP 尾记录识别嵌套包和额外 DEX。允许普通 gzip 数据并继续检查一层解压内容，单文件解压超过 128 MiB 中止。 |
| `nowidget.dex` | 遍历所有标准根 DEX 的类定义。必须找到 `FluxgramActivity`、`ChatActivity`、`LaunchActivity` 和六个桌面组件类。对 `org.telegram.utils.twidget` 等小组件绑定与 UI 类逐个读取静态、实例字段之后的直接和虚方法表。记录类名、检查方法数及任何 `ACC_NATIVE` 的 DEX 文件、类名和方法索引。可以保留纯 Java 适配器，其他正常业务的原生方法也可保留。 |
| 可选 `nowidget.source` | 只读检查指定工作树主清单、会话禁用开关、绑定声明和资源过滤规则。记录源码脚本摘要，原始资源留在工作树并不意味着已打包。不会调用 Gradle。 |

历史脚本取自 Mercurygram `de8f1c5249ce884b834ccd611c411c0e8afc3dbf` 的 `TMessagesProj/src/main/assets/WidgetSandbox/WidgetJS/`，完整 SHA-256 见输出 `nowidget.zip.known_hashes`。检查不依赖本地是否还有这些文件。

## 测试与局限

开发验证使用临时测试签名与最小夹具。合法夹具保留 3 个 Java 适配器和业务类中的原生方法。双 DEX 负例增加禁用组件、改名脚本、隐藏 ZIP、伪装成数据的 DEX 及直接和虚原生方法。也核对了离线预览、原始宿主树和未签名包。对固定宿主 `src/main/res` 和 `assets` 排除 `WidgetSandbox` 后的 5,437 份源资源运行同一成员检测，未出现额外命中。夹具验证工具的判定逻辑，客户端发布仍须以实际签名 APK 的报告为准。

- 类名核查依赖可辨认的类描述符。R8 改名会使必需入口无法确认，改变小组件类名也可能影响扫描范围。需要结合该构建的映射和原生链接记录复核。
- 未证明 Java 适配器不可达，未验证真机交互。源码规则检查只提供辅助证据，不能证明提交、工作树与 APK 的构建关系。
- 已知脚本摘要匹配完整文件，不覆盖改写后再改名、拼接、加密或任意自定义封装。归档识别覆盖常见格式，不能判定任意载荷是否有害。
- 静态链接进其他库的实现需要单独核查原生库、静态归档和构建链接记录。组件被排除也不能替代其他依赖的许可证审查。
