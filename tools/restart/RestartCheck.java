// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.restart;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.UserManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import org.fluxgram.preview.PrivateVault;

/**
 * Same-signer instrumentation on a dedicated, disposable AVD. The host verifies installed APKs
 * and records actual restarts between seed/verify and remove/final. No activity is launched.
 */
public final class RestartCheck extends Instrumentation {
  private static final String TARGET = "org.fluxgram.preview";
  private static final String FIRST = "fixture-restart-m34-a";
  private static final String SECOND = "fixture-restart-m34-b";
  private static final String A = "Fluxgram restart fixture · 甲 01";
  private static final String B = "Fluxgram restart fixture · 乙 02";
  private String phase;

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    phase = args == null ? null : args.getString("phase");
    start();
  }

  @Override
  public void onStart() {
    String failure;
    try {
      failure = check();
    } catch (IOException e) {
      failure = "VAULT_IO";
    } catch (Exception | LinkageError e) {
      failure = "ENVIRONMENT";
    }
    Bundle result = new Bundle();
    // Only return a phase name after it has passed the exact allowlist.
    String status = failure == null ? "PASS RESTART_" + phase : "FAIL RESTART_" + failure;
    result.putString("stream", "\n" + status + "\n");
    finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
  }

  private String check() throws Exception {
    boolean seed = "seed".equals(phase);
    boolean cleanup = "final".equals(phase);
    if (!seed && !cleanup && !"verify".equals(phase) && !"remove".equals(phase)) return "PHASE";
    if (Build.VERSION.SDK_INT != 34
        || !("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE))
        || !(Build.PRODUCT.startsWith("sdk_") || Build.PRODUCT.startsWith("aosp_")))
      return "DEVICE";
    Context target = getTargetContext();
    UserManager users = target.getSystemService(UserManager.class);
    if (users == null || !users.isUserUnlocked() || target.isDeviceProtectedStorage())
      return "LOCKED";
    if (!"org.fluxgram.restart".equals(getContext().getPackageName())
        || !TARGET.equals(target.getPackageName())
        || target.getApplicationInfo().uid != Process.myUid()) return "IDENTITY";
    PackageInfo app = target.getPackageManager().getPackageInfo(TARGET, 0);
    if (app.getLongVersionCode() != 8 || !"0.6.0-offline".equals(app.versionName)) return "VERSION";

    PrivateVault vault = new PrivateVault(target);
    Path root = target.getNoBackupFilesDir().toPath().resolve("private-v1");
    if (!Files.notExists(root, LinkOption.NOFOLLOW_LINKS)
        && !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return "ROOT";
    if (seed) {
      // Check both destinations before the first write. Never decrypt an occupied slot here.
      if (!absent(root, FIRST) || !absent(root, SECOND)) return "OCCUPIED";
      vault.put(FIRST, A);
      if (!absent(root, SECOND)) return "OCCUPIED";
      vault.put(SECOND, B);
    }
    if (cleanup) {
      if (!absent(root, FIRST) || vault.get(FIRST) != null) return "REAPPEARED";
      if (!matches(root, vault, SECOND, B)) return "SECOND";
      vault.remove(SECOND);
      return absent(root, FIRST) && absent(root, SECOND) && vault.get(SECOND) == null
          ? null : "CLEANUP";
    }
    if (!matches(root, vault, FIRST, A)) return "FIRST";
    if (!matches(root, vault, SECOND, B)) return "SECOND";
    if ("remove".equals(phase)) {
      vault.remove(FIRST);
      if (!absent(root, FIRST) || vault.get(FIRST) != null) return "REMOVE";
      if (!matches(root, vault, SECOND, B)) return "ISOLATION";
    }
    return null;
  }

  // Metadata guards only. PrivateVault.put/remove also replace/delete the .new staging path.
  private static boolean absent(Path root, String slot) {
    return Files.notExists(root.resolve(slot + ".vault"), LinkOption.NOFOLLOW_LINKS)
        && Files.notExists(root.resolve(slot + ".vault.new"), LinkOption.NOFOLLOW_LINKS);
  }

  private static boolean matches(Path root, PrivateVault vault, String slot, String expected)
      throws IOException {
    return Files.isRegularFile(root.resolve(slot + ".vault"), LinkOption.NOFOLLOW_LINKS)
        && Files.notExists(root.resolve(slot + ".vault.new"), LinkOption.NOFOLLOW_LINKS)
        && expected.equals(vault.get(slot));
  }
}
