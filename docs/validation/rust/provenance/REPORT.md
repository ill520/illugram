# 两个 Rust 包和钱包资源的来源与再分发授权

2026-12-26 核查。本文补充前一轮 Rust 依赖清单中三项待确认事项。范围限于指定版本的公开授权、文件来历和证据强度。

| 项目 | 已查证 | 建议采用的授权依据 |
|---|---|---|
| `tgrust` 0.1.0 | Mercurygram 未修改时的 rust-bundle 整目录与 Telegram 官方仓完全相同。本次排除 widget 又改动了 3 个文件 | 官方 Android 项目明确采用 GPL-2.0-or-later。保留原授权、标明这 3 处修改和日期，合并时可选择 GPLv3 |
| `gram-wallet` 0.1.0 | Mercurygram 该目录和实际工作文件均与官方版本相同 | 同一项目级 GPL-2.0-or-later 声明可为应用自有的适配代码补证。所依赖的 Wallet Engine、外来资源和补丁中的第三方部分需分别履约 |
| `wallet_trampoline.code` | 上游公开索引和 vendored 源码注释给出同一资源标识，索引明确链接源码。官方仓的 MIT 授权和本机附带文本完全一致 | TON Core 2026 MIT 明确允许复制、修改、分发、再许可和销售。保留版权行与完整条件。已找到公开源码和授权，尚未验证本地制品与该源码的编译等价性 |

## Telegram Android 的授权链

