// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.mobile;

import static org.fluxgram.mobile.Wire.*;
import static org.junit.Assert.*;

import android.app.AlertDialog;
import android.view.View;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
@LooperMode(LooperMode.Mode.PAUSED)
public class LogoutRecreationTest {
  private static final class Fake implements TdBus.Backend {
    final ArrayList<JSONObject> requests = new ArrayList<>();

    public int start() {
      return 12;
    }

    public void send(int id, String data) {
      assertEquals(12, id);
      try {
        requests.add(new JSONObject(data));
      } catch (JSONException e) {
        throw new AssertionError(e);
      }
    }

    public String receive() {
      throw new AssertionError("No receiver in this test");
    }
  }

  private static void set(ClientActivity activity, String name, Object value) throws Exception {
    Field field = ClientActivity.class.getDeclaredField(name);
    field.setAccessible(true);
    field.set(activity, value);
  }

  private static boolean shows(ClientActivity activity, String text) {
    ArrayList<View> found = new ArrayList<>();
    activity.getWindow().getDecorView().findViewsWithText(found, text, View.FIND_VIEWS_WITH_TEXT);
    return !found.isEmpty();
  }

  @Test
  public void recreateBeforeReply() throws Exception {
    checkRecreation(false);
  }

  @Test
  public void recreateAfterReplyBeforeClosed() throws Exception {
    checkRecreation(true);
  }

  private void checkRecreation(boolean acknowledged) throws Exception {
    Fake backend = new Fake();
    TdBus bus = new TdBus(backend, false);
    try (ActivityController<ClientActivity> holder =
        Robolectric.buildActivity(ClientActivity.class).setup()) {
      ClientActivity original = holder.get();
      assertFalse(shows(original, "无法确认退出"));
      set(original, "channel", bus.create(update -> fail("Old listener should be detached")));
      set(original, "started", true);
      set(original, "ready", true);
      original.extra();
      AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
      dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      ShadowLooper.idleMainLooper();
      assertTrue(shows(original, "正在退出账号"));
      assertEquals(1, backend.requests.size());
      JSONObject logout = backend.requests.get(0);
      assertEquals("logOut", type(logout));
      JSONObject reply = obj("ok", "@client_id", 12, "@extra", logout.getString("@extra"));
      if (acknowledged) bus.accept(reply);

      holder.recreate();
      assertNotSame(original, holder.get());
      assertTrue(shows(holder.get(), "无法确认退出"));
      if (!acknowledged) bus.accept(reply);
      bus.accept(
          obj("updateAuthorizationState", "@client_id", 12,
              "authorization_state", obj("authorizationStateClosed")));
      ShadowLooper.idleMainLooper(66, TimeUnit.SECONDS);
      assertTrue(shows(holder.get(), "无法确认退出"));
      assertFalse(shows(holder.get(), "已收到退出确认"));
      holder.recreate();
      assertTrue(shows(holder.get(), "无法确认退出"));
      assertEquals(2, backend.requests.size());
      assertEquals("close", type(backend.requests.get(1)));
    }
  }
}
