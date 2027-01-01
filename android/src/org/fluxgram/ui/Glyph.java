// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Scalable, original line icons on a 24 dp grid. */
final class Glyph extends View {
  static final int INBOX = 0,
      REPORT = 1,
      TODO = 2,
      LOCK = 3,
      SEARCH = 4,
      MORE = 5,
      BACK = 6,
      CHECK = 7,
      DOWN = 8,
      FORWARD = 9,
      RELOAD = 10,
      PERSON = 11,
      MUTE = 12,
      BOOKMARK = 13;
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final int kind;
  private final float size;

  Glyph(Context c, int kind, int color, int dp) {
    super(c);
    this.kind = kind;
    this.size = dp * getResources().getDisplayMetrics().density;
    p.setColor(color);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(1.85f);
    p.setStrokeCap(Paint.Cap.ROUND);
    p.setStrokeJoin(Paint.Join.ROUND);
  }

  void tint(int color) {
    p.setColor(color);
    invalidate();
  }

  private void path(Canvas c, float... xy) {
    Path path = new Path();
    path.moveTo(xy[0], xy[1]);
    for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
    c.drawPath(path, p);
  }

  protected void onDraw(Canvas c) {
    super.onDraw(c);
    c.save();
    c.translate((getWidth() - size) / 2, (getHeight() - size) / 2);
    c.scale(size / 24f, size / 24f);
    switch (kind) {
      case BOOKMARK:
        path(c, 5, 3, 19, 3, 19, 21, 12, 16, 5, 21, 5, 3);
        break;
      case INBOX:
        c.drawRoundRect(2, 4, 22, 20, 4, 4, p);
        path(c, 2, 12, 7, 12, 9, 15, 15, 15, 17, 12, 22, 12);
        break;
      case REPORT:
        c.drawRoundRect(4, 2, 20, 22, 3, 3, p);
        path(c, 8, 8, 16, 8);
        path(c, 8, 12, 16, 12);
        path(c, 8, 16, 12, 16);
        break;
      case TODO:
        c.drawArc(2, 2, 22, 22, -18, 303, false, p);
        path(c, 7, 11, 11, 15, 21, 4);
        break;
      case LOCK:
        Path s = new Path();
        s.moveTo(12, 2);
        s.lineTo(21, 5);
        s.lineTo(21, 10);
        s.quadTo(21, 18, 12, 22);
        s.quadTo(3, 18, 3, 10);
        s.lineTo(3, 5);
        s.close();
        c.drawPath(s, p);
        path(c, 8, 11, 11, 14, 16, 9);
        break;
      case SEARCH:
        c.drawCircle(10, 10, 7, p);
        path(c, 15, 15, 21, 21);
        break;
      case MORE:
        for (int y = 5; y <= 19; y += 7) c.drawCircle(12, y, 0.92f, p);
        break;
      case BACK:
        path(c, 11, 4, 3, 12, 11, 20);
        path(c, 3, 12, 21, 12);
        break;
      case CHECK:
        path(c, 4, 12, 10, 18, 20, 6);
        break;
      case DOWN:
        path(c, 6, 9, 12, 15, 18, 9);
        break;
      case FORWARD:
        path(c, 9, 5, 16, 12, 9, 19);
        break;
      case RELOAD:
        c.drawArc(3, 3, 21, 21, -40, 295, false, p);
        path(c, 19, 3, 19, 7, 14, 7);
        break;
      case PERSON:
        c.drawCircle(12, 7, 4, p);
        c.drawArc(3, 14, 21, 28, 180, 180, false, p);
        break;
      case MUTE:
        path(c, 3, 4, 21, 21);
        path(c, 4, 9, 4, 15, 8, 15, 13, 19, 13, 15);
        path(c, 9, 7, 13, 4, 13, 10);
        c.drawArc(8, 5, 20, 19, -50, 64, false, p);
        break;
    }
    c.restore();
  }
}
