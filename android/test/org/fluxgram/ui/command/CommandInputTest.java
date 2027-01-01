// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import static org.junit.Assert.*;

import java.lang.reflect.Field;
import java.util.regex.Pattern;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, qualifiers = "zh-rCN")
public final class CommandInputTest {
  private static final String ROOT = "https://api-7.example.org";
  private static final String CHAT = "/chat/completions";
  private static final String MODEL = "demo-model.07";
  private static final String TOKEN = "synthetic-only-07";
  private static final String NAV = "打开设置页";

  private static void reject(Runnable action, String input) {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, action::run);
    String message = error.getMessage();
    assertNotNull(message);
    assertTrue(message.matches("(?s).*[一-鿿].*"));
    for (String marker : new String[]{MODEL, TOKEN, NAV, "hidden07", "api-7.example.org", input})
      if (!marker.trim().isEmpty()) assertFalse(message.contains(marker));
  }

  @Test public void endpointNormalizesOnceAndKeepsCustomBase() {
    for (String suffix : new String[]{"", "/", "/v1", "/v1/", "/v1" + CHAT})
      assertEquals(ROOT + "/v1" + CHAT, CommandInput.endpoint(ROOT + suffix));
    for (String base : new String[]{ROOT + "/gateway/v2", ROOT + ":8443/compatible"}) {
      assertEquals(base + CHAT, CommandInput.endpoint(base));
      assertEquals(base + CHAT, CommandInput.endpoint(base + CHAT));
    }
    assertEquals(ROOT + CHAT, CommandInput.endpoint(ROOT + CHAT));
  }

  @Test public void rejectsNonHttpsAndInvalidAuthorities() {
    for (String url : new String[]{"", "http://api-7.example.org", "https://hidden07@example.org",
        "https://user:hidden07@example.org", "https://localhost", "https://single",
        "https://127.0.0.1", "https://[::1]", "https://2130706433", "https://123.456",
        "https://a..org", "https://-bad.example.org", "https://例子.example.org",
        ROOT + ":0", ROOT + ":65536", ROOT + ":-1", ROOT + ":abc"})
      reject(() -> CommandInput.endpoint(url), url);
  }

  @Test public void rejectsHiddenOrAmbiguousUrlParts() {
    for (String path : new String[]{"/?key=hidden07", "/#hidden07", "/%61", "/%2e%2e/v1",
        "/a/../v1", "/./v1", "/a\\hidden07", "/a\nhidden07", "/a\thidden07"}) {
      String url = ROOT + path;
      reject(() -> CommandInput.endpoint(url), url);
    }
  }

  @Test public void bothHanChecksUsePreAndroid10ScriptSyntax() throws Exception {
    // Robolectric uses the host JVM regex engine, which also accepts the newer Is prefix.
    for (String name : new String[]{"SHORT_COMMAND", "COMMAND_TEXT"}) {
      Field field = CommandInput.class.getDeclaredField(name);
      field.setAccessible(true);
      String regex = ((Pattern) field.get(null)).pattern();
      assertTrue(name, regex.contains("\\p{sc=Han}"));
      assertFalse(name, regex.contains("\\p{IsHan}"));
    }
  }

  @Test public void hanAndAsciiCountAsTextButSymbolsAloneDoNot() {
    CommandInput.check(MODEL, TOKEN, "🔍𠀀");
    CommandInput.check(MODEL, TOKEN, "Search!");
    for (String text : new String[]{"🔍", "！？", "🔍 ！"})
      reject(() -> CommandInput.check(MODEL, TOKEN, text), text);
  }

  @Test public void lengthUsesUtf16AndNeverTruncates() {
    String prefix = new String(new char[46]).replace('\0', '页');
    CommandInput.check(MODEL, TOKEN, "搜");
    CommandInput.check(MODEL, TOKEN, prefix + "🔍");
    for (String over : new String[]{prefix + "页🔍", prefix + "下一页"})
      reject(() -> CommandInput.check(MODEL, TOKEN, over), over);
  }

  @Test public void rejectsEmptyFieldsSpacesAndHiddenControls() {
    for (String model : new String[]{"", "hidden07 model", "hidden07\tmodel"})
      reject(() -> CommandInput.check(model, TOKEN, NAV), model);
    for (String token : new String[]{"", "  "})
      reject(() -> CommandInput.check(MODEL, token, NAV), token);
    for (String text : new String[]{"", " ", NAV + "\n", "打开\r设置", "打开\t设置",
        "打开\u200b设置", "打开\u202e设置", "打开\u2028设置"})
      reject(() -> CommandInput.check(MODEL, TOKEN, text), text);
  }
}
