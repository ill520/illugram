// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import org.fluxgram.ui.UiText;

import android.Manifest;
import android.app.ActivityManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import org.telegram.messenger.UserConfig;

/** A local settings snapshot. Never start a controller, service or push registration here. */
final class BackgroundStatus {
  private static String unknown() { return UiText.pick("未知", "Unknown"); }
  private static String unavailable() { return UiText.pick("当前账号不可用，请回到聊天列表重新选择账号。", "Account unavailable. Go back to Chats and select an account again."); }

  private BackgroundStatus() {}

  static String describe(Context context, int account) {
    if (context == null || !current(account)) return unavailable();
    String text = UiText.pick("应用通知　", "App notifications: ") + read(() -> notifications(context))
        + UiText.pick("\n系统后台限制　", "\nBackground restrictions: ") + read(() -> restriction(context))
        + UiText.pick("\n电池优化　", "\nBattery optimization: ") + read(() -> battery(context))
        + UiText.pick("\n常驻服务　", "\nKeep-alive service: ") + read(() -> setting(context, account, "pushService", "keepAliveService"))
        + UiText.pick("\n后台连接　", "\nBackground connection: ") + read(() -> setting(context, account, "pushConnection", "backgroundConnection"))
        + UiText.pick("\nUnifiedPush 开关　", "\nUnifiedPush: ") + read(() -> unifiedPush(context))
        + UiText.pick("\n\n实际送达情况未知。这里只检查本机状态。", "\n\nDelivery is unknown. Only local settings are checked. ")
        + UiText.pick("「设置 → 通知 → 其他」里的常驻服务和后台连接影响本机所有账号。", "Keep-alive service and background connection in Settings → Notifications → Other affect all accounts on this device. ")
        + UiText.pick("打开通知页可能联网同步设置。小米还可在应用信息里核对通知、自启动和省电限制。", "Opening Notifications may sync settings online. On Xiaomi, check notifications, autostart and battery limits in App info.");
    return current(account) ? text : unavailable();
  }

  private static boolean current(int account) {
    return account == UserConfig.selectedAccount && FluxHost.account(account);
  }

  private interface Probe { String value(); }

  private static String read(Probe probe) {
    try {
      return probe.value();
    } catch (RuntimeException unavailable) {
      // A denied system query or a malformed preference must not mask the other checks.
      return unknown();
    }
  }

  private static String notifications(Context context) {
    if (Build.VERSION.SDK_INT < 24) return unknown();
    if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
        != PackageManager.PERMISSION_GRANTED) return UiText.pick("未获通知权限", "Notification permission missing");
    NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    if (manager == null) return unknown();
    return manager.areNotificationsEnabled() ? UiText.pick("已允许", "Allowed") : UiText.pick("已关闭", "Off");
  }

  private static String restriction(Context context) {
    if (Build.VERSION.SDK_INT < 28) return unknown();
    ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
    if (manager == null) return unknown();
    return manager.isBackgroundRestricted() ? UiText.pick("已限制", "Restricted") : UiText.pick("未限制", "Unrestricted");
  }

  private static String battery(Context context) {
    if (Build.VERSION.SDK_INT < 23) return unknown();
    PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
    if (power == null) return unknown();
    return power.isIgnoringBatteryOptimizations(context.getPackageName()) ? UiText.pick("已豁免", "Exempt") : UiText.pick("未豁免", "Not exempt");
  }

  // Same precedence and default as ApplicationLoader.startPushService and
  // ConnectionsManager.isPushConnectionEnabled. Avoid initializing account zero.
  private static String setting(Context context, int account, String key, String legacyKey) {
    SharedPreferences global = context.getSharedPreferences("Notifications", Context.MODE_PRIVATE);
    if (global.contains(key)) return global.getBoolean(key, true) ? UiText.pick("开（本机）", "On (device)") : UiText.pick("关（本机）", "Off (device)");
    String name = account == 0 ? "mainconfig" : "mainconfig" + account;
    SharedPreferences legacy = context.getSharedPreferences(name, Context.MODE_PRIVATE);
    if (!legacy.contains(legacyKey)) return UiText.pick("关（默认）", "Off (default)");
    return legacy.getBoolean(legacyKey, false) ? UiText.pick("开（当前账号旧设置）", "On (legacy account setting)") : UiText.pick("关（当前账号旧设置）", "Off (legacy account setting)");
  }

  private static String unifiedPush(Context context) {
    if (!FluxHost.HAS_UNIFIED_PUSH) return UiText.pick("不适用", "Not applicable");
    // The pinned Mercurygram SharedConfig defaults its inverted switch to true.
    SharedPreferences prefs = context.getSharedPreferences("userconfing", Context.MODE_PRIVATE);
    if (!prefs.contains("mg_disableUnifiedPush")) return UiText.pick("关（默认）", "Off (default)");
    return prefs.getBoolean("mg_disableUnifiedPush", true) ? UiText.pick("关", "Off") : UiText.pick("开", "On");
  }
}
