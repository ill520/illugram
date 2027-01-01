# 90 组功能的 Android 取舍

下表以 0.4 Android 原生宿主接入为准，逐项链接固定版本的功能源码。同一任务只实现一次。离线安装包和独立 TDLib 验证端不包含表中“沿用”的原生宿主页面。[功能来源和取舍](../README.md) · [构建证据](status.md)

“已接入”和“部分”标记本次提交的代码范围，真机验证状态见项目首页。“沿用”指保留官方页面提供的对应操作，不代表上游自动化命令、参数或整组能力都已实现。“规划”“待授权”“延后”均未交付。

## telegram-mcp

| 序号 | 上游功能 | 当前范围 | 处理方式 |
|---:|---|---|---|
| 1 | [账号接入](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/accounts.py) | 沿用 | 登录、切换账号，工作台只枚举已激活的槽位 |
| 2 | [会话管理](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/session_string_generator.py) | 沿用 | 使用宿主会话。不迁移字符串会话或设备凭据 |
| 3 | [连接方式](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/runner.py#L399) | 规划 | 可选本机工具接口，先做认证、撤销和最少数据返回 |
| 4 | [聊天发现](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/chats.py#L235) | 部分 | 仅加载宿主已缓存对话并过滤受保护内容 |
| 5 | [消息检索](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/messages.py#L2058) | 部分 | 收件箱搜索标题、最新预览。历史记录检索限本机导入文件 |
| 6 | [定位与已读](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/messages.py#L2410) | 部分 | 打开来源对话并传递末条消息 ID，由宿主决定已读状态 |
| 7 | [写消息](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/messages.py#L1177) | 部分 | 人工稿件交给聊天输入框。未加入 MCP 远程发送 |
| 8 | [草稿与定时](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/messages.py#L5202) | 部分 | 已提交的草稿在本地加密保存，普通定时发送沿用宿主 |
| 9 | [互动](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/messages.py#L4773) | 沿用 | 现有反应、投票、回复等交互仍由聊天页提供 |
| 10 | [媒体与文件](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/media.py#L518) | 沿用 | 保持附件和媒体发送入口 |
| 11 | [看图与文档](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/media.py#L1268) | 沿用 | 文件在用户手动打开后查看。未引入外部识别服务 |
| 12 | [语音转文字](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/transcription.py) | 沿用 | 使用官方适用的语音转写能力，受账号权益限制 |
| 13 | [贴图与动态](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/stickers.py) | 沿用 | 保留官方贴纸和动态功能 |
| 14 | [群与频道](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/groups.py#L29) | 沿用 | 保留官方群组和频道界面 |
| 15 | [成员与管理](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/groups.py#L298) | 沿用 | 执行时仍遵循官方群管理权限 |
| 16 | [话题与整理](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/chats.py#L580) | 沿用 | 话题和文件夹由原聊天列表维护 |
| 17 | [联系人与隐私](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/contacts.py) | 沿用 | 通讯录和隐私由原设置管理 |
| 18 | [Bot 与统计](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/stats.py) | 规划 | 仅处理有授权的 Bot 和本地统计，禁止自动按按钮 |
| 19 | [实时与增量](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/events.py) | 部分 | 工作台可见时合并宿主的消息、对话与账号通知。删除和退出优先刷新。未提供后台监听服务 |
| 20 | [导出与删除记录](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/tools/messages.py#L5651) | 规划 | 增加可撤销的本地导出。遵守内容保护和删除规则 |
| 21 | [权限设置](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/runtime.py#L379) | 部分 | 权限按账号与对话隔离。动态文件夹未自动授权 |
| 22 | [流控与恢复](https://github.com/chigwell/telegram-mcp/blob/78ea0528af46581b89f97d3af6ca182f41baa6eb/telegram_mcp/floodgate/rate_limiter.py) | 规划 | 针对限流、切号、断网和重启做重复任务回归 |

## Telegram-Panel

| 序号 | 上游功能 | 当前范围 | 处理方式 |
|---:|---|---|---|
| 23 | [面板管理](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/frontend/src/views/Dashboard.vue) | 延后 | 个人客户端不需要多人登录的 Web 管理面板 |
| 24 | [账号接入](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/frontend/src/views/AccountLogin.vue) | 沿用 | 保留原登录流程和数量限制 |
| 25 | [账号迁移](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Core/Services/Telegram/AccountImportService.cs) | 延后 | 暂不引入会话文件、登录凭据批量导入 |
| 26 | [账号维护](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/frontend/src/views/Accounts.vue) | 部分 | 账号筛选。账号异常明细为后续工作 |
| 27 | [设备与安全](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Core/Services/Telegram/AccountTelegramToolsService.cs) | 沿用 | 会话管理与两步验证由宿主处理 |
| 28 | [API 与连接](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Core/Services/Telegram/TelegramApiProfilePool.cs) | 沿用 | 使用应用自己的 API 配置，不开放共享凭据池 |
| 29 | [代理管理](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Api/ProxyApiEndpoints.cs) | 沿用 | 使用宿主代理设置 |
| 30 | [群管理](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Api/PanelAdminApiEndpoints.cs#L189) | 沿用 | 按照已登录用户的管理员权限操作 |
| 31 | [频道管理](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Api/PanelAdminApiEndpoints.cs#L165) | 沿用 | 保持官方频道管理流程 |
| 32 | [Bot 资源](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/frontend/src/views/BotChannels.vue) | 延后 | 本版不引入 Bot 密钥库和跨账号资源池 |
| 33 | [批处理](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Services/UserJoinSubscribeTaskHandler.cs) | 部分 | 同账号内[批量设置或取消本机待办](batch-marks.md)，按改动、跳过、失败反馈，可撤销最近一批 |
| 34 | [内容与模板](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Services/DataDictionaryService.cs) | 部分 | [按账号加密保存常用回复](reply-templates.md)，手动插入草稿并审批。未做群发 |
| 35 | [AI 能力](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Services/TelegramPanelAiService.cs) | 待授权 | 首选官方写作接口，第三方模型需核实授权 |
| 36 | [任务管理](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Api/PanelAdminApiEndpoints.cs#L251) | 规划 | 任务状态、取消、失败原因、按账号隔离 |
| 37 | [调度与同步](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Services/ScheduledTaskService.cs) | 规划 | 使用 Android 可延期后台工作，任务按日期和账号去重 |
| 38 | [扩展与接口](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Modules/ModuleInstallerService.cs) | 延后 | 本地接口必须有用户可见授权页 |
| 39 | [维护与备份](https://github.com/moeacgx/Telegram-Panel/blob/3320211f296ce71bb20a34ebcb8df67d55607f3b/src/TelegramPanel.Web/Services/BucketBackupService.cs) | 规划 | 导出工作台配置，默认剔除账号标识、正文和草稿 |

## Archive-TG

| 序号 | 上游功能 | 当前范围 | 处理方式 |
|---:|---|---|---|
| 40 | [版本与部署](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-cli/src/lib.rs) | 延后 | 手机端无需运行归档 Web 服务 |
| 41 | [登录与多账号](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-cli/src/lib.rs#L142) | 沿用 | 通过宿主获取已登录账号 |
| 42 | [选择范围](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-config/src/filters.rs) | 部分 | 本地导入和在线列表完全分开，导入聊天默认不纳入简报 |
| 43 | [定时备份](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-schedule/src/runtime.rs) | 规划 | 先做用户选择目的地的手动备份和恢复校验 |
| 44 | [实时捕获](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-listener/src/driver.rs) | 部分 | 列表可见时按宿主事件刷新内存中的预览，不在后台复制或持久化聊天历史 |
| 45 | [编辑与删除](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-reconcile/src/lib.rs) | 待授权 | 不保留受保护或自毁消息。编辑版本的合法保存范围待核 |
| 46 | [缺口修复](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-cli/src/gaps.rs) | 规划 | 缺口按对话展示，不把未完成的同步标成成功 |
| 47 | [媒体策略](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-config/src/media.rs) | 沿用 | 当前只解析本地导出中的文本，不加载导出附件 |
| 48 | [去重与修复](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-backup/src/media.rs) | 部分 | [同一导出会话的重复文字提示](archive-repeats.md)，保留全部位置，不合并或删除 |
| 49 | [聊天浏览](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-viewer-chats/src/lib.rs) | 部分 | 本地导出记录按时间浏览，回到最新或关键词命中项 |
| 50 | [全文检索](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-search/src/lib.rs) | 部分 | 按[正文与发送人](archive-search.md)过滤，逐条查看匹配并跳转上下文。没有持久全文索引 |
| 51 | [媒体查看](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-viewer-media/src/gallery.rs) | 沿用 | 在线媒体在官方页面查看 |
| 52 | [语音转写](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-transcription/src/providers.rs) | 沿用 | 与第 12 项共用，不重复实现 |
| 53 | [导入与合并](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-import/src/importer.rs) | 部分 | 支持 Telegram Desktop 单聊、多聊 JSON，不合并进在线账号 |
| 54 | [导出](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-viewer-export/src/lib.rs) | 规划 | 仅导出用户主动选择并允许保存的内容 |
| 55 | [分享与身份](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-viewer-admin/src/lib.rs) | 延后 | 导入的内容留在本地，不做分享服务器 |
| 56 | [事件通知](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-notify/src/event_webhook.rs) | 规划 | 待办本地提醒需用户选择和通知权限 |
| 57 | [运行监控](https://github.com/GeiserX/Archive-TG/blob/b0313efac146d65e8ec5c30fbaeef0bccb8de620/rust/crates/ta-viewer-stats/src/lib.rs) | 规划 | 本地查看任务状态，日志不应含消息正文 |

## TGTLDR

| 序号 | 上游功能 | 当前范围 | 处理方式 |
|---:|---|---|---|
| 58 | [初始化与接入](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/web/components/setup-wizard.tsx) | 部分 | 复用原登录，未接入模型、代理服务或推送 Bot |
| 59 | [多账号采集](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/api/telegram_accounts.go) | 部分 | 读取已登录的普通聊天元数据，未做持续采集 |
| 60 | [聊天范围](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/telegram/helpers.go#L33) | 部分 | 用户对每个会话手动配置简报范围 |
| 61 | [历史补采](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/telegram/history_backfill.go) | 延后 | 归档导入可回看历史，不发起自动历史抓取 |
| 62 | [原文检索](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/api/chat_message_search.go) | 部分 | 本地内容检索与定位，复用第 50 项 |
| 63 | [逐群定制](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/model/types.go#L160) | 部分 | 逐聊关闭、只读或需审批。模型提示词尚未开放 |
| 64 | [模型与分块](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/summary/daily_generation.go) | 待授权 | 明确数据处理条件后再测分块、上下文和超时 |
| 65 | [每日调度](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/scheduler/service.go#L375) | 规划 | 先验证系统休眠与恢复后同一时段只生成一次 |
| 66 | [每日总览](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/dailydigest/service.go#L75) | 部分 | 导入文件按当地日期生成[逐日统计](day-brief.md)，待办来源优先，在线宿主展示当前覆盖范围。不调用语言模型 |
| 67 | [漏群说明](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/dailydigest/service.go#L330) | 部分 | 分开统计已纳入、已关闭、未加载。宿主未返回的会话无法计数 |
| 68 | [引用来源](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/dailydigest/delivery_sources.go) | 部分 | 点击本地日报可回到当天该来源最后一条原文。在线列表打开原会话 |
| 69 | [跨日回顾](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/catchup/service.go#L17) | 部分 | 在同一份已加载的本地归档中逐日回顾。关闭文件后释放统计 |
| 70 | [历史与分析](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/store/summaries_stats.go) | 规划 | 展示趋势和处理进度，勿将未读当作待办 |
| 71 | [恢复与重投](https://github.com/fr0der1c/tgtldr/blob/adcd5f5d7466da0bb99b9164e4bf3ab70d2f8939/app/internal/scheduler/recovery.go) | 规划 | 使用幂等任务记录，未知投递结果先人工确认 |

## tg-digest

| 序号 | 上游功能 | 当前范围 | 处理方式 |
|---:|---|---|---|
| 72 | [账号与同意](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/config.ts#L97) | 部分 | 主动选取文件。本地权限不代替第三方模型数据授权 |
| 73 | [可读范围](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/access.ts#L150) | 部分 | 明确选择单个聊天。文件夹集合逻辑只做核心测试 |
| 74 | [内容排除](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/access.ts#L135) | 部分 | 排除秘密聊天及受保护信息，普通私聊仅在资料齐备时显示预览 |
| 75 | [未读追赶](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/tools.ts#L317) | 已接入 | 未读提及、回复本人、其他未读、已读排序，按最近时间打破平局 |
| 76 | [搜索与上下文](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/tools.ts#L260) | 部分 | 当前聊天预览搜索和历史导入上下文跳转 |
| 77 | [待办简报](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/skills/digest/SKILL.md#L19) | 部分 | 长按逐个标记或同账号批量处理，人工指定待办，日报优先展示待办来源 |
| 78 | [消息回链](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/format.ts#L226) | 部分 | 移植链接构造并测试。聊天内优先通过原生参数跳转 |
| 79 | [可选投递](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/tools.ts#L794) | 延后 | 暂不自动投递到固定目标 |
| 80 | [整理建议](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/tools.ts#L523) | 部分 | [在普通简报列出授权未读聊天](inbox-review.md)，按账号勾选并确认加入待办，可撤销 |
| 81 | [可选写操作](https://github.com/Ikromjon1998/tg-digest/blob/4010a4191bed959a96c813953771cc674dddd086/src/tools.ts#L855) | 沿用 | 宿主原生静音、标记已读和文件夹操作。工作台不批量执行 |

## NetGram

| 序号 | 上游功能 | 当前范围 | 处理方式 |
|---:|---|---|---|
| 82 | [部署与接入](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/app/api/mcp/route.ts) | 延后 | 不另设第二套网页登录或 MCP 监听器 |
| 83 | [逐聊授权](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/allowlist.ts#L61) | 已接入 | 默认关闭。只读和需审批由用户逐聊开启 |
| 84 | [目录可见性](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/tools.ts#L53) | 已接入 | 权限限制简报和草稿。聊天目录和普通收件箱仍对本人可见 |
| 85 | [消息与按钮](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/tools.ts#L83) | 沿用 | 仅原聊天页允许手动点击 Bot 按钮 |
| 86 | [搜索](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/search.ts#L35) | 部分 | 使用同一检索入口，第 5、50、62、76 项共用 |
| 87 | [消息审批](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/tools.ts#L184) | 部分 | 审批后单独确认填入，提示跨设备同步，原聊天已有草稿时停止。仍需手动发送 |
| 88 | [点击审批](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/tools.ts#L217) | 延后 | 自动化回调待做审批记录和幂等保护 |
| 89 | [直接执行](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/tools.ts#L199) | 延后 | 保留策略测试，客户端不开放直接执行权限 |
| 90 | [草稿记录](https://github.com/dm1tryG/netgram/blob/53bf19ac87f09683f3e0ef95d486acd6c90f3f04/lib/drafts.ts) | 部分 | 待审批草稿可在重启后恢复，24 小时失效。撤权清除，无已发记录 |
