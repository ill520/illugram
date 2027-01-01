# illgram 安卓 B7 功能与许可核对

基线 c29dc17，宿主 [Mercurygram de8f1c5](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java)。下表省略 .java 和包前缀 org/telegram。N 指 [Nagram 1b847be](https://github.com/NextAlone/Nagram/tree/1b847be656c35aec4c0d62387be7eeaa8b1c755d/TMessagesProj/src/main/java)，N 设置在 tw/nekomimi/nekogram/settings。取舍以末尾复核为准。

|编号与功能|已有行为、候选来源文件|许可判断|用户好处|规模、冲突和处理|
|---|---|---|---|---|
|B8.1 长按显隐与排序|宿主 ui/ChatActivity 已有转发预览，N 的 xyz/nextalone/nagram/helper/MessageMenuCompact.kt、NekoChatSettingsActivity|宿主 2+，N 两文件依根许可为 GPLv3，未取|常用操作放前面，复读、隐藏来源转发、待办、详情一步找到|大。复用甲 20741，保留原限制，不恢复旧导出|
|B8.2 双击|ui/ChatActivity 原生回应，NekoChatSettingsActivity 可选动作|宿主 2+，N 仅参考|可改为回复、复制、编辑、翻译或无动作|中。逐项复用原操作权限，不可用时不代发回应|
|B8.3 消息折叠|ui/ChatActivity 没有可展开规则，N 的 RegexFiltersSettingActivity 标有 AyuGram、@Radolyn 2023，未单列许可证|宿主 2+，N 仅参考|按关键词或发送者少看干扰，仍可点开|大。账号隔离，不改消息、通知和搜索数据|
|B8.4 输入|宿主已有 disableLinkPreviews 和长按静音、定时、上线发送。对照 [N 1253](https://github.com/NextAlone/Nagram/tree/1253/TMessagesProj/src/main/java/org/telegram) 的 ui/ChatActivity、ui/Components/ChatActivityEnterView|所列两端文件头均为 2+，不移植|减少误发语音、贴纸|中。保留既有预览、定时和付费确认|
|B8.5 跳转|ui/ChatActivity 的 mg_go_to_first_message、searchCalendarButton、searchUserButton 已有|2+，沿用|直达最早消息、日期或成员|小。只加回归，保留密聊和成员选择限制|
|B8.6 外观|ui/ThemeActivity 已有字号预览及两三行，ui/Cells/ChatMessageCell、messenger/MessageObject、ui/Cells/DialogCell、messenger/SharedConfig；[NekoX](https://github.com/thermatk/NekoX) 仅对照 README 所示贴纸体验，未取源码|五份宿主头均 2+，it/belloworld/mercurygram/MgDialogTextScale 无单独许可头，沿用宿主条款|预览贴纸比例、间距、圆角|中。保持列表高度和大字联动，不重复字体设置|
|B8.7 画质|已有手动 HD。宿主和 N 1253 的 ui/PhotoViewer、messenger/SendMessagesHelper，宿主 messenger/MediaController|所列文件头均 2+，复用两处选档逻辑|默认使用许可范围内的最高档|中。提示流量，保留手动选档和服务器上限|
|B8.8 设置迁移|SettingsRegistry 已登记设置，旧本地导出为读取聊天。N 的 NekoSettingsActivity、BaseNekoXSettingsActivity|登记表 2+，N 两文件依根许可为 GPLv3，未取|换机还原自加偏好和菜单排列|中。仅明确白名单，不带聊天、账号、密钥或自由文本|

## 授权边界
2+ 表示 GPL-2.0-or-later。依据本项目 仓库 Fluxgram/NOTICE.md、[N 的根许可](https://github.com/NextAlone/Nagram/blob/1b847be656c35aec4c0d62387be7eeaa8b1c755d/LICENSE) 和 [GNU 兼容性说明](https://www.gnu.org/licenses/quick-guide-gplv3.html)，2+ 可选第 3 版与 GPLv3 组合，组合后按 GPLv3 分发并保留许可、版权、修改说明和对应源码。不能把仅 GPLv2 或未核清的文件据此视为兼容。MercurygramSettingsActivity 未列独立条款，随原宿主保留。本批使用原宿主、同许可选档分支和自写适配，未引入 GPLv3 代码。

## 用户看到的行为
B7 只做选择，没有新增按钮。现有聊天中仍可长按发送、从搜索选日期或成员、在支持的聊天菜单跳到开头；设置中原有链接预览和字号选项保持原值。后续新增项默认关闭。

## 2026-12-30 开源复用复核
允许直接复用。无授权头按仓库根许可认定。宿主的 MgDialogTextScale、MercurygramSettingsActivity 和 SettingsActivity 无单独许可头，根 LICENSE 为 GPLv2，未找到对这些文件明确允许更高版本的声明。本次不组合 GPLv3 文件，保留现有 GPL-2.0-or-later 文件及版权头。
- B8.1–2。N 的 MessageMenuCompact.kt 第 12–90 行依赖专属操作号，不提供顺序；NekoChatSettingsActivity 第 407–424、763–860 行、kotlin/xyz/nextalone/nagram/helper/DoubleTap.kt 第 12–40 行依赖两套偏好，附带收藏与复制式复读，缺普通复制和待办。三文件依根许可 GPLv3，沿用宿主原生权限与转发预览。
- B8.3。N 的 RegexFiltersSettingActivity 第 60–90 行依赖 AyuFilter 正则与独立弹窗，有原作者声明，无单独授权条款。按根 GPLv3 处理，未取。使用宿主普通行和文字匹配，不删消息。
- B8.4。N 的 3af60b011bb743504b51abf31cf4b765dd3e5ad9 还会改收信展示，b832a9fef3c9c544ca3e73eb9f41fceda6cba437 只在付款后加一次确认，缺收件人、贴纸预览和语音。两处 Java 为 2+，会重复弹窗，沿用宿主录音暂停和贴纸确认链。
- B8.5。三项已复用固定宿主。B8.6。[NekoX 222d194](https://github.com/thermatk/NekoX/tree/222d194b8c227e83d475b141e74d3caad0a5b54f) 的 ChatMessageCell 第 4358–4363 行为 2+，引用根 GPLv3 的 NekoConfig.java 第 37、160、407–410 行。按整屏算宽会牵连骰子、动画表情和分屏，因此复用宿主测量值。
- B8.7。采用 [Nagram 提交 dd383a23](https://github.com/NextAlone/Nagram/commit/dd383a23c005fb1134ae86286307bb5ae8723428) 中 org/telegram/ui/PhotoViewer.java 的 selectCompression 末档选择及 org/telegram/messenger/SendMessagesHelper.java 的 createCompressionSettings 强制最高档条件。两文件头明确 GPL-2.0-or-later、Copyright Nikolai Kudashov, 2013–2018，保留原宿主文件头。仅这两个分支，替换 NaConfig，增加特殊模式过滤、单档处理与 1920 上限；没有搬入其他配置、语言包、远端服务、更新、统计、广告或密钥。
- B8.8。N 的 NekoSettingsActivity 第 95–102 行云配置、125–131 行推广和外链、308–314 行缓存分享、331–338 和 402–422 行密码摘要、指纹及整份对话配置全部排除。BaseNekoXSettingsActivity 第 214–246 行剪贴板链接也排除。两文件根 GPLv3。改用系统本地文件选择与固定字段清单。
