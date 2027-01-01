package org.fluxgram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
public final class ExportReaderTest {
  private static byte[] bytes(String json) {
    return json.replace('\'', '"').getBytes(StandardCharsets.UTF_8);
  }

  private static ExportReader.Result read(String json) throws IOException {
    return ExportReader.read(new ByteArrayInputStream(bytes(json)));
  }

  private static String single(String body) {
    return "{'messages':[" + body + "],'name':'讨论组','id':12345678901}";
  }

  private static String repeat(char value, int length) {
    char[] chars = new char[length];
    Arrays.fill(chars, value);
    return new String(chars);
  }

  @Test
  public void restrictedMetadataWinsRegardlessOfOrderOrDuplicates() throws IOException {
    String rows = "{'id':1,'text':'a','has_protected_content':true,'has_protected_content':false},"
        + "{'id':2,'is_deleted':true,'text':'b'},"
        + "{'id':3,'text':'c','ttl_seconds':3},"
        + "{'id':4,'text':'d','is_view_once':'unknown'},"
        + "{'id':5,'text':'e','noforwards':null},"
        + "{'id':6,'text':'ok','has_protected_content':false,'ttl':0,'self_destruct_in':0.0},"
        + "{'id':7,'text':'hidden','self_destruct_type':{'type':'one_time'}}";
    List<ExportReader.Entry> visible = read(single(rows)).chats.get(0).messages;
    assertEquals(1, visible.size());
    assertEquals("ok", visible.get(0).text);
    reject("{'messages':[{'id':1,'text':'private'}],'id':12,'type':'secret_chat'}");
    reject(single("{'id':1,'text':'ttl','self_destruct_period_seconds':15}"));
    ExportReader.Result mixed = read("{'chats':{'list':["
        + "{'id':1,'messages':[{'id':7,'text':'secret'}],'type':'secret_chat'},"
        + "{'id':2,'messages':[{'id':7,'text':'ordinary'}]}]}}");
    assertEquals(1, mixed.chats.size());
    assertEquals("ordinary", mixed.chats.get(0).messages.get(0).text);
  }

  @Test
  public void spoilerNeverAppearsInPlainPreviewOrHistory() throws IOException {
    String payload =
        "{'id':1,'text':'hidden','text_entities':[{'text':'hidden','type':'spoiler'}]},"
            + "{'id':2,'text':[{'type':'spoiler','text':'private'}]},"
            + "{'id':3,'text_entities':[{'type':'spoiler','text':'secret'}],'text':'secret'}";
    List<ExportReader.Entry> rows = read(single(payload)).chats.get(0).messages;
    assertEquals(3, rows.size());
    for (ExportReader.Entry e : rows) assertEquals("[已隐藏剧透]", e.text);
  }

  @Test
  public void closeFailureCannotPublishValidLookingFile() throws Exception {
    InputStream source =
        new ByteArrayInputStream(bytes(single("{'id':7,'text':'ok'}"))) {
          public void close() throws IOException {
            throw new IOException("provider close");
          }
        };
    try {
      ExportReader.readAndClose(source);
      fail("published before close");
    } catch (IOException e) {
      assertEquals("provider close", e.getMessage());
    }
  }

  private static void reject(String json) {
    try {
      read(json);
      fail("Expected invalid export to throw");
    } catch (IOException expected) {
      // The caller must not replace its previous snapshot.
    }
  }

  @Test
  public void singleChatHandlesRichTextWithoutDuplicatingEntities() throws IOException {
    String json =
        single(
            "{'id':9,'from':'发件人','date_unixtime':'12','type':'message',"
                + "'text':['完成 ',{'type':'bold','text':'搜索'},{'type':'text_link',"
                + "'href':'https://example.invalid','text':'🔍'}],"
                + "'text_entities':[{'type':'plain','text':'副本'}]},"
                + "{'id':'3','type':'message','text':'原文','date_unixtime':7,'author':'作者'},"
                + "{'id':2,'type':'message','text_entities':[{'type':'bold','text':'早'}],"
                + "'date_unixtime':7,'text':''}");
    ExportReader.Result result = read(json);
    assertFalse(result.truncated);
    assertEquals(1, result.chats.size());
    ExportReader.Thread chat = result.chats.get(0);
    assertEquals(12345678901L, chat.id);
    assertEquals("讨论组", chat.name);
    List<ExportReader.Entry> messages = chat.messages;
    assertEquals(3, messages.size());
    assertEquals(2, messages.get(0).id);
    assertEquals("早", messages.get(0).text);
    assertEquals("原文", messages.get(1).text);
    assertEquals("作者", messages.get(1).sender);
    assertEquals(7000L, messages.get(1).time);
    assertEquals("完成 搜索🔍", messages.get(2).text);
    assertEquals("发件人", messages.get(2).sender);
    assertEquals(12000L, messages.get(2).time);
  }

