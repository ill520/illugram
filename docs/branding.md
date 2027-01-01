# Fluxgram 的桌面名称和默认图标

[品牌补丁](../hosts/mercurygram/branding.patch)面向 [Mercurygram 开发提交 de8f1c52](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf)。图形取自本项目的[离线版原创矢量图](../preview/res/drawable/flux.xml)，沿用蓝色背景、白色 F 和青色短横。补丁只新增应用模块的五个资源，保留宿主源码、原有版权声明和来源信息。新增资源采用 [GPL-2.0-or-later](../LICENSE)。

## 生效范围

[应用模块构建配置](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj_App/build.gradle)为 `afatFdArm64Debug` 与 `afatFdArm64Release` 选用各自的 `AndroidManifest_SDK23.xml`。两个清单分别引用 `AppNameBeta` 与 `AppName`。默认的 [DefaultIcon 启动别名及其目标活动](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/AndroidManifest.xml#L154-L166) 继承应用名称和图标。上游的 [TelegramStringsTask](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/buildSrc/src/main/kotlin/org/telegram/tasks/TelegramStringsTask.kt#L28-L36) 排除了这两个名称键。

下表的文件都位于 `TMessagesProj_App/src/main/res/`。应用层资源优先于依赖库的同名、同配置资源。

| 新文件 | 用途 |
|---|---|
| `values/fluxgram_brand.xml` | 两个名称都显示为 Fluxgram，调试和发布安装包需要依据包名区分 |
| `mipmap-anydpi-v24/ic_launcher.xml` | API 24–25 的普通矢量图标，沿用原图形的圆角方形背景 |
| `mipmap-anydpi-v24/ic_launcher_round.xml` | 支持圆形图标的旧版桌面使用圆形背景 |
| `drawable-v24/ic_launcher_background.xml` | API 26 及以上沿用宿主自适应图标的蓝色背景层 |
| `drawable/ic_launcher_foreground.xml` | 108 dp 前景层，图形主要部分位于中心安全区。宿主的主题单色图标也复用此层 |

应用模块内其他使用相同资源的构建变体也可能随之改变。手动选取的五种可选图标、图标选择页示意图、商店素材及上游归属说明均保留。已有安装若启用了其他别名，更新后可能仍显示用户选择的图标。

## 验证记录

- 在临时工作目录验证补丁独立应用、反向还原及再次应用，文件内容一致。以独立临时 Git 索引从固定提交同时应用[隐私补丁](../hosts/mercurygram/privacy.patch)和品牌补丁，共 22 个不同目标文件，通过 `git diff --cached --check`。两份补丁逆向还原后索引与固定提交一致。
- 使用 Android Build Tools 36.0.0 的 `aapt2 compile` 分别编译新增资源和上游默认启动资源。取固定提交两份清单中的名称、图标及主模块的启动别名，构造精简资源测试清单。以 SDK 36、最低 API 24、目标 API 36 分别链接两套资源。使用 `dump badging`、`dump resources` 和 `dump xmltree` 核对两个名称均为 Fluxgram、启动别名指向原活动、普通和圆形图标各有 API 24 与 API 26 配置，前景路径与离线版一致。
- 这项检查未执行完整 Gradle 构建、真机安装或桌面渲染。发布前仍需核对最终合并资源、不同桌面的图标缓存和主题遮罩，尤其是 API 24–25 的密度选择及 API 33 以后的主题图标。应用名的使用和商店上架资格需另行核查。

在已应用补丁的宿主根目录，可以单独复跑资源编译。

```bash
out=$(mktemp -d)
"$ANDROID_HOME/build-tools/36.0.0/aapt2" compile \
  --dir TMessagesProj_App/src/main/res -o "$out/brand.zip"
```
