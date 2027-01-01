package org.fluxgram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public final class ExportLimitRollbackTest {
  private static ExportReader.Result read(String json) throws IOException {
    return ExportReader.read(
        new ByteArrayInputStream(json.replace('\'', '"').getBytes(StandardCharsets.UTF_8)));
  }

  private static String text(int length) {
    char[] data = new char[length];
    Arrays.fill(data, 'a');
    return new String(data);
  }

  private static String nearLimit(boolean restricted, boolean includeLastChat) {
    StringBuilder json = new StringBuilder("{'chats':{'list':[{'id':1,'messages':[");
    String block = text(ExportReader.MAX_TEXT);
    int remaining = ExportReader.MAX_CHARS - 1;
    for (int id = 1; remaining > 0; id++) {
      if (id > 1) json.append(',');
      int length = Math.min(remaining, block.length());
      json.append("{'id':").append(id).append(",'text':'").append(block, 0, length).append("'}");
      remaining -= length;
    }
    json.append("]},{'id':2,'messages':[{'id':1,'text':'xx'}],'is_protected':")
        .append(restricted)
        .append('}');
    if (includeLastChat) json.append(",{'id':3,'messages':[{'id':1,'text':'z'}]}");
    return json.append("]}}").toString();
  }

  @Test
  public void droppedChatRestoresLastCharacterEvenWhenItsFirstEntryDidNotFit() throws IOException {
    String json = nearLimit(true, true);
    ExportReader.Result result = read(json);
    assertEquals(2, result.chats.size());
    assertEquals(1L, result.chats.get(0).id);
    assertEquals(3L, result.chats.get(1).id);
    assertEquals("z", result.chats.get(1).messages.get(0).text);
    assertFalse(result.truncated);
    try {
      read(json.substring(0, json.length() - 1));
      fail("Missing closing brace must reject the entire export");
    } catch (IOException expected) {
      // Quota rollback does not waive validation of the remaining input.
    }
  }

  @Test
  public void eligibleOverflowSharesSpaceWithSmallLaterDialogs() throws IOException {
    ExportReader.Result result = read(nearLimit(false, true));
    assertEquals(3, result.chats.size());
    assertEquals(1L, result.chats.get(0).id);
    assertTrue(result.chats.get(0).truncated);
    assertEquals(2, result.chats.get(0).messages.get(0).id);
    assertFalse(result.chats.get(1).truncated);
    assertFalse(result.chats.get(2).truncated);
    assertEquals("xx", result.chats.get(1).messages.get(0).text);
    assertEquals("z", result.chats.get(2).messages.get(0).text);
    assertTrue(result.truncated);
  }

  @Test
  public void finalChatFirstEntryOverBudgetStillMarksPartial() throws IOException {
    ExportReader.Result result = read(nearLimit(false, false));
    assertEquals(2, result.chats.size());
    assertTrue(result.chats.get(0).truncated);
    assertFalse(result.chats.get(1).truncated);
    assertTrue(result.truncated);
  }

  @Test
  public void emptyEntriesDiscardClippedSenderAndWhitespace() throws IOException {
    ExportReader.Result result = read("{'id':1,'messages':[{'id':1,'from':'"
        + text(300) + "','text':''},{'id':2,'text':'"
        + text(ExportReader.MAX_TEXT + 1).replace('a', ' ')
        + "'},{'id':3,'text':'ok'}]}");
    assertEquals(1, result.chats.get(0).messages.size());
    assertEquals("ok", result.chats.get(0).messages.get(0).text);
    assertFalse(result.truncated);
  }

  @Test
  public void emptyChatsDiscardClippedNamesWithOrWithoutMessagesArray() throws IOException {
    ExportReader.Result result = read("{'chats':{'list':[{'id':1,'name':'" + text(300)
        + "'},{'id':2,'messages':[{'id':1,'text':'ok'}]},"
        + "{'id':3,'messages':[],'name':'" + text(300) + "'}]}}");
    assertEquals(1, result.chats.size());
    assertEquals(2L, result.chats.get(0).id);
    assertFalse(result.truncated);
  }

  @Test
  public void emptyEntryAndChatPreserveClippedVisibleSender() throws IOException {
    ExportReader.Result result = read("{'chats':{'list':[{'id':1,'messages':[{'id':1,'from':'"
        + text(300) + "','text':'ok'},{'id':2,'text':' '}]},{'id':2,'messages':[]}]}}");
    assertEquals(1, result.chats.size());
    assertEquals(1, result.chats.get(0).messages.size());
    assertTrue(result.truncated);
  }

  @Test
  public void discardedChatRestoresEntryCountAndClippingFlag() throws IOException {
    StringBuilder json = new StringBuilder("{'chats':{'list':[{'id':1,'messages':[");
    for (int id = 1; id <= ExportReader.MAX_ENTRIES + 1; id++) {
      if (id > 1) json.append(',');
      json.append("{'id':").append(id).append(",'text':'a'}");
    }
    json.append("],'type':'secret_chat'},{'id':2,'messages':[{'id':1,'text':'ok'}]}]}}");
    ExportReader.Result result = read(json.toString());
    assertEquals(1, result.chats.size());
    assertEquals(2L, result.chats.get(0).id);
    assertFalse(result.truncated);
  }

  @Test
  public void clippedRestrictedEntryDoesNotMarkVisibleTextPartial() throws IOException {
    ExportReader.Result result = read("{'id':1,'messages':[{'id':1,'text':'"
        + text(ExportReader.MAX_TEXT + 1)
        + "','is_protected':true},{'id':2,'text':'ok'}]}");
    assertEquals(1, result.chats.get(0).messages.size());
    assertEquals("ok", result.chats.get(0).messages.get(0).text);
    assertFalse(result.truncated);
  }

  @Test
  public void rejectedEntryAndChatPreserveEarlierVisibleClipping() throws IOException {
    ExportReader.Result result = read("{'chats':{'list':[{'id':1,'messages':[{'id':1,'text':'"
        + text(ExportReader.MAX_TEXT + 1)
        + "'},{'id':2,'text':'x','is_deleted':true}]},"
        + "{'id':2,'messages':[{'id':1,'text':'y'}],'is_protected':true}]}}");
    assertEquals(1, result.chats.size());
    assertEquals(1, result.chats.get(0).messages.size());
    assertEquals(ExportReader.MAX_TEXT, result.chats.get(0).messages.get(0).text.length());
    assertTrue(result.truncated);
  }
}
