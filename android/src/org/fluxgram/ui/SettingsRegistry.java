// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.fluxgram.ui.SettingsRegistry.Group.*;
import static org.fluxgram.ui.SettingsRegistry.Scope.*;

import java.util.Locale;

/** 设置列表和搜索共用此表。键和默认值描述原存储，不用于重建或迁移偏好。 */
public enum SettingsRegistry {
  INBOX(CHAT, TOOL, "收件箱", "Inbox", "查看本机聊天列表", "Browse chats on this device"),
  SEARCH(CHAT, TOOL, "本机快搜聊天", "Local chat search", "在已加载的普通聊天里搜名称、账号或消息预览", "Search loaded regular chats by name, account or preview"),
  REPORT(CHAT, TOOL, "今日待回复汇总", "Today’s follow-ups", "汇总已加载聊天的待回复、未读提及和到期待办", "See replies due, unread mentions and due tasks from loaded chats"),
  TODO(CHAT, TOOL, "轻点消息设待办", "Tap a message to add a task", "轻点普通消息加待办，允许通知才能收到提醒", "Tap a regular message to add a task and allow notifications for reminders"),
  TEMPLATES(CHAT, MODULE, "replyTemplates", true, "常用回复一键填", "Insert saved replies", "起草回复时，把本机保存的模板填入草稿", "Insert a template saved on this device into a reply draft", "Board.java"),
  HIDE_CHAT_KEYBOARD(CHAT, ACCOUNT, "hideChatKeyboard", false, "滑动自动收键盘", "Auto-hide keyboard", "拖动聊天记录时自动收起键盘", "Hide the keyboard when you drag the chat history"),
  B8_RECIPIENT(CHAT, "recipient", "防发错人提示", "Show recipient name", "普通私聊和群聊输入框为空时提示收件人，匿名发言除外", "Show the recipient in an empty private or group chat field unless posting anonymously", "ChatActivityEnterView.java", "recipient"),
  SHOW_CHAR_COUNTER(CHAT, ACCOUNT, "showCharCounter", false, "打字实时计数", "Live character count", "输入时显示字数，接近上限改显示剩余字数", "Count as you type and show characters left near the limit"),
  B8_VIBRATION(CHAT, "vibration", "滑动回复免振动", "No swipe vibration", "只关闭滑动回复时的振动", "Turn off vibration only when swiping to reply", "ChatActivity.java", "vibration"),
  DEFAULT_FOLDER(CHAT, ACCOUNT, "启动直达文件夹", "Startup folder", "启动时优先打开你选的可用聊天文件夹", "Start in your chosen chat folder when available"),
  B8_QUICKSAVED(CHAT, "quicksaved", "长按更多打开收藏夹", "Long press More for Saved Messages", "在聊天主列表长按右上角 ⋮ 打开收藏夹，轻点仍看菜单", "Hold ⋮ in the main chat list for Saved Messages or tap for the menu", "DialogsActivity.java", "chat_modules"),
  B8_LOCALNOTES(CHAT, "localnotes", "仅本机备注", "Private notes on this device", "在聊天菜单给非联系人、群或频道写本机备注，退出账号清空", "Add notes for non-contacts, groups or channels from the chat menu until you sign out", "ChatActivity.java", "locate"),
  B8_SWIPE(CHAT, "swipe", "防误滑到下个频道", "Block channel jumps", "频道滑到底后继续上滑，仍停在当前频道", "Stay in the channel when you swipe past the last post", "ChatActivity.java", "swipe"),
  HIDE_ALL_TAB(CHAT, ACCOUNT, "hideAllTab", false, "收起「全部聊天」标签", "Hide All Chats tab", "有其他文件夹时，重新打开应用后生效，长按标题栏临时显示", "With other folders, reopen the app to apply this change and hold the title bar to show the tab temporarily"),
  TRANSLATION(CHAT, DEVICE, "自选翻译引擎", "Pick a translator", "可选云端、第三方或离线翻译", "Choose cloud, third-party or offline translation"),
  DISABLE_INSTANT_VIEW(CHAT, ACCOUNT, "disableInstantView", false, "链接跳过即时预览", "Open original pages", "点聊天链接时优先打开原网页", "Open the original web page from chat links when possible"),
  HTTP_EXTERNAL(CHAT, MODULE, "httpExternal", true, "HTTP 网页外部打开", "HTTP in browser", "普通 HTTP 网页交给外部浏览器打开", "Open plain HTTP pages in an external browser", "Browser.java"),
  B8_MENU(CHAT, "menu", "自定义消息菜单", "Customize message menu", "轻点消息查看排好序的操作，长按仍是多选", "Tap a message for your custom actions or hold it to select messages", "ChatActivity.java", "menu"),
  B8_DOUBLE(CHAT, "double", "自定义双击动作", "Double-tap action", "双击消息可回复、复制、编辑或翻译，也可关闭", "Double-tap to reply, copy, edit or translate, or turn it off", "ChatActivity.java", "double"),
  B8_SWIPEEDIT(CHAT, "swipeedit", "左滑编辑自己的文字", "Swipe left to edit your messages", "输入框为空时，左滑自己可编辑的文字，广播频道除外", "With the input field empty, swipe left on your editable text outside broadcast channels", "ChatActivity.java", "chat_modules"),
  B8_FINDSENDER(CHAT, "findsender", "消息菜单查此人发言", "Find a sender in the message menu", "轻点群里成员的原消息查发言，匿名消息除外", "Tap a group member’s original message to find their posts unless sent anonymously", "ChatActivity.java", "locate"),
  B8_DAYSTART(CHAT, "daystart", "消息菜单跳到当天开头", "Jump to day start in the message menu", "轻点普通消息跳到手机时区的当天开头，禁转消息除外", "Tap a regular message to jump to the start of its local day unless forwarding is restricted", "ChatActivity.java", "locate"),
  B8_VOICE(CHAT, "voice", "语音先试听再发", "Preview voice notes", "松开录音键先试听，关闭后定时或付费语音仍可能暂停", "Release to preview voice notes, though scheduled or paid notes may pause even when off", "ChatActivityEnterView.java", "input"),
  B8_STICKER(CHAT, "sticker", "防误发贴纸", "Check stickers first", "发送前先确认贴纸和收件人", "Confirm the sticker and recipient before sending", "ChatActivity.java", "input"),

