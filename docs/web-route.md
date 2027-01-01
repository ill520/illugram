# 外部网站下载与账号线路

范围限于 ImageLoader 发起的外站图片、封面查询和文件下载。Telegram 原生传输、系统浏览器等入口不在本层。

## 设计依据

- [OkHttp 4.12.0 的 RouteSelector](https://github.com/square/okhttp/blob/parent-4.12.0/okhttp/src/main/kotlin/okhttp3/internal/connection/RouteSelector.kt) 在 SOCKS 路径保留未解析的目标名，避免先在本机查询。许可为 [Apache-2.0](https://github.com/square/okhttp/blob/parent-4.12.0/LICENSE.txt)。
- [Glide 4.16.0 的 HttpUrlFetcher](https://github.com/bumptech/glide/blob/v4.16.0/library/src/main/java/com/bumptech/glide/load/data/HttpUrlFetcher.java) 关闭自动重定向，限制跳转次数并清理上一次连接。此文件适用[主许可 BSD-2-Clause](https://github.com/bumptech/glide/blob/v4.16.0/LICENSE)。
- 只参考处理顺序和资源管理方法，未复制代码或引入依赖。

## 原有行为

文件在判断线路前用系统解析器检查目标。图片与封面允许连接库自动跟随跳转。跟随全局的分支直接调用无参数的 `openConnection()`，即使启用应用内代理，连接也可能经系统默认网络直连。已打开的流不随槽位失效。

[SOCKS5 规范第 6 节](https://www.rfc-editor.org/rfc/rfc1928#section-6) 中 CONNECT 应答的 BND.ADDR 表示代理绑定的地址，不能证明目标域名最终指向公网地址。代理不能同时证明目标安全并固定该地址时，拒绝这个域名，禁止改走本机解析或直连。

## 现在的规则

| 发起账号的线路 | 外站图片、封面和文件 |
| --- | --- |
| 明确选择直连 | 检查系统解析结果，显式直连 |
| 跟随全局且应用内代理关闭 | 检查系统解析结果，沿用系统默认连接 |
| 指定代理或跟随已启用的全局代理 | 只允许有效的免认证 SOCKS5 访问可检查的公网 IP 链接 |
| Tor 接管 | 另须确认当前本地 SOCKS 端口已经就绪，沿用上行目标限制 |
| 等待、登录环境失效、切换中、线路已过期或不支持 | 停止本次任务，不解析目标，不自动重试或回退到其他线路 |

当前代理接口没有可验证且能锁定地址的远端解析结果。因此代理下常见的域名图片、封面和文件会下载失败。配置的代理服务器自身若用域名，建立到代理的连接仍可能需要本机解析该入口。直连保持原有系统解析和连接方式，解析检查与系统建连之间没有固定 IP。

每次任务先订阅失效通知，保存账号与版本并复读。切线时机场池先将该槽版本置零，下载层同步标记失效、断开该槽连接，机场池再发布新版本。版本只比较是否相等。下载层不写版本，不等待工作线程退出。读流前后、重试、封面派生及结果交付时都复用最初的版本。HTTP 库自动跳转已关闭，最多跟随五次，每次重新检查线路和地址，文件任务仅向同源目标传递收到的 Cookie。

同一链接的在途图片、封面、文件和延迟重试按账号区分。文件查询和取消传入来源账号。旧版无账号的封面预取入口不再启动请求。文件进度和新下载的 HTTP 文件沿用 27c 的账号隔离，读取时仍能命中旧版公共文件。图片和解码缓存继续沿用宿主原有规则。

## 合入和验证

在 27c 原有层之后依次追加 `airport-pool`、`web-route`。本层使用 27c 的 `MgTorClient.readyCallPort()` 和机场层提供的 `AccountRoute` 版本及通知。纯 Java 用例在 `scripts/tests/test_web_route.py` 中使用同名替身，宿主用例在 `scripts/tests/modules_host` 默认入口和 `--web-route` 下使用实际线路切换。测试只用合成地址、回环服务和隔离的测试数据。
