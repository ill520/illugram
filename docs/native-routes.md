# Android 原生入口与授权边界

**代理方案可以按账号分开保存，宿主代理会影响全部账号。** Mercurygram 的 8 个账号槽属于客户端实现，实际可登录数量取决于版本及服务端响应。离线工作台只处理本地数据。下表的“宿主”指上游已有页面，“已接入”指 illgram 现有源码路径，“规划”指尚未接通的工作台操作。复核仅用静态源码和官方资料，未登录账号、代用户操作或验证真机行为。

源码基准为 [Mercurygram de8f1c5](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram)。下列 Java 类均相对此目录，行号取固定提交，省略文件扩展名。当前离线控制台另见[操作说明](control-guide.md)。illgram 路径相对项目根目录。

## 账号和网络

| 事项 | 真实入口与依据 | 当前边界 |
| --- | --- | --- |
| 打开工作台 | 聊天列表「⋮」顶部的「增强功能」和「AI」。由 DialogsActivity.showItemOptions 调用 IllgramMenuActivity。 | 原生菜单接入已通过源码检查。筛选只改变显示范围，审批和填入仍复核当前账号。 |
| 增强功能 | 工作台列表预览、收件箱、搜索、简报、待办与稍后看、本地归档。 | 只在主动选择归档时打开系统选择器。 |
| AI | 控制台默认关闭。打开后可筛选账号、管理聊天授权、审核待审批草稿。 | 不会自动授权、读取其他应用、调用外部模型或发送。关闭后仍可手动操作。 |
| 添加账号 | 设置搜索“添加另一个账号”，`ui/ProfileActivity.SearchAdapter.onCreateSearchArray` 第 15509–15523 行寻找空槽并打开 `LoginActivity(freeAccount)`。 [UserConfig](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/messenger/UserConfig.java#L30-L31) 默认与最大槽均为 8，`getMaxAccountCount()` 也返回 8。 | **宿主**。用户逐个完成登录验证。官方说明为[普通版 3 个不同号码](https://telegram.org/blog/themes-accounts)、[Premium 可加第 4 个](https://telegram.org/blog/700-million-and-premium)。[官方 Android 固定版](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/src/main/java/org/telegram/messenger/UserConfig.java#L125-L127) 第 28–29 行常量为 3 和 4，Premium 分支却返回 5。界面应依实际可用槽及登录结果显示，不承诺 5 或 8 个可用名额。 |
| 代理 | 设置 → 数据与存储 → 代理。`ui/SettingsActivity` 第 923 行、`DataSettingsActivity` 第 558 行进入 `ProxyListActivity`，新增或编辑由 `ProxySettingsActivity` 处理。设置搜索项为 `tg://settings/data/proxy`。 | **宿主全局生效**。[ConnectionsManager.init](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/tgnet/ConnectionsManager.java#L677-L689) 读取同一个 `mainconfig`。[setProxySettings](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/tgnet/ConnectionsManager.java#L1041-L1082) 经 Tor 检查后遍历所有槽位。底层接口含账号参数，现有设置页仍只选一套。离线逐账号保存方案不会改变连接。逐账号同时生效仅属**规划**，原生更改前应说明影响全部账号。 |

## 聊天与资料

| 事项 | 真实入口与依据 | 授权与结果 |
| --- | --- | --- |
| 加群或频道 | 公开页面 `ui/ChatActivity` 第 8794 行附近的底部加入按钮。邀请链接由 `ui/LaunchActivity` 检查，再显示 `ui/Components/JoinGroupAlert`，按 `request_needed` 分支处理。 | **宿主**。工作台直达仅属**规划**。明确当前账号、目标、费用及审核条件，由本人单项确认。[请求已提交](https://core.telegram.org/api/invites#join-requests)仍需等待管理员决定。无效、过期或受限时停止。 |
| 修改个人简介 | 设置 → 编辑个人资料 → 简介。 `ui/SettingsActivity` 第 911 行与 `ProfileActivity` 第 17353 行都打开 `UserInfoActivity`。其 `processDone` 第 669–705 行用当前账号提交 `about`，可能同时提交姓名。 | **宿主**。工作台修改仅属**规划**。[onFragmentDestroy](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/ui/UserInfoActivity.java#L102-L112) 在尚未保存时调用 `processDone(false)`。离开可能保存，入口应只打开页面，禁止自动预填或承诺返回即取消。 |
| 单条回复 | 在原聊天选消息 → 回复。`ui/ChatActivity` 第 35426–35454 行的 `OPTION_REPLY` 调用 `showFieldPanelForReply`，在原生输入框核对引用。 | **已接入**的 `integration/src/org/telegram/ui/FluxgramActivity.open` 仅在审批与再次确认后尝试填入普通文字。绑定原消息的快捷回复属**规划**。需核对账号、会话、话题、消息和发言权限，保留原草稿，由本人发送。填入可能触发草稿同步或链接预览。 |
| 删除与自毁 | 单条删除由 `messenger/MessageObject.canDeleteMessage` 和 `ui/ChatActivity.createDeleteMessagesAlert` 处理。阅后限制由 `SecretMediaViewer.openMedia` 处理。自动删除计时由 `messenger/MessagesController.processLoadedDeleteTask` 执行。 | **宿主**。本人确认删除范围，依权限区分仅自己与其他参与者。遵循服务端删除、[到期本地删除](https://core.telegram.org/constructor/message)和[自毁计时](https://telegram.org/faq)。不提供防撤回、留存阅后内容或恢复副本。 |
| 归档与保护内容 | 宿主聊天列表归档由 `ui/DialogsActivity` 第 2540 行调用 `addDialogToFolder`，归档设置为 `ArchiveSettingsActivity`。本地查看由 `android/src/org/fluxgram/ui/LocalArchive.viewer` 打开用户选择的文件。 | **宿主归档只移动会话**。本地文件查看已接入，在线镜像未接入。当前 `FluxgramActivity` 第 146–164 行和 `FluxPolicy` 第 34–42 行过滤受保护、秘密及限时内容。遵循[禁止转发与限制保存媒体](https://core.telegram.org/constructor/message)标记，不得将受保护内容复制到归档、日志或外部模型。 |

**数据使用依据**　[Telegram API 条款 1.4、1.5](https://core.telegram.org/api/terms) 要求用户知情并同意操作，保留正常已读、在线与自毁行为。[内容许可与 AI 条款](https://telegram.org/tos/content-licensing#large-language-models-and-ai) 仅允许客户端在必要范围内使用数据，原则上禁止将平台数据用于模型训练、评测或部署。例外须另行成立，所有相关用户需对具体内容和场景逐一明确、知情且持续同意。单个账号的本地开关或模型配置不足以授权上传聊天记录。
