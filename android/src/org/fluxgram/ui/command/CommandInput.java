// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import org.fluxgram.ui.UiText;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

final class CommandInput {
  private static final String PATH = "/chat/completions";
  private static final Pattern DOMAIN = Pattern.compile(
      "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}");
  private static final Pattern MODEL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");
  private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9._~+/=-]{1,2048}");
  // Android 7–9 require the explicit script property instead of the Is prefix.
  private static final Pattern SHORT_COMMAND = Pattern.compile(
      "[\\p{sc=Han}\\p{So}A-Za-z 。，、！？：；“”「」《》,.?!]{1,48}");
  private static final Pattern COMMAND_TEXT = Pattern.compile("[\\p{sc=Han}A-Za-z]");

  private CommandInput() {}

  static String endpoint(String input) {
    if (input == null || input.isEmpty()) throw invalid(UiText.pick("请填写服务的 HTTPS 地址。", "Enter the HTTPS service URL."));
    if (input.length() > 512 || input.indexOf('%') >= 0 || input.endsWith(":"))
      throw invalid(UiText.pick("请使用简短的接口地址，不要带转义字符或空端口。", "Use a short URL without escapes or an empty port."));
    final URI uri;
    try { uri = new URI(input); }
    catch (URISyntaxException e) { throw invalid(UiText.pick("地址格式有误，请检查域名、端口和路径。", "Invalid URL. Check the domain, port and path.")); }
    String host = uri.getHost();
    if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null)
      throw invalid(UiText.pick("请使用以 https:// 开头的完整服务域名。", "Enter a full service domain starting with https://."));
    host = host.toLowerCase(Locale.ROOT);
    if (host.length() > 253 || !DOMAIN.matcher(host).matches()
        || host.endsWith(".localhost") || host.endsWith(".local"))
      throw invalid(UiText.pick("仅支持 HTTPS 服务域名，不支持本机、内网名称或数字地址。", "Use a public HTTPS domain. Local names and numeric addresses aren’t supported."));
    int port = uri.getPort();
    if (port == 0 || port > 65535 || uri.getRawAuthority().endsWith(":"))
      throw invalid(UiText.pick("请检查服务端口，应在 1 到 65535 之间。", "Use a port from 1 to 65535."));
    if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null)
      throw invalid(UiText.pick("地址里不能包含账号、令牌、查询参数或片段。", "Remove account details, tokens, query parameters and fragments from the URL."));
    String path = uri.getRawPath();
    if (!path.matches("(?:/[a-zA-Z0-9_~.:-]+)*/?") || !uri.normalize().equals(uri)
        || path.endsWith("/.") || path.endsWith("/..") || path.startsWith("/../"))
      throw invalid(UiText.pick("路径应为服务的基础路径或完整接口，不要使用相对路径。", "Enter the base path or full endpoint without relative paths."));
    if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
    if (path.endsWith("/responses") || path.endsWith("/models"))
      throw invalid(UiText.pick("这里需要对话补全接口，请检查服务地址。", "Check the URL. A chat completions endpoint is required."));
    if (path.isEmpty()) path = "/v1";
    if (!path.endsWith(PATH)) path += PATH;
    return "https://" + host + (port == -1 || port == 443 ? "" : ":" + port) + path;
  }

  static void check(String model, String token, String command) {
    if (model == null || !MODEL.matcher(model).matches())
      throw invalid(UiText.pick("请填写服务支持的模型名称，不要带空格，最多 128 个字符。", "Enter a supported model name with no spaces, up to 128 characters."));
    if (token == null || !TOKEN.matcher(token).matches())
      throw invalid(UiText.pick("请填写本次访问令牌，不要带空格、换行或认证前缀。", "Enter a token without spaces, line breaks or an authentication prefix."));
    if (command == null || command.length() > 48 || !SHORT_COMMAND.matcher(command).matches()
        || !COMMAND_TEXT.matcher(command).find())
      throw invalid(UiText.pick("请输入一条简短的导航指令，最多 48 个字符。不要填写号码、链接或聊天内容。", "Enter one navigation command of up to 48 characters. Omit numbers, links and chat content."));
  }

  private static IllegalArgumentException invalid(String message) {
    return new IllegalArgumentException(message);
  }
}
