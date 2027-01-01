# illugram 详细说明

逐项说明功能的范围和限制，也保留早期离线工作台的用法。首页见 [README](../README.md)。

**安卓主线**　在 Telegram 设置首页打开「illugram 设置」。切换中英文后，入口和说明随语言变化。正式版的应用包名是 `org.illugram.client`，自己编译的测试版末尾带 `.beta`，两者可以同时安装。自己编译的包含有你的应用凭证和签名，请勿随意分发。

**[机场一键变代理池](airport-pool.md)**　27d 已加入，真实订阅待本人导入后验证。登录时导入自己的订阅，测速后会预选「自动挑最快节点」。登录中和固定节点都不会自行换线。仅已登录并选了自动模式的账号可在原节点连续失败后换到同地区节点，没有可用节点时暂停。通话不走机场节点，默认先询问，点「继续」才会发起。

**悄悄看＋悄悄打字**　在「illugram 设置」的防撤回下方，按账号开启，默认关闭。[Telegram API 条款第 1.4 条](https://core.telegram.org/api/terms)禁止干预已读和输入状态，使用有账号风险。首次开启需要确认。

普通聊天里，打开消息、播放语音或圆视频、快捷回复只清本机未读。其他设备仍可能显示未读。要告诉对方你看过了，点聊天菜单的「现在发送已读」，或在列表、通知上点「标为已读」。关闭时不补发，再次打开聊天按原规则处理。已交给网络层的请求无法撤回。

录音、上传、选贴纸等输入提示也会隐藏。密聊的已读、限时与限次内容、频道浏览量和动态查看记录照常。对方仍能看到你是否在线，可在官方隐私设置里改。

**Read and type quietly** is off by default for each account. Find it below the deleted message settings. Telegram prohibits changing receipt and typing behavior. Enabling it may put your account at risk. Regular chats keep read and playback status local, including quick replies. Other devices may still show unread messages. Use **Send read receipt now** in the chat or **Mark as read** in the list or notification to send a receipt. Turning it off sends no backlog. Normal behavior resumes when you reopen a chat. Requests already passed to the network cannot be recalled.

Typing, recording, uploads and sticker selection are hidden, including in secret chats. Secret chat receipts, expiring and limited-view media, channel views and story views are unchanged. Others can still see your online status according to Telegram’s privacy settings.

**[外站下载](web-route.md)**　外站图片、封面和文件跟随发起账号的线路。换线会停止旧下载。使用代理或 Tor 时，只支持免认证 SOCKS5 和可核实的公网 IP 链接。机场池使用本机认证，无法承载这类下载时会停止，不会自动直连。

**首页筛选和待办**　首页保留「未读」「提到我」，点「筛选」选群组、私聊或未静音。点右上角「⋮ → 今天与待办」，按账号记住上次查看的页。也可以从「illugram 设置 → 聊天效率增强」打开「今日待回复汇总」或「轻点消息设待办」。长按消息加入待办，旧版聊天标记只打开原聊天。操作其他账号的待办前先切换到对应账号。

**设置和菜单**　「消息防撤回＋编辑留痕」在第一行。其他增强功能分成八类，点开后各是一张单独的页面，样式和返回方式与 Telegram 原生设置一致。首页可用中英文新旧名称搜索当前可见的分类和选项，不保存搜索词。消息详情和本机编辑记录同时可见时，在「消息信息」里二选一。「防发错人提示」「显示进退群时间」「最近贴纸只留两行」默认开启，已关的继续关闭。

**聊天授权与草稿**　在「隐私防护增强」里选择「逐个授权聊天」。可在有权限的聊天中起草回复，点「模板」调用本机常用回复，进入「管理模板」可删除。长按已授权的聊天，从「待办与稍后看」整理任务或临时标记末条消息。在「防误发与本机草稿」里选择「待我审核的回复」，核对后填入聊天，由本人发送。

**防撤回与编辑记录**　从 26g 开始，新注册账号和确认首次安装即为 26g 或更高版本的用户，默认开启私聊、群组、频道文字防撤回，以及文字编辑记录、照片和文件。已有选择保持不变。旧版缺少记录时，聊天列表会提示一次，点击可到「illugram 设置」选择。关闭列表提示会保留设置里的选择卡，关闭卡片则保持现状。进入「消息防撤回＋编辑留痕」可用总开关全部关闭，或逐项开关。撤回的照片和文件点一下即可打开本机预览，长按可保存到手机，照片说明一并保留。关闭会停止新增并隐藏副本，清除会永久删除本机副本。

仅处理开启后收到的合规消息。副本在本机加密保存，导出文件不再加密。密聊、限时、自动销毁和禁止转发的内容不保存。照片与普通文件须已完整缓存，单件上限 8 MiB。

**后台提醒**　在「多账号与推送」里选择「收不到通知自检」，查看本机通知权限、后台限制、电池优化和连接设置。检查页不修改设置，实际送达仍需收信验证。主动进入原生通知设置后可能联网同步，常驻服务和后台连接开关影响本机所有账号。

**本地导出文件**　在「导出、保险箱与搬家」里选择「打开导出的聊天」。已授权的普通私聊如提示资料未加载，可长按聊天，选「加载此人资料」。会由客户端请求这个人的资料。导入本人有权保留的导出文件时，在 300 个会话、1 万条消息和 200 万个文字字符的总上限内优先保留近期内容。聊天行和详情会提示截断，详情注明当前可见的日期范围。

**本机待审批草稿**　草稿 24 小时后失效。启动时检查已知的到期草稿，明确退出账号时清理该账号的可核验记录。退出时存储不可用会记下待清理标记，清理成功前旧草稿不可读取。若本机密钥缺失，保存失败时可确认「保留原件并启用新库」，也可长按当前账号的聊天，选「检查草稿存储」。新库只用于当前账号，旧密文保留，不能借此找回旧内容。也可以选「删除旧草稿并重新开始」，二次确认后只删除能核实属于当前账号的旧草稿，删除后无法找回。确认后核对输入，再手动提交审核。

**通讯录和相册**　正常浏览聊天列表、搜索和新建消息时，无需授予通讯录或相册权限。已开启联系人同步且尚未授权读取通讯录时，打开联系人页，点右上角「⋮ → 同步手机通讯录」。先查看用途，再决定是否继续。点「暂不」或返回会停止本次请求。如果拒绝后系统不再询问，再次主动选择同步时可点「查看权限设置」。应用不会替你授权。主动使用附件等功能时仍可能出现相应的原生授权提示。

**本地开发快照 · 2026-12-27**　点「设计协作组 → 定位原文」，再点一条消息并确认加入「稍后看」。顶部书签可查看，点结果返回原文，长按可移除。示例重启、重置或关闭导入会清空位置。导出文件仅是本地快照，无法获知导出后的撤回和权限变化。请只使用自己获准查看的材料。

**0.6.0 离线版**　从示例收件箱的「更多操作 → 助手控制台」进入。新增双协议模型演练、隔离插件、单条预览回查、转入草稿前再次授权及手动填写代理。外部动作只做模拟。新候选包对外命名为 `illgram-offline.apk`，联网诊断另用 `illgram-network.apk`。包名、签名线与本地数据目录沿用旧版。上轮记录在 `docs/validation/modules/`。原生宿主仍以 `docs/validation/control/` 中的主补丁为基线，可选字体补丁单独测试。

[控制台图文指南](control-guide.md) · [本轮验收及下一步](modules-status.md) · [原生路由和授权](native-routes.md) · [资源复核与可选字体补丁](asset-options.md)

本项目免费开源，使用 Telegram API，与 Telegram 官方无隶属关系。共享工作台采用 [GPL-2.0-or-later](../LICENSE)，独立 TDLib 版按 [GPL-3.0-or-later](../mobile/LICENSE) 提供，兼容移植部分保留 MIT 许可。[来源和许可](../NOTICE.md) · [90 组功能对照](feature-map.md) · [四期路线图](roadmap.md) · [0.4.1 构建验收](status.md)

**可直接试用离线 APK。** 它不需要登录，无网络或存储权限，使用两组虚构账号和十个示例聊天，可选读本机导出文件。完整版在两个 Android 客户端源码上增加同一个原生页面。[完整宿主](status.md)仍限内部验证，部分[模型、字体和钱包等资源](release-gaps.md)需要补齐授权或对应源码，独立 TDLib 版提供单账号阅读实验。未接入付费墙、外部模型、远程控制、无人值守投递或批量发送。

<img alt="收件箱" width="230" src="images/inbox.png"> <img alt="简报" width="230" src="images/report.png"> <img alt="暗色" width="230" src="images/night.png">

以下链接和上方图片保留更名前的验收资料。预览来自 Android 14 Robolectric 原生图形模式，未使用真机。[窄屏、暗色和字体放大](ui.md) · [导入后](images/import.png) · [聊天权限](images/permissions.png) · [真机验收单](acceptance.md) · [软件物料清单](sbom.md)

## 如何选择版本

- [离线工作台](offline-guide.md)直接打开虚构聊天，支持 Telegram Desktop 导出、按日简报、未读转待办、账号分开的模板及草稿审批。
- [TDLib ARM64 验证版](td-guide.md)独立安装，复用工作台。连接路径限单账号文字阅读，打开聊天会同步已读状态，未用真实账号测试。
- [精简 Android 宿主](host-ui-review.md)保留主聊天界面，从聊天列表的「⋮」打开「增强功能」或「AI」。工程包附固定版本的补丁和构建脚本。

## 先体验三个操作

1. 打开收件箱，点顶部账号名称切换筛选。提及本人、回复本人、其他未读、已读依次排列，同级按消息时间排序。打开「简报」查看授权聊天的计数与缺失情况。关闭权限后，该聊天仍会出现在本人的收件箱。
2. 在示例数据中长按「设计协作组」，选「起草回复」，输入文字并提交审核。可关闭再打开应用，在「待办」查看。离线编辑器没有发送按钮。可从右上角菜单清空已加载的草稿或重置示例。
3. 点「导入 Telegram Desktop 的 JSON 文件」，选择 [sample.json](../examples/sample.json)，搜索「银杏桥」，点开结果可以看到较早的原文。也可选择有权查看的 Telegram Desktop JSON 导出。导入使用系统文件选择器，建议选择本地文件。导入记录只在内存中保存，关闭后返回示例。未打开附件，不推断导出中不存在的未读数。

导入限制为 64 MiB、300 个聊天、1 万条消息、正文合计 200 万个 UTF-16 代码单元。超出记录上限会显示截断提示。异常文件、过长的单一字段或超深嵌套会被拒绝。每个聊天展示最近一条搜索命中。归档浏览模式禁用起草，文件中的 ID 不会用作发送地址。

## 为什么采用 Android 原生分支

首版需要保留登录、聊天、媒体、通知、账号切换和原生编辑器。沿用 Android 客户端的现有连接，从聊天列表右上角「⋮」最上方打开「增强功能」或「AI」，各自使用黑色粗边框。原设置页保留宿主布局。主候选是 [Mercurygram 固定开发提交](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf)，保留 [官方 13.4.6](https://github.com/DrKLO/Telegram/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7) 的对照补丁。两者基于 7421，Mercurygram 的预发行标签和本项目固定提交有差别。正式发行前须复核[开源依赖](foss.md)和 [APK](apk-audit.md)。

- 只聚合客户端已缓存、允许显示的普通对话。进入、返回或点顶部说明时刷新。提及使用会话计数，回复本人仅识别已加载的末条回复。点击时再次校验末条消息。仅当内容仍可预览、消息仍为最新且编号一致时传递目标编号。末条消息可能与实际提及的那一条不同。
- 真实聊天的简报和起草权限默认关闭。工作台权限和待办按账号用户 ID 与对话 ID 分开记录。受保护内容、加密会话和隐藏状态另行过滤。权限页控制简报与起草，收件箱可见范围仍由本人账号和客户端控制。
- 只有当前账号能起草。提交的草稿在本机加密保存，24 小时失效，撤销权限会丢弃草稿。恢复时核对账号、会话、话题和草稿版本。暂不开放论坛群、私信话题、话题机器人和服务账号草稿。详见[草稿安全和恢复](drafts.md)。
- 宿主中，审核通过后单独确认「填入编辑器」。此时 Telegram 可能将原生草稿同步到其他设备。检测到已有原生草稿则停止。发送仍需本人在 Telegram 点发送。没有任何自动发送路径。
- 当前简报只做计数与优先级排序。跨群 AI、后台定时推送、远程 MCP 与大规模历史索引尚未交付。没有把聊天内容提供给模型。免费开放范围是本项目的代码与功能，Telegram 服务自身的账号权益不变。

## 六个项目如何取舍

| 任务 | 选择依据 | 已落地的部分 |
|---|---|---|
| 多账号和异常 | [telegram-mcp 与 Telegram-Panel](accounts-actions.md) 分别擅长隔离账号失效和细分失败原因 | 账号范围、失效保护和手动切换。不并发操作账号 |
| 历史查找和汇总 | [Archive-TG 与 TGTLDR](archive-summary.md) 分别擅长按范围搜索和区分无消息、排除、失败 | 独立实现导出文件阅读、文本搜索与统计覆盖范围 |
| 优先级和授权 | [tg-digest 与 NetGram](digest-guard.md) 的排序和撤权检查适合移动端 | 移植 MIT 规则及链接工具。工作台增加本机加密草稿、冲突检查和二次确认 |

[完整对照](feature-map.md)逐项列出 3 组已接入、35 组部分实现、23 组沿用宿主、15 组规划、3 组待授权和 11 组延后。各项目测试样本不同，不能用通过数相加推算完成度。

## 重建离线 APK

Linux 或 macOS、JDK 21、Python 3、zip，安装 Android SDK Platform 35 和 Build Tools 35.0.0，设置 `JAVA_HOME`、`ANDROID_HOME` 并将 JDK 加入 PATH。仅有 Platform 36 时，运行下方脚本前执行 `export FLUXGRAM_PLATFORM=36`，UI 测试另加 `-Pplatform=36`。这不改变目标 SDK 35。离线版支持 Android 6.0 及以上。首次构建会在 `build/` 生成本地测试密钥，不应作为正式签名使用。

按[离线构建和审查](offline-guide.md#从源代码构建)整段执行。该流程先运行核心测试，再用同一条 APK 路径完成构建、离线检查、审查和两次物料清单校验。另行运行 `./scripts/test-hosts.sh` 检查宿主接入。若任一步失败，请保留输出并排查，不要继续安装旧包。

只安装本轮成功时打印的 APK。需要命令行安装时，先将 `FLUXGRAM_PREVIEW_APK` 设为该路径，对照打印的 SHA-256 后执行 `adb install -r "${FLUXGRAM_PREVIEW_APK:?请指定已复核的 APK}"`。自行生成的签名不同，无法原地升级其他签名的包。卸载应用会删除本地数据。

使用 Gradle 9.9.2 和 [UI 测试说明](../tools/README.md) 运行 Android 测试，首次需要下载 Maven 依赖。

```bash
GRADLE=/absolute/path/to/gradlew ./tools/test-ui.sh
```

## 单独构建诊断版

在项目根目录沿用上面的 JDK 和 Android SDK 设置。以下命令将本地测试签名的诊断 APK 放到新目录，再检查同一路径的签名、对齐、权限和网络配置。它不安装应用或发起请求。

```bash
(
set -eu
mkdir -p build
out=$(mktemp -d "$PWD/build/diagnostic.XXXXXXXX")
apk="$out/illgram-network.apk"
FLUXGRAM_DIAGNOSTICS_APK="$apk" ./diagnostics/build.sh
python3 -B scripts/check-diagnostics.py "$apk"
)
```

指定的 APK 必须是尚不存在的绝对路径，目录要可写，与诊断构建目录同一文件系统且支持硬链接。文件已存在或校验失败时停止。省略该环境变量时仍按原脚本写入默认位置，可能覆盖上次的本地构建。

## 复现完整客户端源码

默认构建不含网页小组件的精简候选。官方分支用于对照。脚本要求新路径、Git 与足够空间，按固定提交取回宿主和子模块。历史补丁保留原验收时的内容。本地开发快照请使用当前脚本安装叠加层，不要重复套用旧补丁。

```bash
./scripts/checkout.sh /tmp/flux-mg core
# 或使用官方对照
./scripts/checkout.sh /tmp/flux-official official
```

如已有精简候选的干净检出，请先排除三个 twidget 子模块并执行 `./scripts/pin-tinylid.sh /path/to/checkout`，然后运行 `python3 scripts/apply.py /path/to/checkout --without-widgets`。更新旧版前请保存本地修改，并优先在新的上游副本中验证。`--update-overlay` 用于更新已有叠加层。脚本检查上游版本、聊天列表菜单插入位置及文件冲突。使用原始补丁时先 `git apply --check` 再 `git apply`。

```bash
python3 scripts/verify-api/verify.py /tmp/flux-mg --fetch-collection
```

[接口预检](../scripts/verify-api/README.md)使用 SDK 36。完整构建另需 NDK 27.2.12479018、CMake 3.22.1、对应宿主的构建依赖、自己的应用标识和签名。不要把 API 凭据或密钥放进源码包。参见[构建记录与限制](status.md)。

## 编译和验收

完成 [ARM64 准备](native-build.md) 后执行 `./scripts/build-candidate.sh /tmp/flux-mg`。精简宿主按 `scripts/mg_layers.py` 中的顺序应用补丁。使用 `scripts/patch.sh` 导出时保留 `--without-widgets`。`scripts/verify-patch.py` 同时核对导出内容、各层叠加的预期结果与本地宿主。标准版本只核对基础两层。历史验收记录里的[上轮补丁](validation/control/Fluxgram-MercurygramCore.patch)仅供对照。需要装机检查时设 `ILLGRAM_DEVICE_TEST=1`，每次用新的 `FLUX_CANDIDATE_RUN`。使用已有依赖缓存时可设 `ILLGRAM_OFFLINE_BUILD=1` 并指定已核验的本地 `FLUX_COLLECTION_JAR`。

13 版在 Android 清单和网络安全配置中禁止明文 HTTP，旧的 HTTP 服务可能无法加载。云备份与设备迁移规则均排除应用数据。换机前请另行确认需要保留的本机内容。当前仅完成离线编译和清单检查。双账号切换、锁屏收信、媒体通话与不同厂商的迁移行为仍待实测。详见[验收记录](status.md)与[真机清单](acceptance.md)。
