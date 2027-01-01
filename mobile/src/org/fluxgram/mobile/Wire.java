// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.mobile;

import java.util.function.Consumer;
import org.json.JSONException;
import org.json.JSONObject;

/** Every request belongs to exactly one TDLib client. Callers never supply @extra. */
interface Wire {
  void send(JSONObject message, Consumer<JSONObject> reply);

  static JSONObject obj(String type, Object... pairs) {
    if ((pairs.length & 1) != 0) throw new IllegalArgumentException("incomplete JSON");
    try {
      JSONObject packet = new JSONObject().put("@type", type);
      for (int i = 0; i < pairs.length; i += 2) packet.put((String) pairs[i], pairs[i + 1]);
      return packet;
    } catch (JSONException bad) {
      throw new IllegalArgumentException("Invalid JSON field");
    }
  }

  static String type(JSONObject packet) {
    return packet == null ? "" : packet.optString("@type", "");
  }

  static JSONObject failure(int code) {
    return obj("error", "code", code, "message", "CLIENT_ERROR");
  }

  /** Do not pass server-provided strings or account details to UI, analytics, or logs. */
  static String error(JSONObject r) {
    if (!"error".equals(type(r))) return null;
    switch (r.optInt("code", 0)) {
      case -1:
        return "客户端已关闭";
      case -2:
        return "等待超时，结果未知。请先核对会话，避免重复提交。";
      case -3:
        return "客户端忙，请稍后再操作";
      case 401:
        return "登录状态已变化，请重新连接";
      case 403:
        return "此聊天不允许这项操作";
      case 404:
        return "未找到记录";
      case 420:
      case 429:
        return "操作过于频繁，请稍后再试";
      default:
        return "未完成，请检查网络、应用配置或会话权限";
    }
  }
}
