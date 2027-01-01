# netgram 来源与移植对照

来源为 [dm1tryG/netgram](https://github.com/dm1tryG/netgram/tree/53bf19ac87f09683f3e0ef95d486acd6c90f3f04) 的提交 `53bf19ac87f09683f3e0ef95d486acd6c90f3f04`。原文件按 [MIT](LICENSE) 授权。下列 TypeScript 片段从对应行直接摘录，供核对 Java 逻辑。实现差异见[移植记录](../../docs/digest-guard.md)。

## Guard.decide 对未配置聊天默认拒绝

[lib/allowlist.ts 第 39–41 行](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/allowlist.ts#L39-L41)

```ts
export function getPermission(chatId: string): Permission {
  return readAllowlist()[chatId] ?? { read: false, write: false, full: false };
}
```

## Guard.Level 保留递增权限

[lib/allowlist.ts 第 57–74 行](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/allowlist.ts#L57-L74)

```ts
export type Level = "off" | "read" | "write" | "full";

// Single escalating access level per chat: full ⊃ write ⊃ read. There is no
// write-without-read or full-without-write state.
export function setLevel(chatId: string, level: Level): AllowlistMap {
  const map = readAllowlist();
  if (level === "off") {
    delete map[chatId];
  } else {
    map[chatId] = {
      read: true,
      write: level === "write" || level === "full",
      full: level === "full",
    };
  }
  writeAllowlist(map);
  return map;
}
```

## Guard.decide 区分禁止、草稿和立即发送

[lib/tools.ts 第 194–212 行](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/tools.ts#L194-L212)

```ts
      if (!isWriteAllowed(id)) {
        throw new ToolError(
          `Chat ${id} is not write-allowed. Ask the human to enable Write on the Permissions page.`
        );
      }
      if (isFullAllowed(id)) {
        const message = await sendChatMessage(id, body);
        return {
          executed: true,
          message,
          note: "Sent immediately — this chat has 'full' access.",
        };
      }
      const draft = createMessageDraft(id, body);
      return {
        executed: false,
        draft,
        note: "Draft created. Awaiting human approval in the NetGram UI (Drafts).",
      };
```

## 按钮回调与发送使用同一写权限

[lib/tools.ts 第 262–276 行](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/tools.ts#L262-L276)

```ts
      if (isFullAllowed(id)) {
        const answer = await clickCallbackButton(id, msgId, btn.data);
        return {
          executed: true,
          buttonText: btn.text,
          answer,
          note: "Clicked immediately — this chat has 'full' access.",
        };
      }
      const draft = createClickDraft(id, msgId, btn.text, btn.data);
      return {
        executed: false,
        draft,
        note: "Click draft created. Awaiting human approval in the NetGram UI (Drafts).",
      };
```

## Guard.canApprove 排除已发送的草稿，重新核验当前写权限

[app/api/drafts/[id]/send/route.ts 第 22–29 行](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/app/api/drafts/%5Bid%5D/send/route.ts#L22-L29)

```ts
  if (draft.status === "sent") {
    return NextResponse.json({ error: "already_sent" }, { status: 409 });
  }
  // Re-check write permission at approval time — it may have been revoked after
  // the draft was created.
  if (!isWriteAllowed(draft.chatId)) {
    return NextResponse.json({ error: "chat_not_writable" }, { status: 403 });
  }
```
