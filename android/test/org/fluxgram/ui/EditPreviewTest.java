// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.fluxgram.ui.RecallVault.Row;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** 生产预览排版与绘制，外围气泡、图片及时间为合成示意。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public final class EditPreviewTest {
  private static EditPreview.Data data(String... texts) {
    List<Row> rows = new ArrayList<>();
    for (int i = texts.length - 1; i >= 0; i--) rows.add(new Row(-81, 17, 101, 200 + i, texts[i], 9));
    return new EditPreview.Data(rows, -81, 17, 101, 9);
  }

  @Test public void chronologyAndReturnToOriginal() {
    assertTrue(data().empty());
    assertArrayEquals(new String[]{"编辑前  A"}, data("A").lines());
    assertArrayEquals(new String[]{"原文  A", "第 2 版  B"}, data("A", "B").lines());
    assertArrayEquals(new String[]{"原文  A", "第 2 版  B", "第 3 版  A"}, data("A", "B", "A").lines());
    assertArrayEquals(new String[]{"原文  A", "还有 2 版", "第 4 版  D", "第 5 版  E"},
        data("A", "B", "C", "D", "E").lines());
  }

  @Test public void unrelatedRowsAndTruncation() {
    List<Row> bad = Arrays.asList(new Row(-82, 17, 101, 201, "peer", 9),
        new Row(-81, 18, 101, 201, "id", 9), new Row(-81, 17, 102, 201, "date", 9),
        new Row(-81, 17, 101, 201, "sender", 10), new Row(-81, 17, 101, 201, "kind", 9, 1));
    assertTrue(new EditPreview.Data(bad, -81, 17, 101, 9).empty());
    String longText = new String(new char[191]).replace('\0', '甲') + "🍐" + new String(new char[3903]).replace('\0', '乙');
    String preview = data(longText).lines()[0];
    assertTrue(preview.endsWith("甲…"));
    assertEquals(4096, longText.length());
    assertTrue(new EditPreview(data(longText), 160, 20, 4).height < 75);
    assertTrue(new EditPreview(data("一\n二\n三\n四\n五"), 100, 20, 4).height < 75);
  }

  @Test public void lightAndLargeDark() throws IOException {
    picture(false, 16);
    picture(true, 22);
  }

  @Test @Config(qualifiers = "en-rUS-w360dp-h800dp-mdpi")
  public void english() throws IOException {
    assertEquals("Before edit  A", data("A").lines()[0]);
    assertEquals("1 more version", data("A", "B", "C", "D").lines()[1]);
    assertEquals("2 more versions", data("A", "B", "C", "D", "E").lines()[1]);
    picture(false, 16);
    picture(true, 22);
  }

  private static String pick(String zh, String en) { return UiText.pick(zh, en); }

  private void picture(boolean dark, int font) throws IOException {
    int bg = dark ? 0xff101f2e : 0xffdeeadb, bubble = dark ? 0xff203348 : 0xffffffff;
    int ink = dark ? 0xfff5f8fc : 0xff16222b, gray = dark ? 0xffafc0cf : 0xff61717e;
    String[] current = {pick("改到下午见", "Let's meet after lunch"), pick("在东门等", "Meet at the east gate"),
        pick("周五出发", "Leaving on Friday"), pick("傍晚的山", "Hills at dusk")};
    EditPreview.Data[] versions = {
      data(pick("上午十点见", "Meet at ten")),
      data(current[1], pick("在南门等", "Meet at the south gate")),
      data(pick("周一出发", "Leaving on Monday"), "B", "C", pick("周三出发", "Leaving on Wednesday"), pick("周四出发", "Leaving on Thursday")),
      data(pick("傍晚到了山脚，远处的山峰被夕阳照亮。我们沿着小路往回走，经过了那片安静的树林。",
          "We arrived at the foot of the hills at dusk and followed the path back through the quiet woods."))};
    Bitmap bitmap = Bitmap.createBitmap(720, 1800, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(bitmap);
    canvas.scale(2, 2);
    canvas.drawColor(bg);
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    int y = 16;
    for (int i = 0; i < versions.length; ++i) {
      EditPreview preview = new EditPreview(versions[i], 260, font * .81f, 4);
      int baseline = y + font + 10 + (i == 3 ? 104 : 0);
      int top = baseline + 6;
      int bottom = top + preview.height + 23;
      p.setColor(bubble);
      canvas.drawRoundRect(12, y, 308, bottom, 14, 14, p);
      if (i == 3) {
        p.setColor(0xffedb083);
        canvas.drawRoundRect(18, y + 6, 302, y + 104, 10, 10, p);
        p.setColor(0xffffe6b0);
        canvas.drawCircle(220, y + 46, 20, p);
        Path hills = new Path();
        hills.moveTo(18, y + 82); hills.lineTo(90, y + 33); hills.lineTo(186, y + 84);
        hills.lineTo(262, y + 55); hills.lineTo(302, y + 76); hills.lineTo(302, y + 104);
        hills.lineTo(18, y + 104); hills.close();
        p.setColor(0xff526977);
        canvas.drawPath(hills, p);
      }
      p.setTextSize(font);
      p.setColor(ink);
      canvas.drawText(current[i], 30, baseline, p);
      preview.draw(canvas, 30, top, gray);
      p.setTextSize(12);
      p.setColor(gray);
      String tag = (i == 2 ? pick("已撤回", "Deleted") : pick("已编辑", "Edited")) + "  14:0" + i;
      canvas.drawText(tag, 294 - p.measureText(tag), bottom - 8, p);
      int pixels = 0;
      for (int j = top * 2; j < (top + preview.height) * 2; ++j)
        for (int k = 60; k < 580; ++k) if (bitmap.getPixel(k, j) != bubble) ++pixels;
      assertTrue("预览必须实际绘制", pixels > 50);
      y = bottom + 12;
    }
    assertTrue(y < 900);
    String dir = System.getenv("ILL_ART");
    if (dir == null || dir.isEmpty()) return;
    File folder = new File(dir);
    assertTrue(folder.isDirectory() || folder.mkdirs());
    String name = "26e-" + pick("zh", "en") + (dark ? "-dark-large" : "-light") + "-synthetic.png";
    try (FileOutputStream out = new FileOutputStream(new File(folder, name))) {
      assertTrue(Bitmap.createBitmap(bitmap, 0, 0, 720, y * 2).compress(Bitmap.CompressFormat.PNG, 100, out));
    }
  }
}