  RECALL(MESSAGES, ACCOUNT, "illgram_recall_v1", true, "消息防撤回＋编辑留痕", "Recall & edit history", "本机加密保留消息，关掉再打开会恢复全部六项", "Keep encrypted local copies and turn all six options back on when you re-enable this feature", "RecallSettings.java"),
  REVIEW(MESSAGES, MODULE, "draftReview", true, "回复草稿先审核", "Review reply drafts", "先审核起草的回复，再确认填入聊天，仍需手动发送", "Review a draft and confirm insertion. Send it yourself", "Board.java"),
  DRAFTS(MESSAGES, TOOL, "待我审核的回复", "Replies to approve", "在本机快搜提交草稿，审核通过后填入聊天再手动发送", "Submit a draft in Local chat search, approve it here and confirm insertion in the chat before sending it yourself"),
  DELETE_FOR_ALL_DEFAULT(MESSAGES, ACCOUNT, "deleteForAllByDefault", false, "默认勾选双向删除", "Delete for both", "支持时预先勾选为双方或所有人删除，可取消", "Preselect deletion for both sides or everyone when available. You can uncheck it"),
  DISABLE_LINK_PREVIEWS(MESSAGES, ACCOUNT, "disableLinkPreviews", false, "输入链接不取预览", "Skip link previews", "在聊天框输入链接时，不自动请求网页预览", "Skip automatic previews for links typed into the chat field"),
  DISABLE_CLOUD_DRAFTS(MESSAGES, ACCOUNT, "disableCloudDrafts", false, "新草稿只存本机", "Keep new drafts local", "停止上传新草稿，清空草稿仍会同步", "Stop uploading new drafts. Clearing a draft still syncs"),
  B8_SECONDS(MESSAGES, "seconds", "消息时间精确到秒", "Show exact seconds", "普通气泡的发送时间显示到秒，收藏来源时间除外", "Show seconds for regular message timestamps except source dates in Saved Messages", "ChatMessageCell.java", "seconds"),
  B8_FOLD(MESSAGES, "fold", "按规则折叠消息", "Auto-fold messages", "先在聊天菜单设关键词或发送者规则，再折叠收到的单条消息", "Set keyword or sender rules in the chat menu to fold matching individual messages you receive", "IllgramFolds.java", "fold"),
  B8_SERVICETIME(MESSAGES, "servicetime", "显示进退群时间", "Show group timestamps", "在进群、退群和群改名通知旁显示时间", "Show times for joins, departures and group name changes", "ChatActionCell.java", "servicetime"),

