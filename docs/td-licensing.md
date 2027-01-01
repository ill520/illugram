# TDLib 安卓端的源码与发行许可

核查对象为 `org.fluxgram.mobile` 的 arm64 构建。**独立客户端整体按 GPL-3.0-or-later 发行**，随包提供 [GPLv3 全文](../mobile/LICENSE)，各来源文件保留原有授权与署名。0.4.1 的签名包通过[APK 审核](validation/td-audit.json)和[原生库比对](validation/td-verify.json)。214 个 DEX 类，唯一申请的权限是联网。包内 `libtdjsonjava.so` 与这次编译的 ARM64 库相同。10 份许可文本与源码对应。另见[原生调用](validation/td-jni.txt)、[源码还原](validation/td-source-check.txt)和[含 APK 散列的物料清单](validation/Fluxgram-td.cdx.json)。每个新构建需重新核验。

## 进入客户端的代码

[打包脚本](../scripts/build-td.sh) 将 `core/src`、`android/src`、`preview/src`、`mobile/src`、`mobile/vendor` 编译进 DEX，使用 `preview/res`。共用代码中标注 GPL-2.0-or-later 的部分可以选用 GPLv3。移动端还有 GPL-3.0-or-later 文件。BoringSSL 固定版本采用 Apache-2.0，与 GPLv3 可组合。按 GPLv2-only 分发这份组合缺少许可依据。

| 组件 | 核查结果 | APK 内 `assets/fluxgram/` 下的材料 |
| --- | --- | --- |
| Fluxgram | 采用 GPLv3 或更高版本，保留各文件声明 | `GPL-3.txt` |
| NetGram、tg-digest | [Guard](../third_party/netgram/SOURCE.md)、[Inbox 与 InboxReview](../third_party/tg-digest/SOURCE.md) 的 MIT 移植，保留两位作者的版权及许可 | `netgram/LICENSE`、`tg-digest/LICENSE` |
| [TDLib 1.8.66][td]、JsonClient、JNI 桥 | Boost Software License 1.0。Aliaksei Levin、Arseny Smirnov，2014–2026。纯机器目标代码有例外，源码及 Java 封装须保留原声明和许可 | `tdlib/LICENSE_1_0.txt` |
| [SQLite 3.31.0 + SQLCipher 4.4.0 community][sqlite] | SQLite 原始代码有放弃版权声明。合并文件同时包含 ZETETIC LLC 的 BSD-3-Clause 代码，二进制随附材料须重现版权、条件和免责条款，禁止擅用作者名义背书 | `sqlcipher/LICENSE` 保留 2008 声明，`sqlcipher/NOTICE` 保留 2008–2013 声明 |
| [BoringSSL][ssl] | 以静态库作为 TDLib 的 OpenSSL 接口实现。该固定提交的根许可是 Apache-2.0。附录明确 Go 许可适用于部分 TLS 测试，保留上游完整文件 | `boringssl/LICENSE` |
| [Fiat-Crypto][fiat] | BoringSSL 内嵌的 Apache-2.0 代码。保留其独立许可摘要和作者表，完整条款见上一行 | `fiat-crypto/LICENSE`、`fiat-crypto/NOTICE` |
| Android NDK r27c | 静态 C++ 运行库、编译器运行时与启动对象。按保守范围保留 NDK 两份原始声明合集，含只在构建机使用的工具条款。合集不代表每个工具进入 APK | `android-ndk/NOTICE` |

用 Build Tools 35.0.0 的 AAPT2 在独立临时目录打包声明资源，解包后上述 10 份材料均与原文件逐字节相同。NDK 声明压缩后占 134,608 字节。这次资源检查没有编译客户端或生成签名发行包。

### 原生链路与边界

