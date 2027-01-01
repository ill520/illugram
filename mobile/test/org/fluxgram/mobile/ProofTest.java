// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.mobile;

import static org.fluxgram.mobile.Wire.*;
import static org.junit.Assert.*;

import android.app.*;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.io.FileOutputStream;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.fluxgram.core.Desk;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN-w390dp-h844dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ProofTest {
  private static class FakeBackend implements TdBus.Backend {
    int count;
    List<String> requests = new ArrayList<>();

    public int start() {
      return ++count;
    }

    public void send(int id, String req) {
      requests.add(req);
    }

    public String receive() {
      throw new AssertionError("unexpected background receive");
    }
  }

  @Test
  public void noClientIdOrAnotherClientCannotConsumeAReply() throws Exception {
    FakeBackend backend = new FakeBackend();
    TdBus bus = new TdBus(backend, false);
    List<String> events = new ArrayList<>();
    TdBus.Channel first = bus.create(r -> events.add("first:" + type(r)));
    TdBus.Channel second = bus.create("different-db", r -> events.add("second:" + type(r)));
    JSONObject question = obj("getMe");
    first.send(question, r -> events.add("got:" + type(r)));
    assertFalse(question.has("@extra"));
    String n = new JSONObject(backend.requests.get(0)).getString("@extra");
    bus.accept(obj("user", "@extra", n));
    bus.accept(obj("user", "@client_id", second.id, "@extra", n));
    assertTrue(events.isEmpty());
    bus.accept(obj("user", "@client_id", first.id, "@extra", n));
    bus.accept(obj("user", "@client_id", first.id, "@extra", n));
    bus.accept(obj("updateNewMessage", "@client_id", second.id));
    assertEquals(Arrays.asList("got:user", "second:updateNewMessage"), events);
    first.send(obj("getMe"), r -> events.add("late"));
    first.close();
    first.close();
    bus.accept(
        obj(
            "updateAuthorizationState",
            "@client_id",
            first.id,
            "authorization_state",
            obj("authorizationStateClosed")));
    bus.accept(obj("updateNewMessage", "@client_id", first.id));
    ShadowLooper.idleMainLooper(70, TimeUnit.SECONDS);
    assertEquals(3, events.size());
    assertEquals("first:updateAuthorizationState", events.get(2));
    assertEquals(3, backend.requests.size());
  }

  @Test
  public void databaseRemainsReservedUntilTheRealClosedUpdate() {
    FakeBackend backend = new FakeBackend();
    TdBus bus = new TdBus(backend, false);
    TdBus.Channel first = bus.create("same-db", update -> fail("detached listener"));
    assertTrue(assertThrows(TdBus.Unavailable.class, () -> bus.create("same-db", r -> {})).busy);
    assertTrue(first.closeAndDetach());
    bus.accept(obj("ok", "@client_id", first.id));
    assertTrue(assertThrows(TdBus.Unavailable.class, () -> bus.create("same-db", r -> {})).busy);
    assertEquals(1, backend.count);
    bus.accept(
        obj(
            "updateAuthorizationState",
            "@client_id",
            first.id,
            "authorization_state",
            obj("authorizationStateClosed")));
    assertNotNull(bus.create("same-db", r -> {}));
    assertEquals(2, backend.count);
  }

  @Test
  public void transportFailureCancelsPendingRepliesAndNeverSynthesizesClosed() {
    FakeBackend backend = new FakeBackend();
    TdBus bus = new TdBus(backend, false);
    List<String> events = new ArrayList<>();
    TdBus.Channel channel = bus.create(r -> events.add(type(r)));
    channel.send(obj("getMe"), r -> fail("late callback"));
    bus.transportFailed();
    bus.transportFailed();
    bus.accept(
        obj(
            "updateAuthorizationState",
            "@client_id",
            channel.id,
            "authorization_state",
            obj("authorizationStateClosed")));
    ShadowLooper.idleMainLooper(65, TimeUnit.SECONDS);
    assertEquals(Collections.singletonList(TdBus.TRANSPORT_FAILED), events);
    assertFalse(assertThrows(TdBus.Unavailable.class, () -> bus.create(r -> {})).busy);
    assertEquals(1, backend.count);
  }

  @Test
  public void timeoutAndErrorsDontReplayOrExposeRawMessages() {
    FakeBackend backend = new FakeBackend();
    TdBus bus = new TdBus(backend, false);
    List<Integer> codes = new ArrayList<>();
    TdBus.Channel first = bus.create(r -> fail());
    first.send(obj("getMe"), r -> codes.add(r.optInt("code")));
    ShadowLooper.idleMainLooper(61, TimeUnit.SECONDS);
    assertEquals(Collections.singletonList(-2), codes);
    assertEquals(1, backend.requests.size());
    assertFalse(error(obj("error", "code", 429, "message", "private")).contains("private"));
  }

  private static JSONObject message(long id, long peer, boolean sent) {
    return obj(
        "message",
        "id",
        id,
        "chat_id",
        peer,
        "date",
        1779900800,
        "is_outgoing",
        sent,
        "can_be_saved",
        true,
        "self_destruct_in",
        0.0,
        "auto_delete_in",
        0.0,
        "sender_id",
        obj("messageSenderUser", "user_id", 42),
        "ephemeral_message_id",
        0,
        "content",
        obj(
            "messageText",
            "text",
            obj(
                "formattedText",
                "text",
                sent ? "好的，我们明天确认。" : "明天下午见。",
                "entities",
                new JSONArray())));
  }

  private static JSONObject chat(long id, boolean restricted) {
    return obj(
        "chat",
        "id",
        id,
        "title",
        "本地测试",
        "type",
        obj("chatTypePrivate", "user_id", id),
        "has_protected_content",
        restricted,
        "message_auto_delete_time",
        0,
        "last_message",
        message(51, id, false));
  }

  private static final class Capture implements Reader.Sink, Wire {
    List<Desk.Chat> latest;
    List<Conversation.Row> messages;
    List<JSONObject> requests = new ArrayList<>();
    boolean invalidated;
    Consumer<JSONObject> late;
    boolean defer;

    public void chats(List<Desk.Chat> list, String status) {
      latest = list;
    }

    public void history(List<Conversation.Row> list, String status) {
      messages = list;
    }

    public void invalidated() {
      invalidated = true;
      messages = null;
    }

    public void send(JSONObject q, Consumer<JSONObject> callback) {
      requests.add(q);
      long id = q.optLong("chat_id");
      switch (type(q)) {
        case "loadChats":
          callback.accept(obj("ok"));
          break;
        case "getChats":
          callback.accept(
              obj("chats", "chat_ids", new JSONArray().put(42).put(43).put(44).put(45)));
          break;
        case "getChat":
          if (id == 44) callback.accept(obj("chat", "id", id, "type", obj("chatTypeSecret")));
          else if (id == 45)
            callback.accept(
                obj("chat", "id", id, "type", obj("chatTypeSupergroup", "is_channel", true)));
          else callback.accept(chat(id, id == 43));
          break;
        case "getUser":
          assertEquals(42, q.optLong("user_id"));
          callback.accept(
              obj(
                  "user",
                  "id",
                  42,
                  "have_access",
                  true,
                  "is_support",
                  false,
                  "type",
                  obj("userTypeRegular")));
          break;
        case "getChatHistory":
          if (defer) late = callback;
          else
            callback.accept(
                obj(
                    "messages",
                    "messages",
                    new JSONArray()
                        .put(message(53, id, true))
                        .put(message(51, id, false))
                        .put(message(52, 999, false))));
          break;
        case "viewMessages":
        case "openChat":
        case "closeChat":
          break;
        default:
          fail("unexpected call " + type(q));
      }
    }

    JSONObject last() {
      return requests.get(requests.size() - 1);
    }
  }

  @Test
  public void onlyVisibleIncomingIdsAfterAnExplicitOpenCanBeMarkedRead() {
    Capture fake = new Capture();
    Reader r = new Reader(fake, fake, 12, "测试用户");
    r.load(true);
    assertEquals(1, fake.latest.size());
    assertEquals("12/42", fake.latest.get(0).key());
    for (JSONObject q : fake.requests) assertNotEquals("viewMessages", type(q));
    assertTrue(r.open(fake.latest.get(0)));
    assertEquals(2, fake.messages.size());
    assertEquals(51, fake.messages.get(0).id);
    r.viewed(new long[] {51, 51, 52, 53, 10000});
    assertEquals("viewMessages", type(fake.last()));
    assertEquals(42, fake.last().optLong("chat_id"));
    assertEquals("[51]", fake.last().optJSONArray("message_ids").toString());
    r.leave();
    r.viewed(new long[] {51});
    assertEquals("closeChat", type(fake.last()));
  }

  @Test
  public void protectedChatOrDeletionInvalidatesOlderHistoryBeforeRefresh() {
    for (String what :
        new String[] {
          "updateDeleteMessages", "updateChatHasProtectedContent", "updateMessageContent"
        }) {
      Capture fake = new Capture();
      fake.defer = true;
      Reader r = new Reader(fake, fake, 12, "测试用户");
      r.load(true);
      Desk.Chat ref = fake.latest.get(0);
      assertTrue(r.open(ref));
      assertTrue(r.update(obj(what, "chat_id", 42)));
      assertTrue(fake.invalidated);
      fake.late.accept(obj("messages", "messages", new JSONArray().put(message(21, 42, false))));
      assertNull(fake.messages);
      assertFalse(r.accepts(ref));
      assertTrue(fake.latest.isEmpty());
    }
  }

  @Test
  public void developerCredentialsMustBeExplicitAndDatabaseEncrypted() {
    assertFalse(ClientActivity.valid(0, ""));
    assertFalse(ClientActivity.valid(123, String.join("", Collections.nCopies(32, "0"))));
    assertFalse(ClientActivity.valid(123, "broken"));
    byte[] key = new byte[32];
    Arrays.fill(key, (byte) 1);
    JSONObject p =
        ClientActivity.params(
            new File("/private/example"),
            123,
            String.join("", Collections.nCopies(32, "c")),
            key,
            "14");
    assertTrue(p.optString("database_directory").startsWith("/private/example/"));
    assertEquals(32, android.util.Base64.decode(p.optString("database_encryption_key"), 0).length);
    assertFalse(p.optBoolean("use_secret_chats", true));
    assertFalse(p.optBoolean("use_test_dc", true));
  }

  private static EditText fieldWithHint(ViewGroup body, String hint) {
    for (int i = 0; i < body.getChildCount(); i++) {
      View v = body.getChildAt(i);
      if (v instanceof EditText && hint.contentEquals(((EditText) v).getHint())) return (EditText) v;
    }
    throw new AssertionError("Missing field " + hint);
  }

  @Test
  @Config(application = ClientApp.class)
  public void oversizedConnectionInputsCannotSubmitValidPrefixes() throws Exception {
    try (org.robolectric.android.controller.ActivityController<ClientActivity> holder =
        Robolectric.buildActivity(ClientActivity.class).setup()) {
      ClientActivity activity = holder.get();
      FakeBackend backend = new FakeBackend();
      java.lang.reflect.Field bus = ClientApp.class.getDeclaredField("bus");
      bus.setAccessible(true);
      bus.set(activity.getApplication(), new TdBus(backend, false));
      View root = activity.getWindow().getDecorView();
      assertTrue(find(root, "连接我的 Telegram 账号").performClick());
      View submit = find(root, "继续连接");
      ViewGroup body = (ViewGroup) submit.getParent();
      EditText id = fieldWithHint(body, "API ID");
      EditText hash = fieldWithHint(body, "API Hash");
      String prefix = String.join("", Collections.nCopies(32, "c"));
      for (String suffix : new String[] {"a", "🌍"}) {
        id.setText("42");
        hash.setText(prefix + suffix);
        assertTrue(hash.length() > 32);
        assertTrue(submit.performClick());
        assertNotNull(find(root, "请检查 API ID 和 32 位 API Hash"));
      }
      hash.setText(prefix);
      // This fits in a positive int, so checking only parseInt would miss the excess digit.
      id.setText("00000000042");
      assertTrue(id.length() > 10);
      assertTrue(submit.performClick());
      assertEquals(11, id.length());
      assertNotNull(find(root, "请检查 API ID 和 32 位 API Hash"));
      assertEquals(0, backend.count);
      assertTrue(backend.requests.isEmpty());
    }
  }

  private static View find(View v, String text) {
    if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return v;
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        View child = find(g.getChildAt(i), text);
        if (child != null) return child;
      }
    }
    return null;
  }

  private static void photo(Activity host, String name) throws Exception {
    ShadowLooper.idleMainLooper(220, TimeUnit.MILLISECONDS);
    View root = ((FrameLayout) host.findViewById(android.R.id.content)).getChildAt(0);
    int width = 780, height = 1688;
    root.measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
    root.layout(0, 0, width, height);
    Bitmap b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    root.draw(new Canvas(b));
    File out = new File("build/previews");
    out.mkdirs();
    try (FileOutputStream stream = new FileOutputStream(new File(out, name + ".png"))) {
      assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, stream));
    }
    b.recycle();
  }

  @Test
  public void firstLaunchRequiresNoKeysAndRoutesToOfflineBoard() throws Exception {
    try (org.robolectric.android.controller.ActivityController<ClientActivity> holder =
        Robolectric.buildActivity(ClientActivity.class).setup()) {
      ClientActivity a = holder.get();
      assertTrue(
          (a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
      View root = a.getWindow().getDecorView();
      assertNotNull(find(root, "检查本机 TDLib"));
      photo(a, "td-welcome");
      assertTrue(find(root, "连接我的 Telegram 账号").performClick());
      photo(a, "td-config");
      assertTrue(find(root, "继续连接").performClick());
      assertNotNull(find(root, "请检查 API ID 和 32 位 API Hash"));
      a.onBackPressed();
      assertTrue(find(root, "打开示例和本地归档").performClick());
      Intent opened = Shadows.shadowOf(a).getNextStartedActivity();
      assertEquals("org.fluxgram.preview.MainActivity", opened.getComponent().getClassName());
    }
  }

  @Test
  public void readOnlyConversationHasNoComposerAndUsesLocalFixtures() throws Exception {
    try (org.robolectric.android.controller.ActivityController<Activity> holder =
        Robolectric.buildActivity(Activity.class).setup()) {
      Activity a = holder.get();
      Capture fake = new Capture();
      Reader r = new Reader(fake, fake, 10, "工作");
      r.load(true);
      r.open(fake.latest.get(0));
      Conversation view =
          new Conversation(
              a,
              false,
              fake.latest.get(0),
              null,
              false,
              new Conversation.Actions() {
                public void back() {}

                public void older() {
                  fail();
                }

                public void submit(String text, Consumer<String> done) {
                  fail();
                }

                public void viewed(long[] ids) {}
              });
      a.setContentView(view);
      view.display(fake.messages, false, "");
      photo(a, "td-read");
      assertNull(find(view, "发送"));
      assertNotNull(find(view, "当前聊天只读"));
      view.dispose();
      r.dispose();
    }
  }
}
