# 离线 APK 的软件物料清单

[生成器](../scripts/sbom.py)使用本项目源文件、带签名的离线 APK 和[同一 APK 的审查报告](apk-audit.md)，输出 CycloneDX 1.5 JSON。生成过程仅访问本地文件，无需账号和网络。

首次构建请按[离线指南](offline-guide.md#从源代码构建)一次完成构建和审查。以下步骤只用于复核已成功构建的包。先在项目根目录执行 `export FLUXGRAM_PREVIEW_APK='本次构建成功时打印的 APK 路径'`，将引号内文字换成实际路径。构建失败时请回到构建步骤，勿用旧包补做审查。

在 Bash 中整段执行。每次都会在 `build/` 下创建新目录，保留历史审查记录。审查需要 JDK 和 Android Build Tools，清单生成只用 Python 3 标准库。

```bash
(
set -eu
apk=${FLUXGRAM_PREVIEW_APK:?请先指定本次构建成功的 APK 路径}
if [[ ! -f "$apk" || ! -s "$apk" ]]; then
    printf '找不到有效的 APK，请核对本次构建的输出路径。\n' >&2
    exit 1
fi
mkdir -p build
out=$(mktemp -d build/sbom.XXXXXXXX)
python3 scripts/offline-review.py "$apk" "$out"
)
```

[审查脚本](../scripts/offline-review.py)对两次生成都用 `--audit` 指定本次报告，核对 APK、报告和清单应用组件的 SHA-256，再逐字节比较清单。单独使用生成器时省略该参数会读取仓库中的历史报告，摘要不匹配时生成器会拒绝输出。更换签名会改变 APK 摘要，须重新审查。使用相同 APK、审查内容和源码时，输出不含时间戳、随机 ID 或本机路径。

| 清单条目 | 摘要与许可范围 |
|---|---|
| Fluxgram Offline | 应用组件的 SHA-256 覆盖整个签名 APK。另列 DEX、证书及 GPL 许可文件的摘要。应用许可表达式表示本包需履行 GPL-2.0-or-later 与 MIT 的相关义务。版本来自同一工程的预览版清单。 |
| [Guard.java](../core/src/org/fluxgram/core/Guard.java) | 权限和审核逻辑使用 [NetGram 的 MIT 片段](../third_party/netgram/SOURCE.md)。 |
| [Inbox.java](../core/src/org/fluxgram/core/Inbox.java) | 排序和消息链接使用 [tg-digest 的 MIT 片段](../third_party/tg-digest/SOURCE.md)。 |
| [InboxReview.java](../core/src/org/fluxgram/core/InboxReview.java) | 未读整理的排序移植自 [tg-digest 的 review_chats](../third_party/tg-digest/SOURCE.md)。 |

三项移植以文件记录。组件摘要针对本地 Java 文件，版本字段对应上游提交，属性另列来源记录及许可文件的 SHA-256。两套上游程序及其 TypeScript 运行依赖均未随 APK 分发。清单不覆盖 Telegram、Mercurygram、系统框架、编译器和测试依赖。完整客户端需要单独核对最终 APK、JNI 库和 Gradle 解析后的依赖树。

生成器会比对审查报告与 APK 的摘要，核实 DEX 中存在三个移植类及离线入口，并逐字节核对 APK 中三份许可。构建时需使用与 APK 对应的源码，文件核对本身无法证明源码和字节码完全一致。

开发时用 137 类离线样包运行两次，输出逐字节一致。结果通过 [CycloneDX 1.5 官方 JSON Schema](https://github.com/CycloneDX/specification/blob/1.5/schema/bom-1.5.schema.json) 和配套 SPDX 定义校验。给早期 APK 传入新版审查报告时，脚本拒绝生成清单并返回非零状态。