  DOWNLOAD(MEDIA, MODULE, "parallelDownloads", true, "多路并行下载", "More download streams", "同时请求更多文件分片，实际速度取决于网络", "Request more file parts at once. Speed depends on the network", "FileLoadOperation.java"),
  B8_DOWNLOADPERCENT(MEDIA, "downloadpercent", "文件下载显示百分比", "Show file download percentage", "在文件列表里查看下载百分比，聊天气泡里不显示", "See download percentages in the file list", "SharedDocumentCell.java", "media"),
  B8_MONTHDOWNLOADS(MEDIA, "monthdownloads", "下载文件按月分夹", "Group downloads by month", "安卓10起新保存的文件按月分夹，部分媒体除外", "Group newly saved downloads by month on Android 10 or later, with some media exceptions", "MediaController.java", "mediaview"),
  B8_FASTUPLOAD(MEDIA, "fastupload", "多路并行上传", "More upload streams", "非会员新上传大文件时也可用更多连接，速度取决于网络", "Use more connections for new large uploads even without Premium when the network allows", "FileUploadOperation.java", "upload"),
  B8_HIDERECENTFILES(MEDIA, "hiderecentfiles", "附件隐藏最近文件", "Hide recent files in attachments", "在普通附件的文件面板隐藏最近文件，音乐选择器不变", "Hide recent files in the regular attachment picker and keep the music picker unchanged", "ChatAttachAlertDocumentLayout.java", "media"),
  INAPP_CAMERA(MEDIA, DEVICE, "inappCamera", true, "聊天内直接拍", "In-chat camera", "允许相机和相册权限后，在附件面板拍照", "Allow camera and photo access to take pictures in the attachment panel"),
  B8_SINGLEVOICE(MEDIA, "singlevoice", "语音听一条就停", "Play one voice note", "手动点播语音后，不自动播放下一条", "Stop after the voice note you tap", "ChatActivity.java", "singlevoice"),
  B8_SKIPOWN(MEDIA, "skipown", "连播跳过我的语音", "Skip my voice notes", "语音连播跳过自己发的，单条播放时无效，转发的照常播", "Continuous playback skips your own notes but keeps forwarded ones unless single playback is on", "IllgramVoiceQueue.java", "modules"),
  HIDE_CAMERA_TILE(MEDIA, DEVICE, "mg_hideCameraTile", false, "去掉附件相机格", "Hide camera shortcut", "先关闭聊天内直接拍，再打开附件面板即可隐藏相机格", "Turn off the in-chat camera and reopen attachments to hide the camera tile"),
  B8_EDGES(MEDIA, "edges", "看图防误触翻页", "Block edge taps", "原本可轻点翻页时，关闭静态图片边缘翻页，读屏时除外", "Block edge taps on still photos when tap navigation is on and a screen reader is off", "PhotoViewer.java", "edges"),
  B8_SEEKFIVE(MEDIA, "seekfive", "双击视频跳 5 秒", "Double-tap to skip 5 seconds", "超过15秒的视频，双击左侧或右侧三分之一快退或快进", "Double-tap the left or right third of a video longer than 15 seconds to go back or forward", "PhotoViewer.java", "media"),
  B8_KEEPPHOTOS(MEDIA, "keepphotos", "禁存图片照样存", "Save restricted photos", "打开非付费图片后可手动存相册，对方仍能看到已查看", "Save eligible photos to your gallery without hiding that you viewed them, excluding paid content", "IllgramPhotoSave.java", "keepphotos"),
  B8_KEEPBURNED(MEDIA, "keepburned", "阅后即焚留下来", "Keep self-destructing photos", "关闭只停存新图，旧图退出账号清空，对方仍能看到已查看", "Turning this off stops saving new photos, keeps existing ones until sign-out and still reports views", "IllgramKept.java", "keepphotos"),
  B8_SCREENSHOTS(MEDIA, "screenshots", "禁截页面照样截", "Allow blocked screenshots", "受保护的聊天、图片和动态可以截图录屏，加密聊天里截图对方仍会收到通知", "Capture protected chats, photos and stories. Secret chats still notify the other side", "PhotoViewer.java", "keepphotos"),
  B8_RESEND(MEDIA, "resend", "禁转内容照样转", "Forward restricted content", "从消息菜单以自己名义另发到允许接收的聊天，付费内容除外", "Use the message menu to send an eligible copy under your name, excluding paid content", "IllgramResend.java", "keepphotos"),
  B8_PREVIEWMEDIA(MEDIA, "previewmedia", "链接配图就地看", "View linked media", "点链接预览里的图片或视频，支持时直接在聊天里查看", "Tap a supported preview photo or video to view it in the app", "MgLinkPreview.java", "modules"),
  REAR_ROUND_VIDEOS(MEDIA, ACCOUNT, "rearRoundCamera", false, "圆形视频默认用后摄", "Rear-camera notes", "录制圆形视频留言时优先用后置镜头", "Start video notes with the rear camera when available"),
  B8_VOLUME(MEDIA, "volume", "按音量键不解除静音", "Keep previews muted", "调音量时，聊天里的静音视频预览保持静音", "Keep muted chat videos silent when you adjust the volume", "ChatActivity.java", "volume"),
  DISABLE_LIVE_PHOTOS(MEDIA, ACCOUNT, "disableLivePhotosByDefault", false, "动态照片默认发静图", "Default to stills", "全局开启动态照片时默认发静图，单张可另选", "Default to stills when live photos are enabled globally and change individual photos as needed"),
  DISABLE_PROXIMITY_SENSOR(MEDIA, DEVICE, "mg_disableProximitySensor", false, "停用贴耳感应", "Ignore ear proximity", "重新进入聊天后，贴耳听语音不再自动切换听筒", "Reopen the chat to stop voice notes switching to the earpiece when raised to your ear"),
  TRANSCRIPTION(MEDIA, DEVICE, "离线语音转文字", "Offline voice to text", "先备好模型，未就绪时普通语音可能改用在线转写", "Set up a model first or regular voice messages may use online transcription"),
  B8_QUALITY(MEDIA, "quality", "默认高画质发送", "Send in high quality", "相册照片默认用高清，普通视频默认选最高可用档", "Default to HD photos and the highest available quality for regular videos", "PhotoViewer.java", "quality"),

