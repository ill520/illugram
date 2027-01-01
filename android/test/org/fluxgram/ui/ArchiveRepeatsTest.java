// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
public final class ArchiveRepeatsTest {
  private static final String BASE =
      "{'id':7,'date_unixtime':'1700000000','from':'小安','from_id':'user7','text':'Aa'}";

  private static ExportReader.Result read(String json) throws IOException {
    byte[] bytes = json.replace('\'', '"').getBytes(StandardCharsets.UTF_8);
    return ExportReader.readAndClose(new ByteArrayInputStream(bytes));
  }

  private static String chat(String rows) {
    return "{'messages':[" + rows + "],'name':'合成会话','id':1}";
  }

  private static void expect(ExportReader.Thread chat, int... firsts) {
    assertEquals(firsts.length, chat.messages.size());
    for (int i = 0; i < firsts.length; i++) assertEquals(firsts[i], chat.firstMatch(i));
  }

  @Test
  public void stableSortAndSearchKeepAllOriginalRows() throws Exception {
    String b = BASE.replace("Aa", "BB"); // Same String.hashCode as "Aa".
    String earlier = BASE.replace("1700000000", "1699999999").replace("Aa", "earlier");
    String rows = BASE + "," + b + "," + BASE + "," + earlier + "," + b + "," + BASE;
    ExportReader.Thread t = read(chat(rows)).chats.get(0);
    expect(t, 0, 0, 0, 2, 3, 2);
    ArchiveSearch search = new ArchiveSearch(t.messages);
    search.filter("aa", "小安", -1);
    assertEquals(3, search.count());
    assertEquals(5, search.row(2));
    assertEquals(2, t.firstMatch(search.row(2)));
    assertEquals(0, t.firstMatch(search.row(0)));
    assertEquals("earlier", t.messages.get(0).text);
    assertEquals("Aa", t.messages.get(5).text);
  }

  @Test
  public void noCrossThreadCrossExportOrSameBareIdLeakage() throws Exception {
    String item = chat(BASE);
    String pair = chat(BASE + "," + BASE);
    String json =
        "{'chats':{'list':[" + item + "," + item + "]},'left_chats':{'list':[" + pair + "]}}";
    ExportReader.Result r = read(json);
    assertEquals(3, r.chats.size());
    expect(r.chats.get(0), 0);
    expect(r.chats.get(1), 0);
    expect(r.chats.get(2), 0, 1);
    expect(read(pair).chats.get(0), 0, 1);
    expect(read(item).chats.get(0), 0);
  }

  @Test
  public void editsNamesNamespacesAndTimestampChangesAreDistinct() throws Exception {
    for (String changed :
        new String[] {
          BASE.replace("user7", "user8"), BASE.replace("user7", "group7"),
          BASE.replace("user7", "channel7"), BASE.replace("小安", "小李"),
          BASE.replace("小安", " 小安 "), BASE.replace("Aa", "aa"),
          BASE.replace("Aa", "Aa "), BASE.replace("Aa", "BB"),
          BASE.replace("1700000000", "1700000001"), BASE.replace("'id':7", "'id':8")
        }) {
      expect(read(chat(BASE + "," + changed)).chats.get(0), 0, 0);
    }
  }

  @Test
  public void incompleteAndAmbiguousInputNeverConfirmsAMatch() throws Exception {
    for (String changed :
        new String[] {
          BASE.replace("'from_id':'user7',", ""),
          BASE.replace("'from':'小安',", ""),
          BASE.replace("'date_unixtime':'1700000000',", ""),
          BASE.replace("1700000000", "0"),
          BASE.replace("1700000000", "999999999999"),
          BASE.replace("user7", "7"),
          BASE.replace("user7", "user0"),
          BASE.replace("user7", "group-2"),
          BASE.replace("user7", "channel00"),
          BASE.replace("user7", "user+1"),
          BASE.replace("user7", "user9223372036854775808"),
          BASE.replace("'from_id':", "'from_id':'user17','from_id':"),
          BASE.replace("'id':7", "'id':19,'id':7"),
          BASE.replace("'text':", "'author':'另一签名','text':")
        }) {
      expect(read(chat(changed + "," + changed)).chats.get(0), 0, 0);
    }
    // Preserve the reader's existing policy for missing, zero, and overflowing message IDs.
    String bad =
        BASE.replace("'id':7,", "")
            + ","
            + BASE.replace("'id':7", "'id':0")
            + ","
            + BASE.replace("'id':7", "'id':2147483648");
    expect(read(chat(bad + "," + BASE + "," + BASE)).chats.get(0), 0, 1);
  }

  @Test
  public void duplicateEntityKeysNeverConfirmRepeatsOrAffectFollowingRows() throws Exception {
    String text = BASE.replace("'Aa'", "[{'text':'其他','text':'Aa'}]");
    String type = BASE.replace("'Aa'", "[{'type':'bold','type':'plain','text':'Aa'}]");
    String entities = BASE.replace("'Aa'", "'Aa','text_entities':[{'text':'Aa','text':'Aa'}]");
    ExportReader.Thread thread =
        read(chat(BASE + "," + text + "," + type + "," + entities + "," + BASE)).chats.get(0);
    expect(thread, 0, 0, 0, 0, 1);
    for (ExportReader.Entry entry : thread.messages) assertEquals("Aa", entry.text);
  }

  @Test
  public void spoilersAndClippingCannotCollapseDifferentText() throws Exception {
    char[] body = new char[ExportReader.MAX_TEXT];
    Arrays.fill(body, 'x');
    String head = new String(body);
    String a = BASE.replace("Aa", head + "1");
    String b = BASE.replace("Aa", head + "2");
    String hidden = BASE.replace("'Aa'", "[{'type':'spoiler','text':'合成文字'}]");
    String longName = BASE.replace("小安", head.substring(0, 257));
    String rows = a + "," + b + "," + hidden + "," + hidden + "," + longName + "," + longName;
    ExportReader.Result r = read(chat(rows + "," + BASE + "," + BASE));
    assertTrue(r.truncated);
    expect(r.chats.get(0), 0, 0, 0, 0, 0, 0, 0, 7);
    assertEquals("[已隐藏剧透]", r.chats.get(0).messages.get(2).text);
  }

  @Test
  public void richTextComparesVisibleBodyOnlyAndDoesNotOpenLinks() throws Exception {
    String rich = BASE.replace("'Aa'", "['A',{'type':'bold','text':'a'}]");
    String repeated = BASE.replace("user7", "channel9007199254740993");
    expect(
        read(chat(BASE + "," + rich + "," + repeated + "," + repeated)).chats.get(0), 0, 1, 0, 3);
  }

  @Test
  public void noImplicitRemovalAtReaderLimit() throws Exception {
    StringBuilder rows = new StringBuilder(BASE);
    for (int i = 1; i <= ExportReader.MAX_ENTRIES; i++) rows.append(',').append(BASE);
    ExportReader.Result r = read(chat(rows.toString()));
    ExportReader.Thread t = r.chats.get(0);
    assertTrue(r.truncated);
    assertEquals(10000, t.messages.size());
    assertEquals(0, t.firstMatch(0));
    for (int i = 1; i < t.messages.size(); i++) assertEquals(1, t.firstMatch(i));
  }
}
