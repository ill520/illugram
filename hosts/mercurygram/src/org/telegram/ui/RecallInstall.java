// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

import java.io.File;
import java.io.IOException;

/** 在主进程创建任何账号数据之前判定。标记留在本次安装内，不随备份迁移。 */
public final class RecallInstall {
  private static volatile boolean fresh;
  private static boolean checked;

  private RecallInstall() {}

  static boolean fresh() {
    return fresh;
  }

  public static synchronized void initialize(Context context) {
    if (checked || Build.VERSION.SDK_INT < 23) return;
    checked = true;
    try {
      File local = context.getNoBackupFilesDir();
      if (local == null) return;
      File confirmed = new File(local, "illgram-26g-new");
      if (confirmed.isFile()) {
        fresh = true;
        return;
      }
      // 先记为升级。读不到时间、读取目录失败或中途退出时，以后都不重判。
      File decision = new File(local, "illgram-26g-checked");
      if (!decision.createNewFile()) return;
      PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
      if (info.firstInstallTime <= 0 || info.firstInstallTime != info.lastUpdateTime) return;
      File data = new File(context.getApplicationInfo().dataDir);
      if (emptyExceptMarker(data, decision)) fresh = decision.renameTo(confirmed);
    } catch (IOException | android.content.pm.PackageManager.NameNotFoundException | RuntimeException unavailable) {
      fresh = false;
    }
  }

  // 仅检查目录项，不打开用户文件。系统的本机库链接及 ART 编译缓存不属于应用偏好。
  private static boolean emptyExceptMarker(File data, File decision) {
    File[] entries = data.listFiles();
    if (entries == null || !data.equals(decision.getParentFile().getParentFile())) return false;
    for (File entry : entries) {
      if (entry.getName().equals("lib") || entry.getName().equals("code_cache")) continue;
      File[] children = entry.listFiles();
      if (children == null) return false;
      for (File child : children) if (!child.equals(decision)) return false;
    }
    return true;
  }
}
