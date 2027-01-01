# ISO Parser 1.0.6 来源和声明

固定坐标为 `com.googlecode.mp4parser:isoparser:1.0.6`。从 Maven Central 读取下列原始文件。本目录只收录许可与来源材料。上游编译产物用于核对方法签名及原有行为，不能作为移除 AspectJ 后的运行库打包。

| 文件 | SHA-256 |
| --- | --- |
| [上游 sources.jar][sources] | `1274b55a0f5fecef78a2ea99f67c9241f6fe7658fa9dfa814f626c361d2fbce8` |
| [上游二进制 JAR][binary] | `3d7912f831364448fa1e5ba295edda94b4f33dd2cd54f1e8ad77027bb9f7313b` |
| [上游 POM][pom] | `baa149011338ea1c397b458af9248c9a02d331e4b26f674199d81a9e8bf2ded9` |
| [LICENSE](LICENSE) | `1eb85fc97224598dad1852b5d6483bbcf0aa8608790dcc657a5a2a761ae9c8c6` |
| [NOTICE](NOTICE) | `c1d06fffa59a5462727e36de7cc54b56e822de96d0598d3656445a693503d014` |
| [LICENSE-h264-MIT](LICENSE-h264-MIT) | `165f40833dcced2624fbc178a4f6542cb05201663da351f090e30d31ea36e746` |

## 提取和适用范围

- [Apache-2.0 许可](LICENSE) 与 [NOTICE](NOTICE) 逐字节取自源包根目录的 `LICENSE.txt` 与 `NOTICE.txt`。原 JAR 内两份文件与源包一致。上游 NOTICE 列出 CoreMedia AG、castLabs GmbH、Sebastian Annies、Apache Software Foundation 的 Commons Codec 片段及 Stanislav Vitvitskiy 的 H.264 实现。保留上游原文及原换行。
- 源包中 `com/googlecode/mp4parser/h264/` 下 16 个 Java 文件带相同的 MIT 许可头。以 `read/CAVLCReader.java` 的首段注释为准，仅移去开头的 `/*` 及紧随其后的换行和结尾的 `*/`，保留 2011 年 Stanislav Vitvitskiy 的版权、授权条件和免责声明。仅保留 NOTICE 中的 MIT 链接会漏掉这些文字。
- 发布含此组件的应用时，随包提供这三份文件。对修改过的源文件显著标记变更并保留原始版权、许可及署名。提供组合应用的完整对应源码、固定输入、转换步骤和构建脚本。

## 本项目改动范围

目标是保留原有 MP4 按需解析，移除对 `aspectjrt` 的运行时依赖。[源码准备脚本](../../scripts/mp4/sources.py) 从 341 个文件中排除 `RequiresParseDetailAspect.java` 和使用桌面 AWT、ImageIO 的 `OneJpegPerIframe.java`，留下 339 个 Android 适用源文件。后一项是逐帧 JPEG 辅助类，在宿主视频目录未找到调用。

[原始方法清单生成器](../../scripts/mp4/triggers.py) 从发布版提取实际触发的 820 个 JVM 方法签名。[源码转换工具](../../scripts/mp4/InlineDetails.java) 在对应 115 个类的方法入口显式执行条件解析，为每份改动文件增加修改说明。保留原有解析器、H.264 代码和资源映射。来源核对、风险和回归建议见[MP4 依赖复核](../../docs/mp4-licenses.md)。本目录的 Apache 与 MIT 声明不覆盖另行发布的 AspectJ 运行库。

[sources]: https://repo.maven.apache.org/maven2/com/googlecode/mp4parser/isoparser/1.0.6/isoparser-1.0.6-sources.jar
[binary]: https://repo.maven.apache.org/maven2/com/googlecode/mp4parser/isoparser/1.0.6/isoparser-1.0.6.jar
[pom]: https://repo.maven.apache.org/maven2/com/googlecode/mp4parser/isoparser/1.0.6/isoparser-1.0.6.pom
