# illgram 安卓高星调研
先做 G01–G03，分别控制普通消息精确到秒、服务消息时间、聊天列表缩略图。三项只改本机显示，独立开关，默认关闭。其余依赖交互裁决、其他端设计或后续 AI 阶段。
## 前十项
1–3　消息气泡显示秒、服务消息显示时间、聊天列表隐藏缩略图。按次序单独验收。
4–6　空输入框提示收件人需明确特殊提示优先级。改稿前后对照和材料余量提示留给 AI 阶段。
7–10　看图防误翻、最近贴纸限行、收起首页联系人推荐、音量键不启动视频声音。分别涉及手势、桌面点子、受保护首页和按键行为，未直接接入。
## 候选表
2026-12-30 上海时间，gh api 实查 10 库的 stargazers_count 和默认分支提交，按日常收益、接入量和风险排序。小为单点逻辑，中为多入口、缓存或状态联动。链接固定完整提交。2+、3+ 表示对应 [GPL 版本或更高](https://spdx.org/licenses/GPL-2.0-or-later.html)，3 表示 GPLv3。先按文件头，缺头按根许可。可取限已核片段。统一排除第三方服务、统计、云控、更新、推广、密钥、品牌资产及工单禁项。
|功能|用户好处|仓库和星数|固定提交和文件|许可|能否搬|改动|与宿主及 B1–B9、T1–T9 的关系|还要剔除或保留什么|
|---|---|---|---|---|---|---|---|---|
|G01 消息气泡显示秒|同一分钟内能分辨多次报价。|forkgram/TelegramAndroid ★1732|[d4edc5d2 LocaleController.java](https://github.com/forkgram/TelegramAndroid/blob/d4edc5d235bdbbfdd5533eb846faf00dd4f6309d/TMessagesProj/src/main/java/org/telegram/messenger/LocaleController.java#L99-L118)|2+|可取格式分支|小|B8.1 详情不常显，T5 不改时间|去全局替换与新资源，使用宿主秒格式|
|G02 服务消息显示时间|入群、改名等事件可直接看发生时间。|NextAlone/Nagram ★3770|[1b847be6 ChatActionCell.java](https://github.com/NextAlone/Nagram/blob/1b847be656c35aec4c0d62387be7eeaa8b1c755d/TMessagesProj/src/main/java/org/telegram/ui/Cells/ChatActionCell.java#L2327-L2339)|2+|可取时间分支|小|与 B4 待办、T6 管群均不同|去 NaConfig 和默认开，保留姓名链接，跳过空行及无效日期|
|G03 聊天列表隐藏缩略图|在公共场所翻列表时不露出图片内容。|forkgram/TelegramAndroid ★1732|[d4edc5d2 DialogCell.java](https://github.com/forkgram/TelegramAndroid/blob/d4edc5d235bdbbfdd5533eb846faf00dd4f6309d/TMessagesProj/src/main/java/org/telegram/ui/Cells/DialogCell.java#L5818-L5827)|2+|可取，限列表|小至中|与隐藏工作台摘要、B8.6 间距不同|去全局拦截，不动头像、原图、媒体权限和搜索|
|G04 空输入框提示收件人|切换聊天后更容易发现发错群。|NextAlone/Nagram ★3770|[1b847be6 ChatActivityEnterView.java](https://github.com/NextAlone/Nagram/blob/1b847be656c35aec4c0d62387be7eeaa8b1c755d/TMessagesProj/src/main/java/org/telegram/ui/Components/ChatActivityEnterView.java#L11358-L11368)|2+|可取，待决|小|T1 确认卡另有收件人|不能覆盖付费、匿名、话题、机器人提示或暴露隐藏名称|
|G05 改稿前后对照|发出前一眼看到报价哪一行变了。|OpenHands/OpenHands ★96687|[0451ea0a diff-view.tsx](https://github.com/OpenHands/OpenHands/blob/0451ea0a9d616bdd23297fc439e4b4eed999dc8a/src/components/features/chat/tool-visualizers/primitives/diff-view.tsx#L5-L88)|MIT|可移植，AI 阶段|小至中|B6、T1 有审核，未逐行比较|去文件访问、React 和截断，不留历史稿|
|G06 整理前显示材料余量|预计超量时可先缩小日期范围。|OpenHands/OpenHands ★96687|[0451ea0a context-window-meter.tsx](https://github.com/OpenHands/OpenHands/blob/0451ea0a9d616bdd23297fc439e4b4eed999dc8a/src/components/features/chat/components/context-window-meter.tsx#L35-L92)|MIT|可移植，AI 阶段|小|T1、T2 只规定限额与不完整提示|去远程统计，不猜模型容量，按实际条数和字数|
|G07 看图防误翻|点图片边缘也能专心看当前图。|NextAlone/Nagram ★3770|[1b847be6 PhotoViewer.java](https://github.com/NextAlone/Nagram/blob/1b847be656c35aec4c0d62387be7eeaa8b1c755d/TMessagesProj/src/main/java/org/telegram/ui/PhotoViewer.java#L21142-L21162)|2+|可取，待决|小|B8.7 管发送画质|只停边缘点击，保留滑动、缩放和无障碍操作|
|G08 最近贴纸限行|少翻几屏就能找到自己的贴纸包。|kotatogram/kotatogram-desktop ★1394|[4561e1a3 kotato_settings_menu.cpp](https://github.com/kotatogram/kotatogram-desktop/blob/4561e1a33bb55feb692282d8ae5ba1bf6f7a72f3/Telegram/SourceFiles/kotato/kotato_settings_menu.cpp#L188-L213)|3+，有例外|只借点子|小|B8.6 调尺寸，T5 管贴纸包|不删历史，不改服务端上限|
|G09 收起首页联系人推荐|聊天少时也能只看现有对话。|forkgram/TelegramAndroid ★1732|[d4edc5d2 DialogsAdapter.java](https://github.com/forkgram/TelegramAndroid/blob/d4edc5d235bdbbfdd5533eb846faf00dd4f6309d/TMessagesProj/src/main/java/org/telegram/ui/Adapters/DialogsAdapter.java#L1614-L1634)|2+|可取，待决|中|B3 另有筛选，本文件受摘要保护|去全局入口改动，保留通讯录及权限校验|
|G10 音量键不启动视频声音|调音量时避免意外播放预览。|NextAlone/Nagram ★3770|[1b847be6 ChatActivity.java](https://github.com/NextAlone/Nagram/blob/1b847be656c35aec4c0d62387be7eeaa8b1c755d/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L32646-L32651)|2+|可取，待决|小|B8.4 防误发，T7 通话不变|去全局按键拦截，保留主动播放|
|G11 空白私聊隐藏问候贴纸|避免点空白页时误发问候。|AyuGram/AyuGramDesktop ★7833|[b4ae06c3 settings_chats.cpp](https://github.com/AyuGram/AyuGramDesktop/blob/b4ae06c3e4b9831027c863e5dbb0a70fe8b66404/Telegram/SourceFiles/ayu/ui/settings/settings_chats.cpp#L130-L135)|3，署名|只借点子|小至中|B8.4 仍管发送确认|保留商业简介、付费和限制提示|
|G12 归档行不显示未读数|归档后首页少一处数字干扰。|TDesktop-x64/tdesktop ★3086|[a7dab9ad settings_enhanced.cpp](https://github.com/TDesktop-x64/tdesktop/blob/a7dab9ad88712f4a649b8b87d2273b0d18ff8a5a/Telegram/SourceFiles/settings/settings_enhanced.cpp#L648-L662)|3+，有例外|只借点子|小|B3 未读筛选和 B5 提及保持|去总角标重算，不改阅读状态和通知|
|G13 滑动回复不振动|回复时不打扰周围的人。|NextAlone/Nagram ★3770|[1b847be6 ChatActivity.java](https://github.com/NextAlone/Nagram/blob/1b847be656c35aec4c0d62387be7eeaa8b1c755d/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L5548-L5556)|2+|待决|小|与 T4 静音及 T8 通知不同|去全局振动拦截，保留来电、通知|
|G14 上滑留在当前频道|读到底时避免误进下一频道。|NextAlone/Nagram ★3770|[1b847be6 ChatActivity.java](https://github.com/NextAlone/Nagram/blob/1b847be656c35aec4c0d62387be7eeaa8b1c755d/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L7160-L7192)|2+|待决|中|非 B8.5 跳日期|去默认开和全局禁止，核松手、绘制和偏移复位|
|G15 手动点播一条语音|听完这一条就停。|Nekogram/Nekogram ★4174|[059479b0 ChatActivity.java](https://github.com/Nekogram/Nekogram/blob/059479b0b19ef918c000246a928ffd04ee9a2188/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L42064-L42068)|2+|限该判断，待决|中|B8.4 管发送|去仅 GPL2 的配置，保留圆视频、音乐与未读队列|
|G16 会话统一用本机背景|避免高对比背景影响阅读。|AyuGram/AyuGramDesktop ★7833|[b4ae06c3 settings_appearance.cpp](https://github.com/AyuGram/AyuGramDesktop/blob/b4ae06c3e4b9831027c863e5dbb0a70fe8b66404/Telegram/SourceFiles/ayu/ui/settings/settings_appearance.cpp#L203-L209)|3，署名|只借点子|中|T8 是全局主题，B8.6 不管背景|不改对话设置，不同步给对方|
|G17 单次任务用量明细|知道请求次数及哪些用量缺失。|browser-use/browser-use ★124666|[fb2d8d0d loop.py](https://github.com/browser-use/browser-use/blob/fb2d8d0d31b2ad1203c291c9f304a53e833d360f/browser_use/agent/loop.py#L1517-L1541)|MIT|可移植，AI 阶段|中|T1 试连耗时和 T9 预算不同|去遥测、远端价目、云网关，不估算账单|
|G18 标出 AI 正在操作的控件|执行时看清将改哪一项。|bytedance/UI-TARS-desktop ★39593|[3ac2cb8d runAgent.ts](https://github.com/bytedance/UI-TARS-desktop/blob/3ac2cb8d946d78d5ff92ad17b318eaafa18c178c/apps/ui-tars/src/main/services/runAgent.ts#L104-L111)|Apache-2.0|只借交互，AI 阶段|中|T4、T8 设置，区别于 T2 原文高亮|去桌面控制、截屏和坐标注入，沿用原生控件|
|G19 只预览操作计划|看清会涉及谁再决定是否执行。|OpenHands/OpenHands ★96687|[0451ea0a plan-preview.tsx](https://github.com/OpenHands/OpenHands/blob/0451ea0a9d616bdd23297fc439e4b4eed999dc8a/src/components/features/chat/plan-preview.tsx#L117-L139)|MIT|AI 阶段待决|中|T1 有内部计划，无独立预览模式|不默认读聊天、执行、沿用旧授权|
|G20 超时前整理已核实结果|来不及完成时也能拿到有出处的部分。|browser-use/browser-use ★124666|[fb2d8d0d loop.py](https://github.com/browser-use/browser-use/blob/fb2d8d0d31b2ad1203c291c9f304a53e833d360f/browser_use/agent/loop.py#L170-L198)|MIT|AI 阶段待决|中|T1、T2 已有超时，本项预留收尾时间|去额外请求与自动重试，不把半份回答算成功|
|G21 常驻定时消息入口|不用新建定时消息也能找队列。|TDesktop-x64/tdesktop ★3086|[a7dab9ad settings_enhanced.cpp](https://github.com/TDesktop-x64/tdesktop/blob/a7dab9ad88712f4a649b8b87d2273b0d18ff8a5a/Telegram/SourceFiles/settings/settings_enhanced.cpp#L457-L469)|3+，有例外|只借点子，待决|中|T5 有排期，B8.4 有长按发送|不可预取、发出或改期，无空列表不接|
|G22 自选视频双击步长|长课回看时可选更短的跳转。|exteraSquad/exteraGram ★2119|[b4d852f4 ChatsPreferencesActivity.kt](https://github.com/exteraSquad/exteraGram/blob/b4d852f48f2734a0bee1a74a0939be621612262a/TMessagesProj/src/main/java/com/exteragram/messenger/preferences/chats/ChatsPreferencesActivity.kt#L252-L257)|3+，附加条件|暂不搬|中|B8.2 是双击消息，宿主视频已有 10 秒|去插件和外部曲库，新增署名先裁定|
## 2027-01-01 第二轮筛选
用 gh api 核对许可、更新日期和近期提交。优先采用与宿主同源、许可一致、能写出行为测试的改动。需要第三方服务、统计、云控、密钥或运行外部脚本的一律不接。AI 相关按计划留到客户端完成之后。
|来源|结论|内容或理由|
|---|---|---|
|Mercurygram 上游，GPL-2.0|采用|网页内容粘贴后空格、换行和符号丢失，代码块与折叠引用丢格式，生僻字复制出错，粘贴网页时清理跟踪参数，链接图片直接看大图|
|Forkgram，GPL-2.0|采用|点赞角标、锁定录音返回、浮窗耗电、浮窗涂鸦错位、代理轮换、共享媒体跳转，连播跳过自己的语音|
|Forkgram 快速编辑按钮、附件剧透手势|暂缓|改动消息气泡布局或上百处手势判断，与本项目长按菜单重叠|
|Forkgram 批量删除相册原图、播客|不接|会删除手机原图或引入外部订阅源，超出聊天客户端范围|
|Nagram 入群申请、群通话音量|不接|改动文件无单独许可头，根许可为 GPLv3，与宿主仅 GPLv2 的文件不能组合|
|NagramX、AyuGram、exteraGram、exteraless|不接|GPLv3，NagramX 已归档|
|exteraGram 插件、LegacyGram、extera-plugins|不接|插件是运行时加载的 Python 脚本，能读取全部聊天和登录数据，且需要整套插件引擎。LegacyGram 已停止维护|
## 2027-01-01 第三轮筛选 · 27d 聊天
逐一核对下列固定版本的 Java 文件头，均为 GPL-2.0-or-later。只取前两项指定文件的相关逻辑，署名见 [NOTICE](../NOTICE.md)。两个开关互相独立，默认关闭。

|功能|上游和提交|用户能得到什么|决定和风险|
|---|---|---|---|
|快速编辑自己的文字|Forkgram [de1bbc7e · ChatActivity.java](https://github.com/forkgram/TelegramAndroid/blob/de1bbc7edd57db640effcada4636452760a37577/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L42621-L42647)|发现错字后左滑即可修改|采用编辑权限判断。气泡旁常驻按钮会挤占空间，改用原生滑动。只在空输入且本人文字仍可编辑时进入编辑，保留手动提交。|
|长按直达收藏夹|Forkgram [58673c63 · DialogsActivity.java](https://github.com/forkgram/TelegramAndroid/blob/58673c635b8d505e661f6cd9ad902027377ed5ce/TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java#L3159-L3164)|从聊天列表一步打开本账号收藏|采用。宿主搜索按钮会隐藏，改用右上角更多。短按仍出菜单，排除切号、搜索和选择目标时误入。|
|下拉直达归档|Nekogram [059479b0 · DialogsActivity.java](https://github.com/Nekogram/Nekogram/blob/059479b0b19ef918c000246a928ffd04ee9a2188/TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java#L2277-L2288)|下拉显示归档后少点一次|暂缓。原位置也接收取消事件，延迟跳转还需核对切号、读屏与页面切换。|
|短代码块也显示复制按钮|Forkgram [dab77628 · MessageObject.java](https://github.com/forkgram/TelegramAndroid/blob/dab7762841ba6670df8192887abe30d1292a1089/TMessagesProj/src/main/java/org/telegram/messenger/MessageObject.java)|一键复制短命令|暂缓。需验证窄气泡排版、选区和受限内容的复制权限，已有长按复制。|

## 2027-01-01 第三轮筛选 · 27d 下载与媒体

优先考虑能复用原生控件、对收发没有影响的选项。三项均按设备独立开关，首次使用关闭。只看固定提交的源码和许可，不安装插件或执行脚本。下表的 2+ 指 GPL-2.0-or-later，署名见[来源和许可](../NOTICE.md)。

|候选与审批|来源与逐文件许可|日常用途|风险与处理|
|---|---|---|---|
|附件剧透手势，暂缓|[Forkgram d61b123e](https://github.com/forkgram/TelegramAndroid/commit/d61b123ea78d8be29b2a815c046b9f359591f705) 的 ChatActivity.java、ChatActivityEnterView.java 为 2+，QuickAttachOverlay.java、QuickAttachSpoilerGesture.kt、QuickAttachTouchGuard.kt 未另列许可，仓库为 GPLv2|在快捷附件面板给照片加剧透遮罩|宿主缺少同款面板，长按已用于多选，接入还须修改聊天与发送。保留原生剧透菜单。|
|附件隐藏最近文件，采用|[Forkgram d4edc5d2](https://github.com/forkgram/TelegramAndroid/blob/d4edc5d235bdbbfdd5533eb846faf00dd4f6309d/TMessagesProj/src/main/java/org/telegram/ui/Components/ChatAttachAlertDocumentLayout.java#L982-L987) 的 ChatAttachAlertDocumentLayout.java 为 2+|打开文件面板时不展示最近文件名|上游直接清空列表会影响搜索。这里只隐藏普通文件面板的最近分区，仍可搜索、翻目录，保留音乐和铃声选择。|
|文件下载显示百分比，采用|[Fetch ba79b7ee 的 FileAdapter.java](https://github.com/tonyofrancis/Fetch/blob/ba79b7ee0a4a6224d9b88a96eb9e4afa3e54b915/sampleApp/src/main/java/com/tonyodev/fetchapp/FileAdapter.java#L63-L68) 和 [FetchCoreUtils.kt](https://github.com/tonyofrancis/Fetch/blob/ba79b7ee0a4a6224d9b88a96eb9e4afa3e54b915/fetch2core/src/main/java/com/tonyodev/fetch2core/FetchCoreUtils.kt#L47) 均无单独许可，仓库为 Apache-2.0|大文件下载到哪一步一眼可见|只参考交互。保留字节数，窄屏末尾可能省略。未知大小不估算，列表换文件时防止沿用旧进度。|
|双击视频跳 5 秒，采用|[DoubleTapPlayerView 28123412](https://github.com/vkay94/DoubleTapPlayerView/blob/28123412b33e9486f7fc69ddbe73239b69e004d1/doubletapplayerview/src/main/java/com/github/vkay94/dtpv/youtube/YouTubeOverlay.kt#L399-L433) 的 YouTubeOverlay.kt 无单独许可，仓库为 MIT|回听一句话时能少退几秒|只参考交互。沿用原有超过 15 秒的视频、双击区域和片头保护，跳转和动画共用步长。|
|动图播放控制，暂缓|[Forkgram 5e35c74b](https://github.com/forkgram/TelegramAndroid/commit/5e35c74b116cb56686508e6b962f9a9f2ec5ca5d) 的 PhotoViewer.java 为 2+|暂停动图或拖动进度|涉及下载、静音、画中画、投屏和退出后恢复播放，无法限定在一个显示控件。|

## 2027-01-01 第四轮筛选 · 27d 聊天第二批

对照 27c 的 72 个登记名称及 27d 首批 5 项。首批聊天的左滑编辑、本号收藏入口和媒体的附件、下载、视频功能保留。下表前三项获选，各有一个默认关闭的开关。固定参考为 Mercurygram `de8f1c5249ce884b834ccd611c411c0e8afc3dbf`，下列三个上游 Java 文件的文件头均为 GPL-2.0-or-later。

|候选|固定来源及许可|用户收益|决定与风险|
|---|---|---|---|
|消息菜单查此人发言|[ChatActivity.java · 搜索](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L11965-L11995)，GPL-2.0-or-later|群聊里轻点一条消息即可查该成员发言，省去找头像、选成员|采用。只认当前群的实际发送者，排除代发、歧义与过期页面，沿用原生搜索范围。|
|消息菜单跳到当天开头|[ChatActivity.java · 日期](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java#L13180-L13229)，GPL-2.0-or-later|轻点当天一条消息即可回看当天开头，不必手选日历|采用。按手机本地日期和时区计算，拒绝切号或换话题后的旧操作，仍由原生定位。|
|仅本机备注|[ContactAddActivity.java](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/ui/ContactAddActivity.java#L334) 与 [ProfileActivity.java](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/ui/ProfileActivity.java#L14438)，均为 GPL-2.0-or-later。参考本库 f903056 的 DraftFiles.java，同许可|给群、频道和没有官方备注的非联系人记下用途，同一对象可按账号分开备注|采用。借鉴编辑交互，独立实现本机存储。用系统密钥库加密，排除备份、设置导出、通知和搜索，损坏时拒绝改写，退出清除。|
|按关键词或发送者屏蔽|本库 f903056 的 b8-fold.patch，已有按两类条件折叠|减少群聊噪声|不重复接入。完全隐藏还会增加错过重要消息的风险。|
|批量转发前预览|本库 f903056 的 b8-menu.patch，已有改选和预览|减少发错消息|已有覆盖，不改发送流程。|
|本机常用群收藏|同一固定宿主的文件夹和置顶入口|找常用群|本批明确不做，避免重复保存群标识。|

官方的[联系人备注](https://core.telegram.org/api/contacts#private-notes-for-contacts)由 Telegram 处理。本机备注不调用该接口。加密实现遵循 [Android Keystore](https://developer.android.com/privacy-and-security/keystore) 与 [Android 加密指南](https://developer.android.com/privacy-and-security/cryptography)，不引入第三方运行库。

## 2027-01-01 第四轮筛选 · 27d 下载与媒体第二批

已对照 27c 的 72 项定稿名称及首批三个开关。聊天行距、头像形状、缩略图隐藏和下载百分比均已覆盖。以下仅参考交互，沿用 Telegram 原生绘制和下载接口，不加入第三方源码、依赖或脚本。三个新开关分别生效，默认关闭。

|候选|固定来源与文件许可|用户收益|审批与边界|
|---|---|---|---|
|下载文件按月分夹|[organize_photos 31570b8a · organize_photos.py](https://github.com/jpulakka/organize_photos/blob/31570b8abe0ad924f6890246fb012861fe50d4ea/organize_photos.py#L827-L831)，文件无另行声明，仓库 MIT|在系统下载目录按保存月份找文件|采用年月目录形式。只影响 Android 10 及以上新保存到下载目录的文件，含选择「保存到下载」的照片、视频和动图。按开始保存时的设备本地日期分夹，不读拍摄信息，不把聊天名写进路径，不移动旧文件。|
|首页未读聊天高亮|[Thunderbird Android 5cd9c1f8 · MessageListAdapter.kt](https://github.com/thunderbird/thunderbird-android/blob/5cd9c1f8a2a7383e38cd369bed26261eeeae9d82/app/ui/legacy/src/main/java/com/fsck/k9/ui/messagelist/MessageListAdapter.kt#L498-L508)，文件无另行声明，仓库 Apache-2.0|不用逐个寻找小角标就能看到未静音的未读聊天|采用按状态着色的交互。用当前主题的淡底色，保留原生选中效果，不修改已读或通知状态。|
|首页置顶聊天加色标|[Telegram Android 5a31f93e · DialogCell.java](https://github.com/DrKLO/Telegram/blob/5a31f93ec2022515e2ac044345563fecbb93cb75/TMessagesProj/src/main/java/org/telegram/ui/Cells/DialogCell.java#L3152-L3155)，文件头 GPL-2.0-or-later|滚动列表时能区分置顶和普通聊天|采用置顶状态的视觉提示，改用靠头像一侧的色条，与未读底色可同时显示。左右布局镜像，避开滑动和选择状态。|
|视频剩余时间倒数|[Video.js 8e4ec97e · remaining-time-display.js](https://github.com/videojs/video.js/blob/8e4ec97eb9a38dc1e5571b2b4a996df387139f1f/src/js/control-bar/time-controls/remaining-time-display.js#L50-L83)，文件无另行声明，仓库 Apache-2.0|知道还要看多久|暂缓。替换现有时间会少掉总时长，并列展示需要验证小屏播放控件的宽度。|

按聊天名建文件夹会把聊天身份带进共享目录，未采用。Android 10 之前、存入相册、音乐及另选视频画质的保存路径保持原样。附件面板沿用当前目录搜索，先打开月份文件夹再搜索其中的文件。若同时隐藏了最近文件，可从系统文件选择器进入对应目录。详见 [Android 共享媒体存储说明](https://developer.android.com/training/data-storage/shared/media)。

## 依据与边界
安卓。[Forkgram](https://github.com/forkgram/TelegramAndroid/blob/d4edc5d235bdbbfdd5533eb846faf00dd4f6309d/README.md) 的[显示选项](https://github.com/forkgram/TelegramAndroid/blob/d4edc5d235bdbbfdd5533eb846faf00dd4f6309d/TMessagesProj/src/main/java/org/telegram/ui/ForkSettingsActivity.java#L635-L682)可逐项切换。[#98](https://github.com/forkgram/TelegramAndroid/issues/98) 推送 27 赞、[#188](https://github.com/forkgram/TelegramAndroid/issues/188) 隐藏动态 25 赞均已覆盖。[Nagram](https://github.com/NextAlone/Nagram/blob/1b847be656c35aec4c0d62387be7eeaa8b1c755d/README.md#L12-L31) 强调编辑、撤销和语音，[exteraGram](https://github.com/exteraSquad/exteraGram/blob/b4d852f48f2734a0bee1a74a0939be621612262a/ADDITIONAL_TERMS.md#L6-L32) 自定义主题另有署名要求，两库议题关闭。Nekogram [#80](https://github.com/Nekogram/Nekogram/issues/80) 精确时间、[#23](https://github.com/Nekogram/Nekogram/issues/23) 关闭振动各 6 赞，仅支撑部分需求。
桌面。[64Gram](https://github.com/TDesktop-x64/tdesktop/blob/a7dab9ad88712f4a649b8b87d2273b0d18ff8a5a/features.md#L39-L61) 设置细分，未开放议题。AyuGram 外观定制及 [#418](https://github.com/AyuGram/AyuGramDesktop/issues/418) 消息格式 20 赞。Kotatogram 紧凑布局及 [#112](https://github.com/kotatogram/kotatogram-desktop/issues/112) 媒体兼容 5 赞。投票只对应原议题，桌面代码不搬。
AI。OpenHands 的规划 [#8964](https://github.com/OpenHands/OpenHands/issues/8964) 13 赞，browser-use 途中接手 [#221](https://github.com/browser-use/browser-use/issues/221) 18 赞，UI-TARS 本地模型 [#43](https://github.com/bytedance/UI-TARS-desktop/issues/43) 15 赞。仅保留本机交互及可核验结果，禁止将聊天当指令。
对照 Mercurygram de8f1c5、illgram 内置细单、B7 复核及 AI 施工图。资料页已有 ID、完整人数，B8 已含双击、折叠和发送确认，均排除。G01 不替换全局格式化器，G02 用宿主富文本避免丢链接，G03 不得改变媒体加载。GPLv3 专有变更与宿主部分仅 GPLv2 文件未核清前不组合。
查证材料见 T-d0165a 的 stars.json、android.md、desktop.md、ai.md。UI-TARS 首查 39594 星、复核 39593 星，采用复核值。各库 README、许可、设置及议题交叉检查。仅下载固定文件只读查看，未构建或执行外部仓库。
