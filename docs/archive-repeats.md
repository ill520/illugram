# Telegram Desktop 归档中的重复文字提示

**采用独立 Java 8 实现，保留解析器原先接收的每一行。** 打开本地导出记录时，第二次及以后出现的同一条文字会显示“与未筛选列表第 N 条文字重复”。首条记录保持原样。搜索、跳转、统计、原文顺序、导入上限和界面外的消息预览均沿用已有行为。

## 对照 Archive-TG 原始源码

原作者为 Sergio Fernández Rubio（GeiserX，见上游 [CITATION.cff](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/CITATION.cff)）。对照提交 `b0313efac146d65e8ec5c30fbaeef0bccb8de620`。

| 上游文件 | 实际行为与取舍 |
|---|---|
| [importer.rs 第 295–317、342–365 行](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-import/src/importer.rs#L295-L365) | 无效消息按跳过计数，批量提交到归档库。这里只沿用稳定消息号的边界。 |
| [storage.rs 第 141–144、250–259 行](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-import/src/storage.rs#L141-L259) | 按账号、对话和消息号定位已有行，冲突调用合并。Desktop 文件的裸会话号可能重名或重用，因此本项目按一次解析中的单个会话对象隔离。 |
| [convert.rs 第 6–27 行](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-import/src/convert.rs#L6-L27) 与[第 218–263 行](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-import/src/convert.rs#L218-L263) | 上游对用户、群、频道做数字空间映射，并按编辑时间更新内容。本项目直接比较类型前缀和原始正整数串，不转换为 Telegram 在线对话号，也不修改记录。 |
| [conversion.rs 第 169–201 行](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-import/tests/conversion.rs#L169-L201) | 上游测试确认最新编辑可以替换旧正文，较早的版本可补空。对只读导出记录，这会丢失历史视图或改变原文位置。 |

本地核查的三个 Rust 文件摘要依次为 SHA-256 `99da3268c2e04ebc5e5da23968561753c3eee7c7a9b54556e45abd1806ad4e71`、`da95a3d35dca9e9e10973765f43a74ea5e2fb84d9b62fbcfe5a6ed340760a8c2`、`97a8154b66714bd495d80a5d45cbbb95bc80237f459bbae1bc1793b15bd72b62`。

上游 `rust/Cargo.toml:7`、`rust/crates/ta-import/Cargo.toml:5`、`pyproject.toml:12` 均写明 GPL-3.0-or-later，仓库含 GPLv3 正文。Fluxgram 新增代码按 GPL-2.0-or-later 授权。若复制或翻译上游受保护实现，整合发布至少应选择双方允许的 GPLv3，并保留版权、许可、修改标记和完整对应源代码。还要确认宿主和所有链接组件均允许该版本，单有 GPLv2 许可文本不足以确认。上游实质逻辑是数据库合并，直接移植不适配需求。本项目独立实现显示规则，不复制其源代码、测试或许可文本，新增源码沿用 Fluxgram 的 GPL-2.0-or-later。保留现有 NOTICE 中对行为参考的说明即可。

## 接入和误判边界

在[导入器](../android/src/org/fluxgram/ui/ExportReader.java)中调用[重复检测](../android/src/org/fluxgram/ui/ArchiveRepeats.java)，[阅读器](../android/src/org/fluxgram/ui/LocalArchive.java)标记重复出现的位置。

- 触发条件为同一会话对象、同一正数消息号、同一有效 Unix 时间、同一带类型前缀的原始 `from_id`、同一非空作者显示名与逐字符相等的完整可见文字。消息正文不做大小写折叠、空白裁剪或 Unicode 归一化。不同格式的富文本如产生相同可见文字，可以提示文字重复，不能据此判定附件、链接目标、实体或完整 JSON 一致。
- 缺失发送人标识、无有效 Unix 秒数、只有本地日期、正文或标签裁剪、剧透、重复关键字段、发送人和签名冲突时均不提示。某些实际重复会被有意漏报。无号、零号和超出正 int 范围的消息原本就在 `ExportReader.readEntry` 被跳过，此实现未改变这一策略，也没有按文字构造假号或删除任何已接收的记录。原有 64 MiB、300 个聊天、10,000 行、200 万字符、单条 16,384 字符等限制不变。
- 原始发送人标识只在解析阶段临时关联有效行。每个会话稳定排序后，在临时有序表中逐字段比较，记录首次出现的一基位置，之后释放映射。只留私有整数数组，每万行约 40 KB，另加数组头。不开启日志、持久化、导出、发送或网络。对每个会话最多进行 O(n log n) 次比较，不复制正文，单次比较仍受正文长度影响。
- `LocalArchive.ThreadWindow` 用已有的 `search.row(pos)` 查原始本地位置。只在消息副标题展示提示，筛选后仍指向未筛选列表首次出现的位置，不使用导出文件的 JSON 行号或在线消息定位。行号随会话对象一起销毁。没有追加跨会话计数，也不会利用搜索泄露未打开会话的提示。

## 本机复核

打开 [repeats.json](../examples/repeats.json)。列表有五行，第三行提示与第二行文字重复，第四行文字有修改，因此没有提示。搜索“横屏”后保留三行，重复提示仍指向未筛选列表中的第二行。

[测试](../android/test/org/fluxgram/ui/ArchiveRepeatsTest.java)另覆盖不同会话、不同来源、碰撞的文本哈希、缺失字段、隐藏内容、截断和一万行限制。
