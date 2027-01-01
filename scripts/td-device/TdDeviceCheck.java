// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.tddevice;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import org.drinkless.tdlib.JsonClient;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The target APK supplies both JsonClient and its JNI library. No client or activity is started. */
public final class TdDeviceCheck extends Instrumentation {
  @Override public void onCreate(Bundle args) {
    super.onCreate(args);
    start();
  }

  private static void require(boolean ok, String label) {
    if (!ok) throw new AssertionError(label);
  }

  private static JSONObject execute(JSONObject query, String type) throws JSONException {
    String answer = JsonClient.execute(query.toString());
    require(answer != null, "empty response");
    JSONObject result = new JSONObject(answer);
    require(type.equals(result.get("@type")), "response type");
    return result;
  }

  private static String option(String name, String expected) throws JSONException {
    JSONObject result = execute(new JSONObject().put("@type", "getOption").put("name", name),
        "optionValueString");
    require(expected.equals(result.get("value")), name);
    return result.getString("value");
  }

  private static String parse() throws JSONException {
    JSONObject result = execute(new JSONObject().put("@type", "parseTextEntities")
        .put("text", "🌍<b>简报</b>")
        .put("parse_mode", new JSONObject().put("@type", "textParseModeHTML")), "formattedText");
    require("🌍简报".equals(result.get("text")), "text");
    JSONArray entities = result.getJSONArray("entities");
    require(entities.length() == 1, "entity count");
    JSONObject span = entities.getJSONObject(0);
    require("textEntity".equals(span.get("@type")), "entity");
    require("textEntityTypeBold".equals(span.getJSONObject("type").get("@type")), "bold");
    // Android's JSON parser returns Integer for small integer literals. Reject numeric strings.
    require(Integer.valueOf(2).equals(span.get("offset")), "UTF-16 offset");
    require(Integer.valueOf(2).equals(span.get("length")), "UTF-16 length");
    return result.getString("text") + " bold UTF-16 offset=" + span.getInt("offset")
        + " length=" + span.getInt("length");
  }

  @Override public void onStart() {
    Bundle result = new Bundle();
    try {
      require("org.fluxgram.mobile".equals(getTargetContext().getPackageName()), "target");
      result.putString("version", option("version", "1.8.66"));
      result.putString("commit_hash", option("commit_hash", "022d60202e446ad1287b9fb68e687c8a0760788b"));
      result.putString("parseTextEntities", parse());
      result.putString("status", "PASS TD_DEVICE_JNI");
    } catch (Throwable failure) {
      result.putString("status", "FAIL " + failure.getClass().getSimpleName()
          + (failure instanceof AssertionError ? " " + failure.getMessage() : ""));
      finish(Activity.RESULT_CANCELED, result);
      return;
    }
    finish(Activity.RESULT_OK, result);
  }
}
