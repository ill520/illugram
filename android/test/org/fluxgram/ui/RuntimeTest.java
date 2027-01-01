// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.assertEquals;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Detect broken AndroidX test dependencies and missing native rasterization. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public final class RuntimeTest {
  @Test
  public void rendersViewOnAndroid14() {
    assertEquals(34, Build.VERSION.SDK_INT);
    View view = new View(RuntimeEnvironment.getApplication());
    view.setBackgroundColor(Color.BLUE);
    view.layout(0, 0, 20, 20);
    Bitmap bitmap = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
    view.draw(new Canvas(bitmap));
    assertEquals(Color.BLUE, bitmap.getPixel(10, 10));
    bitmap.recycle();
  }
}
