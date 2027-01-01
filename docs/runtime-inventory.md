# Android 运行时依赖离线核查

`scripts/runtime-inventory.py` 读取已生成的 Gradle 依赖树和本地文件，使用 Python 3 标准库。它不启动 Gradle、不联网、不安装软件。目标为 `TMessagesProj_App` 的 `afatFdArm64DebugRuntimeClasspath`，其他构建变体、编译器和测试依赖不在本次范围内。

## 运行

从 Fluxgram 根目录执行。请保留本次构建的原始日志和对应缓存，使用新路径保存报告。

```sh
base=/path/to/android
python3 scripts/runtime-inventory.py "$base/mg-selected.log" \
  --repo "$base/MercurygramCore" > runtime-inventory.json
```

默认缓存为 `$GRADLE_USER_HOME/caches/modules-2/files-2.1`，环境变量为空时使用 `~/.gradle` 下的相同目录。可用 `--cache PATH` 指定 files-2.1，`--maven PATH` 加查一个按 group 分层的 Maven 本地仓库。两处同时命中时都保留，不能据此判断解析来源。`--repo` 用来核对已知工程模块的许可证和构建脚本文件摘要。`--configuration` 可切换到另一份日志中的精确配置名。

输入应为未截断的纯文本 `dependencies` 报告，且只包含一个同名配置段。配置缺失、重复或空白时退出码为 2。若缺少成功结束标记、出现 FAILED、未解析节点或无法识别的依赖行，会输出可用部分并返回 2。退出码 0 只说明依赖树读取完成，仍须检查 JSON 中的风险与缺失项。

## 报告怎么读

| 字段 | 证据及边界 |
|---|---|
| `configuration`、`tree_sha256`、`gradle_success` | 配置名、去颜色并规范换行后的树行摘要、日志成功标记。摘要不含日志中环境、代理和其他配置的内容。 |
| `components[].selected`、`requested` | 以箭头右侧的选中版本、替代坐标或项目为准，合并重复节点并保留原请求。仅有 `(c)` 的约束列在 `constraint_edges`，不作为新二进制计数。 |
| `kind=project`、`source_context` | 本地工程或复合构建替代，单独核查源码和输出。宿主、Media3、JLaTeXMath、WebRTC 的可见文件哈希提供来源线索，不能代表每个子目录及所有第三方代码的许可。 |
| `poms` | 各本地 POM 的路径、SHA-256、packaging、许可名称、URL、分发字段及注释。当前 POM 未声明时向上查找已缓存的父 POM，`parent_depth` 大于 0 表示间接证据。未执行 Maven 有效模型求值、变量替换或远程补全，不假定多许可证的组合关系。 |
| `artifact_candidates`、`module_metadata` | 同一选中坐标下各候选 AAR/JAR 的 SHA-256、分类器、文件名和匹配变体，另列 Gradle 模块元数据中的属性、文件摘要及转向。显式分类器或扩展名限制匹配，通常排除 sources、javadoc、kdoc 并在 `excluded_files` 留痕。没有缓存二进制也可能是平台约束、元数据跳转或尚未下载。 |
| `notices`、`native_files` | 候选包及其一层内嵌 JAR 中按文件名识别的许可、NOTICE 等条目路径与内容摘要，以及原生库路径。每个外层包最多读取 128 MiB 的嵌套与声明条目，超限列入复核。 |
| `sdk_or_terms_hits`、`sdk_or_terms_clues` | 区分坐标、归档类路径、POM 条款和许可文本线索。规则涉及 GMS、Play、Billing、Firebase、ML Kit、HMS 等部分命名空间。每个声明文件只检索开头 2 MiB 的条款。开放 SDK 也可能命中，混淆、重命名、原生代码或运行时加载可能漏报。 |
| `unresolved`、`review_queue`、`counts` | 未解析边、需优先人工核查的原因及统计。未知声明计数仅含外部模块，工程项目另外统计。无标记的依赖仍需核对许可正文与版本、版权归属和分发义务。 |

Gradle 文本树一般不包含最终选择的文件、分类器和变体属性。即使本地只有一个候选，仍需与对应构建的实际产物清单、合并结果和最终 APK 核对。尤其要检查静态链接、原生子模块、资源和内含字体。可结合 [宿主许可审查](host-licenses.md) 和 [网页小组件排除说明](nowidget-build.md)。

## 离线测试范围

合成依赖树覆盖版本冲突、重复节点、约束边、工程替代、失败边和配置隔离。另构造临时 AAR、分类器及嵌套 JAR，验证命名空间线索、许可条款、哈希冲突、源码包排除和缺失 POM。测试同时抽取真实缓存中的 ZXing、NanoHTTPD、MapLibre、AndroidX 等样本，验证父 POM、变体元数据和原生文件识别。测试样本的命中数不能替代实际目标配置报告。

## 本轮实际选定的组件

`scripts/runtime-selected.gradle` 导出应用运行时配置实际选择的文件、大小、变体属性和 SHA-256。`scripts/runtime-proof.py` 用这些记录交叉检查依赖树、缓存和最终 APK。102 个外部坐标中，94 个各有一份实际文件，另 8 个没有直接文件。还有 15 个本地工程。AndroidX Core 1.16.0 的两个变体指向同一个 AAR，实际核对了两个大小及摘要，结果一致。95 条变体记录保留，文件计为 94 份。同名但不同内容的文件会被拒绝。

精简候选里，唯一来自所查外部 AAR 的 ARM64 共享库是 OpenGL 版 MapLibre。宿主自身编译的 JNI 库另行统计。未解析依赖与所查 SDK 标记均为零。POM 中的许可声明、缓存中的版权文件及应用分发时所需的完整声明须分别核对。
