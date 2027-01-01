// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import org.fluxgram.core.Desk.Chat;
import org.fluxgram.core.Guard;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

/** 导入归档的截断标记要落在正确的聊天上，且不依赖简报开关。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w320dp-h590dp-mdpi")
public final class ArchiveTruncationTest {
  private ActivityController<Activity> controller;
  private LocalArchive archive;

  @Before
  public void start() {
    controller = Robolectric.buildActivity(Activity.class).setup();
  }

  @After
  public void stop() {
    if (archive != null) archive.dismiss();
    controller.close();
  }

  /** 逐段生成输入，不在内存中保留整份文件，并记录已被读取的字节数。 */
  private static final class Generated extends InputStream {
    private final int count;
    private final IntFunction<String> parts;
    private byte[] part = new byte[0];
    private int next, offset;
    long served;

    Generated(int count, IntFunction<String> parts) {
      this.count = count;
      this.parts = parts;
    }

    private boolean fill() {
      while (offset == part.length) {
        if (next == count) return false;
        part = parts.apply(next++).replace('\'', '"').getBytes(StandardCharsets.UTF_8);
        offset = 0;
      }
      return true;
    }

    @Override
    public int read() {
      if (!fill()) return -1;
      served++;
      return part[offset++] & 0xff;
    }

    @Override
    public int read(byte[] buffer, int off, int len) {
      if (len == 0) return 0;
      if (!fill()) return -1;
      int n = Math.min(len, part.length - offset);
      System.arraycopy(part, offset, buffer, off, n);
      offset += n;
      served += n;
      return n;
    }
  }

  private static String row(int id, String text) {
    return "{'id':" + id + ",'date_unixtime':" + id + ",'text':'" + text + "'}";
  }

  private static String repeat(char c, int count) {
    return new String(new char[count]).replace('\0', c);
  }

  private static ExportReader.Result read(String chats) throws IOException {
    String json = "{'chats':{'list':[" + chats + "]}}";
    return ExportReader.read(new ByteArrayInputStream(
        json.replace('\'', '"').getBytes(StandardCharsets.UTF_8)));
  }

  /** 首群 20000 条，之后 5 个聊天各 1 条。小群消息的时间都早于首群保留部分。 */
  private static ExportReader.Result largeFirstGroup() throws IOException {
    return ExportReader.read(new Generated(20006, i -> {
      if (i == 0) return "{'chats':{'list':[{'id':1,'name':'首群','messages':[" + row(1, "m1");
      if (i < 20000) return "," + row(i + 1, "m" + (i + 1));
      if (i == 20005) return "]}]}}";
      int id = i - 20000 + 2; // 小群编号 2 至 6
      return "]},{'id':" + id + ",'name':'小群" + id + "','messages':[" + row(id, "only" + id);
    }));
  }

  /** 默认状态下，每行列表是否显示截断标记。 */
  private List<Boolean> marks(ExportReader.Result result) {
    archive = new LocalArchive(controller.get(), result, false, () -> {});
    Board board = new Board(controller.get(), archive.model(), archive, false);
    controller.get().setContentView(board);
    ShadowLooper.idleMainLooper();
    for (Chat chat : archive.model().chats()) {
      assertEquals("测试前提是未开简报", Guard.Level.OFF, archive.model().level(chat));
    }
    ListView list = listIn(board);
    List<Boolean> marks = new ArrayList<>();
    for (Chat chat : archive.model().chats()) {
      for (int i = list.getHeaderViewsCount(); i < list.getCount(); i++) {
        if (list.getItemAtPosition(i) != chat) continue;
        ArrayList<View> found = new ArrayList<>();
        list.getAdapter().getView(i, null, list)
            .findViewsWithText(found, "已截断", View.FIND_VIEWS_WITH_TEXT);
        for (View v : found) assertEquals(View.VISIBLE, v.getVisibility());
        marks.add(!found.isEmpty());
      }
    }
    assertEquals("每个聊天都应在列表里", result.chats.size(), marks.size());
    return marks;
  }

  private static ListView listIn(View view) {
    if (view instanceof ListView) return (ListView) view;
    if (view instanceof ViewGroup) {
      for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
        ListView found = listIn(((ViewGroup) view).getChildAt(i));
        if (found != null) return found;
      }
    }
    return null;
  }

  // 首群 20000 条加 5 个小群时，各群最新消息都在，且只有首群被截断。
  @Test
  public void largeFirstGroupKeepsLatestRowsOfEveryChat() throws IOException {
    ExportReader.Result result = largeFirstGroup();
    assertTrue(result.truncated);
    assertEquals(6, result.chats.size());
    ExportReader.Thread first = result.chats.get(0);
    assertTrue(first.truncated);
    assertEquals(9995, first.messages.size());
    for (int i = 0; i < 9995; i++) assertEquals(10006 + i, first.messages.get(i).id);
    for (int i = 1; i < 6; i++) {
      ExportReader.Thread small = result.chats.get(i);
      assertFalse(small.truncated);
      assertEquals(1, small.messages.size());
      assertEquals("only" + small.id, small.messages.get(0).text);
    }
  }

  // 未开简报时，列表仍标出被截断的首群，其余聊天不标，简报权限保持关闭。
  @Test
  public void defaultListMarksOnlyTheTruncatedChat() throws IOException {
    assertEquals(java.util.Arrays.asList(true, false, false, false, false, false),
        marks(largeFirstGroup()));
    for (Chat chat : archive.model().chats()) assertFalse(archive.model().enabled(chat));
  }

  // 名称超长只标对应聊天，与名称字段在消息前后无关。去空格后不超长的不标。
  @Test
  public void clippedNameMarksItsOwnChatOnly() throws IOException {
    String longName = repeat('长', 257);
    String body = "'messages':[" + row(1, "a") + "]";
    ExportReader.Result result = read(
        "{'id':1,'name':'" + longName + "'," + body + "},"
            + "{'id':2,'name':'" + repeat(' ', 9) + repeat('正', 256) + "'," + body + "},"
            + "{'id':3," + body + ",'name':'" + longName + "'},"
            + "{'id':4,'name':'普通'," + body + "}");
    assertTrue(result.truncated);
    assertEquals(java.util.Arrays.asList(true, false, true, false), marks(result));
  }

  // 名称超长的聊天因数量上限被移除时，只有整体标记，留下的聊天不误标。
  @Test
  public void removedChatWithClippedNameDoesNotMarkSurvivors() throws IOException {
    StringBuilder chats = new StringBuilder("{'id':1,'name':'" + repeat('长', 257)
        + "','messages':[" + row(1, "old") + "]}");
    for (int id = 2; id <= ExportReader.MAX_CHATS + 1; id++) {
      chats.append(",{'id':").append(id).append(",'messages':[").append(row(id, "x")).append("]}");
    }
    ExportReader.Result result = read(chats.toString());
    assertTrue(result.truncated);
    assertEquals(ExportReader.MAX_CHATS, result.chats.size());
    for (ExportReader.Thread chat : result.chats) {
      assertNotEquals(1L, chat.id);
      assertFalse(chat.truncated);
    }
  }

  // 约 32 MB 的流式输入，只保留字数上限内的最新消息。
  @Test
  public void largeStreamRetainsOnlyBoundedLatestText() throws IOException {
    String text = repeat('a', 16000);
    Generated input = new Generated(2002, i -> i == 0
        ? "{'id':1,'messages':["
        : i == 2001 ? "]}" : (i > 1 ? "," : "") + row(i, text));
    ExportReader.Thread chat = ExportReader.read(input).chats.get(0);
    assertTrue(input.served > 32000000L);
    assertTrue(chat.truncated);
    assertEquals(ExportReader.MAX_CHARS / 16000, chat.messages.size());
    assertEquals(2000, chat.messages.get(chat.messages.size() - 1).id);
    assertEquals(1876, chat.messages.get(0).id);
  }

  // 开头就有格式错误时应立即停止，证明是边读边解析，没有先读完整份文件。
  @Test
  public void malformedStartStopsBeforeReadingTheWholeStream() {
    String text = repeat('a', 16000);
    Generated input = new Generated(2001, i -> i == 0
        ? "{'id':1,'messages':[{'id' 1}," : row(i, text) + ",");
    try {
      ExportReader.read(input);
      fail("格式错误的文件必须被拒绝");
    } catch (IOException expected) {
      assertTrue("已读取 " + input.served, input.served < 1024 * 1024);
    }
  }
}
