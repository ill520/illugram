# 组件和素材来源

### JLaTeXMath

- Android 所用分支为 [dkaraush/jlatexmath-android 7f5bf74a](https://github.com/dkaraush/jlatexmath-android/tree/7f5bf74af829081093b01155dbdd85acd2ee7c90/jlatexmath)。字体目录为 `src/main/assets/org/scilab/forge/jlatexmath/fonts/`。
- 对应 [JLaTeXMath 1.0.7 上游字体目录](https://github.com/opencollab/jlatexmath/tree/cb86da9c5747ba1788fcb913988b98d82cb0bc0d/jlatexmath/src/main/resources/org/scilab/forge/jlatexmath/fonts) 和 [Maven Central 1.0.7 源码包](https://repo.maven.apache.org/maven2/org/scilab/forge/jlatexmath/1.0.7/jlatexmath-1.0.7-sources.jar)。本目录保留源码包的 `META-INF/LICENSE`、`META-INF/COPYING`、字体目录下的 `licences/OFL.txt`、`licences/Knuth_License.txt`。
- 附 [CTAN 发布的 BaKoMa 许可](https://ctan.math.illinois.edu/fonts/cm/ps-type1/bakoma/LICENCE)。该字体集由 Basil K. Malyshev 创作，原始发布位置为 <http://www.ctan.org/tex-archive/fonts/cm/ps-type1/bakoma>。

### 网页脚本

- [Telegram Android 即时阅读复合脚本](https://github.com/TelegramMessenger/Telegram-Android/blob/cc50db9d67a3ca94003fa89aea81ff69e60bea46/TMessagesProj/src/main/res/raw/instant.js)，包含网页内容提取和净化组件。DOMPurify 的压缩版正文位于第 2 行。Readability 相关代码位于第 4–5 行。
- [DOMPurify 3.1.6 源码](https://github.com/cure53/DOMPurify/tree/90a10a14af3d407d4633093d7c3362b23ee4889f/src) 与 [npm 发布包](https://registry.npmjs.org/dompurify/-/dompurify-3.1.6.tgz)，后者包含原始声明及五个源文件对应的 source map。
- [Mozilla Readability](https://github.com/mozilla/readability) 的 [Apache-2.0 授权](https://github.com/mozilla/readability/blob/87ceb71a0e916194e40ccf77e50aead678796565/LICENSE.md)。供对照的源码为 [Readability-readerable.js](https://github.com/mozilla/readability/blob/27ee1e947ec0594c2b86d1b1ce89274612a390df/Readability-readerable.js) 和 [Readability.js](https://github.com/mozilla/readability/blob/87ceb71a0e916194e40ccf77e50aead678796565/Readability.js)。Telegram 未随脚本提供 Mozilla 两段代码各自的精确版本和压缩参数。
- [Apache License 2.0 正文](https://www.apache.org/licenses/LICENSE-2.0.txt)。

### 内置表情

- [Mercurygram 的表情替换提交](https://github.com/Mercurygram/Mercurygram/commit/60abe9c2163a61017d78d211b442698d9dafdcdb) 与[所列生成工具](https://github.com/Mercurygram/TelegramEmojiGenerator/tree/7740271538999d1c38a2a5dad9c58be147eee331)。
- [Twemoji v14.0.2 图像](https://github.com/twitter/twemoji/tree/7a3dad4a4da30497093dab22eafba135f02308e1/assets/72x72) 与 [CC BY 4.0 原文](https://github.com/twitter/twemoji/blob/7a3dad4a4da30497093dab22eafba135f02308e1/LICENSE-GRAPHICS)。
- [Noto Emoji 8998f5dd](https://github.com/googlefonts/noto-emoji/tree/8998f5dd683424a73e2314a8c1f1e359c19e8742)，包含 [72 像素图形输入](https://github.com/googlefonts/noto-emoji/tree/8998f5dd683424a73e2314a8c1f1e359c19e8742/png/72)、[图形授权声明](https://github.com/googlefonts/noto-emoji/blob/8998f5dd683424a73e2314a8c1f1e359c19e8742/svg/LICENSE)、[字体许可](https://github.com/googlefonts/noto-emoji/blob/8998f5dd683424a73e2314a8c1f1e359c19e8742/LICENSE)和[旗帜说明](https://github.com/googlefonts/noto-emoji/blob/8998f5dd683424a73e2314a8c1f1e359c19e8742/third_party/region-flags/LICENSE)。许可范围依[该版本说明](https://github.com/googlefonts/noto-emoji/blob/8998f5dd683424a73e2314a8c1f1e359c19e8742/README.md#license)区分。