  BACKGROUND(NOTIFICATIONS, ACCOUNT, "收不到通知自检", "Check missed alerts", "检查通知和后台限制，旧版系统有些状态无法读取", "Check notification and background limits, some of which older Android versions cannot report"),
  UNIFIED_PUSH(NOTIFICATIONS, DEVICE, "自选消息推送通道", "Pick a push service", "开启后选择推送服务，没有可用服务时需另行安装", "Enable push to choose a service and install a compatible one if none are available"),

  HIDE_STORIES(APPEARANCE, ACCOUNT, "hideStories", false, "去掉顶部动态", "Hide the Stories bar", "聊天列表顶部不再显示动态栏", "Hide the Stories bar above the chat list"),
  HIDE_PREMIUM_PROMO(APPEARANCE, ACCOUNT, "hidePremiumPromo", false, "减少会员推广", "Fewer Premium promos", "下次刷新聊天列表和资料页时隐藏部分会员推广", "Hide some Premium offers when the chat list and profiles refresh"),
  USE_SYSTEM_FONT(APPEARANCE, DEVICE, "mg_useSystemFont", false, "换成手机字体", "Use phone fonts", "支持的界面使用手机字体，已有文字可能需重启应用", "Use phone fonts where supported and restart the app if existing text looks unchanged"),
  EMOJI_PACK(APPEARANCE, DEVICE, "自选表情符号样式", "Change emoji style", "使用系统表情，或导入自己的表情符号包", "Use system emoji or import a custom emoji pack"),
  B8_THUMBS(APPEARANCE, "thumbs", "首页藏起图片预览", "Hide list thumbnails", "聊天列表里不显示图片和视频缩略图", "Hide photo and video thumbnails in the chat list", "DialogCell.java", "thumbs"),
  B8_UNREADHIGHLIGHT(APPEARANCE, "unreadhighlight", "首页未读聊天高亮", "Highlight unread chats", "首页未静音的未读聊天加上浅色背景，已读后恢复", "Tint unread chats on the main screen until read. Muted chats stay unchanged", "DialogCell.java", "mediaview"),
  B8_PINSTRIPE(APPEARANCE, "pinstripe", "首页置顶聊天加色标", "Mark pinned chats", "在首页置顶聊天的头像旁加一条彩色竖线", "Add a colored stripe beside the avatar of each pinned chat on the main screen", "DialogCell.java", "mediaview"),
  B8_SIZE(APPEARANCE, "size", "自定义贴纸大小", "Shrink stickers", "缩小普通和动画贴纸，动态表情和骰子不变", "Shrink regular and animated stickers while keeping animated emoji and dice unchanged", "IllgramAppearance.java", "appearance"),
  B8_RECENT(APPEARANCE, "recent", "最近贴纸只留两行", "Two sticker rows", "最近用过的贴纸最多显示两行，保留使用记录", "Show up to two rows of recent stickers without deleting their history", "EmojiView.java", "recent"),
  B8_DENSITY(APPEARANCE, "density", "自定义聊天行距", "Chat row spacing", "加大聊天列表的行间距，可选三档", "Choose from three wider spacings for chat rows", "IllgramAppearance.java", "appearance"),
  B8_RADIUS(APPEARANCE, "radius", "自定义头像形状", "Shape chat avatars", "把聊天列表普通头像改成圆角方形，带动态圈的除外", "Use rounded squares for regular chat list avatars except those with story rings", "IllgramAppearance.java", "appearance"),

