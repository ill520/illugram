# MapLibre Native Android 13.8.0 核查

**精简候选已使用 OpenGL。** 对照宿主默认的 `org.maplibre.gl:android-sdk:13.8.0` 是 Vulkan 发布物。精简候选改用 `org.maplibre.gl:android-sdk-opengl:13.8.0`，Gradle 运行时解析已选中该 AAR。保留地图入口和署名控件。原来缺少署名的一类静态预览改用占位图。下文比较的是替换前后的输入，实际地图显示、署名可读性及网络行为仍需设备验证。

## 证据范围

宿主为 Mercurygram `de8f1c5249ce884b834ccd611c411c0e8afc3dbf` 加工作区补丁。`TMessagesProj/build.gradle:109` 与 `build/candidate/runtime-dependencies.txt:541–563` 一致。`build/candidate/runtime-inventory.json` 中 `afatFdArm64DebugRuntimeClasspath` 解析树的 `tree_sha256` 为 `1db269ec2516e2be40ee2144468ee7503089a33eaf3bef72ff9d23acbbe00dd3`。这是解析后树的摘要，原日志可含其他行。以下检查针对该次构建输入，未解包最终 APK，未重编原生库或执行地图渲染。

1. [官方标签 android-v13.8.0](https://api.github.com/repos/maplibre/maplibre-native/git/ref/tags/android-v13.8.0) 指向[附注标签对象](https://api.github.com/repos/maplibre/maplibre-native/git/tags/6f1f9a8e4ced9221f4cc3e3fbab51ab698787384)，其目标提交为 `d2a1ce968cb73340cf29426fe101f6f9363fe25d`。[版本文件](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/VERSION) 记录 13.8.0。
2. [发布脚本](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/buildSrc/src/main/kotlin/maplibre.gradle-publish.gradle.kts#L46-L55) 将 Vulkan 设为默认渲染器，[发布坐标规则](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/buildSrc/src/main/kotlin/maplibre.gradle-publish.gradle.kts#L188-L206) 为默认变体省略后缀。[SDK 构建文件](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/MapLibreAndroid/build.gradle.kts#L75-L119) 分开配置渲染器。[普通坐标的 Gradle 元数据](https://repo.maven.apache.org/maven2/org/maplibre/gl/android-sdk/13.8.0/android-sdk-13.8.0.module) 的 API 和 runtime 两个发布变体均为 `vulkanRelease`，指向同一个 AAR。
3. 在 Gradle 缓存 `modules-2/files-2.1/org.maplibre.gl/android-sdk/13.8.0` 读取实际文件。`android-sdk-13.8.0.aar` 与[官方发行页](https://github.com/maplibre/maplibre-native/releases/tag/android-v13.8.0) 的 `MapLibreAndroid-vulkan-release-android-v13.8.0.aar` 大小和 [GitHub 发布摘要](https://api.github.com/repos/maplibre/maplibre-native/releases/458699394) 相符。由此可定位上游发布及源码版本，未独立验证从该提交构建可得到逐字节相同的二进制。

| 输入 | 字节数 | SHA-256 |
| --- | ---: | --- |
| 本地普通坐标 AAR | 18,755,312 | `d6705cb8759117e0ba49cdf1ccbfcbb8810b2f55fa110e11ceb57f742b27beb4` |
| 本地 AAR 内的 `classes.jar` | | `a92e0fd7e0170eb158bde72377c6ef61968d8d368490ce42b904280c7ecdfe3d` |
| 本地 POM | | `5a888d56b00c3e93a7298f7493c4e4c4378ea7e607fb4cc33033ad5843731d16` |
| 本地 `.module` | | `91e4fc3d061098c1e194499ff947aed2bf917740bc5c59421101ec5af9ff7b4a` |
| OpenGL AAR，官方两处元数据声明 | 15,891,139 | `847e0bc7149254965064440f617c5a9c317dbd899870c8a77fb628ef3190d041` |
| OpenGL AAR 内的 `classes.jar`，分段读取 | | `3ddc2005d012bb12adea9e3d1c551d3bb80c81323950dc8d4e83e60d65a0aa5e` |
| OpenGL `.module` | | `093de3dbf7d98c83fcae72e0a75e3f1a2b79869f92f26e327f0c9f55e28e21a4` |

### 现用 AAR 的原生库

以下各行均为从本地 AAR 解压的 `jni/<ABI>/libmaplibre.so`。应用按 ABI 筛选后可能只保留其中一个。验收应从最终 APK 的 `lib/<ABI>/` 重新取样，若打包阶段剥离符号，需对照 Build ID 和处理步骤。

| ABI | 字节数 | SHA-256 | ELF Build ID |
| --- | ---: | --- | --- |
| arm64-v8a | 13,072,936 | `89648f81fa8827ccfc9823e4481cfa016c049581612c28a84099c5ca4e6b133c` | `1241474bbcc960d1e41324f6e6e50d7ff8449997` |
| armeabi-v7a | 9,647,312 | `bfca896f728d4a0e4d13b714abc70114abc076d8c557ee044a982e8de5bb0a41` | `c991ccfd33abb17a8599681f0a99a6232a123a91` |
| x86 | 13,443,708 | `22afc744b18d4a920da2fe99d74b2063fecb1c06351103586ee72e3acc3fac66` | `58cff3ceca13f216e80e2e4e56c2652b197dc109` |
| x86_64 | 13,659,152 | `1557f7b783a3b9478069e7f06b31e8009e63c71a3d8bb80c521a8bae696fc775` | `41d21608cf05e8a349a6020981bd0d944194b8ce` |

现用 AAR 的 [Manifest](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/MapLibreAndroid/src/vulkan/AndroidManifest.xml) 声明 `android.hardware.vulkan.version=0x400003`、`required=true`。宿主 `TMessagesProj/src/main/AndroidManifest.xml:7` 的 `overrideLibrary` 无法据此消除设备特性要求。四个库里都可见 `vkCreateInstance` 和 `libvulkan.so` 字符串。ELF 的 `DT_NEEDED` 同时列有 `libEGL.so`、`libGLESv3.so` 等系统库，不能据此推断无 Vulkan 时会自动回退。动态依赖列表也无法排除静态链接的第三方代码。

### 替换为 OpenGL 的可行性

对照 [Maven Central 的 OpenGL 元数据](https://repo.maven.apache.org/maven2/org/maplibre/gl/android-sdk-opengl/13.8.0/android-sdk-opengl-13.8.0.module) 和同版 GitHub 发行摘要。另从 Maven AAR 用 HTTP Range 仅取 ZIP 目录、Manifest 和 `classes.jar` 所需片段，合计约 796 KB。没有完整下载 OpenGL AAR，故其整包哈希取自发布方，未复算 OpenGL 原生库摘要。

| 检查项 | 结果和边界 |
| --- | --- |
| Java 调用 | 对比两个 `classes.jar`，宿主 `MapLibreMapsProvider`、`MgMapSnapshot` 显式导入的 14 个 SDK 类和 `MapSnapshotter$Options` 的 class 文件逐字节一致。共同类中有差异的为 `BuildConfig`、`RenderingEngine` 及其 `Type`、`RendererStrategy`、`LibraryLoaderProviderImpl` 及其 `SystemLibraryLoader`。还有各自独有的渲染类。现有两处调用未发现需改包名或改方法签名的证据。 |
| 依赖与资源 | 两份模块元数据的 API、runtime 依赖和属性对应一致，`R.txt` 的 ZIP CRC32 一致。只替换一行依赖，两个坐标同时引入会重复提供同包类和同名原生库。 |
| SDK 与 ABI | 两个 AAR 均为 minSdk 23。宿主 `TMessagesProj/build.gradle:184`、`TMessagesProj_App/build.gradle:225` 为 24。OpenGL 目录含上表四种 ABI 的同名库，涵盖 `TMessagesProj_App/build.gradle:153–210` 的目标 ABI。其 Manifest 未声明 Vulkan 为必需。 |
| 图形能力 | [OpenGL 渲染器](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/MapLibreAndroid/src/opengl/java/org/maplibre/android/RenderingEngine.java#L8-L27) 固定为单一后端。[EGL 配置选择](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/MapLibreAndroid/src/sharedRenderer/opengl/java/org/maplibre/android/maps/renderer/egl/EGLConfigChooser.java#L48-L51) 使用 ES3 标志，不能承诺只支持 ES2 的设备可用。 |

切换后应重新生成依赖树和清单，核对完整 AAR 的 SHA-256、合并 Manifest 中的设备限制、目标 ABI 的 `libmaplibre.so` 来源及 ELF / APK 16 KiB 对齐。在无 Vulkan 且有 GLES 3 的设备上实际测试交互地图和快照，渲染不可用时保留占位。

## 软件许可与分发材料

[仓库内的原文](../third_party/maplibre/LICENSE.md) 取自上述提交的 [platform/android/LICENSE.md](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/LICENSE.md)，共 76,774 字节，Git blob `6e9ea737ee29c6ef0f3db76bc16bc6ba59098e7d`，SHA-256 `db3cc41e2c79f394a1dddd890c55c263426175029a898d5167820498ddebf152`。

- 第 1–30 行为 Android BSD-2-Clause 条款，列有 MapLibre contributors 和 Mapbox 的版权。第 35 行起含第三方声明，第 273 行起的 Native 条款另列 MapTiler.com。源码再分发保留版权、条件和免责声明，二进制分发须在随附文档或其他材料中复现这些内容。建议完整原文随 APK 作为离线可访问的法律声明交付，检查最终包确实包含该文件，或在同一下载包中提供完整声明。
- 本地 Vulkan AAR 和内嵌 `classes.jar` 未发现以 LICENSE 或 NOTICE 命名的独立文件。仅在源码仓库保存本文或展示地图徽标不能证明已向 APK 用户交付完整声明。上游 [核心许可汇总](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/LICENSES.core.md) 还包括其他平台的条目，不能据其名称推断全部编入 Android。
- 依赖树另列 `android-sdk-turf:6.0.1`、`android-sdk-geojson:6.0.1` 和 `maplibre-android-gestures:0.0.4`。前两项 POM 声明 Apache-2.0，后一项声明 BSD-2-Clause。应逐项核对实际工件、许可和 NOTICE，尤其本次清单未命中的 Turf 二进制。上面保存的 SDK 原文不能代替这一检查。

## 地图数据署名与缓存

[OpenFreeMap 的署名说明](https://github.com/hyperknot/openfreemap/blob/61665045069e0dc4ad581ec88ab4a32aa57f5596/README.md#L254-L266) 要求保留 OpenMapTiles 和 OpenStreetMap 的归属，署名 OpenFreeMap 本身可选。可沿用其带链接的写法 [OpenFreeMap](https://openfreemap.org/) [© OpenMapTiles](https://www.openmaptiles.org/) Data from [OpenStreetMap](https://www.openstreetmap.org/copyright)。底图样式和数据来源可能变化，还应逐次核对实际来源。下文 Java 路径以 `TMessagesProj/src/main/java/` 为根。

| 位置 | 证据 | 建议处理 |
| --- | --- | --- |
| 聊天静态预览 | `it/belloworld/mercurygram/map/MgMapSnapshot.java:43,134–147,158–166` 使用 Positron，显式关闭 logo 和 attribution，只取位图、绘制标记并写 PNG。`org/telegram/ui/Cells/ChatMessageCell.java:8913–8927,8952–8963` 在 provider 5 分支显示该图，未见补充署名。 | 优先在地图下方预留独立的高对比度署名行，允许换行，支持点击来源链接和 TalkBack。用 `snapshot.getAttributions()` 读取来源，缓存命中也需能恢复对应署名。若暂时不能保证可读，保留原有占位图。 |
| 交互地图 | `TMessagesProj_App/src/main/java/org/telegram/messenger/ApplicationLoaderImpl.java:44` 选择该提供方。`org/telegram/messenger/MapLibreMapsProvider.java:40–41,585–591,621–636` 使用 Liberty / Positron 和默认 MapView。[默认配置](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/MapLibreAndroid/src/main/java/org/maplibre/android/maps/MapLibreMapOptions.java#L54-L60) 启用徽标和署名。`org/telegram/ui/LocationActivity.java:575–580,1137` 存在底部按钮和 padding 请求，提供方第 395 行 `setPadding` 为空。 | 存在遮挡风险，未通过设备确认。按面板、按钮、系统边距实际占用区域更新 [UiSettings](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/MapLibreAndroid/src/main/java/org/maplibre/android/maps/UiSettings.java#L586-L720) 的 `setAttributionMargins` 与 `setLogoMargins`，保留各自初始间距和点击区。面板移动、窗口尺寸或方向改变时重算，实测入口能打开并列出正确来源。 |

**不能仅靠打开快照开关验收。** [MapSnapshotter 的绘制逻辑](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/MapLibreAndroid/src/main/java/org/maplibre/android/snapshotter/MapSnapshotter.kt#L561-L569) 在关闭署名时跳过绘制，空间不足也可能无法绘制。[AttributionMeasure](https://github.com/maplibre/maplibre-native/blob/d2a1ce968cb73340cf29426fe101f6f9363fe25d/platform/android/MapLibreAndroid/src/main/java/org/maplibre/android/attribution/AttributionMeasure.java#L133-L144) 存在无文字回退。默认右下角还可能与 `ChatMessageCell.java:21712,22013` 的消息时间重叠。独立署名行应纳入气泡高度计算，与时间、圆角裁切和浮层分开。

**旧图失效。** `MgMapSnapshot.java:77–96,103–113,262–276` 先查 `ready`，再合并 `renders` 中的任务或命中 `mgmap_<key>.png`。现有键只含经纬度、缩放和像素宽高。建议在 `cacheKey()` 开头加入样式和署名版本，如 `attr2_pos_`，使三个路径同时切换。若将文字绘入图中，还应将影响排版的密度、字号和主题纳入键。若采用动态来源元数据，读取时要求图和对应元数据同时有效，缺失则重新生成或保留占位。旧文件交由宿主原缓存策略清理，避免清空整个媒体目录。

验收应覆盖预置旧版同坐标 PNG、首次生成、内存命中、重启后磁盘命中、复用气泡和位置更新。用窄屏、大字号、RTL、深浅色、不同面板高度分别确认来源可读且点击区域有效。以上是修复建议，本次未改变宿主依赖、界面或缓存。
