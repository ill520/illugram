# 代理配置的兼容性与账号范围

**0.6.0 离线版只给当前示例账号保存一条加密配置。** 两个固定版本的 Android 客户端都把原生代理设置应用到全部账号。离线版不会写入宿主设置，无法证明账号间的网络隔离。「本地解析自检」仅检查自有记录能否读取和解析。「连接失败预案」展示本地状态和处理建议，不会测试网络、轮换节点或回退直连。

## 上游核对

2026-12-27 UTC 先核对本地固定提交和 GitHub 上的上游代码、社区报告，再改动原有解析器和界面。版本、提交和下载统计分别取证。

| 项目与源码 | 维护迹象与下载证据 | 接入成本与选择 |
|---|---|---|
| [Mercurygram 开发提交 de8f1c5249ce884b834ccd611c411c0e8afc3dbf](https://github.com/Mercurygram/Mercurygram/tree/de8f1c5249ce884b834ccd611c411c0e8afc3dbf)，13.4.6（7421） | 该提交日期为 2026-12-21。12 月 26 日又发布[预发行版 13.4.6.0.6](https://github.com/Mercurygram/Mercurygram/releases/tag/13.4.6.0.6)。[发布接口](https://api.github.com/repos/Mercurygram/Mercurygram/releases?per_page=5)在 12 月 27 日 06:54 UTC 返回该版普通 arm64-v8a APK 的 `download_count` 为 100。这个数字只适用于该附件，不能算作固定提交、功能使用量或活跃用户数。 | [设置页](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/ui/ProxySettingsActivity.java#L220-L252)在添加时写全局偏好并启用代理。[选中列表项](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/ui/ProxyListActivity.java#L487-L533)还涉及 Tor 对代理配置的管理。[刷新列表](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/ui/ProxyListActivity.java#L769-L792)会按条件检查连通性。参考手选流程，不复用页面和网络调用。 |
| [Telegram Android 4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7](https://github.com/DrKLO/Telegram/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7)，13.4.6（7421） | 2026-12-08 更新至此版本。[发布接口](https://api.github.com/repos/DrKLO/Telegram/releases?per_page=5)同次查询最近五条均无附件，首条是 2024-11-20 的 release-11.4.2-5469。无对应下载数，不据此推断项目停更或装机规模。 | [链接解析](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/src/main/java/org/telegram/utils/proxy/ProxySettings.java#L228-L318)用 Android Uri、IDN、AndroidUtilities 等解析多种链接。[导入界面](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/src/main/java/org/telegram/ui/ProxySettingsActivity.java#L185-L198)会注册剪贴板监听。只借鉴字段对应关系，保留显式粘贴和独立 Java 解析。 |

**全局范围的依据。** Mercurygram [初始化](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/tgnet/ConnectionsManager.java#L677-L689)读取共享的 `mainconfig`。[应用变更](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/TMessagesProj/src/main/java/org/telegram/tgnet/ConnectionsManager.java#L1041-L1082)若未被 Tor 拦截，会遍历全部账号槽位。[Telegram 对照](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/TMessagesProj/src/main/java/org/telegram/tgnet/ConnectionsManager.java#L994-L1032)也遍历全部槽位。原生方法接受账号参数，单独调用它仍无法保证启动、重连和切换账号后的行为。两棵源码树的 `utils/proxy/ProxySettings.java` 对应同一 Git 对象 `1914e5c9b6f4d8275d7add203439a8dc624da7df`，属于同源实现。

**许可和权限。** [Mercurygram](https://github.com/Mercurygram/Mercurygram/blob/de8f1c5249ce884b834ccd611c411c0e8afc3dbf/LICENSE)与 [Telegram](https://github.com/DrKLO/Telegram/blob/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7/LICENSE) 根目录均提供 GPL 第 2 版文本，两个 `ProxySettingsActivity.java` 文件头注明 GPL v2 或后续版本。此次在已有 GPL-2.0-or-later 模块内独立实现，没有复制上游代码、引入外部 SDK、原生库或插件。完整宿主的第三方许可仍需分项核查，见完整工程的 `docs/host-licenses.md`。两者主清单均申请 INTERNET，离线版延续零申请权限，无需读取文件、访问局域网或后台刷新。真实代理连接可能向运营方暴露客户端 IP 和连接时间，订阅链接也可能含授权信息。

## 社区反馈如何影响设计

- [Mercurygram #190](https://github.com/Mercurygram/Mercurygram/issues/190) 于 2026-12-21 报告启动后长期显示连接中。报告未确认根因。这里把本地格式、网络可用性和超时处理建议分别呈现，不以本地校验成功推断已连接。
- [Telegram Desktop #31404](https://github.com/telegramdesktop/tdesktop/issues/31404) 于 2026-10-04 报告两条剪贴板导入路径结果不同，已关闭。[#30776](https://github.com/telegramdesktop/tdesktop/issues/30776) 报告超大列表导致文件描述符耗尽，12 月 9 日仍有更新。两者是桌面端反馈，不能证明 Android 存在相同故障。离线版只在用户操作时解析，限制输入和候选数量，不批量检查连接。
- [Nekogram #356](https://github.com/Nekogram/Nekogram/issues/356) 于 2026-07-25 报告 Android 17 局域网 SOCKS5 超时，已关闭。未验证报告者推测的权限原因。将来若做受控网络验证，须区分系统拒绝、超时和凭据问题。

## 离线验收

1. 在「代理配置」选择「手动填写 SOCKS5」或「手动填写 MTProto」，按原文填写授权字段。SOCKS5 用户名和密码同时提供或同时留空。地址和凭据遮挡显示。预览后再次确认才会覆盖当前账号的旧绑定。
2. 也可将下列虚构列表粘贴至「粘贴本地配置」，点「脱敏预览」。预期可选 2、重复 1、无效 1、不支持 1。第 2 行和第 4 行的地址掩码相同，可用行号区分。第 5 行显示端口提示，第 6 行不会下载。

```text
# 本地示例
tg:socks?host=demo.example&port=1080
https://telegram.dog/socks?server=demo.example&port=1080
socks5://different.example:1080
tg://socks?server=demo.example&port=0
https://list.example/subscription
```

3. 可用单层标准或 URL 安全 Base64 包装 UTF-8 列表，支持开头的 BOM、空行和整行 `#` 注释。行号按解码后计算。总输入最多 65,536 个 UTF-16 代码单元，单行 2,048，最多保留 128 条不同配置。问题仅列前 5 项，不回显链接和底层异常。Base64 无保密作用。
4. 支持 `socks5://`、`tg:socks`、`tg:proxy`、对应 `tg://` 链接及 t.me、telegram.me、telegram.dog 的对应 HTTPS 路径。地址字段 `server` 与 `host` 只能选一个。保留 ASCII 域名、IPv4 和常规 IPv6 校验。跳过在线订阅地址、HTTP 和 WEB 代理，拒绝重复字段、未知参数及无效凭据。不会主动读取或清除系统剪贴板。
5. 手选后检查确认框中的账号与全局范围提示。取消应保留原绑定。确认只把所选一条交给已有的[本机保险库](../preview/src/org/fluxgram/preview/PrivateVault.java)。切换示例账号核对状态，再打开「连接失败预案」。预案只读，既不改配置也不产生连接。

[解析器测试](../android/test/org/fluxgram/ui/ProxyCatalogTest.java)、[界面测试](../android/test/org/fluxgram/ui/ProxyPanelTest.java)及[损坏记录回归](../android/test/org/fluxgram/ui/CredentialRepairTest.java)在隔离的 JUnitCore 和 Robolectric API 34 环境合计通过 14 项，使用合成数据。未登录账号、接入宿主、访问任何真实代理或验证真机联网行为。