  PERMISSIONS(PRIVACY, TOOL, "逐个授权聊天", "Per-chat access", "为工作台逐个授权聊天，可选只读或起草回复供审核", "Let the workspace read each chosen chat or draft replies for review"),
  HIDE_PREVIEWS(PRIVACY, DEVICE, "hidePreviews", false, "防偷看消息预览", "Mask message text", "隐藏今天、待办和本机快搜里的消息文字，不影响通知", "Hide message text in Today, Tasks and local search. Notifications stay unchanged", "NativeMenu.java"),
  DISABLE_GLOBAL_SEARCH(PRIVACY, ACCOUNT, "disableGlobalSearch", false, "搜索排除全局结果", "Hide global results", "在聊天列表搜索时，跳过全局用户、频道和消息搜索", "Skip global user, channel and message searches in the chat list"),
  STRIP_TRACKING_PARAMS(PRIVACY, ACCOUNT, "stripTrackingParams", false, "自动清理链接追踪码", "Clean tracking tags", "打开或粘贴链接时，移除已知的追踪参数", "Remove known tracking parameters when opening or pasting links"),
  CONFIRM_INTERNAL_LINKS(PRIVACY, ACCOUNT, "confirmInternalLinks", false, "站内链接防误点", "Check Telegram links", "打开部分 Telegram 站内链接前，先弹窗核对网址", "Ask before opening supported Telegram links"),
  PREFER_SECRET_CHATS(PRIVACY, ACCOUNT, "preferSecretChats", false, "新私聊优先用密聊", "Secret chats first", "从聊天列表重新点新建私聊时优先发起密聊", "Start a secret chat by default when opening a new private chat from the chat list"),
  SECRET_CHAT_ACCESSIBILITY(PRIVACY, ACCOUNT, "secretChatAccessibility", false, "允许读屏读取密聊", "Secret chat readout", "已启用的无障碍服务可能读取密聊文字，请谨慎开启", "Enabled accessibility services may read secret chat text. Use with care"),
  DISABLE_AI_EDITOR(PRIVACY, ACCOUNT, "disableAiEditor", false, "隐藏官方智能改写", "Hide rewriting tools", "隐藏普通聊天输入三行文字后出现的改写入口", "Hide the rewriting tool that can appear after three lines in regular chats"),
  DISABLE_AI_SUMMARY(PRIVACY, ACCOUNT, "disableAiSummary", false, "隐藏官方智能摘要", "Hide auto-summaries", "隐藏支持摘要的长消息入口，停止自动请求摘要", "Hide the summary action for eligible long messages and stop automatic summary requests"),
  REDUCE_TRACKING_FINGERPRINT(PRIVACY, DEVICE, "mg_reduceTrackingFingerprint", false, "勤换密钥防追踪", "Rotate keys faster", "尝试缩短连接密钥有效期，可能增加流量", "Try shorter-lived connection keys. This may use more data"),
  TOR_SETTINGS(PRIVACY, DEVICE, "聊天走 Tor 线路", "Tor for chats", "需安装插件，启用后聊天连接优先使用 Tor", "Requires the Tor plugin. When enabled, chat connections prefer Tor"),
  CALL_ROUTE_WARNING(PRIVACY, DEVICE, "askBeforeDirectCalls", true, "通话不走代理时先问我", "Ask before calls bypass the proxy", "关闭后，本机所有账号的通话都可能直接连接，对方或 Telegram 可能看到你的网络地址。重新开启会清除所有账号的免询问记录。", "When off, calls on all accounts on this device may connect directly and expose your IP address to others or Telegram. Turning it back on clears all exceptions.", "CallRoutePreferences.java"),

  ACCOUNTS(ACCOUNTS_GROUP, TOOL, "跨账号筛选聊天", "Multi-account filter", "只列出有已加载普通聊天的可见账号", "Filter visible accounts with regular chats already loaded"),
  HIDDEN_ACCOUNTS(ACCOUNTS_GROUP, DEVICE, "隐藏指定账号", "Hide chosen accounts", "用应用密码或隐身模式，从账号列表藏起指定账号", "Use an app passcode or stealth mode to hide accounts from the list"),
  ACCOUNT_ORDER(ACCOUNTS_GROUP, DEVICE, "自定义账号顺序", "Reorder accounts", "有两个以上可见账号时，可拖动账号调整顺序", "Drag to reorder accounts when at least two are visible"),

  LOCAL_EXPORT(DATA, MODULE, "localExport", true, "本机查看导出聊天", "Local export viewer", "在本机只读查看已导出的聊天文件", "Read exported chat files on this device without modifying them", "FluxgramActivity.java"),
  ARCHIVE(DATA, TOOL, "打开导出的聊天", "Read exported chats", "用系统文件选择器打开桌面版导出记录，最大64 MiB", "Use the file picker to open desktop chat exports up to 64 MiB"),
  VAULT(DATA, ACCOUNT, "加密笔记保险箱", "Encrypted notes", "笔记加密存入私密频道，解锁后才显示上锁按钮", "Store encrypted notes in a private channel and unlock the vault to see the lock button"),
  VAULT_LOCK(DATA, ACCOUNT, "一键锁上保险箱", "Lock my notes now", "立即锁定当前账号在这台设备上的保险箱", "Lock this account’s vault on this device now"),
  CLEAR_SAVED_HISTORY(DATA, DEVICE, "清除旧版消息留档", "Erase old copies", "仅检测到旧版留档时显示，确认后删除本机旧记录", "Confirm removal of old local records when the app finds them"),
  B8_BACKUP(DATA, "backup", "迁移增强设置", "Transfer tweaks", "打开文件选择器即启用迁移，导出请新建文件，不含聊天", "Opening the picker enables transfers of settings only, and exports require a new file", "IllgramBackup.java", "backup"),

  VERSION(ABOUT, DEVICE, "illugram", "illugram", "非官方 Telegram 客户端", "Unofficial Telegram client"),
  QUIET_READ(MESSAGES, ACCOUNT, "illgram_quiet_read_v1", false, "悄悄看＋悄悄打字", "Read and type quietly", "普通聊天里，对方看不到已读、已听和正在输入", "Hide read receipts, playback and typing in regular chats", "QuietRead.java");

  // 新组从这里登记。尚未接通的助手不参与渲染和搜索。
  public enum Group {
    CHAT("聊天", "Chats"), MESSAGES("消息与防撤回", "Messages and recalls"),
    MEDIA("下载与媒体", "Downloads and media"), NOTIFICATIONS("通知", "Notifications"),
    APPEARANCE("外观", "Appearance"), PRIVACY("隐私", "Privacy"),
    ACCOUNTS_GROUP("多账号", "Multiple accounts"), DATA("数据与备份", "Data and backup"),
    ABOUT("关于", "About");
    final String zh, en;
    Group(String zh, String en) { this.zh = zh; this.en = en; }
    public String title(boolean chinese) { return chinese ? zh : en; }
  }