1. [固定源码脚本](../scripts/td-native.sh) 指向 TDLib `022d60202e446ad1287b9fb68e687c8a0760788b` 和 BoringSSL `3dc4b63808921e914a3fb1fa61869abc3938781b`。本地两棵 Git 树的跟踪文件与各自 HEAD 一致。`JsonClient.java`、TDLib 许可、BoringSSL 许可已逐字节核对。商业服务、应用商店及 Telegram API 使用条款需要另行核查。
2. [交叉构建脚本](../scripts/td-cross.sh) 选择 `TD_ANDROID_JSON_JAVA=ON`。[Android CMake][jni] 把 `example/java/td_jni.cpp` 编入 `libtdjsonjava.so`，链接 `Td::TdJsonStatic`。按 [TDLib CMake][graph] 依次到达 `tdjson_static`、`tdjson_private`、`tdclient`、`tdcore`，再引入 `tdmtproto`、`tdapi`、`tdnet`、`tddb`、`tdactor`、`tde2e`、`tdutils` 等目标。在固定源码的独立副本上运行同参数 CMake 3.22.1 配置。实际生成的 Ninja 链接规则列出 12 个 TD 静态库，共 550 个候选对象，另有 JNI 桥。对应的 551 个编译输入中，515 个带 Boost 许可头，1 个是 SQLite 合并源，35 个为待主机工具生成的源码。配置头中 `TD_HAVE_ABSL`、`TD_HAVE_CRC32C` 均为 0。最终保留范围受链接器裁剪影响。
3. `tddb/CMakeLists.txt` 依赖 `tdsqlite`。[SQLite 构建文件][sqlbuild] 直接编译 `sqlite/sqlite/sqlite3.c`，启用 `SQLITE_HAS_CODEC` 和 FTS5。合并源第 1168、21119、21123 行标出 SQLite、SQLCipher 及 community 版本。核对五处 ZETETIC 声明后，2008 版本出现两次，2008–2013 版本出现三次，条件与免责条款相同。只附上层 Boost 许可或只归为 SQLite 公有领域会漏掉 SQLCipher。
4. `tdnet` 引入 `libssl.a`、`libcrypto.a`，其他多个模块也引用后者。对本地 arm64 归档运行 `llvm-ar t`，38、370 个成员的文件名与出现次数分别吻合 BoringSSL `gen/sources.cmake` 中的 SSL 组及 CRYPTO、BCM 组和对应汇编源。BoringSSL 的 `crypto/curve25519/curve25519.cc`、`crypto/fipsmodule/ec/p256.cc.inc` 和 `gen/sources.cmake` 指向 Fiat。其 `README.chromium` 记录修订 `6ccc6638716d4632304baf1adbb5c47c3a12ea6f`。Go 测试、GoogleTest、benchmark、Wycheproof 测试向量没有作为这些库的运行时依赖列入。复用 Mercurygram 工作区下的静态库时，需单独证明归档来自同一固定源码和工具链。客户端不需要引入 Mercurygram 的 Java、资源或其余 JNI 子模块。
5. TDLib 使用 `find_package(ZLIB)`，`tdutils`、`tdnet`、`tdsqlite` 等引用解析结果。本次独立配置的缓存和 Ninja 链接行都选中 NDK 的 `sysroot/usr/lib/aarch64-linux-android/24/libz.so` 系统链接桩。运行时实现由设备提供，头文件版本 1.3.0.1 不代表设备版本。发布前核对目标缓存、链接参数及 ELF 的 `DT_NEEDED`。若改成静态 `libz.a`，应记录对应 zlib 源码和编译来源。zlib 许可要求保留源码声明、标注修改并正确标示来源，产品致谢属自愿。
6. `ANDROID_STL=c++_static` 对应 NDK `27.2.12479018` 的 `sysroot/usr/lib/aarch64-linux-android/24/libc++.a` 链接脚本，内容为 `INPUT(-lc++_static -lc++abi)`。Clang 的 `-###` 仅打印驱动命令，显示会搜索 `libunwind.a`、`libclang_rt.builtins-aarch64-android.a`，并使用 `crtbegin_so.o`、`crtend_so.o`。该 NDK 的 `libatomic.a` 提示实现已转入 builtins。LLVM 采用 Apache-2.0 WITH LLVM-exception，例外针对因编译嵌入目标文件的部分，允许免于第 4(a)、4(b)、4(d) 项要求。不能扩大到所有第三方代码或任意独立静态库。随包声明保留 NDK 的 `NOTICE` 与 `NOTICE.toolchain` 原文及旧版许可，覆盖运行库与头文件署名。
7. 主机端 `prepare_cross_compiling` 使用 [tl-parser][parser] 和 gperf 生成 API 与 MIME 转换文件。tl-parser 的源文件写明 GPL-2.0-or-later，独立可执行工具与安卓运行库分开。gperf 3.2.1 手册第 4.5 节《The Copyright of the Output》说明生成输出不因使用 gperf 而自动适用其 GPL 许可。源码快照应保留工具原始许可及生成输入。不要把主机工具或主机系统库列成手机端动态依赖。

## 发行前复核

本次静态核查所用文件的 SHA-256 如下。不同构建路径或工具参数可能影响归档字节。出现差异时应复核来源和构建记录。

| 文件 | SHA-256 |
| --- | --- |
| 本地 arm64 `libssl.a` | `6ce450158f59425ae52f9351f3fdcfef084a935fb0ef2c7ddacb4201fee80a77` |
| 本地 arm64 `libcrypto.a` | `6efd90de2721ad40d6a926b2059b884e20e8b5d8b287f59cc97929910939cc30` |
| NDK r27c `NOTICE` | `4d5224d1c0b54ffa88b0dc0088191638fdbb7227835095dfb98f7f66b416a323` |
| NDK r27c `NOTICE.toolchain` | `cbe3237be53c0a819f8df6aac5358fdee848eee3b6571b4e2ca20767ebd7465e` |

