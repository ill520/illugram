# Android 接口预检

用在 `scripts/apply.py` 完成后，运行完整 Gradle 构建之前。需要 Python 3.9 以上、Git、JDK 17 或 21，以及 Android SDK Platform 36。把 `javac` 加入 PATH，设置 `ANDROID_HOME`，或显式指定 `--android-jar /path/to/android-36/android.jar`。

从 Fluxgram 根目录运行，参数为已安装 Fluxgram 代码的固定版本 Android 客户端源码仓库。

```bash
python3 scripts/verify-api/verify.py /path/to/Telegram --fetch-collection
```

默认从 Gradle 缓存寻找 AndroidX Collection JVM 1.4.2。缓存缺失时，只有传了 `--fetch-collection` 才从 [Google Maven](https://dl.google.com/dl/android/maven2/androidx/collection/collection-jvm/1.4.2/collection-jvm-1.4.2.jar) 下载到临时目录。离线时可直接传入指定版本的 JAR。

```bash
python3 scripts/verify-api/verify.py /path/to/Telegram \
  --collection-jar /path/to/collection-jvm-1.4.2.jar --verbose
```

脚本校验该 JAR 的 SHA-256，临时文件在检查后清理。`--verbose` 会列出提取的声明和上游源码行号。预检不需要 Telegram 登录、API 凭据或 NDK。

## 检查范围

- 核对官方和 Mercurygram 的 Git 提交和 Fluxgram 已安装 Java 文件的内容。版本不符或多次更新后未重新应用代码会中止检查。
- 从上游 Java 源码中选取接入层使用的字段、类和方法声明，生成仅供编译的最小类。检查返回图标、聊天主菜单、ItemOptions 接口与旧设置入口移除情况，编译新页面、文件选择回调及本地功能代码。
- 脚本接受官方提交 `4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7` 和 Mercurygram 提交 `de8f1c5249ce884b834ccd611c411c0e8afc3dbf`。会选取 core、android、integration 和对应宿主目录的 Java 文件，并检查双入口在常规菜单中的顺序。实际提取的声明数与编译文件数以该次预检输出为准。

成功时输出 `PASS`。签名提取依赖该提交的代码排版、首个匹配重载和部分简化的继承关系。上游升级时请先人工核对取到的声明。实际的资源编译、方法实现、完整继承关系、Gradle 依赖、JNI、APK 安装和运行时行为仍需单独验证。Android 工程中的完整 Java 编译入口为 `./gradlew :TMessagesProj:compileDebugJavaWithJavac`。
