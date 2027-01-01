# 在 Linux 上运行 Android 界面测试

这套独立 Gradle 工程使用 JUnit 4 和 Robolectric 4.14.1，无需模拟器、签名文件或 Telegram 登录。覆盖 `core/src`、`android/src` 和 `preview/src` 中的 Java 逻辑、Android 视图与预览界面。测试源在 `android/test`。宿主客户端和 Android 系统安装流程需另外验证。

准备 Linux x86-64、JDK 21、Gradle 9.x、Android SDK Platform 35。设置 `JAVA_HOME` 和 `ANDROID_HOME` 后，在项目根目录运行以下命令。若系统已有 Gradle，可省略 `GRADLE`。使用现有 Telegram 源码仓库的 Gradle Wrapper 时，传入可执行文件的绝对路径。

```bash
export GRADLE=/absolute/path/to/Telegram/gradlew
./tools/test-ui.sh
```

- 首次运行需要访问 Maven Central 和 Google Maven。Gradle 会在本地提取 AndroidX 测试 AAR 的字节码并准备预插桩的安卓系统包。使用 API 34 运行，API 35 供 Robolectric 解析资源。第一次成功后可加 `--offline`。
- 只有 Android SDK Platform 36 时可加 `-Pplatform=36`。它只改变编译时使用的公开 Android API。
- 默认测试报告位于 `build/ui/reports/tests/test/index.html`。可用环境变量 `UI_TEST_BUILD_DIR` 指定其他输出目录。不要将缓存和测试运行库打包进产品。
- 只验证运行环境时执行 `./tools/test-ui.sh --tests org.fluxgram.ui.RuntimeTest`。探针会在 Android 14 的原生图形模式绘制一个视图并校验中心像素。
- [BoardTest](../android/test/org/fluxgram/ui/BoardTest.java) 使用真实控件触发收件箱筛选、账号切换、搜索、权限调整、待办和审批。测试替身只负责接收打开聊天和填写编辑器的请求，不会向 Telegram 发送消息。
- [PreviewTest](../android/test/org/fluxgram/ui/PreviewTest.java) 将模拟界面截图写入项目根目录下的 `build/previews/`。它使用预览数据。
- 新增测试可参考 [RuntimeTest](../android/test/org/fluxgram/ui/RuntimeTest.java)。这里没有加载 Manifest 或应用资源。测试进程的工作目录为项目根目录。
