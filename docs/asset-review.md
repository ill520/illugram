# ARM64 调试候选资源复核

**仍限内部验证。** 对 `build/candidate/Fluxgram-arm64-debug.apk`（SHA-256 `a42c2b64b04be77b347be0420f89b12cbe5c00a1572edf0801726a945623ce26`）直接读取并解压比对。新增证据见[逐文件记录](asset-proof.json)。本次选取 99 个文件，全部与本地 [Mercurygram de8f1c52](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main) 一致，也全部匹配 [Telegram Android 8c194602](https://github.com/TelegramMessenger/Telegram-Android/tree/8c194602663f87791137ef440ed42ab381e2820a/TMessagesProj/src/main) 同路径 Git blob。源码路径为 `TMessagesProj/src/main/` 加包内路径。记录中的 `also_at` 表示另一个已匹配的历史提交。此结果不能单独证明第三方原件授权。

## 字体

新增 7 份字体的版本级依据。用 fontTools 的最佳 Unicode 字符映射逐个展开组合字形，以默认实例的非空绘制指令、坐标和水平前进宽度比对。以下分子和分母分别为相同码位数及包内有轮廓的码位数。**七个文件的完整摘要均与对照件不同**，还需追溯转换和修改，变量轴的其他位置、提示和排版行为未由此验证。所有文件位于 `assets/fonts/`。

| 文件 | 对照和许可 | 比对结果与处理 |
|---|---|---|
| `ritalic.ttf`、`rmedium.ttf`、`rmediumitalic.ttf` | [Roboto 2.138 Android 发布包](https://github.com/googlefonts/roboto-2/releases/download/v2.138/roboto-android.zip) 与[同版 Apache 2.0](https://github.com/googlefonts/roboto-2/blob/ab4876f650a4aeb9b661c83fee47f908c739bb70/LICENSE) | 各 2,747/2,747。保留版权及许可，核对 NOTICE，标记修改。 |
| `rcondensedbold.ttf` | [Roboto Condensed 2.137，Apache 2.0](https://github.com/google/fonts/tree/55aaf47ca89416e720a2449368943ff87fb6d02a/apache/robotocondensed) | 878/878，处理同上。 |
| `rmono.ttf` | [Roboto Mono 3.000，Apache 2.0](https://github.com/google/fonts/tree/4df0b673c9b316ad5e8de8fa70b0768ab66c87d6/apache/robotomono) | 860/860。按该版核实修改和声明。 |
| `rmono_var.ttf` | [Roboto Mono 3.001，OFL 1.1](https://github.com/google/fonts/tree/b01086459d9d41ece904d39155b93f7bd3a676f2/ofl/robotomono) | 860/860。内嵌许可相符，须随附该字体的版权和 OFL。 |
| `mw_bold.ttf` | [Merriweather 2.002，OFL 1.1](https://github.com/google/fonts/tree/b848f42f0bc0a8bc53588c3688ca37890e1db0bd/ofl/merriweather) | 866/866。原版明确保留字体名 Merriweather。包内仍用该名，如属修改版，须核实改名或书面授权。 |

其余 4 份仍需补证。`mw_bolditalic.ttf` 2.101 和 `rextrabold.ttf` 3.009 仅核到署名和应用来源。[gram.ttf 13.0.0](https://github.com/TelegramMessenger/Telegram-Android/blob/5e56d34341a6954ce0edba95848168ecaada8a17/TMessagesProj/src/main/assets/fonts/gram.ttf) 与 [num.otf 12.7.0](https://github.com/TelegramMessenger/Telegram-Android/blob/63f86ef18436f84127519307e76f2b51e593b279/TMessagesProj/src/main/assets/fonts/num.otf) 已定位历史版本，两份都缺版权和许可字段。后者 OS/2 fsType 为 0x0100，标记不可子集化。前者 fsType 为零也不能证明再分发权。替换时要回归钱包金额与[迪拉姆符号 U+20C3](https://github.com/TelegramMessenger/Telegram-Android/blob/8c194602663f87791137ef440ed42ab381e2820a/TMessagesProj/src/main/java/org/telegram/ui/Wallet/GramWallet.java#L4103-L4108)，以及视频、故事和星币计数。

## OCR 权重

`assets/secureid_ocr_nn.dat` 的 Git blob 为 `ccab89e55470cec181f288c65fc62fb212992f18`，已匹配 [2018 年 4.9.0 版本](https://github.com/TelegramMessenger/Telegram-Android/blob/d073b80063c568f31d81cc88c927b47c01a1dbf4/TMessagesProj/src/main/assets/secureid_ocr_nn.dat)。[读取代码](https://github.com/TelegramMessenger/Telegram-Android/blob/8c194602663f87791137ef440ed42ab381e2820a/TMessagesProj/jni/secureid_ocr.cpp#L579-L614) 和 [GENANN 权重计算](https://github.com/TelegramMessenger/Telegram-Android/blob/8c194602663f87791137ef440ed42ab381e2820a/TMessagesProj/jni/genann.c#L90-L92) 对应 10×15 输入、90 个隐藏单元和 37 类输出。按小端双精度读取，全部 (151×90 + 91×37) = 16,957 个值有限，正好 135,656 字节。已确认版本和格式，GENANN 的软件许可未明确涵盖训练权重。仍需核实权重权利人、授权范围、可修改来源和训练或导出步骤。

## 钱包和表情

- 57 张 `assets/wallet_card_2d/` 也匹配 [13.1.0](https://github.com/TelegramMessenger/Telegram-Android/tree/4de548e79fed27f1a66fbdff84223321838fe925/TMessagesProj/src/main/assets/wallet_card_2d)。另核到 17 项 `assets/models/` 和 `res/raw/wallet_congrats.json` 的 Android 来源。尚缺设计原件、第三方输入与授权。本轮未核实合约重编和语音权重。
- 12 张 `assets/emoji/compound/` 均匹配 [Telegram 9.6.0 原目录](https://github.com/TelegramMessenger/Telegram-Android/tree/89b0e317534f614112751e0b5c0eabe8241599cd/TMessagesProj/src/main/assets/emoji/compound)，不能沿用表情包的授权推断。
- [Noto 旗帜说明](https://github.com/googlefonts/noto-emoji/blob/8998f5dd683424a73e2314a8c1f1e359c19e8742/third_party/region-flags/LICENSE)单列的十个两字母代码 AM、AZ、JE、KG、KZ、MD、MX、MY、RS、YT 均在 EPK3 的第 7 页（从 0 计）。[生成器](https://github.com/Mercurygram/TelegramEmojiGenerator/blob/7740271538999d1c38a2a5dad9c58be147eee331/src/com/thermatk/java/tgemoji/Main.java#L43-L114) 的 Noto 72 像素输入中无这十份同名 PNG，备用 Twemoji 文件的 Git 标识均与 [v14.0.2](https://github.com/twitter/twemoji/tree/7a3dad4a4da30497093dab22eafba135f02308e1/assets/72x72) 一致。这十项应优先核对 Twemoji 的 CC BY 4.0 署名及修改说明。尚未证明最终选材，仍需复核 3,605 项缩放、补图、装包及适用声明。
