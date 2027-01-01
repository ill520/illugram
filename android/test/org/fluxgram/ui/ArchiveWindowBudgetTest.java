// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public final class ArchiveWindowBudgetTest {
  private static ExportReader.Result read(String chats) throws IOException {
    String json = "{'chats':{'list':[" + chats + "]}}";
    return ExportReader.readAndClose(
        new ByteArrayInputStream(json.replace('\'', '"').getBytes(StandardCharsets.UTF_8)));
  }

  private static String chat(int id, String rows) {
    return "{'id':" + id + ",'messages':[" + rows + "]}";
  }

  @Test
  public void oldestRejectedChatDoesNotCostANewerThreadItsOriginalRow() throws IOException {
    String large = new String(new char[10000]).replace('\0', 'x');
    String single = "{'id':1,'date_unixtime':200,'text':'" + large + "'}";
    String pair = "{'id':7,'date_unixtime':300,'from':'甲','from_id':'user7','text':'"
        + large.substring(0, 4000) + "'}";
    StringBuilder chats = new StringBuilder();
    for (int id = 1; id <= 199; id++) chats.append(chat(id, single)).append(',');
    chats.append(chat(200, pair + "," + pair));
    // 前 200 个会话共 1,998,000 字。加上最老会话，哪怕每个只留一条也超限。
    chats.append(',').append(chat(201, single.replace(":200,", ":100,")));
    ExportReader.Result result = read(chats.toString());
    assertTrue(result.truncated);
    assertEquals(200, result.chats.size());
    ExportReader.Thread newest = result.chats.get(199);
    assertEquals(200, newest.id);
    assertEquals(2, newest.messages.size());
    assertFalse(newest.truncated);
    assertEquals(1, newest.firstMatch(1));
  }

  @Test
  public void outOfRangeEpochCannotDisplaceTheLatestValidDate() throws IOException {
    String rows = "{'id':1,'date_unixtime':'999999999999','text':'无日期'},"
        + "{'id':2,'date_unixtime':'999999999999','date':'2024-01-01T00:00:00Z','text':'回退'},"
        + "{'id':3,'date_unixtime':'1704153600','text':'最新'}";
    ExportReader.Thread thread = read(chat(1, rows)).chats.get(0);
    assertEquals(1, thread.undated);
    assertEquals(1704067200000L, thread.firstTime);
    assertEquals(1704153600000L, thread.lastTime);
    assertEquals(3, thread.messages.get(2).id);
  }
}