  public enum Scope { ACCOUNT, DEVICE, TOOL, MODULE }

  public final Group group;
  public final Scope scope;
  public final String key, source, test;
  public final Boolean defaultOn;
  public final String featureKey, behaviorTest;
  private final String zh, en, effectZh, effectEn;
  private final String index;

  SettingsRegistry(Group group, Scope scope, String zh, String en, String effectZh, String effectEn) {
    this(group, scope, null, null, zh, en, effectZh, effectEn);
  }

  SettingsRegistry(Group group, Scope scope, String key, Boolean defaultOn,
      String zh, String en, String effectZh, String effectEn) {
    this(group, scope, key, defaultOn, zh, en, effectZh, effectEn,
        scope == TOOL ? "Board.java" : "MercurygramSettingsActivity.java");
  }

  SettingsRegistry(Group group, Scope scope, String key, Boolean defaultOn,
      String zh, String en, String effectZh, String effectEn, String source) {
    this(group, scope, key, defaultOn, zh, en, effectZh, effectEn, source, null, null);
  }

  SettingsRegistry(Group group, String feature, String zh, String en, String effectZh,
      String effectEn, String source, String testModule) {
    this(group, DEVICE, "on." + feature, featureDefault(feature), zh, en, effectZh, effectEn, source, feature,
        "scripts/tests/test_b8_" + testModule + ".py");
  }

  /** 仅作未保存时的读取回退，不写入偏好，也不覆盖用户主动关闭的值。 */
  public static boolean featureDefault(String feature) {
    return "recipient".equals(feature) || "servicetime".equals(feature) || "recent".equals(feature)
        || "keepphotos".equals(feature)
        || "keepburned".equals(feature) || "screenshots".equals(feature)
        || "resend".equals(feature);
  }

  SettingsRegistry(Group group, Scope scope, String key, Boolean defaultOn,
      String zh, String en, String effectZh, String effectEn, String source,
      String featureKey, String behaviorTest) {
    this.featureKey = featureKey;
    this.behaviorTest = behaviorTest == null ? "SettingsRegistryTest" : behaviorTest;
    this.group = group;
    this.scope = scope;
    this.key = key;
    this.defaultOn = defaultOn;
    this.zh = zh;
    this.en = en;
    this.effectZh = effectZh;
    this.effectEn = effectEn;
    this.source = source;
    this.test = "SettingsRegistryTest";
    // 改名后仍能用原来的名称搜到。
    index = (" " + zh + " " + en + " " + effectZh + " " + effectEn
        + " " + FormerTitles.of(name(), true) + " " + FormerTitles.of(name(), false)
        + " " + FormerTitles.row(name(), true) + " " + FormerTitles.row(name(), false))
        .toLowerCase(Locale.ROOT);
  }

  /** 改名前的中英文名称只供搜索。「全部聊天」曾在界面单独显示另一组名称。 */
  static final class FormerTitles {
    static String row(String name, boolean zh) {
      if ("B8_MENU".equals(name)) return zh ? "自定义长按菜单" : "Long-press actions";
      if ("TODO".equals(name)) return zh ? "消息变待办提醒" : "Message reminders";
      if ("RECALL".equals(name)) return zh ? "私聊 群组 频道 普通消息副本" : "private chats groups channels regular messages";
      if ("REDUCE_TRACKING_FINGERPRINT".equals(name)) return zh ? "更频繁更换临时密钥" : "Rotate keys faster";
      if (!"HIDE_ALL_TAB".equals(name)) return "";
      return zh ? "隐藏「全部聊天」标签" : "Hide the All Chats tab";
    }

