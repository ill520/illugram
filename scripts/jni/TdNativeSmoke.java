// SPDX-License-Identifier: GPL-3.0-or-later
// Host-only CPU/JNI smoke test. No TDLib client creation, account, network, or mock TDLib response.
import com.github.unidbg.AndroidEmulator;
import com.github.unidbg.arm.backend.Unicorn2Factory;
import com.github.unidbg.linux.android.AndroidEmulatorBuilder;
import com.github.unidbg.linux.android.AndroidResolver;
import com.github.unidbg.linux.android.dvm.*;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;

public final class TdNativeSmoke {
  public static void main(String[] args) throws Exception {
    if (args.length != 1) throw new IllegalArgumentException("Expected an ARM64 TDLib library");
    AndroidEmulatorBuilder builder = AndroidEmulatorBuilder.for64Bit();
    builder.setProcessName("org.fluxgram.mobile");
    builder.addBackendFactory(new Unicorn2Factory(true));
    try (AndroidEmulator emulator = builder.build()) {
      emulator.getMemory().setLibraryResolver(new AndroidResolver(23));
      VM vm = emulator.createDalvikVM();
      vm.setVerbose(false);
      DalvikModule loaded = vm.loadLibrary(new File(args[0]), false);
      loaded.callJNI_OnLoad(emulator);
      DvmClass client = vm.resolveClass("org/drinkless/tdlib/JsonClient");
      for (String option : new String[]{"version","commit_hash"}) {
        String query = "{\"@type\":\"getOption\",\"name\":\"" + option + "\"}";
        StringObject answer = client.callStaticJniMethodObject(emulator,
            "execute(Ljava/lang/String;)Ljava/lang/String;", new StringObject(vm,query));
        if (answer == null || answer.getValue() == null) throw new AssertionError("empty " + option);
        String json = answer.getValue();
        System.out.println(option + " -> " + json);
        String expected = option.equals("version") ? "1.8.66" : "022d60202e446ad1287b9fb68e687c8a0760788b";
        JsonObject optionValue = JsonParser.parseString(json).getAsJsonObject();
        if (!"optionValueString".equals(optionValue.get("@type").getAsString())
            || !expected.equals(optionValue.get("value").getAsString())) {
          throw new AssertionError("unexpected native result");
        }
      }
      // Check UTF-16 entity boundaries. The planet emoji occupies two Java code units.
      String markup = "{\"@type\":\"parseTextEntities\",\"text\":\"🌍<b>简报</b>\","
          + "\"parse_mode\":{\"@type\":\"textParseModeHTML\"}}";
      StringObject formatted = client.callStaticJniMethodObject(emulator,
          "execute(Ljava/lang/String;)Ljava/lang/String;", new StringObject(vm,markup));
      if (formatted == null) throw new AssertionError("no parse result");
      String body=formatted.getValue();
      System.out.println("parseTextEntities -> " + body);
      JsonObject result = JsonParser.parseString(body).getAsJsonObject();
      if (!"formattedText".equals(result.get("@type").getAsString())
          || !"🌍简报".equals(result.get("text").getAsString())
          || result.getAsJsonArray("entities").size() != 1) {
        throw new AssertionError("wrong parsed text");
      }
      JsonObject bold = result.getAsJsonArray("entities").get(0).getAsJsonObject();
      if (!"textEntityTypeBold".equals(bold.getAsJsonObject("type").get("@type").getAsString())
          || bold.get("offset").getAsInt() != 2 || bold.get("length").getAsInt() != 2) {
        throw new AssertionError("wrong UTF-16 span");
      }
      System.out.println("PASS ARM64 synchronous JsonClient.execute with no session");
    }
  }
}
