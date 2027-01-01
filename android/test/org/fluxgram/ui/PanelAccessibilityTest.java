// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager.LayoutParams;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Guard;
import org.fluxgram.ui.Prefs;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w320dp-h590dp-night-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public final class PanelAccessibilityTest {
  private static ScrollView page(Dialog dialog) {
    ShadowLooper.idleMainLooper();
    ViewGroup content = dialog.findViewById(android.R.id.content);
    return (ScrollView) content.getChildAt(0);
  }

  private static <T extends View> T control(ScrollView page, Class<T> type, String text) {
    ViewGroup body = (ViewGroup) page.getChildAt(0);
    for (int i = 0; i < body.getChildCount(); i++) {
      View v = body.getChildAt(i);
      if (type.isInstance(v) && v.getVisibility() == View.VISIBLE
          && (text == null || text.contentEquals(((TextView) v).getText()))) return type.cast(v);
    }
    throw new AssertionError("Missing " + type.getSimpleName() + " " + text);
  }

  private static int dp(View v, int size) {
    return Math.round(size * v.getResources().getDisplayMetrics().density);
  }

  private static void resize(ScrollView page, int height) {
    int w = dp(page, 320), h = dp(page, height);
    page.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
    page.layout(0, 0, w, h);
  }

  private static void reach(ScrollView page, View target) {
    assertTrue(target.isEnabled());
    if (target instanceof Button) assertTrue(target.isClickable());
    assertTrue(target.getWidth() >= dp(page, 48));
    assertTrue(target.getHeight() >= dp(page, 48));
    Rect bounds = new Rect(0, 0, target.getWidth(), target.getHeight());
    page.offsetDescendantRectToMyCoords(target, bounds);
    // ScrollView clamps the requested offset to its actual scroll range.
    page.scrollTo(0, bounds.top);
    Rect viewport = new Rect();
    page.getDrawingRect(viewport);
    assertTrue(bounds + " outside " + viewport, viewport.contains(bounds));
  }

  @Test
  public void draftFormRemainsReachableWhenKeyboardReducesHeightAtDoubleFontSize() {
    float original = RuntimeEnvironment.getFontScale();
    ExecutorService worker = Executors.newSingleThreadExecutor();
    try {
      RuntimeEnvironment.setFontScale(2f);
      try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
        Activity activity = controller.get();
        Desk desk = new Desk(new Prefs(activity.getSharedPreferences("panel-test", 0), 1));
        Desk.Chat chat = new Desk.Chat(7, 0, -12, 31, "工作", "示例组", "预览", 1, 0, false, false, 1, true);
        desk.replace(Collections.singletonList(chat));
        desk.level(chat, Guard.Level.REVIEW);
        AgentConsole console = new AgentConsole(activity, desk, 7, "工作", true, worker, () -> {});
        try {
          console.home();
          Dialog dialog = ShadowDialog.getLatestDialog();
          assertTrue(control(page(dialog), Button.class, "新建单项计划").performClick());
          assertTrue(control(page(dialog), Button.class, "保存待审批草稿").performClick());
          ScrollView form = page(dialog);
          assertEquals(2f, form.getResources().getConfiguration().fontScale, 0.01f);
          assertEquals(LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
              dialog.getWindow().getAttributes().softInputMode & LayoutParams.SOFT_INPUT_MASK_ADJUST);
          assertEquals("保存待审批草稿 · 工作", form.getAccessibilityPaneTitle());
          assertTrue(control(form, TextView.class, "保存待审批草稿").isAccessibilityHeading());
          Spinner target = control(form, Spinner.class, null);
          EditText input = control(form, EditText.class, null);
          assertNotEquals(View.NO_ID, target.getId());
          assertNotEquals(View.NO_ID, input.getId());
          assertEquals(target.getId(), control(form, TextView.class, "目标聊天").getLabelFor());
          assertEquals(input.getId(), control(form, TextView.class, "输入本次内容").getLabelFor());

          resize(form, 590);
          input.setText("合成草稿");
          // Model the remaining viewport only. No real IME or accessibility service runs here.
          resize(form, 260);
          assertTrue(form.getChildAt(0).getHeight() > form.getHeight());
          reach(form, target);
          reach(form, input);
          Button preview = control(form, Button.class, "预览计划");
          reach(form, preview);
          int previewOffset = form.getScrollY();
          assertTrue(previewOffset > 0);
          reach(form, control(form, Button.class, "‹  助手控制台  ·  工作"));
          assertTrue(form.getScrollY() < previewOffset);
          reach(form, preview);
          assertTrue(preview.performClick());
          ScrollView review = page(dialog);
          assertTrue(control(review, TextView.class, "核对计划 #1").isAccessibilityHeading());
          assertFalse(desk.hasDrafts());
        } finally {
          console.dismiss();
        }
      }
    } finally {
      worker.shutdownNow();
      RuntimeEnvironment.setFontScale(original);
    }
  }
}