  @Test
  public void chatsAndLeftChatsRetainLocalIdentityAndIgnoreFiles() throws IOException {
    String json =
        "{'personal_information':{'name':'other'},'chats':{'about':'sample','list':["
            + "null,{'id':1,'type':'saved_messages','messages':["
            + "{'id':3,'type':'message','text':'书签','photo':'never-open.jpg'}]},"
            + "{'id':2,'name':'空','messages':[{'id':4,'file':'private','text':''}]}]},"
            + "'left_chats':{'list':[{'id':8,'name':'旧聊天','messages':["
            + "{'id':3,'text':'已离开','type':'message'}]}]}}";
    ExportReader.Result result = read(json);
    assertEquals(2, result.chats.size());
    assertEquals("收藏夹", result.chats.get(0).name);
    assertEquals("书签", result.chats.get(0).messages.get(0).text);
    assertEquals("旧聊天", result.chats.get(1).name);
    assertEquals(8L, result.chats.get(1).id);
    assertEquals(3, result.chats.get(1).messages.get(0).id);
  }

  @Test
  public void excludesServiceUnsupportedInvalidAndEmptyEntries() throws IOException {
    String json =
        single(
            "42,null,{},"
                + "{'type':'service','id':10,'text':'silent'},"
                + "{'type':'unsupported','id':11,'text':'irrelevant'},"
                + "{'type':'message','id':0,'text':'invalid id'},"
                + "{'type':'message','id':2147483648,'text':'out of range'},"
                + "{'type':'message','id':5,'text':[' ',{},null,{'text':[]}]},"
                + "{'id':6,'text':'保留','type':'message'}");
    List<ExportReader.Entry> list = read(json).chats.get(0).messages;
    assertEquals(1, list.size());
    assertEquals(6, list.get(0).id);
  }

  @Test
  public void dateFallbackAndEpochPrecedence() throws IOException {
    String json =
        single(
            "{'id':2,'date':'1970-01-01T01:00:02+01:00','text':'b'},"
                + "{'id':3,'date':'1970-01-01T00:00:03Z','date_unixtime':'bad','text':'c'},"
                + "{'id':1,'date':'2021-01-01T00:00:00Z','date_unixtime':'1','text':'a'}");
    List<ExportReader.Entry> list = read(json).chats.get(0).messages;
    for (int i = 0; i < 3; i++) {
      assertEquals(i + 1, list.get(i).id);
      assertEquals((i + 1) * 1000L, list.get(i).time);
    }
  }

  @Test
  public void respectsStreamsWithTinyReadsAndNoSizeHint() throws IOException {
    String json = single("{'id':7,'text':'😀\\\"{[\\\\]}'}");
    ByteArrayInputStream stream =
        new ByteArrayInputStream(bytes(json)) {
          @Override
          public int available() {
            return 0;
          }

          @Override
          public int read(byte[] buffer, int off, int len) {
            return super.read(buffer, off, Math.min(1, len));
          }

          @Override
          public void close() {
            fail("caller owns stream");
          }
        };
    assertEquals("😀\"{[\\]}", ExportReader.read(stream).chats.get(0).messages.get(0).text);
  }

  @Test
  public void cappedTextPreservesSurrogatePairs() throws IOException {
    String prefix = repeat('a', ExportReader.MAX_TEXT - 1);
    ExportReader.Result result = read(single("{'id':1,'text':['" + prefix + "','📖尾']}"));
    assertTrue(result.truncated);
    assertEquals(prefix, result.chats.get(0).messages.get(0).text);
  }

  private static void checkDroppedText(String row, boolean truncated) throws IOException {
    ExportReader.Result result = read(single("{'id':1,'text':'保留📖'}," + row));
    ExportReader.Thread chat = result.chats.get(0);
    assertEquals(1, chat.messages.size());
    assertEquals("保留📖", chat.messages.get(0).text);
    assertEquals(truncated, chat.truncated);
    assertEquals(truncated, result.truncated);
  }

