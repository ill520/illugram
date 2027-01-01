# Android 宿主界面复核

**完整客户端保留原生聊天首页。** illgram 从聊天列表主菜单的两个独立入口打开工具，进入会话后沿用宿主的聊天页和输入框。离线预览直接显示工作台，无法用它判断完整客户端的启动路径、宿主工具栏或账号切换效果。

本页逐项对照固定版源码及当前接入层，文中描述的行为来自代码阅读。另见[完整客户端在 ARM64 模拟器的安装与启动记录](status.md)。未登录或发送消息。下文行号按官方版、Mercurygram 的顺序排列。两边相同时仅写一次。上游行号取自未应用补丁的固定提交，可用 `git show HEAD:文件路径 | nl -ba` 复核。表内省略公共路径 `TMessagesProj/src/main/java/org/telegram/ui/`。

| 源码 | 固定提交 | 应用模块配置 |
| --- | --- | --- |
| [Telegram Android](https://github.com/DrKLO/Telegram/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/src/main/java/org/telegram/ui) | `4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7` | `TMessagesProj_App/build.gradle` 第 147–148 行，最低 API 23，目标 API 36 |
| [Mercurygram](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/ui) | `de8f1c5249ce884b834ccd611c411c0e8afc3dbf` | 同文件第 225–226 行，最低 API 24，目标 API 36 |

## 原版首页和工作台的区别

| 位置 | 源码行为 | 可见差异与证据 |
| --- | --- | --- |
| 正常冷启动 | 未登录时按登录进度显示欢迎页或登录页。已登录且没有恢复页面或深链时，主标签初始选中聊天。 | `LaunchActivity.java` 第 573–577 / 576–580 行及 1123–1125 / 1135–1137 行，`MainTabsActivity.java` 第 853 / 840、909 / 896 行。图标和名称另见[品牌说明](branding.md)。 |
| 设置入口 | 主标签中的通话和设置会按配置切换。通话占用该标签时，可从聊天页菜单或个人资料的设置操作进入。 | `MainTabsActivity.java` 第 897–905 / 884–892 行，`DialogsActivity.java` 第 13689 / 13781 行，`ProfileActivity.java` 第 4430 / 4439 行。 |
| 顶部入口 | 主聊天列表菜单最前方依次放置「增强功能」「AI」。每项黑色 3 dp 边框。普通设置不新增入口。 | [接入脚本](../scripts/apply.py)只在原主题操作前插入。社区、归档和选择弹窗跳过。 |
| 会话列表 | 原版由 `DialogsRecyclerView` 和 `DialogsAdapter` 提供会话列表。工作台用 [Board](../android/src/org/fluxgram/ui/Board.java) 的 `ListView`、自绘图标和独立行视图显示已加载的普通聊天。 | `DialogsActivity.java` 第 4000、4562 / 4031、4593 行。工作台底栏是收件箱、简报、待办、权限，账号下拉只筛选列表。触碰其他账号的会话才可能切换宿主账号。 |
| 离线预览 | [MainActivity](../preview/src/org/fluxgram/preview/MainActivity.java#L32-L76) 直接挂载 Board 和内置示例。 | 预览目标 API 35，使用[独立窗口主题](../preview/res/values/styles.xml#L2-L6)。它不包含宿主设置页、主标签或真实聊天输入框。 |

## 工具栏、系统栏和返回键

- **工作台容器。** [FluxgramActivity.createView](../integration/src/org/telegram/ui/FluxgramActivity.java#L53-L68) 使用宿主返回箭头和 Fluxgram 标题。下面还有 Board 的 58 dp 操作行，显示当前分区、账号、搜索和菜单。原版 ActionBar 的基础高度为竖屏手机 56 dp、横屏手机 48 dp、平板 58 dp，另计状态栏。可见的两行分别承担宿主导航和工作台操作。依据为 `ActionBar/ActionBar.java` 第 115–117、1572、2112–2120 行，`ActionBar/ActionBarLayout.java` 第 338–357、371–394 行。
- **宿主窗口。** `ActionBar/BaseFragment.java` 第 1700–1711 / 1702–1713 行默认使用 `EdgeToEdgeSupportMode.NONE`。布局在 `ActionBar/ActionBarLayout.java` 第 3695–3723 行处理左右与下方边距，底部取标签栏占用与系统栏含键盘占用的较大值。工作台不应再叠加一次系统边距。原版设置页采用另一套主动处理方式，见 `SettingsActivity.java` 第 490、1045 / 494、1048 行。
- **归档独立窗口。** [LocalArchive.viewer 和 fitWindow](../android/src/org/fluxgram/ui/LocalArchive.java#L89-L155) 与同文件的 `ThreadWindow` 各有独立窗口。两者设置防截屏标记和键盘调整，API 30 及以上按系统栏、挖孔区与输入法的联合边距计算四边内边距。每次从原始内边距计算，收起键盘后应恢复。API 29 及以下沿用系统布局。宿主自身的独立弹层可对照 `ActionBar/BottomSheet.java` 第 1347、1435 行。
- **返回优先级。** [Board.back](../android/src/org/fluxgram/ui/Board.java#L369-L383) 依次处理多选、搜索、非首页分区或筛选。宿主箭头和系统返回会走此逻辑，预测返回仅探测状态，横滑另受 `canBeginSlide` 约束。归档列表也先委托给自己的 Board。对照 `ActionBar/ActionBarLayout.java` 第 1528–1552、1659–1667、1786–1806 行和 [FluxgramActivity](../integration/src/org/telegram/ui/FluxgramActivity.java#L107-L114)。
- **空间和主题。** 搜索时若工作台可用高度低于 300 dp，`Board.onMeasure` 暂时收起筛选与底栏。宿主 ActionBar 使用 `ThemeBind`，工作台按创建时的深浅色选取自有配色。仅分发主题变化而不重建页面时，工作台可能仍显示旧颜色。对照 `ActionBar/BaseFragment.java` 第 568–578、1056 / 1058 行，`ActionBar/ActionBarLayout.java` 第 3032–3041 行及 `Board.java` 构造函数。若合并两行工具栏，应同时迁移账号、搜索、多选和菜单操作，并保留状态栏占位。

- **归档聊天的小窗风险。** [ThreadWindow](../android/src/org/fluxgram/ui/LocalArchive.java#L301-L346) 的标题、两行搜索框和结果导航各至少占 48 dp，列表分配剩余高度。横屏打开输入法后若窗口可用高度低于 192 dp，结果区可能缩到零。设备复测时比较输入法展开和收起后的结果可见性。

## 打开聊天和手动填入

1. [FluxgramActivity.open](../integration/src/org/telegram/ui/FluxgramActivity.java#L257-L362) 先核对当前页面及其容器。普通跳转可以切号，草稿仅允许当前账号。平板委托可能已在右栏打开页面却返回 false。最终以所属窗口、容器栈顶的同一页面对象、账号与对话 ID 为准。见 `LaunchActivity.java` 第 1227 / 1239、8862 / 8913 行和 `ActionBar/ActionBarLayout.java` 第 2070 行。
2. 宿主布局在第 2122、2184–2187 行创建视图、入栈并调用恢复逻辑。聊天页在 `ChatActivity.java` 第 31469 / 31647 行恢复原生草稿，另有独立语音草稿，见第 31855 / 32033 行。调试日志可能打印导航参数，见 `ActionBar/ActionBarLayout.java` 第 2090 行，因此接入层不将草稿放入导航参数。
3. [FluxPolicy](../integration/src/org/telegram/ui/FluxPolicy.java#L51-L121) 检查空闲、可见、启用的原生编辑器，避开编辑消息、录音、待发音视频、已有文字或富文本。直接填入后逐字回读。写入使用 `Components/ChatActivityEnterView.java` 第 15153 / 15182 行的单参数重载，程序写入期间抑制回车发送判断，见第 8576 / 8584 行。打开过渡结束后才请求焦点与软键盘，输入法最终是否弹出由系统和设备决定。
4. `Adapters/MentionsAdapter.java` 第 1131、920 行表明内联查询可以在用户按下发送前触发。工作台拒绝这类前缀，保留待办。常规文字进入宿主后可能同步为 Telegram 草稿，含网址时可能提取链接预览，见 `ChatActivity.java` 第 31532 / 31710、15024 / 15075 行。审核表单里未点提交的文字在页面暂停时会丢弃。

## 设备复测清单

以下步骤待执行。使用隔离测试环境和合成内容，避免真实账号或个人归档。测试构建若已有模拟登录状态，可执行会话相关项。无需点击发送。每项记录构建、系统版本、窗口尺寸、字体比例、导航方式和实际结果。

| 场景 | 手动步骤 | 通过条件 |
| --- | --- | --- |
| 手机入口 | 在同版原始宿主和应用补丁后的完整客户端分别冷启动。对照已登录首页，分别在通话标签显示和隐藏时打开聊天列表的更多菜单。 | 都先进入聊天。两项黑框入口置顶，原设置页不显示新增项。离线预览另行对照，直接显示收件箱。 |
| 栏位与键盘 | Android 15 和 16 分别测试手势导航和三键导航。竖屏切横屏，打开搜索、展开键盘、输入示例词，收起再展开两次。另测 320 dp 窄窗与 1.3 倍字体。 | 状态栏不压住返回键，底栏可点。高度不足时搜索结果仍可滚动，收起键盘后恢复筛选和底栏，边距不累加。 |
| 返回与主题 | 逐一进入多选、搜索、待办、未读筛选，分别点顶栏箭头、系统返回、取消预测返回、侧滑。切换亮暗色或等待宿主自动夜间模式。 | 返回先清当前状态，取消手势不改变状态。按键与边缘滑动不会跳过工作台内部状态。检查标题、图标和列表有无混色，分别记录在页切换与重进差异。 |
| 两层归档 | 从更多菜单打开[示例文件](../examples/sample.json)，在归档列表搜索，再打开“周末骑行 · 示例”。分别聚焦正文、作者输入框，旋转并收起输入法。 | 顶部避开挖孔，导航和结果可触达。退出单个归档聊天应回到归档列表，清除列表内部状态后再返回原工作台。 |
| 分栏及多账号 | 从聊天列表菜单打开工作台。用两个测试账号和同名会话试筛选、普通跳转及右栏重定向。 | 筛选不切登录账号。普通跳转定位正确对话，跨账号草稿不可填入。其他弹窗或同名的旧页面不能接收内容。 |
| 草稿保护 | 当前普通聊天授予需审批权限。分别用带结尾换行的短文、已有原生文字或语音草稿、被屏蔽用户及 `@gif 示例` 测试。另在未提交表单时切后台。 | 普通文本经过两次确认后只进入正确的空编辑器，核对原文和键盘。冲突及内联查询保留待办，原内容不被改写。未提交文字按提示丢弃。 |

另见[工作台窄屏检查](ui.md)、[本地草稿边界](drafts.md)和[验收清单](acceptance.md)。
