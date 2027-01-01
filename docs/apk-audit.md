# APK 与 Android 依赖复核

**本页的 APK 快照对应 0.4.1 离线版。** 两个完整宿主在本页按源码声明比较，独立于整包验收记录。下文的分发器 AAR 来自 Maven Central，未装进离线预览包。完整客户端的发行许可、签名身份、设备兼容性和实际通信范围仍需单独核验。

## 复现

在本仓库根目录运行。需要 Python 3、JDK 和 Android SDK Build Tools 35.0.0 或兼容版本，设置好 `ANDROID_HOME`，可用 `BUILD_TOOLS` 覆盖版本号。脚本仅读本地文件，不执行 Gradle，不访问账号。

离线版首次构建按[离线指南](offline-guide.md#从源代码构建)执行。复核已成功构建的包按[物料清单指南](sbom.md)明确指定同一份 APK。下面的命令只适用于另行取得签名的完整客户端包，运行前将占位路径换为本次候选及对应源码。

```sh
python3 scripts/audit-apk.py /path/to/Fluxgram.apk --profile client \
  --source /path/to/Mercurygram
```

`--source` 可省略或重复。脚本输出 JSON，返回 0 表示所选模式的硬性检查通过，1 表示有不符项，2 表示工具、签名、解析或输入错误导致未完成。请同时检查报告中的包名、证书 SHA-256、权限、清单推送标记、类前缀计数及内嵌压缩包。签名通过只说明包签名有效，发布者还要核对预期证书。

| 离线预览包快照 | 实测结果 |
|---|---|
| SHA-256 | `2904e82da9425bb501eff8e445f588fb0931fd10c95e36e4899a82212a1d35e5` |
| 应用与签名 | `org.fluxgram.preview`，本地测试签名验证通过，重新签名后散列会变 |
| DEX 与权限 | 1 个 DEX，137 个类全部位于 `org.fluxgram`，请求权限 0 项，清单未命中所查推送标记 |
| 第三方内容 | 未发现嵌套 APK、JAR、AAR，3 份许可与仓库逐字节一致。UnifiedPush、Google SDK、MapLibre、Stripe 类计数均为 0 |
| 16 KB 对齐 | ZIP 对齐检查通过。没有动态库，ELF 段检查不适用 |
| 反例 | 对同一包指定 `--profile client` 返回 1，缺少联网客户端应有的权限、原生库和两个宿主许可路径 |

### 完整客户端验收要点

- `client` 模式面向含原生库的单 APK，要求联网权限、非预览包名、原生库及 `assets/fluxgram/{netgram,tg-digest}/LICENSE`。分包、AAB、DEX 041 容器不在当前范围。DEX 035 至 040 读取类定义，不把仅有的引用算成打包类。R8 可能改变类名，`fluxgram_activity` 和包前缀统计须配合 mapping、调用入口和实际启动复核。清单标记及三方类命中供人工审查，不自动决定许可结论。
- `zipalign -c -P 16 4` 检查容器布局。另对 `lib/arm64-v8a/*.so`、`lib/x86_64/*.so` 读取 ELF64 程序头。每个 `PT_LOAD` 都要求 `p_align` 为不小于 16384 的 2 的幂，且文件偏移和虚拟地址对 `p_align` 同余。查看 `native_libraries` 中每段的索引、偏移、地址和对齐值，空值代表未检查或解析失败，结合 `errors` 判断。`elf_16k_checked` 是已解析的库数。无对应 ABI 时不能据此推断其兼容性。
- 用 NDK 27.2.12479018 的两种 ABI 作独立验证。各自的 `libc++_shared.so` 均有 4 个通过的 16 KB 段，API 24 的 `libc.so` 链接桩各有 4 个 4 KB 段被拒绝。只在内存中把末段改为 4 KB 或令其虚拟地址与偏移不同余，两类故障均检出。尚未用完整 APK 或 16 KB 页设备测试安装、加载与冷启动。参见 [Android 官方指南](https://developer.android.com/guide/practices/page-sizes)。
- 分发前核实目标变体的 `RuntimeClasspath`、本地库和对应源码，检查最终合并清单及是否保留赞助消息等要求。源码声明、包内类名和实际运行时访问是三个不同证据层次。详见工程包 `docs/foss.md`。

## 两个宿主的直接依赖

下表是安装补丁之前的对照。工程包 `docs/validation/direct-dependencies.json`中，官方主模块共 51 项，Mercurygram 共 36 项，后者移除了内置 FCM 分发器。

`direct_declarations` 列出两个主模块 `TMessagesProj`、`TMessagesProj_App` 的 Groovy 构建脚本中可直接读取的单行 `api`、`implementation`、`runtimeOnly` 坐标及行号，包含平台 BoM。忽略注释，不解析变量值、项目依赖、插件、其他变体、动态表达式、传递依赖或最终版本冲突。下表按匹配声明行数统计。

| 固定快照 | 直接坐标 | 值得单独审查的内容 |
|---|---:|---|
| [官方 4a0740d](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/build.gradle#L50-L124) | 51 | 10 项 GMS，4 项 Firebase 含 BoM，另有 ML Kit、Play Integrity、Billing、reCAPTCHA、Stripe |
| [Mercurygram de8f1c5](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/build.gradle#L49-L115) | 37 | 未匹配直接 GMS 或 Firebase 坐标。保留 Stripe，另有 MapLibre 13.8.0、UnifiedPush connector 3.3.6、embedded-fcm-distributor 3.1.0 |

## UnifiedPush embedded-fcm-distributor 3.1.0

从 Maven Central 读取精确版本的 [AAR][aar]、[源码包][src]、[POM][pom]、[Gradle 元数据][module]。AAR 和源码包实测 SHA-256 均与元数据一致。

| 文件 | 字节数 | SHA-256 |
|---|---:|---|
| AAR | 64069 | `a2e730e33c54a5d59141ac6657b6969375c91e27f64ae9299fab2275e4707291` |
| sources.jar | 14193 | `5b483568a352ccd89c31c8ab1e4f981897db5b2661f27635651c0f8bc5ba9e8f` |

- AAR 的 `classes.jar` 有 39 个类，均为该分发器命名空间，未见打包 GMS/Firebase SDK 类或原生库。POM 直接声明 Kotlin 标准库 2.3.0 和协程 core-jvm 1.10.2。AAR 的清单查询 `com.google.android.gms`，并注册受 `com.google.android.c2dm.permission.SEND` 保护的导出接收器。`Constants.kt` 第 34 行指定目标包，`MessengerIpcClient.kt` 第 38、117 行设置目标并绑定服务。设备装有兼容服务且启用该路径时可借助 IPC 注册推送。未连接推送服务或测量流量。
- **许可存在版本差异。** [3.1.0 标签根许可证][taglicense]写 LGPL-2.1，同标签[发布配置][publication]和 POM 写 Apache-2.0。AAR 及源码包内未见独立 LICENSE。维护者在[问题 2][issue]回应后于 2026-11-04 [将主线许可改为 Apache-2.0][fix]。源码包 13 个 Kotlin 文件与标签及修正提交中的对应文件分别逐字节匹配。没有从源码重建 AAR，无法证明二进制可重现或断言旧包的追溯授权。发布时优先固定许可一致、与宿主兼容的来源，或去除该分发器并测试外部分发器方案。

可在空目录中下载上方 AAR、源码包、[3.1.0 标签压缩包][tagzip]和[修正提交压缩包][fixzip]后复核。下例为本地读取，两个仓库压缩包分别命名为 `tag.zip` 和 `fix.zip`。

```python
from hashlib import sha256
from io import BytesIO
from pathlib import Path
from zipfile import ZipFile

base = "embedded-fcm-distributor-3.1.0"
for suffix in (".aar", "-sources.jar"):
    data = Path(base + suffix).read_bytes()
    print(suffix, len(data), sha256(data).hexdigest())
with ZipFile(base + ".aar") as aar:
    print(aar.read("AndroidManifest.xml").decode())
    with ZipFile(BytesIO(aar.read("classes.jar"))) as jar:
        print(sum(n.endswith(".class") for n in jar.namelist()))
with ZipFile(base + "-sources.jar") as src:
    files = [n for n in src.namelist() if n.endswith(".kt")]
    for archive in ("tag.zip", "fix.zip"):
        with ZipFile(archive) as tree:
            matches = sum(any(p.endswith("/" + n) and tree.read(p) == src.read(n)
                              for p in tree.namelist()) for n in files)
            print(archive, matches, len(files))
            for path in tree.namelist():
                if path.endswith("/LICENSE"):
                    print(tree.read(path)[:110])
```

[aar]: https://repo.maven.apache.org/maven2/org/unifiedpush/android/embedded-fcm-distributor/3.1.0/embedded-fcm-distributor-3.1.0.aar
[src]: https://repo.maven.apache.org/maven2/org/unifiedpush/android/embedded-fcm-distributor/3.1.0/embedded-fcm-distributor-3.1.0-sources.jar
[pom]: https://repo.maven.apache.org/maven2/org/unifiedpush/android/embedded-fcm-distributor/3.1.0/embedded-fcm-distributor-3.1.0.pom
[module]: https://repo.maven.apache.org/maven2/org/unifiedpush/android/embedded-fcm-distributor/3.1.0/embedded-fcm-distributor-3.1.0.module
[taglicense]: https://codeberg.org/UnifiedPush/android-embedded_fcm_distributor/src/tag/3.1.0/LICENSE
[publication]: https://codeberg.org/UnifiedPush/android-embedded_fcm_distributor/src/tag/3.1.0/embedded_fcm_distributor/build.gradle#L94
[issue]: https://codeberg.org/UnifiedPush/android-embedded_fcm_distributor/issues/2#issuecomment-27196338
[fix]: https://codeberg.org/UnifiedPush/android-embedded_fcm_distributor/commit/2fe24cc532047a96003ace4b3c7446278c0bc508
[tagzip]: https://codeberg.org/UnifiedPush/android-embedded_fcm_distributor/archive/3.1.0.zip
[fixzip]: https://codeberg.org/UnifiedPush/android-embedded_fcm_distributor/archive/2fe24cc532047a96003ace4b3c7446278c0bc508.zip