  @Test
  public void visibleTextBeyondBlankPrefixMarksTruncation() throws IOException {
    String spaces = repeat(' ', ExportReader.MAX_TEXT);
    checkDroppedText("{'id':2,'text':'" + spaces + "中文'}", true);
  }

  @Test
  public void visibleRichTextBeyondBlankPrefixMarksTruncation() throws IOException {
    String spaces = repeat(' ', ExportReader.MAX_TEXT + 3);
    String parts = "['" + spaces + "',{'type':'bold','text':'中文📖'}]";
    checkDroppedText("{'id':2,'text':" + parts + "}", true);
    checkDroppedText("{'id':2,'text':'','text_entities':" + parts + "}", true);
  }

  @Test
  public void blankAndIneligibleRowsDoNotSignalTruncation() throws IOException {
    String spaces = repeat(' ', ExportReader.MAX_TEXT + 3);
    checkDroppedText("{'id':2,'text':'" + spaces + "'}", false);
    checkDroppedText("{'id':2,'text':['" + spaces + "',{'text':'  '}]}", false);
    checkDroppedText("{'id':2,'text':'" + spaces + "秘密','is_protected':true}", false);
    checkDroppedText("{'id':2,'text':'" + spaces + "通知','type':'service'}", false);
    checkDroppedText("{'id':0,'text':'" + spaces + "无效'}", false);
  }

  @Test
  public void whollyClippedChatOnlyMarksEligibleExport() throws IOException {
    String other = "{'id':2,'messages':[{'id':2,'text':'"
        + repeat(' ', ExportReader.MAX_TEXT) + "正文'}]";
    String start = "{'chats':{'list':[" + single("{'id':1,'text':'保留'}") + "," + other;
    ExportReader.Result result = read(start + "}]}}");
    assertEquals(1, result.chats.size());
    assertFalse(result.chats.get(0).truncated);
    assertTrue(result.truncated);
    assertFalse(read(start + ",'is_protected':true}]}}").truncated);
  }

  @Test
  public void entryLimitStillRequiresValidTail() throws IOException {
    StringBuilder items = new StringBuilder();
    for (int i = 1; i <= ExportReader.MAX_ENTRIES + 1; i++) {
      if (i != 1) items.append(',');
      items.append("{'id':").append(i).append(",'text':'ok'}");
    }
    String json = single(items.toString());
    ExportReader.Result result = read(json);
    assertTrue(result.truncated);
    assertEquals(ExportReader.MAX_ENTRIES, result.chats.get(0).messages.size());
    reject(json.substring(0, json.length() - 1));
  }

  @Test
  public void capsTotalTextAcrossAllChats() throws IOException {
    String part = repeat('a', 10000);
    StringBuilder list = new StringBuilder();
    for (int i = 1; i <= ExportReader.MAX_CHARS / part.length() + 1; i++) {
      if (i != 1) list.append(',');
      list.append("{'id':")
          .append(i)
          .append(",'messages':[{'id':1,'text':'")
          .append(part)
          .append("'}]}");
    }
    ExportReader.Result result = read("{'chats':{'list':[" + list + "]}}");
    assertTrue(result.truncated);
    assertEquals(ExportReader.MAX_CHARS / part.length(), result.chats.size());
  }

  @Test
  public void malformedUnsupportedOrOversizedDataCannotReplaceGoodSnapshot() throws IOException {
    String valid = single("{'id':3,'text':'previous'}");
    ExportReader.Result previous = read(valid);
    reject("");
    reject("{}");
    reject("[]");
    reject(single("{'type':'service','id':4,'text':'bad'}"));
    reject(valid + "{}");
    reject(valid.substring(0, valid.length() - 1));
    reject(single("{'id':1,'text':'" + repeat('a', 256 * 1024 + 1) + "'}"));
    reject(single("{'id':1,'text':'ok','ignored':" + repeat('[', 49) + repeat(']', 49) + "}"));
    assertEquals("previous", previous.chats.get(0).messages.get(0).text);
  }

  @Test
  public void readFailurePropagatesAfterValidPrefix() {
    byte[] prefix = bytes(single("{'id':1,'text':'ok'}"));
    InputStream stream =
        new InputStream() {
          int next;

          @Override
          public int read() throws IOException {
            if (next == prefix.length) throw new IOException("provider unavailable");
            return prefix[next++] & 255;
          }
        };
    try {
      ExportReader.read(stream);
      fail("must read through EOF");
    } catch (IOException expected) {
      assertEquals("provider unavailable", expected.getMessage());
    }
  }
}
