# tg-digest 来源与移植对照

来源为 [Ikromjon1998/tg-digest](https://github.com/Ikromjon1998/tg-digest/tree/4010a4191bed959a96c813953771cc674dddd086) 的提交 `4010a4191bed959a96c813953771cc674dddd086`。原文件按 [MIT](LICENSE) 授权。下列 TypeScript 片段从对应行直接摘录，供核对 Java 逻辑。实现差异见[移植记录](../../docs/digest-guard.md)。

## Inbox.compare 按提及优先级和时间倒序排序

[src/tools.ts 第 347–352 行](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/tools.ts#L347-L352)

```ts
        readable.sort(
          (a, b) =>
            b.unreadMentions - a.unreadMentions ||
            Number(a.muted) - Number(b.muted) ||
            (b.lastMessageDate ?? 0) - (a.lastMessageDate ?? 0),
        );
```

## InboxReview.candidates 按积压数量列出整理建议

[src/tools.ts 第 567 行](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/tools.ts#L567) 以未读数降序排列。数量相同则沿用上方提及、静音和时间顺序，最后按账号和会话号排序。参见[未读整理建议](../../docs/inbox-review.md)。

```ts
            if (args.sort === "backlog") sorted.sort((a, b) => b.unreadCount - a.unreadCount || a.id.localeCompare(b.id));
```

## Inbox.messageLink 构造原消息链接

[src/format.ts 第 226–231 行](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/format.ts#L226-L231)

```ts
export function messageLinkBase(chat: ChatInfo): string | undefined {
  if (chat.kind !== "channel" && chat.kind !== "supergroup") return undefined;
  if (chat.usernames[0]) return `https://t.me/${chat.usernames[0]}/`;
  const raw = chat.id.startsWith("-100") ? chat.id.slice(4) : undefined;
  return raw ? `https://t.me/c/${raw}/` : undefined;
}
```
