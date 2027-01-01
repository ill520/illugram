package org.fluxgram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public final class ArchiveRecencyTest {
  private static ExportReader.Result read(String chats) throws IOException {
    String json = "{'chats':{'list':[" + chats + "]}}";
    return ExportReader.read(new ByteArrayInputStream(
        json.replace('\'', '"').getBytes(StandardCharsets.UTF_8)));
  }

  private static String chat(int id, String rows) {
    return "{'id':" + id + ",'messages':[" + rows + "]}";
  }

  private static String row(int id, int seconds) {
    return "{'id':" + id + ",'date_unixtime':" + seconds + ",'text':'m" + id + "'}";
  }

  private static String rows(int first, int last) {
    StringBuilder body = new StringBuilder();
    for (int i = first; i <= last; i++) {
      if (i > first) body.append(',');
      body.append(row(i, i));
    }
    return body.toString();
  }

  private static List<ExportReader.Entry> messages(ExportReader.Result result, long id) {
    for (ExportReader.Thread chat : result.chats) {
      if (chat.id == id) return chat.messages;
    }
    throw new AssertionError("Missing chat " + id);
  }

  @Test
  public void ascendingExportKeepsTheLatestTenThousand() throws IOException {
    ExportReader.Result result = read(chat(1, rows(1, 10003)));
    assertTrue(result.truncated);
    List<ExportReader.Entry> visible = messages(result, 1);
    assertEquals(10000, visible.size());
    for (int i = 0; i < visible.size(); i++) assertEquals(i + 4, visible.get(i).id);
  }

  @Test
  public void timestampWinsOverFilePositionAndMessageId() throws IOException {
    String body = row(1, 10002) + "," + rows(2, 9999) + "," + row(10000, 1)
        + "," + row(10001, 10001);
    ExportReader.Result result = read(chat(1, body));
    assertTrue(result.truncated);
    List<ExportReader.Entry> visible = messages(result, 1);
    assertEquals(10000, visible.size());
    assertEquals(2, visible.get(0).id);
    assertEquals(10001, visible.get(9998).id);
    assertEquals(1, visible.get(9999).id);
  }

  @Test
  public void fullFirstGroupLeavesRoomForLaterSmallChat() throws IOException {
    ExportReader.Result result = read(chat(10, rows(1, 10000)) + "," + chat(20, row(1, 10001)));
    assertTrue(result.truncated);
    assertEquals(2, result.chats.size());
    assertEquals(9999, messages(result, 10).size());
    assertEquals(1, messages(result, 20).size());
    assertEquals(10001000L, messages(result, 20).get(0).time);
  }

  @Test
  public void latestEligibleMessageDeterminesWhichThreeHundredChatsSurvive() throws IOException {
    StringBuilder chats = new StringBuilder(chat(1, row(1, 500)));
    for (int id = 2; id <= 300; id++) chats.append(',').append(chat(id, row(1, id)));
    chats.append(',').append(chat(301, row(1, 501) + "," + row(2, 1)));
    ExportReader.Result result = read(chats.toString());
    assertTrue(result.truncated);
    assertEquals(300, result.chats.size());
    for (int id = 1; id <= 301; id++) {
      if (id != 2) assertFalse(messages(result, id).isEmpty());
    }
  }

  @Test
  public void exactlyAtLimitExcludesRestrictedContentWithoutReportingTruncation() throws IOException {
    String secret = "{'id':9,'messages':[" + row(1, 20000) + "],'type':'secret_chat'}";
    String protectedRow = "{'id':10001,'date_unixtime':30000,'text':'x','is_protected':true}";
    ExportReader.Result result = read(secret + "," + chat(1, protectedRow + "," + rows(1, 10000)));
    assertFalse(result.truncated);
    assertEquals(1, result.chats.size());
    List<ExportReader.Entry> visible = messages(result, 1);
    assertEquals(10000, visible.size());
    assertEquals(1, visible.get(0).id);
    assertEquals(10000, visible.get(9999).id);
  }
}
