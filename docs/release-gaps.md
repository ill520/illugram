# ARM64 调试候选的资源许可缺口

本表仅适用于 [APK 核对记录](validation/host/licenses.json)中 SHA-256 以 `a42c2b64b04be77b` 开头的候选包。建议继续限于内部验证。[资源清单](validation/host/final-assets.json)的 `apk.statuses` 记录 597 项内容一致，[声明清单](validation/host/notices.json)确认随包附有 24 份声明。文件一致能确认来源比对结果，仍需核实授权范围。下表包内路径默认省略 `assets/`。

| 核查项 | 已有证据 | 公开分发前待补 |
|---|---|---|
| 主应用字体 | 资源清单 `source_assets` 中的 11 份字体仅 `fonts/rmono_var.ttf` 内嵌 OFL 1.1。`fonts/gram.ttf`、`fonts/num.otf` 均缺版权和许可字段，后者还有禁止子集化标志。另见[字体署名](../third_party/host-notices/Supplement.md)。 | 优先确认这两份字体的权利人、原件与嵌入及再分发授权。将其余仅有署名的字体逐版对应到许可，核对修改和保留字体名条款。 |
| 证件识别模型 | `secureid_ocr_nn.dat` 为 135,656 字节，与上游比对件相同。[初查](host-licenses.md)记录 `jni/secureid_ocr.cpp` 的读取位置。 | 补齐该权重的作者、版本、许可覆盖依据和可修改来源，记录生成或转换步骤。 |
| 语音权重 | [语音核查](speech-assets.md)区分 Opus 构建输入与运行时下载。固定版 tinyasr 模型已有 GPL 声明。包内资产清单未列出 `tinylid.bin`、`silero_vad.onnx` 等下载件。 | 确认 Xiph 数据包中实际链接部分的许可范围。若提供下载或转发权重，逐版核实来源、摘要及条款，并比对 DRED 导出的 `weights_blob.bin` 与下发文件。 |
| 钱包合约 | [补充声明](../third_party/host-notices/Supplement.md)记录 Wallet Engine `5c65e47c`、`WalletTrampoline.fif` 和 TON 索引。[Rust 声明](../third_party/host-notices/Rust.txt)收录 `wallet_v5_experimental.LICENSE`。 | 列出实际链接的合约字节码和对应源码提交，记录工具版本、构建参数与重编比对结果，逐项确认许可覆盖。 |
| 钱包美术与三维资源 | 资源清单含 57 张 `wallet_card_2d/` 图片（如 `face_0_0.webp`）、动画 `res/raw/wallet_congrats.json` 和 17 个 `models/` 渲染文件（如 `coin_logo.binobj`、`diamond_ios/main.bin`）。 | 分组追溯设计原件、作者、导出工具和再分发条款。核对项目许可是否覆盖这些美术素材及第三方输入。 |
| 表情包与合成图片 | [素材来源](../third_party/host-notices/SOURCES.md)和[署名](../third_party/host-notices/ATTRIBUTION.md)列出 Twemoji、Noto Emoji、旗帜及生成工具。资源清单 `emoji` 记录 `emoji.pack` 内有 3,605 张 PNG，APK 还含 12 张独立图片，如 `emoji/compound/0_-1_0.png`。 | 补齐图标到上游版本及文件的对应表，记录缩放、补图和打包步骤。单独核实 12 张合成素材来源与授权，并按实际选用的旗帜核对例外说明。 |
