// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import java.util.List;
import org.fluxgram.ui.RecallVault.Row;

/** 仅用于气泡绘制。无可选择的文本、链接或消息实体。 */
public final class EditPreview {
  public static final class Data {
    private final String first, middle, last;
    private final int count;

    // 编辑库按版本号倒序读。仅暂存原文、最近两版的短摘录和总数。
    public Data(List<Row> rows, long peer, int id, int date, long sender) {
      String original = null, previous = null, latest = null;
      int found = 0;
      for (Row row : rows) {
        if (row.peer != peer || row.id != id || row.date != date || row.sender != sender || row.kind != 0) continue;
        if (found == 0) latest = row.text;
        if (found == 1) previous = row.text;
        original = row.text;
        found++;
      }
      count = found;
      first = excerpt(original);
      middle = found > 2 ? excerpt(previous) : null;
      last = found > 1 ? excerpt(latest) : null;
    }

    private static String excerpt(String text) {
      if (text == null || text.length() <= 192) return text;
      int end = Character.isHighSurrogate(text.charAt(191)) ? 191 : 192;
      return text.substring(0, end) + "…";
    }

    public boolean empty() { return count == 0; }

    String[] lines() {
      if (count == 0) return new String[0];
      if (count == 1) return new String[]{UiText.pick("编辑前  ", "Before edit  ") + first};
      String[] labels = new String[Math.min(count, 4)];
      int index = 0;
      labels[index++] = UiText.pick("原文  ", "Original  ") + first;
      if (count > 3) {
        int more = count - 3;
        labels[index++] = String.format(java.util.Locale.ROOT,
            UiText.suffix(more, "还有 %d 版", "%d more version", "%d more versions"), more);
      }
      if (count > 2) labels[index++] = version(count - 1) + middle;
      labels[index] = version(count) + last;
      return labels;
    }

    private static String version(int n) {
      return String.format(java.util.Locale.ROOT, UiText.pick("第 %d 版  ", "Version %d  "), n);
    }
  }

  private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
  private final StaticLayout[] rows;
  private final int gap;
  public final int width, height;
  public final float size;

  public EditPreview(Data data, int width, float size, int gap) {
    this.width = width;
    this.size = size;
    this.gap = gap;
    paint.setTextSize(size);
    String[] labels = data.lines();
    rows = new StaticLayout[labels.length];
    int h = gap;
    for (int i = 0; i < labels.length; ++i) {
      String line = labels[i];
      rows[i] = StaticLayout.Builder.obtain(line, 0, line.length(), paint, width)
          .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false)
          .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build();
      h += rows[i].getHeight() + gap;
    }
    height = h;
  }

  public void draw(Canvas canvas, float x, float y, int color) {
    int save = canvas.save();
    canvas.translate(x, y);
    canvas.clipRect(0, 0, width, height);
    paint.setColor(color);
    for (StaticLayout row : rows) {
      canvas.translate(0, gap);
      row.draw(canvas);
      canvas.translate(0, row.getHeight());
    }
    canvas.restoreToCount(save);
  }
}