    static String of(String name, boolean zh) {
      switch (name) {
        case "SEARCH": return zh ? "搜索聊天" : "Search chats";
        case "REPORT": return zh ? "今天" : "Today";
        case "TODO": return zh ? "待办" : "Tasks";
        case "TEMPLATES": return zh ? "常用回复" : "Saved replies";
        case "HIDE_CHAT_KEYBOARD": return zh ? "滚动时收起键盘" : "Hide keyboard on scroll";
        case "B8_RECIPIENT": return zh ? "输入框提示收件人" : "Show recipient in the input field";
        case "SHOW_CHAR_COUNTER": return zh ? "显示字数" : "Character count";
        case "B8_VIBRATION": return zh ? "滑动回复不振动" : "Mute swipe vibration";
        case "DEFAULT_FOLDER": return zh ? "默认文件夹" : "Default folder";
        case "B8_SWIPE": return zh ? "上滑留在当前频道" : "Stay in the current channel";
        case "HIDE_ALL_TAB": return zh ? "隐藏全部聊天" : "Hide All Chats";
        case "TRANSLATION": return zh ? "翻译" : "Translation";
        case "DISABLE_INSTANT_VIEW": return zh ? "跳过即时预览" : "Skip Instant View";
        case "HTTP_EXTERNAL": return zh ? "HTTP 外开" : "Open HTTP externally";
        case "B8_MENU": return zh ? "长按消息菜单" : "Message menu";
        case "B8_DOUBLE": return zh ? "双击消息" : "Double tap";
        case "B8_VOICE": return zh ? "发送语音前试听" : "Review voice messages";
        case "B8_STICKER": return zh ? "发送贴纸前确认" : "Confirm stickers";
        case "RECALL": return zh ? "防撤回与编辑记录" : "Deleted messages and edit history";
        case "REVIEW": return zh ? "草稿审核" : "Draft review";
        case "DRAFTS": return zh ? "待审批草稿" : "Pending drafts";
        case "DELETE_FOR_ALL_DEFAULT": return zh ? "默认双方删除" : "Delete for both by default";
        case "DISABLE_LINK_PREVIEWS": return zh ? "关闭链接预览" : "Disable link previews";
        case "DISABLE_CLOUD_DRAFTS": return zh ? "草稿仅存本机" : "Local drafts only";
        case "B8_SECONDS": return zh ? "消息时间显示秒" : "Show seconds in chats";
        case "B8_FOLD": return zh ? "折叠消息" : "Fold messages";
        case "B8_SERVICETIME": return zh ? "群通知显示时间" : "Group event times";
        case "DOWNLOAD": return zh ? "并行下载" : "Parallel downloads";
        case "B8_FASTUPLOAD": return zh ? "并行上传" : "Parallel uploads";
        case "INAPP_CAMERA": return zh ? "应用内相机" : "In-app camera";
        case "B8_SINGLEVOICE": return zh ? "语音单条播放" : "Play one voice message";
        case "B8_SKIPOWN": return zh ? "连播跳过自己的语音" : "Skip my voice messages";
        case "HIDE_CAMERA_TILE": return zh ? "隐藏相机入口" : "Hide camera tile";
        case "B8_EDGES": return zh ? "看图防误翻" : "Prevent accidental photo changes";
        case "B8_PREVIEWMEDIA": return zh ? "链接图片直接看大图" : "Open preview images here";
        case "REAR_ROUND_VIDEOS": return zh ? "后置摄像头录制" : "Rear camera for video notes";
        case "B8_VOLUME": return zh ? "音量键不启用视频声音" : "Keep video previews muted";
        case "DISABLE_LIVE_PHOTOS": return zh ? "默认发送静态照片" : "Still photos by default";
        case "DISABLE_PROXIMITY_SENSOR": return zh ? "停用距离感应" : "Disable proximity sensor";
        case "TRANSCRIPTION": return zh ? "语音转文字" : "Voice transcription";
        case "B8_QUALITY": return zh ? "默认最高画质" : "Best quality by default";
        case "BACKGROUND": return zh ? "后台提醒检查" : "Notification check";
        case "UNIFIED_PUSH": return zh ? "推送服务" : "Push service";
        case "HIDE_STORIES": return zh ? "隐藏动态" : "Hide stories";
        case "HIDE_PREMIUM_PROMO": return zh ? "隐藏会员推广" : "Hide Premium offers";
        case "USE_SYSTEM_FONT": return zh ? "系统字体" : "System font";
        case "EMOJI_PACK": return zh ? "表情符号" : "Emoji";
        case "B8_THUMBS": return zh ? "隐藏列表缩略图" : "Hide chat thumbnails";
        case "B8_SIZE": return zh ? "贴纸大小" : "Sticker size";
        case "B8_RECENT": return zh ? "最近贴纸只显示两行" : "Limit recent stickers to two rows";
        case "B8_DENSITY": return zh ? "聊天列表间距" : "Chat list spacing";
        case "B8_RADIUS": return zh ? "头像圆角" : "Avatar corners";
        case "PERMISSIONS": return zh ? "聊天授权" : "Chat permissions";
        case "HIDE_PREVIEWS": return zh ? "隐藏消息预览" : "Hide message previews";
        case "DISABLE_GLOBAL_SEARCH": return zh ? "关闭全局搜索" : "Disable global search";
        case "STRIP_TRACKING_PARAMS": return zh ? "移除跟踪参数" : "Strip tracking parameters";
        case "CONFIRM_INTERNAL_LINKS": return zh ? "打开站内链接前确认" : "Confirm internal links";
        case "PREFER_SECRET_CHATS": return zh ? "优先秘密聊天" : "Prefer secret chats";
        case "SECRET_CHAT_ACCESSIBILITY": return zh ? "允许无障碍读取秘密聊天" : "Secret chat accessibility";
        case "DISABLE_AI_EDITOR": return zh ? "隐藏 Telegram 智能改写" : "Hide Telegram rewriting";
        case "DISABLE_AI_SUMMARY": return zh ? "隐藏 Telegram 智能摘要" : "Hide Telegram summaries";
        case "REDUCE_TRACKING_FINGERPRINT": return zh ? "减少设备跟踪" : "Reduce fingerprinting";
        case "TOR_SETTINGS": return zh ? "Tor" : "Tor";
        case "ACCOUNTS": return zh ? "筛选账号" : "Filter accounts";
        case "HIDDEN_ACCOUNTS": return zh ? "隐藏账号" : "Hidden accounts";
        case "ACCOUNT_ORDER": return zh ? "账号顺序" : "Account order";
        case "LOCAL_EXPORT": return zh ? "本地导出" : "Local exports";
        case "ARCHIVE": return zh ? "打开本地导出文件" : "Open an export";
        case "VAULT": return zh ? "加密保险箱" : "Encrypted vault";
        case "VAULT_LOCK": return zh ? "立即锁定保险箱" : "Lock vault now";
        case "CLEAR_SAVED_HISTORY": return zh ? "清除旧版历史" : "Clear legacy history";
        case "B8_BACKUP": return zh ? "导入与导出设置" : "Transfer settings";
        default: return "";
      }
    }
  }

