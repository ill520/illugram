# illgram 安卓 27d 代理池引擎选型

2027-01-01，C-27d-pool，基线 7983be3。选 XTLS/Xray-core v26.12.31 的独立命令行进程，从固定源码裁去只供服务端回退限速的依赖。仅允许通过受限的标准配置和本机 SOCKS5 通信。未经裁剪或依赖校验失败的版本禁止进入宿主。选型完成不等于原生构建、功能验证或发布许可已完成。

## 候选比较

| 候选与依据 | 协议与账号 | 许可及维护 | 上游 Android ARM64 压缩包参考 |
|---|---|---|---|
| [Xray-core v26.12.31](https://github.com/XTLS/Xray-core/tree/b1ed35bdafa1625a8764fe8df95009fc66df0841) 与 [libXray v1.261231.0](https://github.com/XTLS/libXray/tree/3f1c73736080fa14e483725f863cb11ff28effac) | SS、SS2022、VMess、VLESS 含 REALITY、Trojan、Hysteria 2，可分入口和出口。SSR、TUIC、AnyTLS 不支持 | 本体 MPL-2.0，封装 MIT。取同一版本核心，避免封装的全局状态和额外接口。需维护小范围源码裁剪 | [16,046,035 字节 ZIP](https://github.com/XTLS/Xray-core/releases/tag/v26.12.31) |
| [mihomo v1.19.36](https://github.com/MetaCubeX/mihomo/blob/v1.19.36/LICENSE) | 八类协议覆盖最广，多监听可按 proxy 分配出口 | 固定版根许可原文 GPLv3。检查 go.mod 指定版本与 replace 后的 143 项，其中 13 项含 GPLv3 或更新版本条款，1 项 LGPLv3，chacha 根授权缺失。拒绝并入。协议更新快，插件另装和追溯依赖成本高 | [24,044,862 字节 gzip](https://github.com/MetaCubeX/mihomo/releases/tag/v1.19.36) |
| [v2ray-core v5.53.0](https://github.com/v2fly/v2ray-core/tree/b53bebbb859f2970e99432d53047a1bb8620e987) | SS/2022、VMess、普通 VLESS、Trojan、Hysteria 2，标签分流。缺 REALITY、SSR、TUIC、AnyTLS | MIT，Go 模块摘要 h1:+QbiwZyHPyNB/n8jYXgBuTE97/RuaeUOrGI+PuF/rXA=。有稳定发行和源码构建，依赖兼容性未放行，补 REALITY 需额外维护 | [18,773,863 字节 ZIP](https://github.com/v2fly/v2ray-core/releases/tag/v5.53.0) |

压缩格式和附带文件不同，数字只作参考，不等于成品增量。三者都是 Go 运行时，多账号共享进程能摊薄内存，分进程可隔离故障但常驻成本随实例增长。耗电主要受探测频率、并发、唤醒和连接保活影响。只按需启动、限制并发，关闭不用的实例，默认不定时刷新。未测 PSS、耗电、冷启动或成品体积，不声称有实测排名。集成后建议在同一 ARM64 设备比较空闲、1 号和多号相同流量下的内存、电量及连接时延。

## 固定与许可门槛

- Xray-core 选取 libXray 固定的提交 b1ed35bdafa1625a8764fe8df95009fc66df0841。Go 代理模块 v1.260327.1-0.20261231044821-b1ed35bdafa1 的 ZIP SHA256 为 c6c373d92051568858de78c78982f272e08d86ca8c6cffdeadaf6dc50e4e7e28，重算文件树摘要并核对 [Go 校验库](https://sum.golang.org/lookup/github.com/xtls/xray-core@v1.260327.1-0.20261231044821-b1ed35bdafa1) 为 h1:VTk7xyocfeLQoiRv112eddNN8h64XVEvzviPz6OySpo=。Go 1.27.5，目标 android/arm64。禁用远程运行时更新、规则下载和外来二进制。
- 未裁剪的 Android CLI 依赖图含本体 44 模块，缩窄到协议集仍有 24 模块。两条路径均经 [REALITY](https://github.com/XTLS/REALITY/blob/4bb46b2afd8b/tls.go) 引入 [juju/ratelimit v1.0.2](https://github.com/juju/ratelimit/blob/v1.0.2/LICENSE)，LGPLv3 带链接例外，按工单仍禁止。裁去服务端限速路径，拒绝非零限速配置，去掉模块声明和校验记录，验证最终依赖清单，拒绝新增未审项。保留修改说明、许可证、署名和完整相应源码的获取方式。
- 依赖中存在 Apache-2.0，采用独立可执行程序，避免和仅 GPLv2 的宿主链接。按 [Mozilla FAQ](https://www.mozilla.org/en-US/MPL/2.0/FAQ/) 和 [GNU FAQ](https://www.gnu.org/licenses/gpl-faq.html#MereAggregation) 复核实际组合与分发，在法律和源码义务未核清前不发布。若需要独立安装包，类似 Tor 插件可隔离更新和许可，代价为另装、签名校验、跨应用通信及生命周期管理。无论哪种都不能靠拆包放过禁用依赖。
- [Android 10 执行约束](https://developer.android.com/about/versions/10/behavior-changes-10#execute-permission) 要求使用随包安装的只读代码。只从 nativeLibraryDir 启动，标准输入传内存生成的白名单 JSON。无控制端口、VPN、任意配置、脚本和用户指定的探测目标。随机端口和随机认证只存在内存，绑定用不透明标识。未就绪、读取失败、地区不明且原节点失效均等待，通话不能保证代理时阻断并双语提示。
- 参考 [Xray 路由讨论](https://github.com/XTLS/Xray-core/discussions/5580) 与 [V2Fly 讨论](https://github.com/v2fly/v2ray-core/issues/3503)，以固定源码和依赖清单为准。未引入 v2rayNG、NekoBox、AndroidLibXrayLite 实现。仅用自造订阅和回环假服务，禁止原生编译、打包、真实登录和真机。
