# Fluxgram 精简候选的第三方软件与字体

本清单按 Mercurygram 开发提交 [de8f1c52](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf) 加 Fluxgram 修改的 Android ARM64 构建输入整理。工具链和多平台声明保留的范围较宽。各自版权和许可按原文件适用。通用文本只合并排版差异，另保留组件与来源文件名。

- [Gradle 依赖与版权行](Gradle.txt)列出外部 AAR 及 JAR 的声明。jsr305 里的四个并发注解由 Brian Goetz 署名，采用 [CC BY 2.5](https://creativecommons.org/licenses/by/2.5/)。OkHttp 自带的公共后缀列表另有 MPL 声明。
- [原生库](Native.txt)包括 WebRTC、RNNoise、Opus、FFmpeg、tgcalls、whisper.cpp、TDLib、BoringSSL、SQLite、FAST-EDGE、GENANN 等项目的声明。TDLib 的部分文件标明 Copyright Aliaksei Levin (levlam@telegram.org), Arseny Smirnov (arseny30@gmail.com) 2014-2026，采用 Boost Software License 1.0。语法高亮使用 [PrismJS 1.29.0](https://github.com/PrismJS/prism/tree/v1.29.0) 等输入，Telegram 的语法生成脚本修改 CSS 别名拼接并引入本地补丁。PrismJS 与 libprisma 的 MIT 声明见同一文件。
- [Rust 依赖](Rust.txt)包含 ARM64 目标库和源文件附加声明。标准库的跨平台声明另见 [Rust 1.99.1](Rust-stdlib.txt)。UniFFI 的三个目标包提供逐版本源码链接，适用 [MPL 2.0](MPL-2.0.txt)。通用 Apache 许可见 [Apache 2.0](Apache-2.0.txt)，包括 crc-catalog 2.5.0 和 ton_core 0.1.4 允许选择的 Apache 2.0。
- [Telegram Android 项目](https://telegram.org/apps#telegram-for-android)声明 “Licensed under GNU GPL v. 2 or later.” 未改的 gram-wallet 和修改前的 rust-bundle 目录与[官方源码](https://github.com/TelegramMessenger/Telegram-Android/tree/8c194602663f87791137ef440ed42ab381e2820a/TMessagesProj/jni)相同。Fluxgram 于 2026 年 12 月 26 日调整 rust-bundle 的 Cargo.toml、Cargo.lock 和 src/lib.rs，移除网页小组件依赖。GPL 第 2 和第 3 版全文收录于 [Rust 声明](Rust.txt)。外部组件各自保留许可。
- [Wallet Engine](https://github.com/dkaraush/wallet-engine/tree/5c65e47cb8d68727c20d89382d0bc51292486b9a) 包含修改版 ton 0.1.3。TON Core 2026 的 MIT 全文收录于 Rust 声明的 wallet_v5_experimental.LICENSE 条目。[TON 官方索引](https://github.com/ton-blockchain/abis/blob/7dc57067d85c95dc25c09ccaaf108eaba62f6303/data/wallets/wallet_tg/info.toml#L8-L23)列出 [WalletTrampoline 源码](https://github.com/ton-blockchain/tg-wallet-contract/blob/10a0d2b9e87bd0a5e9135c2431e3eb15c6a0485c/contracts/WalletTrampoline.fif)及其[授权](https://github.com/ton-blockchain/tg-wallet-contract/blob/10a0d2b9e87bd0a5e9135c2431e3eb15c6a0485c/LICENSE)。对应关系依据上游标识，未核实本地字节码的构建等价性。
- [tinyasr](https://github.com/dkaraush/tinyasr/tree/70dc7786290e6481693242ab9f296b6e446576e1) 与 [tinylid](https://github.com/dkaraush/tinylid/tree/64739ceb84a49d2b57bf2b017ac5a70cb6659a4f) 的固定代码采用 GPL-3.0-or-later。tinyasr 上游提及 [YODAS v3](https://huggingface.co/datasets/espnet/yodas3)（ESPnet，[CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)）、[Silero VAD](https://github.com/snakers4/silero-vad)（MIT）和乌兹别克语合作方 [kotib.ai](https://kotib.ai/)。在线取得的模型按其对应版本另行适用授权。

## 主应用字体

以下版权行来自字体内部记录。另见 [SIL Open Font License 1.1](emoji/Noto-OFL.txt) 的通用条款、[数学字体与图形声明](ATTRIBUTION.md)。本节仅转录可读取的署名，个别文件没有内嵌授权字段。

- mw_bold.ttf — Copyright 2016 The Merriweather Project Authors (https://github.com/EbenSorkin/Merriweather), with Reserved Font Name "Merriweather".
- mw_bolditalic.ttf — Copyright 2024 The Merriweather Project Authors (https://github.com/EbenSorkin/Merriweather4) with Reserved Font Name "Merriweather".
- rcondensedbold.ttf, ritalic.ttf, rmedium.ttf, rmediumitalic.ttf — Copyright 2011 Google Inc. All Rights Reserved.
- rextrabold.ttf — Copyright 2011 The Roboto Project Authors (https://github.com/googlefonts/roboto-classic)
- rmono.ttf, rmono_var.ttf — Copyright 2015 The Roboto Mono Project Authors (https://github.com/googlefonts/robotomono)

rmono_var.ttf — This Font Software is licensed under the SIL Open Font License, Version 1.1. This license is available with a FAQ at: https://openfontlicense.org
