// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import org.fluxgram.ui.UiText;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.CookieHandler;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;

/** One explicit request. Never follows redirects, shares cookies, or retries a POST. */
final class CommandTransport {
  interface Open { HttpsURLConnection open(URL url) throws IOException; }

  static final class Failure extends IOException {
    Failure(String text) { super(text); }
  }

  private final Open open;
  private final AtomicBoolean started = new AtomicBoolean();
  private final AtomicBoolean cancelled = new AtomicBoolean();
  private volatile HttpsURLConnection live;

  CommandTransport(Open open) { this.open = open; }

  void cancel() {
    if (!cancelled.compareAndSet(false, true)) return;
    HttpsURLConnection connection = live;
    if (connection != null) {
      // Android implementations may block while closing a stream. Never do that on the UI thread.
      Thread close = new Thread(connection::disconnect, "illgram-cancel");
      close.setDaemon(true);
      close.start();
    }
  }

  private void active() throws Failure {
    if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new Failure(UiText.pick("本次请求已取消。", "Request canceled."));
  }

  CommandRoute run(String endpoint, String model, String token, String instruction) throws IOException {
    active();
    if (!started.compareAndSet(false, true)) throw new Failure(UiText.pick("本次请求已使用，请重新确认。", "Request already used. Confirm again."));
    CommandInput.check(model, token, instruction);
    String url = CommandInput.endpoint(endpoint);
    boolean isolated = IsolatedEndpoint.LOGICAL.equals(url);
    boolean localModel = isolated && IsolatedEndpoint.LOCAL_MODEL.equals(model);
    if (isolated) {
      if (!localModel && !IsolatedEndpoint.MODEL.equals(model))
        throw new Failure(UiText.pick("测试模式不匹配，请重新打开指令页。", "Test mode mismatch. Reopen the command page."));
      IsolatedEndpoint.sample(instruction);
    }
    try {
      if (CookieHandler.getDefault() != null) throw new Failure(UiText.pick("当前连接无法隔离登录信息，请改用独立接口。", "This connection can’t isolate login details. Use a separate endpoint."));
      byte[] body = CommandProtocol.encode(model, instruction);
      active();
      HttpsURLConnection c = open.open(new URL(url));
      live = c;
      try {
        active();
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(body.length);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("Authorization", "Bearer " + token);
        active();
        try (OutputStream out = c.getOutputStream()) {
          active();
          out.write(body);
        }
        active();
        int status = c.getResponseCode();
        if (isolated && status != 200) throw testStatus(status, localModel);
        if (status != 200) throw status(status);
        String type = c.getContentType();
        if (type == null || !"application/json".equals(type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT)))
          throw new Failure(isolated ? UiText.pick("测试服务回复格式不符，请检查电脑与手机的测试版本是否配套。", "Unexpected test response. Check that the computer and phone use matching test versions.")
              : UiText.pick("接口未返回对话数据，请检查地址是否为对话补全接口。", "No chat data returned. Check the chat completions URL."));
        int length = c.getContentLength();
        if (length > CommandProtocol.LIMIT) throw tooLong();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (InputStream stream = c.getInputStream()) {
          byte[] bytes = new byte[4096];
          for (int n; (n = stream.read(bytes)) != -1;) {
            active();
            if (n == 0) throw new Failure(UiText.pick("读取中断，请重新确认后再试。", "Reading interrupted. Confirm and try again."));
            if (buffer.size() + n > CommandProtocol.LIMIT) throw tooLong();
            buffer.write(bytes, 0, n);
          }
        }
        active();
        if (length >= 0 && length != buffer.size()) throw new Failure(UiText.pick("回复不完整，未产生操作建议。", "Incomplete response. No suggestion available."));
        CommandRoute route;
        try {
          route = CommandProtocol.decode(buffer.toByteArray(), localModel ? model : null);
          if (isolated && !IsolatedEndpoint.matches(instruction, route)) throw new IOException();
        } catch (IOException e) {
          throw new Failure(UiText.pick("没有得到完整、可用的页面建议。请只描述一个要打开的页面。", "No valid page suggestion. Describe just one page to open."));
        }
        active();
        return route;
      } finally {
        live = null;
        c.disconnect();
      }
    } catch (Failure e) {
      throw e;
    } catch (SSLException e) {
      if (isolated) throw new Failure(UiText.pick("无法验证测试服务，请检查设备时间和测试证书是否配套。", "Can’t verify the test service. Check the device clock and test certificate."));
      throw new Failure(UiText.pick("无法验证服务的安全连接，请检查证书和域名。", "Can’t verify the connection. Check the certificate and domain."));
    } catch (SocketTimeoutException e) {
      throw new Failure(UiText.pick("服务响应超时，未自动重试。", "Service timed out. No automatic retry."));
    } catch (IOException | RuntimeException e) {
      if (isolated)
        throw new Failure(UiText.pick("未连上隔离测试服务，请检查数据线和电脑上的测试服务。没有自动重试。", "Can’t reach the isolated test service. Check the cable and computer service. No automatic retry."));
      throw new Failure(UiText.pick("无法完成请求，请检查网络和接口地址。没有自动重试。", "Request failed. Check the network and URL. No automatic retry."));
    }
  }

  private static Failure tooLong() {
    return new Failure(UiText.pick("模型回复过长，已停止读取。", "Model response too long. Reading stopped."));
  }

  private static Failure testStatus(int code, boolean local) {
    if (local && code == 503) return new Failure(UiText.pick("请在 Mac 上启动配套的本地模型服务，等模型就绪后再试。", "Start the matching model service on your Mac and wait for it to be ready."));
    if (local && code == 504) return new Failure(UiText.pick("本地模型识别超时，请在 Mac 上重启本地模型服务。", "Local model timed out. Restart the model service on your Mac."));
    if (local && code == 502) return new Failure(UiText.pick("本地模型识别失败，请在 Mac 上检查模型服务后重试。", "Local model failed. Check the service on your Mac and try again."));
    if (code == 429) return new Failure(UiText.pick("测试服务繁忙，请稍后再试。", "Test service busy. Try again later."));
    return new Failure(UiText.pick("测试请求未完成，请检查电脑与手机的测试版本是否配套。", "Test incomplete. Check that both devices use matching test versions."));
  }

  private static Failure status(int code) {
    if (code == 401 || code == 403) return new Failure(UiText.pick("服务拒绝了访问，请核对令牌和模型权限。", "Access denied. Check your token and model permissions."));
    if (code == 429) return new Failure(UiText.pick("请求过于频繁或额度不足，请稍后再试。", "Rate limit or quota reached. Try again later."));
    if (code == 402) return new Failure(UiText.pick("服务提示额度不足，本次操作已停止。", "Insufficient quota. Action stopped."));
    if (code >= 300 && code < 400) return new Failure(UiText.pick("接口要求跳转，请直接填写最终的 HTTPS 地址。", "The service requested a redirect. Enter the final HTTPS URL directly."));
    if (code >= 500) return new Failure(UiText.pick("模型服务暂时不可用，请稍后再试。", "Model service unavailable. Try again later."));
    return new Failure(UiText.pick("接口不接受本次请求，请核对模型名称和对话补全地址。", "Request rejected. Check the model name and chat completions URL."));
  }
}