在 Fluxgram 根目录中，将 `TDROOT`、`SSL`、`APK` 分别设为该次 TD 构建目录、BoringSSL 源目录和已签名 APK。使用 Linux x86_64 的 NDK r27c。以下命令只读已有产物。

```bash
set -eu
NDK="$ANDROID_HOME/ndk/27.2.12479018"
LLVM="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
OUT="$TDROOT/android-arm64"
SO="$OUT/libtdjsonjava.so"
test "$(git -C "$TDROOT/src" rev-parse HEAD)" = 022d60202e446ad1287b9fb68e687c8a0760788b
test "$(git -C "$SSL" rev-parse HEAD)" = 3dc4b63808921e914a3fb1fa61869abc3938781b
git -C "$TDROOT/src" diff --exit-code --quiet HEAD --
git -C "$SSL" diff --exit-code --quiet HEAD --
cmp "$TDROOT/src/example/java/org/drinkless/tdlib/JsonClient.java" mobile/vendor/org/drinkless/tdlib/JsonClient.java
cmp "$TDROOT/src/LICENSE_1_0.txt" mobile/third_party/tdlib/LICENSE_1_0.txt
cmp "$TDROOT/src/sqlite/sqlite/LICENSE" mobile/third_party/sqlcipher/LICENSE
cmp "$SSL/LICENSE" mobile/third_party/boringssl/LICENSE
cmp "$SSL/third_party/fiat/LICENSE" mobile/third_party/fiat-crypto/LICENSE
grep -E '^(ZLIB_|OPENSSL_|ANDROID_STL|ANDROID_ABI|TD_ANDROID_JSON_JAVA)' "$OUT/CMakeCache.txt"
grep -E '^build libtdjsonjava.so:|^  LINK_LIBRARIES = .*libtdjson_static' "$OUT/build.ninja"
"$LLVM/bin/llvm-readelf" -dW "$SO"
python3 scripts/verify-td.py "$APK" "$SO"
python3 - "$APK" "$NDK" <<'PY'
import pathlib, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as apk:
    prefix = "assets/fluxgram/"
    for lib in ("netgram", "tg-digest"):
        assert apk.read(prefix + lib + "/LICENSE") == pathlib.Path("third_party", lib, "LICENSE").read_bytes()
    data = apk.read(prefix + "android-ndk/NOTICE")
    for name in ("NOTICE", "NOTICE.toolchain"):
        assert pathlib.Path(sys.argv[2], name).read_bytes() in data
PY
```

[验证脚本](../scripts/verify-td.py) 核对本地原生库与 APK 内库字节、原生依赖白名单、[十份许可及通知的摘要](../mobile/notices.sha256)、目录清单和 APK 中的原文。增加或删除材料时需要同步审查。未剥离符号、链接映射、归档成员清单和构建日志可用于核验静态依赖。已剥离 ELF 的动态依赖表无法单独证明静态源码来源。

**对外提供 APK 时请同时提供该版完整对应源码。** 推荐同一下载位置提供无需付费的源码包，包括 Fluxgram 源码和资源、MIT 来源记录、固定上游源码及适用许可证、实际改动、生成输入、构建安装脚本和版本说明。记录 SDK、NDK、CMake、gperf 及编译参数、生成物和最终 APK 的 SHA-256。根据 GPLv3 第 6 节选择合适的提供方式并维持访问。依赖外部源码位置时须有明确获取路径并确保其持续可用。提交号、二进制哈希、APK 内许可文本都不能单独替代这一义务。若产品交付触发安装信息义务，另行提供适用信息。源码包应排除账号数据、开发者凭据及签名私钥。

本文未审计法律权属、所有生成表的数据来源或已公开发行渠道，也未证明既有归档可逐字节重现。发布前还应复核旧版 SQLite / SQLCipher 的维护情况和上游安全更新。

[td]: https://github.com/tdlib/td/tree/022d60202e446ad1287b9fb68e687c8a0760788b
[jni]: https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/example/android/CMakeLists.txt
[graph]: https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/CMakeLists.txt
[sqlbuild]: https://github.com/tdlib/td/blob/022d60202e446ad1287b9fb68e687c8a0760788b/sqlite/CMakeLists.txt
[sqlite]: https://github.com/tdlib/td/tree/022d60202e446ad1287b9fb68e687c8a0760788b/sqlite/sqlite
[parser]: https://github.com/tdlib/td/tree/022d60202e446ad1287b9fb68e687c8a0760788b/td/generate/tl-parser
[ssl]: https://github.com/google/boringssl/tree/3dc4b63808921e914a3fb1fa61869abc3938781b
[fiat]: https://github.com/google/boringssl/tree/3dc4b63808921e914a3fb1fa61869abc3938781b/third_party/fiat
