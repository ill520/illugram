// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import java.util.List;

/** A single provider session. Test input is fixed. No profile, chat or free text is accepted. */
interface ModelProvider {
  enum Protocol {
    OPENAI("OpenAI 兼容", "/v1/chat/completions"),
    ANTHROPIC("Anthropic", "/v1/messages");

    final String label, path;

    Protocol(String label, String path) {
      this.label = label;
      this.path = path;
    }
  }

  enum Error {
    SELECT("请在当前协议的列表中选择模型。"),
    AUTH("模拟鉴权未通过，已停止。"),
    LIMITED("请求过于频繁，请至少等 2 秒后再试。"),
    UNAVAILABLE("模拟服务暂时不可用，未自动重试。"),
    INVALID("模拟响应无效，已停止。");

    final String label;
    Error(String label) { this.label = label; }
  }

  /** Never carry parser messages, service bodies or causes across this boundary. */
  final class Failure extends Exception {
    final Error error;
    Failure(Error error) {
      super(error.label);
      this.error = error;
    }
  }

  Protocol protocol();
  List<String> models() throws Failure;
  String test(String selectedId) throws Failure;
}
