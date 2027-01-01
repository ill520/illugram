// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui.command;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

import java.io.IOException;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34)
public class CommandProtocolTest {
  private static final String CHOICE = "{\"index\":0,\"finish_reason\":\"stop\",\"message\":"
      + "{\"role\":\"assistant\",\"content\":\"SETTINGS\"}}";
  private static final String OK = "{\"choices\":[" + CHOICE + "]}";

  private static void reject(String json) {
    assertThrows(IOException.class, () -> CommandProtocol.decode(json.getBytes(UTF_8)));
  }

  @Test public void exactRoutesAllowOrdinaryMetadata() throws IOException {
    assertSame(CommandRoute.SETTINGS, CommandProtocol.decode(OK.getBytes(UTF_8)));
    String extended = OK.replace("SETTINGS", "SEARCH")
        .replace("{\"choices\"", "{\"usage\":{\"total_tokens\":9},\"choices\"");
    assertSame(CommandRoute.SEARCH, CommandProtocol.decode(extended.getBytes(UTF_8)));
  }

  @Test public void malformedUtf8EvenInIgnoredMetadataFails() {
    String json = OK.replace("{\"choices\"", "{\"id\":\"#\",\"choices\"");
    byte[] bytes = json.getBytes(UTF_8);
    bytes[json.indexOf('#')] = (byte) 0x80;
    assertThrows(IOException.class, () -> CommandProtocol.decode(bytes));
  }

  @Test public void byteLimitIsInclusiveAndNotACharacterLimit() throws IOException {
    String body = OK.replace("{\"choices\"", "{\"id\":\"演练\",\"choices\"");
    char[] padding = new char[65536 - body.getBytes(UTF_8).length];
    Arrays.fill(padding, ' ');
    String full = new String(padding) + body;
    assertSame(CommandRoute.SETTINGS, CommandProtocol.decode(full.getBytes(UTF_8)));
    reject(" " + full);
  }

  @Test public void exactlyOneCompleteDocumentRequired() {
    reject("");
    reject(OK.substring(0, OK.length() - 1));
    reject(OK + "{}");
    reject(OK + " trailing");
  }

  @Test public void exactlyOneChoiceRequired() {
    reject("{}");
    reject("{\"choices\":[]}");
    reject("{\"choices\":[" + CHOICE + "," + CHOICE.replace("\"index\":0", "\"index\":1") + "]}");
  }

  @Test public void duplicateFieldsCannotOverrideEarlierValues() {
    reject(OK.replace("\"choices\":", "\"choices\":[],\"choices\":"));
    reject(OK.replace("\"stop\"", "\"length\",\"finish_reason\":\"stop\""));
    reject(OK.replace("\"content\":", "\"content\":\"SEARCH\",\"content\":"));
    reject(OK.replace("\"content\":", "\"c\\u006fntent\":\"SEARCH\",\"content\":"));
  }

  @Test public void onlyCompletedAssistantMessagesAccepted() {
    reject(OK.replace("\"finish_reason\":\"stop\",", ""));
    reject(OK.replace("\"stop\"", "null"));
    reject(OK.replace("stop", "length"));
    reject(OK.replace("assistant", "user"));
    reject(OK.replace("\"role\":\"assistant\",", ""));
    reject(OK.replace("\"SETTINGS\"", "[\"SETTINGS\"]"));
  }

  @Test public void mixedToolFunctionOrRefusalCannotYieldARoute() {
    for (String field : new String[]{"\"tool_calls\":[{\"type\":\"function\"}]",
        "\"function_call\":{\"name\":\"settings\"}", "\"refusal\":\"拒绝\""}) {
      reject(OK.replace("\"content\":", field + ",\"content\":"));
    }
  }

  @Test public void noGuessingOrExtractingCommandsFromText() {
    for (String bad : new String[]{"", "NONE", "UNKNOWN", "settings", "SETTINGS SEARCH",
        "打开 SETTINGS", "SETTINGS\\nSEARCH", "SETTINGS\\u0000"}) {
      reject(OK.replace("SETTINGS", bad));
    }
  }
}
