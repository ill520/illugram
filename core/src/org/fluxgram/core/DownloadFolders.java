// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.core;

import java.io.File;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Pattern;

/** 手动保存时只生成下载目录下的相对路径，不读写文件或聊天内容。 */
public final class DownloadFolders {
  private static final String ROOT = "Telegram";
  private static final Pattern MONTH = Pattern.compile("(?!0000)[0-9]{4}-(?:0[1-9]|1[0-2])");

  private DownloadFolders() {}

  /** 同一次批量保存传入同一份开始时间和时区，跨月下载完成也不再换目录。 */
  public static String folder(boolean enabled, int sdk, int type, long startedAtMillis, TimeZone zone) {
    if (!enabled || sdk < 29 || type != 2 || zone == null) return ROOT;
    GregorianCalendar date = new GregorianCalendar(zone, Locale.ROOT);
    date.setTimeInMillis(startedAtMillis);
    int year = date.get(Calendar.YEAR);
    if (date.get(Calendar.ERA) != GregorianCalendar.AD || year < 1 || year > 9999) return ROOT;
    return ROOT + String.format(Locale.ROOT, "/%04d-%02d", year, date.get(Calendar.MONTH) + 1);
  }

  /** 按单件判定，混合批次中的音乐及另选画质视频仍走原路径。 */
  public static String batchFolder(String folder, boolean music, boolean selectedQuality) {
    return music || selectedQuality ? ROOT : folder;
  }

  /** 只标记公共下载目录下 Telegram 的直属月份文件夹，不遍历里面的文件。 */
  public static boolean isMonthDirectory(boolean enabled, int sdk, File downloads, File item,
                                         boolean directory) {
    return enabled && sdk >= 29 && directory && downloads != null && item != null
        && new File(downloads, ROOT).equals(item.getParentFile())
        && MONTH.matcher(item.getName()).matches();
  }
}
