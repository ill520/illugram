// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.ui;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.fluxgram.core.DraftBook;

/** 常用回复的存储。旧库密钥确实不存在时，各账号改用独立的新库，互不影响。 */
final class TemplateFiles implements DraftBook.Storage {
  private final DraftFiles old, own;

  TemplateFiles(Context context, String key) {
    this(new DraftFiles(context), own(context, key));
  }

  TemplateFiles(DraftFiles old, DraftFiles own) {
    this.old = old;
    this.own = own;
  }

  private static DraftFiles own(Context context, String key) {
    String id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    return new DraftFiles(new DraftFiles.AndroidKeys("org.fluxgram.templates.v2." + id),
        new File(new File(context.getNoBackupFilesDir(), "flux-templates-v2"), id));
  }

  /** 只有密钥确实不存在且本账号仍留有旧模板时才为真，暂时读不出不算。 */
  boolean lost(String id) throws IOException {
    DraftFiles files = current(id);
    return files.contains(id) && files.missingWithRecords();
  }

  /** 只删除本账号的旧模板。删除前会再次核对密钥。 */
  void restart(String id) throws IOException {
    if (!lost(id)) throw new IOException("Template key available");
    old.requireAvailable();
    if (own.contains(id)) own.removeOrphan(id);
    if (old.contains(id) && old.missingWithRecords()) old.removeOrphan(id);
  }

  private DraftFiles current(String id) throws IOException {
    // 账号目录和它的模板父目录可以都尚未创建。不可用时禁止回退写入旧库。
    own.requireAvailable(2);
    if (own.contains(id)) return own;
    old.requireAvailable();
    // 其他账号的旧模板读不出时，本账号仍可新建。
    return !old.contains(id) && old.missingWithRecords() ? own : old;
  }

  public byte[] read(String id) throws IOException {
    return current(id).read(id);
  }

  public void write(String id, byte[] plain) throws IOException {
    current(id).write(id, plain);
  }

  public void remove(String id) throws IOException {
    DraftFiles files = current(id);
    if (files == own) old.requireAvailable();
    files.remove(id);
    // 防止旧库里的同名模板在清空后重新出现。
    if (files == own && old.contains(id)) old.remove(id);
  }
}
