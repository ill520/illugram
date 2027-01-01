// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.mobile;

import static org.fluxgram.mobile.Wire.*;
import static org.junit.Assert.*;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowLooper;

/**
 * Exercise logout vs. local disconnect with a real activity and a non-networked TDLib transport.
 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
@LooperMode(LooperMode.Mode.PAUSED)
public class LogoutTest {
  private ActivityController<ClientActivity> holder;
  private ClientActivity activity;
  private TdBus bus;
  private boolean failClose;
  private final List<JSONObject> requests = new ArrayList<>();

  private void set(String key, Object value) throws Exception {
    Field f = ClientActivity.class.getDeclaredField(key);
    f.setAccessible(true);
    f.set(activity, value);
  }

  private void call(String key, Class<?> type, Object value) {
    try {
      Method method = ClientActivity.class.getDeclaredMethod(key, type);
      method.setAccessible(true);
      method.invoke(activity, value);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }

  @Before
  public void connectFake() throws Exception {
    holder = Robolectric.buildActivity(ClientActivity.class).setup();
    activity = holder.get();
    bus =
        new TdBus(
            new TdBus.Backend() {
              public int start() {
                return 12;
              }

              public void send(int id, String data) {
                assertEquals(12, id);
                if (failClose) throw new IllegalStateException("transport error");
                try {
                  requests.add(new JSONObject(data));
                } catch (Exception e) {
                  throw new AssertionError(e);
                }
              }

              public String receive() {
                throw new AssertionError("no network");
              }
            },
            false);
    set("channel", bus.create(update -> call("event", JSONObject.class, update)));
    set("started", true);
    set("ready", true);
    set("state", "authorizationStateReady");
  }

  @After
  public void destroy() {
    holder.close();
  }

  private void update(String name) {
    bus.accept(
        obj(
            "updateAuthorizationState",
            "@client_id",
            12,
            "authorization_state",
            obj("authorizationState" + name)));
  }

  private boolean visible(View v, String value) {
    if (v instanceof TextView && ((TextView) v).getText().toString().contains(value)) return true;
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) if (visible(g.getChildAt(i), value)) return true;
    }
    return false;
  }

  private boolean shows(String s) {
    return visible(activity.getWindow().getDecorView(), s);
  }

  @Test
  public void backCannotChangeLogoutIntoLocalClose() {
    call("disconnect", boolean.class, true);
    assertEquals("logOut", type(requests.get(0)));
    update("LoggingOut");
    activity.onBackPressed();
    call("disconnect", boolean.class, false);
    assertEquals(1, requests.size());
    assertFalse(shows("断开连接"));
    assertFalse(shows("保留在本机"));
    bus.accept(obj("ok", "@client_id", 12, "@extra", requests.get(0).optString("@extra")));
    update("Closing");
    assertTrue(shows("正在退出账号"));
    update("Closed");
    assertTrue(shows("已收到退出确认"));
    ShadowLooper.idleMainLooper(66, TimeUnit.SECONDS);
    assertFalse(shows("无法确认退出"));
  }

  @Test
  public void closedWithoutConfirmationDoesNotClaimSuccess() {
    call("disconnect", boolean.class, true);
    update("Closed");
    assertTrue(shows("无法确认退出"));
    assertFalse(shows("已收到退出确认"));
  }

  @Test
  public void missingCloseAfterAckTimesOutAndDoesNotReplay() {
    call("disconnect", boolean.class, true);
    bus.accept(obj("ok", "@client_id", 12, "@extra", requests.get(0).optString("@extra")));
    ShadowLooper.idleMainLooper(66, TimeUnit.SECONDS);
    assertTrue(shows("无法确认退出"));
    assertEquals(2, requests.size());
    assertEquals("close", type(requests.get(1)));
    assertFalse(shows("保留在本机"));
  }

  @Test
  public void transportFailureAfterLogoutAckCannotConfirmDatabaseClosure() {
    call("disconnect", boolean.class, true);
    bus.accept(obj("ok", "@client_id", 12, "@extra", requests.get(0).optString("@extra")));
    bus.transportFailed();
    update("Closed");
    ShadowLooper.idleMainLooper(66, TimeUnit.SECONDS);
    assertTrue(shows("无法确认退出"));
    assertFalse(shows("已收到退出确认"));
    assertFalse(shows("保留在本机"));
    assertEquals(1, requests.size());
    assertFalse(assertThrows(TdBus.Unavailable.class, () -> bus.create(r -> {})).busy);
  }

  @Test
  public void failedLocalCloseDoesNotClaimTheSessionWasPreserved() {
    failClose = true;
    call("disconnect", boolean.class, false);
    assertTrue(shows("关闭请求失败"));
    assertFalse(shows("保留在本机"));
    assertFalse(assertThrows(TdBus.Unavailable.class, () -> bus.create(r -> {})).busy);
  }

  @Test
  public void ordinaryDisconnectKeepsLoginWithoutSendingLogout() {
    call("disconnect", boolean.class, false);
    assertEquals(1, requests.size());
    assertEquals("close", type(requests.get(0)));
    assertTrue(shows("保留在本机"));
  }
}