  public String title(boolean chinese) { return chinese ? zh : en; }

  /** 只有开关对照实测通过的选项才正常显示。其余在设置页显示为灰色并注明未完工，测通一项去掉一项。 */
  public boolean unfinished() {
    switch (this) {
      case REPORT: case TEMPLATES: case B8_VIBRATION: case DEFAULT_FOLDER: case B8_SWIPE: case HIDE_ALL_TAB:
      case TRANSLATION: case HTTP_EXTERNAL: case B8_MENU: case B8_DOUBLE: case B8_FINDSENDER: case B8_STICKER:
      case REVIEW: case DRAFTS: case DISABLE_LINK_PREVIEWS: case DISABLE_CLOUD_DRAFTS: case B8_FOLD:
      case DOWNLOAD: case B8_DOWNLOADPERCENT: case B8_MONTHDOWNLOADS: case B8_FASTUPLOAD: case B8_HIDERECENTFILES:
      case INAPP_CAMERA: case HIDE_CAMERA_TILE: case B8_SINGLEVOICE: case B8_SKIPOWN: case B8_EDGES: case B8_SEEKFIVE:
      case B8_RESEND: case B8_PREVIEWMEDIA: case REAR_ROUND_VIDEOS: case B8_VOLUME: case DISABLE_LIVE_PHOTOS:
      case DISABLE_PROXIMITY_SENSOR: case TRANSCRIPTION: case B8_QUALITY: case BACKGROUND: case UNIFIED_PUSH:
      case HIDE_STORIES: case HIDE_PREMIUM_PROMO: case USE_SYSTEM_FONT: case EMOJI_PACK: case B8_THUMBS:
      case B8_SIZE: case B8_RECENT: case PERMISSIONS: case DISABLE_GLOBAL_SEARCH: case STRIP_TRACKING_PARAMS:
      case CONFIRM_INTERNAL_LINKS: case SECRET_CHAT_ACCESSIBILITY: case DISABLE_AI_EDITOR: case DISABLE_AI_SUMMARY:
      case REDUCE_TRACKING_FINGERPRINT: case TOR_SETTINGS: case CALL_ROUTE_WARNING: case ACCOUNTS: case ACCOUNT_ORDER:
      case LOCAL_EXPORT: case VAULT: case VAULT_LOCK: case CLEAR_SAVED_HISTORY: return true;
      default: return false;
    }
  }

  public String summary(boolean chinese) {
    String scopeLabel = scope == ACCOUNT ? (chinese ? "当前账号 · " : "This account · ") : "";
    return scopeLabel + (chinese ? effectZh : effectEn);
  }

  public boolean matches(String query) {
    String text = query.trim();
    if (group.zh.startsWith(text) || group.en.regionMatches(true, 0, text, 0, text.length())) return true;
    for (String word : text.toLowerCase(Locale.ROOT).split("\\s+")) {
      // 英文短词从词首匹配，避免把 Daily 中间的两个字母当成独立功能。
      if (word.length() <= 2 && word.matches("[a-z]+")) word = " " + word;
      if (!index.contains(word)) return false;
    }
    return true;
  }

  public String dependency() {
    switch (this) {
      case HIDE_CAMERA_TILE: return "!inappCamera";
      case RECALL: return "PrivateCopies";
      case HIDDEN_ACCOUNTS: return "HiddenAccountHelper.shouldShowSettingsEntry";
      case ACCOUNT_ORDER: return "HiddenAccountHelper.getVisibleAccountsCount > 1";
      case CLEAR_SAVED_HISTORY: return "MgMessageHistory.hasLegacyFile";
      case TOR_SETTINGS: return "!MgTorClient.isFdroidPreS";
      case VAULT_LOCK: return "MgVault.isUnlocked";
      case ARCHIVE: return LOCAL_EXPORT.key;
      case DRAFTS: return REVIEW.key;
      default: return scope == MODULE ? "NativeMenu.integrated" : "";
    }
  }

  /** 显示给用户的版本号，按发布日期写作「年后两位.月.日」，月和日不补零。每次发版改这里。 */
  public static final String APP_VERSION = "27.1.1";

  public static String pageTitle(boolean chinese) {
    return chinese ? "illugram 设置" : "illugram Settings";
  }
}
