# illgram 隔离指令测试

在原生客户端内测试从中文示例到打开页面的流程。测试电脑默认按规则回复。09 起也可选择由 Mac 上的 Qwen3-0.6B 离线识别。两种方式均不请求供应商，无需密钥。控制台默认关闭。仅专用测试变体带有隔离标记，且配套的短期证书仍有效时，才显示「模型与指令」。在普通版本中，开启控制台可查看账号筛选、聊天授权和待审批草稿。

## 在手机上操作

1. 本人登录获准使用的测试账号并解锁客户端。按下文连接测试电脑。在聊天列表右上角点「⋮ → AI」，开启「AI 控制台」，点「模型与指令」。界面应显示「隔离测试」。
2. 测试模型时开启「使用 Mac 本地模型」。在示例行左右滑动，点「打开设置」或「打开搜索」。点「检查指令」后核对指令和模式。此时尚未请求服务，可以返回修改或取消。
3. 在 60 秒内点「发送测试指令」。看到建议后，核对页面名称，再在 60 秒内点「确认打开」。取消或超时都不会跳转。

可以手动输入与示例完全相同的文字。其他输入留在手机上。示例「打开搜索和设置」经本人确认后也会发给测试电脑，它包含两个目标，返回后应拒绝跳转，不显示「确认打开」。不提供自由聊天、账号读取、代发、建群或建频道操作。新建群组只进入原生首屏，新建频道只进入原生介绍页。账号选择由本人在原生选择器完成，没有其他可用账号时应显示提示。

## 测试电脑准备

- 使用已获准的独立测试设备或无真实数据的专用模拟器。宿主源码与工具链见[本机构建说明](native-build.md)。下列命令从扩展工程根目录执行。只对目标设备建立临时连接，保持其他设备、代理、证书库及应用不变。
- 需要 Python 3.11 以上、OpenSSL 3 以上与 Android 平台工具。用新的私有目录。若路径已存在，更换目录，避免覆盖原有测试材料。

```sh
python3 -IB scripts/isolated_commands.py prepare build/isolated07
export ILLGRAM_TEST_ASSETS="$PWD/build/isolated07/assets"
export ILLGRAM_DEVICE_TEST=1 ILLGRAM_OFFLINE_BUILD=1
```

按本次使用的缓存和宿主路径设置 `FLUX_COLLECTION_JAR` 与新的 `FLUX_CANDIDATE_RUN`，使用 `scripts/build-candidate.sh` 生成 ARM64 测试包。安装检查保留相同的 `ILLGRAM_TEST_ASSETS`。只有测试变体会接收已校验的公开终端证书。私钥保存在本机忽略目录的 `.env`，不进源码、测试 APK 或归档。证书有效期为三天，过期后需生成新的一对证书与测试包。

选择一个服务在前台运行。只测试规则时使用以下命令。

```sh
python3 -IB scripts/isolated_commands.py serve build/isolated07
```

要测试真实的本机推理，在 Mac 上准备支持 Unix 套接字的 [llama-server](https://github.com/ggml-org/llama.cpp/tree/master/tools/server) 和 [Qwen 官方 Q8_0 权重](https://huggingface.co/Qwen/Qwen3-0.6B-GGUF/blob/23749fefcc72300e3a2ad315e1317431b06b590a/Qwen3-0.6B-Q8_0.gguf)。本机运行器报告版本 1.2.0，提交 7b923e60a。权重按 [Apache-2.0](https://huggingface.co/Qwen/Qwen3-0.6B-GGUF) 许可，运行器按 [MIT](https://github.com/ggml-org/llama.cpp/blob/master/LICENSE) 许可，均未随工程分发。将权重放在本机构建目录，运行以下命令，等终端提示模型已就绪。

```sh
python3 -IB scripts/local_commands.py build/isolated07 build/local-inference09/Qwen3-0.6B-Q8_0.gguf
```

脚本先核对 [官方文件记录](https://huggingface.co/Qwen/Qwen3-0.6B-GGUF/raw/23749fefcc72300e3a2ad315e1317431b06b590a/Qwen3-0.6B-Q8_0.gguf) 中的 639446688 字节和 SHA-256 `9465e63a22add5354d9bb4b99e90117043c7124007664907259bd16d043bb031`，随后在私有临时目录启动离线进程。模型只通过 Unix 套接字接收固定示例和候选页面说明。模型服务也支持规则模式，手机上未开启本地模型开关时不会推理。

另开终端，核实授权目标的连接编号、包名、签名及设备安装摘要。将连接编号保存在本次终端的 `ILLGRAM_TRANSPORT` 变量。使用 `--no-rebind` 避免替换已有映射。如果端口被占用，先停止本次准备，不移除别人的映射。

```sh
adb -t "$ILLGRAM_TRANSPORT" reverse --no-rebind tcp:49173 tcp:49173
```

测试结束后，只移除本次成功创建且仍指向同一目标的映射。在服务终端按 Control+C 停止服务。

```sh
adb -t "$ILLGRAM_TRANSPORT" reverse --remove tcp:49173
```

## 数据与故障处理

- 模型只提供候选页面。返回值需匹配当前示例，电脑与手机各检查一次，不匹配时不补答案。失焦或离开指令页后需重新选择本地模式。仅启动规则服务时，本地模式将提示启动配套服务。
- 单次本地推理上限为 8 秒，超时会结束模型进程。若提示超时，请退出该服务，重新运行本地模型命令并重新确认。服务还会拒绝用时达到 10 秒的迟到结果。遇到版本不匹配时检查程序和测试包是否来自同一版。

- 客户端固定连接回环地址，只为这次连接信任配套公开证书，保留主机名校验。未配置、过期、证书不匹配或断线时停止请求。不会切换到其他服务。若测试版中缺少入口，检查测试变体、证书有效期和设备时间。更换证书须构建新的配套测试包。
- 服务只接收标准请求格式、固定系统说明、页面清单和 23 条预设示例之一。认证头是本次生成的随机测试值。端口仅用于测试，该随机值不能证明调用者身份。不要把服务暴露到局域网，也不要接入真实数据、密钥或计费服务。
- 回复只允许单个完整的候选页面代号。双意图、未知代号、工具调用、截断和超限回复均不允许导航。确认时限为 60 秒，请求等待上限为 25 秒。失焦、离页或取消后丢弃回调。取消无法收回已经到达电脑的示例。
- 测试接口使用 [Chat Completions 的请求格式](https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create)。连接方式参考 Android 的[本地开发服务器说明](https://developer.android.com/develop/ui/views/layout/webapps/access-local-server)和[证书信任说明](https://developer.android.com/privacy-and-security/security-ssl)。没有嵌入第三方模型 SDK。
