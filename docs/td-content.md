# TDLib 会话和消息快照

本模块按固定的 `td/generate/scheme/td_api.tl` 映射，SHA-256 为 `69375dc681a4f43498849b14a1342baf89eb19363b83cd96f8922f4258d2069d`。对应类型为 user、basicGroup、supergroup、message、chat、MessageContent、TextEntityType。映射器不修改 JSON、读写磁盘或发起请求，也不会标记已读、保存草稿或发送消息。

## 接入约定

- 按账号和客户端实例分别存放缓存。把同一实例对应的 `user`、`basicGroup` 或 `supergroup` 附在聊天快照的 `_peer`。可把通知范围的 `scopeNotificationSettings` 放在 `_scope`。两项均为本地补充字段，不能原样提交给 TDLib。
- 先调用 `chat`，返回 null 时隐藏聊天并撤下已显示的历史。关联信息缺失、身份不匹配、秘密聊天、已知服务号、受限、受保护或开启自动删除的会话均不可见。缺失默认通知范围时无法推断静音。提及数取 `unread_mention_count`，没有把未读推断成待回复的依据，`reply` 固定为 false。
- 历史消息仅在所属会话仍可见、账号和客户端未变时传入 `row`。单条消息无法证明当前聊天保护设置，不能跳过会话检查。对隐藏消息，列表不显示预览内容，历史跳过 null 行。媒体和未知类型仅显示固定占位，不解析附件、说明、链接预览、隐藏网址或错误详情。普通文本最多 4096 个 UTF-16 单元，列表最多 320。行保留完整 TDLib 消息 ID，时间为毫秒。核心列表的 32 位 ID 容不下时置 0，不得用于推导原消息链接，回查应使用完整 ID。
- `canWrite` 只代表允许在本地起草普通文本。已存在原生草稿、缺少明确写权限、付费、频道、群发群、论坛及话题、慢速模式、匿名身份、受限成员等会导致拒绝。权限或草稿变更须立即停用编辑入口。发送前需由调用方重新核验当前会话、权限及用户操作。

## 宿主刷新清单

下表列出调用端需要消费的 TDLib 更新。字段为对应对象的缓存键，接收 null 时应清除旧值。异步结果返回时还需检查账号、实例和请求代次。

| 更新 | 刷新或失效操作 |
|---|---|
| updateAuthorizationState | 注销、关闭、切号后使旧缓存与待处理回调失效 |
| updateNewChat、updateUser、updateBasicGroup、updateSupergroup | 完整替换相应对象，按 type 中的 ID 重新绑定 _peer，重算可见性、标题、成员资格、费用、草稿权限与发送者名 |
| updateChatHasProtectedContent、updateChatMessageAutoDeleteTime | 更新 has_protected_content、message_auto_delete_time，立即复核列表和已打开历史 |
| updateChatPermissions、updateChatBlockList、updateChatViewAsTopics、updateChatMessageSender | 更新 permissions、block_list、view_as_topics、message_sender_id |
| updateChatActionBar、updateChatBusinessBotManageBar、updateChatDraftMessage | 更新 action_bar、business_bot_manage_bar、draft_message 和草稿关联 positions |
| updateChatTitle、updateChatLastMessage、updateChatPosition、updateChatAddedToList、updateChatRemovedFromList | 更新 title、last_message、positions、chat_lists 并重新排序 |
| updateChatReadInbox、updateChatUnreadMentionCount、updateMessageMentionRead | 更新 unread_count 和 unread_mention_count，使用 TDLib 给出的总数 |
| updateChatNotificationSettings、updateScopeNotificationSettings | 更新 notification_settings，按 use_default_mute_for 选择聊天或范围的 mute_for，定时到期后刷新 |
| updateNewMessage、updateMessageSendSucceeded、updateMessageSendFailed | 以完整消息替换对应行，发送结果按 old_message_id 移除旧行，再使用新 ID 和 sending_state |
| updateMessageContent、updateMessageEdited、updateDeleteMessages | 更新或移除对应历史行及最后一条预览，重新过滤，信息不全时先隐藏再重取 |

测试文件 `mobile/test/org/fluxgram/mobile/TdContentTest.java` 使用合成 JSON 与 Robolectric API 34，覆盖独立映射和权限判断。真实账号、消息收发与异步缓存刷新需要另行验收。
