# Mercurygram 的 MP4 依赖与 GPLv3

**原来的运行时组合应暂缓按 GPLv3 对外分发。** 核查的依赖链为 `TMessagesProj → com.googlecode.mp4parser:isoparser:1.0.6 → org.aspectj:aspectjrt:1.8.2`。ISO Parser 自身的 Apache-2.0 和 H.264 部分的 MIT 可与 GPLv3 组合。AspectJ 运行库采用 EPL-1.0，已确认两者有实际方法调用，未查到覆盖这一组合的 GPL 例外或双重许可。

这一判断针对 Mercurygram 宿主的原始依赖。它不涉及独立 TDLib 客户端，也不能代替全部依赖的发行审查。这里区分原依赖与替代方案，未对替换后的 APK 作出许可放行结论。

## 证据

基准为 [Mercurygram de8f1c52][mg]。检查 [TMessagesProj 的依赖声明][build] 和本次 Gradle `afatFdArm64DebugRuntimeClasspath` 原始解析记录第 499–500 行。核对实际缓存的 JAR、POM 和相同版本的源码包。解析记录只能证明该变体选中了这些组件，最终发行包还要看裁剪和打包结果。

| 核查项 | 结果 |
| --- | --- |
| [ISO Parser POM][ipom] 与 [二进制 JAR][ijar] | JAR 内 POM 与缓存 POM 一致。构建插件使用 `aspectjtools:1.8.2`，另有普通运行依赖 `aspectjrt:1.8.2`。JAR 自带 Apache-2.0 和 NOTICE，点名 Commons Codec 与 MIT H.264 代码 |
| [AspectJ POM][apom] 与 [运行库 JAR][ajar] | POM 仅列 EPL-1.0。JAR 有 129 个 class，清单确认版本 1.8.2 及 Xerox、PARC 等署名。没有独立许可或例外文件 |
| [AspectJ 源包][asrc] 和 [V1_8_2 官方 FAQ][faq] | 112 份 Java 源文件全部出现 EPL 1.0 许可头，包括 [JoinPoint][jp] 与 [Factory][factory]。该版本 FAQ 明确 `aspectjrt.jar` 及其分发受 EPL 约束。未发现 GPL 二选一声明或运行时链接例外 |
| 宿主授权范围 | 根 [LICENSE][hostlicense] 是 GPLv2 正文，[MP4Builder 文件头][mp4] 写明 GPLv2 或更高版本。采用 GPLv3 仍须逐项确认其他文件及所用模块有相应授权，不能从一个文件推定全树 |

| AspectJ 1.8.2 文件 | SHA-256 |
| --- | --- |
| 二进制 JAR | `c7964f00c3d3889c5223e8fcb7476610c59453c86bccc68ef493a56d171bf655` |
| POM | `ba5261a1f07260c3d8016623fdd27d662b9934266a75d4f57f165bfbaf9af1a8` |
| 源码 JAR | `813e34691c7d38f5d8c555a7b04e2ff7917fbc99f4621984ea1e7a0e8a7c1eec` |

ISO Parser 的三个输入散列、原始许可、作者声明和 H.264 的 MIT 全文见[来源记录](../third_party/isoparser/SOURCE.md)。

### 为什么不能靠附上 EPL 文本解决

[EPL 1.0 第 3 节][epl1] 允许在满足条件时以自己的条款分发目标代码，仍须履行 EPL 的条件并保证相应源代码可获得。[Eclipse 官方兼容性说明][eplfaq] 明确指出按 FSF 对链接的判断，EPL 1.0 与 GPLv2、GPLv3 均存在冲突。此处 ISO Parser 的方法体直接调用同一应用进程中的 AspectJ 类型，不能依靠独立归档文件名或免费提供来主张单纯聚合。

即使考虑 EPL 第 7 节的后续版本条款或改用 [EPL 2.0][epl2]，也仍需权利人实际指定适用的 GPL 次级许可。[FSF 的说明][gnu] 明确指出缺少指定时仍不兼容。EPL 2.0 附录里的范本本身不会产生该授权。若希望保留原运行库，须先取得适用的授权依据，例如权利人提供可兼容版本，或有关 GPL 权利人针对这一组合给出充分的额外许可。

