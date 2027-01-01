# 机场一键变代理池

## 三步开始使用

1. **打开代理池。** 添加账号时，先打开「登录环境设置」，再点「机场一键变代理池」。已登录的账号从「编辑个人资料 → 本账号代理」进入。
2. **导入机场给你的订阅。** 点「粘贴订阅链接」，粘贴后点「导入」。手里是文件就点「从文件导入」。先看有多少个节点可选，再看哪些类型不支持、多少条重复。如果没有可选节点，先检查订阅内容。
3. **核对后继续登录。** 在登录页导入后，测速成功会带你回到登录环境，显示可用数量并预选「自动挑最快节点」。点「继续登录」才会把线路用于登录。已登录账号要自行选点并保存。没有可用节点时点「重试」或另选线路。

订阅链接像密码一样重要，请勿发给别人。想固定某个地方，可以点「指定地区自动选」。想自己挑一条线路，可以点「指定节点」。

| 中文 | English |
| --- | --- |
| 普通代理列表 | Regular proxy list |
| 自动挑最快节点 | Auto-pick fastest node |
| 优先选空闲且延迟低的可用线路 | Prefer available routes with low latency that are not in use. |

## 看懂导入结果

- 「可导入」是能识别、去掉重复后的节点数。「实测可用」是通过 Telegram 连通检查的节点数。「未测」表示还不知道能不能连上。相同连接只保留一次，不支持的类型分别列出数量，例如 SSR、TUIC、AnyTLS。
- 有的机场把剩余流量、到期时间、重置时间或官网提示混在节点名里。识别出的提示单独展示，不会拿去测速。官网地址会隐藏，不会自动打开。若机场另外提供流量或到期数据，优先显示那份数据。显示的流量和时间来自订阅，可能与实际用量有差异。
- 「待确认」按订阅里的条目序号列出看起来像说明、又无法确认的名称。它们不会进入代理池或参加测速。请核对原订阅，给确实要用的节点改名再导入。
- 换订阅前会提示哪些账号可能受影响，确认后才替换。打不开、返回网页、已过期或找不到可导入的节点时保留旧池。「已更新，测速没完成」表示新池已经保存，可点「重试」。用链接导入后，可以手动更新或打开「每 12 小时自动更新」。应用运行时定时更新，重新打开并加载后补做错过的更新。
- 点「移除机场」，核对受影响的账号后点「确认移除」。这些账号会暂停连接，直到你重新选线或手动关闭代理。订阅链接、节点和测速记录会清掉，普通代理、登录凭证和聊天记录保留。若显示移除未完成，请解锁设备、检查存储并重试。

## 选点和通话

登录环境开关默认关闭，沿用原有全局设置。没有全局代理或 Tor 时默认直连。代理池只处理 illgram 自己的 Telegram 连接。

**通话不走机场节点。** 对方或 Telegram 可能看到你的网络地址。默认先问你，选「继续」并关闭确认框后才连接。取消加人会保留原私聊通话。线路正在等待或不可用时，无法开始通话。

- 勾选「本账号不再询问」并继续，只对这个账号的当前线路生效。换线后会再问。要恢复询问，在「编辑个人资料 → 本账号代理」打开「本账号通话直连前询问」。
- 「illgram 设置 → 隐私防护增强 → 通话不走代理时先问我」默认开启。关闭会让本机所有账号跳过询问，重新开启会清除所有账号的免询问记录。

**Calls bypass the pool.** The other party or Telegram may see your IP address. By default, choose Continue to connect. A call cannot start while its route is unavailable. Canceling an invitation keeps the private call active.

- “Don’t ask again for this account” applies to the current account and route. To restore the prompt, open the account proxy page in Edit Profile and enable “Ask before direct calls on this account”.
- “Ask before calls bypass the proxy” in illgram settings → Privacy tools is on by default. Turning it off skips prompts on all accounts on this device. Turning it back on clears every exception.

自动选择优先使用未被其他账号占用、延迟较低的节点。每轮批量探测最多并行 3 个节点，最多等待 8 秒。大订阅可能无法一轮测完，未测不等于故障。需要时可指定单个节点重测。登录期间、指定单个节点时都不自动换线。登录后选了自动模式（含指定地区自动选）才允许原节点连续失败两次后换同区节点，换线后至少等 60 秒才会再换。整机断网不计失败，恢复后先试原节点。地区根据节点名称或旗帜推断，不能证明实际出口位置。原节点无法唯一匹配、没有同区可用节点或地区不明且原节点失效时均等待。Tor 继续遵循原有的全局优先规则。

## 兼容范围和隐私

- 输入上限 2 MiB、1000 个节点。解析 Clash/mihomo YAML 的 proxies 子集（含单层模板合并）、sing-box JSON 的 outbounds 子集、一层 Base64 列表及分享链接。支持可无损转换的 SS、SS2022、VMess、VLESS 含 REALITY、Trojan 和固定端口且无混淆的 Hysteria 2 配置。SSR、TUIC、AnyTLS、未支持的传输选项、跳过证书校验的配置会计数并给出原因。禁止导入控制端口、外部规则和脚本。
- 链接导入、手动更新和自动更新都会用本机网络直接获取订阅，即使正在使用代理池或 Tor。首次导入链接和开启自动更新前，界面会提示服务方可能看到你的公网 IP。网页、外部下载、DNS 和系统推送仍可能直连。
- 仅接受 HTTPS 订阅，允许最多三次 HTTPS 跳转，逐跳检查目标，拒绝压缩响应和私网地址。连接使用系统解析器解析订阅和节点主机名，服务提供方及跳转目标可能看到设备的公网地址。探测通过候选节点对 api.telegram.org 做 TLS 握手，不携带登录数据，不能证明所有 Telegram 数据中心都可达。
- 系统密钥库保管密钥，订阅和节点内容加密保存到应用免备份目录。界面遮蔽输入，不主动写入剪贴板。应用无法删除其他应用或输入法已经保留的剪贴板历史，敏感内容建议从文件导入。
- 入口只监听 127.0.0.1，端口、用户名和密码按启动随机生成。只支持 SOCKS5 TCP。需要免认证 SOCKS5 的 HTTP 文件下载也会受限。网页、外部应用、系统推送等不由此入口接管。

## Subscription pool

Open the subscription pool in Login settings. Paste your subscription link and tap Import. After testing, check the available count and the selected “Auto-pick fastest node” option. Tap Continue to login to use it. For an existing account, choose and save the route yourself. If the test was interrupted after an update, tap Retry to test the saved nodes.

Pinned nodes and logins in progress stay on their original node. After sign-in, automatic modes can switch within the same region after two consecutive failures, at most once a minute. A device outage does not count. The app retries the original node when connectivity returns. If no route works, the account waits. Calls require separate consent and use a connection outside the pool.

Subscription downloads use the device network directly, including up to three validated HTTPS redirects. The providers may see your public IP. Keep your link private. The app cannot clear history saved by other apps or keyboards. Review the affected accounts before replacing or removing a subscription. Removal erases the link, nodes and test results. Accounts pause until you choose another route or manually disable the proxy. Sign-in data and chats are kept. If removal fails, unlock the device, check free space and retry.

## 复验

[选型和许可](airport-engine.md) · [编译和署名](../tools/airport-engine/README.md) · [宿主定向测试](../scripts/tests/airport_host/README.md)

纯规则见 core/tests 下的 Airport 系列测试。引擎桥和 ARM64 模拟器测试在 scripts/tests/airport_engine，使用临时测试密钥和合成回环服务。模拟器中的独立引擎已实跑。安装包退后台、设备密钥库、真实登录和真实订阅另验。