1. [Telegram 官方应用页的 Android 条目](https://telegram.org/apps#telegram-for-android) 写明 “Licensed under GNU GPL v. 2 or later.” 页面在同一段中指向 [DrKLO/Telegram](https://github.com/DrKLO/Telegram)。[原仓地址的 GitHub 元数据](https://api.github.com/repos/DrKLO/Telegram) 指向编号 13862381，[当前仓库](https://api.github.com/repos/TelegramMessenger/Telegram-Android) 的编号也为 13862381。保存了[官方页原文摘录](telegram-android-excerpt.txt)以便核对措辞。网页会更新，摘录的校验值只用于检验本次留档文件。
2. [官方源码树](https://github.com/TelegramMessenger/Telegram-Android/tree/8c194602663f87791137ef440ed42ab381e2820a/TMessagesProj/jni) 与 [Mercurygram 选用版本](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/jni) 的两个目录具有相同的 Git tree 标识。比对覆盖全部 12 个受版本管理的文件，包含清单、锁文件、工具链声明、源文件及适配补丁。官方[根 LICENSE](https://github.com/TelegramMessenger/Telegram-Android/blob/8c194602663f87791137ef440ed42ab381e2820a/LICENSE) 提供 GPLv2 全文，[BuildVars.java 头部](https://github.com/TelegramMessenger/Telegram-Android/blob/8c194602663f87791137ef440ed42ab381e2820a/TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java#L1-L4) 也写明 v2 or later。采用更新版本的依据来自官方项目声明。GitHub 自动识别的 GPL-2.0 标签或 GPL 附录中的示例都不足以单独判断能否选用更新版本。
3. 两个 Cargo 清单均未填写 license 字段。在所核对路径中，未发现限定为 GPLv2 单一版本、禁止商用或另行撤回再分发权限的声明。仍应在物料表中区分「清单未声明」和「依据官方项目声明得出的许可判断」。这项判断仅针对同源的官方应用代码，不自动覆盖所有 git 子模块或外部二进制。

| 目录 | 上游历史 | 官方与宿主共有 Git tree |
|---|---|---|
| [gram-wallet](https://github.com/TelegramMessenger/Telegram-Android/tree/8c194602663f87791137ef440ed42ab381e2820a/TMessagesProj/jni/gram-wallet) | 两个 .rs 文件均追到 [2026-10-13 的 13.0.0 提交](https://github.com/TelegramMessenger/Telegram-Android/commit/5e56d34341a6954ce0edba95848168ecaada8a17) | `0e8f7786e3888427fc9e58a616eb826a22c9b2be` |
| [rust-bundle](https://github.com/TelegramMessenger/Telegram-Android/tree/8c194602663f87791137ef440ed42ab381e2820a/TMessagesProj/jni/rust-bundle) | 入口文件追到 [2026-12-03 的 13.4.1 提交](https://github.com/TelegramMessenger/Telegram-Android/commit/f816ca5b092c3c0a6dd91532685c43e1c621f4be)，再由 [2026-12-08 的 13.4.5 提交](https://github.com/TelegramMessenger/Telegram-Android/commit/8c194602663f87791137ef440ed42ab381e2820a) 更新 | `a17f19a1b9ad6fcb550736f7b2d345ab95912018` |

本地相对该宿主提交调整的是 `rust-bundle/Cargo.toml`、`Cargo.lock` 和 `src/lib.rs`。应一并提供相应修改、可重建源码与必要的构建说明。不要把上表的未修改目录标识直接填成最终构建目录标识。若要进一步消除授权范围的争议，可请官方维护者将这两目录适用的版本范围写入清单或书面确认。本次未向任何人发消息。

## 钱包资源的源码与授权链

1. [实际 Wallet Engine 快照](https://github.com/dkaraush/wallet-engine/tree/5c65e47cb8d68727c20d89382d0bc51292486b9a) 中的 [wallet_code.rs 第 58 至 63 行](https://github.com/dkaraush/wallet-engine/blob/5c65e47cb8d68727c20d89382d0bc51292486b9a/vendor/ton/src/ton_wallet/wallet_code.rs#L58-L63) 同时列出资源名与公开标识。当前宿主的资源、声明文件和该段来源文件都与此快照的 Git blob 一致。
2. [TON 官方 ABI 索引](https://github.com/ton-blockchain/abis/blob/7dc57067d85c95dc25c09ccaaf108eaba62f6303/data/wallets/wallet_tg/info.toml#L5-L23) 第 13 行与上一步的注释标识逐字相同，第 8 行和第 22 至 23 行均指向 [WalletTrampoline.fif](https://github.com/ton-blockchain/tg-wallet-contract/blob/10a0d2b9e87bd0a5e9135c2431e3eb15c6a0485c/contracts/WalletTrampoline.fif)。[该仓 README](https://github.com/ton-blockchain/tg-wallet-contract/blob/10a0d2b9e87bd0a5e9135c2431e3eb15c6a0485c/README.md#L25-L29) 再次明确列出源码路径。索引仓的同名测试制品与源仓公开的 .boc 文件 Git blob 均为 `635ed83717dd657c5b2318234ee5d873c0fd3b2a`。
3. [TON Core 于 2026-08-27 首次发布的仓库](https://github.com/ton-blockchain/tg-wallet-contract/commit/10a0d2b9e87bd0a5e9135c2431e3eb15c6a0485c) 同时包含该源码和 [MIT LICENSE](https://github.com/ton-blockchain/tg-wallet-contract/blob/10a0d2b9e87bd0a5e9135c2431e3eb15c6a0485c/LICENSE)。许可文件的 Git blob 是 `37b521346de924d980680dbc0a95cfb289f8b9d1`，与本机 [wallet_v5_experimental.LICENSE](https://github.com/dkaraush/wallet-engine/blob/5c65e47cb8d68727c20d89382d0bc51292486b9a/vendor/ton/resources/ton_wallet_code/wallet_v5_experimental.LICENSE) 以及[本报告留存的 MIT 全文](TON-Core-MIT.txt) 一致。
4. 旧文件名有历史原因。[8 月 18 日的引入提交](https://github.com/i582/wallet-engine/commit/7f302e4161fef3cae7f9ac10fc7bb09582caffb3) 同时加入实验版 .code 和同名 LICENSE。[8 月 28 日的替换提交](https://github.com/i582/wallet-engine/commit/f232ccc5e84e1168840c2e6f6457c60a9b2b4913) 删除旧资源，新增 `wallet_trampoline.code`，沿用了旧许可文件名。当前资源授权取自第 2、3 步的官方来源和声明，旧文件名只用来解释历史。

**边界和选择**　未解包、执行或编译任何字节码。当前 53 字节的 .code 和另一仓库公开的 41 字节 .boc 是不同的文件对象。本次比对确认公开标识、指向的源文件和授权文本，不能证明二者内容等价。若发布流程要求有逐件对应证明，可索取维护者的来源说明或授权确认，或在取得证明前选择不分发该可选资源。任何重新分发仍须保留 TON Core 的 MIT 版权和许可条款。整个 Android 包的其他权利义务超出本次三项核查。

## 离线复核

在本目录执行 `python3 -B verify.py "$JNI"`，其中 JNI 指向所核对版本的 `TMessagesProj/jni`。脚本只读取本地 Git 对象编号、受跟踪文件的标识和指定的公开来源注释，检查[固定证据](evidence.json)、授权摘录与许可留档。已在指定快照通过。离线检查无法认证网页当前内容，若需重新核实，请使用上述官方页面和固定提交链接。
