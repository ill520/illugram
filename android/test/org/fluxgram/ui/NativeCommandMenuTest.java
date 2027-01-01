// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;

/** 使用实际菜单控件，导航只记录目标，不启动宿主。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class NativeCommandMenuTest {
  private ActivityController<Activity> controller;
  private Activity activity;
  private final List<NativeMenu.Target> opened = new ArrayList<>();

  @Before public void setUp() {
    controller = Robolectric.buildActivity(Activity.class).setup();
    activity = controller.get();
    activity.getSharedPreferences("illgram-menu", Activity.MODE_PRIVATE).edit().clear().commit();
  }

  @After public void tearDown() {
    controller.close();
  }

  private View show(NativeMenu.Area area, boolean dark) {
    return attach(NativeMenu.panel(activity, area, dark, true, opened::add));
  }

  private View attach(View page) {
    activity.setContentView(page);
    ShadowLooper.idleMainLooper();
    return page;
  }

  private static void collect(View view, List<Button> controls) {
    if (view.getVisibility() != View.VISIBLE) return;
    if (view instanceof Button) controls.add((Button) view);
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), controls);
    }
  }

  private static List<Button> visible(View page) {
    List<Button> controls = new ArrayList<>();
    collect(page, controls);
    return controls;
  }

  private static Switch toggle(View page) {
    List<Button> controls = visible(page);
    assertFalse("缺少菜单开关", controls.isEmpty());
    assertTrue("开关应在菜单项前", controls.get(0) instanceof Switch);
    return (Switch) controls.get(0);
  }

  private static boolean containsText(View view, String text) {
    if (view instanceof TextView && ((TextView) view).getText().toString().contains(text)) return true;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        if (containsText(group.getChildAt(i), text)) return true;
      }
    }
    return false;
  }

  private static Button command(View page) {
    List<Button> controls = visible(page);
    assertTrue("缺少第一项", controls.size() > 1);
    assertEquals("模型与指令", controls.get(1).getText().toString());
    return controls.get(1);
  }

  private static void click(View view) {
    view.performClick();
    ShadowLooper.idleMainLooper();
  }

  @Test public void commandIsFirstOnlyAfterEnablingAndRoutesOnce() {
    View page = show(NativeMenu.Area.AI, false);
    Switch console = toggle(page);
    assertFalse(console.isChecked());
    assertFalse(NativeMenu.consoleEnabled(activity));
    assertEquals("关闭时只显示开关", 1, visible(page).size());
    click(console);
    assertTrue(NativeMenu.consoleEnabled(activity));
    Button row = command(page);
    click(row);
    assertEquals(Collections.singletonList(NativeMenu.Target.COMMAND), opened);
    click(console);
    assertFalse(NativeMenu.consoleEnabled(activity));
    assertEquals(1, visible(page).size());
    click(row);
    assertEquals("隐藏入口不得再次导航", Collections.singletonList(NativeMenu.Target.COMMAND), opened);
  }

  @Test @Config(qualifiers = "en-w411dp-h891dp-mdpi")
  public void englishMenuKeepsDestinationsAndIsolatedBoundary() {
    View extras = show(NativeMenu.Area.EXTRAS, false);
    List<Button> buttons = visible(extras);
    assertEquals(7, buttons.size());
    assertEquals("Read exported chats", buttons.get(5).getText().toString());
    assertEquals("Check missed alerts", buttons.get(6).getText().toString());
    click(buttons.get(6));
    assertEquals(Collections.singletonList(NativeMenu.Target.BACKGROUND), opened);
    opened.clear();
    View normal = attach(NativeMenu.panel(activity, NativeMenu.Area.AI, true, opened::add));
    click(toggle(normal));
    assertEquals(4, visible(normal).size());
    assertFalse(containsText(normal, "Model and commands"));
    assertFalse(containsText(normal, "Isolated test"));
    View isolated = show(NativeMenu.Area.AI, true);
    assertTrue(containsText(isolated, "Isolated test only"));
    assertEquals("Model and commands", visible(isolated).get(1).getText().toString());
    click(visible(isolated).get(1));
    assertEquals(Collections.singletonList(NativeMenu.Target.COMMAND), opened);
  }

  @Test public void normalPanelOmitsCommandAndTestCopyEvenWithConsoleOn() {
    click(toggle(show(NativeMenu.Area.AI, false)));
    for (View page : new View[]{
        NativeMenu.panel(activity, NativeMenu.Area.AI, true, opened::add),
        NativeMenu.panel(activity, NativeMenu.Area.AI, false, false, opened::add)}) {
      attach(page);
      assertTrue(toggle(page).isChecked());
      assertFalse(containsText(page, "隔离"));
      assertFalse(containsText(page, "模型与指令"));
      assertEquals(4, visible(page).size());
      click(visible(page).get(1));
      assertEquals(Collections.singletonList(NativeMenu.Target.ACCOUNTS), opened);
      opened.clear();
    }
    assertFalse(containsText(show(NativeMenu.Area.EXTRAS, true), "模型与指令"));
    View test = show(NativeMenu.Area.AI, true);
    assertTrue(containsText(test, "隔离测试"));
    click(command(test));
    assertEquals(Collections.singletonList(NativeMenu.Target.COMMAND), opened);
  }

  @Test public void backgroundCheckIsLastInExtrasAndIndependentOfConsole() {
    for (View page : new View[]{
        NativeMenu.panel(activity, NativeMenu.Area.EXTRAS, false, opened::add),
        NativeMenu.panel(activity, NativeMenu.Area.EXTRAS, true, true, opened::add)}) {
      attach(page);
      List<Button> links = visible(page);
      assertEquals(7, links.size());
      assertEquals("打开导出的聊天", links.get(5).getText().toString());
      Button check = links.get(6);
      assertEquals("收不到通知自检", check.getText().toString());
      assertFalse(NativeMenu.consoleEnabled(activity));
      click(check);
      assertEquals(Collections.singletonList(NativeMenu.Target.BACKGROUND), opened);
      assertFalse(NativeMenu.consoleEnabled(activity));
      assertFalse(NativeMenu.hidePreviews(activity));
      opened.clear();
    }
    View ai = show(NativeMenu.Area.AI, false);
    click(toggle(ai));
    assertFalse(containsText(ai, "收不到通知自检"));
  }

  @Test public void detachedMenuAndExtrasCannotNavigate() {
    List<NativeMenu.Area> areas = new ArrayList<>();
    View entries = attach(NativeMenu.entries(activity, false, areas::add));
    List<Button> buttons = visible(entries);
    click(buttons.get(0));
    assertEquals(Collections.singletonList(NativeMenu.Area.EXTRAS), areas);
    View extras = show(NativeMenu.Area.EXTRAS, true);
    for (Button button : buttons) click(button);
    assertEquals(Collections.singletonList(NativeMenu.Area.EXTRAS), areas);
    List<Button> links = visible(extras);
    assertEquals(7, links.size());
    show(NativeMenu.Area.AI, false);
    for (int i = 1; i < links.size(); i++) click(links.get(i));
    assertTrue(opened.isEmpty());
  }

  @Test public void neitherUnattachedNorReplacedSwitchesCanChangePreferences() {
    SharedPreferences settings = activity.getSharedPreferences("illgram-menu", Activity.MODE_PRIVATE);
    for (NativeMenu.Area area : NativeMenu.Area.values()) {
      String key = area == NativeMenu.Area.AI ? "console" : "hidePreviews";
      View page = NativeMenu.panel(activity, area, false, true, opened::add);
      Switch old = toggle(page);
      click(old);
      assertFalse(settings.contains(key));
      attach(page);
      assertFalse(old.isChecked());
      click(old);
      assertTrue(settings.getBoolean(key, false));
      View current = show(area, true);
      assertFalse(old.isAttachedToWindow());
      click(old);
      assertTrue(settings.getBoolean(key, false));
      assertTrue(toggle(current).isChecked());
      click(toggle(current));
      assertFalse(settings.getBoolean(key, true));
      old.setChecked(false);
      click(old);
      assertFalse(settings.getBoolean(key, true));
      assertFalse(toggle(current).isChecked());
    }
  }

  @Test public void externalChangesRefreshBothOptionsWithoutRecreatingRemovedKeys() {
    SharedPreferences settings = activity.getSharedPreferences("illgram-menu", Activity.MODE_PRIVATE);
    for (NativeMenu.Area area : NativeMenu.Area.values()) {
      boolean ai = area == NativeMenu.Area.AI;
      String key = ai ? "console" : "hidePreviews";
      View page = show(area, false);
      Switch option = toggle(page);
      assertFalse(option.isChecked());
      assertTrue(settings.edit().putBoolean(key, true).commit());
      ShadowLooper.idleMainLooper();
      assertTrue(option.isChecked());
      Button first = ai ? command(page) : visible(page).get(1);
      assertTrue(settings.edit().remove(key).commit());
      ShadowLooper.idleMainLooper();
      assertFalse(option.isChecked());
      assertFalse("同步界面不得把删除的键写成 false", settings.contains(key));
      assertEquals(ai ? 1 : 7, visible(page).size());
      click(first);
      if (ai) assertTrue(opened.isEmpty());
      else assertEquals(Collections.singletonList(NativeMenu.Target.INBOX), opened);
      opened.clear();
      attach(new View(activity));
      assertTrue(settings.edit().putBoolean(key, true).commit());
      ShadowLooper.idleMainLooper();
      assertFalse("已移除的页面不应继续监听", option.isChecked());
      attach(page);
      assertTrue("重新附加时应读取最新值", option.isChecked());
      if (ai) command(page);
    }
  }

  @Test public void disablingFromAnotherPanelBlocksBothButtons() {
    View old = show(NativeMenu.Area.AI, false);
    click(toggle(old));
    Button previous = command(old);
    View current = show(NativeMenu.Area.AI, true);
    assertTrue(toggle(current).isChecked());
    Button restored = command(current);
    click(toggle(current));
    assertFalse(NativeMenu.consoleEnabled(activity));
    click(previous);
    click(restored);
    assertTrue("关闭后新旧入口都不得导航", opened.isEmpty());
  }

  @Test public void enablingAgainDoesNotReviveTheDetachedPanel() {
    View old = show(NativeMenu.Area.AI, false);
    click(toggle(old));
    Button previous = command(old);
    View current = show(NativeMenu.Area.AI, true);
    assertFalse("旧页面应已移除", previous.isAttachedToWindow());
    click(toggle(current));
    assertFalse(NativeMenu.consoleEnabled(activity));
    click(toggle(current));
    assertTrue(NativeMenu.consoleEnabled(activity));
    click(previous);
    assertTrue("重新开启后已移除页面的旧按钮仍能导航", opened.isEmpty());
    click(command(current));
    assertEquals(Collections.singletonList(NativeMenu.Target.COMMAND), opened);
  }

  @Test public void watcherSeesRevocationIgnoresOtherSettingsAndCanUnsubscribe() {
    click(toggle(show(NativeMenu.Area.AI, false)));
    assertTrue(NativeMenu.consoleEnabled(activity));
    List<Boolean> states = new ArrayList<>();
    Runnable unsubscribe = NativeMenu.watchConsole(activity,
        () -> states.add(NativeMenu.consoleEnabled(activity)));
    View restored;
    try {
      click(toggle(show(NativeMenu.Area.EXTRAS, false)));
      assertTrue(NativeMenu.hidePreviews(activity));
      assertTrue("更改列表预览不应撤权", states.isEmpty());
      restored = show(NativeMenu.Area.AI, true);
      click(toggle(restored));
      assertEquals(Collections.singletonList(false), states);
    } finally {
      unsubscribe.run();
    }
    click(toggle(restored));
    assertTrue(NativeMenu.consoleEnabled(activity));
    click(toggle(restored));
    assertFalse(NativeMenu.consoleEnabled(activity));
    assertEquals("注销后不应继续收到回调", Collections.singletonList(false), states);
  }
}
