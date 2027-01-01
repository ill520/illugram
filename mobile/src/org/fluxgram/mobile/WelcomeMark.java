// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.mobile;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

/** A small scalable illustration featuring the Fluxgram launcher mark and two chat bubbles. */
final class WelcomeMark extends View {
  private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path mark = new Path();
  private final Path accent = new Path();
  private final LinearGradient shade =
      new LinearGradient(61f, 16f, 123f, 104f, 0xff49bbf4, 0xff0874bf, Shader.TileMode.CLAMP);
  private final boolean dark;

  WelcomeMark(Context context, boolean dark) {
    super(context);
    this.dark = dark;
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    mark.moveTo(17, 21);
    mark.quadTo(17, 17, 21, 17);
    mark.lineTo(55, 17);
    mark.lineTo(55, 25);
    mark.lineTo(26, 25);
    mark.lineTo(26, 33);
    mark.lineTo(46, 33);
    mark.lineTo(46, 41);
    mark.lineTo(26, 41);
    mark.lineTo(26, 48);
    mark.lineTo(17, 56);
    mark.close();
    accent.moveTo(37, 48);
    accent.lineTo(55, 48);
    accent.lineTo(55, 56);
    accent.lineTo(29, 56);
    accent.close();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    canvas.save();
    canvas.scale(getWidth() / 184f, getHeight() / 120f);
    brush.setColor(dark ? 0xff213a4e : 0xffe5f5ff);
    canvas.drawCircle(92, 60, 56, brush);
    canvas.drawCircle(27, 32, 3, brush);
    canvas.drawCircle(157, 89, 4, brush);
    canvas.drawRoundRect(4, 64, 60, 94, 14, 14, brush);
    canvas.drawRoundRect(124, 23, 180, 53, 14, 14, brush);
    brush.setColor(dark ? 0xff78c7f4 : 0xff86cdf6);
    for (int i = 0; i < 3; i++) canvas.drawCircle(18 + i * 9, 79, 2.5f, brush);
    canvas.drawRoundRect(143, 32, 169, 36, 2, 2, brush);
    canvas.drawRoundRect(143, 40, 161, 44, 2, 2, brush);
    brush.setShader(shade);
    canvas.drawRoundRect(50, 18, 134, 102, 24, 24, brush);
    brush.setShader(null);
    canvas.translate(47.5f, 15.5f);
    canvas.scale(89f / 72f, 89f / 72f);
    brush.setColor(0xffffffff);
    canvas.drawPath(mark, brush);
    brush.setColor(0xff88f1ee);
    canvas.drawPath(accent, brush);
    canvas.restore();
  }
}
