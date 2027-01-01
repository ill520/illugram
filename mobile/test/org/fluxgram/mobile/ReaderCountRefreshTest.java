// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.mobile;

import static org.fluxgram.mobile.Wire.*;
import static org.junit.Assert.*;

import java.util.List;
import java.util.function.Consumer;
import org.fluxgram.core.Desk;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public class ReaderCountRefreshTest implements Wire, Reader.Sink {
  private final Reader reader = new Reader(this, this, 99, "测试");
  private Consumer<JSONObject> list;
  private List<Desk.Chat> page;
  private String status;

  @Override
  public void chats(List<Desk.Chat> chats, String message) {
    page = chats;
    status = message;
  }

  @Override
  public void history(List<Conversation.Row> rows, String message) {
    fail("未打开聊天");
  }

  @Override
  public void invalidated() {
    fail("未打开聊天");
  }

  @Override
  public void send(JSONObject request, Consumer<JSONObject> reply) {
    switch (type(request)) {
      case "getChats":
        list = reply;
        break;
      case "getChat":
        long id = request.optLong("chat_id");
        reply.accept(id == 44 ? failure(404) : obj("chat", "id", id, "title", "测试" + id,
            "type", obj("chatTypePrivate", "user_id", id),
            "message_auto_delete_time", 0, "has_protected_content", false));
        break;
      case "getUser":
        reply.accept(obj("user", "id", request.optLong("user_id"), "type", obj("userTypeRegular"),
            "have_access", true, "is_support", false));
        break;
      default:
        fail(type(request));
    }
  }

  private void remove(long id) {
    assertTrue(reader.update(obj("updateChatRemovedFromList", "chat_id", id,
        "chat_list", obj("chatListMain"))));
  }

  @Test public void countChangesImmediatelyAndKeepsFailedLookupCount() {
    reader.load(false);
    list.accept(obj("chats", "chat_ids", new JSONArray().put(42).put(43).put(44)));
    assertEquals("可查看 2 个聊天 · 未加载 1", status);
    remove(42);
    assertEquals(1, page.size());
    assertEquals(43, page.get(0).dialog);
    assertEquals("可查看 1 个聊天 · 未加载 1", status);
    remove(43);
    assertTrue(page.isEmpty());
    assertEquals("可查看 0 个聊天 · 未加载 1", status);
  }

  @Test public void removalDuringRefreshKeepsLoadingAndListFailureFeedback() {
    reader.load(false);
    list.accept(obj("chats", "chat_ids", new JSONArray().put(42)));
    assertEquals("可查看 1 个聊天", status);
    reader.load(false);
    remove(42);
    assertTrue(page.isEmpty());
    assertEquals("加载中…", status);
    list.accept(failure(404));
    assertEquals("聊天列表暂不可用", status);
  }
}