## 依赖具体在哪里

- [视频目录][video] 中的 `MP4Builder`、`Track`、`Mp4Movie`、`HevcConfigurationBox`、`HevcDecoderConfigurationRecord`、`SequenceParameterSetRbsp`、`VUIParameters` 共显式导入原 JAR 的 47 个不同类型，其中 16 个的字节码引用 AspectJ。仅统计匹配 JAR 的显式导入，未把每条导入计作实际执行。另有 [VideoAds.java 第 35 行][ads] 单独导入未使用的 `AdviceName`，移除编译依赖时需清理。
- [MediaCodecVideoConvertor][convert] 的 MP4 处理分支在第 204、558、929 行创建 `MP4Builder`。例如 [MP4Builder 第 357–374 行][setter] 调用 `MovieHeaderBox.setTimescale(long)`。对 1.0.6 原 JAR 执行 `javap -c -p`，该方法使用 `Conversions.longObject`、`Factory.makeJP`，随后调用 `RequiresParseDetailAspect.before`。故只在 Gradle 排除 `aspectjrt`，仍会留下不可解析的引用。
- 原 JAR 的 435 个 class 中，116 个含 `org/aspectj/`，其中一个是切面本身。独立解析 class 常量池、方法描述符及 Code 属性，确认另外 **115 个类、820 个方法** 调用了 `before(JoinPoint)`。均为 `AbstractBox` 子类中的公开实例方法，无合成方法或内部类。按 JVM 内部类名、`#`、方法名、JVM 描述符和 LF 拼接每条记录，排序再串接的 SHA-256 为 `3e4267a2ded8db017da1d81763da575b1f9f688103723ae625e67b4b257c2062`。

## 保留视频功能的替代路线

| 路线 | 可行性与代价 |
| --- | --- |
| **首选，基于 [1.0.6 源码][isrc]保留按需解析** | 341 个 Java 文件中，只有 `RequiresParseDetailAspect.java` 直接导入 AspectJ。排除该文件，按上述原始方法签名在入口加入 `if (!this.isParsed()) this.parseDetails();`。沿用原有 MP4 写入、HEVC 和 H.264 路径，避免引入运行库、切面编译器或复制 AspectJ 实现 |
| Android 平台 [MediaMuxer][muxer] | 宿主已有 [Muxer 包装器][wrapper]，可考虑扩展到 MPEG-4。需验证时间戳、音视频轨、旋转、HEVC、取消清理和边写边上传。宿主的 `splitMdat`、写入位置回报和分段刷新不能假设由系统实现自动保留。还需替换依赖原类型的辅助类 |
| 直接升级 Maven 版本 | 抽查 [1.1.22][i1122] 的 POM 与 JAR，129 个运行库 class 已重定位到 `org/mp4parser/aspectj/`。另查 [org.mp4parser 1.9.56][i1956]，仍有 117 个 class 含 `org/aspectj/`。这两个版本都不能直接作为已去除 AspectJ 的替代品 |

原 `AbstractBox.parse` 第 124–134 行只记录数据位置并标记未解析。第 170–184 行的 `parseDetails()` 为同步 final 方法。切面第 50–58 行只在未解析时触发它。新建可写 box 初始已解析。改动要保留原来的触发范围，避免在 `getSize()`、`getBox()`、`isParsed()` 或解析器自身无条件调用。尤其要区分 `XtraBox.setTagValue` 的三个重载，以及 `ItemLocationBox.createItem/createExtent`、`ProtectionSystemSpecificHeaderBox.getContent` 的同名未触发方法。

