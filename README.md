# illugram

给 Telegram 重度用户的开源安卓客户端。撤回的消息还能看，改过的消息有底稿，看了消息也可以不让对方知道。

![illugram：撤回了，你还看得到。看过了，对方不知道。](docs/readme/hero.png)

[幽灵模式](#幽灵模式) · [防撤回](#防撤回) · [防编辑](#防编辑) · [更多功能](#更多功能) · [隐私](#隐私) · [自己编译](#自己编译) · [English](#english)

界面和操作与官方客户端一致，新增功能都收在「设置 → illugram 设置」里，不打乱你原来的习惯。

> 第一版 27.1.1 只提供源码，暂时没有现成的安装包。

## 幽灵模式

应用里叫「悄悄看＋悄悄打字」。打开后，在普通聊天里看消息、听语音、打字，对方都收不到提示。

![左边是你已经看完消息并在打字，右边对方的手机上仍是单勾，也没有正在输入](docs/readme/ghost.png)

- 已读、已听、正在输入都不发送，录音、上传和选贴纸的提示也一并隐藏。
- 想让对方知道你看过了，在聊天菜单点「现在发送已读」。
- 按账号单独开关，**默认关闭**。
- 对方仍能看到你在不在线，可以在官方的隐私设置里改。

> [!WARNING]
> [Telegram 接口条款](https://core.telegram.org/api/terms)禁止客户端干预已读和输入状态。开启后账号有被限制的风险，请自己权衡。

## 防撤回

对方撤回消息后，原文留在原来的位置，用红字标出撤回时间。私聊、群组和频道都支持。

![左边官方客户端里消息消失，右边 illugram 保留原文并用红字标出已撤回](docs/readme/recall.png)

- 撤回的照片和文件也能保留，点一下预览，长按保存到手机。
- 副本只存在你的手机里，并且加密。可以随时关闭或一键清空。
- 只对开启之后收到的消息有效。照片和文件要先下载完，单个不超过 8 MiB。
- 密聊、限时消息和禁止转发的内容不会留副本。

## 防编辑

对方改过的消息，「已编辑」显示成淡红色。点开消息选「本机编辑记录」，就能看到改之前写的是什么。

![左边聊天里的已编辑标成淡红色，右边弹窗显示编辑前的原文](docs/readme/edit.png)

和防撤回一样，底稿加密存在本机，不上传。

## 更多功能

下面这些已经做完，可以直接用。

| 类别 | 能做什么 |
|---|---|
| **受限内容** | 禁止保存的图片可以手动存相册，看过的阅后即焚图片留在本机并做标记，禁止截图的页面可以截图 |
| **防误发** | 输入前提示正在发给谁，语音先试听再发送 |
| **消息手势** | 左滑编辑自己的文字，跳到某天的第一条消息，时间精确到秒，显示进退群时间 |
| **聊天列表** | 本机快搜、未读高亮、置顶色标、自定义行距和头像形状 |
| **待办和备注** | 轻点消息加进待办，给群和频道写只有自己看得到的备注 |
| **账号** | 藏起指定账号，把增强设置导出后搬到新手机 |

受限内容的例外：付费内容、受限视频和密聊照常受保护。密聊里截图，对方仍会收到通知。

**灰色的选项**还没有完成实测，点开会先说明，由你决定要不要试用。[机场订阅转代理池](docs/airport-pool.md)也已经写好，尚未用真实订阅完整验证。

每项功能的范围和限制见[详细说明](docs/guide.md)。

## 隐私

- 你的数据只保存在两个地方：你的手机，和你自己的 Telegram 账号。
- 项目没有自己的服务器，不收集统计，不收集手机信息。
- 向 Telegram 报告的设备名默认是通用的「Android」，不带真实机型。
- 第三方翻译、地图底图、语音模型下载都先说明会发给谁、发什么，你同意之后才联网。

完整清单见[隐私说明](docs/privacy-inventory.md)。

## 支持的设备

安卓 7.0 及以上，64 位 ARM 手机。目前只在一台小米手机（安卓 16）上完整测过，其他机型和系统还没有逐一验证。遇到问题欢迎提 Issue，截图前请遮住账号和聊天内容。

## 自己编译

illugram 以补丁形式叠加在固定版本的 [Mercurygram](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf) 上。需要 JDK 17、Android SDK 36、NDK 27.2.12479018 和 CMake 3.22.1。

1. 取回宿主源码并叠加 illugram：

   ```bash
   git clone https://github.com/ill520/illugram.git
   cd illugram
   ./scripts/checkout.sh /tmp/illugram-host core
   ```

2. 到 [my.telegram.org](https://my.telegram.org) 申请自己的应用凭证，按[构建说明](docs/native-build.md)写进宿主目录的 `API_KEYS`。本仓库不含任何凭证。

3. 编译：

   ```bash
   ./scripts/build-candidate.sh /tmp/illugram-host
   ```

`API_KEYS` 和签名文件不要提交，也不要发给别人。

## 许可和来源

代码以 [GPL-2.0-or-later](LICENSE) 授权，部分文件沿用上游自己的许可。

感谢 [Telegram for Android](https://github.com/DrKLO/Telegram)、[Mercurygram](https://github.com/Mercurygram/Mercurygram)、[Forkgram](https://github.com/forkgram/TelegramAndroid)、[Nagram](https://github.com/NextAlone/Nagram)、[Nekogram](https://github.com/Nekogram/Nekogram) 和 [Xray-core](https://github.com/XTLS/Xray-core)。逐项出处见 [NOTICE](NOTICE.md)。

illugram 是非官方客户端，与 Telegram 没有隶属关系。请尊重聊天对象的隐私，并遵守当地法律。文中的聊天配图均为虚构内容的示意图。

## English

illugram is an open-source, unofficial Telegram client for Android, built on Mercurygram.

- **Ghost mode.** Read messages and type without sending read receipts or typing status. Off by default. Telegram's API terms prohibit this, so your account may be at risk.
- **Deleted messages stay.** Text, photos and files remain in place, marked in red with the time they were deleted.
- **Edit history.** See what a message said before it was changed.
- **Local only.** Copies are encrypted on your device. There is no illugram server and no analytics.

Version 27.1.1 is a source-only release. The app is available in Chinese and English. It supports Android 7.0 and later on ARM64, and has been fully tested on one Android 16 phone so far.
