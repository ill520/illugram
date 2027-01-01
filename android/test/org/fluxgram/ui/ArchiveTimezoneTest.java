// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Guard;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public final class ArchiveTimezoneTest {
  private TimeZone original;
  private ActivityController<Activity> controller;
  private LocalArchive archive;
  private Board board;

  @Before
  public void startInUtc() {
    original = TimeZone.getDefault();
    TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    controller = Robolectric.buildActivity(Activity.class).setup();
  }

  @After
  public void close() {
    try {
      if (archive != null) archive.dismiss();
      if (controller != null) controller.close();
    } finally {
      TimeZone.setDefault(original);
    }
  }

  private void open(String... instants) throws IOException {
    StringBuilder json = new StringBuilder("{\"id\":42,\"name\":\"合成聊天\",\"messages\":[");
    for (int i = 0; i < instants.length; i++) {
      if (i > 0) json.append(',');
      json.append("{\"id\":").append(i + 1)
          .append(",\"type\":\"message\",\"text\":\"合成文字\",\"date\":\"")
          .append(instants[i]).append("\"}");
    }
    byte[] data = json.append("]}").toString().getBytes(StandardCharsets.UTF_8);
    ExportReader.Result result = ExportReader.read(new ByteArrayInputStream(data));
    Activity activity = controller.get();
    archive = new LocalArchive(activity, result, false, () -> {});
    Desk desk = archive.model();
    desk.level(desk.chats().get(0), Guard.Level.READ);
    board = new Board(activity, desk, archive, false);
    activity.setContentView(board);
    settle();
  }

  private static void settle() {
    ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS);
  }

  private static View find(View view, String label) {
    if (view.getVisibility() != View.VISIBLE) return null;
    if (label.equals(view.getContentDescription())
        || (view instanceof TextView && label.contentEquals(((TextView) view).getText()))) {
      return view;
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = group.getChildCount() - 1; i >= 0; i--) {
        View found = find(group.getChildAt(i), label);
        if (found != null) return found;
      }
    }
    return null;
  }

  private void tap(String label) {
    View view = find(board, label);
    assertNotNull(label, view);
    while (!view.hasOnClickListeners() && view.getParent() instanceof View) {
      view = (View) view.getParent();
    }
    assertTrue(label, view.performClick());
    settle();
  }

  private void visible(String... labels) {
    for (String label : labels) assertNotNull(label, find(board, label));
  }

  @Test
  public void focusReturnRegroupsSelectedDayAndShowsLatestLocalTime() throws IOException {
    open("2024-01-01T23:30:00Z", "2024-01-02T01:30:00Z");
    tap("简报");
    tap("上一天有记录的日期");
    visible("2024年1月1日", "当日 1 条", "23:30");

    board.dispatchWindowFocusChanged(false);
    TimeZone.setDefault(TimeZone.getTimeZone("GMT+08:00"));
    board.dispatchWindowFocusChanged(true);
    settle();

    visible("2024年1月2日", "当日 2 条", "09:30");
    assertFalse(find(board, "上一天有记录的日期").isEnabled());
    assertFalse(find(board, "下一天有记录的日期").isEnabled());
  }

  @Test
  public void openThreadRefreshesVisibleDateOnFocusReturnWithoutReopening() throws IOException {
    open("2024-01-01T22:00:00Z");
    assertTrue(archive.open(archive.model().chats().get(0), null));
    settle();
    Dialog thread = ShadowDialog.getLatestDialog();
    View root = thread.getWindow().getDecorView();
    ArrayList<View> matches = new ArrayList<>();
    root.findViewsWithText(matches, "2024-01-01", View.FIND_VIEWS_WITH_TEXT);
    assertFalse(matches.isEmpty());

    thread.onWindowFocusChanged(false);
    TimeZone.setDefault(TimeZone.getTimeZone("GMT+08:00"));
    thread.onWindowFocusChanged(true);
    settle();

    assertTrue(thread.isShowing());
    matches.clear();
    root.findViewsWithText(matches, "2024-01-01", View.FIND_VIEWS_WITH_TEXT);
    assertTrue(matches.isEmpty());
    root.findViewsWithText(matches, "2024-01-02", View.FIND_VIEWS_WITH_TEXT);
    assertFalse(matches.isEmpty());
  }

  @Test
  public void refreshedReportAndInboxUseSameLocalDate() throws IOException {
    open("2024-01-01T22:00:00Z");
    visible("1月1日");
    tap("简报");
    visible("2024年1月1日", "22:00");

    TimeZone.setDefault(TimeZone.getTimeZone("GMT+08:00"));
    board.changed();
    settle();

    visible("2024年1月2日", "06:00");
    tap("收件箱");
    visible("1月2日");
    assertNull(find(board, "1月1日"));
  }
}
