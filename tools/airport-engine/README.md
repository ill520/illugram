# illgram 机场引擎

仅供 Android ARM64 候选版。独立的 Xray 命令行进程从标准输入接收应用生成的 JSON，经随机账号和密码认证后仅提供本机 SOCKS5 TCP。设备端不下载二进制、配置文件、规则库或更新，不启用控制端口。通话不可使用该 TCP 入口。探测到 api.telegram.org 的 TLS 证书及主机名，不能证明所有 Telegram 数据中心都可用。

订阅下载从用户输入的 HTTPS 地址开始，最多跟随三次 HTTPS 跳转，共用同一时限。起点和每个新目标均须通过检查，拒绝压缩响应、内网地址、带登录信息或片段的 URL。响应正文上限 2 MiB，只提取 Subscription-Userinfo 元数据，保留可见错误给宿主处理。下载和节点连接均在解析后检查全部地址，固定第一个公开地址，保留原域名用于证书校验与应用层主机名。节点服务暂不自动轮询同一域名的多个 IP。默认认证与 TLS 参数以 Android 系统为准，需在目标设备验证系统域名校验器、IPv6 以及端口绑定。

在专用空白 ARM64 模拟器运行 `python3 -IB scripts/tests/airport_engine/arm64.py --build "$OUTPUT"`。参数指向本次固定构建的输出目录。脚本核对设备内摘要，用临时证书和回环服务验证五种协议。独立测试进程的待机恢复不能代替安装后应用退后台的复验。

Subscription downloads allow up to three HTTPS redirects within one deadline. Every hop must resolve exclusively to public addresses. The ARM64 test uses the supplied build, checks the on-device digest and runs five protocols against local test servers. Test backgrounding the installed app separately.

测试命令为 python3 -B scripts/tests/airport_engine/check.py -v，需 ANDROID_HOME 指向含 API 36 的 SDK 及 JDK 17。测试仅从补丁提取 Java 类，在临时目录使用随机测试密钥和回环服务，不需要订阅地址或真实 Telegram 账号。Android Keystore、密文写入故障恢复、系统回收后进程清理及真实网络连接仍须另做受控验收。

WebSocket 路径交给引擎前再次校验，禁止用查询参数开启早发选项。订阅下载、正式启动和单次探测分别最多等待 12 秒、6 秒和 7.5 秒。探测已包括进程启动。最多同时执行 6 个网络任务，不排队。超时终止本次等待，清理已登记的资源，不接收迟到结果。系统域名解析可能继续占用后台线程，满员时新任务会立即失败。

默认测试发现已包含引擎规则和五协议集成共 13 项，可用 `python3 -B -m unittest discover -s scripts/tests -p test_airport_engine.py -v` 单独运行。

## 许可、修改与源码

- [Xray-core v26.12.31](https://github.com/XTLS/Xray-core/tree/b1ed35bdafa1625a8764fe8df95009fc66df0841) 与 [REALITY](https://github.com/XTLS/REALITY/tree/4bb46b2afd8b) 保持 MPL-2.0 及附带许可。REALITY 包含 RPRX 和 Go Authors 的代码。未采用 libXray 或其他 Android 客户端封装。工具脚本及宿主适配按各自文件头。没有分发上游商标和宣传素材的授权。
- 本目录的 modules.tsv 按行给出模块名、固定版本、源码 ZIP 的 SHA256、Go 文件树 h1 和适用许可。每一份原始代码都可从 https://proxy.golang.org/ 后接模块名、/@v/、版本及 .zip 获取。每个条目的版本、ZIP 及文件树在解压前校验。仅选中清单内的源目录，使用临时 go.mod 指向本地副本，Go 工具禁用模块网络和自动切换版本。
- 修改范围由 build.py 中的 prune、prepare_modules 完整定义。REALITY 的 tls.go 移除服务端回退限速和相关依赖，Xray 的 infra/conf/transport_security.go 同时拒绝非零限速。transport/internet/reality/reality.go 遇认证失败关闭连接并取消后续浏览。proxy/socks/server.go 限 SOCKS5。main/run.go 关闭日志输出并回报就绪，父进程退出后结束。双方 go.mod、go.sum 剔除 juju/ratelimit。所有原始许可、版权及免责声明继续适用。
- 每次构建生成 assets/ill-airport 下的 licenses.txt、modules.tsv.txt、build.py.txt 和 README.md.txt。包括实际依赖及所用子目录的 LICENSE、NOTICE、PATENTS 和 Go 许可。收到程序者可以保存脚本并去掉 .txt 后缀，按下面步骤获取、核验并重建所有修改后的 MPL 文件。交付前同时保存并提供 --prepare-only 生成的 sources 完整对应源码和上述四个文件。正式分发前须复核源码提供方式及宿主与独立可执行文件的组合许可。

## 构建及复核

1. 使用官方 Go 1.27.5、Python 3 和项目固定的 Android NDK r27c (27.2.12479018)，在项目根目录运行 python3 -IB tools/airport-engine/build.py --prepare-only --output build/airport-review。输出目录必须是新目录。这一步只准备源码、署名并核对 Android 的实际 Go 依赖，不执行原生编译。独立运行时可传 --cache 指定源包缓存。
2. 正常候选构建通过 scripts/build-candidate.sh 调用同一脚本并用 attach.gradle 引入新产物。设置 ANDROID_NDK_HOME 后也可用 python3 -IB tools/airport-engine/build.py --output build/airport-standalone 单独构建。使用 API 24、PIE、16 KiB 页对齐、裁剪路径及固定链接选项，输出 sha256 供复核。已缓存全部源码时设置 ILLGRAM_OFFLINE_BUILD=1 可禁止任何下载。不要把缓存、二进制或私有配置提交入库。
3. 候选构建同时留存裁剪后的 sources、packages.txt、toolchain.json 和 build-proof.json。成包后调用 build.py 的 --verify-apk，按 ARM64 可执行入口和完整文件摘要核对包内引擎，同时逐份比对四份署名材料。缺件、重件、内容变化或归档不一致都会中止。最终归档还会检查 airport-proof.json 是否来自同一候选包。这里只记录工具版本和本次所用文件摘要，工具的发行来源仍需独立核实。
4. 用相同平台及工具链在两个全新目录比较 sha256、packages.txt 和 ELF 结构，并核验实际安装后的权限、生命周期、流量和内存。--prepare-only 并不证明原生构建成功或二进制可重复。
