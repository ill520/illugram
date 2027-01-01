// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import org.fluxgram.ui.UiText;

/** 一次保存只显示一条结果，避免连续弹出的提示互相覆盖。 */
public final class IllgramSaveResult {
    private final int total;
    private int music, downloads, gallery, failures, musicFailures, downloadFailures;
    private boolean ownerLost;

    public IllgramSaveResult(int total) {
        this.total = total;
    }

    public void saved(int type) {
        if (type == 3) music++;
        else if (type == 2) downloads++;
        else gallery++;
    }

    public void failed(int type) {
        failures++;
        if (type == 3) musicFailures++;
        else if (type == 2) downloadFailures++;
    }

    public int count() {
        return music + downloads + gallery;
    }

    public void ownerLost() {
        ownerLost = true;
    }

    public String text() {
        int remaining = total - count() - failures;
        if (ownerLost && remaining > 0) {
            return String.format(UiText.locale(), UiText.pick("已保存 %1$d 个，失败 %2$d 个，账号已变化，剩余 %3$d 个已停止保存", "Saved %1$d, failed %2$d. Stopped saving the remaining %3$d because the account changed."),
                    count(), failures, remaining);
        }
        if (remaining == total) return UiText.pick("已取消保存", "Save cancelled");
        if (music + musicFailures > 0 && downloads + downloadFailures > 0) {
            String summary = String.format(UiText.locale(), UiText.pick("下载成功 %1$d，失败 %2$d。音乐成功 %3$d，失败 %4$d", "Downloads %1$d saved, %2$d failed. Music %3$d saved, %4$d failed"),
                    downloads, downloadFailures, music, musicFailures);
            return summary + cancelledText(remaining);
        }
        if (failures == total) {
            return String.format(UiText.locale(), UiText.pick("保存失败，共 %1$d 个。请检查剩余空间、权限和文件名", "Could not save any of %1$d. Check free space, permissions and file names."), total);
        }
        if (count() == 0) return String.format(UiText.locale(), UiText.pick("保存失败 %1$d 个", "%1$d failed"), failures) + cancelledText(remaining);
        String place = music > 0 ? UiText.pick("音乐", "Music")
                : gallery > 0 ? UiText.pick("相册", "Gallery") : UiText.pick("下载", "Downloads");
        String result = String.format(UiText.locale(), UiText.pick("已保存 %1$d 个到%2$s", "Saved %1$d to %2$s"), count(), place);
        if (failures > 0) result += String.format(UiText.locale(), UiText.pick("，失败 %1$d 个", ", %1$d failed"), failures);
        return result + cancelledText(remaining);
    }

    private static String cancelledText(int remaining) {
        return remaining > 0 ? String.format(UiText.locale(), UiText.pick("，取消 %1$d 个", ", %1$d cancelled"), remaining) : "";
    }

    public static void showFailure() {
        String text = UiText.pick("保存失败，请检查剩余空间、权限和文件名", "Could not save. Check free space, permissions and the file name.");
        android.widget.Toast.makeText(org.telegram.messenger.ApplicationLoader.applicationContext, text, android.widget.Toast.LENGTH_LONG).show();
    }
}
