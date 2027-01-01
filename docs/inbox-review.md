# 未读整理建议

[InboxReview](../core/src/org/fluxgram/core/InboxReview.java) 为普通聊天简报提供一份本地候选列表。例如，某个聊天显示“42 条未读 · 2 次提及 · 已静音”。提及和未读数分别取自聊天计数，不把两者相加。最后一条消息的时间只用于排序，不能说明未读持续了多久。列表不评价重要性，也不会判断某人是否需要回复。

## 只读范围

- 在界面线程调用 `InboxReview.candidates(desk, owner)`。`owner` 为稳定账号 ID，传 `0` 表示当前加载的全部账号。导入归档走独立的按日简报，界面不应对 `LocalArchive` 调用此方法。
- 候选必须是 `desk.chats()` 中当前有效的原对象，账号槽位有效、聊天可用、已获简报读取授权、有未读或未读提及，并且未标为待办。静音聊天保留。读不到授权或标记状态时跳过对应条目。
- 返回只读的 `List<InboxReview.Item>`。每项的 `chat` 指向已有会话，`reason` 只列计数和静音状态。算法不读取标题、预览、正文、回复标志或草稿，不访问网络或模型，不更改已读、静音、权限或待办状态。
- 在刷新、切号、撤权或标记变化后丢弃旧列表。仅在用户手动选择后，用当前账号范围和原对象调用 `InboxReview.eligible(desk, owner, item.chat)` 复核，并由宿主核对当前登录账号。复核失败就刷新，避免把已标记条目再次切换为未标记。批量操作沿用同账号限制，在实际提交前对每项复核。

## 来源与改动

移植自 [tg-digest 0.7.1](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/package.json) 的提交 `4010a4191bed959a96c813953771cc674dddd086`。版权所有 © 2026 Ikromjon Ochilov，保留 [MIT 许可原文](../third_party/tg-digest/LICENSE)。本地源码包的 Git 提交标记与固定版本一致，包内 `src/tools.ts` 的 SHA-256 为 `7d4ee56423cdf6159805b42324051bc6969213df3ea8565f3e91c8ab62a06a1d`。

| 上游实现 | 本地实现 |
| --- | --- |
| [review_chats 的 backlog 排序](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/tools.ts#L557-L575) | 沿用未读总数降序。范围扩至已授权普通聊天，排除没有未读和提及的行。取当前内存快照，不保留上游的半小时分页缓存。 |
| [可读会话的未读排序](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/tools.ts#L342-L352) | 未读总数相同时，依次按提及数降序、未静音在前、最近消息在前排序。缺失或非正时间按零处理。最后按账号 ID 和有符号会话 ID 数值升序消除并列。 |
| [整理流程](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/skills/organize/SKILL.md#L8-L11) 和 [事实摘要](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/tools.ts#L630-L639) | 使用现有元数据给出理由，保留用户确认环节。省略成员查询、聊天采样、推断发言习惯、归档、退群和远程修改。 |

## 离线复核

在项目根目录用支持 `--release 8` 的 JDK 运行[独立测试](../core/tests/InboxReviewTest.java)。

```sh
out="$(mktemp -d)"
javac --release 8 -encoding UTF-8 -d "$out" core/src/org/fluxgram/core/*.java core/tests/InboxReviewTest.java
java -cp "$out" InboxReviewTest
```

测试使用虚构会话和拒绝任何写入的设置存储，覆盖排序、仅有提及、跨账号同一会话号、撤权、失效引用、读取失败、已标记、不可用聊天、原收件箱顺序和草稿保持不变。
