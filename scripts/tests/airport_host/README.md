# 机场代理池宿主定向测试

从 Fluxgram 目录运行。使用固定 Mercurygram 源码，按 `scripts/mg_layers.py` 的 `BASE + CORE` 顺序完整叠加并联编，保留类目录与该次编译的类路径文本。准备 JDK 17、Android SDK 36、离线 Robolectric API 34 验收目录。每条命令单独遵守项目测试排队规则。

## 持续连接和账号行

工具总测试会自动发现 `test_airport_live_route.py`。它从固定提交取出连接管理器，按当前清单重放相关补丁，包括由补丁新建的路由和界面类，再分别运行 `airport_host/live_route.py` 的两个模式。清单增加时继续重放到最后一层。层数以清单长度为准，末树以本次完整重放后的 Git 树为准。

将 `FLUXGRAM_TEST_HOST` 指向含固定提交的本地 Mercurygram 仓库，即可单独复查这两项，无需联编产物。

```bash
python3 -B -m unittest discover -s scripts/tests -p test_airport_live_route.py -v
```

如需对照旧版，令 `HOST_SOURCE` 指向已叠加到待测版本的源码目录，再分别执行以下两条命令。`live-route` 前一层应分别触发断线漏检和账号行误报的断言，不能把编译失败当作复现。加入该层后两项均应通过。检查使用虚拟时钟和合成连接状态，真实网络和设备界面仍需单独验证。

```bash
python3 -B scripts/tests/airport_host/live_route.py --host "$HOST_SOURCE"
python3 -B scripts/tests/airport_host/live_route.py --host "$HOST_SOURCE" --status-ui-host "$HOST_SOURCE"
```

## 联编宿主

`scripts/tests/modules_host/run.py` 默认运行原有用例后，会在独立进程中调用一次本组测试并透传失败。下列命令用于定向复验，最后一条的 `--accounts` 仅跑旧账号和恢复用例，避免重复运行本组。

- `HOST_CLASSES` 与 `HOST_CLASSPATH` 分别是完整联编的类目录与类路径文本。`REVIEW_ROOT` 与 `ANDROID_JAR` 同 scripts/tests/modules_host/run.py。
- `compile.py` 只供复现最初的 airport-pool 层。验证当前实现需使用完整清单的联编产物。`--baseline` 仅用于验证缺少机场层的旧宿主会失败。

```bash
python3 -B scripts/tests/airport_host/run.py --host-classes "$HOST_CLASSES" --host-classpath "$HOST_CLASSPATH" --review-root "$REVIEW_ROOT" --android-jar "$ANDROID_JAR"
python3 -B scripts/tests/modules_host/run.py --accounts --host-classes "$HOST_CLASSES" --host-classpath "$HOST_CLASSPATH" --review-root "$REVIEW_ROOT" --android-jar "$ANDROID_JAR"
```

仅用自造节点。联编使用正式引擎、订阅与密钥库实现，宿主运行测试则通过测试类路径替换三处边界并拦截 JNI。由 airport_engine 另测安全边界。本组不会验证真实引擎进程、设备密钥库、系统文件选择器、实际推送或真实通话。

Use the full host build through the last registered layer for both commands. The incremental compile helper reproduces the initial airport-pool layer only. The host tests use synthetic data and record local targets at the native boundary. Run the ARM64 engine checks separately.
