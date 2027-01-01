# 完整宿主的资源缺口与可选字体替代

**不公开分发完整宿主。** 本轮使用 [0.5.0 已固定的 99 个源文件](asset-proof.json)及同一个 ARM64 调试候选做只读核对，未重新编译、安装或启动该宿主。此前全新 ARM64 模拟器的[系统设置控制项](validation/control/arm-control.txt)已失败，仍需在可用的真实 ARM64 设备离线验证首屏与至少一项交互。

## 先查上游

2026-12-27 UTC 核对 [Mercurygram](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf) 的固定开发提交（12 月 26 日）、[AndroidUtilities](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/AndroidUtilities.java#L2499-L2538)、[MgSystemFont](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/it/belloworld/mercurygram/MgSystemFont.java)、构建设置和[主许可](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/LICENSE)。原生分支本身已有系统字体开关与字重处理。使用时需保留 GPL 条款和上游声明，程序许可不自动证明第三方字体的再分发权。开发分支[当次最新提交](https://github.com/Mercurygram/Mercurygram/commit/ea19dc7667821412f4b2afd9f0c3629435c509aa)也在 12 月 26 日。较早的 [13.2.2.1 发布附件](https://api.github.com/repos/Mercurygram/Mercurygram/releases/tags/13.2.2.1)于 11 月 17 日发布，ARM64 APK 为 20,870 次下载。开发提交无对应下载数，附件计数不能说明活跃用户规模。

- [#171](https://github.com/Mercurygram/Mercurygram/issues/171) 在 11 月反馈聊天列表对系统字号不敏感，[#174](https://github.com/Mercurygram/Mercurygram/issues/174) 希望改善波斯文显示。两项是具体用户反馈。字体替换后须复测缩放、不同文字系统和双向排版，不能承诺它能修复字号问题。
- 另一选择是直接附带 [Roboto 2.138](https://github.com/googlefonts/roboto-2/releases/tag/v2.138)。2017-08-02 的 [roboto-android.zip](https://api.github.com/repos/googlefonts/roboto-2/releases/tags/v2.138) 计数为 359,600 次。[原许可证](https://github.com/googlefonts/roboto-2/blob/ab4876f650a4aeb9b661c83fee47f908c739bb70/LICENSE) 为 Apache-2.0，仍需处理版本、改动、署名及与工程各部分许可证的兼容性。该老版本的下载数不说明近期维护情况，也不能证明等同于字体资源包中已修改的字体。本轮不打包新字库。

[逐文件核验清单](validation/modules/asset-index.tsv)记录 101 个包内路径的字节数和 SHA-256。前次选取的 99 个资源已重新和原候选 APK 逐个核对，另有表情包和原生聚合库两个容器。表中一个容器可能关联多份素材，行数不能当作 101 项侵权结论或完整的软件物料清单。

## 最小范围选项

可选补丁仅针对 `fonts/num.otf` 和 `fonts/rextrabold.ttf`。将计数样式交给 Android 的默认粗体，把 Extra Bold 委派给原有 MgSystemFont，再用构建资源过滤规则排除这两个文件。在原有开关处保留其他字体的选择。此选择不增加网络权限、不上传文字、不引入其他依赖或下载服务，不动钱包用的 `gram.ttf`。原生界面在不同厂商设备的字重和宽度可能变化，超长数字、放大字号及表情与数字混排仍需实测。该选项与原有 0.5.0 主补丁分开保管，尚未并入主线。

钱包专用 `gram.ttf` 有迪拉姆符号的兼容约束，保留未决。钱包合约与部分语音权重可能嵌入原生库或另行下载，无法用资产文件名推断许可，需继续按[缺口分类](release-gaps.md)与[语音来源](speech-assets.md)逐项核对。其他字体、OCR、钱包图像和模型、合成图片与表情包的判断见[原件比对](asset-review.md)。资源授权结论只适用于相应文件或来源，不延伸至其余 APK 内容。

[可选补丁](validation/modules/Optional-system-fonts.patch)在已应用当前 MercurygramCore 基线的检出上使用。先运行 `python3 scripts/test-font-option.py /path/to/MercurygramCore`。需要 JDK 21、SDK 35、Build Tools 35.0.0 与本机 Gradle 缓存中的 sdk-common 和 common 32.5.2、Kotlin stdlib 2.4.21、Guava 33.4.0-jre。脚本只在临时目录复制两个文本文件以应用补丁。用现有构建工具的 PatternBasedFileFilter 处理四个占位文件名，再由 AAPT2 打包保留项。[结果](validation/modules/font-option.txt)显示排除名单只命中上述两项，反向应用后两个源码文件与原件完全相同。此测试没有执行完整 Android Gradle 资源合并过程。将来需要对最终 APK 复查，确认两项不再分发且界面渲染正常。