**已完成的静态交叉核对。** [转换脚本](../scripts/mp4/sources.py) 另排除了依赖桌面 AWT、ImageIO 的 `OneJpegPerIframe.java`。独立读取其余 339 份生成源码，有 224 份与上游相同。对另 115 份在内存中去除修改说明及合计 820 行条件语句后，均与原始文件逐字节一致。生成的方法清单与本次独立解析的散列匹配。根资源 `isoparser-default.properties` 与内容为 `isoparser-1.0.6` 的 `version.txt` 也与原二进制 JAR 一致。

不要把备份源文件或样例压缩包带入应用。保留原源码头、显著标记修改文件，随包提供 [LICENSE](../third_party/isoparser/LICENSE)、[NOTICE](../third_party/isoparser/NOTICE) 与 [H.264 MIT 许可](../third_party/isoparser/LICENSE-h264-MIT)，同时提供完整对应源码和转换脚本。

### 最小回归清单

1. 同一份固定的 `ftyp`、`mvhd` 样例分别交给两版实现。读取类型、大小和直写未解析内容时，核实仍未解析且字节一致。首次读 timescale 应正确取值，再次读取不重复解析。另取未解析样例先调用 setter，核实其余字段仍能正确回写。
2. 对比 820 条原始方法签名与改动后的入口，检查完整描述符及上述重载。抽查带剩余字节的 box、AVC 和 HEVC 配置记录。用本地短片验证音视频同步、分段刷新和取消，不需要登录或发送。
3. 复核发布变体的运行树、JAR 和最终 APK 的所有 DEX。检查常规与重定位后的 AspectJ 类型、`RequiresParseDetailAspect` 和 `ajc$` 引用均消失。核对属性映射、版本、许可文件及混淆后按名称加载 box 的行为。仅查依赖图会漏掉内嵌和重定位的库。

[mg]: https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf
[build]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/build.gradle
[hostlicense]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/LICENSE
[video]: https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/video
[mp4]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/video/MP4Builder.java#L1-L8
[setter]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/video/MP4Builder.java#L357-L374
[ads]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/video/VideoAds.java#L35
[convert]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/video/MediaCodecVideoConvertor.java
[wrapper]: https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/video/MediaCodecVideoConvertor.java#L1203-L1270
[muxer]: https://developer.android.com/reference/android/media/MediaMuxer
[ipom]: https://repo.maven.apache.org/maven2/com/googlecode/mp4parser/isoparser/1.0.6/isoparser-1.0.6.pom
[ijar]: https://repo.maven.apache.org/maven2/com/googlecode/mp4parser/isoparser/1.0.6/isoparser-1.0.6.jar
[isrc]: https://repo.maven.apache.org/maven2/com/googlecode/mp4parser/isoparser/1.0.6/isoparser-1.0.6-sources.jar
[i1122]: https://repo.maven.apache.org/maven2/com/googlecode/mp4parser/isoparser/1.1.22/
[i1956]: https://repo.maven.apache.org/maven2/org/mp4parser/isoparser/1.9.56/
[apom]: https://repo.maven.apache.org/maven2/org/aspectj/aspectjrt/1.8.2/aspectjrt-1.8.2.pom
[ajar]: https://repo.maven.apache.org/maven2/org/aspectj/aspectjrt/1.8.2/aspectjrt-1.8.2.jar
[asrc]: https://repo.maven.apache.org/maven2/org/aspectj/aspectjrt/1.8.2/aspectjrt-1.8.2-sources.jar
[faq]: https://github.com/eclipse-aspectj/aspectj/blob/V1_8_2/docs/faq/faq.xml#L163-L185
[jp]: https://github.com/eclipse-aspectj/aspectj/blob/V1_8_2/runtime/src/org/aspectj/lang/JoinPoint.java#L1-L12
[factory]: https://github.com/eclipse-aspectj/aspectj/blob/V1_8_2/runtime/src/org/aspectj/runtime/reflect/Factory.java#L1-L14
[epl1]: https://www.eclipse.org/legal/epl-v10.html
[eplfaq]: https://www.eclipse.org/legal/eplfaq.php#GPLCOMPATIBLE
[epl2]: https://www.eclipse.org/legal/epl-2.0/
[gnu]: https://www.gnu.org/licenses/license-list.html#EPL2
