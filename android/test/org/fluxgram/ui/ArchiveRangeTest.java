// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk.Chat;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w320dp-h590dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class ArchiveRangeTest {
  private TimeZone original;
  private ActivityController<Activity> controller;
  private LocalArchive archive;

  @Before
  public void start() {
    original = TimeZone.getDefault();
    TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    controller = Robolectric.buildActivity(Activity.class).setup();
  }

  @After
  public void stop() {
    try {
      if (archive != null) archive.dismiss();
      if (controller != null) controller.close();
    } finally {
      TimeZone.setDefault(original);
    }
  }

  private void load(String chats) throws Exception {
    String json = "{'chats':{'list':[" + chats + "]}}";
    ExportReader.Result result = ExportReader.readAndClose(new ByteArrayInputStream(
        json.replace('\'', '"').getBytes(StandardCharsets.UTF_8)));
    archive = new LocalArchive(controller.get(), result, false, () -> {});
  }

  private Dialog open(String name, String query) {
    for (Chat chat : archive.model().chats()) {
      if (!name.equals(chat.title)) continue;
      if (query != null) assertNotNull(archive.hit(chat, query));
      assertTrue(archive.open(chat, null));
      ShadowLooper.idleMainLooper(240, TimeUnit.MILLISECONDS);
      return ShadowDialog.getLatestDialog();
    }
    throw new AssertionError(name);
  }

  private static View label(Dialog pane, String text) {
    ArrayList<View> hits = new ArrayList<>();
    pane.getWindow().getDecorView().findViewsWithText(hits, text,
        View.FIND_VIEWS_WITH_TEXT | View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
    for (View v : hits) {
      if (text.equals(v.getContentDescription())
          || (v instanceof TextView && text.contentEquals(((TextView) v).getText()))) return v;
    }
    throw new AssertionError(text);
  }

  @Test
  public void clippedThreadDoesNotLabelAnotherThreadWithTheSameExportId() throws Exception {
    String longText = new String(new char[ExportReader.MAX_TEXT + 1]).replace('\0', 'x');
    load("{'id':9,'name':'甲','messages':[{'id':1,'text':'" + longText + "'},"
        + "{'id':2,'text':'末条','date':'2024-01-02T01:30:00Z'}]},"
        + "{'id':9,'name':'乙','messages':[{'id':1,'text':'无时间'}]}");
    assertTrue(archive.source().contains("部分记录已截断"));
    Dialog first = open("甲", "末条");
    label(first, "本聊天已截断 · 1 / 1 条匹配");
    label(first, "已导入 2 条 · 2024-01-02 · 1 条无日期");
    Dialog second = open("乙", null);
    label(second, "1 / 1 条消息");
    label(second, "已导入 1 条 · 1 条无日期");
  }

  @Test
  public void rangeTracksTimeZoneWithoutSwitchingToMatchOrBookmarkBounds() throws Exception {
    load("{'id':1,'name':'测试','messages':[{'id':1,'text':'未知'},"
        + "{'id':2,'text':'甲','date':'2024-01-01T23:30:00Z'},"
        + "{'id':3,'text':'乙','date':'2024-01-02T01:30:00Z'}]}");
    Dialog pane = open("测试", "乙");
    label(pane, "1 / 1 条匹配");
    String span = "已导入 3 条 · 2024-01-01 至 2024-01-02 · 1 条无日期";
    View range = label(pane, span);
    ViewGroup root = pane.findViewById(android.R.id.content);
    View body = root.getChildAt(0);
    body.setPadding(0, 0, 0, 0);
    body.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(178, View.MeasureSpec.EXACTLY));
    body.layout(0, 0, 320, 178);
    HorizontalScrollView scroll = (HorizontalScrollView) range.getParent().getParent();
    assertTrue(scroll.getWidth() > 0);
    assertTrue(range.getWidth() <= scroll.getWidth() || scroll.canScrollHorizontally(1));
    assertTrue(label(pane, "查看稍后看").performClick());
    label(pane, "稍后看 · 0 条匹配");
    label(pane, span);
    pane.onWindowFocusChanged(false);
    TimeZone.setDefault(TimeZone.getTimeZone("GMT+08:00"));
    pane.onWindowFocusChanged(true);
    label(pane, "已导入 3 条 · 2024-01-02 · 1 条无日期");
    label(pane, "稍后看 · 0 条匹配");
  }
}
